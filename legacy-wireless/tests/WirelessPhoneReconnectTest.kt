package local.headunit.diplay

import com.shilapi.xcertplay.usbbt.UsbBtBluetoothAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Locale

class WirelessPhoneReconnectTest {
    @Test
    fun rememberedPeerRetriesOnlyOnceAfterAclClosesWhileOpeningRfcomm() {
        val stage = "outbound_acl_closed_during_rfcomm"
        assertEquals(650L, WirelessPhoneReconnect.retryDelayMs(stage, 0x13, true, 0, 2000L))
        assertEquals(0L, WirelessPhoneReconnect.retryDelayMs(stage, 0x13, true, 1, 2000L))
        assertEquals(0L, WirelessPhoneReconnect.retryDelayMs(stage, 0x13, false, 0, 2000L))
    }

    private val adapter = "02:aa:22:33:44:55"
    private val phone = "02:aa:bb:cc:dd:ee"
    private val saved = "$adapter|$phone"

    @Test fun savedPhoneMatchesAdapterCaseInsensitively() {
        val remembered = WirelessPhoneReconnect.choose(saved, adapter.uppercase(Locale.US), reselect = false)
        assertEquals(phone, remembered.remembered)
        assertEquals("remembered", remembered.reason)
    }

    @Test fun oneExplicitScanDoesNotChangeTheSavedPhone() {
        val rescan = WirelessPhoneReconnect.choose(saved, adapter, reselect = true)
        assertNull(rescan.remembered)
        assertEquals("user_requested", rescan.reason)
        assertEquals(phone, WirelessPhoneReconnect.choose(saved, adapter, reselect = false).remembered)
    }

    @Test fun reconnectPrefersLastProjectedPhoneOverProvisionalBluetoothPeer() {
        val provisional = "$adapter|02:66:77:88:99:00"
        assertEquals(phone, WirelessPhoneReconnect.chooseForAdapter(saved, provisional, null, adapter, false).remembered)
        assertNull(WirelessPhoneReconnect.chooseForAdapter(saved, provisional, null, adapter, true).remembered)
    }

    @Test fun lastProjectedBondIsTriedFirstAndCandidatesAreUnique() {
        val other = "02:11:22:33:44:55"
        val candidates = WirelessPhoneReconnect.bondedCandidates(
            phone, listOf(other, phone.uppercase(Locale.US), phone, "broken", "00:00:00:00:00:00"),
        )
        assertEquals(listOf(phone.uppercase(Locale.US), other), candidates)
    }

    @Test fun aDifferentBondIsAvailableEvenWhenThePreferredPhoneHasNoUsableKey() {
        val other = "02:11:22:33:44:55"
        assertEquals(listOf(other), WirelessPhoneReconnect.bondedCandidates(phone, listOf(other)))
        assertTrue(WirelessPhoneReconnect.bondedCandidates(phone, emptyList()).isEmpty())
    }

    @Test fun successfulProjectionHistorySurvivesReloadAndPromotesReturningPhones() {
        val phoneA = "02:11:22:33:44:55"
        val phoneB = "02:aa:bb:cc:dd:ee"
        val phoneC = "02:66:77:88:99:00"
        val first = "$adapter|$phoneA"
        val second = "$adapter|$phoneB"
        val third = "$adapter|$phoneC"

        val twoPhones = WirelessPhoneReconnect.updateProjectedHistory(null, first, adapter, second)
        val threePhones = WirelessPhoneReconnect.updateProjectedHistory(twoPhones, second, adapter, third)
        val history = WirelessPhoneReconnect.readProjectedHistory(threePhones, third, adapter)
        assertEquals(listOf(phoneC, phoneB.uppercase(Locale.US), phoneA), history)
        assertEquals(
            listOf(phoneB.uppercase(Locale.US), phoneA),
            WirelessPhoneReconnect.bondedCandidates(phoneC, listOf(phoneA, phoneB), projectedHistory = history),
        )
        assertEquals(
            listOf(phoneB.uppercase(Locale.US)),
            WirelessPhoneReconnect.bondedCandidates(phoneC, listOf(phoneA, phoneB, phoneC),
                listOf(phoneC, phoneA), history),
        )

        val promoted = WirelessPhoneReconnect.updateProjectedHistory(threePhones, third, adapter, first)
        assertEquals(listOf(phoneA, phoneC, phoneB.uppercase(Locale.US)),
            WirelessPhoneReconnect.readProjectedHistory(promoted, first, adapter))
    }

    @Test fun previousSingleVerifiedRecordMigratesAheadOfAStaleHistoryAfterDowngrade() {
        val latest = "02:11:22:33:44:55"
        val prior = "02:66:77:88:99:00"
        val encoded = "$adapter|$prior,${phone.uppercase(Locale.US)},$prior,invalid,$phone,00:00:00:00:00:00"
        val restored = WirelessPhoneReconnect.readProjectedHistory(encoded, "$adapter|$latest", adapter)
        assertEquals(listOf(latest, prior, phone.uppercase(Locale.US)), restored)
        assertEquals(listOf(latest), WirelessPhoneReconnect.readProjectedHistory(null, "$adapter|$latest", adapter))
        assertEquals("peer.verified.projected_mru", WirelessPhoneReconnect.projectedHistoryKey("peer.verified"))
    }

    @Test fun historyAndSuccessfulRecordAreScopedToOneUsbAdapter() {
        val otherAdapter = "02:12:34:56:78:90"
        val otherHistory = "$otherAdapter|$phone"
        val otherVerified = "$otherAdapter|$phone"
        assertEquals(emptyList<String>(), WirelessPhoneReconnect.readProjectedHistory(otherHistory, otherVerified, adapter))
        assertNull(WirelessPhoneReconnect.updateProjectedHistory(otherHistory, otherVerified, adapter, otherVerified))
        assertNull(WirelessPhoneReconnect.updateProjectedHistory(null, null, adapter, "$adapter|invalid"))
    }

