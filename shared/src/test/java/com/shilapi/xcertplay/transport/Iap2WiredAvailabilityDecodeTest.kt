package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2WiredAvailabilityDecodeTest {
    @Test fun aMalformedAvailabilityBodyIsReportedInsteadOfEndingTheControlLoop() {
        val summary = Iap2WiredControlClient.carPlayAvailabilitySummary(byteArrayOf(0))
        assertTrue(summary, summary.startsWith("iap2 4300 decode failed:"))
    }

    @Test fun aParameterLengthPastTheBodyIsReportedInsteadOfEndingTheControlLoop() {
        val summary = Iap2WiredControlClient.carPlayAvailabilitySummary(byteArrayOf(0, 8, 0, 0))
        assertTrue(summary, summary.startsWith("iap2 4300 decode failed:"))
    }

    @Test fun aMalformedTransportIdentifierIsReportedInsteadOfEndingTheWirelessLoop() {
        val diagnostic = Iap2WirelessControlClient.deviceTransportIdentifierDiagnostic(
            Iap2Frame(0x4e0e, byteArrayOf(0, 8, 0, 0)),
        )
        assertTrue(diagnostic, diagnostic.startsWith("iap2 rx=0x4e0e device-transport-identifier decode=failed"))
    }

    @Test fun burstControlQueueLimitsKeepOneMiBByteBudget() {
        assertEquals(1_024, Iap2LinkChannel.MAX_PENDING_CONTROLS)
        assertEquals(1_048_576, Iap2LinkChannel.MAX_PENDING_CONTROL_BYTES)
        assertEquals(1_024, Iap2CsmChannel.MAX_PENDING_FRAMES)
        assertEquals(1_048_576, Iap2CsmChannel.MAX_PENDING_FRAME_BYTES)
    }
}
