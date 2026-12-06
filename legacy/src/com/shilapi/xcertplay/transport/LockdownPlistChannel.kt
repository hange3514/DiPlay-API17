package com.shilapi.xcertplay.transport

import android.util.Xml
import com.shilapi.xcertplay.airplay.BplistCodec
import com.shilapi.xcertplay.compat.Base64Compat
import java.io.Closeable
import java.io.IOException
import java.io.StringReader
import org.xmlpull.v1.XmlPullParser

/** The small plist value set needed by Lockdown messages. */
sealed class LockdownPlistValue {
    data class Dictionary(val entries: Map<String, LockdownPlistValue>) : LockdownPlistValue()
    data class Text(val value: String) : LockdownPlistValue()
    data class Integer(val value: Long) : LockdownPlistValue()
    data class Boolean(val value: kotlin.Boolean) : LockdownPlistValue()

    /** A validated supplemental value which cannot stand in for a known response field. */
    internal object Supplemental : LockdownPlistValue()

    class Data(bytes: ByteArray) : LockdownPlistValue() {
        private val value = bytes.copyOf()

        val bytes: ByteArray
            get() = value.copyOf()
    }
}

internal enum class LockdownReplyProblem(val token: String) {
    HEADER_EOF("header_eof"),
    TRUNCATED_HEADER("truncated_header"),
    BODY_EOF("body_eof"),
    HEADER_TIMEOUT("header_timeout"),
    BODY_TIMEOUT("body_timeout"),
    INVALID_LENGTH("invalid_length"),
    INVALID_XML("invalid_xml"),
    INVALID_BINARY("invalid_binary"),
}

internal class LockdownReplyFailure(val problem: LockdownReplyProblem) :
    IOException("Lockdown reply " + problem.token)

/**
 * Blocking Lockdown plist framing over one already-connected USBMUX TCP byte stream.
 *
 * A frame uses a four-byte big-endian length. Outbound dictionaries use UTF-8 XML. The
 * compatibility receiver also understands binary plist replies. Calls run off the main thread.
 */
