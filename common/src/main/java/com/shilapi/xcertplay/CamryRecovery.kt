package com.shilapi.xcertplay

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.hud.InterruptedTrip
import com.shilapi.xcertplay.hud.ResumeAction
import java.util.Calendar

/** The integration owns trusted coordinates and persistence, never a road name from a turn frame. */
internal interface AmapTripPort {
    data class Snapshot(val id: String, val trip: InterruptedTrip, val clockValid: Boolean)
    fun latest(): Snapshot?
    fun hasNewTask(id: String): Boolean
    fun recalculate(id: String)
    fun cruise()
    fun audioState(fullScreenCruise: Boolean, formalRoute: Boolean, phoneSelected: Boolean)
}

internal object CamryRecovery {
    var port: AmapTripPort? = null
    private val handler = Handler(Looper.getMainLooper())
    private var retrying = false
    private var handled: String? = null
    @Volatile private var prompt: AlertDialog? = null
    private var selection = 0
    private val timeout = Runnable { prompt?.cancel() }

    fun disconnected() { retrying = true }
    fun connected() {
        retrying = false
        prompt?.dismiss()
    }

    fun pause(activity: Activity) {
        if (prompt?.ownerActivity === activity) prompt?.cancel()
    }

    fun check(activity: Activity, failed: Boolean = false) {
        if (activity.isFinishing || activity.isDestroyed || prompt != null) return
        val adapter = port ?: return
        if (failed && !retrying) return
        val snapshot = adapter.latest() ?: return
        if (handled == snapshot.id) return
        val trip = snapshot.trip
        val now = System.currentTimeMillis()
        val then = Calendar.getInstance().apply { timeInMillis = trip.stoppedAt }
        val today = Calendar.getInstance().apply { timeInMillis = now }
        val overnight = then.get(Calendar.YEAR) != today.get(Calendar.YEAR) ||
            then.get(Calendar.DAY_OF_YEAR) != today.get(Calendar.DAY_OF_YEAR)
        val action = trip.decide(now, overnight, adapter.hasNewTask(snapshot.id),
            retrying, failed, snapshot.clockValid)
        fun deliver(continueRoute: Boolean) {
            if (adapter.latest() != snapshot || adapter.hasNewTask(snapshot.id) || port !== adapter) return
            if (continueRoute) adapter.recalculate(snapshot.id) else adapter.cruise()
        }
        when (action) {
            ResumeAction.RECONNECT, ResumeAction.IGNORE, ResumeAction.HISTORY -> return
            ResumeAction.CRUISE -> { handled = snapshot.id; adapter.cruise() }
            ResumeAction.AUTO -> { handled = snapshot.id; deliver(true) }
            ResumeAction.ASK, ResumeAction.ASK_WITH_DURATION -> {
                handled = snapshot.id
                selection = 0
                val age = if (snapshot.clockValid && now >= trip.stoppedAt && trip.stoppedAt > 0)
                    "停车 " + (now - trip.stoppedAt) / 60000 + " 分钟" else "停车时间未知"
                val title = if (action == ResumeAction.ASK) trip.destination else trip.destination + " · " + age
                val dialog = AlertDialog.Builder(activity).setTitle(title)
                    .setSingleChoiceItems(arrayOf("继续导航", "仅巡航"), 0) { _, i -> selection = i }
                    .setPositiveButton(android.R.string.ok) { _, _ -> deliver(selection == 0) }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> if (failed) deliver(false) }
                    .setOnKeyListener { _, _, event -> key(event) }
                    .create()
                dialog.setOwnerActivity(activity)
                dialog.setOnDismissListener {
                    handler.removeCallbacks(timeout)
                    if (prompt === dialog) prompt = null
                }
                prompt = dialog
                dialog.show()
                handler.postDelayed(timeout, 15_000)
            }
        }
    }

    fun key(event: KeyEvent): Boolean {
        val dialog = prompt ?: return false
        val key = choiceKey(event) ?: return false
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) handler.post {
            if (prompt !== dialog) return@post
            when (key) {
                0 -> { selection = 1 - selection; dialog.listView.setItemChecked(selection, true) }
                1 -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                else -> dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            }
        }
        return true
    }
}

internal fun choiceKey(event: KeyEvent): Int? = when (event.keyCode) {
    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> 0
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> 1
    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> 2
    else -> when {
        CarPlayMediaButton.isPioneerModeKey(event.keyCode, event.scanCode, event.deviceId) -> 1
        CarPlayMediaButton.pioneerWiredSeek(event.keyCode, event.scanCode, event.deviceId) != null -> 0
        else -> null
    }
}
