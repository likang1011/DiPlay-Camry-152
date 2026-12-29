package com.shilapi.xcertplay.media

import android.view.Surface
import com.shilapi.xcertplay.airplay.VideoCodec
import java.util.ArrayDeque
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import java.util.concurrent.TimeUnit

internal sealed interface VideoJob {
    data class Config(val codec: VideoCodec, val codecData: ByteArray) : VideoJob
    data class Frame(
        val nalus: ByteArray,
        val receivedNs: Long = System.nanoTime(),
        /** The iPhone's frame time and when the frame arrived (System.nanoTime), 0 when unknown. */
        val senderNanos: Long = 0L,
        val arrivalNanos: Long = 0L,
    ) : VideoJob
    data class SurfaceChanged(val surface: Surface?) : VideoJob
    /** Stop rendering to a surface that is going away; completes [request] once the codec has let go. */
    data class DetachSurface(val request: SurfaceDetachRequest) : VideoJob
    /** Ask the iPhone for a keyframe, so a surface that just came back gets a picture without waiting for motion. */
    data object RefreshPicture : VideoJob
    data object Resync : VideoJob
}

/** Do not resume dependent pictures after losing a reference frame. */
internal class VideoReferenceChain {
    var needsKeyFrame = true
        private set
    fun reset() { needsKeyFrame = true }
    fun accepts(bytes: ByteArray, codec: VideoCodec): Boolean =
        !needsKeyFrame || MediaCodecSupport.isRandomAccess(bytes, codec)
    fun onQueued() { needsKeyFrame = false }
}

/** Limit latency and memory without ever dropping a reference frame silently. */
internal class VideoDecodeQueue(
    // Recovery observes sustained backlog; short delayed bursts keep their reference chain.
    private val maxFrames: Int = 60,
    private val maxBytes: Int = 8 * 1024 * 1024,
) {
    private val jobs = ArrayDeque<VideoJob>()
    private val lock = ReentrantLock()
    private val available = lock.newCondition()
    private var frameCount = 0
    private var frameBytes = 0L

    data class Backlog(val pendingFrames: Int, val newestPendingReceivedNs: Long?)

    // A control message starts a new chain. Keep each chain's maximum in arrival order
    // so a late frame with an older timestamp cannot hide a newer pending frame.
    private class Chain {
        var count = 0
        val maxima = ArrayDeque<VideoJob.Frame>()

        fun append(frame: VideoJob.Frame) {
            while (maxima.isNotEmpty() && maxima.last.receivedNs < frame.receivedNs) maxima.removeLast()
            maxima.addLast(frame)
            count++
        }
    }
    private val chains = ArrayDeque<Chain>()

    fun backlogAfterCurrent(): Backlog = lock.withLock {
        if (jobs.peekFirst() !is VideoJob.Frame) return Backlog(0, null)
        val chain = chains.first
        Backlog(chain.count, chain.maxima.first.receivedNs)
    }

    fun offer(job: VideoJob) = lock.withLock {
        if (job is VideoJob.Frame) {
            if (frameCount >= maxFrames || frameBytes + job.nalus.size > maxBytes) {
                discardFrames()
                jobs.addLast(VideoJob.Resync)
                available.signal()
            }
            // A single oversized frame is also a lost reference chain.
            if (job.nalus.size > maxBytes) return
            if (jobs.peekLast() !is VideoJob.Frame) chains.addLast(Chain())
            chains.last.append(job)
            frameCount++
            frameBytes += job.nalus.size
        }
        jobs.addLast(job)
        available.signal()
    }

    /** Drop only the invalidated chain; the next config/surface owns later frames. */
    fun discardCurrentChain() = lock.withLock {
        while (jobs.peekFirst() is VideoJob.Frame || jobs.peekFirst() === VideoJob.Resync) removeHead()
    }

    private fun removeHead(): VideoJob {
        val job = jobs.removeFirst()
        if (job is VideoJob.Frame) {
            val chain = chains.first
            if (chain.maxima.first === job) chain.maxima.removeFirst()
            chain.count--
            if (chain.count == 0) chains.removeFirst()
            frameCount--
            frameBytes -= job.nalus.size
        }
        return job
    }

    fun discardFrames() = lock.withLock {
        jobs.removeIf { it is VideoJob.Frame || it === VideoJob.Resync }
        chains.clear()
        frameCount = 0
        frameBytes = 0
    }

    fun poll(timeoutMillis: Long): VideoJob? = lock.withLock {
        var remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (jobs.isEmpty()) {
            if (remaining <= 0) return null
            remaining = available.awaitNanos(remaining)
        }
        removeHead()
    }

    fun drain(): List<VideoJob> = lock.withLock {
        val drained = ArrayList(jobs)
        jobs.clear()
        chains.clear()
        frameCount = 0
        frameBytes = 0
        drained
    }
}

/** Drain output while waiting for input: full output buffers can otherwise starve input forever. Video and audio decoders share it. */
internal object DecoderInputPump {
    fun acquire(
        running: () -> Boolean,
        drain: () -> Unit,
        dequeue: () -> Int,
        nanoTime: () -> Long = System::nanoTime,
        timeoutNs: Long = TimeUnit.MILLISECONDS.toNanos(500),
    ): Int {
        val start = nanoTime()
        while (running()) {
            drain()
            val index = dequeue()
            if (index >= 0) return index
            if (nanoTime() - start >= timeoutNs) break
        }
        return -1
    }
}
