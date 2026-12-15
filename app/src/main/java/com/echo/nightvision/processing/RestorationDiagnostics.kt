package com.echo.nightvision.processing

import kotlin.math.*

/** Coordinates refer to the full source image, not the scaled display. */
data class RestorationRoi(val left: Int, val top: Int, val right: Int, val bottom: Int)
data class RegionMetrics(val mean: Double, val rmsContrast: Double, val meanGradient: Double, val noiseProxy: Double?)
data class RestorationDiagnosticsResult(
    val beforeCrop: PixelImage, val afterCrop: PixelImage,
    val before: RegionMetrics, val after: RegionMetrics,
    val beforeSpectrum: PixelImage, val afterSpectrum: PixelImage
)
data class ControlledMotionResult(
    val reference: PixelImage, val degraded: PixelImage, val restored: PixelImage,
    val quality: QualityComparison, val length: Int, val angle: Float
)

data class ControlledIlluminationResult(
    val reference: PixelImage, val degraded: PixelImage, val fixed: ProcessResult, val adaptive: ProcessResult,
    val degradedMetrics: ImageQualityMetrics, val fixedMetrics: ImageQualityMetrics, val adaptiveMetrics: ImageQualityMetrics
)

/** Actual pixel measurements and reproducible experiments, independent of Android UI. */
object RestorationDiagnostics {
    private const val SPECTRUM_SIZE = 128

    fun region(image: PixelImage, centerX: Float, centerY: Float, fraction: Float): RestorationRoi {
        require(centerX.isFinite() && centerY.isFinite() && fraction.isFinite())
        val w = (image.width * fraction.coerceIn(.05f, 1f)).roundToInt().coerceIn(1, image.width)
        val h = (image.height * fraction.coerceIn(.05f, 1f)).roundToInt().coerceIn(1, image.height)
        val left = (centerX.coerceIn(0f, 1f) * image.width - w / 2f).roundToInt().coerceIn(0, image.width - w)
        val top = (centerY.coerceIn(0f, 1f) * image.height - h / 2f).roundToInt().coerceIn(0, image.height - h)
        return RestorationRoi(left, top, left + w, top + h)
    }

