package com.echo.nightvision

import com.echo.nightvision.processing.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class RestorationDiagnosticsTest {
    private fun gray(v: Int) = (255 shl 24) or (v shl 16) or (v shl 8) or v

    @Test fun cropClampsAtEdgeAndUsesExactCoordinates() {
        val source = PixelImage(10, 8, IntArray(80) { gray(it) })
        val roi = RestorationDiagnostics.region(source, 1f, 1f, .5f)
        assertEquals(RestorationRoi(5,4,10,8), roi)
        val crop = RestorationDiagnostics.crop(source, roi)
        assertEquals(5, crop.width)
        assertEquals(4, crop.height)
        assertEquals(source.pixels[45], crop.pixels.first())
        assertEquals(source.pixels.last(), crop.pixels.last())
    }

    @Test fun constantRegionHasZeroContrastAndGradient() {
        val m = RestorationDiagnostics.metrics(PixelImage(8,8,IntArray(64) { gray(80) }))
        assertEquals(80.0,m.mean,1e-6)
        assertEquals(0.0,m.rmsContrast,1e-5)
        assertEquals(0.0,m.meanGradient,1e-6)
    }

    @Test fun constantSpectrumHasCenteredDcAndIdenticalPair() {
        val image = PixelImage(16,16,IntArray(256) { gray(100) })
        val (a,b) = RestorationDiagnostics.spectra(image,image)
        assertArrayEquals(a.pixels,b.pixels)
        assertEquals(255,a.pixels[64*128+64] and 255)
        assertTrue((a.pixels[0] and 255) < 2)
    }

    @Test fun knownMotionSpreadsImpulseAndPreservesFlatImage() {
        val source = PixelImage(15,15,IntArray(225) { if(it == 7*15+7) gray(225) else gray(0) })
        val a = RestorationDiagnostics.degradeMotion(source,9,false)
        assertEquals(25,a.pixels[7*15+3] and 255)
        assertEquals(25,a.pixels[7*15+11] and 255)
        assertEquals(0,a.pixels[6*15+7] and 255)
        val b = RestorationDiagnostics.degradeMotion(source,9,true)
        assertEquals(25,b.pixels[3*15+7] and 255)
        val flat = PixelImage(3,2,IntArray(6) { gray(90) })
        assertArrayEquals(flat.pixels,RestorationDiagnostics.degradeMotion(flat,9,false).pixels)
    }

    @Test fun controlledExperimentReportsActualReferenceMetrics() {
        val source = PixelImage(96,64,IntArray(96*64) { i ->
            gray(if ((i % 96)/12 % 2 == 0) 60 else 180)
        })
        val snapshot = source.pixels.copyOf()
        val result = RestorationDiagnostics.motionExperiment(source,9,false,.01f)
        assertArrayEquals(snapshot,source.pixels)
        assertTrue(result.quality.before.mseRgb > 0)
        assertEquals(ImageQualityEvaluator.evaluate(result.reference,result.restored),result.quality.after)
        assertTrue(result.quality.after!!.mseRgb < result.quality.before.mseRgb)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMismatchedFrames() {
        val a = PixelImage(2,2,IntArray(4))
        val b = PixelImage(3,2,IntArray(6))
        RestorationDiagnostics.compare(a,b,RestorationRoi(0,0,2,2))
    }

    @Test fun controlledIlluminationMeasuresBothStrategiesWithoutChangingReference() {
        val source = PixelImage(64,32,IntArray(2048) { gray(80 + (it % 64)*2) })
        val original=source.pixels.copyOf()
        val trial=RestorationDiagnostics.illuminationExperiment(source)
        assertArrayEquals(original,source.pixels)
        assertTrue(trial.degradedMetrics.mseRgb>0)
        assertEquals(ImageQualityEvaluator.evaluate(trial.reference,trial.fixed.image),trial.fixedMetrics)
        assertEquals(ImageQualityEvaluator.evaluate(trial.reference,trial.adaptive.image),trial.adaptiveMetrics)
        assertEquals(40f,trial.fixed.report.effectiveParameters.brightness)
        assertFalse(trial.adaptive.report.effectiveParameters.auto)
    }

    @Test fun homomorphicSettingsDoNotChangeEnhancementOutput() {
        val source=PixelImage(16,16,IntArray(256) { gray(20+it%100) })
        val baseline=ProcessParameters(auto=false,denoise=0f)
        val a=ImageProcessor.process(source,ProcessingMode.ENHANCE,baseline)
        val b=ImageProcessor.process(source,ProcessingMode.ENHANCE,baseline.copy(homomorphicEnabled=true))
        assertArrayEquals(a.image.pixels,b.image.pixels)
    }
}
