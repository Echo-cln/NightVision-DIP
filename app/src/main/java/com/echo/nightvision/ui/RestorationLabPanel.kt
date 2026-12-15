package com.echo.nightvision.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echo.nightvision.processing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.min

/**
 * Restoration-only laboratory. Never mutates source/result or enhancement controls.
 * All FFT, cropping, and reference evaluation work runs off the UI thread.
 */
@Composable
fun RestorationLabPanel(source: PixelImage, result: PixelImage?, busy: Boolean, accent: Color) {
    var cx by remember(source) { mutableFloatStateOf(.5f) }
    var cy by remember(source) { mutableFloatStateOf(.5f) }
    var fraction by remember(source) { mutableFloatStateOf(.35f) }
    var diagnostics by remember(source, result) { mutableStateOf<RestorationDiagnosticsResult?>(null) }
    var error by remember(source, result) { mutableStateOf<String?>(null) }
    val roi = remember(source,cx,cy,fraction) { RestorationDiagnostics.region(source,cx,cy,fraction) }
    val ready = !busy && result != null && result.width == source.width && result.height == source.height
    LaunchedEffect(source,result,roi,ready) {
        diagnostics = null
        error = null
        if (!ready || result == null) return@LaunchedEffect
        delay(180)
        try {
            diagnostics = withContext(Dispatchers.Default) {
                RestorationDiagnostics.compare(source,result,roi)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "局部评价计算失败" }
    }
    val muted = Color(0xFF788A83)
    val ink = Color(0xFF182C2B)
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(17.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("目标区域 ROI 与频谱", color = ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text("选择同一目标区域，观察车辆、标牌或轮廓。两幅图使用完全相同的像素坐标。", color = muted, fontSize = 11.sp)
            val thumbnail = remember(source) {
                val image = RestorationDiagnostics.experimentReference(source, 384)
                Bitmap.createBitmap(image.pixels,image.width,image.height,Bitmap.Config.ARGB_8888).asImageBitmap()
            }
            Canvas(Modifier.fillMaxWidth().height(145.dp).background(Color(0xFF172522), RoundedCornerShape(10.dp))) {
                val scale = min(size.width/source.width,size.height/source.height)
                val w = (source.width*scale).toInt().coerceAtLeast(1)
                val h = (source.height*scale).toInt().coerceAtLeast(1)
                val l = ((size.width-w)/2).toInt()
                val t = ((size.height-h)/2).toInt()
                drawImage(thumbnail,dstOffset=IntOffset(l,t),dstSize=IntSize(w,h))
                drawRect(Color.White,Offset(l+roi.left*scale,t+roi.top*scale),
                    Size((roi.right-roi.left)*scale,(roi.bottom-roi.top)*scale),style=Stroke(2.dp.toPx()))
            }
            LabSlider("水平位置",cx,0f..1f,accent) { cx=it }
            LabSlider("垂直位置",cy,0f..1f,accent) { cy=it }
            LabSlider("区域比例",fraction,.05f..1f,accent) { fraction=it }
            Text("ROI：(${roi.left}, ${roi.top}) · ${roi.right-roi.left} × ${roi.bottom-roi.top} px",color=muted,fontSize=10.sp)
            val data = diagnostics
            if(data != null) {
                LabPair("原图目标","复原后目标",data.beforeCrop,data.afterCrop)
                LabMetric("平均亮度",data.before.mean,data.after.mean)
                LabMetric("RMS 对比度",data.before.rmsContrast,data.after.rmsContrast)
                LabMetric("平均邻域梯度",data.before.meanGradient,data.after.meanGradient)
                LabMetric("平坦区域噪声参考",data.before.noiseProxy,data.after.noiseProxy)
                Text("梯度、对比度增加也可能来自噪声或振铃，不等同于识别准确率。噪声参考并非真实噪声方差。",color=muted,fontSize=10.sp)
                HorizontalDivider()
                Text("二维 FFT 幅度谱",color=ink,fontWeight=FontWeight.SemiBold,fontSize=12.sp)
                LabPair("处理前","处理后",data.beforeSpectrum,data.afterSpectrum)
                Text("整幅图采样至 128×128，中心化 log(1+|F|)，前后共用显示尺度。非原分辨率频谱。",color=muted,fontSize=10.sp)
            } else Text(error ?: if(ready) "正在计算局部指标…" else "完整分辨率结果就绪后自动计算。",color=muted,fontSize=11.sp)
        }
    }
    ControlledMotionLab(source,accent)
    ControlledIlluminationLab(source,accent)
}

@Composable
private fun LabSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, accent: Color, change: (Float)->Unit) {
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(label,modifier=Modifier.weight(1f),fontSize=11.sp,color=Color(0xFF52665D))
        Text("${(value*100).toInt()}%",color=accent,fontSize=11.sp)
    }
    Slider(value=value,onValueChange=change,valueRange=range)
}