class LockdownPlistChannel @JvmOverloads constructor(
    private val connection: BlockingDuplexByteStream,
    private val maximumMessageBytes: Int = DEFAULT_MAXIMUM_MESSAGE_BYTES,
    private val defaultTimeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val compatibilityReplies: Boolean = false,
) : Closeable {
    private val stateLock = Any()
    private val ioLock = Any()
    private var closed = false
    private var detached = false

    init {
        require(maximumMessageBytes in 1..ABSOLUTE_MAXIMUM_MESSAGE_BYTES) {
            "maximumMessageBytes must be between 1 and $ABSOLUTE_MAXIMUM_MESSAGE_BYTES"
        }
        require(defaultTimeoutMillis in 1..MAXIMUM_TIMEOUT_MILLIS) {
            "defaultTimeoutMillis must be between 1 and $MAXIMUM_TIMEOUT_MILLIS"
        }
    }

    /** Sends one root dictionary as a length-prefixed XML plist. */
    fun send(message: LockdownPlistValue.Dictionary) = synchronized(ioLock) {
        checkOpen()
        sendLocked(message)
    }

    /** Receives one framed root dictionary. */
    fun receive(timeoutMillis: Long = defaultTimeoutMillis): LockdownPlistValue.Dictionary = synchronized(ioLock) {
        checkOpen()
        receiveLocked(timeoutMillis)
    }

    /** Sends [message] and receives its corresponding response without interleaving another request. */
    fun request(
        message: LockdownPlistValue.Dictionary,
        timeoutMillis: Long = defaultTimeoutMillis,
    ): LockdownPlistValue.Dictionary = synchronized(ioLock) {
        validateTimeout(timeoutMillis)
        checkOpen()
        sendLocked(message)
        receiveLocked(timeoutMillis)
    }

    /**
     * Permanently closes this channel without closing its stream and transfers stream ownership.
     *
     * Detach is serialized after any active request and may succeed exactly once. Later channel
     * operations fail as closed; later [close] calls are no-ops for the detached stream.
     */
    fun detach(): BlockingDuplexByteStream = synchronized(ioLock) {
        synchronized(stateLock) {
            if (closed) {
                val state = if (detached) "already detached" else "closed"
                throw IphoneUsbException.DeviceUnavailable("Lockdown plist channel is $state")
            }
            detached = true
            closed = true
            connection
        }
    }

    override fun close() {
        val shouldClose = synchronized(stateLock) {
            if (closed) false else {
                closed = true
                true
            }
        }
        if (shouldClose && !detached) connection.close()
    }

    private fun sendLocked(message: LockdownPlistValue.Dictionary) {
        val xml = encode(message).toByteArray(Charsets.UTF_8)
        if (xml.isEmpty() || xml.size > maximumMessageBytes) {
            throw IphoneUsbException.Protocol("Lockdown plist message length ${xml.size} is outside 1..$maximumMessageBytes")
        }
        val frame = ByteArray(LENGTH_BYTES + xml.size)
        putU32(frame, 0, xml.size.toLong())
        xml.copyInto(frame, LENGTH_BYTES)
        connection.send(frame)
    }

    private fun receiveLocked(timeoutMillis: Long): LockdownPlistValue.Dictionary {
        validateTimeout(timeoutMillis)
        val deadlineNanos = System.nanoTime() + timeoutMillis * NANOS_PER_MILLISECOND
        val header = readFully(LENGTH_BYTES, deadlineNanos, header = true)
        val length = readU32(header, 0)
        if (length !in 1..maximumMessageBytes.toLong()) {
            if (compatibilityReplies) throw LockdownReplyFailure(LockdownReplyProblem.INVALID_LENGTH)
            throw IphoneUsbException.Protocol("Invalid Lockdown plist message length $length (maximum $maximumMessageBytes)")
        }
        val body = readFully(length.toInt(), deadlineNanos, header = false)
        if (!compatibilityReplies) return parse(body)
        if (body.size >= BINARY_MAGIC.size && BINARY_MAGIC.indices.all { body[it] == BINARY_MAGIC[it] }) {
            return try {
                convertBinaryValue(BplistCodec.decode(body)) as? LockdownPlistValue.Dictionary
                    ?: throw IllegalArgumentException("Binary Lockdown root is not a dictionary")
            } catch (_: IllegalArgumentException) {
                throw LockdownReplyFailure(LockdownReplyProblem.INVALID_BINARY)
            }
        }
        return try {
            parse(body)
        } catch (_: IphoneUsbException.Protocol) {
            throw LockdownReplyFailure(LockdownReplyProblem.INVALID_XML)
        }
    }

    private fun readFully(byteCount: Int, deadlineNanos: Long, header: Boolean): ByteArray {
        val result = ByteArray(byteCount)
        var offset = 0
        while (offset < result.size) {
            val remainingNanos = deadlineNanos - System.nanoTime()
            if (remainingNanos <= 0) throw frameTimeout(header)
            val timeoutMillis = maxOf(1L, (remainingNanos + NANOS_PER_MILLISECOND - 1) / NANOS_PER_MILLISECOND)
            val chunk = connection.recv(result.size - offset, timeoutMillis)
                ?: throw frameTimeout(header)
            if (chunk.isEmpty()) {
                if (compatibilityReplies) {
                    val problem = when {
                        !header -> LockdownReplyProblem.BODY_EOF
                        offset == 0 -> LockdownReplyProblem.HEADER_EOF
                        else -> LockdownReplyProblem.TRUNCATED_HEADER
                    }
                    throw LockdownReplyFailure(problem)
                }
                throw IphoneUsbException.Protocol("USBMUX TCP stream ended inside a Lockdown plist frame")
            }
            chunk.copyInto(result, offset)
            offset += chunk.size
        }
        return result
    }

    private fun frameTimeout(header: Boolean): IOException {
        if (!compatibilityReplies) {
            return IphoneUsbException.TimedOut("Timed out while reading Lockdown plist frame")
        }
        val problem = if (header) LockdownReplyProblem.HEADER_TIMEOUT else LockdownReplyProblem.BODY_TIMEOUT
        return LockdownReplyFailure(problem)
    }

    // BplistCodec bounds allocations, nesting, and expanded visits before conversion.
    private fun convertBinaryValue(value: Any?): LockdownPlistValue = when (value) {
        is Map<*, *> -> {
            require(value.size <= MAXIMUM_DICTIONARY_ENTRIES)
            val entries = LinkedHashMap<String, LockdownPlistValue>(value.size)
            value.forEach { (key, entry) ->
                require(key is String)
                entries[key] = convertBinaryValue(entry)
            }
            LockdownPlistValue.Dictionary(entries)
        }
        is String -> LockdownPlistValue.Text(value)
        is Long -> LockdownPlistValue.Integer(value)
        is kotlin.Boolean -> LockdownPlistValue.Boolean(value)
        is ByteArray -> LockdownPlistValue.Data(value)
        is List<*>, is java.util.Date, is Float, is Double, null -> LockdownPlistValue.Supplemental
        else -> throw IllegalArgumentException("Unsupported binary Lockdown value")
    }

    private fun parse(xml: ByteArray): LockdownPlistValue.Dictionary {
        try {
            val parser = Xml.newPullParser().apply {
                setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
                setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
                setInput(StringReader(xml.toString(Charsets.UTF_8)))
            }
            if (parser.nextTag() != XmlPullParser.START_TAG || parser.name != "plist") {
                throw IphoneUsbException.Protocol("Lockdown plist root must be <plist>")
            }
            if (parser.nextTag() != XmlPullParser.START_TAG) {
                throw IphoneUsbException.Protocol("Lockdown plist must contain exactly one root value")
            }
            val value = parseValue(parser, 0)
            if (parser.nextTag() != XmlPullParser.END_TAG || parser.name != "plist") {
                throw IphoneUsbException.Protocol("Lockdown plist must contain exactly one root value")
            }
            while (true) {
                when (parser.nextToken()) {
                    XmlPullParser.END_DOCUMENT -> break
                    XmlPullParser.TEXT, XmlPullParser.IGNORABLE_WHITESPACE -> {
                        if (!parser.text.orEmpty().isBlank()) {
                            throw IphoneUsbException.Protocol("Unexpected content after Lockdown plist")
                        }
                    }
                    else -> throw IphoneUsbException.Protocol("Unexpected content after Lockdown plist")
                }
            }
            return value as? LockdownPlistValue.Dictionary
                ?: throw IphoneUsbException.Protocol("Lockdown plist root value must be <dict>")
        } catch (error: IphoneUsbException) {
            throw error
        } catch (error: Exception) {
            throw IphoneUsbException.Protocol("Invalid Lockdown plist XML: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    private fun parseValue(parser: XmlPullParser, depth: Int): LockdownPlistValue {
        if (depth > MAXIMUM_NESTING) throw IphoneUsbException.Protocol("Lockdown plist nesting exceeds $MAXIMUM_NESTING")
        return when (parser.name) {
            "dict" -> {
                val entries = LinkedHashMap<String, LockdownPlistValue>()
                while (parser.nextTag() == XmlPullParser.START_TAG) {
                    if (parser.name != "key" || entries.size == MAXIMUM_DICTIONARY_ENTRIES) {
                        throw IphoneUsbException.Protocol("Invalid Lockdown plist dictionary")
                    }
                    val keyText = simpleText(parser, "key")
                    if (entries.containsKey(keyText)) throw IphoneUsbException.Protocol("Duplicate Lockdown plist key '$keyText'")
                    if (parser.nextTag() != XmlPullParser.START_TAG) {
                        throw IphoneUsbException.Protocol("Lockdown plist dictionary value is missing")
                    }
                    entries[keyText] = parseValue(parser, depth + 1)
                }
                if (parser.name != "dict") throw IphoneUsbException.Protocol("Invalid Lockdown plist dictionary")
                LockdownPlistValue.Dictionary(entries)
            }
            "string" -> LockdownPlistValue.Text(simpleText(parser, "string"))
            "integer" -> LockdownPlistValue.Integer(
                simpleText(parser, "integer").trim().toLongOrNull()
                    ?: throw IphoneUsbException.Protocol("Invalid Lockdown plist integer"),
            )
            "true" -> {
                requireEmpty(parser, "true")
                LockdownPlistValue.Boolean(true)
            }
            "false" -> {
                requireEmpty(parser, "false")
                LockdownPlistValue.Boolean(false)
            }
            "data" -> {
                val encoded = simpleText(parser, "data").filterNot(Char::isWhitespace)
                try {
                    LockdownPlistValue.Data(Base64Compat.decode(encoded))
                } catch (error: IllegalArgumentException) {
                    throw IphoneUsbException.Protocol("Invalid base64 Lockdown plist data")
                }
            }
            "array", "date", "real" -> {
                if (!compatibilityReplies) {
                    throw IphoneUsbException.Protocol("Unsupported Lockdown plist value <${parser.name}>")
                }
                parseSupplementalValue(parser, depth)
                LockdownPlistValue.Supplemental
            }
            else -> throw IphoneUsbException.Protocol("Unsupported Lockdown plist value <${parser.name}>")
        }
    }

    private fun parseSupplementalValue(parser: XmlPullParser, depth: Int) {
        when (parser.name) {
            "array" -> {
                var entries = 0
                while (parser.nextTag() == XmlPullParser.START_TAG) {
                    if (++entries > MAXIMUM_DICTIONARY_ENTRIES) {
                        throw IphoneUsbException.Protocol("Lockdown plist array is too large")
                    }
                    parseValue(parser, depth + 1)
                }
                if (parser.name != "array") throw IphoneUsbException.Protocol("Invalid Lockdown plist array")
            }
            "date" -> {
                if (!PLIST_DATE.matches(simpleText(parser, "date").trim())) {
                    throw IphoneUsbException.Protocol("Invalid Lockdown plist date")
                }
            }
            "real" -> {
                val raw = simpleText(parser, "real").trim()
                if (raw.toDoubleOrNull() == null && raw.lowercase() !in NON_FINITE_REALS) {
                    throw IphoneUsbException.Protocol("Invalid Lockdown plist real")
                }
            }
        }
    }

    private fun encode(message: LockdownPlistValue.Dictionary): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
        append("<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" \"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">")
        append("<plist version=\"1.0\">")
        appendValue(message, 0)
        append("</plist>")
    }

    private fun StringBuilder.appendValue(value: LockdownPlistValue, depth: Int) {
        if (depth > MAXIMUM_NESTING) throw IphoneUsbException.Protocol("Lockdown plist nesting exceeds $MAXIMUM_NESTING")
        when (value) {
            is LockdownPlistValue.Dictionary -> {
                if (value.entries.size > MAXIMUM_DICTIONARY_ENTRIES) {
                    throw IphoneUsbException.Protocol("Lockdown plist dictionary exceeds $MAXIMUM_DICTIONARY_ENTRIES entries")
                }
                append("<dict>")
                value.entries.forEach { (key, entryValue) ->
                    append("<key>").appendEscaped(key).append("</key>")
                    appendValue(entryValue, depth + 1)
                }
                append("</dict>")
            }
            is LockdownPlistValue.Text -> append("<string>").appendEscaped(value.value).append("</string>")
            is LockdownPlistValue.Integer -> append("<integer>").append(value.value).append("</integer>")
            is LockdownPlistValue.Boolean -> append(if (value.value) "<true/>" else "<false/>")
            is LockdownPlistValue.Data -> append("<data>")
                .append(Base64Compat.encode(value.bytes))
                .append("</data>")
            LockdownPlistValue.Supplemental ->
                throw IphoneUsbException.Protocol("Supplemental Lockdown values are receive-only")
        }
    }

    private fun StringBuilder.appendEscaped(value: String): StringBuilder = apply {
        value.forEach { character ->
            append(
                when (character) {
                    '&' -> "&amp;"
                    '<' -> "&lt;"
                    '>' -> "&gt;"
                    '\"' -> "&quot;"
                    '\'' -> "&apos;"
                    else -> character.toString()
                },
            )
        }
    }

    private fun simpleText(parser: XmlPullParser, name: String): String {
        val text = StringBuilder()
        while (true) {
            when (parser.nextToken()) {
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> text.append(parser.text.orEmpty())
                XmlPullParser.ENTITY_REF -> text.append(
                    parser.text ?: throw IphoneUsbException.Protocol("Unknown entity in Lockdown plist <$name>"),
                )
                XmlPullParser.END_TAG -> {
                    if (parser.name != name) throw IphoneUsbException.Protocol("Invalid Lockdown plist <$name>")
                    return text.toString()
                }
                XmlPullParser.START_TAG -> throw IphoneUsbException.Protocol("Lockdown plist <$name> must not contain elements")
                XmlPullParser.END_DOCUMENT -> throw IphoneUsbException.Protocol("Lockdown plist ended inside <$name>")
            }
        }
    }

    private fun requireEmpty(parser: XmlPullParser, name: String) {
        if (parser.nextTag() != XmlPullParser.END_TAG || parser.name != name) {
            throw IphoneUsbException.Protocol("Lockdown plist <$name> must be empty")
        }
    }

    private fun checkOpen() {
        synchronized(stateLock) {
            if (closed) throw IphoneUsbException.DeviceUnavailable("Lockdown plist channel is closed")
        }
    }

    private fun validateTimeout(timeoutMillis: Long) {
        require(timeoutMillis in 1..MAXIMUM_TIMEOUT_MILLIS) {
            "timeoutMillis must be between 1 and $MAXIMUM_TIMEOUT_MILLIS"
        }
    }

    private companion object {
        const val LENGTH_BYTES = 4
        const val DEFAULT_MAXIMUM_MESSAGE_BYTES = 1 * 1024 * 1024
        const val ABSOLUTE_MAXIMUM_MESSAGE_BYTES = 4 * 1024 * 1024
        const val DEFAULT_TIMEOUT_MILLIS = 5_000L
        const val MAXIMUM_TIMEOUT_MILLIS = 5 * 60_000L
        const val MAXIMUM_NESTING = 64
        const val MAXIMUM_DICTIONARY_ENTRIES = 1_024
        const val NANOS_PER_MILLISECOND = 1_000_000L
        val BINARY_MAGIC = "bplist00".toByteArray(Charsets.US_ASCII)
        val PLIST_DATE = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}([.][0-9]+)?Z")
        val NON_FINITE_REALS = setOf("nan", "inf", "+inf", "-inf", "infinity", "+infinity", "-infinity")

        fun putU32(target: ByteArray, offset: Int, value: Long) {
            target[offset] = (value ushr 24).toByte()
            target[offset + 1] = (value ushr 16).toByte()
            target[offset + 2] = (value ushr 8).toByte()
            target[offset + 3] = value.toByte()
        }

        fun readU32(source: ByteArray, offset: Int): Long =
            ((source[offset].toLong() and 0xff) shl 24) or
                ((source[offset + 1].toLong() and 0xff) shl 16) or
                ((source[offset + 2].toLong() and 0xff) shl 8) or
                (source[offset + 3].toLong() and 0xff)
    }
}
