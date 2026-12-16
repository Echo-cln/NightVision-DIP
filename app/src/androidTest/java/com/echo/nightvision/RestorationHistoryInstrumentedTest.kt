package com.echo.nightvision

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.echo.nightvision.data.HistoryStore
import com.echo.nightvision.data.decodeProcessParameters
import com.echo.nightvision.data.encodeProcessParameters
import com.echo.nightvision.processing.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import org.junit.Before
import org.junit.After

/** Runs on Android, exercising real Bitmap PNG and SharedPreferences storage. */
@RunWith(AndroidJUnit4::class)
class RestorationHistoryInstrumentedTest {
    private lateinit var context: Context
    private lateinit var folder: File
    private lateinit var target: Context
    private lateinit var prefix: String

    @Before fun createIsolatedAppStorage() {
        // Instrumentation executes in the target app process, not the test APK UID.
        // A unique target-owned sandbox also protects any pre-existing user records.
        target = InstrumentationRegistry.getInstrumentation().targetContext
        prefix = "restoration-test-" + UUID.randomUUID()
        folder = File(target.cacheDir, prefix)
        check(folder.mkdirs())
        context = object : ContextWrapper(target) {
            override fun getFilesDir(): File = folder
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                target.getSharedPreferences("$prefix-$name", mode)
        }
    }

    @After fun removeIsolatedAppStorage() {
        if (::target.isInitialized && ::prefix.isInitialized) {
            target.getSharedPreferences("$prefix-nightvision_history", Context.MODE_PRIVATE).edit().clear().commit()
            target.deleteSharedPreferences("$prefix-nightvision_history")
        }
        if (::folder.isInitialized) folder.deleteRecursively()
    }

    @Test fun savedRestorationRoundTripsPixelsParametersAndDeletion() {
        val input=PixelImage(32,24,IntArray(768) { i ->
            (255 shl 24) or ((40+i%90) shl 16) or ((50+i%70) shl 8) or (30+i%80)
        })
        val params=ProcessParameters(auto=false,whiteBalance=true,denoise=0f,homomorphicEnabled=true,
            homomorphicLow=.65f,motionDeblurEnabled=true,motionLengthPx=9f)
        val processed=ImageProcessor.process(input,ProcessingMode.RESTORE,params)
        val item=HistoryStore.save(context,"instrumented-test","RESTORE",input,processed.image,
            processed.report.steps.joinToString("；"){it.name},encodeProcessParameters(processed.report.effectiveParameters))
        try {
            assertTrue(item.originalPath.endsWith(".png"))
            assertTrue(item.resultPath.endsWith(".png"))
            val read=HistoryStore.list(context).single{it.id==item.id}
            assertEquals(params,decodeProcessParameters(read.parametersJson))
            val pair=HistoryStore.load(read)!!
            assertEquals(input.width,pair.first.width)
            assertEquals(input.height,pair.first.height)
            assertArrayEquals(input.pixels,pair.first.pixels)
            assertArrayEquals(processed.image.pixels,pair.second.pixels)
        } finally { HistoryStore.delete(context,item.id) }
        assertFalse(File(item.originalPath).exists())
        assertFalse(File(item.resultPath).exists())
        assertTrue(HistoryStore.list(context).none{it.id==item.id})
    }
}
