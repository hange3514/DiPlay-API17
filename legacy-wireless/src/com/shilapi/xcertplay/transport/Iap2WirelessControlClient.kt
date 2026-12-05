package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.iap2.message.Iap2CarPlayMessages
import com.shilapi.xcertplay.iap2.message.Iap2WirelessMessages
import com.shilapi.xcertplay.iap2.message.Iap2WirelessSessionParameters
import com.shilapi.xcertplay.iap2.session.Iap2Session
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import com.shilapi.xcertplay.iap2.wire.Iap2ProtocolException
import com.shilapi.xcertplay.mfi.Iap2MfiAuthenticationClient
import com.shilapi.xcertplay.mfi.Iap2MfiPeerFailure
import java.io.IOException
import kotlin.math.min

/**
 * The wireless LIVI control sequence after a CSM channel is ready:
 * Identification, MFi, the five update subscriptions, then Wi-Fi credentials and the
 * 0x4E0D/0x4E0E Wireless CarPlay transport notifications.
 *
 * The caller retains ownership of [session]. While [run] is active it is the only receiver and
 * forwards each non-control CSM frame to [onIncoming].
 */
class Iap2WirelessControlClient internal constructor(
    private val session: Iap2Session,
    private val mfi: Iap2MfiAuthenticationClient,
    private val nowNanos: () -> Long,
) {
    constructor(session: Iap2Session, mfi: Iap2MfiAuthenticationClient) :
        this(session, mfi, System::nanoTime)

    fun run(
        identification: Iap2IdentificationConfig,
        endpoint: Iap2WirelessCarPlayEndpoint,
        timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
        locationProvider: Iap2LocationProvider? = null,
        vehicleStatusProvider: VehicleStatusProvider? = null,
        onReady: () -> Unit = {},
        beforeStartSession: () -> Unit = {},
        onStartSessionSent: (Iap2StartSessionSent) -> Unit = {},
        onIncoming: (Iap2Frame) -> Unit = {},
        // Evaluated only in the authenticated control loop when the handoff deadline expires.
        // The caller must prove that the current CarPlay session is usable before keeping it alive.
        keepAliveAfterDeadline: () -> Boolean = { false },
        // Only the Bluetooth bootstrap may invite again while waiting for AirPlay TCP.
        canInviteOverBluetooth: (() -> Boolean)? = null,
        onProgress: (String) -> Unit = {},
        alternateEndpoint: Iap2WirelessCarPlayEndpoint? = null,
        // Runs before every permitted 0x5703 response so stale access point credentials can be rejected.
        beforeWifiConfiguration: () -> Unit = {},
        // A first Bluetooth bootstrap needs 0x5703 and 0x4301 before optional updates.
        prioritizeBootstrap: Boolean = false,
        // False is meaningful only when a decoded wireless availability message actually reports it.
        onWirelessAvailabilityChanged: (Boolean) -> Unit = {},
        // A Bluetooth owner may give up this attempt once the phone explicitly declines CarPlay.
        onExplicitBluetoothUnavailable: (() -> Boolean)? = null,
    ): Iap2WirelessControlResult {
        require(timeoutMillis == NO_TIMEOUT_MILLIS || timeoutMillis in 1..MAX_TIMEOUT_MILLIS) {
            "timeoutMillis must be in 1..$MAX_TIMEOUT_MILLIS or NO_TIMEOUT_MILLIS"
        }

        val authenticationDeadline = WirelessControlDeadline.forAuthentication(timeoutMillis)
        val identified = identification.withVehicleStatusFrom(vehicleStatusProvider)
        if (identified.vehicleStatusEnabled != identification.vehicleStatusEnabled) {
            onProgress("iap2 no battery reading: not declaring an electric vehicle")
        }
        try {
            Iap2IdentificationClient(session).identify(identified, authenticationDeadline.requireRemaining(), onProgress)
        } catch (error: IphoneUsbException.TimedOut) {
            throw Iap2WirelessBootstrapPeerFailure(error)
        } catch (error: Iap2IdentificationException.Rejected) {
            throw Iap2WirelessBootstrapPeerFailure(error)
        }
        onProgress("iap2 identification accepted")
        var stage = Iap2WirelessControlStage.IDENTIFIED

        try {
            mfi.run(session, authenticationDeadline.requireRemaining(), onProgress)
        } catch (error: Iap2MfiPeerFailure) {
            throw Iap2WirelessBootstrapPeerFailure(error)
        }
        stage = Iap2WirelessControlStage.AUTHENTICATED
        onProgress("iap2 authentication accepted")

        val deadline = WirelessControlDeadline(timeoutMillis, nowNanos)
        val subscriptions = WirelessBootstrapSubscriptions(prioritizeBootstrap, nowNanos)

        fun sendControl(frame: Iap2Frame) {
            val remaining = deadline.remainingMillis(keepAliveAfterDeadline)
            if (remaining == 0L) {
                throw ControlSendEnded(Iap2WirelessControlTerminal.TIMED_OUT, frame.messageId)
            }
            try {
                session.send(frame, remaining)
            } catch (error: IOException) {
                if (!session.isClosed) throw error
                throw ControlSendEnded(Iap2WirelessControlTerminal.CHANNEL_CLOSED, frame.messageId, error)
            }
        }

        fun sendSubscriptionsIfDue() {
            if (subscriptions.sendIfDue(::sendControl)) {
                stage = later(stage, Iap2WirelessControlStage.SUBSCRIBED)
                onProgress("iap2 subscriptions sent")
            }
        }

        var forwardedFrames = 0
        var wifiConfigurationsSent = 0
        var carPlayStartSessionsSent = 0
        var preTransportWiFiConfigurationsSent = 0
        var postTransportWiFiConfigurationsSent = 0
        var transportNotificationSeen = false
        var wifiConfigurationRequested = false
        var wifiConfigurationRefreshedForRetry = false
        var wirelessCarPlayAvailableSeen = false
        val invitationGate = WirelessBootstrapInvitation(nowNanos)
        var retryAtNanos: Long? = null

        fun result(terminal: Iap2WirelessControlTerminal) = Iap2WirelessControlResult(
            terminal, stage, forwardedFrames, wifiConfigurationsSent, carPlayStartSessionsSent,
            transportNotificationSeen, postTransportWiFiConfigurationsSent, wirelessCarPlayAvailableSeen,
            invitationGate.explicitlyUnavailable,
        )

        fun endExplicitlyUnavailableBootstrap(channelClosed: Boolean): Boolean {
            val onUnavailable = onExplicitBluetoothUnavailable ?: return false
            if (canInviteOverBluetooth == null || carPlayStartSessionsSent != 0) return false
            return invitationGate.tryYieldUnavailable(channelClosed, onUnavailable)
        }
        val location = Iap2LocationReporter(locationProvider, onProgress)
        val vehicleStatus = Iap2VehicleStatusReporter(vehicleStatusProvider, onProgress)

        fun sendWifiConfigurationWithinLimit(): Boolean {
            val sentCount = if (transportNotificationSeen) {
                postTransportWiFiConfigurationsSent
            } else {
                preTransportWiFiConfigurationsSent
            }
            val limit = if (transportNotificationSeen) {
                MAX_POST_TRANSPORT_WIFI_CONFIGURATION_SENDS
            } else {
                MAX_PRE_TRANSPORT_WIFI_CONFIGURATION_SENDS
            }
            if (sentCount >= limit) return false
            beforeWifiConfiguration()
            sendControl(accessoryWiFiConfiguration(endpoint))
            wifiConfigurationsSent++
            subscriptions.onWifiConfigurationQueued()
            if (transportNotificationSeen) {
                postTransportWiFiConfigurationsSent++
                stage = later(stage, Iap2WirelessControlStage.POST_TRANSPORT_WIFI_CONFIG_SENT)
            } else {
                preTransportWiFiConfigurationsSent++
                stage = later(stage, Iap2WirelessControlStage.WIFI_CONFIG_SENT)
            }
            return true
        }

        fun sendCarPlayInvitation(): Boolean {
            if (canInviteOverBluetooth != null &&
                (!invitationGate.wirelessAvailable || session.isClosed || !canInviteOverBluetooth())
            ) return false

            val first = carPlayStartSessionsSent == 0
            val retryEndpoint = alternateEndpoint?.takeIf { !first && canInviteOverBluetooth != null }
            val invitationEndpoint = retryEndpoint ?: endpoint
            beforeStartSession()
            if (canInviteOverBluetooth != null && (session.isClosed || !canInviteOverBluetooth())) return false
            if (retryEndpoint != null && wifiConfigurationRequested && wifiConfigurationsSent > 0 &&
                !wifiConfigurationRefreshedForRetry && sendWifiConfigurationWithinLimit()
            ) {
                // Refresh the already requested configuration before the fallback, as in AllPlay.
                wifiConfigurationRefreshedForRetry = true
                onProgress("iap2 tx=0x5703 accessory-wifi-configuration retry=no-airplay-tcp")
                if (session.isClosed || canInviteOverBluetooth?.invoke() != true) return false
            }
            sendStartSession(
                invitationEndpoint,
                ::sendControl,
                if (first || canInviteOverBluetooth == null) onStartSessionSent else { _ -> },
            )
            stage = later(stage, Iap2WirelessControlStage.CARPLAY_START_SENT)
            carPlayStartSessionsSent++
            subscriptions.onStartSessionQueued()
            if (first && canInviteOverBluetooth != null) {
                retryAtNanos = nowNanos() + START_SESSION_RETRY_NANOS
            }
            onProgress(
                if (first || canInviteOverBluetooth == null) "iap2 tx=0x4301 carplay-start-session"
                else {
                    val addressFamily = retryEndpoint?.ipAddresses?.first()?.let {
                        if (':' in it) " addressFamily=ipv6" else " addressFamily=ipv4"
                    }.orEmpty()
                    "iap2 tx=0x4301 carplay-start-session retry=no-airplay-tcp$addressFamily"
                },
            )
            return true
        }

        fun sendPendingBluetoothInvitation() {
            if (carPlayStartSessionsSent == 0 && invitationGate.shouldInvite() && sendCarPlayInvitation()) {
                invitationGate.invitationSent()
            }
        }

        try {
            onReady()
            while (true) {
                val remaining = deadline.remainingMillis(keepAliveAfterDeadline)
                if (remaining == 0L) return result(Iap2WirelessControlTerminal.TIMED_OUT)
                sendSubscriptionsIfDue()
                location.tick(::sendControl)
                vehicleStatus.tick(::sendControl)
                var pollTimeout = subscriptions.limitPollTimeout(
                    vehicleStatus.pollTimeout(location.pollTimeout(remaining)),
                )
                if (canInviteOverBluetooth != null && onExplicitBluetoothUnavailable != null &&
                    carPlayStartSessionsSent == 0
                ) {
                    pollTimeout = invitationGate.limitPollTimeout(pollTimeout)
                }
                if (deadline.extendedForLiveSession) retryAtNanos = null
                val retryAt = retryAtNanos
                if (retryAt != null && invitationGate.wirelessAvailable) {
                    val remainingNanos = retryAt - nowNanos()
                    if (remainingNanos > 0) {
                        pollTimeout = min(pollTimeout, (remainingNanos + 999_999L) / 1_000_000L)
                    } else if (sendCarPlayInvitation()) {
                        retryAtNanos = null
                    } else {
                        // A provisional TCP connection can close without producing an iAP2 frame.
                        pollTimeout = min(pollTimeout, START_SESSION_RETRY_CHECK_MILLIS)
                    }
                }
                val incoming = try {
                    session.recv(pollTimeout)
                } catch (error: IOException) {
                    if (!session.isClosed) throw error
                    null
                }
                if (incoming == null) {
                    val channelClosed = session.isClosed
                    if (endExplicitlyUnavailableBootstrap(channelClosed)) {
                        return result(Iap2WirelessControlTerminal.WIRELESS_UNAVAILABLE)
                    }
                    if (channelClosed) return result(Iap2WirelessControlTerminal.CHANNEL_CLOSED)
                    if (deadline.remainingMillis(keepAliveAfterDeadline) == 0L) {
                        return result(Iap2WirelessControlTerminal.TIMED_OUT)
                    }
                    continue
                }

                when (incoming.messageId) {
                    REQUEST_ACCESSORY_WIFI_CONFIGURATION -> {
                        onProgress("iap2 rx=0x5702 request-wifi-configuration")
                        wifiConfigurationRequested = true
                        if (sendWifiConfigurationWithinLimit()) {
                            onProgress("iap2 tx=0x5703 accessory-wifi-configuration")
                        } else {
                            onProgress(
                                "iap2 0x5703 ignored: maximum Wi-Fi configuration sends reached",
                            )
                        }
                    }

                    CARPLAY_AVAILABILITY -> {
                        onProgress("iap2 rx=0x4300 carplay-availability")
                        val availability = try {
                            Iap2CarPlayMessages.availability(incoming)
                        } catch (error: Exception) {
                            onProgress("iap2 availability decode=failed failureClass=${error.javaClass.simpleName}")
                            null
                        }
                        if (availability != null) {
                            onProgress(
                                "iap2 availability wired=${availability.wired?.available ?: "unknown"} " +
                                    "wireless=${availability.wireless?.available ?: "unknown"} " +
                                    "themeAssets=${availability.themeAssets?.available ?: "unknown"}",
                            )
                            val available = availability.wireless?.available
                            invitationGate.onAvailabilityRequest(available)
                            if (available != null) onWirelessAvailabilityChanged(invitationGate.wirelessAvailable)
                        }
                        if (canInviteOverBluetooth == null) {
                            sendCarPlayInvitation()
                        } else if (availability != null) {
                            sendPendingBluetoothInvitation()
                        }
                    }

                    WIRELESS_CARPLAY_UPDATE -> {
                        val available = try {
                            Iap2WirelessMessages.wirelessCarPlayAvailability(incoming)
                        } catch (_: Iap2ProtocolException) {
                            onProgress("iap2 rx=0x4e0d wireless-carplay-update decode=failed")
                            null
                        }
                        if (available != null) {
                            invitationGate.onWirelessUpdate(available)
                            onWirelessAvailabilityChanged(invitationGate.wirelessAvailable)
                            if (available) wirelessCarPlayAvailableSeen = true
                            onProgress("iap2 rx=0x4e0d wireless-carplay-update available=$available")
                            // Status never creates a request; it can unblock one already received on 0x4300.
                            if (available && canInviteOverBluetooth != null) sendPendingBluetoothInvitation()
                        }
                    }

                    DEVICE_TRANSPORT_IDENTIFIER_NOTIFICATION -> {
                        transportNotificationSeen = true
                        val identifiers = Iap2WirelessMessages.deviceTransportIdentifier(incoming)
                        stage = later(stage, Iap2WirelessControlStage.TRANSPORT_NOTIFIED)
                        onProgress(
                            "iap2 rx=0x4e0e device-transport-identifier " +
                                "bluetooth=${identifiers.bluetoothMac ?: "none"} " +
                                "usb=${identifiers.usbTransportIdentifier ?: "none"}; " +
                                "resending 0x5703",
                        )
                        if (sendWifiConfigurationWithinLimit()) {
                            onProgress("iap2 tx=0x5703 post-transport accessory-wifi-configuration")
                        } else {
                            onProgress(
                                "iap2 post-transport 0x5703 ignored: " +
                                    "maximum Wi-Fi configuration sends reached",
                            )
                        }
                    }

                    Iap2VehicleStatus.START_VEHICLE_STATUS_UPDATES, Iap2VehicleStatus.STOP_VEHICLE_STATUS_UPDATES -> {
                        vehicleStatus.handle(incoming, ::sendControl)
                    }

                    Iap2LocationMessages.START_LOCATION_INFORMATION,
                    Iap2LocationMessages.STOP_LOCATION_INFORMATION -> {
                        location.handle(incoming, ::sendControl)
                    }

                    else -> {
                        onProgress("iap2 rx=0x${incoming.messageId.toString(16).padStart(4, '0')}")
                        onIncoming(incoming)
                        forwardedFrames++
                    }
                }
                // Check after processing the frame so fresh consent can clear the deadline.
                if (endExplicitlyUnavailableBootstrap(channelClosed = false)) {
                    return result(Iap2WirelessControlTerminal.WIRELESS_UNAVAILABLE)
                }
            }
        } catch (error: ControlSendEnded) {
            val message = error.messageId.toString(16).padStart(4, '0')
            onProgress("iap2 send interrupted: terminal=${error.terminal} messageId=0x$message")
            if (error.terminal == Iap2WirelessControlTerminal.CHANNEL_CLOSED &&
                endExplicitlyUnavailableBootstrap(channelClosed = true)
            ) {
                return result(Iap2WirelessControlTerminal.WIRELESS_UNAVAILABLE)
            }
            return result(error.terminal)
        } finally {
            locationProvider?.stop()
        }
    }

    companion object {
        private const val REQUEST_ACCESSORY_WIFI_CONFIGURATION = 0x5702
        private const val ACCESSORY_WIFI_CONFIGURATION = 0x5703
        private const val CARPLAY_AVAILABILITY = 0x4300
        private const val CARPLAY_START_SESSION = 0x4301
        private const val WIRELESS_CARPLAY_UPDATE = 0x4e0d
        private const val DEVICE_TRANSPORT_IDENTIFIER_NOTIFICATION = 0x4e0e
        const val NO_TIMEOUT_MILLIS = Long.MAX_VALUE
        private const val DEFAULT_TIMEOUT_MILLIS = 60_000L
        private const val MAX_TIMEOUT_MILLIS = 24 * 60 * 60 * 1_000L
        private const val MAX_PRE_TRANSPORT_WIFI_CONFIGURATION_SENDS = 5
        private const val MAX_POST_TRANSPORT_WIFI_CONFIGURATION_SENDS = 2
        private const val START_SESSION_RETRY_NANOS = 4_000_000_000L
        private const val START_SESSION_RETRY_CHECK_MILLIS = 250L

        /** Optional AP hint is independent of the AirPlay receiver identity. */
        fun accessoryWiFiConfiguration(endpoint: Iap2WirelessCarPlayEndpoint): Iap2Frame =
            Iap2WirelessMessages.accessoryWiFiConfiguration(
                ssid = endpoint.ssid,
                passphrase = endpoint.passphrase,
                channel = endpoint.channel,
                securityType = endpoint.security.wireValue,
                bssid = endpoint.accessPointBssid,
            )

        /** Wireless 0x4301 reply carrying the receiver address, port and pairing identity. */
        fun carPlayStartSession(endpoint: Iap2WirelessCarPlayEndpoint): Iap2Frame =
            Iap2CarPlayMessages.startSession(
                wireless = Iap2WirelessSessionParameters(
                    ssid = endpoint.ssid,
                    passphrase = endpoint.passphrase,
                    channel = endpoint.channel,
                    ipAddresses = endpoint.ipAddresses,
                    securityType = endpoint.security.wireValue,
                ),
                airPlayPort = endpoint.airPlayPort,
                deviceIdentifier = endpoint.deviceIdentifier,
                publicKey = endpoint.publicKey,
                sourceVersion = endpoint.sourceVersion,
            )

        private fun later(
            current: Iap2WirelessControlStage,
            next: Iap2WirelessControlStage,
        ): Iap2WirelessControlStage = if (current.ordinal >= next.ordinal) current else next
    }
}

