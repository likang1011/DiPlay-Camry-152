package com.shilapi.xcertplay

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.shilapi.xcertplay.hud.CamryGuidance
import com.shilapi.xcertplay.hud.CamryRoutes
import com.shilapi.xcertplay.hud.NavigationSource.AMAP
import com.shilapi.xcertplay.hud.NavigationSource.CARPLAY
import com.shilapi.xcertplay.hud.RouteChoice
import java.lang.ref.WeakReference

/** One process-local owner. Broadcasts never authorize a destination or start another app. */
internal object CamryNavigationRuntime {
    private val main = Handler(Looper.getMainLooper())
    private val routes = CamryRoutes()
    private var phone = 0L
    private var map = 0L
    private var registered: Context? = null
    private var foreground = WeakReference<Activity>(null)
    @Volatile private var dialog: AlertDialog? = null
    @Volatile private var shown: RouteChoice? = null
    private var index = 0
    @Volatile private var mapKnown = false
    private val timeout = Runnable { dialog?.cancel() }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != "AUTONAVI_STANDARD_BROADCAST_SEND") return
            runCatching {
                when (intent.getIntExtra("KEY_TYPE", -1)) {
                    10001 -> {
                        // A cruise packet alone is not a route. Require remaining distance,
                        // total route distance and a real next maneuver together.
                        val remaining = intent.getIntExtra("ROUTE_REMAIN_DIS", -1)
                            .takeIf { it > 0 } ?: intent.getIntExtra("ROUTE_REMAIN_DIS_AUTO", -1)
                        val total = intent.getIntExtra("ROUTE_ALL_DIS", -1)
                        val icon = intent.getIntExtra("NEW_ICON", -1).takeIf { it >= 2 }
                            ?: intent.getIntExtra("ICON", -1)
                        if (remaining > 0 && total >= remaining && icon >= 2) mapRoute(true)
                    }
                    10019 -> if (intent.getIntExtra("EXTRA_STATE", -1) == 9) mapRoute(false)
                }
            }
        }
    }

    @Synchronized fun attach(context: Context) {
        if (registered != null) return
        val app = context.applicationContext
        ContextCompat.registerReceiver(app, receiver, IntentFilter("AUTONAVI_STANDARD_BROADCAST_SEND"),
            ContextCompat.RECEIVER_EXPORTED)
        registered = app
    }

    @Synchronized fun detach() {
        registered?.let { runCatching { it.unregisterReceiver(receiver) } }
        registered = null
        routes.finish(AMAP, map)
        routes.finish(CARPLAY, phone)
        mapKnown = false
        changed()
    }

    @Synchronized fun mapRoute(active: Boolean) {
        if (registered == null) return
        val wasKnown = mapKnown
        mapKnown = true
        if (routes.active(AMAP) == active) {
            if (!wasKnown) changed()
            return
        }
        if (active) map = routes.start(AMAP) else routes.finish(AMAP, map)
        changed()
    }

    @Synchronized fun phoneRoute(active: Boolean) {
        if (routes.active(CARPLAY) == active) return
        if (active) phone = routes.start(CARPLAY) else routes.finish(CARPLAY, phone)
        changed()
    }

    fun yieldsToMap() = routes.owner == AMAP
    fun directAllowed() = mapKnown && routes.owner == CARPLAY && !routes.active(AMAP)

    private fun changed() {
        CamryGuidance.suppressPhone = yieldsToMap() && routes.active(CARPLAY)
        main.post {
            syncAudio()
            if (routes.owner != null) CamryRecovery.connected()
            present()
        }
    }

    private var mapVisible = false
    fun foregroundPackage(pkg: String) {
        if (CamryRecovery.port == null) return
        main.post {
            mapVisible = pkg == CamryBootService.MAP
            syncAudio()
        }
    }

    private fun syncAudio() {
        CamryRecovery.port?.audioState(mapVisible && routes.owner == null && mapKnown,
            routes.owner != null, routes.owner == CARPLAY)
    }

    fun resume(activity: Activity) {
        mapVisible = false
        syncAudio()
        foreground = WeakReference(activity)
        present()
        if (routes.owner == null) CamryRecovery.check(activity)
    }

    fun pause(activity: Activity) {
        if (foreground.get() !== activity) return
        CamryRecovery.pause(activity)
        foreground.clear()
        dialog?.cancel()
    }

    private fun present() {
        val request = routes.choice
        if (shown == request) return
        dialog?.dismiss()
        val activity = foreground.get() ?: return
        if (request == null || activity.isFinishing || activity.isDestroyed) return
        index = if (request.suggested == CARPLAY) 0 else 1
        val prompt = AlertDialog.Builder(activity)
            .setTitle("选择导航指引")
            .setSingleChoiceItems(arrayOf("CarPlay", "车机高德"), index) { _, which -> index = which }
            .setPositiveButton(android.R.string.ok) { _, _ -> answer(request, true) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> answer(request, false) }
            .setOnCancelListener { answer(request, false) }
            .setOnKeyListener { _, _, event -> key(event) }
            .create()
        prompt.setOnDismissListener {
            if (dialog === prompt) {
                main.removeCallbacks(timeout)
                dialog = null
                shown = null
            }
        }
        dialog = prompt
        shown = request
        prompt.show()
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, 15_000)
    }

    private fun answer(request: RouteChoice, confirm: Boolean) {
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
                0 -> { index = 1 - index; prompt.listView.setItemChecked(index, true) }
                1 -> { answer(request, true); prompt.dismiss() }
                else -> prompt.cancel()
            }
        }
        return true
    }
}
