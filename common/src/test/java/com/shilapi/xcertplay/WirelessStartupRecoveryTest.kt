package com.shilapi.xcertplay

import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.network.WirelessStartupException
import com.shilapi.xcertplay.network.WirelessStartupFailure
import com.shilapi.xcertplay.orchestration.CarPlayStatus
import com.shilapi.xcertplay.orchestration.ConnectionFailureCause
import com.shilapi.xcertplay.transport.BluetoothLinkCheck
import com.shilapi.xcertplay.transport.BluetoothRadioCheck
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter.from
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en", manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class WirelessStartupRecoveryTest {
    private lateinit var activity: CarPlayHostActivity
    private lateinit var retry: Button
    private val failure = CarPlayStatus.Failed("timeout", startupFailure = WirelessStartupFailure.FIRST_TCP_TIMEOUT)

    @Before fun setup() {
        CarPlayBackgroundSession.clear()
        activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
        ReflectionHelpers.setField(CarPlayBackgroundSession, "owner", activity)
        retry = Button(activity).apply { visibility = View.GONE }
        ReflectionHelpers.setField(activity, "startupRetryButton", retry)
    }

    @After fun cleanup() {
        ReflectionHelpers.getField<Handler>(activity, "mainHandler").removeCallbacksAndMessages(null)
        CarPlayBackgroundSession.clear()
    }

    private fun report(generation: Int = 0, status: CarPlayStatus = failure) {
        ReflectionHelpers.callInstanceMethod<(CarPlayStatus) -> Unit>(activity, "createStatusReporter",
            from(Int::class.javaPrimitiveType, generation))(status)
    }
    private fun budget() = ReflectionHelpers.getField<WirelessStartupRetryBudget>(activity, "startupRetryBudget")

    private fun genericBudget() = ReflectionHelpers.getField<GenericReconnectBudget>(activity, "genericReconnectBudget")

    @Test fun menuLossCannotStartThirteenthAutomaticAttempt() {
        repeat(GenericReconnectBudget.MAX_ATTEMPTS) { genericBudget().recordAttempt() }
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "resumeMenuRecovery",
            from(Runnable::class.java, null))
        assertTrue(ReflectionHelpers.getField(activity, "startupRetryStopped"))
        assertFalse(ReflectionHelpers.getField(activity, "reconnectScheduled"))
        assertEquals(View.VISIBLE, retry.visibility)
    }

    private fun deferScheduledRetryInMenu(): Runnable {
        report(status = CarPlayStatus.Failed("USB control interrupted"))
        val retry = ReflectionHelpers.getField<Runnable>(activity, "pendingReconnect")
        ReflectionHelpers.getField<Handler>(activity, "mainHandler").removeCallbacks(retry)
        ReflectionHelpers.setField(activity, "menuOpen", true)
        retry.run()
        return ReflectionHelpers.getField(activity, "deferredMenuRetry")
    }

    private fun closeMenuAndResumeDeferredRetry(deferred: Runnable) {
        ReflectionHelpers.setField(activity, "menuOpen", false)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "resumeMenuRecovery", from(Runnable::class.java, deferred))
    }

    private fun setDisplaySizeForRestart() {
        val type = activity.javaClass.declaredClasses.single { it.simpleName == "DisplaySize" }
        val constructor = type.getDeclaredConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        constructor.isAccessible = true
        ReflectionHelpers.setField(activity, "activeDisplaySize", constructor.newInstance(1280, 720))
        val executor = org.mockito.Mockito.mock(java.util.concurrent.ExecutorService::class.java)
        ReflectionHelpers.setField(activity, "teardownExecutor", executor)
    }

    @Test fun recoveredControlIsNotRestartedWhenTheMenuCloses() {
        val deferred = deferScheduledRetryInMenu()
        report(status = CarPlayStatus.RunningControl)
        setDisplaySizeForRestart()
        closeMenuAndResumeDeferredRetry(deferred)
        assertEquals(0, ReflectionHelpers.getField<Int>(activity, "restartGeneration"))
        assertEquals(1, genericBudget().attempts)
    }

    @Test fun deferredRetryStillRunsWithoutAnotherChargeIfControlDropsAfterRecovering() {
        val deferred = deferScheduledRetryInMenu()
        report(status = CarPlayStatus.RunningControl)
        report(status = CarPlayStatus.Failed("USB control lost again"))
        setDisplaySizeForRestart()
        closeMenuAndResumeDeferredRetry(deferred)
        assertEquals(1, ReflectionHelpers.getField<Int>(activity, "restartGeneration"))
        assertEquals(1, genericBudget().attempts)
        assertFalse(ReflectionHelpers.getField(activity, "reconnectScheduled"))
    }

    @Test fun usbAttachmentAfterWiredBudgetExhaustionRestartsStoppedController() {
        ReflectionHelpers.setField(activity, "wirelessEnabled", false)
        ReflectionHelpers.setField(
            activity,
            "controller",
            org.mockito.Mockito.mock(com.shilapi.xcertplay.orchestration.CarPlayController::class.java),
        )
        setDisplaySizeForRestart()
        repeat(GenericReconnectBudget.MAX_ATTEMPTS) { genericBudget().recordAttempt() }
        report(status = CarPlayStatus.Failed("USB control interrupted"))
        assertTrue(ReflectionHelpers.getField(activity, "startupRetryStopped"))
        assertEquals(View.VISIBLE, retry.visibility)

        val phone = ReflectionHelpers.newInstance(UsbDevice::class.java).apply {
            ReflectionHelpers.setField(this, "mVendorId", 0x05ac)
        }
        val attach = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).putExtra(UsbManager.EXTRA_DEVICE, phone)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "onNewIntent", from(Intent::class.java, attach))

        assertEquals(0, genericBudget().attempts)
        assertFalse(ReflectionHelpers.getField(activity, "startupRetryStopped"))
        assertEquals(View.GONE, retry.visibility)
        assertEquals(1, ReflectionHelpers.getField<Int>(activity, "restartGeneration"))
    }

    @Test fun nonOwnerCanResumeAdoptionWithoutTakingOwnership() {
        val owner = Any()
        ReflectionHelpers.setField(CarPlayBackgroundSession, "owner", owner)
        ReflectionHelpers.setField(CarPlayBackgroundSession, "stopping", true)
        try {
            fun start() = ReflectionHelpers.callInstanceMethod<Unit>(activity, "maybeStartCarPlay")
            val adoption = ReflectionHelpers.getField<BackgroundAdoptionRetryBudget>(activity, "backgroundAdoptionBudget")
            start()
            repeat(5) { start() }
            assertEquals(1, adoption.retries)
            val pending = ReflectionHelpers.getField<Runnable>(activity, "pendingAdoptRetry")
            repeat(BackgroundAdoptionRetryBudget.MAX_RETRIES - 1) { adoption.canRetry(1L) }
            ReflectionHelpers.getField<Handler>(activity, "mainHandler").removeCallbacks(pending)
            pending.run()
            start()
            assertEquals(View.VISIBLE, retry.visibility)
            assertTrue(adoption.exhausted)
            ReflectionHelpers.callInstanceMethod<Unit>(activity, "retryStartup")
            assertTrue(CarPlayBackgroundSession.isOwner(owner))
            assertFalse(adoption.exhausted)
            assertEquals(1, adoption.retries)
            assertEquals(View.GONE, retry.visibility)
        } finally {
            ReflectionHelpers.setField(CarPlayBackgroundSession, "stopping", false)
        }
    }

    @Test fun duplicateFailureAndCleanupErrorScheduleOnlyOneRetry() {
        report()
        report()
        report(status = CarPlayStatus.Failed("Bluetooth socket closed"))
        assertEquals(1, budget().retries)
        assertEquals(0, genericBudget().attempts)
        assertTrue(ReflectionHelpers.getField(activity, "reconnectScheduled"))
    }

    @Test fun exhaustedBudgetStopsAutomaticRecoveryAndExposesRetry() {
        repeat(6) { generation ->
            ReflectionHelpers.setField(activity, "restartGeneration", generation)
            ReflectionHelpers.setField(activity, "reconnectScheduled", false)
            report(generation)
        }
        assertEquals(5, budget().retries)
        assertTrue(ReflectionHelpers.getField(activity, "startupRetryStopped"))
        assertFalse(ReflectionHelpers.getField(activity, "reconnectScheduled"))
        assertEquals(View.VISIBLE, retry.visibility)
        report(5, CarPlayStatus.Failed("Bluetooth socket closed"))
        assertFalse(ReflectionHelpers.getField(activity, "reconnectScheduled"))
    }

    @Test fun unrecoverableConfigurationDoesNotAutomaticallyRetry() {
        report(status = CarPlayStatus.Failed("Permission missing", startupFailure = WirelessStartupFailure.HOTSPOT_CONFIGURATION))
        assertEquals(0, budget().retries)
        assertFalse(ReflectionHelpers.getField(activity, "reconnectScheduled"))
        assertEquals(View.VISIBLE, retry.visibility)
    }

    // No further attempt can make a head unit's Bluetooth reach the phone.
    @Test fun bluetoothThatReachesNoPhoneDoesNotAutomaticallyRetry() {
        report(status = CarPlayStatus.Failed("Android Bluetooth on this head unit reports connections that are not real",
            startupFailure = WirelessStartupFailure.BLUETOOTH_UNUSABLE))
        assertEquals(0, budget().retries)
        assertFalse(ReflectionHelpers.getField(activity, "reconnectScheduled"))
        assertTrue(ReflectionHelpers.getField(activity, "startupRetryStopped"))
        assertEquals(View.VISIBLE, retry.visibility)
    }

    // Issue 709: every connect fails inside Android. The iPhone is not what is missing, and no retry helps.
    @Test fun bluetoothThatCannotOpenConnectionsSaysSoAndDoesNotRetry() {
        val stage = TextView(activity)
        ReflectionHelpers.setField(activity, "stageStatusView", stage)
        val failure = BluetoothLinkCheck.connectFailure(NullPointerException("Attempt to invoke interface method " +
            "'android.os.ParcelFileDescriptor android.bluetooth.IBluetoothSocketManager.connectSocket(" +
            "android.bluetooth.BluetoothDevice, int, android.os.ParcelUuid, int, int)' on a null object reference"),
            "phone-address") as WirelessStartupException
        report(status = CarPlayStatus.Failed(failure.message!!, startupFailure = failure.reason))
        assertEquals(activity.getString(R.string.bluetooth_cannot_open_connections), stage.text.toString())
        assertEquals(0, budget().retries)
        assertFalse(ReflectionHelpers.getField(activity, "reconnectScheduled"))
        assertTrue(ReflectionHelpers.getField(activity, "startupRetryStopped"))
        assertEquals(View.VISIBLE, retry.visibility)
    }

    // A head unit whose Android has no Bluetooth adapter: nothing to turn on and nothing to wait for.
    @Test fun aHeadUnitWithoutABluetoothAdapterSaysSoAndDoesNotRetry() {
        val stage = TextView(activity)
        ReflectionHelpers.setField(activity, "stageStatusView", stage)
        val failure = BluetoothRadioCheck.failure(BluetoothRadioCheck.NO_ADAPTER) as WirelessStartupException
        report(status = CarPlayStatus.Failed(failure.message!!, startupFailure = failure.reason))
        assertEquals(activity.getString(R.string.bluetooth_cannot_open_connections), stage.text.toString())
        assertEquals(0, budget().retries)
        assertFalse(ReflectionHelpers.getField(activity, "reconnectScheduled"))
        assertTrue(ReflectionHelpers.getField(activity, "startupRetryStopped"))
        assertEquals(View.VISIBLE, retry.visibility)
    }

    // The driver refused Android's prompt to turn the car hotspot off: a retry would only show it again.
    @Test fun wifiDirectRefusedBesideTheCarHotspotSaysSoAndDoesNotRetry() {
        val stage = TextView(activity)
        ReflectionHelpers.setField(activity, "stageStatusView", stage)
        report(status = CarPlayStatus.Failed("Could not establish WIFI_P2P hotspot: " +
            "Android was not allowed to turn the car hotspot off for Wi-Fi Direct",
            startupFailure = WirelessStartupFailure.WIFI_DIRECT_BESIDE_HOTSPOT))
        assertEquals(activity.getString(R.string.wifi_direct_refused_beside_hotspot), stage.text.toString())
        assertEquals(0, budget().retries)
        assertFalse(ReflectionHelpers.getField(activity, "reconnectScheduled"))
        assertTrue(ReflectionHelpers.getField(activity, "startupRetryStopped"))
        assertEquals(View.VISIBLE, retry.visibility)
    }

    // The driver can switch Bluetooth on, so the screen asks for it and the attempts go on.
    @Test fun bluetoothThatIsOffAsksForItAndKeepsRetrying() {
        val stage = TextView(activity)
        ReflectionHelpers.setField(activity, "stageStatusView", stage)
        report(status = CarPlayStatus.Failed(BluetoothRadioCheck.RADIO_OFF))
        assertEquals(activity.getString(R.string.turn_on_bluetooth_in_the_head_unit_s_settings_to_connect), stage.text.toString())
        assertTrue(ReflectionHelpers.getField(activity, "reconnectScheduled"))
        assertFalse(ReflectionHelpers.getField(activity, "startupRetryStopped"))
        assertEquals(View.GONE, retry.visibility)
    }

    // The back-off had reached 30 s on a Galaxy Note20: Bluetooth on, then half a minute of
    // "Connecting to your iPhone…" before the next attempt.
    @Test fun bluetoothTurningOnRunsTheRetryThatWaitsForIt() {
        repeat(4) { genericBudget().recordAttempt() }
        report(status = CarPlayStatus.Failed(BluetoothRadioCheck.RADIO_OFF))
        val pending = ReflectionHelpers.getField<Runnable>(activity, "pendingReconnect")
        val handler = ReflectionHelpers.getField<Handler>(activity, "mainHandler")
        assertTrue(handler.hasCallbacks(pending))
        bluetooth(BluetoothAdapter.STATE_TURNING_ON)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(ReflectionHelpers.getField(activity, "reconnectScheduled"))
        bluetooth(BluetoothAdapter.STATE_ON)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(ReflectionHelpers.getField(activity, "reconnectScheduled"))
        // It ran once, now; the delayed copy is gone.
        assertFalse(handler.hasCallbacks(pending))
    }

    @Test fun bluetoothTurningOnLeavesAnyOtherRetryOnItsDelay() {
        report()
        bluetooth(BluetoothAdapter.STATE_ON)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(ReflectionHelpers.getField(activity, "reconnectScheduled"))
    }

    private fun bluetooth(state: Int) {
        ReflectionHelpers.getField<BroadcastReceiver>(activity, "bluetoothOnReceiver").onReceive(activity,
            Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, state))
    }

    /** Fails every attempt with [status] until the retries stop, checking the screen names [cause] meanwhile. */
    private fun assertNamedUntilRetriesStop(status: CarPlayStatus.Failed, cause: Int) {
        val stage = TextView(activity)
        ReflectionHelpers.setField(activity, "stageStatusView", stage)
        repeat(6) { generation ->
            ReflectionHelpers.setField(activity, "restartGeneration", generation)
            ReflectionHelpers.setField(activity, "reconnectScheduled", false)
            report(generation, status)
            if (generation < 5) assertEquals(activity.getString(cause), stage.text.toString())
        }
        assertTrue(ReflectionHelpers.getField(activity, "startupRetryStopped"))
        assertEquals(View.VISIBLE, retry.visibility)
        assertEquals(activity.getString(cause) + "\n" + activity.getString(R.string.wireless_startup_retries_exhausted),
            stage.text.toString())
    }

    private val hotspotNotReady = CarPlayStatus.Failed("Could not establish MANUAL hotspot: Hotspot network is not ready",
        startupFailure = WirelessStartupFailure.HOTSPOT_NOT_READY)
    private val carHotspotOff = CarPlayStatus.Failed("The car hotspot is off. Turn it on in the car settings and connect again.",
        startupFailure = WirelessStartupFailure.HOTSPOT_CONFIGURATION)

    // #809: the screen said "Getting CarPlay ready…" while the car hotspot never came up, and after the retries stopped.
    @Test fun aHotspotThatIsNotReadyIsNamedAndTheStopIsSaid() =
        assertNamedUntilRetriesStop(hotspotNotReady, R.string.hotspot_network_not_ready)

    @Test @Config(qualifiers = "zh-rCN") fun aHotspotThatIsNotReadyIsNamedInChinese() {
        assertNotEquals("Hotspot network is not ready", activity.getString(R.string.hotspot_network_not_ready))
        assertNamedUntilRetriesStop(hotspotNotReady, R.string.hotspot_network_not_ready)
    }

    @Test fun anIphoneThatDoesNotConnectInTimeIsNamedAndTheStopIsSaid() =
        assertNamedUntilRetriesStop(failure, R.string.first_tcp_timeout)

    // Nothing is retried for a car hotspot DiPlay cannot use, so the screen does not say "Retrying…".
    @Test fun aHotspotDiPlayCannotUseSaysTheRetriesStopped() {
        val stage = TextView(activity)
        ReflectionHelpers.setField(activity, "stageStatusView", stage)
        listOf("The car hotspot is off. Turn it on in the car settings and connect again.",
            "Hotspot control permission is missing. Open the car hotspot settings and connect again.",
            "Manual hotspot is not running on 5 GHz").forEachIndexed { generation, cause ->
            ReflectionHelpers.setField(activity, "restartGeneration", generation)
            ReflectionHelpers.setField(activity, "startupRetryStopped", false)
            report(generation, CarPlayStatus.Failed(cause, startupFailure = WirelessStartupFailure.HOTSPOT_CONFIGURATION))
            assertEquals(cause, activity.getString(R.string.hotspot_network_not_ready) + "\n" +
                activity.getString(R.string.wireless_startup_retries_exhausted), stage.text.toString())
            assertEquals(0, budget().retries)
            assertFalse(ReflectionHelpers.getField(activity, "reconnectScheduled"))
        }
    }

    // The stopped attempt can still report its own failure again, or its cleanup's.
    @Test fun aLaterFailureOfTheStoppedAttemptKeepsTheLineSayingTheRetriesStopped() {
        val stage = TextView(activity)
        ReflectionHelpers.setField(activity, "stageStatusView", stage)
        val offline = CarPlayStatus.Failed("The car hotspot is off. Turn it on in the car settings and connect again.",
            startupFailure = WirelessStartupFailure.HOTSPOT_CONFIGURATION)
        report(status = offline)
        val stopped = activity.getString(R.string.hotspot_network_not_ready) + "\n" +
            activity.getString(R.string.wireless_startup_retries_exhausted)
        assertEquals(stopped, stage.text.toString())
        report(status = offline)
        report(status = CarPlayStatus.Failed("Bluetooth socket closed"))
        assertEquals(stopped, stage.text.toString())
        assertFalse(ReflectionHelpers.getField(activity, "reconnectScheduled"))
        assertEquals(View.VISIBLE, retry.visibility)
    }

    @Test fun aKnownCauseIsNamedAndRetriedAsBefore() {
        val stage = TextView(activity)
        ReflectionHelpers.setField(activity, "stageStatusView", stage)
        val log = File(activity.filesDir, "known-cause.log")
        ReflectionHelpers.setField(activity, "sessionLog", SessionLogFile(log))
        val notPaired = "The selected iPhone is no longer paired. Choose it again in DiPlay."
        report(status = CarPlayStatus.Failed(notPaired, knownCause = ConnectionFailureCause.CHOSEN_IPHONE_NOT_PAIRED))
        assertEquals(activity.getString(R.string.chosen_iphone_not_paired), stage.text.toString())
        assertEquals(0, budget().retries)
        assertTrue(ReflectionHelpers.getField(activity, "reconnectScheduled"))
        assertFalse(ReflectionHelpers.getField(activity, "startupRetryStopped"))
        assertEquals(View.GONE, retry.visibility)
        assertTrue(ReflectionHelpers.getField<SessionLogFile>(activity, "sessionLog").awaitIdle(2_000))
        assertTrue(log.readText(), log.readText().contains("Failed: $notPaired; retrying in 2000ms generation=0 startupFailure=null"))
    }

    @Test fun aHotspotCauseIsNamedUntilTheRetriesStop() = assertNamedUntilRetriesStop(
        hotspotNotReady.copy(knownCause = ConnectionFailureCause.HOTSPOT_INTERFACE_NOT_FOUND), R.string.hotspot_interface_not_found)

    @Test fun aCarHotspotThatIsOffIsNamedWhereTheRetriesStop() {
        val stage = TextView(activity)
        ReflectionHelpers.setField(activity, "stageStatusView", stage)
        report(status = carHotspotOff.copy(knownCause = ConnectionFailureCause.CAR_HOTSPOT_OFF))
        assertEquals(activity.getString(R.string.car_hotspot_is_off) + "\n" +
            activity.getString(R.string.wireless_startup_retries_exhausted), stage.text.toString())
        assertEquals(0, budget().retries)
        assertFalse(ReflectionHelpers.getField(activity, "reconnectScheduled"))
        assertEquals(View.VISIBLE, retry.visibility)
    }

    private data class Retries(val logWithoutTimes: List<String>, val used: Int)

    private fun retries(status: CarPlayStatus.Failed): Retries {
        cleanup()
        setup()
        val log = File.createTempFile("retries", ".log", activity.filesDir)
        ReflectionHelpers.setField(activity, "sessionLog", SessionLogFile(log))
        repeat(6) { generation ->
            ReflectionHelpers.setField(activity, "restartGeneration", generation)
            ReflectionHelpers.setField(activity, "reconnectScheduled", false)
            report(generation, status)
        }
        assertTrue(ReflectionHelpers.getField<SessionLogFile>(activity, "sessionLog").awaitIdle(2_000))
        return Retries(log.readLines().map { it.substringAfter("  ") }, budget().retries)
    }

    @Test fun aHotspotCauseLeavesTheRetriesAndTheLogAsTheyWere() {
        val notReady = retries(hotspotNotReady)
        assertEquals(5, notReady.used)
        assertTrue(notReady.toString(), notReady.logWithoutTimes.any { "retrying in" in it })
        assertEquals(notReady, retries(hotspotNotReady.copy(knownCause = ConnectionFailureCause.HOTSPOT_INTERFACE_NOT_FOUND)))
        val off = retries(carHotspotOff)
        assertTrue(off.toString(), off.logWithoutTimes.any { "wireless startup recovery stopped" in it })
        assertEquals(off, retries(carHotspotOff.copy(knownCause = ConnectionFailureCause.CAR_HOTSPOT_OFF)))
    }

    @Test fun staleGenerationUserDisconnectMenuAndDifferentOwnerCannotSchedule() {
        report(1)
        assertEquals(0, budget().retries)
        ReflectionHelpers.setField(activity, "menuOpen", true)
        report()
        assertEquals(0, budget().retries)
        ReflectionHelpers.setField(activity, "menuOpen", false)
        ReflectionHelpers.getField<AtomicBoolean>(activity, "shuttingDown").set(true)
        report()
        assertEquals(0, budget().retries)
        ReflectionHelpers.getField<AtomicBoolean>(activity, "shuttingDown").set(false)
        ReflectionHelpers.setField(CarPlayBackgroundSession, "owner", Any())
        report()
        assertEquals(0, budget().retries)
    }
}
