package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenericReconnectBudgetTest {
    @Test fun briefSessionDoesNotResetAttemptsAndStopsAtLimit() {
        val budget = GenericReconnectBudget(maxAttempts = 3, stableSessionMillis = 60_000L)
        repeat(3) { index ->
            assertFalse(budget.isExhausted())
            budget.recordAttempt()
            budget.onSessionActive(index * 10_000L + 1_000L)
            budget.onLoss(index * 10_000L + 5_000L)
        }
        assertEquals(3, budget.attempts)
        assertTrue(budget.isExhausted())
    }

    @Test fun stableSessionResetsAttempts() {
        val budget = GenericReconnectBudget(maxAttempts = 3, stableSessionMillis = 60_000L)
        budget.recordAttempt()
        budget.recordAttempt()
        budget.onSessionActive(10_000L)
        budget.onLoss(70_000L)
        assertEquals(0, budget.attempts)
        assertFalse(budget.isExhausted())
    }

    @Test fun explicitResetClearsExhaustedBudget() {
        val budget = GenericReconnectBudget(maxAttempts = 2)
        budget.recordAttempt()
        budget.recordAttempt()
        assertTrue(budget.isExhausted())
        budget.reset()
        assertEquals(0, budget.attempts)
        assertFalse(budget.isExhausted())
    }
}
