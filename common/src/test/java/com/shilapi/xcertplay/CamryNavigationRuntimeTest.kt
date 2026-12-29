package com.shilapi.xcertplay

import android.app.Activity
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import com.shilapi.xcertplay.hud.CamryGuidance
import com.shilapi.xcertplay.hud.InterruptedTrip
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25], manifest = Config.NONE)
class CamryNavigationRuntimeTest {
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun cruiseDoesNotCompeteAndKeysAreReturnedAfterChoice() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val runtime = CamryNavigationRuntime
        try {
            runtime.attach(activity)
            runtime.resume(activity)
            runtime.phoneRoute(true)
            val packet = Intent("AUTONAVI_STANDARD_BROADCAST_SEND").putExtra("KEY_TYPE", 10001)
            activity.sendBroadcast(packet)
            idle()
            val ok = KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)
            assertFalse(runtime.key(ok))
            activity.sendBroadcast(packet.putExtra("ICON", 2).putExtra("ROUTE_ALL_DIS", 800)
                .putExtra("ROUTE_REMAIN_DIS", 500))
            idle()
            assertFalse(runtime.yieldsToMap())
            assertTrue(runtime.key(ok))
            idle()
            assertTrue(runtime.yieldsToMap())
            assertTrue(CamryGuidance.suppressPhone)
            assertFalse(runtime.key(ok))
            runtime.mapRoute(false)
            assertFalse(CamryGuidance.suppressPhone)
            assertTrue(runtime.directAllowed())
        } finally {
            runtime.pause(activity)
            runtime.detach()
            idle()
            controller.pause().stop().destroy()
        }
    }

    @Test fun reconnectBeforeTakeoverAndProtectANewerTask() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        var newTask = false
        var deliveries = 0
        val snapshot = AmapTripPort.Snapshot("a", InterruptedTrip("目的地", true, System.currentTimeMillis()), true)
        CamryRecovery.port = object : AmapTripPort {
            override fun latest() = snapshot
            override fun hasNewTask(id: String) = newTask
            override fun recalculate(id: String) { deliveries++ }
            override fun cruise() { deliveries++ }
            override fun audioState(fullScreenCruise: Boolean, formalRoute: Boolean, phoneSelected: Boolean) {}
        }
        try {
            CamryRecovery.disconnected()
            CamryRecovery.check(activity)
            val confirm = KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)
            assertFalse(CamryRecovery.key(confirm))
            CamryRecovery.check(activity, failed = true)
            assertTrue(CamryRecovery.key(confirm))
            newTask = true
            idle()
            assertEquals(0, deliveries)
        } finally {
            CamryRecovery.connected()
            CamryRecovery.port = null
            controller.pause().stop().destroy()
        }
    }

    @Test fun coldStartUnknownReleasesDirectWriteAndActiveAmapExpires() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val runtime = CamryNavigationRuntime
        var now = 1_000L
        runtime.configureMonitorForTest(
            com.shilapi.xcertplay.hud.AmapRouteMonitor(
                activeTimeoutMs = 30_000L,
                staleConfirmMs = 3_000L,
                unknownGraceMs = 2_000L,
            ),
            customClock = { now },
        )
        try {
            runtime.attach(activity)
            runtime.resume(activity)
            runtime.phoneRoute(true)
            assertFalse(runtime.directAllowed())
            now = 3_000L
            runtime.evaluateMonitor()
            assertTrue(runtime.directAllowed())
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.IDLE, runtime.snapshot().amapState)

            // Amap becomes active and wins ownership, then stops broadcasting -> STALE -> IDLE.
            runtime.mapRoute(true)
            idle()
            val ok = KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)
            assertTrue(runtime.key(ok))
            idle()
            assertTrue(runtime.yieldsToMap())
            assertTrue(CamryGuidance.suppressPhone)

            now = 33_000L
            runtime.evaluateMonitor()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.STALE, runtime.snapshot().amapState)
            assertTrue(runtime.snapshot().hadConfirmedActive)
            assertFalse(runtime.directAllowed())

            // Night mode (38) or background (4) during STALE must NOT drop confirmed active AMap at +3s.
            activity.sendBroadcast(
                Intent(CamryNavigationRuntime.AMAP_SEND_ACTION)
                    .putExtra("KEY_TYPE", CamryNavigationRuntime.KEY_TYPE_AUTO_STATUS)
                    .putExtra("EXTRA_STATE", CamryNavigationRuntime.AMAP_STATE_NIGHT_MODE),
            )
            idle()
            now = 36_000L
            runtime.evaluateMonitor()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.STALE, runtime.snapshot().amapState)
            assertTrue(runtime.yieldsToMap())
            assertFalse(runtime.directAllowed())
            assertEquals(CamryNavigationRuntime.AMAP_STATE_NIGHT_MODE, runtime.snapshot().lastAutoStatusCode)

            // After highway-safe ceiling (180s from last active evidence), AMap expires cleanly.
            now = 183_000L
            runtime.evaluateMonitor()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.IDLE, runtime.snapshot().amapState)
            assertFalse(runtime.yieldsToMap())
            assertFalse(CamryGuidance.suppressPhone)
            assertTrue(runtime.directAllowed())
            assertEquals("amap_stale_expired", runtime.snapshot().directAllowReason)
        } finally {
            runtime.pause(activity)
            runtime.detach()
            runtime.configureMonitorForTest()
            idle()
            controller.pause().stop().destroy()
        }
    }

    @Test fun pauseDoesNotCancelPendingRouteChoiceAndResumeRestoresIt() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val runtime = CamryNavigationRuntime
        var now = 1_000L
        runtime.configureMonitorForTest(customClock = { now })
        try {
            runtime.attach(activity)
            runtime.resume(activity)
            runtime.phoneRoute(true)
            runtime.mapRoute(true)
            idle()
            // Transient pause (e.g. reverse camera) must NOT forfeit the pending choice.
            runtime.pause(activity)
            idle()
            now = 5_000L
            runtime.resume(activity)
            idle()
            val ok = KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)
            assertTrue(runtime.key(ok))
            idle()
            assertTrue(runtime.yieldsToMap())
        } finally {
            runtime.pause(activity)
            runtime.detach()
            runtime.configureMonitorForTest()
            idle()
            controller.pause().stop().destroy()
        }
    }

    @Test fun probeSends10061ToAmapAndActiveResponse8RefreshesFromUnknownAndStale() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val app = activity.application
        val runtime = CamryNavigationRuntime
        var now = 1_000L
        runtime.configureMonitorForTest(
            com.shilapi.xcertplay.hud.AmapRouteMonitor(
                activeTimeoutMs = 30_000L,
                staleConfirmMs = 3_000L,
                unknownGraceMs = 2_000L,
            ),
            customClock = { now },
        )
        try {
            runtime.attach(activity)
            runtime.resume(activity)
            shadowOf(app).clearBroadcastIntents()

            // Cold start UNKNOWN -> phone starts -> must broadcast KEY_TYPE=10061 (NOT 10019) to AMap.
            runtime.phoneRoute(true)
            idle()
            val probes1 = shadowOf(app).broadcastIntents.filter { it.action == CamryNavigationRuntime.AMAP_RECV_ACTION }
            assertEquals(1, probes1.size)
            assertEquals(CamryBootService.MAP, probes1[0].`package`)
            assertEquals(CamryNavigationRuntime.KEY_TYPE_QUERY_LAST_AUTO_STATUS, probes1[0].getIntExtra("KEY_TYPE", -1))
            assertFalse(runtime.directAllowed())

            // AMap replies 10019 EXTRA_STATE=8 -> refreshes to ACTIVE and enters arbitration.
            activity.sendBroadcast(
                Intent(CamryNavigationRuntime.AMAP_SEND_ACTION)
                    .putExtra("KEY_TYPE", CamryNavigationRuntime.KEY_TYPE_AUTO_STATUS)
                    .putExtra("EXTRA_STATE", CamryNavigationRuntime.AMAP_STATE_NAVI_START)
                    .putExtra("EXTRA_STATUS_DETAILS", -1),
            )
            idle()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.ACTIVE, runtime.snapshot().amapState)
            assertTrue(runtime.snapshot().amapActive)
            assertFalse(runtime.directAllowed())

            // User chooses AMap.
            val ok = KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)
            assertTrue(runtime.key(ok))
            idle()
            assertTrue(runtime.yieldsToMap())
            assertTrue(CamryGuidance.suppressPhone)

            // 30s silence -> STALE -> sends a fresh 10061 probe.
            shadowOf(app).clearBroadcastIntents()
            now = 31_000L
            runtime.evaluateMonitor()
            idle()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.STALE, runtime.snapshot().amapState)
            val probes2 = shadowOf(app).broadcastIntents.filter { it.action == CamryNavigationRuntime.AMAP_RECV_ACTION }
            assertEquals(1, probes2.size)
            assertEquals(CamryNavigationRuntime.KEY_TYPE_QUERY_LAST_AUTO_STATUS, probes2[0].getIntExtra("KEY_TYPE", -1))

            // 1s later AMap responds EXTRA_STATE=8 -> STALE refreshes back to ACTIVE and resets 30s timer.
            now = 32_000L
            activity.sendBroadcast(
                Intent(CamryNavigationRuntime.AMAP_SEND_ACTION)
                    .putExtra("KEY_TYPE", CamryNavigationRuntime.KEY_TYPE_AUTO_STATUS)
                    .putExtra("EXTRA_STATE", CamryNavigationRuntime.AMAP_STATE_NAVI_START)
                    .putExtra("EXTRA_STATUS_DETAILS", -1),
            )
            idle()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.ACTIVE, runtime.snapshot().amapState)
            assertTrue(runtime.yieldsToMap())
            assertFalse(runtime.key(ok)) // No duplicate RouteChoice dialog.

            // Past original 3s stale deadline and up to 29_999ms after refresh -> still ACTIVE.
            now = 61_999L
            runtime.evaluateMonitor()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.ACTIVE, runtime.snapshot().amapState)
            assertTrue(runtime.yieldsToMap())

            // Never broadcasts 10047 auto-mute or 10010 stop-guide in this round.
            val allRecvKeys = shadowOf(app).broadcastIntents
                .filter { it.action == CamryNavigationRuntime.AMAP_RECV_ACTION }
                .map { it.getIntExtra("KEY_TYPE", -1) }
            assertFalse(allRecvKeys.contains(10047))
            assertFalse(allRecvKeys.contains(10010))
        } finally {
            runtime.pause(activity)
            runtime.detach()
            runtime.configureMonitorForTest()
            idle()
            controller.pause().stop().destroy()
        }
    }

    @Test fun dayNightLifecycleAndUnknownStatesNeverTerminateOrFabricateNavigation() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val runtime = CamryNavigationRuntime
        var now = 1_000L
        runtime.configureMonitorForTest(customClock = { now })
        val ignoredStates = listOf(
            CamryNavigationRuntime.AMAP_STATE_DAY_MODE,
            CamryNavigationRuntime.AMAP_STATE_NIGHT_MODE,
            3, 4, 49, 50, 51, 3033, // Activity lifecycle
            25, // Cruise stop
            10, 11, 12, // Simulation navigation
            305, 306, 307, // Yaw rerouting
            48, 415, // GPS located/unlocated
            -1, 9999, // Missing EXTRA_STATE (e.g. cross-map 10019) or unknown
        )
        try {
            runtime.attach(activity)
            runtime.resume(activity)
            runtime.phoneRoute(true)
            now = 4_000L
            runtime.evaluateMonitor()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.IDLE, runtime.snapshot().amapState)
            assertTrue(runtime.directAllowed())

            // While IDLE: ignored states must NOT fabricate a formal AMap route or steal CarPlay HUD.
            for (state in ignoredStates) {
                activity.sendBroadcast(
                    Intent(CamryNavigationRuntime.AMAP_SEND_ACTION)
                        .putExtra("KEY_TYPE", CamryNavigationRuntime.KEY_TYPE_AUTO_STATUS)
                        .putExtra("EXTRA_STATE", state),
                )
            }
            idle()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.IDLE, runtime.snapshot().amapState)
            assertFalse(runtime.snapshot().amapActive)
            assertTrue(runtime.directAllowed())

            // While ACTIVE (AMap owns HUD): day/night, lifecycle, cruise and unknown states must NOT end AMap.
            runtime.mapRoute(true)
            idle()
            assertTrue(runtime.key(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)))
            idle()
            assertTrue(runtime.yieldsToMap())
            for (state in ignoredStates) {
                activity.sendBroadcast(
                    Intent(CamryNavigationRuntime.AMAP_SEND_ACTION)
                        .putExtra("KEY_TYPE", CamryNavigationRuntime.KEY_TYPE_AUTO_STATUS)
                        .putExtra("EXTRA_STATE", state),
                )
            }
            idle()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.ACTIVE, runtime.snapshot().amapState)
            assertTrue(runtime.snapshot().amapActive)
            assertTrue(runtime.yieldsToMap())

            // While STALE: ignored states must NOT immediately end navigation before the 3s confirm window.
            now = 34_000L
            runtime.evaluateMonitor()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.STALE, runtime.snapshot().amapState)
            for (state in listOf(37, 38, 4, 51, -1, 9999)) {
                activity.sendBroadcast(
                    Intent(CamryNavigationRuntime.AMAP_SEND_ACTION)
                        .putExtra("KEY_TYPE", CamryNavigationRuntime.KEY_TYPE_AUTO_STATUS)
                        .putExtra("EXTRA_STATE", state),
                )
            }
            idle()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.STALE, runtime.snapshot().amapState)
            assertTrue(runtime.yieldsToMap())
            assertFalse(runtime.directAllowed())
        } finally {
            runtime.pause(activity)
            runtime.detach()
            runtime.configureMonitorForTest()
            idle()
            controller.pause().stop().destroy()
        }
    }

    @Test fun explicitEndStates39And308And9EndAmapAndDuplicateOrDelayedBroadcastsStaySafe() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val runtime = CamryNavigationRuntime
        var now = 1_000L
        runtime.configureMonitorForTest(customClock = { now })
        try {
            runtime.attach(activity)
            runtime.resume(activity)
            runtime.phoneRoute(true)

            // Cold start UNKNOWN -> explicit 9 immediately transitions to ENDED without waiting 2s grace.
            activity.sendBroadcast(
                Intent(CamryNavigationRuntime.AMAP_SEND_ACTION)
                    .putExtra("KEY_TYPE", CamryNavigationRuntime.KEY_TYPE_AUTO_STATUS)
                    .putExtra("EXTRA_STATE", CamryNavigationRuntime.AMAP_STATE_NAVI_STOP),
            )
            idle()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.ENDED, runtime.snapshot().amapState)
            assertTrue(runtime.directAllowed())

            // Verify 39 (arrived destination) and 308 (mid-route exit) each end ACTIVE AMap cleanly.
            for (endCode in listOf(
                CamryNavigationRuntime.AMAP_STATE_ARRIVED_DESTINATION,
                CamryNavigationRuntime.AMAP_STATE_NAVI_GUIDE_EXIT,
                CamryNavigationRuntime.AMAP_STATE_NAVI_STOP,
            )) {
                now += 1_000L
                activity.sendBroadcast(
                    Intent(CamryNavigationRuntime.AMAP_SEND_ACTION)
                        .putExtra("KEY_TYPE", CamryNavigationRuntime.KEY_TYPE_AUTO_STATUS)
                        .putExtra("EXTRA_STATE", CamryNavigationRuntime.AMAP_STATE_NAVI_START),
                )
                // Duplicate active broadcast must not break arbitration or duplicate choice.
                activity.sendBroadcast(
                    Intent(CamryNavigationRuntime.AMAP_SEND_ACTION)
                        .putExtra("KEY_TYPE", CamryNavigationRuntime.KEY_TYPE_AUTO_STATUS)
                        .putExtra("EXTRA_STATE", CamryNavigationRuntime.AMAP_STATE_NAVI_START),
                )
                idle()
                assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.ACTIVE, runtime.snapshot().amapState)
                assertTrue(runtime.key(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)))
                idle()
                assertTrue(runtime.yieldsToMap())

                // Explicit end + duplicate delayed end broadcast -> releases back to CarPlay idempotently.
                activity.sendBroadcast(
                    Intent(CamryNavigationRuntime.AMAP_SEND_ACTION)
                        .putExtra("KEY_TYPE", CamryNavigationRuntime.KEY_TYPE_AUTO_STATUS)
                        .putExtra("EXTRA_STATE", endCode),
                )
                activity.sendBroadcast(
                    Intent(CamryNavigationRuntime.AMAP_SEND_ACTION)
                        .putExtra("KEY_TYPE", CamryNavigationRuntime.KEY_TYPE_AUTO_STATUS)
                        .putExtra("EXTRA_STATE", endCode),
                )
                idle()
                assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.ENDED, runtime.snapshot().amapState)
                assertFalse(runtime.yieldsToMap())
                assertTrue(runtime.directAllowed())
            }

            // Verify explicit cruise (24) and app exit (2) release ACTIVE AMap immediately.
            for (idleCode in listOf(
                CamryNavigationRuntime.AMAP_STATE_CRUISE_START,
                CamryNavigationRuntime.AMAP_STATE_APP_EXIT,
            )) {
                now += 1_000L
                activity.sendBroadcast(
                    Intent(CamryNavigationRuntime.AMAP_SEND_ACTION)
                        .putExtra("KEY_TYPE", CamryNavigationRuntime.KEY_TYPE_AUTO_STATUS)
                        .putExtra("EXTRA_STATE", CamryNavigationRuntime.AMAP_STATE_NAVI_START),
                )
                idle()
                assertTrue(runtime.key(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)))
                idle()
                assertTrue(runtime.yieldsToMap())
                activity.sendBroadcast(
                    Intent(CamryNavigationRuntime.AMAP_SEND_ACTION)
                        .putExtra("KEY_TYPE", CamryNavigationRuntime.KEY_TYPE_AUTO_STATUS)
                        .putExtra("EXTRA_STATE", idleCode),
                )
                idle()
                assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.IDLE, runtime.snapshot().amapState)
                assertFalse(runtime.yieldsToMap())
                assertTrue(runtime.directAllowed())
            }

            // Crash/silence expiry after highway-safe ceiling followed by delayed EXTRA_STATE=8 re-enters arbitration.
            now += 1_000L
            runtime.mapRoute(true)
            idle()
            assertTrue(runtime.key(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)))
            idle()
            assertTrue(runtime.yieldsToMap())

            now += 30_000L
            runtime.evaluateMonitor()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.STALE, runtime.snapshot().amapState)
            now += 3_000L
            runtime.evaluateMonitor()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.STALE, runtime.snapshot().amapState)
            now += 147_000L
            runtime.evaluateMonitor()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.IDLE, runtime.snapshot().amapState)
            assertTrue(runtime.directAllowed())

            // Delayed 10019(8) arrives after expiry -> CarPlay keeps ownership until user confirms choice.
            now += 2_000L
            activity.sendBroadcast(
                Intent(CamryNavigationRuntime.AMAP_SEND_ACTION)
                    .putExtra("KEY_TYPE", CamryNavigationRuntime.KEY_TYPE_AUTO_STATUS)
                    .putExtra("EXTRA_STATE", CamryNavigationRuntime.AMAP_STATE_NAVI_START),
            )
            idle()
            assertEquals(com.shilapi.xcertplay.hud.AmapRouteState.ACTIVE, runtime.snapshot().amapState)
            assertFalse(runtime.yieldsToMap())
            assertFalse(runtime.directAllowed())
        } finally {
            runtime.pause(activity)
            runtime.detach()
            runtime.configureMonitorForTest()
            idle()
            controller.pause().stop().destroy()
        }
    }
}
