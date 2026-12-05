package local.headunit.diplay

import java.util.Locale

/** Keep phone selection separate from the Bluetooth controller's stored link keys. */
internal object WirelessPhoneReconnect {
    private val bluetoothAddress = Regex("[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}")
    private const val PAGE_TIMEOUT = 0x04
    private const val AUTHENTICATION_FAILURE = 0x05
    private const val PIN_OR_KEY_MISSING = 0x06
    private const val CONNECTION_TIMEOUT = 0x08
    private const val ACL_CONNECTION_ALREADY_EXISTS = 0x0b
    private const val COMMAND_DISALLOWED = 0x0c
    const val REMEMBERED_ACL_CLOSE_RETRY_MS = 650L
    private const val AUTOMATIC_SELECTION_WINDOW_MS = 180_000L

    /** Give each peer a chance without resetting the request deadline between attempts. */
    fun selectReachablePhone(
        candidates: List<String>, startedAt: Long, now: () -> Long, attemptLimitMs: Long,
        tryPhone: (String, Long) -> Boolean,
    ): String? {
        for (phone in candidates) {
            val timeoutMs = selectionTimeRemainingMs(startedAt, now()).coerceAtMost(attemptLimitMs)
            if (timeoutMs <= 0) return null
            if (tryPhone(phone, timeoutMs)) return phone
        }
        return null
    }

    /** Probe only one unpaired device, then wait for the phone's OS consent to establish a bond. */
    fun discoveredCandidate(
        peers: List<Pair<String, String>>, unavailable: Collection<String>, allowUnidentified: Boolean,
    ): String? {
        val excluded = unavailable.mapNotNull(::normalizeAddress).toSet()
        val eligible = peers.mapNotNull { (rawAddress, name) ->
            val address = normalizeAddress(rawAddress)
            address?.takeUnless { it in excluded }?.let { it to name }
        }
        eligible.firstOrNull { (_, name) -> name.contains("iphone", ignoreCase = true) }?.let { return it.first }
        return if (allowUnidentified) eligible.map { it.first }.distinct().singleOrNull() else null
    }

    fun nextSelectionExclusions(
        current: String?, candidates: Collection<String>, unavailable: Collection<String>,
        startedAt: Long, now: Long,
    ): ArrayList<String>? {
        val address = normalizeAddress(current) ?: return null
        if (!canContinueSelection(startedAt, now)) return null
        val excluded = (unavailable.mapNotNull(::normalizeAddress) + address).toSet()
        if (candidates.mapNotNull(::normalizeAddress).none { it !in excluded }) return null
        return ArrayList(excluded)
    }

    /** A first authenticated pairing can end its control link while the Wi-Fi configuration is pending. */
    fun coldHandoffRetryTarget(
        peer: String?, bonds: Collection<String>, projectedHistory: Collection<String>,
        authenticated: Boolean, wifiConfigurationsSent: Int, projectionInProgress: Boolean,
        retryAlreadyUsed: Boolean, startedAt: Long, now: Long,
    ): String? {
        if (!authenticated || wifiConfigurationsSent < 1 || projectionInProgress ||
            retryAlreadyUsed || !canContinueSelection(startedAt, now)) return null
        val address = normalizeAddress(peer) ?: return null
        return address.takeIf { target ->
            projectedHistory.none { normalizeAddress(it) == target } &&
                bonds.any { normalizeAddress(it) == target }
        }
    }

    data class Selection(val remembered: String?, val reason: String)

    @JvmStatic
    fun isBluetoothAddress(value: String?): Boolean =
        value != null && value != "00:00:00:00:00:00" && bluetoothAddress.matches(value)

    @JvmStatic
    fun canContinueSelection(startedAt: Long, now: Long): Boolean =
        selectionTimeRemainingMs(startedAt, now) > 0

    fun selectionTimeRemainingMs(startedAt: Long, now: Long): Long =
        if (startedAt in 1..now) (AUTOMATIC_SELECTION_WINDOW_MS - (now - startedAt)).coerceAtLeast(0) else 0

