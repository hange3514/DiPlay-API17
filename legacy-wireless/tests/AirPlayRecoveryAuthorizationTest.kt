package com.shilapi.xcertplay.airplay

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPlayRecoveryAuthorizationTest {
    @Test
    fun recoverySocketDoesNotAllowSetupCommandsOrPairingBeforeVerification() {
        val handle = AirPlaySession::class.java
            .getDeclaredMethod("handle", RtspMessage.Request::class.java, Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val socket = Socket()
        try {
            val session = AirPlaySession(
                socket,
                AirPlayConfig("test", "00:11:22:33:44:55", "00:11:22:33:44:55", "1",
                    AirPlayDisplayConfig(800, 480)),
                AirPlayIdentity(ByteArray(32), ByteArray(32), "car"),
                PairingStore(),
                null,
                object : AirPlaySessionListener {},
                object : AirPlayMediaHandler {},
                recoveryControllerId = "original-phone",
            )
            for ((method, path) in listOf(
                "POST" to "/pair-setup",
                "SETUP" to "/info",
                "RECORD" to "/",
                "POST" to "/command",
                "TEARDOWN" to "/",
            )) {
                val request = RtspMessage.Request(method, path, "RTSP/1.0", emptyMap(), ByteArray(0))
                val response = handle.invoke(session, request, false) as RtspMessage.Response
                assertEquals("$method $path", 403, response.status)
            }
        } finally {
            socket.close()
        }
    }
    @Test
    fun proofWaitUsesTheSocketNegotiationBudgetAndEndsWithIt() {
        val loopback = InetAddress.getLoopbackAddress()
        val ready = CountDownLatch(1)
        val ended = CountDownLatch(1)
        ServerSocket(0, 1, loopback).use { server ->
            Socket(loopback, server.localPort).use {
                val session = AirPlaySession(
                    server.accept(),
                    AirPlayConfig("test", "00:11:22:33:44:55", "00:11:22:33:44:55", "1",
                        AirPlayDisplayConfig(800, 480)),
                    AirPlayIdentity(ByteArray(32), ByteArray(32), "car"),
                    PairingStore(),
                    null,
                    object : AirPlaySessionListener {
                        override fun onDebugLog(message: String) {
                            if (message.contains("startup stage=control_streams_ready")) ready.countDown()
                        }
                        override fun onSessionEnded(session: AirPlaySession) {
                            ended.countDown()
                        }
                    },
                    object : AirPlayMediaHandler {},
                    controlBootstrapTimeoutMs = 1_500,
                )
                session.use {
                    assertEquals(0L, session.controlBootstrapRemainingMs())
                    session.start()
                    assertTrue(ready.await(5, TimeUnit.SECONDS))
                    assertTrue(session.controlBootstrapRemainingMs() in 1L..1_500L)
                    assertTrue(ended.await(5, TimeUnit.SECONDS))
                    assertEquals(0L, session.controlBootstrapRemainingMs())
                }
            }
        }
    }

    @Test
    fun rejectedProjectionOwnerDoesNotEnterRecord() {
        val handle = AirPlaySession::class.java
            .getDeclaredMethod("handle", RtspMessage.Request::class.java, Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val socket = Socket()
        try {
            val session = AirPlaySession(
                socket,
                AirPlayConfig("test", "00:11:22:33:44:55", "00:11:22:33:44:55", "1",
                    AirPlayDisplayConfig(800, 480)),
                AirPlayIdentity(ByteArray(32), ByteArray(32), "car"),
                PairingStore(),
                null,
                object : AirPlaySessionListener {
                    override fun claimProjection(session: AirPlaySession): Boolean = false
                },
                object : AirPlayMediaHandler {},
            )
            val request = RtspMessage.Request("RECORD", "/", "RTSP/1.0", emptyMap(), ByteArray(0))
            val response = handle.invoke(session, request, false) as RtspMessage.Response
            assertEquals(503, response.status)
        } finally {
            socket.close()
        }
    }
}