    @Test fun unknownBondsFollowSuccessfulPhonesAndUseDeterministicOrdering() {
        val projected = "02:ee:22:33:44:55"
        val unavailableProjected = "02:11:22:33:44:55"
        val fallback = "02:33:22:33:44:55"
        val firstNew = "02:22:22:33:44:55"
        val lastNew = "02:44:22:33:44:55"
        val history = listOf(unavailableProjected, projected, projected.uppercase(Locale.US))
        val bonded = listOf(lastNew, projected, fallback, firstNew, unavailableProjected, "broken", projected.uppercase(Locale.US))

        val selected = WirelessPhoneReconnect.bondedCandidates(fallback, bonded, listOf(unavailableProjected), history)
        assertEquals(listOf(projected.uppercase(Locale.US), fallback, firstNew, lastNew), selected)
        assertEquals(selected, WirelessPhoneReconnect.bondedCandidates(fallback, bonded.reversed(), listOf(unavailableProjected), history))
        assertEquals(listOf(firstNew), WirelessPhoneReconnect.bondedCandidates(fallback, listOf(firstNew), emptyList(), history))
    }

    @Test fun alternateAttemptSkipsOnlyThePhoneThatFailedProjection() {
        val other = "02:11:22:33:44:55"
        val available = "02:33:44:55:66:77"
        val all = listOf(phone, other, available)
        assertEquals(listOf(other, available), WirelessPhoneReconnect.bondedCandidates(phone, all, listOf(phone)))
        assertEquals(listOf(available), WirelessPhoneReconnect.bondedCandidates(phone, all, listOf(phone, other)))
        assertEquals(phone.uppercase(Locale.US), WirelessPhoneReconnect.bondedCandidates(phone, all).first())
        assertTrue(WirelessPhoneReconnect.canContinueSelection(1, 180_000))
        assertFalse(WirelessPhoneReconnect.canContinueSelection(1, 180_001))
    }

    @Test fun onlyTheSelectedAuthenticatedControllerCanTakeOverProjection() {
        val others = setOf("old-controller")
        fun allowed(id: String?, expected: String?) =
            WirelessPhoneReconnect.controllerDecision(id, "proof", expected, null, others, emptySet()).authorized

        assertFalse(allowed(null, null))
        assertFalse(allowed("old-controller", null))
        assertFalse(allowed("unrelated-controller", "selected-controller"))
        assertTrue(allowed("selected-controller", "selected-controller"))
        assertTrue(allowed("selected-controller", null))
    }

    @Test fun historicalControllersStayBoundToTheirOwnPhoneAcrossAdapterChanges() {
        val prefix = "usb_bt_remembered_peer"
        val first = "$prefix.$adapter.verified"
        val secondAdapter = "02:99:88:77:66:55"
        val second = "$prefix.$secondAdapter.verified"
        val values = mapOf(
            first to saved,
            "$first.controller" to "first-controller",
            "$second.peer.02:33:44:55:66:77.controller" to "unbonded-phone-controller",
            "$second.peer.${phone.uppercase(Locale.US)}.controller" to "same-phone-controller",
        )
        assertEquals(setOf("unbonded-phone-controller"), WirelessPhoneReconnect.otherBindings(values, prefix, phone).controllers)
        assertEquals(setOf("first-controller", "same-phone-controller"), WirelessPhoneReconnect.otherBindings(values, prefix, "02:33:44:55:66:77").controllers)
    }

    @Test fun invalidOrOtherAdapterRecordsDoNotHideKnownLegacyPhone() {
        val otherAdapter = "02:99:22:33:44:55|02:66:77:88:99:00"
        val selection = WirelessPhoneReconnect.chooseForAdapter(otherAdapter, "broken", saved, adapter, false)
        assertEquals(phone, selection.remembered)
    }

    @Test fun onlyTerminalPageTimeoutsPermitAnotherDiscoveryAttempt() {
        val page = "outbound_acl_failed"
        assertTrue(WirelessPhoneReconnect.shouldDiscoverAfterPageFailure(page, 0x04))
        assertTrue(WirelessPhoneReconnect.shouldDiscoverAfterPageFailure(page, 0x08))
        assertFalse(WirelessPhoneReconnect.shouldDiscoverAfterPageFailure(page, 0x0b))
        assertFalse(WirelessPhoneReconnect.shouldDiscoverAfterPageFailure("outbound_sdp_failed", 0x04))
        assertFalse(WirelessPhoneReconnect.shouldDiscoverAfterPageFailure("outbound_auth_failed", 0x08))
    }