    fun choose(saved: String?, adapter: String, reselect: Boolean): Selection {
        if (reselect) return Selection(null, "user_requested")
        if (saved.isNullOrEmpty()) return Selection(null, "no_saved_phone")
        val entry = saved.split('|', limit = 2)
        if (entry.size != 2 || !isBluetoothAddress(entry[0]) || !isBluetoothAddress(entry[1])) {
            return Selection(null, "invalid_saved_phone")
        }
        if (!entry[0].equals(adapter, ignoreCase = true)) return Selection(null, "different_adapter")
        return Selection(entry[1], "remembered")
    }

    fun chooseForAdapter(
        projected: String?, saved: String?, legacy: String?, adapter: String, reselect: Boolean,
    ): Selection {
        if (reselect) return choose(null, adapter, true)
        val lastProjected = choose(projected, adapter, false)
        if (lastProjected.remembered != null) return lastProjected
        val lastSaved = choose(saved, adapter, false)
        if (lastSaved.remembered != null) return lastSaved
        val migrated = choose(legacy, adapter, false)
        return if (migrated.remembered != null || saved == null) migrated else lastSaved
    }

    fun projectedHistoryKey(verifiedKey: String): String = "$verifiedKey.projected_mru"

    private fun normalizeAddress(value: String?): String? =
        value?.takeIf(::isBluetoothAddress)?.uppercase(Locale.US)

    /** Restore newest first. The single verified record also covers upgrades from older builds. */
    fun readProjectedHistory(saved: String?, verifiedRecord: String?, adapter: String): List<String> {
        val currentAdapter = normalizeAddress(adapter) ?: return emptyList()
        val history = if (saved != null && saved.substringBefore('|', "").equals(currentAdapter, true)) {
            saved.substringAfter('|').split(',')
        } else {
            emptyList()
        }
        // Older builds update only the single verified record. If one was used since the last
        // history write, its projected peer is newer than the retained history.
        val lastVerified = choose(verifiedRecord, currentAdapter, reselect = false).remembered
        return (listOfNotNull(lastVerified) + history).mapNotNull(::normalizeAddress).distinct()
    }

    /** Persist only after this adapter's authenticated phone has submitted its first picture. */
    fun updateProjectedHistory(
        saved: String?, verifiedRecord: String?, adapter: String, confirmedRecord: String,
    ): String? {
        val currentAdapter = normalizeAddress(adapter) ?: return null
        val projected = normalizeAddress(choose(confirmedRecord, currentAdapter, reselect = false).remembered)
            ?: return null
        val history = readProjectedHistory(saved, verifiedRecord, currentAdapter)
        return "$currentAdapter|" + (listOf(projected) + history.filterNot { it == projected }).joinToString(",")
    }

    /** Availability is established by paging an existing bond, not by discoverability in Settings. */
    fun bondedCandidates(
        preferred: String?, bonded: Collection<String>, unavailablePhones: Collection<String> = emptySet(),
        projectedHistory: List<String> = emptyList(),
    ): List<String> {
        val peers = bonded.mapNotNull(::normalizeAddress).toSortedSet()
        peers.removeAll(unavailablePhones.mapNotNull(::normalizeAddress).toSet())
        val ordered = ArrayList<String>(peers.size)
        for (address in projectedHistory) {
            val peer = normalizeAddress(address) ?: continue
            if (peers.remove(peer)) ordered.add(peer)
        }
        val fallback = normalizeAddress(preferred)
        if (fallback != null && peers.remove(fallback)) ordered.add(fallback)
        ordered.addAll(peers)
        return ordered
    }

    enum class TransportIdentity { MATCH, MISMATCH, UNAVAILABLE }

    private val rawBluetoothAddress = Regex("[0-9A-Fa-f]{12}")

    private fun normalizeTransportAddress(value: String?): String? {
        val address = value?.trim() ?: return null
        val compact = when {
            bluetoothAddress.matches(address) -> address.replace(":", "")
            rawBluetoothAddress.matches(address) -> address
            else -> return null
        }.uppercase(Locale.US)
        return compact.takeUnless { it == "000000000000" || it == "FFFFFFFFFFFF" || it == "020000000000" }
    }

