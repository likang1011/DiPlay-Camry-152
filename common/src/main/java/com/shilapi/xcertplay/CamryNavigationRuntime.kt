package com.shilapi.xcertplay

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.hud.AmapMonitorEffect
import com.shilapi.xcertplay.hud.AmapRouteMonitor
import com.shilapi.xcertplay.hud.AmapRouteState
import com.shilapi.xcertplay.hud.CamryGuidance
import com.shilapi.xcertplay.hud.CamryRoutes
import com.shilapi.xcertplay.hud.NavigationSource.AMAP
import com.shilapi.xcertplay.hud.NavigationSource.CARPLAY
import com.shilapi.xcertplay.hud.NavigationStateSnapshot
import com.shilapi.xcertplay.hud.RouteChoice
import java.lang.ref.WeakReference

/** One process-local owner. Broadcasts never authorize a destination or start another app. */
internal object CamryNavigationRuntime {
    private const val CHOICE_TIMEOUT_MS = 15_000L
    internal const val AMAP_SEND_ACTION = "AUTONAVI_STANDARD_BROADCAST_SEND"
    internal const val AMAP_RECV_ACTION = "AUTONAVI_STANDARD_BROADCAST_RECV"
    internal const val KEY_TYPE_GUIDE_INFO = 10001
    internal const val KEY_TYPE_AUTO_STATUS = 10019
    internal const val KEY_TYPE_QUERY_LAST_AUTO_STATUS = 10061

    // Verified against AMap 9.1.0.600087 AndroidProtocolExe.sendAutoStatus / AutoStatusDisAction DEX.
    internal const val AMAP_STATE_APP_EXIT = 2
    internal const val AMAP_STATE_NAVI_START = 8
    internal const val AMAP_STATE_NAVI_STOP = 9
    internal const val AMAP_STATE_CRUISE_START = 24
    internal const val AMAP_STATE_DAY_MODE = 37
    internal const val AMAP_STATE_NIGHT_MODE = 38
    internal const val AMAP_STATE_ARRIVED_DESTINATION = 39
    internal const val AMAP_STATE_NAVI_GUIDE_EXIT = 308

    private val main = Handler(Looper.getMainLooper())
    private val routes = CamryRoutes()
    private var monitor = AmapRouteMonitor()
    internal var clock: () -> Long = { SystemClock.elapsedRealtime() }

    private var phoneRouteToken = 0L
    private var amapRouteToken = 0L
    private var registered: Context? = null
    private var foreground = WeakReference<Activity>(null)

    @Volatile private var dialog: AlertDialog? = null
    @Volatile private var shown: RouteChoice? = null
    private var pendingChoice: RouteChoice? = null
    private var pendingChoiceDeadlineMs = 0L
    private var index = 0
    private var mapVisible = false

