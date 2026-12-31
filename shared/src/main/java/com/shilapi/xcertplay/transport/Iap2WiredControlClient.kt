package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.iap2.message.Iap2CarPlayMessages
import com.shilapi.xcertplay.iap2.message.Iap2ControlMessages
import com.shilapi.xcertplay.iap2.session.Iap2Session
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import com.shilapi.xcertplay.mfi.Iap2MfiAuthenticationClient
import com.shilapi.xcertplay.orchestration.WiredStartAgain
import com.shilapi.xcertplay.orchestration.WiredStartSessionState
import java.net.Inet6Address
import java.net.InetAddress

/**
 * The wired LIVI control sequence after a CSM channel is ready:
 * Identification, MFi, power announcement, five update subscriptions, then CarPlay availability.
 *
 * The caller retains ownership of [session]. While [run] is active it is the only receiver and
 * forwards each non-availability CSM frame to [onIncoming]; it neither opens NCM nor implements
 * an AirPlay receiver.
 */
class Iap2WiredControlClient(
    private val session: Iap2Session,
    private val mfi: Iap2MfiAuthenticationClient,
) {
    fun run(
        identification: Iap2IdentificationConfig,
        endpoint: Iap2WiredCarPlayEndpoint,
        availableCurrentMilliAmps: Int,
        timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
        locationProvider: Iap2LocationProvider? = null,
        vehicleStatusProvider: VehicleStatusProvider? = null,
        onIncoming: (Iap2Frame) -> Unit = {},
        onProgress: (String) -> Unit = {},
        nanoTime: () -> Long = System::nanoTime,
        startSessionAgain: (WiredStartSessionState) -> StartAgain = { StartAgain.DONE },
    ): Iap2WiredControlResult {
        require(availableCurrentMilliAmps in 0..0xffff) {
            "availableCurrentMilliAmps must be in 0..65535"
        }
        require(timeoutMillis == NO_TIMEOUT_MILLIS || timeoutMillis in 1..MAX_TIMEOUT_MILLIS) {
            "timeoutMillis must be in 1..$MAX_TIMEOUT_MILLIS or NO_TIMEOUT_MILLIS"
        }

        val deadlineNanos = Iap2ControlDeadline(timeoutMillis)
        val identified = identification.withVehicleStatusFrom(vehicleStatusProvider)
        if (identified.vehicleStatusEnabled != identification.vehicleStatusEnabled) {
            onProgress("iap2 no battery reading: not declaring an electric vehicle")
        }
        Iap2IdentificationClient(session).identify(identified, requireRemaining(deadlineNanos), onProgress)
        onProgress("iap2 identification accepted")
        var stage = Iap2WiredControlStage.IDENTIFIED
        mfi.run(session, requireRemaining(deadlineNanos), onProgress)
        stage = Iap2WiredControlStage.AUTHENTICATED
        onProgress("iap2 authentication accepted")
        deadlineNanos.authenticated()

        send(powerSourceUpdate(availableCurrentMilliAmps), deadlineNanos)
        for (subscription in subscriptions()) send(subscription, deadlineNanos)
        stage = Iap2WiredControlStage.SUBSCRIBED
        onProgress("iap2 power/subscriptions sent availableCurrentMa=$availableCurrentMilliAmps")

        var forwardedFrames = 0
        val rxLog = Iap2RxLog()
        var startState: WiredStartSessionState? = null
        var startAgainDone = false
        val location = Iap2LocationReporter(locationProvider, onProgress)
        val vehicleStatus = Iap2VehicleStatusReporter(vehicleStatusProvider, onProgress)
        val routeGuidanceRefresh = Iap2RouteGuidanceRefresh()
        try {
            while (true) {
                val remaining = remainingMillis(deadlineNanos)
                if (remaining == 0L) {
                    return Iap2WiredControlResult(
                        Iap2WiredControlTerminal.TIMED_OUT,
                        stage,
                        forwardedFrames,
                        startState?.totalSent ?: 0,
                    )
                }
                routeGuidanceRefresh.retryIfDue()?.let { attempt ->
                    send(Iap2ControlMessages.startRouteGuidanceUpdates(), deadlineNanos)
                    onProgress("iap2 tx=0x5200 start-route-guidance-updates retry count=$attempt")
                }
                location.tick { send(it, deadlineNanos) }
                vehicleStatus.tick { send(it, deadlineNanos) }
                var startAgainPending = false
                val currentState = startState
                if (!startAgainDone && currentState != null && stage == Iap2WiredControlStage.CARPLAY_START_SENT) {
                    when (startSessionAgain(currentState)) {
                        StartAgain.WAIT -> startAgainPending = true
                        StartAgain.DONE -> startAgainDone = true
                        StartAgain.SEND_CLOSED_LINK -> {
                            send(carPlayStartSession(endpoint), deadlineNanos)
                            val now = nanoTime()
                            val nextState = currentState.copy(
                                lastSentAtNanos = now,
                                closedLinkRetrySent = true,
                                totalSent = currentState.totalSent + 1,
                            )
                            startState = nextState
                            onProgress(START_SESSION_CLOSED_LINK_AGAIN_PROGRESS)
                            startAgainPending = !nextState.openLinkRetrySent &&
                                nextState.totalSent < WiredStartAgain.MAX_TOTAL_SENDS
                        }
                        StartAgain.SEND_OPEN_LINK -> {
                            send(carPlayStartSession(endpoint), deadlineNanos)
                            val now = nanoTime()
                            startState = currentState.copy(
                                lastSentAtNanos = now,
                                openLinkRetrySent = true,
                                totalSent = currentState.totalSent + 1,
                            )
                            startAgainDone = true
                            onProgress(START_SESSION_AGAIN_PROGRESS)
                        }
                    }
                }
                val basePollTimeout = vehicleStatus.pollTimeout(location.pollTimeout(remaining)).let {
                    if (startAgainPending) minOf(it, START_AGAIN_POLL_MILLIS) else it
                }
                val pollTimeout = minOf(
                    basePollTimeout,
                    routeGuidanceRefresh.pollTimeoutMillis()?.coerceAtLeast(1L) ?: Long.MAX_VALUE,
                )
                val incoming = session.recv(pollTimeout)
                if (incoming == null) {
                    if (session.isClosed) {
                        return Iap2WiredControlResult(
                            Iap2WiredControlTerminal.CHANNEL_CLOSED,
                            stage,
                            forwardedFrames,
                            startState?.totalSent ?: 0,
                        )
                    }
                    if (remainingMillis(deadlineNanos) == 0L) {
                        return Iap2WiredControlResult(
                            Iap2WiredControlTerminal.TIMED_OUT,
                            stage,
                            forwardedFrames,
                            startState?.totalSent ?: 0,
                        )
                    }
                    continue
                }

                if (routeGuidanceRefresh.onReceivedMessage(incoming.messageId)) {
                    onProgress("iap2 route-guidance-update seen; 0x5200 retries stopped")
                }

                when (incoming.messageId) {
                    CARPLAY_AVAILABILITY -> {
                        onProgress("iap2 rx=0x4300 carplay-availability")
                        onProgress(carPlayAvailabilitySummary(incoming.payload))
                        val previous = startState
                        val replies = previous?.availabilityReplies ?: 0
                        val total = previous?.totalSent ?: 0
                        if (!carPlayAvailabilityReplyAllowed(replies, MAX_CARPLAY_START_SESSION_SENDS) ||
                            total >= WiredStartAgain.MAX_TOTAL_SENDS
                        ) {
                            onProgress("iap2 0x4301 ignored: maximum CarPlay StartSession sends reached")
                        } else if (previous != null &&
                            nanoTime() - previous.lastSentAtNanos < WiredStartAgain.QUIET_MILLIS * 1_000_000L
                        ) {
                            onProgress("iap2 0x4301 ignored: duplicate availability during quiet period")
                        } else {
                            send(carPlayStartSession(endpoint), deadlineNanos)
                            val now = nanoTime()
                            stage = Iap2WiredControlStage.CARPLAY_START_SENT
                            startState = WiredStartSessionState(
                                firstSentAtNanos = previous?.firstSentAtNanos ?: now,
                                lastSentAtNanos = now,
                                availabilityReplies = replies + 1,
                                closedLinkRetrySent = previous?.closedLinkRetrySent ?: false,
                                openLinkRetrySent = previous?.openLinkRetrySent ?: false,
                                totalSent = total + 1,
                            )
                            onProgress("iap2 tx=0x4301 carplay-start-session")
                        }
                    }

                    Iap2LocationMessages.START_LOCATION_INFORMATION, Iap2LocationMessages.STOP_LOCATION_INFORMATION -> {
                        location.handle(incoming) { send(it, deadlineNanos) }
                    }

                    Iap2VehicleStatus.START_VEHICLE_STATUS_UPDATES, Iap2VehicleStatus.STOP_VEHICLE_STATUS_UPDATES -> {
                        vehicleStatus.handle(incoming) { send(it, deadlineNanos) }
                    }

                    Iap2DeviceTime.DEVICE_TIME_UPDATE -> {
                        Iap2DeviceTime.recordFrame(incoming, onProgress)
                    }

                    else -> {
                        rxLog.line(incoming.messageId)?.let(onProgress)
                        onIncoming(incoming)
                        forwardedFrames++
                    }
                }
            }
        } finally {
            locationProvider?.stop()
        }
    }

    private fun send(frame: Iap2Frame, deadlineNanos: Iap2ControlDeadline) {
        session.send(frame, requireRemaining(deadlineNanos))
    }

    /** Asked while a session is awaited after `carplay-start-session`; see WiredStartAgain. */
    enum class StartAgain { WAIT, SEND_CLOSED_LINK, SEND_OPEN_LINK, DONE }

    companion object {
        const val NO_TIMEOUT_MILLIS = Long.MAX_VALUE
        const val START_SESSION_AGAIN_PROGRESS =
            "iap2 tx=0x4301 carplay-start-session again: no AirPlay connection since the USB network opened"
        const val START_SESSION_CLOSED_LINK_AGAIN_PROGRESS =
            "iap2 tx=0x4301 carplay-start-session-closed-link-again"
        internal const val MAX_CARPLAY_START_SESSION_SENDS = WiredStartAgain.MAX_AVAILABILITY_REPLIES
        private const val START_AGAIN_POLL_MILLIS = 500L
        private const val CARPLAY_AVAILABILITY = 0x4300
        private const val CARPLAY_START_SESSION = 0x4301
        private const val DEFAULT_TIMEOUT_MILLIS = 60_000L
        private const val MAX_TIMEOUT_MILLIS = 24 * 60 * 60 * 1_000L
        private const val MAX_RECV_TIMEOUT_MILLIS = 5 * 60 * 1_000L
        private const val NANOS_PER_MILLISECOND = 1_000_000L

        /** Exact LIVI wired PowerSourceUpdate encoding: current and the charge-if-powered flag. */
        fun powerSourceUpdate(availableCurrentMilliAmps: Int): Iap2Frame =
            Iap2ControlMessages.powerSourceUpdate(availableCurrentMilliAmps, charging = true)

        /** Exact five subscription requests emitted by LIVI's wired bring-up. */
        fun subscriptions(): List<Iap2Frame> = Iap2ControlMessages.subscriptions()

        /** Builds the wired-only CarPlayStartSession message; no NCM or AirPlay socket is opened. */
        fun carPlayStartSession(endpoint: Iap2WiredCarPlayEndpoint): Iap2Frame =
            Iap2CarPlayMessages.startSession(
                wiredIpv6Addresses = endpoint.ipv6Addresses,
                airPlayPort = endpoint.airPlayPort,
                deviceIdentifier = endpoint.deviceIdentifier,
                publicKey = endpoint.publicKey,
                sourceVersion = endpoint.sourceVersion,
            )

        fun carPlayAvailabilitySummary(payload: ByteArray): String {
            return try {
                val availability = Iap2CarPlayMessages.availability(payload).wired
                val available = availability?.available
                val transport = availability?.identifier
                "iap2 4300 wiredAvailable=$available usbTransport=${transport ?: "none"}"
            } catch (error: Exception) {
                "iap2 4300 decode failed: ${error.message}"
            }
        }

        private fun requireRemaining(deadlineNanos: Iap2ControlDeadline): Long = remainingMillis(deadlineNanos).also {
            if (it == 0L) throw IphoneUsbException.TimedOut("Timed out during wired iAP2 control bring-up")
        }

        private fun remainingMillis(deadlineNanos: Iap2ControlDeadline): Long = deadlineNanos.remainingMillis()

    }
}

