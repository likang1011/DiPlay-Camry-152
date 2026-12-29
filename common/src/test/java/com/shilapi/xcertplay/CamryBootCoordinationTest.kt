package com.shilapi.xcertplay

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.media.AudioManager
import android.os.Build
import android.os.Looper
import android.os.PowerManager
import com.shilapi.xcertplay.pioneer.CamryAdaptation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25])
class CamryBootCoordinationTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var originalModel: String
    private lateinit var originalDevice: String

    @Before
    fun setUp() {
        originalModel = Build.MODEL
        originalDevice = Build.DEVICE
        app.getSharedPreferences("xcertplay_airplay", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("pioneer-adapter", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("diplay_startup_diagnostics", Context.MODE_PRIVATE).edit().clear().commit()
        CarPlayBackgroundSession.clear()
        CamryBootService.resetForTest()
        shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        setDeviceIdentity("SABRESD-MX6DQ", "tamago_3T_uart")
        registerLaunchableAmap()
    }

    @After
    fun tearDown() {
        CamryBootService.resetForTest()
        CarPlayBackgroundSession.clear()
        setDeviceIdentity(originalModel, originalDevice)
    }

    private fun setDeviceIdentity(model: String, device: String) {
        ReflectionHelpers.setStaticField(Build::class.java, "MODEL", model)
        ReflectionHelpers.setStaticField(Build::class.java, "DEVICE", device)
    }

    private fun registerLaunchableAmap() {
        val pm = shadowOf(app.packageManager)
        val pkgInfo = PackageInfo().apply { packageName = CamryBootService.MAP }
        pm.installPackage(pkgInfo)
        val launchIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            `package` = CamryBootService.MAP
        }
        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = CamryBootService.MAP
                name = "${CamryBootService.MAP}.MainMapActivity"
            }
        }
        pm.addResolveInfoForIntent(launchIntent, resolveInfo)
    }

    @Test
    fun camryDefaultsAutoStartOnWithoutPreStartingActivityAndPreservesExplicitFalse() {
        assertTrue(CamryAdaptation.enabled(app))
        assertTrue(AirPlayPersistence.loadAutoStartOnBoot(app))

        val startedServices = mutableListOf<Intent>()
        val startedActivities = mutableListOf<Intent>()
        val context = object : ContextWrapper(app) {
            override fun startService(service: Intent): ComponentName? {
                startedServices += service
                return service.component
            }
            override fun startActivity(intent: Intent) {
                startedActivities += intent
            }
        }

        // Fresh Camry install -> BootReceiver starts lightweight CamryBootService only (no DiPlayActivity).
        BootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(1, startedServices.size)
        assertEquals(CamryBootService::class.java.name, startedServices[0].component?.className)
        assertTrue(startedActivities.isEmpty())

        // User explicitly disables auto-start -> preserved even if BootReceiver is still triggered.
        assertTrue(AirPlayPersistence.saveAutoStartOnBoot(app, false))
        assertFalse(AirPlayPersistence.loadAutoStartOnBoot(app))
        startedServices.clear()
        BootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(startedServices.isEmpty())
        assertTrue(startedActivities.isEmpty())
        assertTrue(StartupDiagnosticSnapshot.report(app).contains("launchEnabledAtBoot=false launchResult=disabled"))

        // Non-Camry hardware with no saved preference remains default-OFF.
        app.getSharedPreferences("xcertplay_airplay", Context.MODE_PRIVATE).edit().clear().commit()
        setDeviceIdentity("Pixel", "sailfish")
        assertFalse(AirPlayPersistence.loadAutoStartOnBoot(app))
    }

    @Test
    fun isUserOpenedOtherAppDistinguishesAppsFromHomeOwnPackageAndSystemUi() {
        val home = setOf("jp.pioneer.ceam.home", "com.android.launcher3")
        assertTrue(CamryBootService.isUserOpenedOtherApp(CamryBootService.MAP, app.packageName, home))
        assertTrue(CamryBootService.isUserOpenedOtherApp("com.netease.cloudmusic", app.packageName, home))
        assertTrue(CamryBootService.isUserOpenedOtherApp("com.android.settings", app.packageName, home))
        assertFalse(CamryBootService.isUserOpenedOtherApp("jp.pioneer.ceam.home", app.packageName, home))
        assertFalse(CamryBootService.isUserOpenedOtherApp("com.android.launcher3", app.packageName, home))
        assertFalse(CamryBootService.isUserOpenedOtherApp(app.packageName, app.packageName, home))
        assertFalse(CamryBootService.isUserOpenedOtherApp("android", app.packageName, home))
        assertFalse(CamryBootService.isUserOpenedOtherApp("com.android.systemui", app.packageName, home))
        assertFalse(CamryBootService.isUserOpenedOtherApp("", app.packageName, home))
        assertFalse(CamryBootService.isUserOpenedOtherApp(null, app.packageName, home))
    }

    @Test
    fun openingAnyOtherAppCancelsAutoTakeoverWhileHomeAndSystemUiDoNot() {
        var now = 1_000L
        CamryBootService.clock = { now }
        CamryBootService.usageForegroundPackagesForTest = { listOf("jp.pioneer.ceam.home", "com.android.systemui") }

        // 1) Foreground notification of ANY other user app (e.g. music player) cancels immediately.
        val c1 = Robolectric.buildService(CamryBootService::class.java).create()
        HomeScreenMonitor.notifyForegroundPackage("com.netease.cloudmusic")
        shadowOf(Looper.getMainLooper()).idle()
        now = 20_000L
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(20))
        assertNull(shadowOf(c1.get()).nextStartedActivity)
        assertTrue(shadowOf(c1.get()).isStoppedBySelf)
        c1.destroy()

        // 2) UsageStats showing ANY other user app (e.g. Settings) at 15s deadline cancels launch.
        now = 1_000L
        CamryBootService.usageForegroundPackagesForTest = { listOf("com.android.settings") }
        val c2 = Robolectric.buildService(CamryBootService::class.java).create()
        now = 16_000L
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(15))
        assertNull(shadowOf(c2.get()).nextStartedActivity)
        assertTrue(shadowOf(c2.get()).isStoppedBySelf)
        c2.destroy()

        // 3) Only Home + SystemUI observed -> launches AMap at 15s deadline.
        now = 1_000L
        CamryBootService.usageForegroundPackagesForTest = { listOf("jp.pioneer.ceam.home", "com.android.systemui") }
        val c3 = Robolectric.buildService(CamryBootService::class.java).create()
        now = 16_000L
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(15))
        val launched = shadowOf(c3.get()).nextStartedActivity
        assertNotNull(launched)
        assertEquals(CamryBootService.MAP, launched?.component?.packageName)
        assertTrue(shadowOf(c3.get()).isStoppedBySelf)
        c3.destroy()
    }

    @Test
    fun protectsAgainstScreenOffCallReverseAndUnknownStates() {
        var now = 1_000L
        CamryBootService.clock = { now }
        CamryBootService.usageForegroundPackagesForTest = { emptyList() }

        // 1) Screen off cancels immediately without launching AMap.
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(false)
        val cOff = Robolectric.buildService(CamryBootService::class.java).create()
        assertTrue(shadowOf(cOff.get()).isStoppedBySelf)
        assertNull(shadowOf(cOff.get()).nextStartedActivity)
        cOff.destroy()
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(true)

        // 2) Active call defers past 15s and cancels at 90s cap without launching.
        app.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_IN_CALL
        val cCall = Robolectric.buildService(CamryBootService::class.java).create()
        now = 20_000L
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(15))
        assertNull(shadowOf(cCall.get()).nextStartedActivity)
        assertFalse(shadowOf(cCall.get()).isStoppedBySelf)
        now = 91_000L
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        assertNull(shadowOf(cCall.get()).nextStartedActivity)
        assertTrue(shadowOf(cCall.get()).isStoppedBySelf)
        cCall.destroy()
        app.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_NORMAL

        // 3) Failing VehicleInterruptPort (unknown vehicle state) fails closed and defers.
        now = 1_000L
        CamryBootService.interruptPort = object : VehicleInterruptPort {
            override fun isInterrupted(): Boolean = throw IllegalStateException("vehicle state unavailable")
        }
        val cUnknownPort = Robolectric.buildService(CamryBootService::class.java).create()
        now = 20_000L
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(15))
        assertNull(shadowOf(cUnknownPort.get()).nextStartedActivity)
        assertFalse(shadowOf(cUnknownPort.get()).isStoppedBySelf)
        cUnknownPort.destroy()
        CamryBootService.interruptPort = null

        // 4) Unknown foreground query (returns null / error) fails closed -> CANCEL without launching.
        now = 1_000L
        CamryBootService.usageForegroundPackagesForTest = { null }
        val cUnknownFg = Robolectric.buildService(CamryBootService::class.java).create()
        now = 16_000L
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(15))
        assertNull(shadowOf(cUnknownFg.get()).nextStartedActivity)
        assertTrue(shadowOf(cUnknownFg.get()).isStoppedBySelf)
        cUnknownFg.destroy()

        // 5) Handshake extends 15s wait up to 45s cap, then launches AMap if still not ready.
        now = 1_000L
        CamryBootService.usageForegroundPackagesForTest = { emptyList() }
        val cHandshake = Robolectric.buildService(CamryBootService::class.java).create()
        CamryBootService.handshake()
        shadowOf(Looper.getMainLooper()).idle()
        now = 20_000L
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(19))
        assertNull(shadowOf(cHandshake.get()).nextStartedActivity)
        assertFalse(shadowOf(cHandshake.get()).isStoppedBySelf)
        now = 46_000L
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(26))
        assertEquals(CamryBootService.MAP, shadowOf(cHandshake.get()).nextStartedActivity?.component?.packageName)
        assertTrue(shadowOf(cHandshake.get()).isStoppedBySelf)
        cHandshake.destroy()
    }

    @Test
    fun ungrantedUsageStatsFallsBackToLiveEventsWithoutSelfCancelling() {
        var now = 1_000L
        CamryBootService.clock = { now }
        CamryBootService.usageForegroundPackagesForTest = null
        val appOps = app.getSystemService(android.app.AppOpsManager::class.java)
        shadowOf(appOps).setMode(
            android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
            android.os.Process.myUid(),
            app.packageName,
            android.app.AppOpsManager.MODE_IGNORED,
        )
        val controller = Robolectric.buildService(CamryBootService::class.java).create()
        now = 16_000L
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(15))
        val launched = shadowOf(controller.get()).nextStartedActivity
        assertNotNull(launched)
        assertEquals(CamryBootService.MAP, launched?.component?.packageName)
        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        controller.destroy()
    }
}