/** Wireless 0x5703 security values. */
enum class Iap2WirelessSecurity(val wireValue: Int) {
    NONE(0),
    WEP(1),
    WPA_WPA2(2),
    WPA3_TRANSITION(3),
    WPA3_ONLY(4),
}

/** Wireless hotspot and AirPlay endpoint sent in 0x5703 and 0x4301. */
class Iap2WirelessCarPlayEndpoint(
    val ssid: String,
    /** Null omits the password field; whether the phone reuses its current hotspot is empirical. */
    val passphrase: String?,
    val channel: Int,
    val security: Iap2WirelessSecurity,
    ipAddresses: List<String>,
    val airPlayPort: Int,
    val deviceIdentifier: String,
    val publicKey: String,
    val sourceVersion: String,
    accessPointBssid: ByteArray? = null,
) {
    val ipAddresses: List<String> = ipAddresses.toList()
    val accessPointBssid: ByteArray? = accessPointBssid?.copyOf()

    init {
        require(accessPointBssid == null || accessPointBssid.size == 6) { "AP address must contain six bytes" }
        require(ssid.isNotBlank()) { "ssid is required and must not be blank" }
        require('\u0000' !in ssid) { "ssid must not contain U+0000" }
        require(passphrase == null || '\u0000' !in passphrase) { "passphrase must not contain U+0000" }
        require(channel in 0..0xff) { "channel must be in 0..255" }
        require(ipAddresses.isNotEmpty()) { "At least one wireless IP address is required" }
        require(ipAddresses.all { it.isNotBlank() && '\u0000' !in it }) {
            "Every wireless IP address must be non-blank and must not contain U+0000"
        }
        require(airPlayPort in 1..65535) { "airPlayPort must be in 1..65535" }
        require(deviceIdentifier.isNotBlank()) { "deviceIdentifier is required and must not be blank" }
        require('\u0000' !in deviceIdentifier) { "deviceIdentifier must not contain U+0000" }
        require(publicKey.isNotEmpty()) { "publicKey is required and must not be empty" }
        require('\u0000' !in publicKey) { "publicKey must not contain U+0000" }
        require(sourceVersion.isNotEmpty()) { "sourceVersion is required and must not be empty" }
        require('\u0000' !in sourceVersion) { "sourceVersion must not contain U+0000" }
    }
}

