package com.shilapi.xcertplay

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.hud.InterruptedTrip
import com.shilapi.xcertplay.hud.ResumeAction
import java.util.Calendar

internal enum class ChoiceKeyAction { MOVE, CONFIRM, CANCEL }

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
    private const val PROMPT_TIMEOUT_MS = 15_000L

    var port: AmapTripPort? = null
    internal var clock: () -> Long = { SystemClock.elapsedRealtime() }

    private val handler = Handler(Looper.getMainLooper())
    private var retrying = false
    private var handled: String? = null
    @Volatile private var prompt: AlertDialog? = null
    private var selection = 0
    private var pendingSnapshot: AmapTripPort.Snapshot? = null
    private var pendingAction: ResumeAction? = null
    private var pendingFailed = false
    private var pendingDeadlineMs = 0L

    private val timeout = Runnable { expirePendingPrompt() }

    fun disconnected() { retrying = true }
    fun connected() {
        retrying = false
        clearPending()
    }

    fun pause(activity: Activity) {
        val current = prompt ?: return
        if (current.ownerActivity !== activity) return
        // Dismiss temporarily without discarding the pending recovery choice or resetting its deadline.
        prompt = null
        current.setOnCancelListener(null)
        current.dismiss()
    }

    private fun clearPending() {
        handler.removeCallbacks(timeout)
        pendingSnapshot = null
        pendingAction = null
        pendingFailed = false
        pendingDeadlineMs = 0L
        val current = prompt
        prompt = null
        current?.setOnCancelListener(null)
        current?.dismiss()
    }

    private fun expirePendingPrompt() {
        val snap = pendingSnapshot
        val wasFailed = pendingFailed
        clearPending()
        if (snap != null && wasFailed) deliverDecision(snap, continueRoute = false)
    }

    private fun deliverDecision(snapshot: AmapTripPort.Snapshot, continueRoute: Boolean) {
        val adapter = port ?: return
        if (adapter.latest() != snapshot || adapter.hasNewTask(snapshot.id)) return
        if (continueRoute) adapter.recalculate(snapshot.id) else adapter.cruise()
    }

    fun check(activity: Activity, failed: Boolean = false) {
        if (activity.isFinishing || activity.isDestroyed || prompt != null) return
        val adapter = port ?: return

        val existing = pendingSnapshot
        val existingAction = pendingAction
        if (existing != null && existingAction != null) {
            val remaining = pendingDeadlineMs - clock()
            if (remaining <= 0L) {
                expirePendingPrompt()
            } else {
                showPrompt(activity, existing, existingAction, pendingFailed, remaining)
            }
            return
        }

        if (failed && !retrying) return
        val snapshot = adapter.latest() ?: return
        if (handled == snapshot.id) return
        val trip = snapshot.trip
        val now = System.currentTimeMillis()
        val then = Calendar.getInstance().apply { timeInMillis = trip.stoppedAt }
        val today = Calendar.getInstance().apply { timeInMillis = now }
        val overnight = then.get(Calendar.YEAR) != today.get(Calendar.YEAR) ||
            then.get(Calendar.DAY_OF_YEAR) != today.get(Calendar.DAY_OF_YEAR)
        val action = trip.decide(
            now,
            overnight,
            adapter.hasNewTask(snapshot.id),
            retrying,
            failed,
            snapshot.clockValid,
        )
        when (action) {
            ResumeAction.RECONNECT, ResumeAction.IGNORE, ResumeAction.HISTORY -> return
            ResumeAction.CRUISE -> {
                handled = snapshot.id
                adapter.cruise()
            }
            ResumeAction.AUTO -> {
                handled = snapshot.id
                deliverDecision(snapshot, continueRoute = true)
            }
            ResumeAction.ASK, ResumeAction.ASK_WITH_DURATION -> {
                handled = snapshot.id
                selection = 0
                pendingSnapshot = snapshot
                pendingAction = action
                pendingFailed = failed
                pendingDeadlineMs = clock() + PROMPT_TIMEOUT_MS
                showPrompt(activity, snapshot, action, failed, PROMPT_TIMEOUT_MS)
            }
        }
    }

    private fun showPrompt(
        activity: Activity,
        snapshot: AmapTripPort.Snapshot,
        action: ResumeAction,
        failed: Boolean,
        remainingMs: Long,
    ) {
        val now = System.currentTimeMillis()
        val trip = snapshot.trip
        val age = if (snapshot.clockValid && now >= trip.stoppedAt && trip.stoppedAt > 0) {
            val minutes = (now - trip.stoppedAt) / 60_000L
            runCatching { activity.getString(R.string.camry_recovery_parked_minutes, minutes) }
                .getOrDefault("停车 $minutes 分钟")
        } else {
            activity.localized(R.string.camry_recovery_parked_unknown, "停车时间未知")
        }
        val title = if (action == ResumeAction.ASK) trip.destination else "${trip.destination} · $age"
        val items = arrayOf(
            activity.localized(R.string.camry_recovery_continue, "继续导航"),
            activity.localized(R.string.camry_recovery_cruise_only, "仅巡航"),
        )
        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setSingleChoiceItems(items, selection) { _, i -> selection = i }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val pickContinue = selection == 0
                clearPending()
                deliverDecision(snapshot, pickContinue)
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                clearPending()
                if (failed) deliverDecision(snapshot, continueRoute = false)
            }
            .setOnCancelListener {
                clearPending()
                if (failed) deliverDecision(snapshot, continueRoute = false)
            }
            .setOnKeyListener { _, _, event -> key(event) }
            .create()
        dialog.setOwnerActivity(activity)
        dialog.setOnDismissListener {
            if (prompt === dialog) prompt = null
        }
        prompt = dialog
        dialog.show()
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, remainingMs)
    }

    fun key(event: KeyEvent): Boolean {
        val dialog = prompt ?: return false
        val action = choiceKey(event) ?: return false
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) handler.post {
            if (prompt !== dialog) return@post
            when (action) {
                ChoiceKeyAction.MOVE -> {
                    selection = 1 - selection
                    dialog.listView.setItemChecked(selection, true)
                }
                ChoiceKeyAction.CONFIRM -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                ChoiceKeyAction.CANCEL -> dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            }
        }
        return true
    }

    private fun Activity.localized(resId: Int, fallback: String): String =
        runCatching { getString(resId) }.getOrDefault(fallback)
}

internal fun choiceKey(event: KeyEvent): ChoiceKeyAction? = when (event.keyCode) {
    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> ChoiceKeyAction.MOVE
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> ChoiceKeyAction.CONFIRM
    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> ChoiceKeyAction.CANCEL
    else -> when {
        CarPlayMediaButton.isPioneerModeKey(event.keyCode, event.scanCode, event.deviceId) -> ChoiceKeyAction.CONFIRM
        CarPlayMediaButton.pioneerWiredSeek(event.keyCode, event.scanCode, event.deviceId) != null -> ChoiceKeyAction.MOVE
        else -> null
    }
}
