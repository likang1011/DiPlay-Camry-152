package com.shilapi.xcertplay

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.shilapi.xcertplay.hud.CamryStartup
import com.shilapi.xcertplay.hud.StartupAction

/** Opt-in API 25 boot window. A USB attach launches the existing wired path independently. */
class CamryBootService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val started = SystemClock.elapsedRealtime()
    private val bootWallTime = System.currentTimeMillis()
    private val policy = CamryStartup(started)
    private var connecting = false
    private var rendered = false
    private var failed = false
    private var ended = false
    private val tick = Runnable { evaluate() }
    private val off = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = end()
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        current = this
        ContextCompat.registerReceiver(this, off, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        if (CarPlayBackgroundSession.active || CarPlayScreen.current() != null) end() else evaluate()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY

    private fun evaluate() {
        if (ended) return
        main.removeCallbacks(tick)
        val now = SystemClock.elapsedRealtime()
        val mode = getSystemService(AudioManager::class.java)?.mode
        val blocked = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE || vehicleInterrupt
        val checkForeground = rendered || failed || now - started >= 15_000
        val action = policy.decide(now, connecting, rendered, failed,
            checkForeground && !blocked && mapOpenedManually(), blocked)
        when (action) {
            StartupAction.WAIT -> {
                // Never leave an indefinite polling task behind a call or an unavailable vehicle signal.
                if (now - started >= 90_000L) end()
                else main.postDelayed(tick, if (blocked) 1000L else
                    ((if (now - started < 15_000) 15_000L else 45_000L) - (now - started)).coerceAtLeast(1))
                return
            }
            StartupAction.SHOW_MAP -> openMap(this)
            StartupAction.SHOW_PHONE -> if (CarPlayScreen.current()?.hasWindowFocus() != true) {
                runCatching { startActivity(CarPlayScreen.intent(this).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
            }
            StartupAction.CANCEL -> Unit
        }
        end()
    }

    // A single deadline check complements the existing accessibility events. No recurring usage poll.
    @Suppress("DEPRECATION")
    private fun mapOpenedManually(): Boolean = runCatching {
        val usage = getSystemService(android.app.usage.UsageStatsManager::class.java)
        val events = usage?.queryEvents(bootWallTime, System.currentTimeMillis()) ?: return false
        val event = android.app.usage.UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.packageName == MAP && event.eventType == android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND) return true
        }
        false
    }.getOrDefault(false)

    private fun end() {
        ended = true
        main.removeCallbacks(tick)
        if (current === this) current = null
        stopSelf()
    }

    override fun onDestroy() {
        if (current === this) current = null
        main.removeCallbacks(tick)
        unregisterReceiver(off)
        super.onDestroy()
    }

    companion object {
        const val MAP = "com.autonavi.amapauto"
        @Volatile private var current: CamryBootService? = null
        @Volatile private var vehicleInterrupt = false

        internal fun openMap(context: Context) {
            runCatching {
                context.packageManager.getLaunchIntentForPackage(MAP)?.let {
                    context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                }
            }.onFailure { android.util.Log.w("DiPlay", "Map launch unavailable", it) }
        }

        private fun update(block: CamryBootService.() -> Unit) {
            val service = current ?: return
            service.main.post { if (current === service) service.block() }
        }

        fun manual() = update { end() }
        fun handshake() = update { connecting = true; evaluate() }
        fun frame() = update { rendered = true; evaluate() }
        fun failure() = update { failed = true; evaluate() }
        fun interrupted(value: Boolean) {
            vehicleInterrupt = value
            update { evaluate() }
        }
    }
}