enum class Iap2WirelessControlStage {
    IDENTIFIED,
    AUTHENTICATED,
    SUBSCRIBED,
    WIFI_CONFIG_SENT,
    CARPLAY_START_SENT,
    TRANSPORT_NOTIFIED,
    POST_TRANSPORT_WIFI_CONFIG_SENT,
}

internal class Iap2WirelessBootstrapPeerFailure(cause: Throwable) : IOException(cause.message, cause)

private class ControlSendEnded(
    val terminal: Iap2WirelessControlTerminal,
    val messageId: Int,
    cause: IOException? = null,
) : IOException(cause)

enum class Iap2WirelessControlTerminal { CHANNEL_CLOSED, TIMED_OUT, WIRELESS_UNAVAILABLE }

/** End state of the control loop only; it is not evidence of a live Wi-Fi or AirPlay session. */
data class Iap2WirelessControlResult(
    val terminal: Iap2WirelessControlTerminal,
    val stage: Iap2WirelessControlStage,
    val forwardedFrames: Int,
    val wifiConfigurationsSent: Int,
    val carPlayStartSessionsSent: Int,
    val transportNotificationSeen: Boolean,
    val postTransportWiFiConfigurationsSent: Int,
    val wirelessCarPlayAvailableSeen: Boolean,
    val wirelessExplicitlyUnavailable: Boolean = false,
)

