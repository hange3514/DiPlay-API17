package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.iap2.catalog.Iap2Endpoints
import com.shilapi.xcertplay.iap2.message.Iap2Messages
import com.shilapi.xcertplay.iap2.session.Iap2Session
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import com.shilapi.xcertplay.mfi.Iap2MfiAuthenticationClient
import com.shilapi.xcertplay.mfi.MfiAuthenticator
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2LinkHandoffDiagnosticsTest {
    @Test
    fun busyBluetoothControlYieldsAfterExplicitDecline() {
        val phone = ScriptedPhone(wirelessAvailability(false), OTHER_CONTROL, OTHER_CONTROL, wirelessAvailability(true))
        var invitationNow = 0L
        var yields = 0
        Iap2Session.openTunnel(phone).use { session ->
            val result = controlClient(session) { invitationNow }.run(
                identification = identification(),
                endpoint = endpoint(),
                timeoutMillis = 3_000L,
                prioritizeBootstrap = true,
                canInviteOverBluetooth = { true },
                onIncoming = { frame ->
                    assertEquals(OTHER_CONTROL.messageId, frame.messageId)
                    invitationNow = 2_000_000_000L
                },
                onExplicitBluetoothUnavailable = {
                    yields++
                    true
                },
            )
            assertEquals(Iap2WirelessControlTerminal.WIRELESS_UNAVAILABLE, result.terminal)
            assertEquals(1, result.forwardedFrames)
            assertEquals(1, yields)
        }
    }

    @Test
    fun positiveBluetoothControlAtGraceBoundaryKeepsTheCurrentPhone() {
        val phone = ScriptedPhone(wirelessAvailability(false), OTHER_CONTROL, wirelessAvailability(true), OTHER_CONTROL)
        var invitationNow = 0L
        var consentSeen = false
        var availabilityFramesReceived = 0
        val session = Iap2Session.openTunnel(phone, traceContext = "grace-boundary", onTrace = { trace ->
            // RX tracing happens before the control client receives the decoded frame.
            if (trace.startsWith("IAP2 RX [grace-boundary] 0x4e0d ") && ++availabilityFramesReceived == 2) {
                invitationNow = 2_000_000_000L
            }
        })
        session.use {
            val result = controlClient(session) { invitationNow }.run(
                identification = identification(),
                endpoint = endpoint(),
                timeoutMillis = 3_000L,
                prioritizeBootstrap = true,
                canInviteOverBluetooth = { true },
                onWirelessAvailabilityChanged = { available -> consentSeen = available },
                onIncoming = {
                    if (consentSeen) session.close() else invitationNow = 1_999_000_000L
                },
                onExplicitBluetoothUnavailable = {
                    throw AssertionError("Affirmative availability at the boundary must keep the current phone")
                },
            )
            assertEquals(Iap2WirelessControlTerminal.CHANNEL_CLOSED, result.terminal)
            assertTrue(consentSeen)
            assertEquals(2, result.forwardedFrames)
        }
    }

    @Test
    fun readyOwnerIsKnownBeforeAnImmediateSubscriptionWriteLosesBluetooth() {
        val phone = ScriptedPhone()
        val progress = mutableListOf<String>()
        Iap2Session.openTunnel(phone).use { session ->
            val result = controlClient(session, System::nanoTime).run(
                identification = identification(),
                endpoint = endpoint(),
                timeoutMillis = 3_000L,
                canInviteOverBluetooth = { true },
                onReady = {
                    progress += "verified owner"
                    session.close()
                },
                onProgress = progress::add,
            )
            assertEquals(Iap2WirelessControlTerminal.CHANNEL_CLOSED, result.terminal)
            assertEquals(Iap2WirelessControlStage.AUTHENTICATED, result.stage)
            assertTrue("verified owner" in progress)
            assertFalse("iap2 subscriptions sent" in progress)
        }
    }

    @Test
    fun closedBluetoothWhileReplyingWithWifiConfigurationIsAChannelClosedResult() {
        val phone = ScriptedPhone(Iap2Frame(0x5702, ByteArray(0)))
        var configurationRequested = false
        Iap2Session.openTunnel(phone).use { session ->
            val result = controlClient(session, System::nanoTime).run(
                identification = identification(),
                endpoint = endpoint(),
                timeoutMillis = 3_000L,
                prioritizeBootstrap = true,
                canInviteOverBluetooth = { true },
                beforeWifiConfiguration = {
                    configurationRequested = true
                    session.close()
                },
            )
            assertTrue(configurationRequested)
            assertEquals(Iap2WirelessControlTerminal.CHANNEL_CLOSED, result.terminal)
            assertEquals(0, result.wifiConfigurationsSent)
            assertEquals(0, result.carPlayStartSessionsSent)
        }
    }

    @Test
    fun configurationCheckedAtTheHandoffDeadlineReturnsTimedOut() {
        val phone = ScriptedPhone(Iap2Frame(0x5702, ByteArray(0)))
        val timeoutMillis = 3_000L
        var nowNanos = 0L
        Iap2Session.openTunnel(phone).use { session ->
            val result = controlClient(session) { nowNanos }.run(
                identification = identification(),
                endpoint = endpoint(),
                timeoutMillis = timeoutMillis,
                prioritizeBootstrap = true,
                canInviteOverBluetooth = { true },
                beforeWifiConfiguration = { nowNanos = timeoutMillis * 1_000_000L },
            )
            assertEquals(timeoutMillis * 1_000_000L, nowNanos)
            assertEquals(Iap2WirelessControlTerminal.TIMED_OUT, result.terminal)
            assertEquals(0, result.wifiConfigurationsSent)
            assertFalse(session.isClosed)
        }
    }

    @Test
    fun wifiBindingFailureDoesNotMasqueradeAsBluetoothLoss() {
        val phone = ScriptedPhone(Iap2Frame(0x5702, ByteArray(0)))
        val bindingFailure = IOException("Test Wi-Fi binding is no longer valid")
        Iap2Session.openTunnel(phone).use { session ->
            val failure = runCatching {
                controlClient(session, System::nanoTime).run(
                    identification = identification(),
                    endpoint = endpoint(),
                    timeoutMillis = 3_000L,
                    prioritizeBootstrap = true,
                    canInviteOverBluetooth = { true },
                    beforeWifiConfiguration = { throw bindingFailure },
                )
            }.exceptionOrNull()
            assertSame(bindingFailure, failure)
            assertFalse(session.isClosed)
        }
    }

    private fun controlClient(session: Iap2Session, invitationNow: () -> Long): Iap2WirelessControlClient {
        val authenticator = object : MfiAuthenticator {
            override fun protocolMajor(): Int = 3
            override fun readCertificate(maximumOutputLength: Int): ByteArray = byteArrayOf(1)
            override fun signChallenge(challenge: ByteArray): ByteArray = error("Unexpected fixture challenge")
        }
        return Iap2WirelessControlClient(session, Iap2MfiAuthenticationClient(authenticator), invitationNow)
    }

    private fun identification() = Iap2IdentificationConfig(
        "Fixture", "Fixture", "Test", "123", "1", "1", carPlayUsbInterfaceNumber = 0,
    )

    private fun endpoint() = Iap2WirelessCarPlayEndpoint(
        "Fixture", null, 0, Iap2WirelessSecurity.NONE, listOf("192.0.2.1"),
        7000, "test-id", "fixture-key", "1.0",
    )

    private fun wirelessAvailability(available: Boolean): Iap2Frame =
        Iap2Messages.build(Iap2Endpoints.WIRELESS_CARPLAY_UPDATE) { u8(0, if (available) 1 else 0) }

    private companion object {
        val OTHER_CONTROL = Iap2Frame(0x4e09, ByteArray(0))
    }


    @Test
    fun unlimitedDriveStillHasABoundedIdentificationAndAuthenticationWindow() {
        var now = 10_000_000L
        val unlimited = Iap2WirelessControlClient.NO_TIMEOUT_MILLIS
        val authentication = WirelessControlDeadline.forAuthentication(unlimited) { now }
        val drive = WirelessControlDeadline(unlimited) { now }
        assertEquals(60_000L, authentication.requireRemaining())
        now += 59_999_000_000L
        assertEquals(1L, authentication.requireRemaining())
        now += 1_000_000L
        assertEquals(0L, authentication.remainingMillis())
        assertTrue(drive.requireRemaining() > 0L)
    }

    @Test
    fun bluetoothAuthenticationRetainsItsOwnBudgetAndFrameAccountingMatchesWireLength() {
        var now = 10_000_000L
        val authentication = WirelessControlDeadline.forAuthentication(45_000L) { now }
        now += 40_000_000_000L
        assertEquals(5_000L, authentication.requireRemaining())
        for (size in listOf(0, 16, 65_529)) {
            val frame = Iap2Frame(0x4301, ByteArray(size))
            assertEquals(frame.encodedFrame().size, frame.encodedSize)
        }
    }

    @Test
    fun handoffPacketsHaveDistinctPeerAcknowledgements() {
        val stages = mutableListOf<Pair<String, Int>>()
        val accessory = Iap2LinkEngine(onLinkDiagnostic = { stage, sequence, _, _ ->
            stages += stage to sequence
        })
        val phone = Iap2LinkEngine()
        accessory.start(wiredInitiator = true, nowMillis = 0L)
        phone.start(wiredInitiator = false, nowMillis = 0L)
        repeat(6) {
            phone.feed(accessory.takeOutput(), 1L)
            accessory.feed(phone.takeOutput(), 1L)
        }
        assertTrue(accessory.writable())
        assertTrue(phone.writable())

        accessory.sendControl(Iap2Frame(0x5703, byteArrayOf(1, 2)).encodedFrame(), 2L)
        accessory.sendControl(Iap2Frame(0x4301, byteArrayOf(3, 4)).encodedFrame(), 2L)
        assertFalse(stages.any { it.first.endsWith("link_ack") })
        phone.feed(accessory.takeOutput(), 3L)
        phone.advanceTime(1000L)
        accessory.feed(phone.takeOutput(), 1001L)

        for (name in listOf("wifi_config", "carplay_start")) {
            val sent = stages.single { it.first == "${name}_link_tx" }
            val acknowledged = stages.single { it.first == "${name}_link_ack" }
            assertEquals(sent.second, acknowledged.second)
        }
    }

    @Test
    fun coldBootstrapPutsWifiAndInvitationOnWireBeforeFillingFivePacketWindow() {
        fun replay(prioritizeBootstrap: Boolean): List<String> {
            val stages = mutableListOf<String>()
            val accessory = Iap2LinkEngine(onLinkDiagnostic = { stage, _, _, _ -> stages += stage })
            val phone = Iap2LinkEngine(Iap2LinkConfig(maxOutgoing = 5))
            accessory.start(wiredInitiator = true, nowMillis = 0L)
            phone.start(wiredInitiator = false, nowMillis = 0L)
            repeat(6) {
                phone.feed(accessory.takeOutput(), 1L)
                accessory.feed(phone.takeOutput(), 1L)
            }
            assertTrue(accessory.writable())
            stages.clear()

            var now = 2L
            val optionalUpdates = WirelessBootstrapSubscriptions(prioritizeBootstrap) { now * 1_000_000L }
            val queue: (Iap2Frame) -> Unit = { accessory.sendControl(it.encodedFrame(), now) }
            optionalUpdates.sendIfDue(queue)
            // Simulate the iPhone providing no ACK credits until credentials/endpoint can progress.
            now = 20L
            queue(Iap2Frame(0x5703, byteArrayOf(1)))
            optionalUpdates.onWifiConfigurationQueued()
            optionalUpdates.sendIfDue(queue)
            now = 40L
            queue(Iap2Frame(0x4301, byteArrayOf(2)))
            optionalUpdates.onStartSessionQueued()
            optionalUpdates.sendIfDue(queue)
            return stages.filter { it.endsWith("_link_tx") }
        }

        assertEquals(emptyList<String>(), replay(false))
        assertEquals(listOf("wifi_config_link_tx", "carplay_start_link_tx"), replay(true))
    }

    @Test
    fun coldFallbackSendsOptionalUpdatesOnceAndCannotBePostponedRepeatedly() {
        var now = 0L
        val pending = WirelessBootstrapSubscriptions(true) { now * 1_000_000L }
        val sent = mutableListOf<Int>()
        val queue: (Iap2Frame) -> Unit = { sent += it.messageId }
        assertFalse(pending.sendIfDue(queue))
        assertEquals(4_000L, pending.limitPollTimeout(45_000L))
        now = 3_999L
        pending.onWifiConfigurationQueued()
        now = 7_900L
        pending.onWifiConfigurationQueued()
        assertEquals(99L, pending.limitPollTimeout(45_000L))
        assertFalse(pending.sendIfDue(queue))
        now = 7_999L
        assertTrue(pending.sendIfDue(queue))
        pending.onStartSessionQueued()
        assertFalse(pending.sendIfDue(queue))
        assertEquals(Iap2WiredControlClient.subscriptions().map { it.messageId }, sent)
        assertEquals(45_000L, pending.limitPollTimeout(45_000L))
    }

    @Test
    fun positiveStatusCompletesAPendingRequestAfterAnExplicitNegative() {
        val gate = WirelessBootstrapInvitation()
        gate.onWirelessUpdate(false)
        gate.onAvailabilityRequest(null)
        assertFalse(gate.shouldInvite())
        gate.onAvailabilityRequest(true)
        assertFalse(gate.shouldInvite())
        gate.onWirelessUpdate(true)
        assertTrue(gate.shouldInvite())
        gate.invitationSent()
        gate.onWirelessUpdate(true)
        assertFalse(gate.shouldInvite())
    }

    @Test
    fun statusAloneNeverCreatesARequestAndLegacyUnknownCanInvite() {
        val gate = WirelessBootstrapInvitation()
        assertFalse(gate.shouldInvite())
        gate.onWirelessUpdate(true)
        assertFalse(gate.shouldInvite())

        val legacy = WirelessBootstrapInvitation()
        legacy.onAvailabilityRequest(null)
        assertTrue(legacy.shouldInvite())
        val unknown = WirelessBootstrapInvitation()
        unknown.onAvailabilityRequest(false)
        assertFalse(unknown.shouldInvite())
        assertFalse(unknown.explicitlyUnavailable)
        assertFalse(unknown.tryYieldUnavailable(channelClosed = true) {
            throw AssertionError("An unavailable 0x4300 alone cannot skip this phone")
        })
        unknown.onWirelessUpdate(true)
        assertFalse(unknown.shouldInvite())

        val revoked = WirelessBootstrapInvitation()
        revoked.onWirelessUpdate(false)
        revoked.onAvailabilityRequest(null)
        revoked.onAvailabilityRequest(false)
        revoked.onWirelessUpdate(true)
        assertFalse(revoked.shouldInvite())
    }

    @Test
    fun duplicateNegativeStatusDoesNotExtendGraceAndLaterConsentCancelsIt() {
        var now = 0L
        val gate = WirelessBootstrapInvitation { now * 1_000_000L }
        gate.onWirelessUpdate(false)
        assertEquals(2_000L, gate.limitPollTimeout(45_000L))
        now = 1_999L
        gate.onWirelessUpdate(false)
        assertEquals(1L, gate.limitPollTimeout(45_000L))
        assertFalse(gate.tryYieldUnavailable(channelClosed = false) {
            throw AssertionError("The consent grace must not be truncated")
        })
        now = 2_000L
        assertTrue(gate.tryYieldUnavailable(channelClosed = false) { true })
        gate.onWirelessUpdate(true)
        now = 6_000L
        assertFalse(gate.explicitlyUnavailable)
        assertEquals(45_000L, gate.limitPollTimeout(45_000L))
        assertFalse(gate.tryYieldUnavailable(channelClosed = true) { true })
    }

    @Test
    fun yieldingRequiresCallerOwnershipAndCanProceedWhenAlreadyExplicitlyDeclinedAndClosed() {
        var now = 0L
        val gate = WirelessBootstrapInvitation { now * 1_000_000L }
        gate.onWirelessUpdate(false)
        assertTrue(gate.tryYieldUnavailable(channelClosed = true) { true })
        now = 2_000L
        assertFalse(gate.tryYieldUnavailable(channelClosed = false) { false })
        assertEquals(250L, gate.limitPollTimeout(45_000L))
        assertFalse(gate.tryYieldUnavailable(channelClosed = false) {
            throw AssertionError("Busy control traffic must not retry the owner check before the recheck window")
        })
        now = 2_249L
        assertFalse(gate.tryYieldUnavailable(channelClosed = false) {
            throw AssertionError("The full recheck window must elapse")
        })
        now = 2_250L
        assertTrue(gate.tryYieldUnavailable(channelClosed = false) { true })
    }

    @Test
    fun fragmentsAndOtherSessionsDoNotProduceHandoffLabels() {
        val session = Iap2LinkEngine.CONTROL_SESSION_ID
        val complete = Iap2Frame(0x5703, ByteArray(16)).encodedFrame()
        assertEquals("wifi_config", wirelessHandoffFrameLabel(session, complete))
        assertNull(wirelessHandoffFrameLabel(session, complete.copyOf(12)))
        assertNull(wirelessHandoffFrameLabel(session, complete + byteArrayOf(0)))
        assertNull(wirelessHandoffFrameLabel(session + 1, complete))
        assertNull(wirelessHandoffFrameLabel(session, Iap2Frame(0x5702, ByteArray(0)).encodedFrame()))
    }
}

