package local.headunit.diplay

import com.shilapi.xcertplay.airplay.AirPlayConfig
import com.shilapi.xcertplay.airplay.AirPlayDisplayConfig
import com.shilapi.xcertplay.airplay.AirPlayInfoPlist
import com.shilapi.xcertplay.airplay.BplistCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ProjectionConfigTest {
    @Test fun usesTheActualLandscapeSizeOnCommonCarDisplays() {
        assertSize(800, 480, 800, 480)
        assertSize(1024, 600, 1024, 600)
        assertSize(720, 1280, 1280, 720)
        assertSize(1920, 1080, 1920, 1080)
    }

    @Test fun preservesAspectRatioWhenConstrainingLargerDisplays() {
        assertSize(2560, 1440, 1920, 1080)
        assertSize(2560, 720, 1920, 540)
        assertSize(1920, 1200, 1728, 1080)
    }

    @Test fun alignsOddSamplesAndFallsBackForInvalidMeasurements() {
        assertSize(1281, 721, 1280, 720)
        assertSame(ProjectionConfig.FALLBACK, ProjectionConfig.fromDisplaySize(0, 1080))
        assertSame(ProjectionConfig.FALLBACK, ProjectionConfig.fromDisplaySize(-1, 600))
        assertSame(ProjectionConfig.FALLBACK, ProjectionConfig.fromDisplaySize(Int.MAX_VALUE, 2))
    }

    @Test fun fitsTheProjectionViewportWithoutStretching() {
        val screen = ProjectionConfig.fromDisplaySize(1280, 720)
        val narrow = screen.fitWidth(1024, 720)
        assertEquals(1024, narrow)
        assertEquals(576, screen.fitHeight(1024, 720))
        val short = screen.fitWidth(1920, 540)
        assertEquals(960, short)
        assertEquals(540, screen.fitHeight(1920, 540))
        assertEquals(500, ProjectionConfig.FALLBACK.fitHeight(1920, 500))
    }

    @Test fun advertisesTheSameVideoAndTouchDimensionsInAirPlayInfo() {
        val screen = ProjectionConfig.fromDisplaySize(1280, 720)
        val config = AirPlayConfig(
            "DiPlay", "00:11:22:33:44:55", "66:77:88:99:AA:BB", "320.20",
            AirPlayDisplayConfig(screen.width, screen.height),
        )
        val info = BplistCodec.decode(BplistCodec.encode(AirPlayInfoPlist.build(config))) as Map<*, *>
        val display = (info["displays"] as List<*>).first() as Map<*, *>
        assertEquals(1280L, (display["widthPixels"] as Number).toLong())
        assertEquals(720L, (display["heightPixels"] as Number).toLong())
        val touch = (info["hidDevices"] as List<*>).first() as Map<*, *>
        val descriptor = touch["hidDescriptor"] as ByteArray
        val touchMaxima = (0 until descriptor.size - 2).filter { descriptor[it] == 0x26.toByte() }
            .map { (descriptor[it + 1].toInt() and 255) or ((descriptor[it + 2].toInt() and 255) shl 8) }
        assertEquals(listOf(1280, 720, 1280, 720), touchMaxima)
    }

    private fun assertSize(first: Int, second: Int, width: Int, height: Int) {
        val projection = ProjectionConfig.fromDisplaySize(first, second)
        assertEquals(width, projection.width)
        assertEquals(height, projection.height)
    }
}
