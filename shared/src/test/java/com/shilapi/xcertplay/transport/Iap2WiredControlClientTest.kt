package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.iap2.body.Iap2BodyReader
import com.shilapi.xcertplay.iap2.wire.Iap2ParameterList
import com.shilapi.xcertplay.orchestration.WiredStartAgain
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2WiredControlClientTest {
    @Test
    fun carPlayStartSessionNestsAddressesInsideWiredAttributes() {
        val frame = Iap2WiredControlClient.carPlayStartSession(endpoint())

        assertEquals(0x4301, frame.messageId)
        val outer = Iap2BodyReader.of(frame).list()
        val wired = outer.single { it.id == 0 }
        val addresses = Iap2ParameterList.parse(wired.payload).asList()
        assertEquals(1, addresses.size)
        assertEquals(0, addresses.single().id)
        assertArrayEquals("fe80::2\u0000".encodeToByteArray(), addresses.single().payload)
    }

    @Test
    fun powerSourceUpdateOffersTheConfiguredChargingCurrent() {
        listOf(2400, 1500, 500).forEach { milliAmps ->
            val frame = Iap2WiredControlClient.powerSourceUpdate(milliAmps)

            assertEquals(0xae03, frame.messageId)
            val current = Iap2BodyReader.of(frame).list().single { it.id == 0 }.payload
            assertArrayEquals(byteArrayOf((milliAmps shr 8).toByte(), milliAmps.toByte()), current)
        }
    }

    @Test fun availabilityReplyIsAllowedOnlyBelowTheCap() {
        val cap = Iap2WiredControlClient.MAX_CARPLAY_START_SESSION_SENDS
        assertTrue(carPlayAvailabilityReplyAllowed(0, cap))
        assertTrue(carPlayAvailabilityReplyAllowed(cap - 1, cap))
        assertFalse(carPlayAvailabilityReplyAllowed(cap, cap))
        assertFalse(carPlayAvailabilityReplyAllowed(cap + 1, cap))
    }

    @Test fun repeatedCarPlayAvailabilityIsCappedAtMaximumAvailabilityReplies() {
        val cap = Iap2WiredControlClient.MAX_CARPLAY_START_SESSION_SENDS
        var now = 0L
        val flood = cap * 4
        val traces = mutableListOf<String>()
        val progress = mutableListOf<String>()
        val session = Iap2ControlClientTestHarness.scriptedSession(flood) { traces += it }
        val result = Iap2WiredControlClient(session, Iap2ControlClientTestHarness.fakeMfi()).run(
            identification = identification(),
            endpoint = endpoint(),
            availableCurrentMilliAmps = 1500,
            timeoutMillis = 500L,
            onProgress = { progress += it },
            nanoTime = { now.also { now += 2_000_000_000L } },
        )
        assertEquals(cap, traces.count { it.startsWith("IAP2 TX [test] 0x4301") })
        assertEquals(cap, result.carPlayStartSessionsSent)
        assertEquals(
            flood - cap,
            progress.count { "ignored: maximum CarPlay StartSession sends reached" in it },
        )
    }

    @Test fun availabilityFloodPlusOpenLinkRetryRespectsTotalHardCapOfFour() {
        val cap = Iap2WiredControlClient.MAX_CARPLAY_START_SESSION_SENDS
        var now = 0L
        val flood = cap * 4
        val traces = mutableListOf<String>()
        val progress = mutableListOf<String>()
        val session = Iap2ControlClientTestHarness.scriptedSession(flood) { traces += it }
        val result = Iap2WiredControlClient(session, Iap2ControlClientTestHarness.fakeMfi()).run(
            identification = identification(),
            endpoint = endpoint(),
            availableCurrentMilliAmps = 1500,
            timeoutMillis = 500L,
            onProgress = { progress += it },
            nanoTime = { now.also { now += 2_000_000_000L } },
            startSessionAgain = { Iap2WiredControlClient.StartAgain.SEND_OPEN_LINK },
        )
        assertEquals(1, progress.count { it == Iap2WiredControlClient.START_SESSION_AGAIN_PROGRESS })
        assertEquals(WiredStartAgain.MAX_TOTAL_SENDS, traces.count { it.startsWith("IAP2 TX [test] 0x4301") })
        assertEquals(WiredStartAgain.MAX_TOTAL_SENDS, result.carPlayStartSessionsSent)
    }

    @Test fun burstDoesNotSpendReplySlotsBeforeTwoSeconds() {
        val session = Iap2ControlClientTestHarness.scriptedSession(4) { }
        var now = 0L
        var received = 0
        val times = listOf(0L, 1L, 1_999_999_999L, 2_000_000_000L)
        val result = Iap2WiredControlClient(session, Iap2ControlClientTestHarness.fakeMfi()).run(
            identification = identification(), endpoint = endpoint(), availableCurrentMilliAmps = 1500,
            timeoutMillis = 500L, nanoTime = { now },
            onProgress = { if (it.startsWith("iap2 rx=0x4300")) now = times[received++] },
        )
        assertEquals(2, result.carPlayStartSessionsSent)
    }

    private fun identification(): Iap2IdentificationConfig = Iap2IdentificationConfig(
        name = "wired",
        modelIdentifier = "wired",
        manufacturer = "test",
        serialNumber = "1",
        firmwareVersion = "1.0",
        hardwareVersion = "1.0",
        carPlayUsbInterfaceNumber = 4,
    )

    private fun endpoint(): Iap2WiredCarPlayEndpoint = Iap2WiredCarPlayEndpoint(
        ipv6Addresses = listOf("fe80::2"),
        airPlayPort = 7000,
        deviceIdentifier = "02:00:00:00:00:02",
        publicKey = "abcd",
        sourceVersion = "1.0",
    )
}
