package com.echo.nightvision

import com.echo.nightvision.processing.HomomorphicFilter
import com.echo.nightvision.processing.LuminanceSpace
import com.echo.nightvision.processing.PixelImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomomorphicFilterTest {
    private fun gray(y: Int) = (0xff shl 24) or (y shl 16) or (y shl 8) or y

    @Test fun uniformLuminanceRemainsStable() {
        val image = PixelImage(13, 9, IntArray(117) { gray(70) })
        val filter = HomomorphicFilter(image, LuminanceSpace.YCBCR, 100f)
        image.pixels.indices.forEach { assertEquals(70.0, filter.apply(it, 70.0), 0.001) }
    }

    @Test fun attenuationReducesSlowIlluminationVariation() {
        val image = PixelImage(64, 16, IntArray(1024) { gray(40 + it % 64 * 2) })
        val filter = HomomorphicFilter(image, LuminanceSpace.YCBCR, 100f)
        val dark = filter.apply(0, 40.0)
        val bright = filter.apply(63, 166.0)
        assertTrue(dark > 40)
        assertTrue(bright < 166)
    }
}