/** A configured wired AirPlay endpoint; configuration does not claim that either service is live. */
class Iap2WiredCarPlayEndpoint(
    ipv6Addresses: List<String>,
    val airPlayPort: Int,
    val publicKey: String,
    val sourceVersion: String,
    val deviceIdentifier: String? = null,
) {
    /** A stable copy so a caller cannot mutate a validated endpoint before it is encoded. */
    val ipv6Addresses: List<String> = ipv6Addresses.toList()

    init {
        require(ipv6Addresses.isNotEmpty()) { "At least one wired IPv6 address is required" }
        require(ipv6Addresses.all(::isIpv6Literal)) { "Every wired address must be an IPv6 text literal" }
        require(airPlayPort in 1..65535) { "airPlayPort must be in 1..65535" }
        require(publicKey.isNotEmpty()) { "publicKey is required and must not be empty" }
        require(sourceVersion.isNotEmpty()) { "sourceVersion is required and must not be empty" }
        require('\u0000' !in publicKey) { "publicKey must not contain U+0000" }
        require('\u0000' !in sourceVersion) { "sourceVersion must not contain U+0000" }
        deviceIdentifier?.let {
            require(it.isNotEmpty()) { "deviceIdentifier is optional, but must not be empty when provided" }
            require('\u0000' !in it) { "deviceIdentifier must not contain U+0000" }
        }
    }

    private companion object {
        fun isIpv6Literal(value: String): Boolean {
            if (value.contains('%') || '\u0000' in value || !value.contains(':')) return false
            return try {
                InetAddress.getByName(value) is Inet6Address
            } catch (_: Exception) {
                false
            }
        }
    }
}

enum class Iap2WiredControlStage {
    IDENTIFIED,
    AUTHENTICATED,
    SUBSCRIBED,
    CARPLAY_START_SENT,
}

enum class Iap2WiredControlTerminal { CHANNEL_CLOSED, TIMED_OUT }

/** End state of the control loop only; it is not evidence of NCM or AirPlay availability. */
data class Iap2WiredControlResult(
    val terminal: Iap2WiredControlTerminal,
    val stage: Iap2WiredControlStage,
    val forwardedFrames: Int,
    val carPlayStartSessionsSent: Int,
)

/** Pure cap decision for 0x4300 replies, kept out of the loop so it can be tested directly. */
internal fun carPlayAvailabilityReplyAllowed(replies: Int, cap: Int): Boolean = replies < cap
