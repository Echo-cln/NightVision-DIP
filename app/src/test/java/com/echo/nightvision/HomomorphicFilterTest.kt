package com.echo.nightvision

import com.echo.nightvision.processing.HomomorphicFilter
import com.echo.nightvision.processing.PixelImage
import com.echo.nightvision.processing.ImageProcessor
import com.echo.nightvision.processing.ProcessParameters
import com.echo.nightvision.processing.ProcessingMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln1p
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

class HomomorphicFilterTest {
    private fun gray(v: Int): Int = (0x7f shl 24) or (v shl 16) or (v shl 8) or v
    private fun filter(source: PixelImage, strength: Float = 100f) =
        HomomorphicFilter.restore(source, 0.6f, 1.2f, 0.05f, strength)

    @Test fun zeroStrengthAndUnityTransferAreIdentity() {
        val source = PixelImage(7, 5, IntArray(35) { gray(it * 6) })
        assertArrayEquals(source.pixels, filter(source, 0f).image.pixels)
        assertArrayEquals(source.pixels, HomomorphicFilter.restore(source, 1f, 1f, 0.05f, 100f).image.pixels)
    }

    @Test fun constantLuminanceAndAlphaArePreserved() {
        for (level in listOf(0, 64, 128, 255)) {
            val source = PixelImage(11, 9, IntArray(99) { gray(level) })
            val result = filter(source)
            assertTrue(result.applied)
            assertArrayEquals(source.pixels, result.image.pixels)
        }
    }

    @Test fun illuminationVariationIsReducedAndSourceUnchanged() {
        val w = 128
        val h = 32
        val source = PixelImage(w, h, IntArray(w*h) {
            gray((110 + 50 * cos(2 * PI * (it % w) / w)).roundToInt())
        })
        val copy = source.pixels.copyOf()
        val result = filter(source).image
        fun logRange(image: PixelImage): Double {
            val values = image.pixels.map { ln1p((it and 255).toDouble()) }
            return values.maxOrNull()!! - values.minOrNull()!!
        }
        assertTrue(logRange(result) < logRange(source))
        assertArrayEquals(copy, source.pixels)
        assertEquals(w, result.width)
        assertEquals(h, result.height)
        assertTrue(result.pixels.all { it ushr 24 == 0x7f })
    }

    @Test fun highFrequencyContrastIsIncreased() {
        val source = PixelImage(64, 32, IntArray(64*32) { gray(if (it % 2 == 0) 100 else 120) })
        val result = filter(source).image
        val before = (source.pixels[32*16+1] and 255) - (source.pixels[32*16] and 255)
        val after = (result.pixels[32*16+1] and 255) - (result.pixels[32*16] and 255)
        assertTrue(after > before)
    }

    @Test fun restorePipelineRecordsHomomorphicStep() {
        val source = PixelImage(32, 16, IntArray(512) { gray(30 + it % 32) })
        val result = ImageProcessor.process(source, ProcessingMode.RESTORE,
            ProcessParameters(auto = false, denoise = 0f, homomorphicEnabled = true))
        assertTrue(result.report.steps.any { it.name.contains("同态滤波") })
        assertTrue(result.report.effectiveParameters.homomorphicEnabled)
        assertFalse(result.image.pixels.contentEquals(source.pixels))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidCutoff() {
        HomomorphicFilter.restore(PixelImage(1,1,intArrayOf(gray(100))), .6f, 1.2f, Float.NaN, 70f)
    }
}