/** Created only after StartSession is sent; its timestamp does not drive a timeout. */
data class Iap2StartSessionSent(val sentAtNanos: Long)

internal fun sendStartSession(
    endpoint: Iap2WirelessCarPlayEndpoint,
    send: (Iap2Frame) -> Unit,
    onSent: (Iap2StartSessionSent) -> Unit,
) {
    send(Iap2WirelessControlClient.carPlayStartSession(endpoint))
    onSent(Iap2StartSessionSent(System.nanoTime()))
}

/**
 * Protects the first Wi-Fi response and invitation from optional update traffic. Some phones
 * may wait for subscriptions before sending availability, so release them after a short grace
 * even if no invitation arrives. A Wi-Fi response extends the grace at most once.
 */
internal class WirelessBootstrapSubscriptions(
    private val prioritizeBootstrap: Boolean,
    private val nowNanos: () -> Long = System::nanoTime,
) {
    private var eligibleAtNanos = nowNanos() + SUBSCRIPTION_GRACE_NANOS
    private var wifiConfigurationQueued = false
    private var startSessionQueued = false
    private var sent = false

    fun onWifiConfigurationQueued() {
        if (!prioritizeBootstrap || sent || wifiConfigurationQueued) return
        wifiConfigurationQueued = true
        eligibleAtNanos = nowNanos() + SUBSCRIPTION_GRACE_NANOS
    }

    fun onStartSessionQueued() {
        startSessionQueued = true
    }

    fun sendIfDue(send: (Iap2Frame) -> Unit): Boolean {
        if (sent || (!startSessionQueued && prioritizeBootstrap && eligibleAtNanos - nowNanos() > 0)) {
            return false
        }
        for (frame in Iap2WiredControlClient.subscriptions()) send(frame)
        sent = true
        return true
    }

    fun limitPollTimeout(timeoutMillis: Long): Long {
        if (sent || !prioritizeBootstrap || startSessionQueued) return timeoutMillis
        val remainingNanos = (eligibleAtNanos - nowNanos()).coerceAtLeast(0)
        val remainingMillis = (remainingNanos + 999_999L) / 1_000_000L
        return min(timeoutMillis, remainingMillis)
    }

    private companion object {
        const val SUBSCRIPTION_GRACE_NANOS = 4_000_000_000L
    }
}

