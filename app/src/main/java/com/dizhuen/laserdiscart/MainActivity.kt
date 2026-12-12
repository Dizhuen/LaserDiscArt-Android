package com.dizhuen.laserdiscart

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

private val BgDark = Color(0xFF14161B)
private val CardDark = Color(0xFF1E222B)
private val BorderDark = Color(0xFF2E3442)
private val AccentBlue = Color(0xFF4BA3FF)
private val AccentGreen = Color(0xFF6BE09B)
private val TextPrimary = Color(0xFFE8ECF4)
private val TextMuted = Color(0xFF98A2B3)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = BgDark,
                    surface = CardDark,
                    primary = AccentBlue,
                    onBackground = TextPrimary,
                    onSurface = TextPrimary
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = BgDark) {
                    LaserDiscArtScreen()
                }
            }
        }
    }
}

private fun decodePhotoFromUri(context: Context, uri: Uri): SourcePhoto? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    val maxDim = maxOf(opts.outWidth, opts.outHeight)
    var sample = 1
    while (maxDim / sample > 2048) sample *= 2
    val decOpts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decOpts) } ?: return null
    val w = bmp.width
    val h = bmp.height
    val pixels = IntArray(w * h)
    bmp.getPixels(pixels, 0, w, 0, 0, w, h)
    bmp.recycle()
    return SourcePhoto(w, h, pixels)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LaserDiscArtScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val presets = remember { builtinPresets() }

    var selectedPresetIdx by remember { mutableIntStateOf(0) }
    var settings by remember { mutableStateOf(RenderSettings.fromPreset(presets[0])) }
    var layers by remember { mutableStateOf<List<ImageLayer>>(emptyList()) }
    var selectedLayerIdx by remember { mutableStateOf<Int?>(null) }
    var nextLayerId by remember { mutableLongStateOf(1L) }
    var previewMode by remember { mutableStateOf(PreviewMode.RealisticSurface) }
    var activeTab by remember { mutableIntStateOf(0) }

    var splitOption by remember { mutableStateOf(SplitChunkOption.Mb512) }
    var sequentialOneByOne by remember { mutableStateOf(true) }
    var selectedPartNum by remember { mutableIntStateOf(1) }
    var outputFolderUri by remember { mutableStateOf<Uri?>(null) }
    var generatedPartShas by remember { mutableStateOf<Map<Int, String>>(emptyMap()) }

    var isExporting by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableFloatStateOf(0f) }
    var statusText by remember { mutableStateOf("Добавьте фото или выберите «Калибровочная мишень»") }
    val cancelFlag = remember { AtomicBoolean(false) }
    var exportJob by remember { mutableStateOf<Job?>(null) }

    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var cachedLut by remember { mutableStateOf<DiscMaskLut?>(null) }
    val currentPreset = presets[selectedPresetIdx]
    val splitPlan = remember(currentPreset.mediaType, settings, splitOption) {
        computeSplitPlan(currentPreset.mediaType, settings, splitOption)
    }
    LaunchedEffect(splitPlan.totalParts) {
        if (selectedPartNum > splitPlan.totalParts) selectedPartNum = splitPlan.totalParts
        if (selectedPartNum < 1) selectedPartNum = 1
    }

    LaunchedEffect(layers, settings, previewMode, selectedPresetIdx) {
        delay(120)
        val bmp = withContext(Dispatchers.Default) {
            val size = 480
            val media = presets[selectedPresetIdx].mediaType
            val lut = cachedLut?.takeIf { it.matches(size, media, settings) }
                ?: DiscMaskLut.build(size, media, settings).also { cachedLut = it }
            val grid = buildToneGrid(layers, size, media, settings, highQuality = true)
            val argb = lut.renderArgb(grid, previewMode)
            Bitmap.createBitmap(argb, size, size, Bitmap.Config.ARGB_8888)
        }
        previewBitmap = bmp
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val loaded = withContext(Dispatchers.IO) {
                    uris.mapNotNull { u ->
                        val photo = decodePhotoFromUri(context, u) ?: return@mapNotNull null
                        val name = DocumentFile.fromSingleUri(context, u)?.name ?: "Фото"
                        name to photo
                    }
                }
                if (loaded.isNotEmpty()) {
                    var id = nextLayerId
                    val newLayers = loaded.map { (name, photo) -> ImageLayer(id++, name, photo) }
                    nextLayerId = id
                    layers = layers + newLayers
                    selectedLayerIdx = layers.lastIndex
                    settings = settings.copy(calibrationMode = false)
                    statusText = "Добавлено изображений: ${loaded.size}. Всего слоёв: ${layers.size}."
                }
            }
        }
    }

    val cfgPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            val updated = text?.let { settings.applyCalibrationCfg(it) }
            if (updated != null) {
                settings = updated
                statusText = "Калибровка ПК импортирована: r_in=${"%.4f".format(updated.innerRadiusMm)} мм, r_out=${"%.4f".format(updated.outerRadiusMm)} мм"
            } else {
                statusText = "Не удалось прочитать файл калибровки .cfg"
            }
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {}
            outputFolderUri = uri
            statusText = "Папка сохранения выбрана. Готово к генерации частей."
        }
    }

    fun launchGeneration(partsToGenerate: List<Int>) {
        val folderUri = outputFolderUri
        if (folderUri == null) {
            statusText = "Сначала выберите папку сохранения на телефоне."
            return
        }
        if (layers.isEmpty() && !settings.calibrationMode) {
            statusText = "Добавьте фото или включите калибровочную мишень."
            return
        }
        val media = currentPreset.mediaType
        val plan = splitPlan
        val snapSettings = settings
        val snapLayers = layers
        cancelFlag.set(false)
        isExporting = true
        exportProgress = 0f

        exportJob = scope.launch {
            try {
                val tree = DocumentFile.fromTreeUri(context, folderUri)
                    ?: throw RuntimeException("Нет доступа к выбранной папке.")
                statusText = "Рендеринг сетки ${snapSettings.exportResolution}×${snapSettings.exportResolution} (21 эффект)..."
                val toneGrid = withContext(Dispatchers.Default) {
                    buildToneGrid(snapLayers, snapSettings.exportResolution, media, snapSettings, highQuality = true)
                }

                val shas = generatedPartShas.toMutableMap()
                val pNum = AtomicLong(0L)
                val pDen = AtomicLong(1L)

                val ticker = launch {
                    while (isExporting) {
                        val d = pDen.get().coerceAtLeast(1L)
                        exportProgress = (pNum.get().toFloat() / d.toFloat()).coerceIn(0f, 1f)
                        delay(150)
                    }
                }

                withContext(Dispatchers.IO) {
                    for (partNum in partsToGenerate) {
                        if (cancelFlag.get()) throw RuntimeException("Отменено пользователем.")
                        val fname = plan.partFileName(partNum)
                        withContext(Dispatchers.Main) {
                            statusText = "Генерация части $partNum из ${plan.totalParts}: $fname..."
                        }
                        tree.findFile(fname)?.delete()
                        val doc = tree.createFile("application/octet-stream", fname)
                            ?: throw RuntimeException("Не удалось создать файл $fname")
                        val sha = context.contentResolver.openOutputStream(doc.uri)?.use { os ->
                            generatePartToStream(
                                partIndex1Based = partNum,
                                plan = plan,
                                toneGrid = toneGrid,
                                gridSize = snapSettings.exportResolution,
                                mediaType = media,
                                settings = snapSettings,
                                outputStream = os,
                                progressNum = pNum,
                                progressDen = pDen,
                                cancelFlag = cancelFlag
                            )
                        } ?: throw RuntimeException("Не удалось открыть поток записи для $fname")
                        shas[partNum] = sha

                        if (plan.totalParts > 1) {
                            val mName = plan.baseFileName.substringBeforeLast('.') + ".ldajoin"
                            tree.findFile(mName)?.delete()
                            val mDoc = tree.createFile("text/plain", mName)
                            if (mDoc != null) {
                                context.contentResolver.openOutputStream(mDoc.uri)?.use { mos ->
                                    mos.write(buildJoinManifestText(plan, shas).toByteArray(Charsets.UTF_8))
                                }
                            }
                        }
                    }
                }
                ticker.cancel()
                generatedPartShas = shas
                val lastPart = partsToGenerate.last()
                if (sequentialOneByOne && lastPart < plan.totalParts) {
                    selectedPartNum = lastPart + 1
                    statusText = "Готово! Часть $lastPart/${plan.totalParts} сохранена (+ .ldajoin). Перенесите на ПК и нажмите «Часть ${lastPart + 1}»."
                } else {
                    statusText = "Готово! Сохранено частей: ${shas.size}/${plan.totalParts}. Объедините через .ldajoin в ПК-версии LaserDiscArt."
                }
            } catch (e: Exception) {
                statusText = "Ошибка: ${e.message}"
            } finally {
                isExporting = false
                exportProgress = 0f
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(BgDark).statusBarsPadding().navigationBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().background(CardDark).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("LaserDiscArt v4.1 Android", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("1:1 математика ПК • 21 эффект • Поочерёдный экспорт", color = TextMuted, fontSize = 11.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = {
                        previewMode = if (previewMode == PreviewMode.RealisticSurface) PreviewMode.BinaryMask else PreviewMode.RealisticSurface
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    Text(if (previewMode == PreviewMode.RealisticSurface) "Диск" else "Маска", fontSize = 11.sp)
                }
                Button(
                    onClick = { photoPicker.launch(arrayOf("image/*")) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    Text("+ Фото", fontSize = 11.sp)
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp)
                .background(Color(0xFF0E1014))
                .pointerInput(selectedLayerIdx, settings.calibrationMode) {
                    detectTransformGestures { _, pan, zoom, rotation ->
                        val idx = selectedLayerIdx ?: return@detectTransformGestures
                        if (settings.calibrationMode || idx !in layers.indices) return@detectTransformGestures
                        val cur = layers[idx]
                        val updated = cur.copy(
                            scale = (cur.scale * zoom).coerceIn(0.15f, 3.5f),
                            offsetX = (cur.offsetX + pan.x / 200f).coerceIn(-1.8f, 1.8f),
                            offsetY = (cur.offsetY + pan.y / 200f).coerceIn(-1.8f, 1.8f),
                            rotationDeg = ((cur.rotationDeg + rotation + 180f) % 360f) - 180f
                        )
                        layers = layers.toMutableList().also { it[idx] = updated }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            previewBitmap?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Предпросмотр диска",
                    modifier = Modifier.size(238.dp),
                    contentScale = ContentScale.Fit
                )
            }
        }

        Column(modifier = Modifier.fillMaxWidth().background(CardDark).padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(statusText, color = AccentGreen, fontSize = 11.sp, maxLines = 2)
            if (isExporting) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(progress = { exportProgress }, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { cancelFlag.set(true) }, contentPadding = PaddingValues(4.dp)) {
                        Text("Отмена", color = Color(0xFFFF6B6B), fontSize = 11.sp)
                    }
                }
            }
        }

        TabRow(selectedTabIndex = activeTab, containerColor = CardDark, contentColor = AccentBlue) {
            listOf("Диск", "Слои", "21 Эффект", "Экспорт").forEachIndexed { idx, title ->
                Tab(
                    selected = activeTab == idx,
                    onClick = { activeTab = idx },
                    text = { Text(title, fontSize = 12.sp, maxLines = 1) }
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (activeTab) {
                0 -> {
                    Text("Пресет носителя", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    presets.forEachIndexed { idx, p ->
                        val sel = idx == selectedPresetIdx
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (sel) Color(0xFF263348) else CardDark, RoundedCornerShape(6.dp))
                                .border(1.dp, if (sel) AccentBlue else BorderDark, RoundedCornerShape(6.dp))
                                .clickable {
                                    selectedPresetIdx = idx
                                    settings = settings.applyPreset(p)
                                }
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(p.name, color = TextPrimary, fontSize = 12.sp)
                        }
                    }
                    val geo = remember(currentPreset.mediaType, settings) { SpiralGeometry(currentPreset.mediaType, settings) }
                    Text(
                        "Шаг: ${"%.5f".format(geo.avgPitchUm())} мкм • Витков: ~${"%.0f".format(geo.estimatedTurns())} • Длина: ${"%.2f".format(geo.totalLengthMm / 1e6)} км",
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = settings.calibrationMode, onCheckedChange = { settings = settings.copy(calibrationMode = it) })
                        Text("Калибровочная мишень 4/12/36/60", color = TextPrimary, fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { cfgPicker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Импортировать laserdiscart_calibration.cfg с ПК", fontSize = 12.sp)
                    }
                }

                1 -> {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Слои (${layers.size})", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(onClick = { photoPicker.launch(arrayOf("image/*")) }) { Text("+ Добавить фото", fontSize = 12.sp) }
                            if (layers.isNotEmpty()) {
                                OutlinedButton(onClick = { layers = emptyList(); selectedLayerIdx = null }) { Text("Очистить", fontSize = 12.sp) }
                            }
                        }
                    }
                    layers.forEachIndexed { idx, layer ->
                        val sel = selectedLayerIdx == idx
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (sel) Color(0xFF263348) else CardDark, RoundedCornerShape(6.dp))
                                .clickable { selectedLayerIdx = idx }
                                .padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = layer.visible, onCheckedChange = { v ->
                                    layers = layers.toMutableList().also { it[idx] = layer.copy(visible = v) }
                                })
                                Text(layer.name.take(22), color = TextPrimary, fontSize = 12.sp)
                            }
                            TextButton(onClick = {
                                layers = layers.toMutableList().also { it.removeAt(idx) }
                                selectedLayerIdx = layers.lastIndex.takeIf { it >= 0 }
                            }) { Text("Удалить", color = Color(0xFFFF7A7A), fontSize = 11.sp) }
                        }
                    }
                    selectedLayerIdx?.let { idx ->
                        layers.getOrNull(idx)?.let { layer ->
                            EffectSlider("Масштаб", layer.scale, 0.15f..3.5f) { v -> layers = layers.toMutableList().also { it[idx] = layer.copy(scale = v) } }
                            EffectSlider("Поворот (°)", layer.rotationDeg, -180f..180f) { v -> layers = layers.toMutableList().also { it[idx] = layer.copy(rotationDeg = v) } }
                            EffectSlider("Прозрачность", layer.opacity, 0.05f..1f) { v -> layers = layers.toMutableList().also { it[idx] = layer.copy(opacity = v) } }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = layer.mirrorHorizontal, onCheckedChange = { v -> layers = layers.toMutableList().also { it[idx] = layer.copy(mirrorHorizontal = v) } })
                                    Text("Отразить", color = TextPrimary, fontSize = 12.sp)
                                }
                                OutlinedButton(onClick = {
                                    layers = layers.toMutableList().also { it[idx] = layer.copy(scale = 1f, offsetX = 0f, offsetY = 0f, rotationDeg = 0f, mirrorHorizontal = false, opacity = 1f) }
                                }) { Text("Сбросить слой", fontSize = 11.sp) }
                            }
                        }
                    }
                }

                2 -> {
                    Text("Быстрые пресеты качества", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = { settings = settings.copy(effects = ImageEffects.presetDvdPhotoMaster(), dithering = DitheringMode.Atkinson) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text("DVD+RW", fontSize = 11.sp) }
                        Button(onClick = { settings = settings.copy(effects = ImageEffects.presetAnimeOutline(), dithering = DitheringMode.Atkinson) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text("Аутлайн", fontSize = 11.sp) }
                        Button(onClick = { settings = settings.copy(effects = ImageEffects.presetEngravingSketch(), dithering = DitheringMode.Threshold) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text("Гравюра", fontSize = 11.sp) }
                        OutlinedButton(onClick = { settings = settings.copy(effects = ImageEffects()) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text("Сброс", fontSize = 11.sp) }
                    }

                    Text("Дизеринг (10 алгоритмов)", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    var ditherMenuOpen by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton(onClick = { ditherMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(settings.dithering.label, fontSize = 12.sp)
                        }
                        DropdownMenu(expanded = ditherMenuOpen, onDismissRequest = { ditherMenuOpen = false }) {
                            DitheringMode.entries.forEach { mode ->
                                DropdownMenuItem(text = { Text(mode.label, fontSize = 12.sp) }, onClick = {
                                    settings = settings.copy(dithering = mode)
                                    ditherMenuOpen = false
                                })
                            }
                        }
                    }

                    EffectSlider("Яркость", settings.brightness, -80f..80f) { settings = settings.copy(brightness = it) }
                    EffectSlider("Контраст", settings.contrast, -80f..80f) { settings = settings.copy(contrast = it) }
                    EffectSlider("Гамма", settings.gamma, 0.3f..2.5f) { settings = settings.copy(gamma = it) }
                    EffectCheckbox("Инвертировать цвета", settings.invert) { settings = settings.copy(invert = it) }

                    val fx = settings.effects
                    SectionTitle("Оптический мастеринг (6)")
                    EffectCheckbox("1. Авто-уровни (1%–99%)", fx.autoLevels) { settings = settings.copy(effects = fx.copy(autoLevels = it)) }
                    EffectSlider("2. Лок. контраст CLAHE", fx.claheStrength, 0f..1f) { settings = settings.copy(effects = fx.copy(claheStrength = it)) }
                    EffectSlider("3. Резкость (Unsharp)", fx.unsharpAmount, 0f..2.5f) { settings = settings.copy(effects = fx.copy(unsharpAmount = it)) }
                    EffectSlider("4. Чёткость (Clarity)", fx.clarityAmount, -1f..1.5f) { settings = settings.copy(effects = fx.copy(clarityAmount = it)) }
                    EffectSlider("5. Компенс. дифракции", fx.dotGainComp, -0.4f..0.5f) { settings = settings.copy(effects = fx.copy(dotGainComp = it)) }
                    EffectSlider("6. S-кривая тона", fx.sCurveStrength, 0f..1f) { settings = settings.copy(effects = fx.copy(sCurveStrength = it)) }

                    SectionTitle("Аутлайны и контуры (4)")
                    EffectSlider("7. Аутлайн силуэта (px)", fx.silhouetteOutlinePx, 0f..12f) { settings = settings.copy(effects = fx.copy(silhouetteOutlinePx = it)) }
                    if (fx.silhouetteOutlinePx > 0.2f) {
                        EffectCheckbox("Светлый аутлайн силуэта", fx.silhouetteOutlineLight) { settings = settings.copy(effects = fx.copy(silhouetteOutlineLight = it)) }
                    }
                    EffectSlider("8. Аутлайн деталей (Scharr)", fx.detailOutlineStrength, 0f..1.5f) { settings = settings.copy(effects = fx.copy(detailOutlineStrength = it)) }
                    if (fx.detailOutlineStrength > 0.01f) {
                        EffectSlider("Порог деталей", fx.detailOutlineThreshold, 0.02f..0.45f) { settings = settings.copy(effects = fx.copy(detailOutlineThreshold = it)) }
                        EffectCheckbox("Только контуры деталей", fx.detailOutlineOnly) { settings = settings.copy(effects = fx.copy(detailOutlineOnly = it)) }
                    }
                    EffectSlider("9. Контур DoG (тушь)", fx.dogInkStrength, 0f..1f) { settings = settings.copy(effects = fx.copy(dogInkStrength = it)) }
                    EffectSlider("10. Неоновое свечение", fx.edgeGlowStrength, 0f..1f) { settings = settings.copy(effects = fx.copy(edgeGlowStrength = it)) }

                    SectionTitle("Сглаживание и шумоподавление (3)")
                    EffectSlider("11. Билатеральное (края)", fx.bilateralSmooth, 0f..1f) { settings = settings.copy(effects = fx.copy(bilateralSmooth = it)) }
                    EffectSlider("12. Гауссово сглаживание", fx.gaussianBlur, 0f..6f) { settings = settings.copy(effects = fx.copy(gaussianBlur = it)) }
                    EffectCheckbox("13. Медианный фильтр 3×3", fx.medianDenoise) { settings = settings.copy(effects = fx.copy(medianDenoise = it)) }

                    SectionTitle("Художественные и растровые (8)")
                    EffectSlider("14. Постеризация (0=выкл)", fx.posterizeLevels.toFloat(), 0f..8f) { settings = settings.copy(effects = fx.copy(posterizeLevels = it.roundToInt())) }
                    EffectSlider("15. Тиснение / 3D-рельеф", fx.embossStrength, 0f..1f) { settings = settings.copy(effects = fx.copy(embossStrength = it)) }
                    EffectSlider("16. Гравюрная штриховка", fx.engravingStrength, 0f..1f) { settings = settings.copy(effects = fx.copy(engravingStrength = it)) }
                    EffectSlider("17. Кольцевой растр диска", fx.concentricHalftone, 0f..1f) { settings = settings.copy(effects = fx.copy(concentricHalftone = it)) }
                    EffectSlider("18. Поп-арт точки", fx.popArtDots, 0f..1f) { settings = settings.copy(effects = fx.copy(popArtDots = it)) }
                    EffectSlider("19. Соляризация (0=выкл)", fx.solarizeThreshold, 0f..0.95f) { settings = settings.copy(effects = fx.copy(solarizeThreshold = it)) }
                    EffectSlider("20. Виньетка кольца", fx.ringVignette, -1f..1f) { settings = settings.copy(effects = fx.copy(ringVignette = it)) }
                    EffectSlider("21. Морфология линий", fx.morphologyDelta.toFloat(), -2f..2f) { settings = settings.copy(effects = fx.copy(morphologyDelta = it.roundToInt())) }
                }

                3 -> {
                    EffectSlider("Охват диска (%)", settings.coveragePercent, 15f..100f) { settings = settings.copy(coveragePercent = it) }
                    SectionTitle("Разрешение сетки")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        FilterChip(selected = settings.exportResolution == 2048, onClick = { settings = settings.copy(exportResolution = 2048) }, label = { Text("2048×2048 (быстрее)", fontSize = 11.sp) })
                        FilterChip(selected = settings.exportResolution == 4096, onClick = { settings = settings.copy(exportResolution = 4096) }, label = { Text("4096×4096 Ultra-HD", fontSize = 11.sp) })
                    }

                    if (currentPreset.mediaType.isDvd()) {
                        SectionTitle("DVD DSV (читаемость)")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            DvdDsvMode.entries.forEach { m ->
                                FilterChip(selected = settings.dvdDsvMode == m, onClick = { settings = settings.copy(dvdDsvMode = m) }, label = { Text(m.name, fontSize = 11.sp) })
                            }
                        }
                        EffectCheckbox("Заголовок ISO9660", settings.includeIso9660) { settings = settings.copy(includeIso9660 = it) }
                    } else {
                        EffectCheckbox("Прекомпенсация CIRC (ECMA-130)", settings.useCircPrecomp) { settings = settings.copy(useCircPrecomp = it) }
                    }

                    SectionTitle("Разбиение на части и поочерёдная генерация")
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                        SplitChunkOption.entries.forEach { opt ->
                            FilterChip(
                                selected = splitOption == opt,
                                onClick = { splitOption = opt; generatedPartShas = emptyMap() },
                                label = { Text(opt.label.take(7), fontSize = 10.sp) }
                            )
                        }
                    }
                    Text(
                        "Итого: ${splitPlan.totalParts} ч. • ~${"%.0f".format((splitPlan.totalSectors.toDouble() * splitPlan.sectorSize) / 1_048_576.0)} МБ (${splitPlan.baseFileName})",
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                    EffectCheckbox("Поочерёдно (генерировать по 1 части для экономии памяти)", sequentialOneByOne) { sequentialOneByOne = it }

                    if (sequentialOneByOne && splitPlan.totalParts > 1) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = { if (selectedPartNum > 1) selectedPartNum-- }, enabled = !isExporting && selectedPartNum > 1) { Text("◀") }
                            Text("Часть $selectedPartNum из ${splitPlan.totalParts}" + if (generatedPartShas.containsKey(selectedPartNum)) " (готово)" else "", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            OutlinedButton(onClick = { if (selectedPartNum < splitPlan.totalParts) selectedPartNum++ }, enabled = !isExporting && selectedPartNum < splitPlan.totalParts) { Text("▶") }
                        }
                    }

                    OutlinedButton(onClick = { folderPicker.launch(null) }, modifier = Modifier.fillMaxWidth(), enabled = !isExporting) {
                        Text(if (outputFolderUri == null) "1. Выбрать папку сохранения на телефоне..." else "Папка выбрана (нажмите, чтобы сменить)", fontSize = 12.sp)
                    }

                    Button(
                        onClick = {
                            val parts = if (sequentialOneByOne) listOf(selectedPartNum) else (1..splitPlan.totalParts).toList()
                            launchGeneration(parts)
                        },
                        enabled = !isExporting && outputFolderUri != null,
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        val btnText = if (sequentialOneByOne && splitPlan.totalParts > 1) {
                            "2. Сгенерировать часть $selectedPartNum из ${splitPlan.totalParts}"
                        } else {
                            "2. Сгенерировать все части (${splitPlan.totalParts}) + .ldajoin"
                        }
                        Text(btnText, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = AccentBlue, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun EffectCheckbox(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(label, color = TextPrimary, fontSize = 12.sp)
    }
}

@Composable
private fun EffectSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onValueChange: (Float) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = TextPrimary, fontSize = 12.sp)
            Text("%.2f".format(value), color = TextMuted, fontSize = 11.sp)
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onValueChange, valueRange = range)
    }
}
