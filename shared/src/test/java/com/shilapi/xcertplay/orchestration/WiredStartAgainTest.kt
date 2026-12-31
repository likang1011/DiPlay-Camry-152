package com.shilapi.xcertplay.orchestration

import com.shilapi.xcertplay.transport.Iap2WiredControlClient.StartAgain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WiredStartAgainTest {
    private val second = 1_000_000_000L

    private fun state(
        firstSent: Long = 0L,
        lastSent: Long = firstSent,
        availabilityReplies: Int = 1,
        closedRetry: Boolean = false,
        openRetry: Boolean = false,
        totalSent: Int = availabilityReplies + (if (closedRetry) 1 else 0) + (if (openRetry) 1 else 0),
    ) = WiredStartSessionState(
        firstSentAtNanos = firstSent,
        lastSentAtNanos = lastSent,
        availabilityReplies = availabilityReplies,
        closedLinkRetrySent = closedRetry,
        openLinkRetrySent = openRetry,
        totalSent = totalSent,
    )

    private fun decide(
        now: Long,
        opened: Long?,
        state: WiredStartSessionState = state(),
        active: Boolean = false,
        tcpAccepted: Boolean = false,
        tried: Boolean = false,
    ) = WiredStartAgain.decide(now, state, opened, active, tcpAccepted, tried)

    @Test fun closedLinkWaitsUntil18sThenSendsClosedLinkRetryOnce() {
        assertEquals(StartAgain.WAIT, decide(now = 17 * second, opened = null))
        assertEquals(StartAgain.SEND_CLOSED_LINK, decide(now = 18 * second, opened = null))
        // Once sent, still WAIT for the link to open so Stage 2 remains available.
        assertEquals(StartAgain.WAIT, decide(now = 25 * second, opened = null, state = state(lastSent = 18 * second, closedRetry = true)))
    }

    @Test fun repeatedAvailabilityAt17sSuppressesDense18sClosedLinkRetry() {
        val afterSecondAvailability = state(lastSent = 17 * second, availabilityReplies = 2, totalSent = 2)
        assertEquals(StartAgain.WAIT, decide(now = 18 * second, opened = null, state = afterSecondAvailability))
    }

    @Test fun closedLinkRetryAt18sEnforces10sCooldownBeforeOpenLinkRetry() {
        val afterClosedRetry = state(lastSent = 18 * second, closedRetry = true, totalSent = 2)
        // Link opens at 18.4 s: 2 s after link open (20.4 s) must NOT fire because only 2.4 s passed since 18 s send.
        assertEquals(StartAgain.WAIT, decide(now = 20_400_000_000L, opened = 18_400_000_000L, state = afterClosedRetry))
        assertEquals(StartAgain.WAIT, decide(now = 27_999_000_000L, opened = 18_400_000_000L, state = afterClosedRetry))
        // At 28.0 s (10 s since 18 s send and > 2 s since link open), Stage 2 fires once.
        assertEquals(StartAgain.SEND_OPEN_LINK, decide(now = 28 * second, opened = 18_400_000_000L, state = afterClosedRetry))
    }

    @Test fun singleSendStillUsesFast2sOpenLinkRetry() {
        assertEquals(StartAgain.WAIT, decide(now = 21 * second, opened = 20 * second))
        assertEquals(StartAgain.SEND_OPEN_LINK, decide(now = 22 * second, opened = 20 * second))
    }

    @Test fun linkOpenBeforeFirstSendWaits10s() {
        val s = state(firstSent = 5 * second, lastSent = 5 * second)
        assertEquals(StartAgain.WAIT, decide(now = 15 * second - 1, opened = 3 * second, state = s))
        assertEquals(StartAgain.SEND_OPEN_LINK, decide(now = 15 * second, opened = 3 * second, state = s))
    }

    @Test fun tcpSynOrAcceptOrSessionOrHardCapStopsAllRetries() {
        assertEquals(StartAgain.DONE, decide(now = 28 * second, opened = 20 * second, tried = true))
        assertEquals(StartAgain.DONE, decide(now = 28 * second, opened = 20 * second, tcpAccepted = true))
        assertEquals(StartAgain.DONE, decide(now = 28 * second, opened = null, active = true))
        val capped = state(availabilityReplies = 3, closedRetry = false, openRetry = false, totalSent = 4)
        assertEquals(StartAgain.DONE, decide(now = 40 * second, opened = 20 * second, state = capped))
    }

    @Test fun openLinkRetryEligibilityMatchesWatchdogHoldContract() {
        assertTrue(WiredStartAgain.canStillSendOpenLinkRetry(state(), false, false, false))
        assertTrue(WiredStartAgain.canStillSendOpenLinkRetry(state(closedRetry = true), false, false, false))
        assertFalse(WiredStartAgain.canStillSendOpenLinkRetry(state(openRetry = true), false, false, false))
        assertFalse(WiredStartAgain.canStillSendOpenLinkRetry(state(totalSent = 4), false, false, false))
        assertFalse(WiredStartAgain.canStillSendOpenLinkRetry(state(), false, true, false))
        assertFalse(WiredStartAgain.canStillSendOpenLinkRetry(state(), true, false, false))
        assertFalse(WiredStartAgain.canStillSendOpenLinkRetry(state(), false, false, true))
    }
}
