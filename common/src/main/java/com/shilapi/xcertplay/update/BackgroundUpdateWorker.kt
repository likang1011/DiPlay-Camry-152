package com.shilapi.xcertplay.update

import android.content.Context

internal object BackgroundUpdatePolicy {
    /** A stored but inactive session is connecting or recovering. Active sessions are safe. */
    fun connectionBusy(hasSession: Boolean, active: Boolean): Boolean = hasSession && !active
}

/**
 * Pure-offline Camry build: WorkManager and background online update checks are intentionally
 * disabled so cold start never initializes SQLite or background polling threads.
 */
internal object BackgroundUpdateScheduler {
    fun schedule(@Suppress("UNUSED_PARAMETER") context: Context) {
        // Pure offline build: no-op.
    }
}
