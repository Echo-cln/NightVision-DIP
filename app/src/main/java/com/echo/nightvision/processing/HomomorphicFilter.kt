package com.echo.nightvision.processing

import kotlin.math.exp
import kotlin.math.ln1p
import kotlin.math.expm1

/** Frequency-domain illumination correction on a bounded log-luminance grid. */
internal class HomomorphicFilter(image: PixelImage, space: LuminanceSpace, strength: Float) {
    private val width = image.width
    private val height = image.height
    private val workWidth = minOf(width, 384)
    private val workHeight = minOf(height, 384)
    private val correction = FloatArray(workWidth * workHeight)
    private val mix = strength.coerceIn(0f, 100f) / 100.0

    init {
        fun fftSize(n: Int): Int = Integer.highestOneBit(n * 2 - 1) * 2
        val fw = fftSize(workWidth)
        val fh = fftSize(workHeight)
        val real = FloatArray(fw * fh)
        val imaginary = FloatArray(real.size)
        val input = FloatArray(correction.size)
        for (y in 0 until workHeight) for (x in 0 until workWidth) {
            val left = x * width / workWidth
            val right = (x + 1) * width / workWidth
            val top = y * height / workHeight
            val bottom = (y + 1) * height / workHeight
            var sum = 0.0
            for (sy in top until bottom) for (sx in left until right) {
                sum += ln1p(channelValue(image.pixels[sy * width + sx], space))
            }
            input[y * workWidth + x] = (sum / ((right - left) * (bottom - top))).toFloat()
        }
        fun reflect(i: Int, n: Int): Int {
            val j = i % (2 * n)
            return if (j < n) j else 2 * n - j - 1
        }
        for (y in 0 until fh) for (x in 0 until fw) {
            real[y * fw + x] = input[reflect(y, workHeight) * workWidth + reflect(x, workWidth)]
        }
        WienerMotionDeblurrer.fft2d(real, imaginary, fw, fh, false)
        // Preserve DC. Attenuate slowly varying illumination while leaving fine detail intact.
        for (y in 0 until fh) for (x in 0 until fw) {
            if (x == 0 && y == 0) continue
            val u = minOf(x, fw - x).toDouble() * workWidth / fw
            val v = minOf(y, fh - y).toDouble() * workHeight / fh
            val gain = (1.0 - 0.65 * exp(-(u * u + v * v) / 18.0)).toFloat()
            val i = y * fw + x
            real[i] *= gain
            imaginary[i] *= gain
        }
        WienerMotionDeblurrer.fft2d(real, imaginary, fw, fh, true)
        for (y in 0 until workHeight) for (x in 0 until workWidth) {
            val i = y * workWidth + x
            correction[i] = real[y * fw + x] - input[i]
        }
    }

    fun apply(index: Int, luminance: Double): Double {
        val x = (((index % width + 0.5) * workWidth / width) - 0.5).coerceIn(0.0, workWidth - 1.0)
        val y = (((index / width + 0.5) * workHeight / height) - 0.5).coerceIn(0.0, workHeight - 1.0)
        val x0 = x.toInt()
        val y0 = y.toInt()
        val x1 = minOf(x0 + 1, workWidth - 1)
        val y1 = minOf(y0 + 1, workHeight - 1)
        val tx = x - x0
        val ty = y - y0
        val top = correction[y0 * workWidth + x0] * (1 - tx) + correction[y0 * workWidth + x1] * tx
        val bottom = correction[y1 * workWidth + x0] * (1 - tx) + correction[y1 * workWidth + x1] * tx
        return expm1(ln1p(luminance) + mix * (top * (1 - ty) + bottom * ty)).coerceIn(0.0, 255.0)
    }
}
