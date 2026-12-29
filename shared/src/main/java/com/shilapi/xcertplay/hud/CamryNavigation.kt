package com.shilapi.xcertplay.hud

import com.shilapi.xcertplay.hud.NavigationSource.AMAP
import com.shilapi.xcertplay.hud.NavigationSource.CARPLAY

/** A start is an edge, not each distance update. A choice belongs to exactly one pair of routes. */
data class RouteChoice(val revision: Long, val suggested: NavigationSource)

class CamryRoutes {
    private val routes = mutableMapOf<NavigationSource, Long>()
    private var revision = 0L
    @Volatile var owner: NavigationSource? = null
        private set
    @Volatile var choice: RouteChoice? = null
        private set

    @Synchronized fun start(source: NavigationSource): Long {
        require(source == CARPLAY || source == AMAP)
        routes[source]?.let { return it }
        routes[source] = ++revision
        if (owner == null) owner = source else choice = RouteChoice(revision, source)
        return revision
    }

    @Synchronized fun finish(source: NavigationSource, token: Long) {
        if (routes[source] != token) return
        routes.remove(source)
        choice = null
        owner = routes.keys.singleOrNull()
    }

    @Synchronized fun answer(request: RouteChoice, selected: NavigationSource?) {
        if (choice != request) return
        if (selected != null && selected in routes) owner = selected
        choice = null
    }

    @Synchronized fun active(source: NavigationSource) = source in routes
}

enum class StartupAction { WAIT, SHOW_MAP, SHOW_PHONE, CANCEL }

class CamryStartup(private val started: Long) {
    private var done = false
    fun decide(now: Long, handshake: Boolean, rendered: Boolean, failed: Boolean,
               manual: Boolean, blocked: Boolean): StartupAction {
        if (done || manual) {
            done = true
            return StartupAction.CANCEL
        }
        val age = now - started
        val result = when {
            blocked -> StartupAction.WAIT
            rendered -> StartupAction.SHOW_PHONE
            failed || age >= 45_000 || (!handshake && age >= 15_000) -> StartupAction.SHOW_MAP
            else -> StartupAction.WAIT
        }
        if (result != StartupAction.WAIT) done = true
        return result
    }
}

enum class ResumeAction { IGNORE, CRUISE, RECONNECT, AUTO, ASK, ASK_WITH_DURATION, HISTORY }

data class InterruptedTrip(
    val destination: String, val trusted: Boolean, val stoppedAt: Long,
    val unfinished: Boolean = true,
) {
    fun decide(now: Long, crossedNight: Boolean, newTask: Boolean, disconnected: Boolean = false,
               retryFailed: Boolean = false, clockValid: Boolean = true): ResumeAction {
        if (!unfinished || newTask) return ResumeAction.IGNORE
        if (disconnected && !retryFailed) return ResumeAction.RECONNECT
        if (!trusted || destination.isBlank()) return ResumeAction.CRUISE
        if (!clockValid || stoppedAt <= 0 || now < stoppedAt) return ResumeAction.ASK_WITH_DURATION
        val age = now - stoppedAt
        return when {
            age > 86_400_000 -> ResumeAction.HISTORY
            age > 14_400_000 -> ResumeAction.ASK_WITH_DURATION
            crossedNight || disconnected || age > 1_800_000 -> ResumeAction.ASK
            else -> ResumeAction.AUTO
        }
    }
}

/** Explicit Amap guidance state so unknown/stale evidence never silently hijacks or deadlocks HUD. */
enum class AmapRouteState { UNKNOWN, IDLE, ACTIVE, ENDED, STALE }

/** Single atomic read of Camry navigation arbitration state across main and HUD worker threads. */
data class NavigationStateSnapshot(
    val amapState: AmapRouteState,
    val owner: NavigationSource?,
    val amapActive: Boolean,
    val phoneActive: Boolean,
    val directAllowed: Boolean,
    val suppressPhone: Boolean,
    val hadConfirmedActive: Boolean = false,
    val lastEvidenceSource: String = "none",
    val lastAutoStatusCode: Int? = null,
    val directAllowReason: String = if (directAllowed) "allowed" else "blocked_unknown",
)