    @Test fun anotherBondCanBeTriedOnlyAfterTheCurrentPhoneCouldNotBeReached() {
        assertTrue(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_acl_failed", 0x04))
        assertTrue(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_acl_wait_timeout", -1))
        assertTrue(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_auth_failed", 0x06))
        assertTrue(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_auth_failed", 0x05))
        assertTrue(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_auth_disconnected", 0x13))
        assertTrue(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_encryption_disconnected", 0x08))
        assertFalse(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_auth_disconnected", -1))
        assertFalse(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_auth_command_failed", 0x05))
        assertFalse(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_acl_cleanup_failed", -1))
        assertFalse(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_auth_failed", 0x08))
        assertTrue(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_sdp_no_iap2_service", -1))
        assertTrue(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_sdp_failed", -1))
        assertTrue(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_rfcomm_failed", -1))
        assertTrue(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_acl_failed", 0x0c))
        assertTrue(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_acl_failed", 0x0b))
        assertFalse(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_acl_failed", 0x05))
        assertFalse(WirelessPhoneReconnect.canTryNextBondedPhone("host_usb_disconnected", -1))
        assertTrue(WirelessPhoneReconnect.isTransientAclFailure("outbound_acl_wait_timeout", -1))
        assertFalse(WirelessPhoneReconnect.isTransientAclFailure("outbound_acl_cleanup_failed", -1))
    }

    @Test fun missingInvalidAndOtherAdapterRecordsHaveSeparateScanReasons() {
        assertEquals("no_saved_phone", WirelessPhoneReconnect.choose(null, adapter, false).reason)
        assertEquals("invalid_saved_phone", WirelessPhoneReconnect.choose("$adapter|00:00:00:00:00:00", adapter, false).reason)
        assertEquals("different_adapter", WirelessPhoneReconnect.choose(saved, "02:99:22:33:44:55", false).reason)
    }

    @Test fun onlyTheConfirmedRfcommPeerCanReplaceTheSavedRecord() {
        assertEquals(saved, WirelessPhoneReconnect.confirmedRecord(adapter, phone, "02:AA:BB:CC:DD:EE"))
        assertNull(WirelessPhoneReconnect.confirmedRecord(adapter, phone, null))
        assertNull(WirelessPhoneReconnect.confirmedRecord(adapter, phone, "02:66:77:88:99:00"))
        assertNull(WirelessPhoneReconnect.confirmedRecord(adapter, null, phone))
    }

    @Test fun onlyTheObservedTerminalAclCollisionRetriesAndStopsAtTwoRetries() {
        val collision = "outbound_acl_failed"
        assertEquals(0L, WirelessPhoneReconnect.retryDelayMs(collision, 0x0b, true, 2, 0L))
        assertEquals(0L, WirelessPhoneReconnect.retryDelayMs(collision, 0x0b, false, 0, 0L))
        assertEquals(0L, WirelessPhoneReconnect.retryDelayMs(collision, 0x04, true, 0, 0L))
        assertEquals(0L, WirelessPhoneReconnect.retryDelayMs("outbound_sdp_timeout", 0x08, true, 0, 0L))
        assertEquals(0L, WirelessPhoneReconnect.retryDelayMs("outbound_rfcomm_failed", 0x0b, true, 0, 0L))
    }

    @Test fun reconnectCountsTimeSpentPagingButKeepsQuietPeriodAfterCollision() {
        val collision = "outbound_acl_failed"
        assertEquals(3000L, WirelessPhoneReconnect.retryDelayMs(collision, 0x0b, true, 0, 0L))
        assertEquals(7000L, WirelessPhoneReconnect.retryDelayMs(collision, 0x0b, true, 1, 0L))
        assertEquals(2360L, WirelessPhoneReconnect.retryDelayMs(collision, 0x0b, true, 0, 640L))
        assertEquals(1830L, WirelessPhoneReconnect.retryDelayMs(collision, 0x0b, true, 1, 5170L))
        assertEquals(1500L, WirelessPhoneReconnect.retryDelayMs(collision, 0x0b, true, 0, 16000L))
    }

    @Test fun controllerBusyAfterSelectionOrReconnectRetriesOnceWithoutRescanning() {
        val create = "outbound_acl_failed"
        assertEquals(650L, WirelessPhoneReconnect.retryDelayMs(create, 0x0c, false, 0, 0L))
        assertEquals(650L, WirelessPhoneReconnect.retryDelayMs(create, 0x0c, true, 0, 0L))
        assertEquals(0L, WirelessPhoneReconnect.retryDelayMs(create, 0x0c, true, 1, 0L))
        assertEquals(0L, WirelessPhoneReconnect.retryDelayMs("outbound_auth_failed", 0x0c, true, 0, 0L))
        assertFalse(WirelessPhoneReconnect.isTransientAclFailure(create, 0x0c))
    }

    @Test fun terminalAclBasebandFailuresCanRetryAfterRelease() {
        for (status in listOf(0x04, 0x08, 0x0b)) {
            assertTrue(WirelessPhoneReconnect.isTransientAclFailure("outbound_acl_failed", status))
        }
    }

    @Test fun authenticationAndProtocolFailuresCannotRetryAfterRelease() {
        assertFalse(WirelessPhoneReconnect.isTransientAclFailure("outbound_acl_failed", 0x05))
        assertFalse(WirelessPhoneReconnect.isTransientAclFailure("outbound_acl_failed", 0x82))
        assertFalse(WirelessPhoneReconnect.isTransientAclFailure("outbound_sdp_timeout", 0x08))
        assertFalse(WirelessPhoneReconnect.isTransientAclFailure("outbound_sdp_failed", 0x0b))
        assertFalse(WirelessPhoneReconnect.isTransientAclFailure("outbound_rfcomm_failed", 0x04))
        assertFalse(WirelessPhoneReconnect.isTransientAclFailure("outbound_unavailable", 0x0b))
    }

    @Test fun fallbackToSecondPhonePreservesIdentityAcrossControllerAliases() {
        val selection = WirelessPhoneReconnect.bondedCandidates("11:11:11:11:11:11",
            listOf("11:11:11:11:11:11","22:22:22:22:22:22"),
            listOf("11:11:11:11:11:11"))
        assertEquals(listOf("22:22:22:22:22:22"), selection)
        val decision = WirelessPhoneReconnect.controllerDecision(
            "phone-b-current", "phone-b-key", "phone-b-old", "phone-b-key",
            setOf("phone-a-id"), setOf("phone-a-key"))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.VERIFIED_KEY_ALIAS, decision)
    }

    @Test fun rejectsOtherPhoneByEitherIdOrVerifiedKey() {
        val expected = "phone-b-id"
        for ((id,key) in listOf("phone-a-id" to "phone-b-key", "phone-a-new-id" to "phone-a-key")) {
            for (target in listOf(expected, null)) {
                assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE,
                    WirelessPhoneReconnect.controllerDecision(id,key,target,"phone-b-key",
                        setOf("phone-a-id"),setOf("phone-a-key")))
            }
        }
    }

    @Test fun oldIdWithoutProofAndChangedKeyCannotTakeOver() {
        assertEquals(WirelessPhoneReconnect.ControllerDecision.UNVERIFIED,
            WirelessPhoneReconnect.controllerDecision("phone-b-id",null,"phone-b-id","phone-b-key",
                emptySet(),emptySet()))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.SAVED_BINDING_MISMATCH,
            WirelessPhoneReconnect.controllerDecision("phone-b-id","new-key","phone-b-id","phone-b-key",
                emptySet(),emptySet()))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.SAVED_BINDING_MISMATCH,
            WirelessPhoneReconnect.controllerDecision("different-id","new-key","phone-b-id",null,
                emptySet(),emptySet()))
    }

    @Test fun transportIdentityNormalizesOnlyValidAddresses() {
        val address = "02:aa:bb:cc:dd:ee"
        assertEquals(WirelessPhoneReconnect.TransportIdentity.MATCH,
            WirelessPhoneReconnect.transportIdentity(address, "02AABBCCDDEE"))
        assertEquals(WirelessPhoneReconnect.TransportIdentity.MATCH,
            WirelessPhoneReconnect.transportIdentity("02aabbccddee", "02:AA:BB:CC:DD:EE"))
        assertEquals(WirelessPhoneReconnect.TransportIdentity.MISMATCH,
            WirelessPhoneReconnect.transportIdentity(address, "02:11:22:33:44:55"))

        for (placeholder in listOf(null, "", "00:00:00:00:00:00", "ffffffffffff", "02:00:00:00:00:00",
            "02-aabb:cc:dd:ee", "02:AA:BB:CC:DD", "iPhone")) {
            assertEquals(WirelessPhoneReconnect.TransportIdentity.UNAVAILABLE,
                WirelessPhoneReconnect.transportIdentity(address, placeholder))
            assertEquals(WirelessPhoneReconnect.TransportIdentity.UNAVAILABLE,
                WirelessPhoneReconnect.transportIdentity(placeholder, address))
        }
    }

    @Test fun transportMatchRepairsAStaleBindingOnlyWhenNegotiationAllowsIt() {
        val match = WirelessPhoneReconnect.TransportIdentity.MATCH
        val unavailable = WirelessPhoneReconnect.TransportIdentity.UNAVAILABLE
        val staleIds = setOf("historically-misbound")
        val staleKeys = setOf("verified-key")
        fun decide(transport: WirelessPhoneReconnect.TransportIdentity, allowRepair: Boolean) =
            WirelessPhoneReconnect.controllerDecision(
                "historically-misbound", "verified-key", null, null, staleIds, staleKeys,
                transport, allowRepair,
            )

        assertEquals(WirelessPhoneReconnect.ControllerDecision.VERIFIED_TRANSPORT_BINDING, decide(match, true))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE, decide(match, false))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE, decide(unavailable, true))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.TRANSPORT_ADDRESS_MISMATCH,
            decide(WirelessPhoneReconnect.TransportIdentity.MISMATCH, true))
    }

    @Test fun rotatedOwnKeyRequiresATransportMatchAndDoesNotBypassPairVerify() {
        val match = WirelessPhoneReconnect.TransportIdentity.MATCH
        val unavailable = WirelessPhoneReconnect.TransportIdentity.UNAVAILABLE
        val noOthers = emptySet<String>()
        fun decide(proof: String?, transport: WirelessPhoneReconnect.TransportIdentity, allowRepair: Boolean) =
            WirelessPhoneReconnect.controllerDecision(
                "selected-phone", proof, "selected-phone", "old-key", noOthers, noOthers,
                transport, allowRepair,
            )

        assertEquals(WirelessPhoneReconnect.ControllerDecision.VERIFIED_TRANSPORT_BINDING, decide("new-key", match, true))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.SAVED_BINDING_MISMATCH, decide("new-key", match, false))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.SAVED_BINDING_MISMATCH, decide("new-key", unavailable, true))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.UNVERIFIED, decide(null, match, true))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.UNVERIFIED, decide("", match, true))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.MATCH, decide("old-key", match, false))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.MATCH,
            decide("old-key", WirelessPhoneReconnect.TransportIdentity.MISMATCH, false))
    }

    @Test fun explicitReselectionStillRejectsAnAliasOfTheOtherPhonesPinnedKey() {
        val prefix="phone"
        val btA="11:11:11:11:11:11"
        val btB="22:22:22:22:22:22"
        val adapter="33:33:33:33:33:33"
        val keyA="a".repeat(64)
        val keyB="b".repeat(64)
        val a="$prefix.$adapter.verified.peer.$btA.controller"
        val b="$prefix.$adapter.verified.peer.$btB.controller"
        val record=mapOf(a to "phone-a-old", "$a.key_sha256" to keyA,
            b to "phone-b-previous", "$b.key_sha256" to keyB)
        val others=WirelessPhoneReconnect.otherBindings(record,prefix,btB)
        assertEquals(setOf("phone-a-old"),others.controllers)
        assertEquals(setOf(keyA),others.pinnedKeys)
        assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE,
            WirelessPhoneReconnect.controllerDecision("phone-a-new",keyA,null,null,others.controllers,others.pinnedKeys))
    }
    @Test fun transportClaimCannotReassignAControllerVerifiedForAnotherPhone() {
        val otherKey = "ab".repeat(32)
        val key = "bt.$adapter.verified.peer.12:34:56:78:90:AB.controller"
        val values = mapOf(key to "other-controller", "$key.key_sha256" to otherKey,
            "$key.transport_verified" to true)
        val bindings = WirelessPhoneReconnect.otherBindings(values, "bt", phone)
        assertEquals(setOf(otherKey), bindings.transportVerifiedKeys)
        assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE,
            WirelessPhoneReconnect.controllerDecision(
                "other-controller", otherKey, null, null, bindings.controllers, bindings.pinnedKeys,
                WirelessPhoneReconnect.TransportIdentity.MATCH, true, bindings.transportVerifiedKeys))
    }

    @Test fun firstBluetoothMatchedEndpointAcceptsDistinctControllerWithSharedKey() {
        val sharedKey = "ab".repeat(32)
        val foreign = setOf("phone-a-original")
        for (oldController in listOf(null, "phone-b-stale")) {
            val oldKey = oldController?.let { "cd".repeat(32) }
            assertEquals(WirelessPhoneReconnect.ControllerDecision.VERIFIED_SHARED_KEY_BINDING,
                WirelessPhoneReconnect.controllerDecision(
                    "phone-b-current", sharedKey, oldController, oldKey, foreign, setOf(sharedKey),
                    WirelessPhoneReconnect.TransportIdentity.MATCH, true, setOf(sharedKey), foreign,
                ))
        }
    }

    @Test fun sharedKeyWithoutMatchingEndpointCannotBindANewController() {
        val sharedKey = "ab".repeat(32)
        val foreign = setOf("phone-a")
        for (identity in listOf(WirelessPhoneReconnect.TransportIdentity.UNAVAILABLE,
            WirelessPhoneReconnect.TransportIdentity.MATCH)) {
            assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE,
                WirelessPhoneReconnect.controllerDecision(
                    "phone-b", sharedKey, null, null, foreign, setOf(sharedKey), identity,
                    allowBindingRepair = identity == WirelessPhoneReconnect.TransportIdentity.UNAVAILABLE,
                    otherTransportVerifiedKeys = setOf(sharedKey),
                    otherTransportVerifiedControllers = foreign,
                ))
        }
        assertEquals(WirelessPhoneReconnect.ControllerDecision.TRANSPORT_ADDRESS_MISMATCH,
            WirelessPhoneReconnect.controllerDecision(
                "phone-b", sharedKey, null, null, foreign, setOf(sharedKey),
                WirelessPhoneReconnect.TransportIdentity.MISMATCH, true, setOf(sharedKey), foreign,
            ))
    }

