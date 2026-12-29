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

/** Only the phone's mapped guidance stream is affected, never music, calls or Siri. */
object CamryGuidance {
    @Volatile var suppressPhone = false
}