    fun crop(image: PixelImage, roi: RestorationRoi): PixelImage {
        require(roi.left >= 0 && roi.top >= 0 && roi.right <= image.width &&
            roi.bottom <= image.height && roi.right > roi.left && roi.bottom > roi.top)
        val w = roi.right - roi.left
        val h = roi.bottom - roi.top
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            System.arraycopy(image.pixels, (roi.top + y) * image.width + roi.left, pixels, y * w, w)
        }
        return PixelImage(w, h, pixels)
    }

    private fun y(p: Int): Double =
        .2126 * ((p ushr 16) and 255) + .7152 * ((p ushr 8) and 255) + .0722 * (p and 255)

    fun metrics(image: PixelImage): RegionMetrics {
        val stats = ImageProcessor.analyze(image)
        var gradient = 0.0
        var count = 0
        // First differences use only valid neighboring pixels, never padded borders.
        for (row in 0 until image.height) for (col in 0 until image.width) {
            val i = row * image.width + col
            val v = y(image.pixels[i])
            if (col + 1 < image.width) { gradient += abs(y(image.pixels[i + 1]) - v); count++ }
            if (row + 1 < image.height) { gradient += abs(y(image.pixels[i + image.width]) - v); count++ }
        }
        return RegionMetrics(stats.mean, stats.deviation, if (count == 0) 0.0 else gradient / count, stats.residualReference)
    }

    /** FFT of the full frame sampled on a fixed grid; log amplitude, DC centered. */
    private fun spectrum(image: PixelImage): FloatArray {
        val n = SPECTRUM_SIZE
        val re = FloatArray(n*n) { i ->
            WienerMotionDeblurrer.sampleSourceLuma(image,
                (i % n + .5) * image.width / n - .5,
                (i / n + .5) * image.height / n - .5) / 255f
        }
        val im = FloatArray(n*n)
        WienerMotionDeblurrer.fft2d(re, im, n, n, inverse = false)
        return FloatArray(n*n) { i ->
            val k = ((i / n + n/2) % n) * n + (i % n + n/2) % n
            ln1p(hypot(re[k].toDouble(), im[k].toDouble())).toFloat()
        }
    }

    /** Common display normalization, so the two spectra can be compared. */
    fun spectra(before: PixelImage, after: PixelImage): Pair<PixelImage, PixelImage> {
        val a = spectrum(before)
        val b = spectrum(after)
        val scale = max(a.maxOrNull() ?: 0f, b.maxOrNull() ?: 0f).coerceAtLeast(1e-6f)
        fun render(values: FloatArray) = PixelImage(SPECTRUM_SIZE, SPECTRUM_SIZE,
            IntArray(values.size) { i ->
                val v = (255 * values[i] / scale).roundToInt().coerceIn(0,255)
                (255 shl 24) or (v shl 16) or (v shl 8) or v
            })
        return render(a) to render(b)
    }

    fun compare(before: PixelImage, after: PixelImage, roi: RestorationRoi): RestorationDiagnosticsResult {
        require(before.width == after.width && before.height == after.height)
        val a = crop(before, roi)
        val b = crop(after, roi)
        val (fa, fb) = spectra(before, after)
        return RestorationDiagnosticsResult(a, b, metrics(a), metrics(b), fa, fb)
    }

    /** Limit laboratory computation without changing the user's original image. */
    fun experimentReference(source: PixelImage, maxDimension: Int = 384): PixelImage {
        require(maxDimension in 1..896)
        val scale = min(1.0, maxDimension.toDouble() / max(source.width, source.height))
        val w = max(1, (source.width * scale).roundToInt())
        val h = max(1, (source.height * scale).roundToInt())
        if (w == source.width && h == source.height) return source
        return PixelImage(w, h, IntArray(w*h) { i ->
            val x = ((i % w + .5) * source.width / w).toInt().coerceIn(0, source.width-1)
            val y = ((i / w + .5) * source.height / h).toInt().coerceIn(0, source.height-1)
            source.pixels[y * source.width + x]
        })
    }

    /**
     * Known centered discrete uniform line PSF (odd number of taps).
     * Horizontal/vertical cases use exact integer taps and reflected boundaries.
     * No noise is added; isolates the motion degradation variable.
     */
    fun degradeMotion(source: PixelImage, length: Int, vertical: Boolean): PixelImage {
        require(length in 3..31 && length % 2 == 1)
        val radius = length / 2
        return PixelImage(source.width, source.height, IntArray(source.pixels.size) { i ->
            var r = 0; var g = 0; var b = 0
            for (k in -radius..radius) {
                val x = WienerMotionDeblurrer.reflectIndex(i % source.width + if (vertical) 0 else k, source.width)
                val y = WienerMotionDeblurrer.reflectIndex(i / source.width + if (vertical) k else 0, source.height)
                val p = source.pixels[y * source.width + x]
                r += (p ushr 16) and 255; g += (p ushr 8) and 255; b += p and 255
            }
            (source.pixels[i] and -0x1000000) or
                (((r + radius) / length) shl 16) or (((g + radius) / length) shl 8) or ((b + radius) / length)
        })
    }

    fun motionExperiment(source: PixelImage, length: Int, vertical: Boolean, k: Float): ControlledMotionResult {
        require(k.isFinite() && k in 0.001f..0.1f)
        val reference = experimentReference(source)
        val degraded = degradeMotion(reference, length, vertical)
        val angle = if (vertical) 90f else 0f
        val restored = WienerMotionDeblurrer.restore(degraded, length.toFloat(), angle, k, 100f).image
        return ControlledMotionResult(reference, degraded, restored,
            QualityComparison(ImageQualityEvaluator.evaluate(reference, degraded),
                ImageQualityEvaluator.evaluate(reference, restored)), length, angle)
    }

    /**
     * Controlled multiplicative illumination field, from 0.25 to 0.85 across x.
     * Compare a frozen restoration preset against the existing adaptive pipeline.
     * It is a scenario experiment, not evidence of universal superiority.
     */
    fun illuminationExperiment(source: PixelImage): ControlledIlluminationResult {
        val reference = experimentReference(source)
        val degraded = PixelImage(reference.width, reference.height, IntArray(reference.pixels.size) { i ->
            val gain = .25 + .60 * (i % reference.width) / max(1, reference.width-1)
            val pixel = reference.pixels[i]
            val r = (((pixel ushr 16) and 255)*gain).roundToInt()
            val g = (((pixel ushr 8) and 255)*gain).roundToInt()
            val b = ((pixel and 255)*gain).roundToInt()
            (pixel and -0x1000000) or (r shl 16) or (g shl 8) or b
        })
        val fixed = ImageProcessor.process(degraded, ProcessingMode.RESTORE, ProcessParameters(
            auto=false, brightness=40f, contrast=14f, denoise=18f, saturation=106f,
            shadows=18f, whiteBalance=true, homomorphicEnabled=true,
            homomorphicHigh=1.1f, homomorphicStrength=50f
        ))
        val adaptive = ImageProcessor.process(degraded,ProcessingMode.RESTORE,ProcessParameters())
        return ControlledIlluminationResult(reference,degraded,fixed,adaptive,
            ImageQualityEvaluator.evaluate(reference,degraded),
            ImageQualityEvaluator.evaluate(reference,fixed.image),
            ImageQualityEvaluator.evaluate(reference,adaptive.image))
    }
}
