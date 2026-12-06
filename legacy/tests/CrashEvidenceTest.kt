package local.headunit.diplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashEvidenceTest {
    @Test fun cleanPowerCycleAfterProjectionDoesNotPreserveCrashPause() {
        assertFalse(CrashEvidence.shouldPause("different", true, true, false))
        assertTrue(CrashEvidence.shouldPause("different", true, false, false))
        assertTrue(CrashEvidence.shouldPause("same", true, true, false))
        assertTrue(CrashEvidence.shouldPause("unknown", true, true, false))
    }

    @Test fun idleBreadcrumbsDoNotArmPauseButNativeFatalBeforeConnectionDoes() {
        assertFalse(CrashEvidence.hasNativeFatal("stage=native_netif_ready", 2772))
        assertFalse(CrashEvidence.hasNativeFatal("stage=signal=11", 2772))
        val fatal = CrashEvidence.hasNativeFatal("stage=native_prewarm_enter signal=11 code=1 address=0x0 pid=2772 stage=native_prewarm_enter", 2772)
        assertTrue(fatal)
        assertFalse(CrashEvidence.shouldPause("same", false, false, false))
        assertTrue(CrashEvidence.shouldPause("same", false, false, fatal))
    }

    @Test fun recentNativeFailureTakesPriorityOverUnrelatedPriorProjection() {
        assertTrue(CrashEvidence.useStandaloneNative(true, false, true, true))
        assertTrue(CrashEvidence.useStandaloneNative(false, false, true, false))
        assertFalse(CrashEvidence.useStandaloneNative(true, false, false, true))
        assertFalse(CrashEvidence.useStandaloneNative(true, true, true, true))
    }

    @Test fun anOlderUnrelatedFatalCannotReplaceTheMostRecentActiveMarker() {
        assertFalse(CrashEvidence.captureIsAtLeastAsRecent("same", 12, "same", 10, "same"))
        assertFalse(CrashEvidence.captureIsAtLeastAsRecent("new", 2, "old", 20, "new"))
        assertTrue(CrashEvidence.captureIsAtLeastAsRecent("old", 20, "new", 2, "new"))
        assertFalse(CrashEvidence.useStandaloneNative(true, false, true, false))
    }

    @Test fun legacyNativeFileMustNameThePreviousProcessOnTheFatalLine() {
        val captured = "signal=6 code=-6 address=unknown pid=2772 stage=native_netif_ready"
        assertTrue(CrashEvidence.hasNativeFatal(captured, 2772))
        assertFalse(CrashEvidence.hasNativeFatal(captured + " pid=2205", 2205))
        assertFalse(CrashEvidence.hasNativeFatal(captured, 0))
        assertTrue(CrashEvidence.shouldPause("different", true, true, CrashEvidence.hasNativeFatal(captured, 2772)))
    }
}
