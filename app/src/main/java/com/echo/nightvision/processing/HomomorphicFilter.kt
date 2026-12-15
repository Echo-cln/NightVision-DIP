package com.echo.nightvision.processing

import kotlin.math.exp
import kotlin.math.ln1p
import kotlin.math.expm1
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class HomomorphicResult(
    val image: PixelImage,
    val workingWidth: Int,
    val workingHeight: Int,
    val fftWidth: Int,
    val fftHeight: Int,
    val applied: Boolean
)

/**
 * Mean-preserving homomorphic illumination correction.
 * In log luminance, multiplicative illumination and reflectance become additive.
 * A Gaussian high-frequency emphasis transfer compresses slow illumination
 * variation and strengthens detail. DC is explicitly preserved to avoid global
 * brightness drift; exposure remains a separate control.
 *
 * The correction is computed on a bounded luminance plane and interpolated back
 * onto the original pixels. Alpha is unchanged; channel differences are retained
 * except for clipping. This is not a blind recovery of missing scene information.
 */
object HomomorphicFilter {
    private const val MAX_DIMENSION = 512
    private const val PADDING = 16

    fun restore(
        source: PixelImage,
        gammaLow: Float,
        gammaHigh: Float,
        cutoff: Float,
        strength: Float
    ): HomomorphicResult {
        require(gammaLow.isFinite() && gammaLow in 0.2f..1f)
        require(gammaHigh.isFinite() && gammaHigh in 1f..2f)
        require(cutoff.isFinite() && cutoff in 0.01f..0.25f)
        require(strength.isFinite() && strength in 0f..100f)
        val scale = min(1.0, MAX_DIMENSION.toDouble() / max(source.width, source.height))
        val w = max(1, (source.width * scale).roundToInt())
        val h = max(1, (source.height * scale).roundToInt())
        if (strength == 0f || (gammaLow == 1f && gammaHigh == 1f)) {
            return HomomorphicResult(source, w, h, w, h, false)
        }
        val work = FloatArray(w * h) { i ->
            WienerMotionDeblurrer.sampleSourceLuma(
                source, (i % w + 0.5) * source.width / w - 0.5,
                (i / w + 0.5) * source.height / h - 0.5
            )
        }
        val fw = WienerMotionDeblurrer.nextPowerOfTwo(w + 2 * PADDING)
        val fh = WienerMotionDeblurrer.nextPowerOfTwo(h + 2 * PADDING)
        val re = FloatArray(fw * fh)
        val im = FloatArray(re.size)
        // Reflective padding reduces artificial discontinuities at the image border.
        for (y in 0 until fh) for (x in 0 until fw) {
            val sx = WienerMotionDeblurrer.reflectIndex(x - PADDING, w)
            val sy = WienerMotionDeblurrer.reflectIndex(y - PADDING, h)
            re[y * fw + x] = ln1p(work[sy * w + sx].toDouble()).toFloat()
        }
        WienerMotionDeblurrer.fft2d(re, im, fw, fh, inverse = false)
        val d0 = cutoff.toDouble()
        for (y in 0 until fh) {
            val fy = min(y, fh - y).toDouble() / fh
            for (x in 0 until fw) {
                val fx = min(x, fw - x).toDouble() / fw
                val d2 = fx * fx + fy * fy
                val gain = if (x == 0 && y == 0) 1.0 else
                    gammaLow + (gammaHigh - gammaLow) * (1.0 - exp(-d2 / (2.0 * d0 * d0)))
                val i = y * fw + x
                re[i] = (re[i] * gain).toFloat()
                im[i] = (im[i] * gain).toFloat()
            }
        }
        WienerMotionDeblurrer.fft2d(re, im, fw, fh, inverse = true)
        val correction = FloatArray(w * h) { i ->
            val value = expm1(re[(i / w + PADDING) * fw + i % w + PADDING].toDouble())
                .coerceIn(0.0, 255.0)
            (value - work[i]).toFloat()
        }
        val blend = strength / 100.0
        val pixels = IntArray(source.pixels.size) { i ->
            val delta = WienerMotionDeblurrer.sampleField(
                correction, w, h, (i % source.width + 0.5) * w / source.width - 0.5,
                (i / source.width + 0.5) * h / source.height - 0.5
            ) * blend
            val pixel = source.pixels[i]
            val r = (((pixel ushr 16) and 255) + delta).roundToInt().coerceIn(0,255)
            val g = (((pixel ushr 8) and 255) + delta).roundToInt().coerceIn(0,255)
            val b = ((pixel and 255) + delta).roundToInt().coerceIn(0,255)
            (pixel and -0x1000000) or (r shl 16) or (g shl 8) or b
        }
        return HomomorphicResult(PixelImage(source.width, source.height, pixels), w, h, fw, fh, true)
    }
}
