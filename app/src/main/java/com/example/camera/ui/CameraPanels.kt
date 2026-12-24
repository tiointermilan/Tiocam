package com.example.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.camera.model.ActiveDrawer
import com.example.camera.model.AiPowerMode
import com.example.camera.model.ColorScienceProfile
import com.example.camera.model.ImagePipelineSettings
import com.example.camera.model.LutPreset
import com.example.camera.model.PortraitSettings
import com.example.camera.model.ProSettings
import com.example.camera.model.VideoResolution
import com.example.camera.model.VideoSettings
import com.example.camera.processing.PhotoPostProcessor
import com.example.ui.theme.FocusEmerald
import com.example.ui.theme.LeicaAmber
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianElevated
import com.example.ui.theme.ObsidianStroke
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.OpticalCyan
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TextTertiary
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

@Composable
fun CameraDrawerHost(
    uiState: CameraUiState,
    onSelectLut: (LutPreset?) -> Unit,
    onLutIntensityChange: (Float) -> Unit,
    onImportCubeClick: () -> Unit,
    onUpdatePro: ((ProSettings) -> ProSettings) -> Unit,
    onToggleRawDng: () -> Unit,
    onUpdatePortrait: ((PortraitSettings) -> PortraitSettings) -> Unit,
    onToggleRackFocus: () -> Unit,
    onUpdateVideo: ((VideoSettings) -> VideoSettings) -> Unit,
    onUpdatePipeline: (Boolean, (ImagePipelineSettings) -> ImagePipelineSettings) -> Unit,
    onSelectColorProfile: (ColorScienceProfile) -> Unit,
    onSetAiPowerMode: (AiPowerMode) -> Unit,
    onSetAutoLowPower: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    if (uiState.activeDrawer == ActiveDrawer.NONE) return

    Box(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 600.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(ObsidianSurface.copy(alpha = 0.92f))
            .border(1.dp, ObsidianStroke, RoundedCornerShape(20.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        when (uiState.activeDrawer) {
            ActiveDrawer.LUT -> LutStudioPanel(
                luts = uiState.availableLuts,
                selectedLut = uiState.selectedLut,
                intensity = uiState.lutIntensity,
                onSelectLut = onSelectLut,
                onIntensityChange = onLutIntensityChange,
                onImportCubeClick = onImportCubeClick
            )
            ActiveDrawer.PRO -> ProManualPanel(
                pro = uiState.proSettings,
                uiState = uiState,
                onUpdatePro = onUpdatePro,
                onToggleRawDng = onToggleRawDng
            )
            ActiveDrawer.PORTRAIT -> PortraitOpticPanel(
                portrait = uiState.portraitSettings,
                onUpdatePortrait = onUpdatePortrait,
                onToggleRackFocus = onToggleRackFocus
            )
            ActiveDrawer.VIDEO -> VideoConfigPanel(
                video = uiState.videoSettings,
                uiState = uiState,
                onUpdateVideo = onUpdateVideo
            )
            ActiveDrawer.PIPELINE -> PipelineAndAiPanel(
                pipeline = uiState.pipelineSettings,
                aiPowerMode = uiState.aiPowerMode,
                autoUnder20 = uiState.autoLowPowerUnder20,
                batteryPercent = uiState.batteryPercent,
                batteryTempC = uiState.batteryTempC,
                isThermalGuard = uiState.isThermalGuardActive,
                onUpdatePipeline = onUpdatePipeline,
                onSelectColorProfile = onSelectColorProfile,
                onSetAiPowerMode = onSetAiPowerMode,
                onSetAutoLowPower = onSetAutoLowPower
            )
            ActiveDrawer.NONE -> Unit
        }
    }
}

@Composable
private fun LutStudioPanel(
    luts: List<LutPreset>,
    selectedLut: LutPreset?,
    intensity: Float,
    onSelectLut: (LutPreset?) -> Unit,
    onIntensityChange: (Float) -> Unit,
    onImportCubeClick: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Studio LUT 3D (.cube)",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary
                )
                Text(
                    text = selectedLut?.let { "${it.name} · Grid ${it.gridSize} titik" } ?: "Asli (Tanpa LUT)",
                    style = MaterialTheme.typography.labelMedium,
                    color = OpticalCyan
                )
            }
            Row(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ObsidianCard)
                    .border(1.dp, OpticalCyan.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    .clickable(onClick = onImportCubeClick)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("import_cube_lut_button"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.FileUpload,
                    contentDescription = "Impor file .cube",
                    tint = OpticalCyan,
                    modifier = Modifier.height(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Impor .cube",
                    style = MaterialTheme.typography.labelLarge,
                    color = OpticalCyan
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SelectableChip(
                text = "Asli",
                selected = selectedLut == null,
                accentColor = OpticalCyan,
                onClick = { onSelectLut(null) }
            )
            luts.forEach { lut ->
                SelectableChip(
                    text = lut.name,
                    selected = selectedLut?.id == lut.id,
                    accentColor = OpticalCyan,
                    onClick = { onSelectLut(lut) }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Intensitas ${(intensity * 100).roundToInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = TextPrimary,
                modifier = Modifier.width(104.dp)
            )
            Slider(
                value = intensity,
                onValueChange = onIntensityChange,
                valueRange = 0f..1f,
                modifier = Modifier
                    .weight(1f)
                    .testTag("lut_intensity_slider"),
                colors = SliderDefaults.colors(
                    thumbColor = OpticalCyan,
                    activeTrackColor = OpticalCyan,
                    inactiveTrackColor = ObsidianStroke
                )
            )
        }
    }
}

private enum class ProTab(val label: String) {
    ISO("ISO"),
    SHUTTER("S"),
    MF("MF"),
    WB("WB"),
    EV("EV")
}

@Composable
private fun ProManualPanel(
    pro: ProSettings,
    uiState: CameraUiState,
    onUpdatePro: ((ProSettings) -> ProSettings) -> Unit,
    onToggleRawDng: () -> Unit
) {
    val report = uiState.capabilityReport
    var activeTab by remember { mutableStateOf(ProTab.ISO) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Mode Pro (Camera2 Manual)",
                    style = MaterialTheme.typography.titleSmall,
                    color = OpticalCyan
                )
                Text(
                    text = "ISO ${if (pro.isoAuto) "AUTO" else pro.iso} · ${if (pro.shutterAuto) "AUTO" else PhotoPostProcessor.formatShutter(pro.shutterNs)} · ${if (pro.wbAuto) "AWB" else "${pro.wbKelvin}K"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
            }
            SelectableChip(
                text = if (report.supportsRawDng) {
                    if (pro.rawDngEnabled) "RAW+JPEG" else "JPEG"
                } else {
                    "DNG N/A"
                },
                selected = pro.rawDngEnabled && report.supportsRawDng,
                enabled = report.supportsRawDng,
                accentColor = LeicaAmber,
                onClick = onToggleRawDng
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ProTab.entries.forEach { tab ->
                SelectableChip(
                    text = tab.label,
                    selected = activeTab == tab,
                    accentColor = LeicaAmber,
                    modifier = Modifier.weight(1f),
                    onClick = { activeTab = tab }
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        when (activeTab) {
            ProTab.ISO -> {
                val minIso = report.isoMin.toFloat()
                val maxIso = report.isoMax.toFloat().coerceAtLeast(minIso + 100f)
                ProSliderRow(
                    label = if (pro.isoAuto) "ISO AUTO" else "ISO ${pro.iso}",
                    isAuto = pro.isoAuto,
                    onToggleAuto = { onUpdatePro { it.copy(isoAuto = !it.isoAuto) } },
                    value = pro.iso.toFloat().coerceIn(minIso, maxIso),
                    range = minIso..maxIso,
                    onValueChange = { v ->
                        val stepped = ((v / 50f).roundToInt() * 50).coerceIn(report.isoMin, report.isoMax)
                        onUpdatePro { it.copy(isoAuto = false, iso = stepped) }
                    }
                )
            }
            ProTab.SHUTTER -> {
                // Logarithmic mapping for smooth shutter slider (1/4000s .. 1s)
                val minLog = ln(report.shutterMinNs.toDouble().coerceAtLeast(100_000.0)).toFloat()
                val maxLog = ln(report.shutterMaxNs.toDouble().coerceAtMost(1_000_000_000.0)).toFloat()
                val curLog = ln(pro.shutterNs.toDouble().coerceIn(100_000.0, 1_000_000_000.0)).toFloat()
                    .coerceIn(minLog, maxLog)
                ProSliderRow(
                    label = if (pro.shutterAuto) "S AUTO" else PhotoPostProcessor.formatShutter(pro.shutterNs),
                    isAuto = pro.shutterAuto,
                    onToggleAuto = { onUpdatePro { it.copy(shutterAuto = !it.shutterAuto) } },
                    value = curLog,
                    range = minLog..maxLog,
                    onValueChange = { v ->
                        val ns = Math.E.pow(v.toDouble()).toLong().coerceIn(report.shutterMinNs, report.shutterMaxNs)
                        onUpdatePro { it.copy(shutterAuto = false, shutterNs = ns) }
                    }
                )
            }
            ProTab.MF -> {
                val maxDiopter = report.minFocusDistance.coerceAtLeast(1f)
                ProSliderRow(
                    label = if (pro.mfAuto) "AF AUTO" else String.format(Locale.US, "MF %.1fd", pro.focusDistance),
                    isAuto = pro.mfAuto,
                    enabled = report.supportsManualFocus,
                    onToggleAuto = { onUpdatePro { it.copy(mfAuto = !it.mfAuto) } },
                    value = pro.focusDistance.coerceIn(0f, maxDiopter),
                    range = 0f..maxDiopter,
                    onValueChange = { v ->
                        onUpdatePro { it.copy(mfAuto = false, focusDistance = v) }
                    }
                )
            }
            ProTab.WB -> {
                ProSliderRow(
                    label = if (pro.wbAuto) "AWB" else "${pro.wbKelvin}K",
                    isAuto = pro.wbAuto,
                    enabled = report.supportsWbRggb,
                    onToggleAuto = { onUpdatePro { it.copy(wbAuto = !it.wbAuto) } },
                    value = pro.wbKelvin.toFloat().coerceIn(2800f, 7500f),
                    range = 2800f..7500f,
                    onValueChange = { v ->
                        val k = ((v / 100f).roundToInt() * 100).coerceIn(2800, 7500)
                        onUpdatePro { it.copy(wbAuto = false, wbKelvin = k) }
                    }
                )
            }
            ProTab.EV -> {
                val minEv = report.evMinIndex.toFloat()
                val maxEv = report.evMaxIndex.toFloat().coerceAtLeast(minEv + 1f)
                val evDisplay = String.format(Locale.US, "%+.1f EV", pro.evIndex * report.evStep)
                ProSliderRow(
                    label = evDisplay,
                    isAuto = pro.evIndex == 0,
                    onToggleAuto = { onUpdatePro { it.copy(evIndex = 0) } },
                    value = pro.evIndex.toFloat().coerceIn(minEv, maxEv),
                    range = minEv..maxEv,
                    onValueChange = { v ->
                        onUpdatePro { it.copy(evIndex = v.roundToInt()) }
                    }
                )
            }
        }
    }
}

@Composable
private fun ProSliderRow(
    label: String,
    isAuto: Boolean,
    enabled: Boolean = true,
    onToggleAuto: () -> Unit,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SelectableChip(
            text = if (isAuto) "AUTO" else "MANUAL",
            selected = isAuto,
            accentColor = LeicaAmber,
            onClick = { if (enabled) onToggleAuto() }
        )
        Spacer(modifier = Modifier.width(8.dp))
        Slider(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            valueRange = range,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(
                thumbColor = LeicaAmber,
                activeTrackColor = LeicaAmber,
                inactiveTrackColor = ObsidianStroke
            )
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = if (enabled) label else "N/A",
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
            modifier = Modifier.width(72.dp)
        )
    }
}

@Composable
private fun PortraitOpticPanel(
    portrait: PortraitSettings,
    onUpdatePortrait: ((PortraitSettings) -> PortraitSettings) -> Unit,
    onToggleRackFocus: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Optik Bokeh 64-Tap & Bloom",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary
            )
            SelectableChip(
                text = if (portrait.rackFocusTarget < 0.5f) "Rack: Subjek" else "Rack: Latar",
                selected = portrait.rackFocusTarget >= 0.5f,
                accentColor = OpticalCyan,
                onClick = onToggleRackFocus
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = String.format(Locale.US, "Bukaan f/%.1f", portrait.apertureFStop),
                style = MaterialTheme.typography.labelMedium,
                color = OpticalCyan,
                modifier = Modifier.width(104.dp)
            )
            Slider(
                value = portrait.apertureFStop,
                onValueChange = { f -> onUpdatePortrait { it.copy(apertureFStop = f) } },
                valueRange = 1.4f..16.0f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(
                    thumbColor = OpticalCyan,
                    activeTrackColor = OpticalCyan,
                    inactiveTrackColor = ObsidianStroke
                )
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Bloom ${(portrait.bloomIntensity * 100).roundToInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = OpticalCyan,
                modifier = Modifier.width(104.dp)
            )
            Slider(
                value = portrait.bloomIntensity,
                onValueChange = { b -> onUpdatePortrait { it.copy(bloomIntensity = b) } },
                valueRange = 0f..1f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(
                    thumbColor = LeicaAmber,
                    activeTrackColor = LeicaAmber,
                    inactiveTrackColor = ObsidianStroke
                )
            )
        }
    }
}

@Composable
private fun VideoConfigPanel(
    video: VideoSettings,
    uiState: CameraUiState,
    onUpdateVideo: ((VideoSettings) -> VideoSettings) -> Unit
) {
    val report = uiState.capabilityReport

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Konfigurasi Video Pro",
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary
        )
        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            VideoResolution.entries.forEach { res ->
                val supported = report.supportedVideoResolutions.contains(res)
                SelectableChip(
                    text = if (supported) res.shortLabel else "${res.shortLabel} (N/A)",
                    selected = video.resolution == res,
                    enabled = supported,
                    accentColor = OpticalCyan,
                    modifier = Modifier.weight(1f),
                    onClick = { if (supported) onUpdateVideo { it.copy(resolution = res) } }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SelectableChip(
                text = "30 FPS",
                selected = video.fps == 30,
                accentColor = OpticalCyan,
                modifier = Modifier.weight(1f),
                onClick = { onUpdateVideo { it.copy(fps = 30) } }
            )
            SelectableChip(
                text = if (report.supports60Fps) "60 FPS" else "60 FPS (N/A)",
                selected = video.fps == 60,
                enabled = report.supports60Fps,
                accentColor = OpticalCyan,
                modifier = Modifier.weight(1f),
                onClick = { if (report.supports60Fps) onUpdateVideo { it.copy(fps = 60) } }
            )
            listOf(25, 50).forEach { mbps ->
                SelectableChip(
                    text = "${mbps}Mbps",
                    selected = video.bitrateMbps == mbps,
                    accentColor = LeicaAmber,
                    modifier = Modifier.weight(1f),
                    onClick = { onUpdateVideo { it.copy(bitrateMbps = mbps) } }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Video Stabilizer (EIS)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary
                )
                Text(
                    text = if (report.supportsEis) "Hardware EIS tersedia" else "Tidak didukung hardware",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
            Switch(
                checked = video.eisEnabled && report.supportsEis,
                onCheckedChange = { checked ->
                    if (report.supportsEis) onUpdateVideo { it.copy(eisEnabled = checked) }
                },
                enabled = report.supportsEis,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = ObsidianSurface,
                    checkedTrackColor = FocusEmerald
                )
            )
        }
    }
}

@Composable
private fun PipelineAndAiPanel(
    pipeline: ImagePipelineSettings,
    aiPowerMode: AiPowerMode,
    autoUnder20: Boolean,
    batteryPercent: Int,
    batteryTempC: Float,
    isThermalGuard: Boolean,
    onUpdatePipeline: (Boolean, (ImagePipelineSettings) -> ImagePipelineSettings) -> Unit,
    onSelectColorProfile: (ColorScienceProfile) -> Unit,
    onSetAiPowerMode: (AiPowerMode) -> Unit,
    onSetAutoLowPower: (Boolean) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Pipeline Kualitas, Color Science & AI",
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary
        )
        Spacer(modifier = Modifier.height(8.dp))

        // Color Science Profiles
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ColorScienceProfile.entries.forEach { profile ->
                SelectableChip(
                    text = profile.label,
                    selected = pipeline.colorProfile == profile,
                    accentColor = LeicaAmber,
                    onClick = { onSelectColorProfile(profile) }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Pipeline feature toggles
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SelectableChip(
                text = "HDR+ 3-Frame",
                selected = pipeline.hdrPlusMultiFrame,
                accentColor = OpticalCyan,
                onClick = { onUpdatePipeline(true) { it.copy(hdrPlusMultiFrame = !it.hdrPlusMultiFrame) } }
            )
            SelectableChip(
                text = "HDR HQ",
                selected = pipeline.hdrHq,
                accentColor = OpticalCyan,
                onClick = { onUpdatePipeline(true) { it.copy(hdrHq = !it.hdrHq) } }
            )
            SelectableChip(
                text = "Histogram",
                selected = pipeline.liveHistogram,
                accentColor = FocusEmerald,
                onClick = { onUpdatePipeline(false) { it.copy(liveHistogram = !it.liveHistogram) } }
            )
            SelectableChip(
                text = "Focus Peaking",
                selected = pipeline.focusPeaking,
                accentColor = FocusEmerald,
                onClick = { onUpdatePipeline(false) { it.copy(focusPeaking = !it.focusPeaking) } }
            )
            SelectableChip(
                text = "Zebra 95%",
                selected = pipeline.zebra95,
                accentColor = LeicaAmber,
                onClick = { onUpdatePipeline(false) { it.copy(zebra95 = !it.zebra95) } }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SelectableChip(
                text = "Watermark EXIF",
                selected = pipeline.watermarkExif,
                accentColor = OpticalCyan,
                onClick = { onUpdatePipeline(false) { it.copy(watermarkExif = !it.watermarkExif) } }
            )
            SelectableChip(
                text = "Edge HQ",
                selected = pipeline.edgeHq,
                accentColor = OpticalCyan,
                onClick = { onUpdatePipeline(false) { it.copy(edgeHq = !it.edgeHq) } }
            )
            SelectableChip(
                text = "NR HQ",
                selected = pipeline.nrHq,
                accentColor = OpticalCyan,
                onClick = { onUpdatePipeline(false) { it.copy(nrHq = !it.nrHq) } }
            )
            SelectableChip(
                text = "Tonemap HQ",
                selected = pipeline.tonemapHq,
                accentColor = OpticalCyan,
                onClick = { onUpdatePipeline(false) { it.copy(tonemapHq = !it.tonemapHq) } }
            )
            SelectableChip(
                text = "Grid & Horizon",
                selected = pipeline.gridOverlay,
                accentColor = FocusEmerald,
                onClick = {
                    onUpdatePipeline(false) {
                        it.copy(gridOverlay = !it.gridOverlay, horizonLevel = !it.horizonLevel)
                    }
                }
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val tempLabel = String.format(Locale.US, "%.1f°C", batteryTempC)
            Text(
                text = if (isThermalGuard) {
                    "Thermal Guard Aktif ($tempLabel)"
                } else {
                    "AI Management · $batteryPercent% ($tempLabel)"
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (isThermalGuard) OpticalCyan else TextSecondary
            )
            SelectableChip(
                text = if (autoUnder20) "Auto <20%: Aktif" else "Auto <20%: Mati",
                selected = autoUnder20,
                accentColor = FocusEmerald,
                onClick = { onSetAutoLowPower(!autoUnder20) }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AiPowerMode.entries.forEach { mode ->
                SelectableChip(
                    text = mode.label,
                    selected = aiPowerMode == mode,
                    accentColor = FocusEmerald,
                    modifier = Modifier.weight(1f),
                    onClick = { onSetAiPowerMode(mode) }
                )
            }
        }
    }
}

@Composable
fun SelectableChip(
    text: String,
    selected: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val bg = when {
        !enabled -> ObsidianElevated.copy(alpha = 0.45f)
        selected -> accentColor.copy(alpha = 0.18f)
        else -> ObsidianCard
    }
    val borderColor = when {
        !enabled -> ObsidianStroke.copy(alpha = 0.4f)
        selected -> accentColor
        else -> ObsidianStroke
    }
    val textColor = when {
        !enabled -> TextTertiary.copy(alpha = 0.6f)
        selected -> OpticalCyan
        else -> TextPrimary
    }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}