/** Keeps the Bluetooth StartSession request distinct from the phone's wireless enablement. */
internal class WirelessBootstrapInvitation(private val nowNanos: () -> Long = System::nanoTime) {
    private var pendingRequest = false
    private var lastAvailability: Boolean? = null
    private var explicitUnavailableAtNanos: Long? = null
    private var lastUnavailableCheckAtNanos: Long? = null

    val explicitlyUnavailable: Boolean
        get() = explicitUnavailableAtNanos != null

    val wirelessAvailable: Boolean
        get() = !explicitlyUnavailable && lastAvailability != false

    fun onAvailabilityRequest(available: Boolean?) {
        if (available != null) lastAvailability = available
        pendingRequest = available != false
    }

    fun onWirelessUpdate(available: Boolean) {
        lastAvailability = available
        explicitUnavailableAtNanos = if (available) null else explicitUnavailableAtNanos ?: nowNanos()
        if (available) lastUnavailableCheckAtNanos = null
    }

    fun shouldInvite(): Boolean = pendingRequest && wirelessAvailable

    fun invitationSent() {
        pendingRequest = false
    }

    fun tryYieldUnavailable(channelClosed: Boolean, onUnavailable: () -> Boolean): Boolean {
        val since = explicitUnavailableAtNanos ?: return false
        if (channelClosed) return onUnavailable()
        val now = nowNanos()
        if (timeUntilUnavailableCheck(now, since) > 0L) return false
        lastUnavailableCheckAtNanos = now
        return onUnavailable()
    }