    /** Compare the selected RFCOMM peer with the deviceID in the AirPlay endpoint SETUP. */
    fun transportIdentity(rfcommAddress: String?, setupDeviceId: String?): TransportIdentity {
        val expected = normalizeTransportAddress(rfcommAddress) ?: return TransportIdentity.UNAVAILABLE
        val declared = normalizeTransportAddress(setupDeviceId) ?: return TransportIdentity.UNAVAILABLE
        return if (expected == declared) TransportIdentity.MATCH else TransportIdentity.MISMATCH
    }

    enum class ControllerDecision(val authorized: Boolean) {
        MATCH(true), VERIFIED_KEY_ALIAS(true), NEW_BINDING(true), VERIFIED_TRANSPORT_BINDING(true),
        VERIFIED_SHARED_KEY_BINDING(true), VERIFIED_OVERLAPPING_CONTROLLER_BINDING(true),
        VERIFIED_SHARED_CONTROLLER_ENROLLMENT(true),
        UNVERIFIED(false), OTHER_PHONE(false), SAVED_BINDING_MISMATCH(false), TRANSPORT_ADDRESS_MISMATCH(false),
    }

    fun controllerDecision(
        controller: String?, provedKey: String?, expected: String?, trustedKey: String?,
        otherControllers: Set<String>, otherKeys: Set<String>,
        transportIdentity: TransportIdentity = TransportIdentity.UNAVAILABLE, allowBindingRepair: Boolean = false,
        otherTransportVerifiedKeys: Set<String> = emptySet(),
        otherTransportVerifiedControllers: Set<String> = emptySet(),
        selectedTransportVerifiedKey: String? = null,
        iap2TransportIdentity: TransportIdentity = TransportIdentity.UNAVAILABLE,
        selectedControllerAliases: Set<String> = emptySet(),
        otherTransportVerifiedControllerPins: Map<String, Set<String>> = emptyMap(),
        allowFirstBinding: Boolean = false,
    ): ControllerDecision {
        if (controller.isNullOrBlank() || provedKey.isNullOrBlank()) return ControllerDecision.UNVERIFIED
        if (controller in otherTransportVerifiedControllers) {
            if (provedKey in otherTransportVerifiedKeys) {
                val sameStoredTuple = otherTransportVerifiedControllerPins[controller]?.contains(provedKey) == true
                val bothTransportsMatch = transportIdentity == TransportIdentity.MATCH &&
                    iap2TransportIdentity == TransportIdentity.MATCH
                // A verified tuple can be shared by multiple phones. Enroll only a selected
                // phone without a binding, during its own authenticated Bluetooth handoff.
                if (allowBindingRepair && allowFirstBinding && bothTransportsMatch && sameStoredTuple &&
                    expected == null && trustedKey == null && selectedTransportVerifiedKey == null &&
                    selectedControllerAliases.isEmpty()
                ) {
                    return ControllerDecision.VERIFIED_SHARED_CONTROLLER_ENROLLMENT
                }
                val knownSelectedAlias = controller == expected || controller in selectedControllerAliases
                if (!knownSelectedAlias || controller in otherControllers) return ControllerDecision.OTHER_PHONE
                if (transportIdentity == TransportIdentity.MISMATCH || iap2TransportIdentity == TransportIdentity.MISMATCH) {
                    return ControllerDecision.TRANSPORT_ADDRESS_MISMATCH
                }
                val exactBinding = controller == expected && provedKey == trustedKey
                return if (bothTransportsMatch && (exactBinding || (allowBindingRepair && sameStoredTuple))) {
                    ControllerDecision.VERIFIED_OVERLAPPING_CONTROLLER_BINDING
                } else ControllerDecision.OTHER_PHONE
            }
            // Identifiers can collide across phones. Require the selected phone's distinct,
            // previously verified key and corroborating transport before accepting either alias.
            val selectedKeyMatches = controller == expected && provedKey == trustedKey &&
                provedKey == selectedTransportVerifiedKey && provedKey !in otherTransportVerifiedKeys
            if (!selectedKeyMatches) return ControllerDecision.OTHER_PHONE
            if (transportIdentity == TransportIdentity.MISMATCH || iap2TransportIdentity == TransportIdentity.MISMATCH) {
                return ControllerDecision.TRANSPORT_ADDRESS_MISMATCH
            }
            return if (transportIdentity == TransportIdentity.MATCH || iap2TransportIdentity == TransportIdentity.MATCH) {
                ControllerDecision.MATCH
            } else ControllerDecision.OTHER_PHONE
        }
        val canRepair = allowBindingRepair && transportIdentity == TransportIdentity.MATCH
        // A key can be registered to more than one controller ID. Keep existing ownership of
        // foreign controller IDs, and require a Bluetooth-correlated encrypted SETUP to bind a new one.
        if (provedKey in otherTransportVerifiedKeys) {
            return when {
                controller in otherControllers -> ControllerDecision.OTHER_PHONE
                transportIdentity == TransportIdentity.MISMATCH ||
                    iap2TransportIdentity == TransportIdentity.MISMATCH -> ControllerDecision.TRANSPORT_ADDRESS_MISMATCH
                controller == expected && provedKey == trustedKey && provedKey == selectedTransportVerifiedKey ->
                    ControllerDecision.MATCH
                canRepair && (selectedTransportVerifiedKey == null ||
                    provedKey == selectedTransportVerifiedKey || controller == expected ||
                    iap2TransportIdentity == TransportIdentity.MATCH) ->
                    ControllerDecision.VERIFIED_SHARED_KEY_BINDING
                else -> ControllerDecision.OTHER_PHONE
            }
        }
        return when {
            // A saved cryptographic pin is stronger than a deviceID whose meaning varies across senders.
            expected != null && provedKey == trustedKey && provedKey !in otherKeys &&
                controller !in otherControllers ->
                if (controller == expected) ControllerDecision.MATCH else ControllerDecision.VERIFIED_KEY_ALIAS
            transportIdentity == TransportIdentity.MISMATCH -> ControllerDecision.TRANSPORT_ADDRESS_MISMATCH
            controller in otherControllers || provedKey in otherKeys ->
                if (canRepair) ControllerDecision.VERIFIED_TRANSPORT_BINDING else ControllerDecision.OTHER_PHONE
            expected == null -> ControllerDecision.NEW_BINDING
            controller == expected && trustedKey == null -> ControllerDecision.MATCH
            canRepair -> ControllerDecision.VERIFIED_TRANSPORT_BINDING
            else -> ControllerDecision.SAVED_BINDING_MISMATCH
        }
    }

