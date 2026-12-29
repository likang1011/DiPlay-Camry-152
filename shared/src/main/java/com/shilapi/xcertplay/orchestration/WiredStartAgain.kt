package com.shilapi.xcertplay.orchestration

import com.shilapi.xcertplay.transport.Iap2WiredControlClient.StartAgain

/**
 * Unified send-state and dual-stage retry decision for wired `carplay-start-session` (`0x4301`).
 *
 * Keeps passive `0x4300` replies and proactive retries inside one shared clock and hard cap:
 * - Passive `0x4300` replies are capped at [MAX_AVAILABILITY_REPLIES] (3).
 * - All sources together are hard-capped at [MAX_TOTAL_SENDS] (4) and update [lastSentAtNanos].
 * - Stage 1 (closed NCM link): at most one proactive resend after [CLOSED_LINK_QUIET_MILLIS]
 *   (18 s) since the last send, only when no repeated `0x4300` reply was already sent. Does not
 *   rearm [WiredStartWatchdog] so a deadlocked closed link still times out at 45 s.
 * - Stage 2 (opened NCM link): at most one proactive resend after [QUIET_MILLIS] (2 s) since link
 *   open (or [OPEN_LINK_QUIET_MILLIS] 10 s if the link opened before the first send). When a
 *   prior retry or repeated `0x4300` reply was already sent ([totalSent] > 1), also enforces
 *   [POST_RETRY_COOLDOWN_MILLIS] (10 s) since [lastSentAtNanos] so the iPhone finishes its own
 *   ~7 s attempt and IPv6 NDP before another `0x4301` goes out.
 */
data class WiredStartSessionState(
    val firstSentAtNanos: Long,
    val lastSentAtNanos: Long,
    val availabilityReplies: Int,
    val closedLinkRetrySent: Boolean,
    val openLinkRetrySent: Boolean,
    val totalSent: Int,
)

internal object WiredStartAgain {
    /** How long the iPhone may stay silent on a newly opened link before the first retry. */
    const val QUIET_MILLIS = 2_000L

    /** How long it may stay silent after the request on a link that was open first. */
    const val OPEN_LINK_QUIET_MILLIS = 10_000L

    /** How long a closed NCM link may stay down before one proactive resend. */
    const val CLOSED_LINK_QUIET_MILLIS = 18_000L

    /** Minimum observation window after a repeated `0x4301` before an open-link resend fires. */
    const val POST_RETRY_COOLDOWN_MILLIS = 10_000L

    const val MAX_AVAILABILITY_REPLIES = 3
    const val MAX_TOTAL_SENDS = 4

    fun decide(
        nowNanos: Long,
        state: WiredStartSessionState,
        linkOpenedAtNanos: Long?,
        sessionActive: Boolean,
        tcpAccepted: Boolean,
        connectionAttemptSinceStart: Boolean,
    ): StartAgain {
        if (sessionActive || tcpAccepted || connectionAttemptSinceStart || state.totalSent >= MAX_TOTAL_SENDS) {
            return StartAgain.DONE
        }
        if (linkOpenedAtNanos == null) {
            if (state.closedLinkRetrySent || state.availabilityReplies > 1) {
                // No closed-link retry left; still wait for the link to open for Stage 2.
                return if (state.openLinkRetrySent) StartAgain.DONE else StartAgain.WAIT
            }
            return if (elapsedAtLeast(nowNanos - state.lastSentAtNanos, CLOSED_LINK_QUIET_MILLIS)) {
                StartAgain.SEND_CLOSED_LINK
            } else {
                StartAgain.WAIT
            }
        }
        if (state.openLinkRetrySent) return StartAgain.DONE
        val openedBeforeFirst = linkOpenedAtNanos - state.firstSentAtNanos < 0
        val ready = if (openedBeforeFirst) {
            elapsedAtLeast(nowNanos - state.lastSentAtNanos, OPEN_LINK_QUIET_MILLIS)
        } else {
            val linkQuiet = elapsedAtLeast(nowNanos - linkOpenedAtNanos, QUIET_MILLIS)
            val cooldownQuiet = state.totalSent <= 1 ||
                elapsedAtLeast(nowNanos - state.lastSentAtNanos, POST_RETRY_COOLDOWN_MILLIS)
            linkQuiet && cooldownQuiet
        }
        return if (ready) StartAgain.SEND_OPEN_LINK else StartAgain.WAIT
    }

    /** Whether [WiredStartWatchdog] should hold at 30 s up to 45 s for a pending open-link retry. */
    fun canStillSendOpenLinkRetry(
        state: WiredStartSessionState?,
        sessionActive: Boolean,
        tcpAccepted: Boolean,
        connectionAttemptSinceStart: Boolean,
    ): Boolean {
        if (sessionActive || tcpAccepted || connectionAttemptSinceStart) return false
        if (state == null) return false
        return !state.openLinkRetrySent && state.totalSent < MAX_TOTAL_SENDS
    }

    private fun elapsedAtLeast(elapsedNanos: Long, thresholdMillis: Long): Boolean =
        elapsedNanos >= thresholdMillis * NANOS_PER_MILLI

    private const val NANOS_PER_MILLI = 1_000_000L
}