    fun limitPollTimeout(timeoutMillis: Long): Long {
        val since = explicitUnavailableAtNanos ?: return timeoutMillis
        val remaining = timeUntilUnavailableCheck(nowNanos(), since)
        return min(timeoutMillis, ((remaining + 999_999L) / 1_000_000L).coerceAtLeast(1L))
    }

    private fun timeUntilUnavailableCheck(now: Long, since: Long): Long =
        lastUnavailableCheckAtNanos?.let { UNAVAILABLE_RECHECK_NANOS - (now - it) }
            ?: (UNAVAILABLE_GRACE_NANOS - (now - since))

    private companion object {
        const val UNAVAILABLE_GRACE_NANOS = 2_000_000_000L
        const val UNAVAILABLE_RECHECK_NANOS = 250_000_000L
    }
}

/** A bounded bring-up deadline that a proven live session can extend for ongoing control updates. */
internal class WirelessControlDeadline(timeoutMillis: Long, private val nowNanos: () -> Long = System::nanoTime) {
    var extendedForLiveSession = false
        private set
    private val deadlineNanos = if (timeoutMillis == Iap2WirelessControlClient.NO_TIMEOUT_MILLIS) {
        Long.MAX_VALUE
    } else {
        val now = nowNanos()
        val delta = timeoutMillis * NANOS_PER_MILLISECOND
        if (now > Long.MAX_VALUE - delta) Long.MAX_VALUE else now + delta
    }