enum class AmapMonitorEffect { NONE, PROBE_AMAP, AMAP_EXPIRED, STATE_CHANGED }

/**
 * Tracks Amap broadcast freshness and cold-start confirmation window.
 * Unknown/stale states never allow immediate direct HUD writes; cold-start UNKNOWN exits to IDLE
 * after a bounded probe window with no active Amap reply so no-root CarPlay-only trips stay usable.
 * Once formal Amap navigation was explicitly confirmed (`hadConfirmedActive`), a 30s silence enters
 * STALE and re-probes instead of dropping Amap after 3s (because 10061 LastAutoStatus may return
 * night mode 38 or background 4 during an active highway route).
 */
class AmapRouteMonitor(
    private val activeTimeoutMs: Long = DEFAULT_ACTIVE_TIMEOUT_MS,
    private val staleConfirmMs: Long = DEFAULT_STALE_CONFIRM_MS,
    private val unknownGraceMs: Long = DEFAULT_UNKNOWN_GRACE_MS,
    private val confirmedActiveMaxSilenceMs: Long = DEFAULT_CONFIRMED_ACTIVE_MAX_SILENCE_MS,
) {
    var state: AmapRouteState = AmapRouteState.UNKNOWN
        private set
    var hadConfirmedActive: Boolean = false
        private set
    var lastEvidenceSource: String = "none"
        private set
    var lastAutoStatusCode: Int? = null
        private set

    private var lastActiveEvidenceMs: Long = 0L
    private var staleSinceMs: Long = 0L
    private var lastProbeMs: Long = 0L
    private var unknownProbeStartedMs: Long? = null
    private var releasedByReason: String = "none"

    fun reset() {
        state = AmapRouteState.UNKNOWN
        hadConfirmedActive = false
        lastEvidenceSource = "none"
        lastAutoStatusCode = null
        lastActiveEvidenceMs = 0L
        staleSinceMs = 0L
        lastProbeMs = 0L
        unknownProbeStartedMs = null
        releasedByReason = "none"
    }

    fun onAutoStatusObserved(code: Int) {
        lastAutoStatusCode = code
    }

    fun onAmapActive(nowMs: Long, source: String = "guide_10001") {
        state = AmapRouteState.ACTIVE
        hadConfirmedActive = true
        lastEvidenceSource = source
        lastActiveEvidenceMs = nowMs
        staleSinceMs = 0L
        unknownProbeStartedMs = null
        releasedByReason = "none"
    }

    fun onAmapIdleOrEnded(ended: Boolean, source: String = if (ended) "status_stop" else "status_idle") {
        state = if (ended) AmapRouteState.ENDED else AmapRouteState.IDLE
        hadConfirmedActive = false
        lastEvidenceSource = source
        staleSinceMs = 0L
        unknownProbeStartedMs = null
        releasedByReason = if (ended) "amap_ended_confirmed" else "amap_idle_confirmed"
    }

    fun onPhoneNavigationStarted(nowMs: Long): AmapMonitorEffect {
        if (state != AmapRouteState.UNKNOWN || unknownProbeStartedMs != null) return AmapMonitorEffect.NONE
        unknownProbeStartedMs = nowMs
        lastProbeMs = nowMs
        return AmapMonitorEffect.PROBE_AMAP
    }

    fun evaluate(nowMs: Long): AmapMonitorEffect = when (state) {
        AmapRouteState.ACTIVE -> {
            if (nowMs - lastActiveEvidenceMs >= activeTimeoutMs) {
                state = AmapRouteState.STALE
                staleSinceMs = nowMs
                lastProbeMs = nowMs
                AmapMonitorEffect.PROBE_AMAP
            } else AmapMonitorEffect.NONE
        }
        AmapRouteState.STALE -> {
            if (hadConfirmedActive) {
                if (nowMs - lastActiveEvidenceMs >= confirmedActiveMaxSilenceMs) {
                    state = AmapRouteState.IDLE
                    hadConfirmedActive = false
                    lastEvidenceSource = "active_highway_timeout"
                    releasedByReason = "amap_stale_expired"
                    staleSinceMs = 0L
                    AmapMonitorEffect.AMAP_EXPIRED
                } else if (nowMs - lastProbeMs >= activeTimeoutMs) {
                    lastProbeMs = nowMs
                    AmapMonitorEffect.PROBE_AMAP
                } else AmapMonitorEffect.NONE
            } else if (nowMs - staleSinceMs >= staleConfirmMs) {
                state = AmapRouteState.IDLE
                lastEvidenceSource = "stale_unconfirmed_expired"
                releasedByReason = "amap_stale_expired"
                staleSinceMs = 0L
                AmapMonitorEffect.AMAP_EXPIRED
            } else AmapMonitorEffect.NONE
        }
        AmapRouteState.UNKNOWN -> {
            val probeStart = unknownProbeStartedMs
            if (probeStart != null && nowMs - probeStart >= unknownGraceMs) {
                state = AmapRouteState.IDLE
                lastEvidenceSource = "cold_start_probe_timeout"
                releasedByReason = "cold_start_unanswered"
                unknownProbeStartedMs = null
                AmapMonitorEffect.STATE_CHANGED
            } else AmapMonitorEffect.NONE
        }
        AmapRouteState.IDLE, AmapRouteState.ENDED -> AmapMonitorEffect.NONE
    }

    fun nextCheckDelayMs(nowMs: Long): Long? = when (state) {
        AmapRouteState.ACTIVE -> (activeTimeoutMs - (nowMs - lastActiveEvidenceMs)).coerceAtLeast(1L)
        AmapRouteState.STALE -> {
            if (hadConfirmedActive) {
                val untilMax = (confirmedActiveMaxSilenceMs - (nowMs - lastActiveEvidenceMs)).coerceAtLeast(1L)
                val untilProbe = (activeTimeoutMs - (nowMs - lastProbeMs)).coerceAtLeast(1L)
                minOf(untilMax, untilProbe)
            } else {
                (staleConfirmMs - (nowMs - staleSinceMs)).coerceAtLeast(1L)
            }
        }
        AmapRouteState.UNKNOWN -> unknownProbeStartedMs?.let { (unknownGraceMs - (nowMs - it)).coerceAtLeast(1L) }
        AmapRouteState.IDLE, AmapRouteState.ENDED -> null
    }

    fun directAllowReason(): String = when (state) {
        AmapRouteState.UNKNOWN -> "blocked_unknown"
        AmapRouteState.ACTIVE -> "blocked_amap_active"
        AmapRouteState.STALE -> "blocked_amap_stale_confirming"
        AmapRouteState.ENDED -> if (releasedByReason != "none") releasedByReason else "amap_ended_confirmed"
        AmapRouteState.IDLE -> if (releasedByReason != "none") releasedByReason else "amap_idle_confirmed"
    }

    fun allowsDirectForCarPlay(): Boolean = state == AmapRouteState.IDLE || state == AmapRouteState.ENDED

    companion object {
        const val DEFAULT_ACTIVE_TIMEOUT_MS = 30_000L
        const val DEFAULT_STALE_CONFIRM_MS = 3_000L
        const val DEFAULT_UNKNOWN_GRACE_MS = 2_000L
        const val DEFAULT_CONFIRMED_ACTIVE_MAX_SILENCE_MS = 180_000L
    }
}

/** Only the phone's mapped guidance stream is affected, never music, calls or Siri. */
object CamryGuidance {
    @Volatile var suppressPhone = false
}
