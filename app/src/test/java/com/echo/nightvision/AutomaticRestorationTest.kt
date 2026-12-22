package com.echo.nightvision

import com.echo.nightvision.processing.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class AutomaticRestorationTest {
    @Test fun automaticMotionInfersBothAxesFromPixelsAndRejectsCleanTarget() {
        for ((kind,length,angle) in listOf(Triple(DemoCases.Kind.MOTION_X,9f,0f),Triple(DemoCases.Kind.MOTION_Y,13f,90f))) {
            val demo=DemoCases.create(kind)
            val result=ImageProcessor.process(demo.degraded,kind.mode,ProcessParameters())
            val p=result.report.effectiveParameters
            assertTrue(kind.name,p.motionDeblurEnabled)
            assertTrue(abs(p.motionLengthPx-length)<=1f)
            assertEquals(angle,p.motionAngleDegrees,0f)
            assertTrue(result.report.steps.any { it.name=="Wiener 频域运动模糊复原" })
            assertTrue(ImageQualityEvaluator.evaluate(demo.reference,result.image).mseRgb <
                ImageQualityEvaluator.evaluate(demo.reference,demo.degraded).mseRgb)
        }
        val clean=DemoCases.create(DemoCases.Kind.CLEAN).reference
        assertFalse(ImageProcessor.process(clean,ProcessingMode.RESTORE,ProcessParameters()).report.effectiveParameters.motionDeblurEnabled)
    }

    @Test fun luminanceSpaceIsPersistedAndAffectsColorMapping() {
        val a=PixelImage(1,1,intArrayOf(0xffb46432.toInt()))
        val p=ProcessParameters(auto=false,denoise=0f,gamma=.6f,luminanceSpace=LuminanceSpace.HSV)
        val decoded=com.echo.nightvision.data.decodeProcessParameters(com.echo.nightvision.data.encodeProcessParameters(p))
        assertEquals(p,decoded)
        val hsv=ImageProcessor.process(a,ProcessingMode.ENHANCE,p).image
        val ycc=ImageProcessor.process(a,ProcessingMode.ENHANCE,p.copy(luminanceSpace=LuminanceSpace.YCBCR)).image
        assertFalse(hsv.pixels.contentEquals(ycc.pixels))
    }

    @Test fun casesExerciseAutomaticPathsAndKeepAlignedReference() {
        for(kind in DemoCases.Kind.entries) {
            val demo=DemoCases.create(kind)
            val before=demo.degraded.pixels.copyOf()
            val result=ImageProcessor.process(demo.degraded,kind.mode,ProcessParameters())
            assertArrayEquals(before,demo.degraded.pixels)
            assertEquals(demo.reference.width,result.image.width)
            assertEquals(demo.reference.height,result.image.height)
            val p=result.report.effectiveParameters
            when(kind) {
                DemoCases.Kind.DARK -> assertTrue(p.gamma<1f)
                DemoCases.Kind.LOW_CONTRAST -> assertEquals(ToneMethod.CLAHE,p.toneMethod)
                DemoCases.Kind.UNEVEN -> assertTrue(p.homomorphicEnabled)
                DemoCases.Kind.GAUSSIAN -> assertTrue(p.denoise>0f)
                DemoCases.Kind.IMPULSE -> assertEquals(DenoiseMethod.MEDIAN,p.denoiseMethod)
                DemoCases.Kind.CHROMA -> assertTrue(p.colorDenoise>0f)
                DemoCases.Kind.CAST -> assertTrue(p.whiteBalance)
                else -> Unit
            }
            val a=ImageQualityEvaluator.evaluate(demo.reference,demo.degraded)
            val b=ImageQualityEvaluator.evaluate(demo.reference,result.image)
            println("AUTO_CASE,${kind.name},${a.psnrDb},${b.psnrDb},${a.ssim8x8},${b.ssim8x8}")
        }
    }
}
