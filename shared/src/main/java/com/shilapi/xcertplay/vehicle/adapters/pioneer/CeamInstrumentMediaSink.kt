package com.shilapi.xcertplay.vehicle.adapters.pioneer

import android.os.SystemClock
import com.shilapi.xcertplay.vehicle.api.InstrumentMediaSink
import com.shilapi.xcertplay.vehicle.api.NowPlayingSnapshot
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Direct CEAM candidate with monotonic single-slot active retry.
 * No source map changes or invented playlist/progress fields.
 */
class CeamInstrumentMediaSink internal constructor(
    private val report: (String) -> Unit,
    private val clockMs: () -> Long,
    externalScheduler: ScheduledExecutorService?,
    private val invoker: ((NowPlayingSnapshot) -> Boolean)?,
) : InstrumentMediaSink {
    constructor(report: (String) -> Unit) : this(
        report = report,
        clockMs = { SystemClock.elapsedRealtime() },
        externalScheduler = null,
        invoker = null,
    )

    private val lock = Any()
    private val ownsScheduler = externalScheduler == null
    private val scheduler: ScheduledExecutorService = externalScheduler ?: Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "diplay-ceam-song-retry").apply { isDaemon = true }
    }

    private var permanentlyUnavailable = false
    private var closed = false
    private var lastText: List<String>? = null
    private var pendingKey: List<String>? = null
    private var pendingSnapshot: NowPlayingSnapshot? = null
    private var pendingFuture: ScheduledFuture<*>? = null
    private var songGeneration = 0L
    private var consecutiveFailures = 0
    private var nextRetryAtMs = 0L

    override fun publish(snapshot: NowPlayingSnapshot): Boolean = synchronized(lock) {
        if (closed || permanentlyUnavailable) return false
        val key = listOf(snapshot.title, snapshot.artist, snapshot.album)
        if (key == lastText) {
            cancelPendingRetryLocked()
            return true
        }
        if (key != pendingKey) {
            songGeneration++
            cancelPendingRetryLocked()
            consecutiveFailures = 0
            nextRetryAtMs = 0L
            pendingKey = key
            pendingSnapshot = snapshot
        }
        val now = clockMs()
        if (nextRetryAtMs > 0L && now < nextRetryAtMs) {
            return false
        }
        return attemptLocked(snapshot, key, songGeneration, isRetry = false)
    }

    private fun attemptLocked(
        snapshot: NowPlayingSnapshot,
        key: List<String>,
        generation: Long,
        isRetry: Boolean,
    ): Boolean {
        if (closed || permanentlyUnavailable || generation != songGeneration) return false
        val accepted = try {
            val result = invoker?.invoke(snapshot) ?: invokeReflective(snapshot)
            if (result) {
                val recovered = consecutiveFailures > 0
                lastText = key
                consecutiveFailures = 0
                nextRetryAtMs = 0L
                cancelPendingRetryLocked()
                if (recovered) {
                    report("Vehicle: CEAM song text recovered title=${snapshot.title}; display unverified")
                } else {
                    report("Vehicle: CEAM song text accepted=true title=${snapshot.title}; display unverified")
                }
                true
            } else {
                handleTransientFailureLocked(snapshot, generation, "rejected", null, isRetry)
                false
            }
        } catch (error: Exception) {
            val cause = (error as? InvocationTargetException)?.cause ?: error
            if (cause is ClassNotFoundException || cause is NoSuchMethodException) {
                permanentlyUnavailable = true
                cancelPendingRetryLocked()
                report("Vehicle: CEAM instrument unavailable ${cause.javaClass.simpleName}: ${cause.message}")
            } else {
                handleTransientFailureLocked(snapshot, generation, cause.javaClass.simpleName, cause.message, isRetry)
            }
            false
        }
        return accepted
    }

    private fun handleTransientFailureLocked(
        snapshot: NowPlayingSnapshot,
        generation: Long,
        reason: String,
        detail: String?,
        isRetry: Boolean,
    ) {
        consecutiveFailures++
        if (consecutiveFailures == 1) {
            val suffix = if (detail.isNullOrBlank()) "" else ": $detail"
            report("Vehicle: CEAM song text failed ($reason)$suffix title=${snapshot.title}; retrying")
        }
        if (snapshot.title.isEmpty() && snapshot.artist.isEmpty() && snapshot.album.isEmpty()) return
        if (consecutiveFailures > MAX_RETRIES_PER_SONG) {
            nextRetryAtMs = 0L
            pendingFuture = null
            return
        }
        val delayMs = retryDelayMillis(consecutiveFailures)
        nextRetryAtMs = clockMs() + delayMs
        pendingSnapshot = snapshot
        pendingFuture?.cancel(false)
        pendingFuture = runCatching {
            scheduler.schedule({
                synchronized(lock) {
                    if (closed || permanentlyUnavailable || generation != songGeneration) return@synchronized
                    val target = pendingSnapshot ?: return@synchronized
                    val key = pendingKey ?: return@synchronized
                    pendingFuture = null
                    attemptLocked(target, key, generation, isRetry = true)
                }
            }, delayMs, TimeUnit.MILLISECONDS)
        }.getOrNull()
        if (!isRetry && pendingFuture == null) {
            nextRetryAtMs = 0L
        }
    }

    private fun invokeReflective(snapshot: NowPlayingSnapshot): Boolean {
        val controllerType = Class.forName("jp.pioneer.ceam.MeterService.MeterServiceController")
        val infoType = Class.forName("jp.pioneer.ceam.MeterService.MeterAudioIQTInfo")
        val info = infoType.getConstructor().newInstance()
        infoType.getMethod("setTrackName", String::class.java).invoke(info, snapshot.title)
        infoType.getMethod("setArtistName", String::class.java).invoke(info, snapshot.artist)
        infoType.getMethod("setAlbumName", String::class.java).invoke(info, snapshot.album)
        val controller = controllerType.getMethod("getInstance").invoke(null)
        return controllerType.getMethod("setAudioIQTInfo", infoType).invoke(controller, info) == true
    }

    private fun cancelPendingRetryLocked() {
        pendingFuture?.cancel(false)
        pendingFuture = null
    }

    override fun close() {
        val clearText = synchronized(lock) {
            if (closed) return
            closed = true
            songGeneration++
            cancelPendingRetryLocked()
            pendingSnapshot = null
            pendingKey = null
            val shouldClear = lastText != null && !permanentlyUnavailable
            lastText = null
            consecutiveFailures = 0
            nextRetryAtMs = 0L
            shouldClear
        }
        if (clearText) {
            runCatching {
                val empty = NowPlayingSnapshot()
                invoker?.invoke(empty) ?: invokeReflective(empty)
            }
        }
        if (ownsScheduler) {
            scheduler.shutdownNow()
        }
    }

    companion object {
        internal const val MAX_RETRIES_PER_SONG = 6

        internal fun retryDelayMillis(failures: Int): Long =
            minOf(60_000L, 1_000L * (1L shl minOf(failures, 6)))
    }
}
