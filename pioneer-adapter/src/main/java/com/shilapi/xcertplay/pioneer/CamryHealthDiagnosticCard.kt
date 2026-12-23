package com.shilapi.xcertplay.pioneer

import java.io.File

/**
 * One-screen Camry 8.5G health diagnostic summary & bounded <=10 MB ring log writer.
 * Kept free of :shared imports to preserve the acyclic :shared -> :pioneer-adapter DAG.
 */
data class CamryHealthSnapshot(
    val audioModeKey: String,
    val hudModeName: String,
    val instrumentMediaActive: Boolean,
    val currentFps: Float,
    val p95DecodeMs: Float,
    val cpuLoadPercent: Int,
    val pssMemoryMb: Int,
    val heavyOemAppsDetected: List<String>,
) {
    fun formatSummaryLine(timestampMs: Long): String =
        "ts=$timestampMs audio=$audioModeKey hud=$hudModeName iqt=$instrumentMediaActive " +
            "fps=${"%.1f".format(currentFps)} p95ms=${"%.1f".format(p95DecodeMs)} " +
            "cpu=$cpuLoadPercent% pss=${pssMemoryMb}MB heavy=${heavyOemAppsDetected.joinToString(",")}"
}

class BoundedSummaryRingLog(
    private val logFile: File,
    private val maxBytes: Long = MAX_LOG_BYTES,
) {
    @Synchronized
    fun appendLine(line: String) {
        logFile.parentFile?.mkdirs()
        if (logFile.exists() && logFile.length() >= maxBytes) {
            val existing = logFile.readText(Charsets.UTF_8)
            val tail = existing.takeLast((maxBytes / 2).toInt())
            logFile.writeText(tail, Charsets.UTF_8)
        }
        logFile.appendText(line + "\n", Charsets.UTF_8)
    }

    companion object {
        const val MAX_LOG_BYTES = 10L * 1024L * 1024L
    }
}
