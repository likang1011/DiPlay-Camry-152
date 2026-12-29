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
}
