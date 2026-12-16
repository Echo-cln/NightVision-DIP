package com.echo.nightvision

import com.echo.nightvision.processing.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale
import kotlin.math.abs

/**
 * Deterministic synthetic scenes: no fabricated measurements and no reliance on
 * a network dataset. The CSV-like log is printed by the branch acceptance job.
 */
class RestorationAcceptanceTest {
    private fun pixel(r:Int,g:Int,b:Int) = (255 shl 24) or (r shl 16) or (g shl 8) or b
    private fun scene(kind:Int):PixelImage {
        val w=128; val h=96
        return PixelImage(w,h,IntArray(w*h) { i ->
            val x=i%w; val y=i/w
            val level=when(kind) {
                0 -> if (x in 30..95 && y in 25..75) { if(x%12<5) 200 else 100 } else 35
                1 -> if (y in 22..74) { if(y%14<7) 175 else 85 } else 45
                else -> if (x in 25..103 && y in 18..77) { if((x/9+y/9)%2==0) 170 else 90 } else 40
            }
            pixel(level,level,level)
        })
    }
    private fun finite(m:ImageQualityMetrics) {
        assertTrue(m.mseRgb.isFinite() && m.mseRgb>=0)
        assertTrue(m.psnrDb.isFinite() || m.psnrDb==Double.POSITIVE_INFINITY)
        assertTrue(m.ssim8x8 in -1.0..1.0)
    }
    @Test fun motionMatrixReportsAllScenarios() {
        var improved=0; var total=0
        for (kind in 0..2) for (vertical in listOf(false,true)) for (length in listOf(5,9,15)) {
            val source=scene(kind)
            val original=source.pixels.copyOf()
            val trial=RestorationDiagnostics.motionExperiment(source,length,vertical,.01f)
            val a=trial.quality.before; val b=trial.quality.after!!
            finite(a); finite(b); assertArrayEquals(original,source.pixels)
            assertEquals(source.width,trial.restored.width)
            assertEquals(source.height,trial.restored.height)
            if(b.mseRgb<a.mseRgb) improved++
            total++
            println(String.format(Locale.US,"RESTORE_MOTION,%d,%s,%d,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f",kind,vertical,length,a.psnrDb,b.psnrDb,a.ssim8x8,b.ssim8x8,a.mseRgb,b.mseRgb))
        }
        println("RESTORE_MOTION_TOTAL,$improved,$total")
        // A sanity gate, not a claim that all images can be restored.
        assertTrue("Expected restoration to improve a majority of these controlled trials: $improved/$total",improved>total/2)
    }
    @Test fun illuminationMatrixReportsAllScenarios() {
        for(kind in 0..2) {
            val trial=RestorationDiagnostics.illuminationExperiment(scene(kind))
            val a=trial.degradedMetrics;val b=trial.fixedMetrics;val c=trial.adaptiveMetrics
            finite(a);finite(b);finite(c)
            println(String.format(Locale.US,"RESTORE_ILLUMINATION,%d,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f",kind,a.psnrDb,b.psnrDb,c.psnrDb,a.ssim8x8,b.ssim8x8,c.ssim8x8,a.mseRgb,b.mseRgb,c.mseRgb))
        }
    }
    @Test fun whiteBalanceReducesChannelImbalanceOnNeutralReference() {
        val source=PixelImage(32,24,IntArray(768) { pixel(130,100,75) })
        val result=ImageProcessor.process(source,ProcessingMode.RESTORE,ProcessParameters(auto=false,denoise=0f,whiteBalance=true))
        val before=result.report.original.channelMeans
        val after=result.report.processed.channelMeans
        val a=before.maxOrNull()!!-before.minOrNull()!!
        val b=after.maxOrNull()!!-after.minOrNull()!!
        println("RESTORE_WHITE_BALANCE,$a,$b")
        assertTrue(b<a)
    }
    @Test fun tinyImagesAndExtremeAspectRatiosKeepDimensions() {
        for((w,h) in listOf(1 to 1,1 to 49,49 to 1,7 to 5)) {
            val a=PixelImage(w,h,IntArray(w*h){pixel(60+it%30,60,60)})
            val params=ProcessParameters(auto=false,denoise=0f,whiteBalance=true,homomorphicEnabled=true,motionDeblurEnabled=true)
            val b=ImageProcessor.process(a,ProcessingMode.RESTORE,params).image
            assertEquals(w,b.width);assertEquals(h,b.height)
            val roi=RestorationDiagnostics.region(a,0f,1f,1f)
            val metrics=RestorationDiagnostics.compare(a,b,roi)
            assertTrue(metrics.before.mean.isFinite())
        }
    }
    @Test fun restorationOnlyFlagsDoNotModifyEnhancePixels() {
        val a=scene(2)
        for(auto in listOf(false,true)) {
            val p=ProcessParameters(auto=auto,denoise=18f)
            val q=p.copy(homomorphicEnabled=true,motionDeblurEnabled=true,homomorphicHigh=1.7f,motionAngleDegrees=45f)
            assertArrayEquals(ImageProcessor.process(a,ProcessingMode.ENHANCE,p).image.pixels,ImageProcessor.process(a,ProcessingMode.ENHANCE,q).image.pixels)
        }
    }
}
