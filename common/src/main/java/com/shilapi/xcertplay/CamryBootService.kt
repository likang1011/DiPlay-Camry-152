package com.shilapi.xcertplay

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.shilapi.xcertplay.hud.CamryStartup
import com.shilapi.xcertplay.hud.StartupAction

/** Optional vehicle interrupt signal (reverse gear / OEM warning). Unbound until device evidence confirms source. */
internal interface VehicleInterruptPort {
    fun isInterrupted(): Boolean
}

/** Lightweight timed API 25 boot coordinator (Q2-C). Never pre-starts full projection or heavy AV stacks. */
class CamryBootService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val started = clock()
    private val bootWallTime = System.currentTimeMillis()
    private val policy = CamryStartup(started)
    private var connecting = false
    private var videoReady = false
    private var failed = false
    private var otherAppOpened = false
    private var ended = false
    private var screenOffReceiverRegistered = false
    private val tick = Runnable { evaluate() }
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = end()
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        current = this
        // Protect against screen-off or unknown power state: never run boot timers or grab screen.
        if (getSystemService(PowerManager::class.java)?.isInteractive != true) {
            end()
            return
        }
        ContextCompat.registerReceiver(
            this,
            screenOffReceiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        screenOffReceiverRegistered = true
        if (CarPlayBackgroundSession.active || CarPlayScreen.current() != null) end() else evaluate()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY

    private fun evaluate() {
        if (ended) return
        main.removeCallbacks(tick)
        if (getSystemService(PowerManager::class.java)?.isInteractive != true) {
            end()
            return
        }
        val now = clock()
        val mode = getSystemService(AudioManager::class.java)?.mode
        val callOrUnknownAudio = mode == null ||
            mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE
        val interruptedByVehicle = vehicleInterrupt ||
            vehicleStateUnknown ||
            (interruptPort?.let { port -> runCatching { port.isInterrupted() }.getOrDefault(true) } == true)
        val blocked = callOrUnknownAudio || interruptedByVehicle
        val checkForeground = videoReady || failed || now - started >= 15_000L
        val action = policy.decide(
            now,
            connecting,
            videoReady,
            failed,
            otherAppOpened || (checkForeground && !blocked && otherAppOpenedManually()),
            blocked,
        )
        when (action) {
            StartupAction.WAIT -> {
                // Never leave an indefinite polling task behind a call, reverse gear, or unknown vehicle signal.
                if (now - started >= 90_000L) end()
                else main.postDelayed(
                    tick,
                    if (blocked) 1000L else
                        ((if (now - started < 15_000L) 15_000L else 45_000L) - (now - started)).coerceAtLeast(1L),
                )
                return
            }
            StartupAction.SHOW_MAP -> openMap(this)
            StartupAction.SHOW_PHONE -> if (CarPlayScreen.current()?.hasWindowFocus() != true) {
                runCatching {
                    startActivity(
                        CarPlayScreen.intent(this).addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                        ),
                    )
                }
            }
            StartupAction.CANCEL -> Unit
        }
        end()
    }

    private fun resolvedHomePackages(): Set<String> =
        HomeScreenMonitor.queryHomePackages(this) + CAMRY_HOME_PACKAGES

    // A single deadline check complements foreground accessibility events. No recurring usage poll.
    // Fails closed (returns true -> CANCEL) if UsageStats querying throws an unexpected error.
    @Suppress("DEPRECATION")
    private fun otherAppOpenedManually(): Boolean {
        if (otherAppOpened) return true
        val homePackages = resolvedHomePackages()
        val testPackages = usageForegroundPackagesForTest
        if (testPackages != null) {
            val pkgs = runCatching { testPackages() }.getOrNull() ?: return true
            return pkgs.any { isUserOpenedOtherApp(it, packageName, homePackages) }
        }
        return runCatching {
            val appOps = getSystemService(android.app.AppOpsManager::class.java)
            val mode = appOps?.checkOpNoThrow(
                android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                packageName,
            )
            if (mode != android.app.AppOpsManager.MODE_ALLOWED) {
                // On unrooted Camry 152, PACKAGE_USAGE_STATS is optional and ungranted by default.
                // Fall back to HomeScreenMonitor real-time events instead of self-cancelling 15s AMap launch.
                return false
            }
            val usage = getSystemService(android.app.usage.UsageStatsManager::class.java) ?: return true
            val events = usage.queryEvents(bootWallTime, System.currentTimeMillis()) ?: return true
            val event = android.app.usage.UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND &&
                    isUserOpenedOtherApp(event.packageName, packageName, homePackages)) {
                    return true
                }
            }
            false
        }.getOrDefault(true)
    }

    private fun end() {
        ended = true
        main.removeCallbacks(tick)
        if (current === this) current = null
        stopSelf()
    }

    override fun onDestroy() {
        if (current === this) current = null
        main.removeCallbacks(tick)
        if (screenOffReceiverRegistered) {
            screenOffReceiverRegistered = false
            runCatching { unregisterReceiver(screenOffReceiver) }
        }
        super.onDestroy()
    }

    companion object {
        const val MAP = "com.autonavi.amapauto"
        private val CAMRY_HOME_PACKAGES = setOf("jp.pioneer.ceam.home")
        private val TRANSIENT_SYSTEM_PACKAGES = setOf("android", "com.android.systemui")

        @Volatile private var current: CamryBootService? = null
        @Volatile private var vehicleInterrupt = false
        @Volatile private var vehicleStateUnknown = false
        @Volatile internal var interruptPort: VehicleInterruptPort? = null
        @Volatile internal var clock: () -> Long = { SystemClock.elapsedRealtime() }
        @Volatile internal var usageForegroundPackagesForTest: (() -> List<String>?)? = null

        internal fun isUserOpenedOtherApp(
            pkg: String?,
            ownPackage: String,
            homePackages: Set<String>,
        ): Boolean {
            if (pkg.isNullOrBlank()) return false
            if (pkg == ownPackage) return false
            if (pkg in homePackages) return false
            if (pkg in TRANSIENT_SYSTEM_PACKAGES) return false
            return true
        }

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

        fun manual() = update { otherAppOpened = true; end() }
        fun onForegroundPackage(pkg: String) = update {
            if (isUserOpenedOtherApp(pkg, packageName, resolvedHomePackages())) {
                otherAppOpened = true
                end()
            }
        }
        fun handshake() = update { connecting = true; evaluate() }
        /** Triggered once first valid video config/IDR or rendered frame is available without waiting on Activity Surface. */
        fun videoConfigReady() = update { videoReady = true; evaluate() }
        fun frame() = videoConfigReady()
        fun failure() = update { failed = true; evaluate() }
        fun interrupted(value: Boolean) {
            vehicleInterrupt = value
            update { evaluate() }
        }
        fun unknownState(value: Boolean) {
            vehicleStateUnknown = value
            update { evaluate() }
        }

        internal fun resetForTest() {
            current = null
            vehicleInterrupt = false
            vehicleStateUnknown = false
            interruptPort = null
            clock = { SystemClock.elapsedRealtime() }
            usageForegroundPackagesForTest = null
        }
    }
}