@Composable
private fun LabImage(image: PixelImage, label: String, modifier: Modifier) {
    val bitmap = remember(image) {
        val preview = RestorationDiagnostics.experimentReference(image,384)
        Bitmap.createBitmap(preview.pixels,preview.width,preview.height,Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Column(modifier,verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Image(bitmap,label,Modifier.fillMaxWidth().height(112.dp).background(Color(0xFF172522),RoundedCornerShape(8.dp)))
        Text(label,fontSize=10.sp,color=Color(0xFF788A83))
    }
}

@Composable
private fun LabPair(first: String, second: String, a: PixelImage, b: PixelImage) {
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        LabImage(a,first,Modifier.weight(1f))
        LabImage(b,second,Modifier.weight(1f))
    }
}

private fun format(value: Double?): String = when {
    value == null -> "不可估计"
    value == Double.POSITIVE_INFINITY -> "∞"
    else -> String.format(Locale.US,"%.3f",value)
}

@Composable
private fun LabMetric(name: String, before: Double?, after: Double?) {
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(name,modifier=Modifier.weight(1f),fontSize=11.sp,color=Color(0xFF52665D))
        Text("${format(before)} → ${format(after)}",fontSize=11.sp,color=Color(0xFF182C2B))
    }
}

@Composable
private fun ControlledMotionLab(source: PixelImage, accent: Color) {
    var length by remember(source) { mutableIntStateOf(9) }
    var vertical by remember(source) { mutableStateOf(false) }
    var k by remember(source) { mutableFloatStateOf(.01f) }
    var request by remember(source) { mutableStateOf<Triple<Int,Boolean,Float>?>(null) }
    var experiment by remember(source) { mutableStateOf<ControlledMotionResult?>(null) }
    var loading by remember(source) { mutableStateOf(false) }
    var error by remember(source) { mutableStateOf<String?>(null) }
    LaunchedEffect(source,request) {
        val config = request ?: return@LaunchedEffect
        loading=true
        error=null
        experiment=null
        try {
            experiment=withContext(Dispatchers.Default) {
                RestorationDiagnostics.motionExperiment(source,config.first,config.second,config.third)
            }
        } catch(e: CancellationException) { throw e }
        catch(e: Exception) { error=e.message ?: "受控实验失败" }
        finally { loading=false }
    }
    Card(colors=CardDefaults.cardColors(containerColor=Color.White),shape=RoundedCornerShape(17.dp)) {
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("受控运动模糊实验",fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=Color(0xFF182C2B))
            Text("请导入清晰图作为实验参考。本实验以当前图为基准，生成已知线性运动退化，再独立执行 Wiener。不会覆盖工作台原图与复原结果。",fontSize=11.sp,color=Color(0xFF788A83))
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(selected=!vertical,onClick={vertical=false},label={Text("水平 0°")})
                FilterChip(selected=vertical,onClick={vertical=true},label={Text("垂直 90°")})
            }
            Text("PSF 长度：$length px（实验分辨率）",fontSize=11.sp)
            Slider(value=length.toFloat(),onValueChange={length=(it.toInt()/2*2+1).coerceIn(3,31)},valueRange=3f..31f,steps=13)
            Text("正则化 K：${String.format(Locale.US,"%.3f",k)}",fontSize=11.sp)
            Slider(value=k,onValueChange={k=it},valueRange=0.001f..0.1f)
            Button(onClick={request=Triple(length,vertical,k)},enabled=!loading && request!=Triple(length,vertical,k),
                modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=accent)) {
                Text(if(loading) "正在计算…" else "运行受控对照实验",fontSize=12.sp)
            }
            val data=experiment
            if(data != null) {
                Text("已执行：${data.reference.width}×${data.reference.height}，L=${data.length}px，θ=${data.angle}°，K=${request?.third}",fontSize=10.sp)
                LabImage(data.reference,"实验参考图",Modifier.fillMaxWidth())
                LabPair("合成运动模糊","Wiener 复原",data.degraded,data.restored)
                LabMetric("PSNR · dB",data.quality.before.psnrDb,data.quality.after?.psnrDb)
                LabMetric("SSIM · Y 8×8",data.quality.before.ssim8x8,data.quality.after?.ssim8x8)
                LabMetric("MSE · RGB",data.quality.before.mseRgb,data.quality.after?.mseRgb)
                Text("离散线段卷积，反射边界，无附加噪声；复原采用连续线段频率响应近似。数值为本次真实计算，可能下降。",fontSize=10.sp,color=Color(0xFF788A83))
            }
            if(error!=null) Text(error!!,fontSize=11.sp,color=Color(0xFF9A4C4C))
        }
    }
}

