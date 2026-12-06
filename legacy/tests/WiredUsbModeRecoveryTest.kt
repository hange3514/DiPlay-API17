package local.headunit.diplay

import com.shilapi.xcertplay.transport.WiredUsbMode
import com.shilapi.xcertplay.transport.WiredUsbModeRecovery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WiredUsbModeRecoveryTest {
    @Test fun fullResponseAndZeroBytesAllowObservationWithOrWithoutFallback() {
        for (result in listOf(1, 0)) {
            for (hasFallback in listOf(false, true)) {
                assertEquals(
                    "result=$result hasFallback=$hasFallback",
                    10_000L,
                    WiredUsbModeRecovery.observationMillis(result, hasFallback),
                )
            }
        }
    }

    @Test fun interruptedTransfersObserveOnlyWhenNoExistingConfigurationCanBeUsed() {
        val interrupted = mapOf(
            "EPIPE" to -32,
            "EIO" to -5,
            "ENODEV" to -19,
            "ESHUTDOWN" to -108,
            "EPROTO" to -71,
            "ETIMEDOUT" to -110,
            "ECONNRESET" to -104,
            "EILSEQ" to -84,
            "EREMOTEIO" to -121,
            "EOVERFLOW" to -75,
        )
        for ((errno, result) in interrupted) {
            assertEquals(errno, 2_500L, WiredUsbModeRecovery.observationMillis(result, hasFallback = false))
            assertEquals(errno, 0L, WiredUsbModeRecovery.observationMillis(result, hasFallback = true))
        }
    }

    @Test fun permissionErrorsAndOversizedResponsesNeverEnterTheObservationWindow() {
        val rejected = mapOf("EPERM" to -1, "EACCES" to -13, "unexpected positive length" to 2)
        for ((description, result) in rejected) {
            assertEquals(description, 0L, WiredUsbModeRecovery.observationMillis(result, hasFallback = false))
            assertEquals(description, 0L, WiredUsbModeRecovery.observationMillis(result, hasFallback = true))
        }
    }

    @Test fun provenModeFourStallSelectsTheNcmFallbackOnlyOnTheEligibleLayout() {
        assertEquals(4, WiredUsbMode.CARPLAY.index)
        assertEquals(3, WiredUsbMode.CDC_NCM.index)
        assertEquals(
            WiredUsbMode.CDC_NCM,
            WiredUsbModeRecovery.modeAfterUncertainResult(WiredUsbMode.CARPLAY, -32, allowLegacyNcm = true),
        )
        assertEquals(
            WiredUsbMode.CARPLAY,
            WiredUsbModeRecovery.modeAfterUncertainResult(WiredUsbMode.CARPLAY, -32, allowLegacyNcm = false),
        )
    }

    @Test fun successDisconnectPermissionAndTimeoutDoNotSelectAnotherUsbMode() {
        for (result in listOf(1, 0, -19, -1, -13, -110, -5)) {
            assertEquals(
                "result=$result",
                WiredUsbMode.CARPLAY,
                WiredUsbModeRecovery.modeAfterUncertainResult(WiredUsbMode.CARPLAY, result, allowLegacyNcm = true),
            )
        }
    }

    @Test fun cdcNcmDoesNotSwitchBackAfterAnUncertainResult() {
        for (result in listOf(-32, -110, 0)) {
            assertEquals(
                "result=$result",
                WiredUsbMode.CDC_NCM,
                WiredUsbModeRecovery.modeAfterUncertainResult(WiredUsbMode.CDC_NCM, result, allowLegacyNcm = true),
            )
        }
    }

    @Test fun uncertainRequestRetriesOnlyAfterInspectingTheSettledOriginal() {
        assertTrue(WiredUsbModeRecovery.retryUncertain(
            attempt = 1, maximum = 2, sameOriginal = true,
            settledOriginalInspected = true, sawReplacementOrDetach = false,
        ))
        assertFalse(WiredUsbModeRecovery.retryUncertain(
            attempt = 1, maximum = 2, sameOriginal = true,
            settledOriginalInspected = false, sawReplacementOrDetach = false,
        ))
        assertFalse(WiredUsbModeRecovery.retryUncertain(
            attempt = 1, maximum = 2, sameOriginal = false,
            settledOriginalInspected = true, sawReplacementOrDetach = false,
        ))
    }

    @Test fun uncertaintyDoesNotRepeatARequestAfterDetachReplacementOrSecondAttempt() {
        for (sameOriginal in listOf(false, true)) {
            assertFalse(WiredUsbModeRecovery.retryUncertain(
                attempt = 1, maximum = 2, sameOriginal = sameOriginal,
                settledOriginalInspected = true, sawReplacementOrDetach = true,
            ))
        }
        assertFalse(WiredUsbModeRecovery.retryUncertain(
            attempt = 2, maximum = 2, sameOriginal = true,
            settledOriginalInspected = true, sawReplacementOrDetach = false,
        ))
    }
}
