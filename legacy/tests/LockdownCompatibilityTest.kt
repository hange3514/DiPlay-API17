package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.airplay.BplistCodec
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockdownCompatibilityTest {
    @Test
    fun compatibleChannelReadsFragmentedBinaryRepliesWithoutLosingResponseFields() {
        val framed = frame(BplistCodec.encode(linkedMapOf(
            "Port" to 62_080,
            "EnableServiceSSL" to true,
            "Supplement" to listOf("unused", false),
        )))
        val channel = LockdownPlistChannel(FakeStream(framed), compatibilityReplies = true)

        val entries = channel.receive().entries

        assertEquals(LockdownPlistValue.Integer(62_080), entries["Port"])
        assertEquals(LockdownPlistValue.Boolean(true), entries["EnableServiceSSL"])
        assertEquals(LockdownPlistValue.Supplemental, entries["Supplement"])
    }

    @Test
    fun numericFailureAndSymbolicReasonSurviveBinaryDecode() {
        // Use the signed 64-bit wire bits. BplistCodec otherwise serializes negative numbers as reals.
        val negativeErrorBits = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.valueOf(71))
        val channel = LockdownPlistChannel(
            FakeStream(frame(BplistCodec.encode(mapOf("Error" to negativeErrorBits, "ErrorString" to "DeviceLocked")))),
            compatibilityReplies = true,
        )

        val entries = channel.receive().entries

        assertEquals(LockdownPlistValue.Integer(-71), entries["Error"])
        assertEquals(LockdownPlistValue.Text("DeviceLocked"), entries["ErrorString"])
    }

    @Test
    fun unambiguousEofAndUnfinishedFramesHaveDistinctReasons() {
        assertProblem(ByteArray(0), LockdownReplyProblem.HEADER_EOF)
        assertProblem(byteArrayOf(0, 0), LockdownReplyProblem.TRUNCATED_HEADER)
        assertProblem(byteArrayOf(0, 0, 0, 8, 0), LockdownReplyProblem.BODY_EOF)
        assertProblem(ByteArray(4), LockdownReplyProblem.INVALID_LENGTH)
        assertProblem(frame("bplist00".toByteArray()), LockdownReplyProblem.INVALID_BINARY)
        assertProblem(frame(BplistCodec.encode(listOf("no root dictionary"))), LockdownReplyProblem.INVALID_BINARY)
    }

    @Test
    fun legacyChannelsKeepOriginalEofTypeAndCompatibilityDoesNotConfuseIdleWithEof() {
        val legacy = LockdownPlistChannel(FakeStream(ByteArray(0)))
        assertTrue(runCatching { legacy.receive() }.exceptionOrNull() is IphoneUsbException.Protocol)
        assertProblem(ByteArray(0), LockdownReplyProblem.HEADER_TIMEOUT, eofOnExhaustion = false)
        assertProblem(byteArrayOf(0, 0, 0, 8, 0), LockdownReplyProblem.BODY_TIMEOUT, eofOnExhaustion = false)
    }

    @Test
    fun transientRejectionsAreSeparateFromConsentProtectionAndUnknownErrors() {
        assertTrue(LockdownServiceRejected("ServiceLimit").canRetryOnFreshSession)
        assertTrue(LockdownServiceRejected("SessionActive").canRetryOnFreshSession)
        for (code in listOf("DeviceLocked", "PasswordProtected", "InvalidService", "unrecognized")) {
            assertFalse(code, LockdownServiceRejected(code).canRetryOnFreshSession)
        }
    }

    private fun assertProblem(data: ByteArray, expected: LockdownReplyProblem, eofOnExhaustion: Boolean = true) {
        val channel = LockdownPlistChannel(FakeStream(data, eofOnExhaustion), compatibilityReplies = true)
        val failure = runCatching { channel.receive() }.exceptionOrNull() as LockdownReplyFailure
        assertEquals(expected, failure.problem)
    }

    private fun frame(bytes: ByteArray): ByteArray = ByteBuffer.allocate(4 + bytes.size)
        .putInt(bytes.size)
        .put(bytes)
        .array()

    private class FakeStream(bytes: ByteArray, private val eofOnExhaustion: Boolean = true) :
        BlockingDuplexByteStream {
        private val input = ByteArrayInputStream(bytes)

        override fun send(data: ByteArray) = Unit

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            if (input.available() == 0) return if (eofOnExhaustion) ByteArray(0) else null
            val result = ByteArray(minOf(input.available(), maxBytes, 3))
            check(input.read(result) == result.size)
            return result
        }

        override fun close() = Unit
    }
}
