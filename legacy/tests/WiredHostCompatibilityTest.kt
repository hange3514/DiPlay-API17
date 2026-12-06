package local.headunit.diplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WiredHostCompatibilityTest {
    @Test fun confirmedRefusalRequiresSameIncompleteUsbConfigurationAndVerifiedStall() {
        assertTrue(WiredHostCompatibility.confirmedRefusal(true, false, 5, 5))
        assertFalse(WiredHostCompatibility.confirmedRefusal(false, false, 5, 5))
        assertFalse(WiredHostCompatibility.confirmedRefusal(true, false, 5, 7))
        assertFalse(WiredHostCompatibility.confirmedRefusal(true, true, 5, 5))
    }
}