/** Independent repeatable comparison, leaving editor state and history untouched. */
@Composable
private fun ControlledIlluminationLab(source: PixelImage, accent: Color) {
    var requested by remember(source) { mutableIntStateOf(0) }
    var result by remember(source) { mutableStateOf<ControlledIlluminationResult?>(null) }
    var running by remember(source) { mutableStateOf(false) }
    var error by remember(source) { mutableStateOf<String?>(null) }
    LaunchedEffect(source,requested) {
        if(requested == 0) return@LaunchedEffect
        running=true
        error=null
        result=null
        try {
            result=withContext(Dispatchers.Default) { RestorationDiagnostics.illuminationExperiment(source) }
        } catch(e: CancellationException) { throw e }
        catch(e: Exception) { error=e.message ?: "照明实验失败" }
        finally { running=false }
    }
    Card(colors=CardDefaults.cardColors(containerColor=Color.White),shape=RoundedCornerShape(17.dp)) {
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("固定参数 / 自适应复原对照",fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=Color(0xFF182C2B))
            Text("使用当前清晰参考图，施加从左至右 0.25–0.85 倍的乘性照明场。固定参数预先确定，不随图片优化；自适应组由现有自动复原算法选择参数。",fontSize=11.sp,color=Color(0xFF788A83))
            Button(onClick={requested++},enabled=!running,modifier=Modifier.fillMaxWidth(),
                colors=ButtonDefaults.buttonColors(containerColor=accent)) {
                Text(if(running) "正在计算…" else "运行照明退化对照实验",fontSize=12.sp)
            }
            val data=result
            if(data!=null) {
                LabPair("参考图","合成低照度",data.reference,data.degraded)
                LabPair("固定参数复原","自适应复原",data.fixed.image,data.adaptive.image)
                Text("低照度输入基线：PSNR ${format(data.degradedMetrics.psnrDb)} dB，SSIM ${format(data.degradedMetrics.ssim8x8)}",fontSize=10.sp)
                Text("以下为固定参数 → 自适应参数",fontSize=10.sp)
                LabMetric("PSNR · dB",data.fixedMetrics.psnrDb,data.adaptiveMetrics.psnrDb)
                LabMetric("SSIM · Y 8×8",data.fixedMetrics.ssim8x8,data.adaptiveMetrics.ssim8x8)
                LabMetric("MSE · RGB",data.fixedMetrics.mseRgb,data.adaptiveMetrics.mseRgb)
                val fixed=data.fixed.report.effectiveParameters
                val adaptive=data.adaptive.report.effectiveParameters
                LabMetric("亮度参数",fixed.brightness.toDouble(),adaptive.brightness.toDouble())
                LabMetric("降噪强度",fixed.denoise.toDouble(),adaptive.denoise.toDouble())
                Text("同态滤波：${if(fixed.homomorphicEnabled) "开启" else "关闭"} → ${if(adaptive.homomorphicEnabled) "开启" else "关闭"}",fontSize=11.sp)
                Text("单次合成实验不证明普遍优越性；报告应包含不改善的样本。实验分辨率最大边 384 px。",fontSize=10.sp,color=Color(0xFF788A83))
            }
            if(error!=null) Text(error!!,fontSize=11.sp,color=Color(0xFF9A4C4C))
        }
    }
}