    data class OtherBindings(
        val controllers: Set<String>, val pinnedKeys: Set<String>, val transportVerifiedKeys: Set<String>,
        val transportVerifiedControllers: Set<String>, val selectedControllerAliases: Set<String>,
        val transportVerifiedControllerPins: Map<String, Set<String>>,
    )

    fun otherBindings(values: Map<String, *>, prefix: String, selectedPhone: String): OtherBindings {
        val selectedControllers = HashSet<String>()
        val otherControllers = HashSet<String>()
        val otherPins = HashSet<String>()
        val otherVerifiedPins = HashSet<String>()
        val otherVerifiedControllers = HashSet<String>()
        val otherVerifiedControllerPins = HashMap<String, MutableSet<String>>()
        for ((key, value) in values) {
            if (value !is String || value.isBlank() || !key.startsWith("$prefix.") || !key.endsWith(".controller")) continue
            val ownerKey = key.removeSuffix(".controller")
            val detail = ownerKey.removePrefix("$prefix.").split(".verified", limit = 2)
            if (detail.size != 2 || !isBluetoothAddress(detail[0])) continue
            val phone = when {
                detail[1].startsWith(".peer.") -> detail[1].removePrefix(".peer.")
                detail[1].isEmpty() -> choose(values[ownerKey] as? String, detail[0], false).remembered
                else -> null
            }
            if (!isBluetoothAddress(phone)) continue
            if (selectedPhone.equals(phone, ignoreCase = true)) {
                selectedControllers.add(value)
            } else {
                otherControllers.add(value)
                (values["$key.key_sha256"] as? String)?.takeIf(::isControllerKeyFingerprint)?.let { pin ->
                    otherPins.add(pin)
                    if (values["$key.transport_verified"] == true) {
                        otherVerifiedPins.add(pin)
                        otherVerifiedControllers.add(value)
                        otherVerifiedControllerPins.getOrPut(value) { HashSet() }.add(pin)
                    }
                }
            }
        }
        // A previous global controller alias can also appear as this phone's per-peer entry.
        // A public key explicitly pinned to another phone remains ineligible.
        return OtherBindings(
            otherControllers - selectedControllers, otherPins, otherVerifiedPins, otherVerifiedControllers,
            selectedControllers, otherVerifiedControllerPins,
        )
    }

