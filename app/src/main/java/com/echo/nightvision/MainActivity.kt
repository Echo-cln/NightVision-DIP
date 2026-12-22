package com.echo.nightvision

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.echo.nightvision.data.HistoryItem
import com.echo.nightvision.data.HistoryStore
import com.echo.nightvision.data.ImageAsset
import com.echo.nightvision.data.ImageLibraryStore
import com.echo.nightvision.data.encodeProcessParameters
import com.echo.nightvision.data.decodeProcessParameters
import com.echo.nightvision.processing.DemoCases
import com.echo.nightvision.processing.ImageProcessor
import com.echo.nightvision.processing.ImageQualityEvaluator
import com.echo.nightvision.processing.QualityComparison
import com.echo.nightvision.processing.PixelImage
import com.echo.nightvision.processing.ProcessParameters
import com.echo.nightvision.processing.ProcessingMode
import com.echo.nightvision.ui.AppScreen
import com.echo.nightvision.ui.AppThemeChoice
import com.echo.nightvision.ui.ImageViewMode
import com.echo.nightvision.ui.NightVisionApp
import com.echo.nightvision.ui.theme.NightVisionTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NightVisionTheme {
                var screen by remember { mutableStateOf(AppScreen.HOME) }
                var mode by remember { mutableStateOf(ProcessingMode.ENHANCE) }
                var source by remember { mutableStateOf<PixelImage?>(null) }
                var result by remember { mutableStateOf<PixelImage?>(null) }
                var report by remember { mutableStateOf<com.echo.nightvision.processing.ProcessingReport?>(null) }
                var params by remember { mutableStateOf(ProcessParameters()) }
                var busy by remember { mutableStateOf(false) }
                var history by remember { mutableStateOf(HistoryStore.list(this@MainActivity)) }
                var assets by remember { mutableStateOf(ImageLibraryStore.list(this@MainActivity)) }
                var currentAssetPath by remember { mutableStateOf<String?>(null) }
                var libraryStorageBytes by remember { mutableStateOf(ImageLibraryStore.storageBytes(this@MainActivity)) }
                var autoProcessOnImport by remember { mutableStateOf(getSharedPreferences("nightvision_settings", MODE_PRIVATE).getBoolean("autoProcessOnImport", true)) }
                var exportQuality by remember { mutableStateOf(getSharedPreferences("nightvision_settings", MODE_PRIVATE).getInt("exportQuality", 94)) }
                var theme by remember {
                    mutableStateOf(
                        runCatching {
                            AppThemeChoice.valueOf(
                                getSharedPreferences("nightvision_settings", MODE_PRIVATE)
                                    .getString("theme", AppThemeChoice.GREEN.name) ?: AppThemeChoice.GREEN.name
                            )
                        }.getOrDefault(AppThemeChoice.GREEN)
                    )
                }
                var viewMode by remember { mutableStateOf(ImageViewMode.RESULT) }
                var split by remember { mutableStateOf(0.5f) }
                var message by remember { mutableStateOf<String?>(null) }
                var qualityReference by remember { mutableStateOf<PixelImage?>(null) }
                var qualityReferenceName by remember { mutableStateOf<String?>(null) }
                var qualityComparison by remember { mutableStateOf<QualityComparison?>(null) }
                var qualityError by remember { mutableStateOf<String?>(null) }
                var qualityBusy by remember { mutableStateOf(false) }
                var qualityVersion by remember { mutableStateOf(0) }
                var previewJob by remember { mutableStateOf<Job?>(null) }
                var previewVersion by remember { mutableStateOf(0) }
                val scope = rememberCoroutineScope()

                fun clearQualityReference() {
                    qualityVersion += 1
                    qualityReference = null
                    qualityReferenceName = null
                    qualityComparison = null
                    qualityError = null
                    qualityBusy = false
                }

                suspend fun refreshQuality(
                    reference: PixelImage?,
                    original: PixelImage?,
                    processed: PixelImage?
                ) {
                    val version = qualityVersion + 1
                    qualityVersion = version
                    if (reference == null) {
                        qualityComparison = null
                        qualityError = null
                        qualityBusy = false
                        return
                    }
                    if (original == null) {
                        qualityComparison = null
                        qualityError = "请先打开待处理图片。"
                        qualityBusy = false
                        return
                    }
                    if (reference.width != original.width || reference.height != original.height) {
                        qualityComparison = null
                        qualityError = "参考图为 " + reference.width + "×" + reference.height +
                            "，当前图为 " + original.width + "×" + original.height +
                            "。PSNR/SSIM 要求同尺寸且像素对齐；请选取对应的清晰参考图。"
                        qualityBusy = false
                        return
                    }
                    qualityBusy = true
                    qualityError = null
                    try {
                        val comparison = withContext(Dispatchers.Default) {
                            QualityComparison(
                                before = ImageQualityEvaluator.evaluate(reference, original),
                                after = processed?.let { ImageQualityEvaluator.evaluate(reference, it) }
                            )
                        }
                        if (version == qualityVersion) {
                            qualityComparison = comparison
                            qualityError = null
                        }
                    } catch (error: Exception) {
                        if (version == qualityVersion) {
                            qualityComparison = null
                            qualityError = error.message ?: "质量评价计算失败。"
                        }
                    } finally {
                        if (version == qualityVersion) qualityBusy = false
                    }
                }

                fun loadImage(uri: Uri, sourceType: String = "导入图片") {
                    scope.launch {
                        busy = true
                        message = null
                        try {
                            previewJob?.cancel()
                            previewVersion += 1
                            val image = withContext(Dispatchers.IO) { decodeImage(uri) }
                            val asset = withContext(Dispatchers.IO) {
                                ImageLibraryStore.save(this@MainActivity, importedImageName(uri), sourceType, image, uri)
                            }
                            assets = listOf(asset) + assets.filterNot { it.id == asset.id }
                            libraryStorageBytes = withContext(Dispatchers.IO) { ImageLibraryStore.storageBytes(this@MainActivity) }
                            clearQualityReference()
                            currentAssetPath = asset.imagePath
                            source = image
                            params = if (autoProcessOnImport) ProcessParameters() else ProcessParameters(auto = false)
                            if (autoProcessOnImport) {
                                val processed = withContext(Dispatchers.Default) {
                                    ImageProcessor.process(image, mode, ProcessParameters())
                                }
                                result = processed.image
                                report = processed.report
                                viewMode = ImageViewMode.RESULT
                            } else {
                                result = null
                                report = null
                                viewMode = ImageViewMode.ORIGINAL
                            }
                            split = 0.5f
                            screen = AppScreen.EDITOR
                        } catch (error: Exception) {
                            message = error.message ?: "图片读取失败，请换一张图片重试。"
                        } finally {
                            busy = false
                        }
                    }
                }

                fun openLibraryAsset(asset: ImageAsset, targetMode: ProcessingMode) {
                        scope.launch {
                            if (busy) return@launch
                            busy = true
                            previewJob?.cancel()
                            previewVersion += 1
                            try {
                                val image = withContext(Dispatchers.IO) { ImageLibraryStore.load(asset) }
                                if (image != null) {
                                    clearQualityReference()
                                    currentAssetPath = asset.imagePath
                                    source = image
                                    mode = targetMode
                                    params = ProcessParameters()
                                    val processed = withContext(Dispatchers.Default) {
                                        ImageProcessor.process(image, mode, ProcessParameters())
                                    }
                                    result = processed.image
                                    report = processed.report
                                    viewMode = ImageViewMode.RESULT
                                    refreshQuality(null, image, processed.image)
                                    screen = AppScreen.EDITOR
                                    message = null
                                } else {
                                    message = "图片文件已不存在或无法读取。"
                                }
                            } catch (error: Exception) {
                                message = error.message ?: "无法打开图片。"
                            } finally {
                                busy = false
                            }
                        }
                }

                val photoPicker = rememberLauncherForActivityResult(
                    ActivityResultContracts.PickVisualMedia()
                ) { uri -> if (uri != null) loadImage(uri) }

                val referencePicker = rememberLauncherForActivityResult(
                    ActivityResultContracts.PickVisualMedia()
                ) { uri ->
                    if (uri != null) scope.launch {
                        clearQualityReference()
                        try {
                            val reference = withContext(Dispatchers.IO) { decodeImage(uri) }
                            qualityReference = reference
                            qualityReferenceName = importedImageName(uri)
                            refreshQuality(reference, source, result)
                        } catch (error: Exception) {
                            qualityComparison = null
                            qualityError = error.message ?: "参考图读取失败。"
                            qualityBusy = false
                        }
                    }
                }

                LaunchedEffect(Unit) {
                    history = withContext(Dispatchers.IO) { HistoryStore.list(this@MainActivity) }
                    assets = withContext(Dispatchers.IO) { ImageLibraryStore.list(this@MainActivity) }
                    libraryStorageBytes = withContext(Dispatchers.IO) { ImageLibraryStore.storageBytes(this@MainActivity) }
                }

                NightVisionApp(
                    lifecycleOwner = this@MainActivity,
                    screen = screen,
                    mode = mode,
                    source = source,
                    result = result,
                    report = report,
                    parameters = params,
                    busy = busy,
                    history = history,
                    assets = assets,
                    libraryStorageBytes = libraryStorageBytes,
                    autoProcessOnImport = autoProcessOnImport,
                    exportQuality = exportQuality,
                    theme = theme,
                    viewMode = viewMode,
                    split = split,
                    message = message,
                    qualityReferenceName = qualityReferenceName,
                    qualityComparison = qualityComparison,
                    qualityError = qualityError,
                    qualityBusy = qualityBusy,
                    onPickReference = { referencePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    onClearReference = { clearQualityReference() },
                    onTheme = {
                        theme = it
                        getSharedPreferences("nightvision_settings", MODE_PRIVATE)
                            .edit().putString("theme", it.name).apply()
                    },
                    onAutoProcessOnImportChange = {
                        autoProcessOnImport = it
                        getSharedPreferences("nightvision_settings", MODE_PRIVATE)
                            .edit().putBoolean("autoProcessOnImport", it).apply()
                    },
                    onExportQualityChange = {
                        exportQuality = it.coerceIn(85, 100)
                        getSharedPreferences("nightvision_settings", MODE_PRIVATE)
                            .edit().putInt("exportQuality", exportQuality).apply()
                    },
                    onScreen = { screen = it },
                    onMode = {
                        mode = it
                        params = ProcessParameters()
                        val input = source
                        if (input != null) {
                            previewJob?.cancel()
                            previewVersion += 1
                            val version = previewVersion
                            scope.launch {
                                val processed = withContext(Dispatchers.Default) {
                                    ImageProcessor.process(input, it, ProcessParameters())
                                }
                                if (version == previewVersion) {
                                    result = processed.image
                                    report = processed.report
                                    viewMode = ImageViewMode.RESULT
                                    refreshQuality(qualityReference, input, processed.image)
                                }
                            }
                        }
                    },
                    onPick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    onCamera = { screen = AppScreen.CAMERA },
                    onCameraPhoto = { uri -> loadImage(uri, "现场拍摄") },
                    onProcess = {
                        val input = source
                        if (input != null && !busy) {
                            previewJob?.cancel()
                            previewVersion += 1
                            busy = true
                            message = null
                            val requested = params
                            scope.launch {
                                try {
                                    val processed = withContext(Dispatchers.Default) {
                                        ImageProcessor.process(input, mode, requested)
                                    }
                                    result = processed.image
                                    report = processed.report
                                    viewMode = ImageViewMode.RESULT
                                    refreshQuality(qualityReference, input, processed.image)
                                    message = "处理完成。原图保持独立，结果可单独导出或保存记录。"
                                } catch (error: Exception) {
                                    message = error.message ?: "图像处理失败，请重试。"
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                    onParameters = { next ->
                        params = next
                        val input = source
                        if (input != null) {
                            previewVersion += 1
                            val version = previewVersion
                            previewJob?.cancel()
                            busy = true
                            previewJob = scope.launch {
                                try {
                                    delay(90)
                                    val previewInput = withContext(Dispatchers.Default) {
                                        resizeForPreview(input, 720)
                                    }
                                    val previewParameters = if (
                                        mode == ProcessingMode.RESTORE && next.motionDeblurEnabled
                                    ) {
                                        val fullResolutionScale = maxOf(previewInput.width, previewInput.height).toFloat() / maxOf(input.width, input.height)
                                        next.copy(motionLengthPx = next.motionLengthPx * fullResolutionScale)
                                    } else next
                                    val preview = withContext(Dispatchers.Default) {
                                        ImageProcessor.process(previewInput, mode, previewParameters)
                                    }
                                    if (version != previewVersion) return@launch
                                    result = preview.image
                                    report = preview.report
                                    if (viewMode == ImageViewMode.ORIGINAL) viewMode = ImageViewMode.RESULT
                                    delay(280)
                                    val full = withContext(Dispatchers.Default) {
                                        ImageProcessor.process(input, mode, next)
                                    }
                                    if (version == previewVersion) {
                                        result = full.image
                                        report = full.report
                                        refreshQuality(qualityReference, input, full.image)
                                    }
                                } catch (_: kotlinx.coroutines.CancellationException) {
                                    // A newer slider value superseded this preview.
                                } catch (error: Exception) {
                                    if (version == previewVersion) {
                                        message = error.message ?: "实时预览失败。"
                                        if (mode == ProcessingMode.RESTORE) {
                                            result = null
                                            report = null
                                        }
                                    }
                                } finally {
                                    if (version == previewVersion) busy = false
                                }
                            }
                        }
                    },
                    onViewMode = { viewMode = it },
                    onSplit = { split = it },
                    onSaveRecord = {
                        val original = source
                        val processed = result
                        if (original != null && processed != null && !busy) {
                            busy = true
                            scope.launch {
                                try {
                                    val saved = withContext(Dispatchers.IO) {
                                        HistoryStore.save(
                                            this@MainActivity,
                                            "夜景处理 · " + java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date()),
                                            mode.name,
                                            original,
                                            processed,
                                            if (mode == ProcessingMode.RESTORE) {
                                                report?.steps?.joinToString("；") { it.name + "：" + it.detail }
                                                    ?: "已恢复历史复原参数"
                                            } else "本次参数已结构化保存",
                                            encodeProcessParameters(report?.effectiveParameters ?: params),
                                            currentAssetPath
                                        )
                                    }
                                    history = listOf(saved) + history.filterNot { it.id == saved.id }
                                    message = "原图、处理结果与本次参数已保存到处理记录。"
                                } catch (error: Exception) {
                                    message = error.message ?: "保存处理记录失败。"
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                    onSave = {
                        val image = result
                        if (image != null && !busy) {
                            busy = true
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        saveImageToGallery(image, exportQuality)
                                        ImageLibraryStore.save(this@MainActivity, "处理结果 · " + java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date()), "处理结果", image)
                                    }
                                    assets = withContext(Dispatchers.IO) { ImageLibraryStore.list(this@MainActivity) }
                                    libraryStorageBytes = withContext(Dispatchers.IO) { ImageLibraryStore.storageBytes(this@MainActivity) }
                                    message = "已保存到 Pictures/NightVision，并加入应用图片库。"
                                } catch (error: Exception) {
                                    message = error.message ?: "保存失败，请重试。"
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                    onOpenDemo = { kind ->
                        if (!busy) scope.launch {
                            busy = true
                            message = null
                            previewJob?.cancel()
                            previewVersion += 1
                            try {
                                val (demo, processed) = withContext(Dispatchers.Default) {
                                    val sample = DemoCases.create(kind)
                                    sample to ImageProcessor.process(sample.degraded, kind.mode, ProcessParameters())
                                }
                                clearQualityReference()
                                currentAssetPath = null
                                source = demo.degraded
                                mode = kind.mode
                                params = ProcessParameters()
                                result = processed.image
                                report = processed.report
                                qualityReference = demo.reference
                                qualityReferenceName = "内置清晰参考图"
                                viewMode = ImageViewMode.RESULT
                                split = .5f
                                screen = AppScreen.EDITOR
                                refreshQuality(demo.reference, demo.degraded, processed.image)
                            } catch (error: Exception) {
                                message = error.message ?: "测试图片打开失败"
                            } finally {
                                busy = false
                            }
                        }
                    },
                    onOpenAsset = { asset -> openLibraryAsset(asset, ProcessingMode.ENHANCE) },
                    onOpenAssetInMode = { asset, target -> openLibraryAsset(asset, target) },
                    onDeleteAsset = { asset ->
                        scope.launch {
                            withContext(Dispatchers.IO) { ImageLibraryStore.delete(this@MainActivity, asset) }
                            assets = assets.filterNot { it.id == asset.id }
                            libraryStorageBytes = withContext(Dispatchers.IO) { ImageLibraryStore.storageBytes(this@MainActivity) }
                        }
                    },
                    onToggleFavorite = { asset ->
                        scope.launch {
                            withContext(Dispatchers.IO) { ImageLibraryStore.setFavorite(this@MainActivity, asset.id, !asset.favorite) }
                            assets = withContext(Dispatchers.IO) { ImageLibraryStore.list(this@MainActivity) }
                        }
                    },
                    onOpenHistory = { item: HistoryItem ->
                        scope.launch {
                            busy = true
                            try {
                                val pair = withContext(Dispatchers.IO) { HistoryStore.load(item) }
                                if (pair != null) {
                                    clearQualityReference()
                                    currentAssetPath = item.originalPath
                                    source = pair.first
                                    result = pair.second
                                    mode = if (item.mode == ProcessingMode.RESTORE.name) ProcessingMode.RESTORE else ProcessingMode.ENHANCE
                                    report = null
                                    params = decodeProcessParameters(item.parametersJson) ?: ProcessParameters(auto = false)
                                    viewMode = ImageViewMode.RESULT
                                    screen = AppScreen.EDITOR
                                } else {
                                    message = "这条记录的图片文件已不存在。"
                                }
                            } catch (error: Exception) {
                                message = error.message ?: "无法打开这条记录。"
                            } finally {
                                busy = false
                            }
                        }
                    },
                    onDeleteHistory = { item ->
                        scope.launch {
                            withContext(Dispatchers.IO) { HistoryStore.delete(this@MainActivity, item.id) }
                            history = history.filterNot { it.id == item.id }
                        }
                    },
                    onClearHistory = {
                        scope.launch {
                            withContext(Dispatchers.IO) { HistoryStore.clear(this@MainActivity) }
                            history = emptyList()
                        }
                    }
                )
            }
        }
    }

    private fun importedImageName(uri: Uri): String {
        val name = runCatching {
            contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        return name?.substringBeforeLast('.')?.trim()?.take(70)
            ?.takeIf { it.isNotBlank() }
            ?: "夜景_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault())
                .format(java.util.Date())
    }

    private fun resizeForPreview(source: PixelImage, maxDimension: Int): PixelImage {
        val largest = maxOf(source.width, source.height)
        if (largest <= maxDimension) return source
        val scale = maxDimension.toFloat() / largest
        val width = (source.width * scale).toInt().coerceAtLeast(1)
        val height = (source.height * scale).toInt().coerceAtLeast(1)
        val original = Bitmap.createBitmap(source.pixels, source.width, source.height, Bitmap.Config.ARGB_8888)
        val resized = Bitmap.createScaledBitmap(original, width, height, true)
        return try {
            val pixels = IntArray(width * height)
            resized.getPixels(pixels, 0, width, 0, 0, width, height)
            PixelImage(width, height, pixels)
        } finally {
            if (resized !== original) resized.recycle()
            original.recycle()
        }
    }

    private fun decodeImage(uri: Uri): PixelImage {
        val imageSource = ImageDecoder.createSource(contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(imageSource) { decoder, info, _ ->
            var sample = 1
            val maxDimension = maxOf(info.size.width, info.size.height)
            while (maxDimension / sample > 1800) sample *= 2
            decoder.setTargetSampleSize(sample)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val image = PixelImage(bitmap.width, bitmap.height, pixels)
        bitmap.recycle()
        return image
    }

    private fun saveImageToGallery(image: PixelImage, quality: Int) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "NightVision_" + System.currentTimeMillis() + ".jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/NightVision")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("系统相册不可用，无法创建图片。")
        try {
            val bitmap = Bitmap.createBitmap(image.pixels, image.width, image.height, Bitmap.Config.ARGB_8888)
            contentResolver.openOutputStream(uri, "w").use { stream ->
                check(stream != null && bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(85, 100), stream)) { "图片写入失败。" }
            }
            bitmap.recycle()
            contentResolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
                null,
                null
            )
        } catch (error: Exception) {
            contentResolver.delete(uri, null, null)
            throw error
        }
    }
}

