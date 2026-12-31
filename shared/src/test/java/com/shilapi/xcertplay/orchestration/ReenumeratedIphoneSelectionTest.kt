package com.shilapi.xcertplay.orchestration

import org.junit.Assert.assertEquals
import org.junit.Test

class ReenumeratedIphoneSelectionTest {
    private val snapshot = ReenumerationTargetSnapshot(
        targetDeviceName = "/dev/bus/usb/001/004",
        targetSerial = "SERIAL-A",
        otherDeviceNamesBefore = setOf("/dev/bus/usb/001/002"),
        startedAtMillis = 10_000L,
    )

    @Test fun conflictingSerialCannotWinByReusedNodeOrUniqueNewName() {
        for (node in listOf(snapshot.targetDeviceName, "/new")) {
            val other = listOf(ReenumerationCandidate(node, "SERIAL-B"))
            assertEquals(ReenumerationDecision.KeepLooking, ReenumeratedIphoneSelection.select(snapshot, other, 1))
            assertEquals(ReenumerationDecision.TimedOut, ReenumeratedIphoneSelection.select(snapshot, other, 30_000))
        }
    }

    @Test fun unreadableSerialStillAllowsSingleNewNode() {
        val device = ReenumerationCandidate("/new", null)
        assertEquals(ReenumerationDecision.AdoptNewNode("/new", "unique-newcomer"),
            ReenumeratedIphoneSelection.select(snapshot, listOf(device), 1))
    }

    @Test fun matchesBySerialAcrossNewNode() {
        val decision = ReenumeratedIphoneSelection.select(
            snapshot = snapshot,
            current = listOf(
                ReenumerationCandidate("/dev/bus/usb/001/002", "SERIAL-B"),
                ReenumerationCandidate("/dev/bus/usb/001/005", "SERIAL-A"),
            ),
            elapsedMillis = 10_000L,
        )
        assertEquals(ReenumerationDecision.AdoptNewNode("/dev/bus/usb/001/005", "serial-match"), decision)
    }

    @Test fun rechecksSameNodeWhenStillListedWithoutSerial() {
        val noSerial = snapshot.copy(targetSerial = null)
        val decision = ReenumeratedIphoneSelection.select(
            snapshot = noSerial,
            current = listOf(ReenumerationCandidate("/dev/bus/usb/001/004", null)),
            elapsedMillis = 10_000L,
        )
        assertEquals(ReenumerationDecision.RecheckSameNode("/dev/bus/usb/001/004"), decision)
    }

    @Test fun neverAdoptsPreExistingSecondIphoneWhenTargetDisappears() {
        val noSerial = snapshot.copy(targetSerial = null)
        val onlyB = listOf(ReenumerationCandidate("/dev/bus/usb/001/002", null))
        assertEquals(
            ReenumerationDecision.KeepLooking,
            ReenumeratedIphoneSelection.select(noSerial, onlyB, elapsedMillis = 12_000L),
        )
        assertEquals(
            ReenumerationDecision.TimedOut,
            ReenumeratedIphoneSelection.select(noSerial, onlyB, elapsedMillis = 30_000L),
        )
    }

    @Test fun adoptsUniqueNewcomerWhenPreExistingDeviceRemains() {
        val noSerial = snapshot.copy(targetSerial = null)
        val decision = ReenumeratedIphoneSelection.select(
            snapshot = noSerial,
            current = listOf(
                ReenumerationCandidate("/dev/bus/usb/001/002", null),
                ReenumerationCandidate("/dev/bus/usb/001/005", null),
            ),
            elapsedMillis = 14_000L,
        )
        assertEquals(ReenumerationDecision.AdoptNewNode("/dev/bus/usb/001/005", "unique-newcomer"), decision)
    }

    @Test fun refusesToGuessWhenMultipleUnknownNewcomersAppear() {
        val noSerial = snapshot.copy(targetSerial = null)
        val decision = ReenumeratedIphoneSelection.select(
            snapshot = noSerial,
            current = listOf(
                ReenumerationCandidate("/dev/bus/usb/001/005", null),
                ReenumerationCandidate("/dev/bus/usb/001/006", null),
            ),
            elapsedMillis = 14_000L,
        )
        assertEquals(
            ReenumerationDecision.Ambiguous(listOf("/dev/bus/usb/001/005", "/dev/bus/usb/001/006")),
            decision,
        )
    }
}
