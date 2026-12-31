package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundAdoptionRetryBudgetTest {
    @Test fun stopsAfterDeadlineOrMaxRetriesAndResetsCleanly() {
        val budget = BackgroundAdoptionRetryBudget(timeoutMillis = 30_000L, maxRetries = 60)
        assertTrue(budget.canRetry(1_000L))
        assertEquals(1, budget.retries)
        assertTrue(budget.canRetry(30_999L))
        assertEquals(2, budget.retries)
        assertFalse(budget.canRetry(31_000L))

        assertTrue(budget.exhausted)
        assertFalse(budget.canRetry(32_000L))
        assertEquals(2, budget.retries)
        budget.reset()
        assertFalse(budget.exhausted)
        assertEquals(0, budget.retries)
        repeat(60) { index ->
            assertTrue(budget.canRetry(100_000L + index * 100L))
        }
        assertFalse(budget.canRetry(106_000L))
    }
}