    fun remainingMillis(keepAlive: () -> Boolean = { false }): Long {
        if (extendedForLiveSession) return if (keepAlive()) MAX_POLL_MILLIS else 0L
        if (deadlineNanos == Long.MAX_VALUE) return MAX_POLL_MILLIS
        val remaining = deadlineNanos - nowNanos()
        if (remaining <= 0) {
            if (!keepAlive()) return 0L
            extendedForLiveSession = true
            return MAX_POLL_MILLIS
        }
        return min(MAX_POLL_MILLIS, (remaining + NANOS_PER_MILLISECOND - 1) / NANOS_PER_MILLISECOND)
    }

    fun requireRemaining(keepAlive: () -> Boolean = { false }): Long = remainingMillis(keepAlive).also {
        if (it == 0L) throw IphoneUsbException.TimedOut("Timed out during wireless iAP2 control bring-up")
    }

    companion object {
        private const val NANOS_PER_MILLISECOND = 1_000_000L
        private const val MAX_POLL_MILLIS = 5 * 60 * 1_000L

        /** A long-lived Type-130 drive still has to authenticate within a bounded window. */
        fun forAuthentication(timeoutMillis: Long, nowNanos: () -> Long = System::nanoTime) =
            WirelessControlDeadline(
                if (timeoutMillis == Iap2WirelessControlClient.NO_TIMEOUT_MILLIS) {
                    Iap2ControlDeadline.HANDSHAKE_MILLIS
                } else timeoutMillis,
                nowNanos,
            )
    }
}
