package com.echo.nightvision

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.echo.nightvision.data.HistoryStore
import com.echo.nightvision.data.encodeProcessParameters
import com.echo.nightvision.processing.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Full APK smoke test: reopen a restoration record through the real Activity. */
@RunWith(AndroidJUnit4::class)
class RestorationActivityInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun opensRestorationHistoryAndSwitchesComparisonModes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val originalIds = HistoryStore.list(context).map { it.id }.toSet()
        val title = "QA-restore-" + UUID.randomUUID().toString().take(8)
        val source = PixelImage(96,64,IntArray(96*64) { i ->
            val v=if((i%96)/12%2==0) 45 else 130
            (255 shl 24) or (v shl 16) or (v shl 8) or v
        })
        val p = ProcessParameters(auto=false,denoise=0f,brightness=20f,homomorphicEnabled=true)
        val result = ImageProcessor.process(source,ProcessingMode.RESTORE,p)
        val item = HistoryStore.save(context,title,"RESTORE",source,result.image,"QA",
            encodeProcessParameters(result.report.effectiveParameters))
        try {
            compose.activityRule.scenario.recreate()
            compose.waitUntil(20000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithText("记录").onFirst().performClick()
            compose.onNodeWithText("处理记录").assertExists()
            compose.onNodeWithText(title).performScrollTo().assertIsDisplayed()
            // The fresh test emulator has only this seeded record. Select its row's open action.
            compose.onNode(hasText("打开") and hasAnyAncestor(hasAnyDescendant(hasText(title)))).performClick()
            compose.waitUntil(20000) { compose.onAllNodesWithContentDescription("处理结果").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("图像复原").assertIsDisplayed()
            compose.onNodeWithText("手动精修").assertExists()
            compose.onNodeWithText("按住看原图").assertExists()
            compose.onNodeWithText("⇄").performClick()
            compose.onNodeWithText("拖动分隔线",substring=true).assertExists()
            compose.onNodeWithText("原",substring=false).performClick()
            compose.onNodeWithContentDescription("原图").assertExists()
            compose.onNodeWithText("效",substring=false).performClick()
            compose.onNodeWithContentDescription("处理结果").assertExists()
            compose.onNodeWithText("保存记录").performClick()
            compose.waitUntil(20000) { HistoryStore.list(context).any { it.id !in originalIds && it.id != item.id } }
            val saved=HistoryStore.list(context).first { it.id !in originalIds && it.id != item.id }
            val pair=HistoryStore.load(saved)!!
            assertArrayEquals(source.pixels,pair.first.pixels)
            assertArrayEquals(result.image.pixels,pair.second.pixels)
            assertEquals("RESTORE",saved.mode)
        } finally {
            HistoryStore.list(context).filter { it.id !in originalIds }.forEach { HistoryStore.delete(context,it.id) }
        }
    }
}
