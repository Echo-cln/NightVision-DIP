package com.echo.nightvision

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.echo.nightvision.processing.*
import com.echo.nightvision.ui.ProfessionalAdjustmentPanel
import com.echo.nightvision.ui.RestorationLabPanel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RestorationUiInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    @Test fun restorationControlsAreInteractiveAndAbsentFromEnhancement() {
        val mode=mutableStateOf(ProcessingMode.RESTORE)
        val parameters=mutableStateOf(ProcessParameters(auto=false))
        compose.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    ProfessionalAdjustmentPanel(parameters.value,mode.value,Color(0xFF006C59)) {
                        parameters.value=it
                    }
                }
            }
        }
        compose.onNodeWithText("算法").performScrollTo().performClick()
        compose.onNodeWithText("启用同态滤波").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(parameters.value.homomorphicEnabled) }
        compose.onNodeWithText("低频增益").assertExists()
        compose.onNodeWithText("启用 Wiener 运动复原").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(parameters.value.motionDeblurEnabled) }
        compose.onNodeWithText("模糊长度（原图）").assertExists()
        compose.runOnIdle { mode.value=ProcessingMode.ENHANCE }
        compose.onNodeWithText("频域同态滤波").assertDoesNotExist()
        compose.onNodeWithText("启用 Wiener 运动复原").assertDoesNotExist()
        compose.onNodeWithText("CLAHE 局部均衡").assertExists()
    }

    @Test fun controlledExperimentProducesVisibleMeasuredMetrics() {
        val source=PixelImage(96,64,IntArray(96*64){ i ->
            val v=if((i%96)/12%2==0) 60 else 180
            (255 shl 24) or (v shl 16) or (v shl 8) or v
        })
        compose.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    RestorationLabPanel(source,source,false,Color(0xFF006C59))
                }
            }
        }
        compose.onNodeWithText("目标区域 ROI 与频谱").assertExists()
        compose.waitUntil(20000) { compose.onAllNodesWithText("二维 FFT 幅度谱").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("运行受控对照实验").performScrollTo().performClick()
        compose.waitUntil(20000) { compose.onAllNodesWithText("PSNR · dB").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("PSNR · dB").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("合成运动模糊").assertExists()
        compose.onNodeWithText("Wiener 复原").assertExists()
    }
}
