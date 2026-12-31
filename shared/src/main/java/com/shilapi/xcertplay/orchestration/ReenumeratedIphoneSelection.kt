package com.shilapi.xcertplay.orchestration

/**
 * Snapshot of the USB bus captured right before requesting a CarPlay mode transition.
 * Used when a head unit drops or delays ACTION_USB_DEVICE_ATTACHED after re-enumeration.
 */
internal data class ReenumerationTargetSnapshot(
    val targetDeviceName: String,
    val targetSerial: String?,
    val otherDeviceNamesBefore: Set<String>,
    val startedAtMillis: Long,
)

internal data class ReenumerationCandidate(
    val deviceName: String,
    val serial: String?,
)

internal sealed interface ReenumerationDecision {
    /** Same USB node name is still present; re-request permission on it. */
    data class RecheckSameNode(val deviceName: String) : ReenumerationDecision

    /** Target returned under a new USB node name without an attach broadcast. */
    data class AdoptNewNode(val deviceName: String, val reason: String) : ReenumerationDecision

    /** Target is not back yet; keep polling until [POLL_TIMEOUT_MILLIS]. */
    data object KeepLooking : ReenumerationDecision

    /** Multiple unknown new devices appeared; refuse to guess blindly. */
    data class Ambiguous(val deviceNames: List<String>) : ReenumerationDecision

    /** Polling window expired; return to passive waiting for USB_DEVICE_ATTACHED. */
    data object TimedOut : ReenumerationDecision
}

/**
 * Identity-safe target selection for re-enumerated wired iPhones.
 * Never falls back to `discover().firstOrNull()` when another iPhone was already on the bus.
 */
internal object ReenumeratedIphoneSelection {
    const val POLL_TIMEOUT_MILLIS = 30_000L

    fun select(
        snapshot: ReenumerationTargetSnapshot,
        current: List<ReenumerationCandidate>,
        elapsedMillis: Long,
    ): ReenumerationDecision {
        // 1. Strong match by readable serial when available.
        val serial = snapshot.targetSerial?.takeIf { it.isNotBlank() }
        if (serial != null) {
            val serialMatches = current.filter { it.serial == serial }
            if (serialMatches.size == 1) {
                val match = serialMatches.single()
                return if (match.deviceName == snapshot.targetDeviceName) {
                    ReenumerationDecision.RecheckSameNode(match.deviceName)
                } else {
                    ReenumerationDecision.AdoptNewNode(match.deviceName, "serial-match")
                }
            }
            if (serialMatches.size > 1) {
                return ReenumerationDecision.Ambiguous(serialMatches.map { it.deviceName })
            }
        }

        // 2. Original USB node is still listed (unanswered transition or same-node recovery).
        // A known serial mismatch cannot be overridden by a reused node or a sole newcomer.
        val eligible = current.filter { serial == null || it.serial.isNullOrBlank() || it.serial == serial }
        if (eligible.any { it.deviceName == snapshot.targetDeviceName }) {
            return ReenumerationDecision.RecheckSameNode(snapshot.targetDeviceName)
        }

        // 3. Exclude devices that were already on the bus before the transition began.
        val newcomers = eligible.filter { it.deviceName !in snapshot.otherDeviceNamesBefore }
        return when {
            newcomers.size == 1 -> ReenumerationDecision.AdoptNewNode(newcomers.single().deviceName, "unique-newcomer")
            newcomers.size > 1 -> ReenumerationDecision.Ambiguous(newcomers.map { it.deviceName })
            elapsedMillis >= POLL_TIMEOUT_MILLIS -> ReenumerationDecision.TimedOut
            else -> ReenumerationDecision.KeepLooking
        }
    }
}