    @Test fun ownAliasCannotHideAnotherTransportVerifiedController() {
        val sharedKey = "ab".repeat(32)
        val adapterKey = "bt.$adapter.verified.peer"
        val otherPhone = "12:34:56:78:90:AB"
        val ours = "$adapterKey.$phone.controller"
        val theirs = "$adapterKey.$otherPhone.controller"
        val bindings = WirelessPhoneReconnect.otherBindings(
            mapOf(
                ours to "stored-alias", "$ours.key_sha256" to sharedKey,
                theirs to "stored-alias", "$theirs.key_sha256" to sharedKey, "$theirs.transport_verified" to true,
            ), "bt", phone,
        )
        assertTrue(bindings.controllers.isEmpty())
        assertEquals(setOf("stored-alias"), bindings.transportVerifiedControllers)
        assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE,
            WirelessPhoneReconnect.controllerDecision(
                "stored-alias", sharedKey, "stored-alias", sharedKey,
                bindings.controllers, bindings.pinnedKeys, WirelessPhoneReconnect.TransportIdentity.MATCH,
                true, bindings.transportVerifiedKeys, bindings.transportVerifiedControllers, sharedKey,
            ))
    }

    @Test fun overlappingBindingsFromBothPhonesRequireBothTransportProofs() {
        val controller = "shared-carplay-controller"
        val sharedKey = "ab".repeat(32)
        val staleKey = "cd".repeat(32)
        val selectedPreference = "bt.$adapter.verified.peer.$phone.controller"
        val foreignPreference = "bt.$adapter.verified.peer.12:34:56:78:90:AB.controller"
        val match = WirelessPhoneReconnect.TransportIdentity.MATCH
        val missing = WirelessPhoneReconnect.TransportIdentity.UNAVAILABLE
        val mismatch = WirelessPhoneReconnect.TransportIdentity.MISMATCH
        val verified = WirelessPhoneReconnect.ControllerDecision.VERIFIED_OVERLAPPING_CONTROLLER_BINDING
        for (selectedKey in listOf(sharedKey, staleKey)) {
            val bindings = WirelessPhoneReconnect.otherBindings(
                mapOf(
                    selectedPreference to controller,
                    "$selectedPreference.key_sha256" to selectedKey,
                    foreignPreference to controller,
                    "$foreignPreference.key_sha256" to sharedKey,
                    "$foreignPreference.transport_verified" to true,
                ), "bt", phone,
            )
            assertTrue(bindings.controllers.isEmpty())
            assertEquals(setOf(controller), bindings.transportVerifiedControllers)
            assertEquals(setOf(sharedKey), bindings.transportVerifiedKeys)
            assertEquals(mapOf(controller to setOf(sharedKey)), bindings.transportVerifiedControllerPins)
            assertEquals(setOf(controller), bindings.selectedControllerAliases)
            fun decide(endpoint: WirelessPhoneReconnect.TransportIdentity, iap2: WirelessPhoneReconnect.TransportIdentity,
                       previouslyVerified: String? = null) =
                WirelessPhoneReconnect.controllerDecision(
                    controller, sharedKey, controller, selectedKey, bindings.controllers, bindings.pinnedKeys,
                    transportIdentity = endpoint, allowBindingRepair = true,
                    otherTransportVerifiedKeys = bindings.transportVerifiedKeys,
                    otherTransportVerifiedControllers = bindings.transportVerifiedControllers,
                    selectedTransportVerifiedKey = previouslyVerified, iap2TransportIdentity = iap2,
                    otherTransportVerifiedControllerPins = bindings.transportVerifiedControllerPins,
                )
            assertEquals(verified, decide(match, match))
            assertEquals(verified, decide(match, match, previouslyVerified = selectedKey))
            assertFalse(decide(match, missing).authorized)
            assertFalse(decide(missing, match).authorized)
            assertFalse(decide(mismatch, match).authorized)
            assertFalse(decide(match, mismatch).authorized)
        }
    }

    @Test fun overlappingAliasCannotBeClaimedWithoutAStoredSelectedPhoneRecord() {
        val oldController = "selected-phone-older-controller"
        val overlappingController = "shared-carplay-controller"
        val sharedKey = "ab".repeat(32)
        val oldKey = "cd".repeat(32)
        val match = WirelessPhoneReconnect.TransportIdentity.MATCH
        val selectedPreference = "bt.$adapter.verified.peer.$phone.controller"
        val savedAlias = "bt.34:34:34:34:34:34.verified.peer.$phone.controller"
        val foreignPreference = "bt.$adapter.verified.peer.12:34:56:78:90:AB.controller"
        val records = mapOf(
            selectedPreference to oldController,
            savedAlias to overlappingController,
            foreignPreference to overlappingController,
            "$foreignPreference.key_sha256" to sharedKey,
            "$foreignPreference.transport_verified" to true,
        )
        fun decide(values: Map<String, *>, repair: Boolean = true): WirelessPhoneReconnect.ControllerDecision {
            val bindings = WirelessPhoneReconnect.otherBindings(values, "bt", phone)
            return WirelessPhoneReconnect.controllerDecision(
                overlappingController, sharedKey, oldController, oldKey,
                otherControllers = bindings.controllers, otherKeys = bindings.pinnedKeys, transportIdentity = match,
                allowBindingRepair = repair, otherTransportVerifiedKeys = bindings.transportVerifiedKeys,
                otherTransportVerifiedControllers = bindings.transportVerifiedControllers, selectedTransportVerifiedKey = oldKey,
                iap2TransportIdentity = match, selectedControllerAliases = bindings.selectedControllerAliases,
                otherTransportVerifiedControllerPins = bindings.transportVerifiedControllerPins,
            )
        }
        assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE, decide(records - savedAlias))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.VERIFIED_OVERLAPPING_CONTROLLER_BINDING, decide(records))
        assertFalse(decide(records, repair = false).authorized)
    }

    @Test fun overlappingBindingCannotBeRewrittenInAnExistingRecoverySession() {
        val controller = "shared-carplay-controller"
        val sharedKey = "ab".repeat(32)
        val differentKey = "cd".repeat(32)
        val match = WirelessPhoneReconnect.TransportIdentity.MATCH
        val missing = WirelessPhoneReconnect.TransportIdentity.UNAVAILABLE
        fun decide(trustedKey: String, endpoint: WirelessPhoneReconnect.TransportIdentity = match) =
            WirelessPhoneReconnect.controllerDecision(
                controller, sharedKey, controller, trustedKey, emptySet(), setOf(sharedKey),
                transportIdentity = endpoint, allowBindingRepair = false,
                otherTransportVerifiedKeys = setOf(sharedKey), otherTransportVerifiedControllers = setOf(controller),
                selectedTransportVerifiedKey = trustedKey, iap2TransportIdentity = match,
            )
        assertTrue(decide(sharedKey).authorized)
        assertFalse(decide(differentKey).authorized)
        assertFalse(decide(sharedKey, missing).authorized)
    }

    @Test fun crossedForeignControllerAndPinRecordsCannotAuthorizeStalePinRepair() {
        val controller = "shared-carplay-controller"
        val thisPhoneKey = "ab".repeat(32)
        val staleKey = "cd".repeat(32)
        val differentForeignKey = "ef".repeat(32)
        val match = WirelessPhoneReconnect.TransportIdentity.MATCH
        val foreignPins = mapOf(
            controller to setOf(differentForeignKey),
            "another-controller" to setOf(thisPhoneKey),
        )
        fun decide(selectedKey: String) = WirelessPhoneReconnect.controllerDecision(
            controller, thisPhoneKey, controller, selectedKey, emptySet(), setOf(thisPhoneKey, differentForeignKey),
            transportIdentity = match, allowBindingRepair = true,
            otherTransportVerifiedKeys = setOf(thisPhoneKey, differentForeignKey),
            otherTransportVerifiedControllers = foreignPins.keys,
            iap2TransportIdentity = match, otherTransportVerifiedControllerPins = foreignPins,
        )
        assertFalse(decide(staleKey).authorized)
        assertTrue(decide(thisPhoneKey).authorized)
    }

    @Test fun initiallyUnboundBondedPhoneCanEnrollTheReportedSharedControllerTuple() {
        val fixture = FirstBindingFixture()
        assertEquals(setOf(fixture.controller), fixture.bindings.controllers)
        assertEquals(setOf(fixture.controller), fixture.bindings.transportVerifiedControllers)
        assertEquals(setOf(fixture.pin), fixture.bindings.transportVerifiedKeys)
        assertEquals(mapOf(fixture.controller to setOf(fixture.pin)), fixture.bindings.transportVerifiedControllerPins)
        assertTrue(fixture.bindings.selectedControllerAliases.isEmpty())
        assertEquals(WirelessPhoneReconnect.ControllerDecision.VERIFIED_SHARED_CONTROLLER_ENROLLMENT, fixture.decide())
    }

    @Test fun initiallyUnboundPhoneNeedsBothIdentityProofsAndTheFirstBindingWindow() {
        val fixture = FirstBindingFixture()
        val missing = WirelessPhoneReconnect.TransportIdentity.UNAVAILABLE
        val mismatch = WirelessPhoneReconnect.TransportIdentity.MISMATCH
        assertFalse(fixture.decide(endpoint = missing).authorized)
        assertFalse(fixture.decide(iap2 = missing).authorized)
        assertFalse(fixture.decide(endpoint = mismatch).authorized)
        assertFalse(fixture.decide(iap2 = mismatch).authorized)
        assertFalse(fixture.decide(allowFirstBinding = false).authorized)
        assertFalse(fixture.decide(allowRepair = false).authorized)
    }

    @Test fun initiallyUnboundPhoneCannotCombinePinsAndIdentifiersFromDifferentForeignRecords() {
        val fixture = FirstBindingFixture()
        val crossedRecords = mapOf(fixture.controller to setOf("cd".repeat(32)), "other-id" to setOf(fixture.pin))
        assertFalse(fixture.decide(foreignTuples = crossedRecords).authorized)
        assertFalse(fixture.decide(foreignTuples = emptyMap()).authorized)
    }

    @Test fun firstBindingPermissionDoesNotReplaceAnExistingSelectedBinding() {
        val fixture = FirstBindingFixture()
        val oldController = "previous-selected-controller"
        val oldPin = "cd".repeat(32)
        assertFalse(fixture.decide(expected = oldController).authorized)
        assertFalse(fixture.decide(trustedPin = oldPin).authorized)
        assertFalse(fixture.decide(selectedTransportPin = oldPin).authorized)
        assertFalse(fixture.decide(selectedAliases = setOf(oldController)).authorized)
        assertEquals(WirelessPhoneReconnect.ControllerDecision.VERIFIED_OVERLAPPING_CONTROLLER_BINDING,
            fixture.decide(expected = fixture.controller, trustedPin = fixture.pin,
                ordinaryOtherControllers = emptySet()))
    }

    private inner class FirstBindingFixture {
        val controller = "shared-carplay-controller"
        val pin = "ab".repeat(32)
        private val foreignPreference = "bt.$adapter.verified.peer.12:34:56:78:90:AB.controller"
        val bindings = WirelessPhoneReconnect.otherBindings(
            mapOf(
                foreignPreference to controller,
                "$foreignPreference.key_sha256" to pin,
                "$foreignPreference.transport_verified" to true,
            ), "bt", phone,
        )

        fun decide(
            endpoint: WirelessPhoneReconnect.TransportIdentity = WirelessPhoneReconnect.TransportIdentity.MATCH,
            iap2: WirelessPhoneReconnect.TransportIdentity = WirelessPhoneReconnect.TransportIdentity.MATCH,
            allowFirstBinding: Boolean = true,
            allowRepair: Boolean = true,
            expected: String? = null,
            trustedPin: String? = null,
            selectedTransportPin: String? = null,
            selectedAliases: Set<String> = bindings.selectedControllerAliases,
            foreignTuples: Map<String, Set<String>> = bindings.transportVerifiedControllerPins,
            ordinaryOtherControllers: Set<String> = bindings.controllers,
        ): WirelessPhoneReconnect.ControllerDecision = WirelessPhoneReconnect.controllerDecision(
            controller, pin, expected, trustedPin, ordinaryOtherControllers, bindings.pinnedKeys,
            transportIdentity = endpoint, allowBindingRepair = allowRepair,
            otherTransportVerifiedKeys = bindings.transportVerifiedKeys,
            otherTransportVerifiedControllers = bindings.transportVerifiedControllers,
            selectedTransportVerifiedKey = selectedTransportPin, iap2TransportIdentity = iap2,
            selectedControllerAliases = selectedAliases, otherTransportVerifiedControllerPins = foreignTuples,
            allowFirstBinding = allowFirstBinding,
        )
    }

    @Test fun reusedControllerIdNeedsDistinctSelectedKeyAndMatchingTransport() {
        val ours = "ab".repeat(32)
        val theirs = "cd".repeat(32)
        val sharedId = "stored-alias"
        val match = WirelessPhoneReconnect.TransportIdentity.MATCH
        val mismatch = WirelessPhoneReconnect.TransportIdentity.MISMATCH
        val unknown = WirelessPhoneReconnect.TransportIdentity.UNAVAILABLE
        fun decision(proof: String, endpoint: WirelessPhoneReconnect.TransportIdentity,
                     iap2: WirelessPhoneReconnect.TransportIdentity = unknown) =
            WirelessPhoneReconnect.controllerDecision(
                sharedId, proof, sharedId, ours, emptySet(), setOf(theirs), endpoint,
                false, setOf(theirs), setOf(sharedId), ours, iap2,
            )
        assertEquals(WirelessPhoneReconnect.ControllerDecision.MATCH, decision(ours, match))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.MATCH, decision(ours, unknown, match))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE, decision(ours, unknown))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE, decision(theirs, match))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.TRANSPORT_ADDRESS_MISMATCH,
            decision(ours, match, mismatch))
    }

    @Test fun sharedPinWithExactPreviouslyTransportVerifiedTupleCanRecover() {
        val sharedKey = "ab".repeat(32)
        val foreign = setOf("phone-a")
        fun decision(controller: String, transport: WirelessPhoneReconnect.TransportIdentity, persisted: String?) =
            WirelessPhoneReconnect.controllerDecision(
                controller, sharedKey, "phone-b", sharedKey, foreign, setOf(sharedKey),
                transport, false, setOf(sharedKey), foreign, persisted,
            )
        val noEndpoint = WirelessPhoneReconnect.TransportIdentity.UNAVAILABLE
        assertEquals(WirelessPhoneReconnect.ControllerDecision.MATCH, decision("phone-b", noEndpoint, sharedKey))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE, decision("phone-b-alias", noEndpoint, sharedKey))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE, decision("phone-b", noEndpoint, null))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.TRANSPORT_ADDRESS_MISMATCH,
            decision("phone-b", WirelessPhoneReconnect.TransportIdentity.MISMATCH, sharedKey))
    }

    @Test fun sharedKeyCannotSilentlyReplaceAnApprovedDistinctControllerAndKey() {
        val sharedKey = "ab".repeat(32)
        val previousKey = "cd".repeat(32)
        val foreign = setOf("phone-a")
        assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE,
            WirelessPhoneReconnect.controllerDecision(
                "phone-b-alias", sharedKey, "phone-b", previousKey, foreign, setOf(sharedKey),
                WirelessPhoneReconnect.TransportIdentity.MATCH, true, setOf(sharedKey), foreign, previousKey,
            ))
    }

    @Test fun callerOwnedDeadlineCanAdvanceAfterAConfirmedRelease() {
        val firstPhone = "22:22:22:22:22:22"
        val secondPhone = "33:33:33:33:33:33"
        val interrupted = UsbBtBluetoothAdapter.RememberedProbeInterrupted(
            InterruptedException("local retry deadline"),
        )
        val firstFailure = UsbBtHostStack.OutboundFailure("outbound_rfcomm_failed", -1, interrupted)
        val tried = mutableListOf<String>()
        val selected = WirelessPhoneReconnect.selectReachablePhone(
            listOf(firstPhone, secondPhone), startedAt = 1L, now = { 1000L }, attemptLimitMs = 4500L,
        ) { address, _ ->
            tried += address
            if (address == secondPhone) {
                true
            } else {
                val completedDeadline = UsbBtHostStack.resolveOwnedRememberedDeadline(firstFailure)
                assertEquals("outbound_remembered_probe_deadline", completedDeadline.stage)
                assertTrue(completedDeadline.cause is UsbBtBluetoothAdapter.ConnectionFailure)
                assertTrue(WirelessPhoneReconnect.canTryNextBondedPhone(completedDeadline.stage, completedDeadline.status))
                false
            }
        }
        assertEquals(secondPhone, selected)
        assertEquals(listOf(firstPhone, secondPhone), tried)
    }

    @Test fun callerOwnedDeadlineCannotMaskIndeterminateReleaseOrControllerFailure() {
        val interrupted = UsbBtHostStack.OutboundFailure("outbound_rfcomm_failed", -1, InterruptedException())
        val hostFailure = UsbBtHostStack.OutboundFailure("outbound_rfcomm_failed", -1, IOException("fixture USB error"))
        val failedRelease = UsbBtHostStack.OutboundFailure(
            "outbound_acl_cleanup_failed", -1,
            UsbBtBluetoothAdapter.ConnectionFailure(
                "outbound_acl_cleanup_failed", -1, "fixture controller did not confirm release",
            ),
        )
        for (failure in listOf(interrupted, hostFailure, failedRelease)) {
            assertTrue(failure === UsbBtHostStack.resolveOwnedRememberedDeadline(failure))
        }
        assertFalse(WirelessPhoneReconnect.canTryNextBondedPhone(failedRelease.stage, failedRelease.status))
        assertTrue(WirelessPhoneReconnect.canTryNextBondedPhone("outbound_acl_closed_before_ready", -1))
    }

    @Test fun automaticSelectionTriesLastProjectedFirstAndMovesOnIfUnavailable() {
        val a = "21:21:21:21:21:21"
        val b = "32:32:32:32:32:32"
        val c = "43:43:43:43:43:43"
        val candidates = WirelessPhoneReconnect.bondedCandidates(a, listOf(c, b, a),
            projectedHistory = listOf(a, b, c))
        val attempted = mutableListOf<String>()
        val available = setOf(b, c)
        val selected = WirelessPhoneReconnect.selectReachablePhone(candidates, 10L, { 30L }, 45000L) { peer, _ ->
            attempted += peer
            peer in available
        }
        assertEquals(b, selected)
        assertEquals(listOf(a, b), attempted)
    }

    @Test fun allAbsentProbesShareOneDeadlineAndNeverRevisitAClosedPhone() {
        val a = "21:21:21:21:21:21"
        val b = "32:32:32:32:32:32"
        val c = "43:43:43:43:43:43"
        val attempts = mutableListOf<Pair<String, Long>>()
        var now = 179000L
        val selected = WirelessPhoneReconnect.selectReachablePhone(listOf(a, b, c), 100L, { now }, 700L) { peer, timeout ->
            attempts += peer to timeout
            now += timeout
            false
        }
        assertNull(selected)
        assertEquals(listOf(a to 700L, b to 400L), attempts)
        assertNull(WirelessPhoneReconnect.nextSelectionExclusions(b, listOf(a, b), listOf(a), 100L, 150L))
        assertNull(WirelessPhoneReconnect.nextSelectionExclusions(a, listOf(a, b), emptyList(), 100L, now))
    }

    @Test fun aLaterFullTeardownCanStartFreshSelectionWithoutPagingThePreviousOwner() {
        val a = "21:21:21:21:21:ab"
        val b = "32:32:32:32:32:cd"
        val now = 600000L
        assertNull(WirelessPhoneReconnect.nextSelectionExclusions(a, listOf(a, b), emptyList(), 100L, now))
        val excluded = WirelessPhoneReconnect.nextSelectionExclusions(a, listOf(a, b), emptyList(), now, now)
        assertEquals(listOf(a.uppercase()), excluded)
        assertEquals(listOf(b.uppercase()), WirelessPhoneReconnect.bondedCandidates(a, listOf(a, b), excluded!!))
    }

    @Test fun activeOnlyDiscoverySkipsUnrelatedPhonesAndExhaustedCandidates() {
        val found = listOf(
            "11:11:11:11:11:11" to "Android phone",
            "22:22:22:22:22:22" to "iPhone A",
            "33:33:33:33:33:aa" to "IPHONE B",
            "33:33:33:33:33:AA" to "iPhone B",
            "44:44:44:44:44:44" to "iPhone C",
            "55:55:55:55:55:55" to "iPhone D",
            "66:66:66:66:66:66" to "iPhone E",
        )
        assertEquals("33:33:33:33:33:AA",
            WirelessPhoneReconnect.discoveredCandidate(found, listOf("22:22:22:22:22:22"), false))
        val unnamed = listOf("11:11:11:11:11:11" to "Renamed device")
        assertNull(WirelessPhoneReconnect.discoveredCandidate(unnamed, emptyList(), false))
        assertEquals("11:11:11:11:11:11", WirelessPhoneReconnect.discoveredCandidate(unnamed, emptyList(), true))
        val ambiguous = unnamed + ("22:22:22:22:22:22" to "Another device")
        assertNull(WirelessPhoneReconnect.discoveredCandidate(ambiguous, emptyList(), true))
    }

    @Test fun newlyBondedPeerCanRebootstrapAfterItsFirstAuthenticatedHandoff() {
        val freshlyBonded = "12:34:56:78:90:ab"
        val peerA = "AA:BB:CC:DD:EE:FF"
        val target = WirelessPhoneReconnect.coldHandoffRetryTarget(
            freshlyBonded, listOf(peerA), listOf(peerA), authenticated = true,
            wifiConfigurationsSent = 1, projectionInProgress = false, retryAlreadyUsed = false,
            startedAt = 1000L, now = 32802L,
        )
        assertNull(target) // A name or RFCOMM address alone is not a stored bond.
        val newBond = listOf(peerA, freshlyBonded)
        val retry = WirelessPhoneReconnect.coldHandoffRetryTarget(
            freshlyBonded, newBond, emptyList(), authenticated = true,
            wifiConfigurationsSent = 1, projectionInProgress = false, retryAlreadyUsed = false,
            startedAt = 1000L, now = 32802L,
        )
        assertEquals(freshlyBonded.uppercase(), retry)
        val priorHistory = listOf(peerA)
        assertEquals(retry, WirelessPhoneReconnect.coldHandoffRetryTarget(
            freshlyBonded, newBond, priorHistory, authenticated = true,
            wifiConfigurationsSent = 1, projectionInProgress = false, retryAlreadyUsed = false,
            startedAt = 1000L, now = 32802L,
        ))
        assertEquals(
            listOf(freshlyBonded.uppercase(), peerA),
            WirelessPhoneReconnect.bondedCandidates(retry, newBond,
                projectedHistory = listOfNotNull(retry) + priorHistory),
        )
        assertEquals(listOf(peerA), priorHistory) // The retry hint never alters the successful MRU.
    }

    @Test fun coldRebootstrapCannotInterruptProjectionResetTheDeadlineOrLoop() {
        val freshPeer = "12:34:56:78:90:AB"
        fun retry(
            history: Collection<String> = emptyList(), authenticated: Boolean = true,
            configs: Int = 1, projectionInProgress: Boolean = false, retryUsed: Boolean = false,
            now: Long = 32_802L,
        ) = WirelessPhoneReconnect.coldHandoffRetryTarget(
            freshPeer, listOf(freshPeer), history, authenticated, configs, projectionInProgress,
            retryUsed, 1_000L, now,
        )
        assertEquals(freshPeer, retry())
        assertNull(retry(history = listOf(freshPeer.lowercase())))
        assertNull(retry(authenticated = false))
        assertNull(retry(configs = 0))
        assertNull(retry(projectionInProgress = true))
        assertNull(retry(retryUsed = true))
        assertNull(retry(now = 181_000L))
    }

    @Test fun replayOfStaleSelectedTupleRequiresCorroborationOnTheActualRfcommLink() {
        val sharedKey = "ab".repeat(32)
        val previousKey = "cd".repeat(32)
        val foreign = setOf("phone-a")
        val rfcomm = "32:32:32:32:32:CD"
        val otherPhone = "21:21:21:21:21:AB"
        val missing = WirelessPhoneReconnect.TransportIdentity.UNAVAILABLE
        val proved = WirelessPhoneReconnect.updateTransportIdentity(missing, rfcomm, "3232323232cd")
        val incorrect = WirelessPhoneReconnect.updateTransportIdentity(missing, rfcomm, otherPhone)
        assertEquals(WirelessPhoneReconnect.TransportIdentity.MATCH, proved)
        assertEquals(WirelessPhoneReconnect.TransportIdentity.MISMATCH, incorrect)
        assertEquals(incorrect, WirelessPhoneReconnect.updateTransportIdentity(incorrect, rfcomm, rfcomm))

        fun decide(controller: String?, setupDevice: String?, proof: WirelessPhoneReconnect.TransportIdentity) =
            WirelessPhoneReconnect.controllerDecision(
                controller, sharedKey, "phone-b-stale", previousKey, foreign, setOf(sharedKey),
                WirelessPhoneReconnect.transportIdentity(rfcomm, setupDevice),
                true, setOf(sharedKey), foreign, previousKey, proof,
            )
        assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE, decide("phone-b-current", rfcomm, missing))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.VERIFIED_SHARED_KEY_BINDING, decide("phone-b-current", rfcomm, proved))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.TRANSPORT_ADDRESS_MISMATCH, decide("phone-b-current", rfcomm, incorrect))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE, decide("phone-a", rfcomm, proved))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.OTHER_PHONE, decide("phone-b-current", null, proved))
        assertEquals(WirelessPhoneReconnect.ControllerDecision.UNVERIFIED, decide(null, rfcomm, proved))
    }
}