internal class ScriptedPhone(
    private vararg val frames: Iap2Frame,
    private val includeMfiSuccess: Boolean = true,
) : BlockingDuplexByteStream {
    private val link = Iap2LinkEngine(Iap2LinkConfig(zeroAcknowledgements = true, controlSessionVersion = 2))
    private var sent = false
    @Volatile private var closed = false

    init {
        link.start(wiredInitiator = false, nowMillis = monotonicMillis())
    }

    override fun send(data: ByteArray) {
        link.feed(data, monotonicMillis())
    }

    override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
        if (closed) return ByteArray(0)
        val now = monotonicMillis()
        if (link.writable() && !sent) {
            sent = true
            val handshake = listOf(0x1d00, 0x1d02, 0xaa00) + listOfNotNull(0xaa05.takeIf { includeMfiSuccess })
            handshake.forEach { link.sendControl(Iap2Frame(it, ByteArray(0)).encodedFrame(), now) }
            frames.forEach { link.sendControl(it.encodedFrame(), now) }
        }
        link.advanceTime(now)
        val output = link.takeOutput()
        check(output.size <= maxBytes)
        if (output.isNotEmpty()) return output
        Thread.sleep(timeoutMillis.coerceAtMost(5L))
        return null
    }

    override fun close() {
        closed = true
    }

    private fun monotonicMillis(): Long = System.nanoTime() / 1_000_000L
}
