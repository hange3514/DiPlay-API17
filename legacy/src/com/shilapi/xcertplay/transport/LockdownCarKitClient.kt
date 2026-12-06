package com.shilapi.xcertplay.transport

import java.io.Closeable
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.concurrent.atomic.AtomicBoolean
import org.bouncycastle.tls.TlsFatalAlert
import org.bouncycastle.tls.TlsFatalAlertReceived

internal class LockdownPairingRejected(code: String) : IOException("Lockdown StartSession failed: $code")

/** A parsed StartService rejection. [code] contains an allowlisted token or "unrecognized". */
internal class LockdownServiceRejected(val code: String, val numericCode: Long? = null) :
    IOException("Lockdown StartService rejected: $code") {
    val canRetryOnFreshSession: Boolean
        get() = code == "ServiceLimit" || code == "SessionActive"
}

/**
 * Blocking minimum Lockdown path that opens the `com.apple.carkit.service` byte stream.
 *
 * Connect, plist receive, and TLS engine budgets are five seconds; writes retain the underlying
 * transport's bounded timeout. The returned stream is owned by the caller. This client never
 * closes its caller-owned [Iap2UsbMuxHost], persists a record, sends iAP2, or performs UI work.
 */
class LockdownCarKitClient @JvmOverloads constructor(
    private val host: Iap2UsbMuxHost,
    private val onDiagnostic: (String) -> Unit = {},
    private val compatibilityProbe: Boolean = false,
    private val useServiceLabel: Boolean = true,
) {
    @Throws(IphoneUsbException::class, GeneralSecurityException::class)
    fun open(pairedRecord: PairedRecord, label: String): BlockingDuplexByteStream =
        open(pairedRecord.pairRecord, label)

    @Throws(IphoneUsbException::class, GeneralSecurityException::class)
    fun open(pairRecord: LockdownPairRecord, label: String): BlockingDuplexByteStream =
        openService(pairRecord, label, CARKIT_SERVICE)

    fun openService(pairRecord: LockdownPairRecord, label: String, serviceName: String): BlockingDuplexByteStream {
        require(label.isNotBlank()) { "label must not be blank" }
        require(serviceName.isNotBlank()) { "serviceName must not be blank" }

        try {
            return openServiceOnce(pairRecord, label, serviceName, allowRetry = compatibilityProbe)
        } catch (error: LockdownServiceRejected) {
            if (!compatibilityProbe || !error.canRetryOnFreshSession || Thread.currentThread().isInterrupted) {
                throw error
            }
            // The prior authenticated connection has closed. Repeat only a definite rejection.
            diagnostic("start_service_retry", "started", "lockdownError=${error.code}")
            return openServiceOnce(pairRecord, label, serviceName, allowRetry = false)
        }
    }

    private fun openServiceOnce(
        pairRecord: LockdownPairRecord,
        label: String,
        serviceName: String,
        allowRetry: Boolean,
    ): BlockingDuplexByteStream {
        val lockdownConnection = step("lockdown_mux") {
            host.connect(
                destinationPort = Iap2UsbMuxHost.LOCKDOWN_PORT,
                timeoutMillis = STEP_TIMEOUT_MILLIS,
            )
        }
        val sessionTls = LockdownPlistChannel(lockdownConnection, compatibilityReplies = compatibilityProbe).use { plaintext ->
            val response = step("start_session_response") {
                plaintext.request(
                    LockdownPlistValue.Dictionary(
                        linkedMapOf(
                            "Label" to LockdownPlistValue.Text(label),
                            "Request" to LockdownPlistValue.Text("StartSession"),
                            "HostID" to LockdownPlistValue.Text(pairRecord.hostId),
                            "SystemBUID" to LockdownPlistValue.Text(pairRecord.systemBuid),
                        ),
                    ),
                    STEP_TIMEOUT_MILLIS,
                )
            }
            rejectError(response, request = "StartSession", phase = "start_session")
            diagnostic("start_session", "ok")
            val sslField = response.entries["EnableSessionSSL"]
            val enableSessionSsl = (sslField as? LockdownPlistValue.Boolean)?.value
            if (enableSessionSsl == null) {
                val reason = if (sslField == null) "missing_flag" else "non_boolean_flag"
                diagnostic("session_ssl", "failed", "reason=$reason")
                throw IphoneUsbException.Protocol("StartSession response omitted boolean EnableSessionSSL")
            }
            if (!enableSessionSsl) {
                diagnostic("session_ssl", "failed", "reason=flag_false")
                throw IphoneUsbException.Protocol("StartSession did not enable TLS")
            }
            diagnostic("session_ssl", "enabled")
            step("session_tls") {
                local.headunit.diplay.LegacyTlsChannel.open(
                    underlying = plaintext.detach(),
                    pairRecord = pairRecord,
                    handshakeTimeoutMillis = STEP_TIMEOUT_MILLIS,
                )
            }
        }

        val secureLockdown = LockdownPlistChannel(sessionTls, compatibilityReplies = compatibilityProbe)
        var serviceStream: BlockingDuplexByteStream? = null
        var handedOver = false
        try {
            val fields = linkedMapOf(
                "Request" to LockdownPlistValue.Text("StartService"),
                "Service" to LockdownPlistValue.Text(serviceName),
            )
            val labelled = compatibilityProbe && useServiceLabel
            if (labelled) fields["Label"] = LockdownPlistValue.Text(label)
            val requestShape = if (compatibilityProbe) {
                if (labelled) "label=present" else "label=omitted"
            } else ""
            val response = step("start_service_response", requestShape) {
                secureLockdown.request(LockdownPlistValue.Dictionary(fields), STEP_TIMEOUT_MILLIS)
            }
            try {
                rejectError(response, request = "StartService", phase = "start_service")
            } catch (error: LockdownServiceRejected) {
                // Keep the original error and never follow up for a phone protection response.
                if (!(allowRetry && error.canRetryOnFreshSession) && error.code in VERSION_EVIDENCE_ERRORS &&
                    !Thread.currentThread().isInterrupted
                ) {
                    reportProductVersion(secureLockdown, label)
                }
                throw error
            }
            val portField = response.entries["Port"]
            val port = (portField as? LockdownPlistValue.Integer)?.value
            if (port == null) {
                val reason = if (portField == null) "missing_port" else "non_integer_port"
                diagnostic("start_service", "failed", "reason=$reason")
                throw IphoneUsbException.Protocol("StartService response omitted integer Port")
            }
            if (port !in 1..0xffff) {
                diagnostic("start_service", "failed", "reason=port_out_of_range")
                throw IphoneUsbException.Protocol("StartService returned an invalid Port")
            }
            val sslField = response.entries["EnableServiceSSL"]
            if (compatibilityProbe && sslField != null && sslField !is LockdownPlistValue.Boolean) {
                diagnostic("start_service", "failed", "reason=non_boolean_service_ssl")
                throw IphoneUsbException.Protocol("StartService response EnableServiceSSL was not boolean")
            }
            val enableServiceSsl = (sslField as? LockdownPlistValue.Boolean)?.value ?: false
            val sslShape = when (sslField) {
                null -> "absent"
                is LockdownPlistValue.Boolean -> "boolean"
                else -> "non_boolean"
            }
            diagnostic("start_service", "ok", "port=$port serviceSsl=$enableServiceSsl sslField=$sslShape")

            val serviceConnection = step("service_mux") {
                host.connect(
                    destinationPort = port.toInt(),
                    timeoutMillis = STEP_TIMEOUT_MILLIS,
                )
            }
            val readyStream = if (enableServiceSsl) {
                step("service_tls") {
                    local.headunit.diplay.LegacyTlsChannel.open(
                        underlying = serviceConnection,
                        pairRecord = pairRecord,
                        handshakeTimeoutMillis = STEP_TIMEOUT_MILLIS,
                    )
                }
            } else {
                diagnostic("service_tls", "skipped", "reason=not_requested")
                serviceConnection
            }
            serviceStream = readyStream
            val ownedStream = CarkitServiceStream(readyStream, secureLockdown)
            serviceStream = null
            handedOver = true
            diagnostic("ready", "ok")
            return ownedStream
        } finally {
            if (!handedOver) {
                try {
                    serviceStream?.close()
                } finally {
                    secureLockdown.close()
                }
            }
        }
    }

    private fun reportProductVersion(channel: LockdownPlistChannel, label: String) {
        val response = try {
            channel.request(
                LockdownPlistValue.Dictionary(
                    linkedMapOf(
                        "Label" to LockdownPlistValue.Text(label),
                        "Request" to LockdownPlistValue.Text("GetValue"),
                        "Key" to LockdownPlistValue.Text("ProductVersion"),
                    ),
                ),
                PRODUCT_VERSION_TIMEOUT_MILLIS,
            )
        } catch (_: Exception) {
            diagnostic("product_version", "unavailable", "reason=request_failed")
            return
        }
        val value = (response.entries["Value"] as? LockdownPlistValue.Text)?.value
        if ("Error" in response.entries || value == null || !PRODUCT_VERSION.matches(value)) {
            diagnostic("product_version", "unavailable", "reason=unexpected_response")
            return
        }
        diagnostic("product_version", "ok", "iosVersion=$value")
    }

    /** Keeps the Lockdown session that created carkit alive for the service stream's lifetime. */
    private class CarkitServiceStream(
        private val service: BlockingDuplexByteStream,
        private val lockdown: Closeable,
    ) : BlockingDuplexByteStream {
        private val closed = AtomicBoolean(false)

        override fun send(data: ByteArray) = service.send(data)

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? =
            service.recv(maxBytes, timeoutMillis)

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            try {
                service.close()
            } finally {
                lockdown.close()
            }
        }
    }

    private inline fun <T> step(phase: String, fields: String = "", action: () -> T): T {
        val started = System.nanoTime()
        val fieldPrefix = if (fields.isEmpty()) "" else "$fields "
        return try {
            val value = action()
            diagnostic(phase, "ok", "${fieldPrefix}elapsedMs=${(System.nanoTime() - started) / 1_000_000}")
            value
        } catch (error: Throwable) {
            val type = error.javaClass.simpleName.takeIf(DIAGNOSTIC_TYPE::matches) ?: "Exception"
            val detail = when {
                !compatibilityProbe -> ""
                error is LockdownReplyFailure -> " reason=${error.problem.token}"
                error is TlsFatalAlertReceived -> " reason=tls_peer_alert tlsAlert=${error.alertDescription}"
                error is TlsFatalAlert -> " reason=tls_local_alert tlsAlert=${error.alertDescription}"
                else -> ""
            }
            diagnostic(phase, "failed", "${fieldPrefix}errorType=$type$detail elapsedMs=${(System.nanoTime() - started) / 1_000_000}")
            throw error
        }
    }

    private fun diagnostic(phase: String, result: String, fields: String = "") {
        runCatching {
            val suffix = if (fields.isEmpty()) "" else " $fields"
            onDiagnostic("phase=$phase result=$result$suffix")
        }
    }

    private fun rejectError(response: LockdownPlistValue.Dictionary, request: String, phase: String) {
        val error = response.entries["Error"] ?: return
        val code = when (error) {
            is LockdownPlistValue.Text -> {
                val token = error.value.takeIf(KNOWN_ERROR_TOKENS::contains) ?: "unrecognized"
                diagnostic(phase, "failed", "reason=response_error lockdownError=$token")
                error.value
            }
            is LockdownPlistValue.Integer -> {
                val text = (response.entries["ErrorString"] as? LockdownPlistValue.Text)?.value
                val token = text?.takeIf(KNOWN_ERROR_TOKENS::contains) ?: "unrecognized"
                diagnostic(phase, "failed", "reason=response_error lockdownError=$token lockdownCode=${error.value}")
                text ?: error.value.toString()
            }
            else -> {
                diagnostic(phase, "failed", "reason=invalid_error_field_type")
                throw IphoneUsbException.Protocol("$request response Error was not text or integer")
            }
        }
        if (request == "StartSession" && (code == "InvalidPairRecord" || code == "InvalidHostID" || code == "MissingPairRecord")) {
            throw LockdownPairingRejected(code)
        }
        if (compatibilityProbe && request == "StartService") {
            val token = code.takeIf(KNOWN_ERROR_TOKENS::contains) ?: "unrecognized"
            throw LockdownServiceRejected(token, (error as? LockdownPlistValue.Integer)?.value)
        }
        throw IphoneUsbException.Protocol("Lockdown $request failed: $code")
    }

    private companion object {
        const val STEP_TIMEOUT_MILLIS = 5_000L
        const val PRODUCT_VERSION_TIMEOUT_MILLIS = 750L
        val PRODUCT_VERSION = Regex("[0-9]{1,3}([.][0-9]{1,3}){1,3}")
        val VERSION_EVIDENCE_ERRORS = setOf("InvalidService", "NotSupported", "ServiceLimit", "SessionActive")
        const val CARKIT_SERVICE = "com.apple.carkit.service"
        val DIAGNOSTIC_TYPE = Regex("[A-Za-z][A-Za-z0-9_]{0,47}")
        val KNOWN_ERROR_TOKENS = setOf(
            "InvalidPairRecord", "InvalidHostID", "MissingPairRecord", "PasswordProtected",
            "PairingDialogResponsePending", "UserDeniedPairing", "PairingProhibitedOverThisConnection",
            "InvalidService", "ServiceLimit", "InvalidSessionID", "MissingSessionID",
            "SessionInactive", "SessionActive", "DeviceNotActivated", "EscrowLocked",
            "MissingHostID", "MissingService", "InvalidArgument", "GetProhibited",
            "SetProhibited", "RemoveProhibited", "DeviceLocked", "NotSupported",
        )
    }
}