    fun isControllerKeyFingerprint(value: String): Boolean =
        value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

    fun shouldDiscoverAfterPageFailure(stage: String, status: Int): Boolean =
        stage == "outbound_acl_failed" && (status == PAGE_TIMEOUT || status == CONNECTION_TIMEOUT)

    /** Only use this after the adapter reports terminal, peer-specific failure and cleanup. */
    fun canTryNextBondedPhone(stage: String, status: Int): Boolean = when (stage) {
        "outbound_acl_wait_timeout", "outbound_acl_closed_before_ready", "outbound_acl_closed_during_rfcomm",
        "outbound_remembered_probe_deadline", "outbound_sdp_no_iap2_service", "outbound_sdp_failed",
        "outbound_rfcomm_failed" -> true
        "outbound_acl_failed" -> shouldDiscoverAfterPageFailure(stage, status) ||
            status == ACL_CONNECTION_ALREADY_EXISTS || status == COMMAND_DISALLOWED
        "outbound_auth_failed" -> status == PIN_OR_KEY_MISSING || status == AUTHENTICATION_FAILURE
        "outbound_auth_disconnected", "outbound_encryption_disconnected" -> status in 1..0xff
        else -> false
    }

    fun updateTransportIdentity(
        previous: TransportIdentity, rfcommAddress: String?, reportedAddress: String?,
    ): TransportIdentity {
        val current = transportIdentity(rfcommAddress, reportedAddress)
        return when {
            previous == TransportIdentity.MISMATCH -> previous
            current == TransportIdentity.UNAVAILABLE -> previous
            else -> current
        }
    }

    fun retryDelayMs(
        stage: String, status: Int, remembered: Boolean, retries: Int, attemptElapsedMs: Long
    ): Long {
        if (stage == "outbound_acl_closed_during_rfcomm") {
            return if (remembered && retries == 0) REMEMBERED_ACL_CLOSE_RETRY_MS else 0L
        }
        if (stage != "outbound_acl_failed") return 0L
        // A connection can race a controller still completing inquiry or an incoming page.
        if (status == COMMAND_DISALLOWED) return if (retries == 0) 650L else 0L
        if (!remembered || status != ACL_CONNECTION_ALREADY_EXISTS) return 0L
        val retryIntervalMs = when (retries) {
            0 -> 3000L
            1 -> 7000L
            else -> return 0L
        }
        // Count the time already spent on the outgoing page. Keep a quiet period after
        // a terminal collision so calls do not loop quickly against the same radio state.
        return (retryIntervalMs - attemptElapsedMs.coerceAtLeast(0L)).coerceAtLeast(1500L)
    }

    fun isTransientAclFailure(stage: String, status: Int): Boolean {
        if (stage == "outbound_acl_wait_timeout") return true
        // This stage carries a terminal HCI controller status, separate from SDP and RFCOMM.
        if (stage != "outbound_acl_failed") return false
        return when (status) {
            PAGE_TIMEOUT, CONNECTION_TIMEOUT, ACL_CONNECTION_ALREADY_EXISTS -> true
            else -> false
        }
    }

    fun confirmedRecord(adapter: String, selected: String?, connected: String?): String? =
        selected?.takeIf {
            isBluetoothAddress(adapter) && isBluetoothAddress(it) && it.equals(connected, ignoreCase = true)
        }?.let { "$adapter|$it" }
}