    private val choiceTimeout = Runnable { expirePendingChoice() }
    private val monitorTick = Runnable { evaluateMonitor() }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != AMAP_SEND_ACTION) return
            runCatching {
                when (intent.getIntExtra("KEY_TYPE", -1)) {
                    KEY_TYPE_GUIDE_INFO -> {
                        // A cruise packet alone is not a route. Require remaining distance,
                        // total route distance and a real next maneuver together.
                        val remaining = intent.getIntExtra("ROUTE_REMAIN_DIS", -1)
                            .takeIf { it > 0 } ?: intent.getIntExtra("ROUTE_REMAIN_DIS_AUTO", -1)
                        val total = intent.getIntExtra("ROUTE_ALL_DIS", -1)
                        val icon = intent.getIntExtra("NEW_ICON", -1).takeIf { it >= 2 }
                            ?: intent.getIntExtra("ICON", -1)
                        if (remaining > 0 && total >= remaining && icon >= 2) mapRoute(true)
                    }
                    KEY_TYPE_AUTO_STATUS -> handleAutoStatus(intent.getIntExtra("EXTRA_STATE", -1))
                }
            }
        }
    }

    @Synchronized fun configureMonitorForTest(
        customMonitor: AmapRouteMonitor = AmapRouteMonitor(),
        customClock: () -> Long = { SystemClock.elapsedRealtime() },
    ) {
        monitor = customMonitor
        clock = customClock
    }

    @Synchronized fun attach(context: Context) {
        if (registered != null) return
        val app = context.applicationContext
        ContextCompat.registerReceiver(
            app,
            receiver,
            IntentFilter(AMAP_SEND_ACTION),
            ContextCompat.RECEIVER_EXPORTED,
        )
        registered = app
    }

    @Synchronized fun detach() {
        registered?.let { runCatching { it.unregisterReceiver(receiver) } }
        registered = null
        main.removeCallbacks(monitorTick)
        main.removeCallbacks(choiceTimeout)
        routes.finish(AMAP, amapRouteToken)
        routes.finish(CARPLAY, phoneRouteToken)
        monitor.reset()
        pendingChoice = null
        pendingChoiceDeadlineMs = 0L
        changed()
    }

    @Synchronized fun mapRoute(active: Boolean, source: String = if (active) "guide_10001" else "status_stop") {
        if (registered == null) return
        val now = clock()
        val prevState = monitor.state
        if (active) monitor.onAmapActive(now, source) else monitor.onAmapIdleOrEnded(ended = true, source = source)
        val alreadyMatches = routes.active(AMAP) == active
        if (!alreadyMatches) {
            if (active) amapRouteToken = routes.start(AMAP) else routes.finish(AMAP, amapRouteToken)
        }
        scheduleMonitorLocked(now)
        if (!alreadyMatches || prevState != monitor.state) changed()
    }

    @Synchronized fun mapIdleConfirmed(source: String) {
        if (registered == null) return
        val now = clock()
        val prevState = monitor.state
        monitor.onAmapIdleOrEnded(ended = false, source = source)
        val wasActive = routes.active(AMAP)
        if (wasActive) routes.finish(AMAP, amapRouteToken)
        scheduleMonitorLocked(now)
        if (wasActive || prevState != monitor.state) changed()
    }

    @Synchronized fun phoneRoute(active: Boolean) {
        val now = clock()
        val alreadyMatches = routes.active(CARPLAY) == active
        if (!alreadyMatches) {
            if (active) phoneRouteToken = routes.start(CARPLAY) else routes.finish(CARPLAY, phoneRouteToken)
        }
        if (active && monitor.onPhoneNavigationStarted(now) == AmapMonitorEffect.PROBE_AMAP) {
            probeAmapStatusLocked()
        }
        scheduleMonitorLocked(now)
        if (!alreadyMatches) changed()
    }

    @Synchronized fun evaluateMonitor() {
        val now = clock()
        when (monitor.evaluate(now)) {
            AmapMonitorEffect.NONE -> Unit
            AmapMonitorEffect.PROBE_AMAP -> probeAmapStatusLocked()
            AmapMonitorEffect.AMAP_EXPIRED -> {
                routes.finish(AMAP, amapRouteToken)
                changed()
            }
            AmapMonitorEffect.STATE_CHANGED -> changed()
        }
        scheduleMonitorLocked(now)
    }

    @Synchronized fun snapshot(): NavigationStateSnapshot {
        val owner = routes.owner
        val amapActive = routes.active(AMAP)
        val phoneActive = routes.active(CARPLAY)
        val amapState = monitor.state
        val directAllowed = monitor.allowsDirectForCarPlay() && owner == CARPLAY && !amapActive
        val suppressPhone = owner == AMAP && phoneActive
        return NavigationStateSnapshot(
            amapState = amapState,
            owner = owner,
            amapActive = amapActive,
            phoneActive = phoneActive,
            directAllowed = directAllowed,
            suppressPhone = suppressPhone,
            hadConfirmedActive = monitor.hadConfirmedActive,
            lastEvidenceSource = monitor.lastEvidenceSource,
            lastAutoStatusCode = monitor.lastAutoStatusCode,
            directAllowReason = monitor.directAllowReason(),
        )
    }

    fun yieldsToMap(): Boolean = snapshot().owner == AMAP
    fun directAllowed(): Boolean = snapshot().directAllowed

    private fun handleAutoStatus(state: Int) {
        synchronized(this) { monitor.onAutoStatusObserved(state) }
        when (state) {
            AMAP_STATE_NAVI_START -> mapRoute(true, source = "status_8")
            AMAP_STATE_NAVI_STOP,
            AMAP_STATE_ARRIVED_DESTINATION,
            AMAP_STATE_NAVI_GUIDE_EXIT,
            -> mapRoute(false, source = "status_$state")
            AMAP_STATE_CRUISE_START,
            AMAP_STATE_APP_EXIT,
            -> mapIdleConfirmed(source = "status_$state")
            // Day/night callbacks must never start, refresh, or terminate navigation arbitration.
            AMAP_STATE_DAY_MODE,
            AMAP_STATE_NIGHT_MODE,
            -> Unit
            // Lifecycle (3/4/49/50/51/3033), cruise stop (25), simulation (10/11/12), reroute (305-307),
            // GPS status, cross-map packets without EXTRA_STATE (-1), or unknown codes must never
            // fabricate a formal route or prematurely terminate an active AMap route.
            else -> Unit
        }
    }

    private fun probeAmapStatusLocked() {
        val ctx = registered ?: return
        runCatching {
            // AMap 9.1.0 BroadcastDataHandle only dispatches KEY_TYPE=10061 (LastAutoStatusAction) on RECV,
            // which re-emits KEY_TYPE=10019 on SEND. KEY_TYPE=10019 on RECV is silently dropped.
            ctx.sendBroadcast(
                Intent(AMAP_RECV_ACTION)
                    .setPackage(CamryBootService.MAP)
                    .putExtra("KEY_TYPE", KEY_TYPE_QUERY_LAST_AUTO_STATUS),
            )
        }
    }

    private fun scheduleMonitorLocked(now: Long) {
        main.removeCallbacks(monitorTick)
        val delay = monitor.nextCheckDelayMs(now) ?: return
        if (registered != null) main.postDelayed(monitorTick, delay)
    }

    private fun changed() {
        val snap = snapshot()
        CamryGuidance.suppressPhone = snap.suppressPhone
        main.post {
            syncAudio(snap)
            if (snap.owner != null) CamryRecovery.connected()
            present()
        }
    }

    fun foregroundPackage(pkg: String) {
        if (CamryRecovery.port == null) return
        main.post {
            mapVisible = pkg == CamryBootService.MAP
            syncAudio(snapshot())
        }
    }

    private fun syncAudio(snap: NavigationStateSnapshot) {
        val knownNotActive = snap.amapState == AmapRouteState.IDLE || snap.amapState == AmapRouteState.ENDED
        CamryRecovery.port?.audioState(
            mapVisible && snap.owner == null && knownNotActive,
            snap.owner != null,
            snap.owner == CARPLAY,
        )
    }

    fun resume(activity: Activity) {
        mapVisible = false
        val snap = snapshot()
        syncAudio(snap)
        foreground = WeakReference(activity)
        present()
        if (snap.owner == null) CamryRecovery.check(activity)
    }

    fun pause(activity: Activity) {
        if (foreground.get() !== activity) return
        CamryRecovery.pause(activity)
        foreground.clear()
        // Dismiss the window temporarily without cancelling the pending RouteChoice or resetting its deadline.
        val currentDialog = dialog
        dialog = null
        shown = null
        currentDialog?.setOnCancelListener(null)
        currentDialog?.dismiss()
    }

    private fun expirePendingChoice() {
        val request = pendingChoice ?: routes.choice ?: return
        pendingChoice = null
        pendingChoiceDeadlineMs = 0L
        val currentDialog = dialog
        dialog = null
        shown = null
        currentDialog?.setOnCancelListener(null)
        currentDialog?.dismiss()
        answer(request, false)
    }

    private fun present() {
        val request = routes.choice
        if (request == null) {
            pendingChoice = null
            pendingChoiceDeadlineMs = 0L
            main.removeCallbacks(choiceTimeout)
            val currentDialog = dialog
            dialog = null
            shown = null
            currentDialog?.setOnCancelListener(null)
            currentDialog?.dismiss()
            return
        }
        val now = clock()
        if (pendingChoice != request) {
            pendingChoice = request
            pendingChoiceDeadlineMs = now + CHOICE_TIMEOUT_MS
            index = if (request.suggested == CARPLAY) 0 else 1
        }
        val remainingMs = pendingChoiceDeadlineMs - now
        if (remainingMs <= 0L) {
            expirePendingChoice()
            return
        }
        if (shown == request && dialog?.isShowing == true) return
        val activity = foreground.get() ?: return
        if (activity.isFinishing || activity.isDestroyed) return

        val oldDialog = dialog
        dialog = null
        shown = null
        oldDialog?.setOnCancelListener(null)
        oldDialog?.dismiss()

        val title = activity.localized(R.string.camry_nav_choice_title, "选择导航指引")
        val items = arrayOf(
            activity.localized(R.string.camry_nav_source_carplay, "CarPlay"),
            activity.localized(R.string.camry_nav_source_amap, "车机高德"),
        )
        val prompt = AlertDialog.Builder(activity)
            .setTitle(title)
            .setSingleChoiceItems(items, index) { _, which -> index = which }
            .setPositiveButton(android.R.string.ok) { _, _ -> answer(request, true) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> answer(request, false) }
            .setOnCancelListener { answer(request, false) }
            .setOnKeyListener { _, _, event -> key(event) }
            .create()
        prompt.setOnDismissListener {
            if (dialog === prompt) {
                dialog = null
                shown = null
            }
        }
        dialog = prompt
        shown = request
        prompt.show()
        main.removeCallbacks(choiceTimeout)
        main.postDelayed(choiceTimeout, remainingMs)
    }

    private fun answer(request: RouteChoice, confirm: Boolean) {
        if (pendingChoice == request) {
            pendingChoice = null
            pendingChoiceDeadlineMs = 0L
            main.removeCallbacks(choiceTimeout)
        }
        routes.answer(request, if (!confirm) null else if (index == 0) CARPLAY else AMAP)
        changed()
    }

    fun key(event: KeyEvent): Boolean {
        val request = shown ?: return CamryRecovery.key(event)
        val prompt = dialog ?: return false
        val action = choiceKey(event) ?: return false
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) main.post {
            if (dialog !== prompt || shown != request) return@post
            when (action) {
                ChoiceKeyAction.MOVE -> {
                    index = 1 - index
                    prompt.listView.setItemChecked(index, true)
                }
                ChoiceKeyAction.CONFIRM -> {
                    answer(request, true)
                    prompt.dismiss()
                }
                ChoiceKeyAction.CANCEL -> prompt.cancel()
            }
        }
        return true
    }

    private fun Activity.localized(resId: Int, fallback: String): String =
        runCatching { getString(resId) }.getOrDefault(fallback)
}
