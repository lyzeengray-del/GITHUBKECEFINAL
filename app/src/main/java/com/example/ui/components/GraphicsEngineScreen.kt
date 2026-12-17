package com.example.ui.components

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.GameProfile
import com.example.model.GraphicsApplyResult
import com.example.model.GraphicsCompatibilityReport
import com.example.model.GraphicsEngineConfig
import com.example.model.GraphicsMode
import com.example.model.TextureDetail
import com.example.ui.theme.LvngAmber
import com.example.ui.theme.LvngBorderCrimson
import com.example.ui.theme.LvngBorderSubtle
import com.example.ui.theme.LvngCarbon
import com.example.ui.theme.LvngCrimson
import com.example.ui.theme.LvngCrimsonBright
import com.example.ui.theme.LvngCrimsonDark
import com.example.ui.theme.LvngCrimsonSoft
import com.example.ui.theme.LvngElevated
import com.example.ui.theme.LvngEmerald
import com.example.ui.theme.LvngObsidian
import com.example.ui.theme.LvngTextMuted
import com.example.ui.theme.LvngTextPrimary
import com.example.ui.theme.LvngTextSecondary
import com.example.ui.theme.LvngVoid
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GraphicsEngineScreen(
    game: GameProfile,
    config: GraphicsEngineConfig,
    compat: GraphicsCompatibilityReport,
    applyResult: GraphicsApplyResult?,
    isApplying: Boolean,
    onConfigChange: (GraphicsEngineConfig) -> Unit,
    onApply: (GraphicsEngineConfig) -> Unit,
    onRestoreOriginal: () -> Unit,
    onRecheckCompatibility: () -> Unit,
    onOpenShizukuActivation: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    var isHoldingOriginal by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val isIncompatibleBlocked = compat.isChecked && !compat.isChecking && !compat.isFeatureCompatible
    val downscalePercent = (config.effectiveDownscale() * 100f).roundToInt()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(LvngVoid)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // 1. Header Nova Touch
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .background(LvngObsidian)
                .border(1.dp, LvngBorderSubtle)
                .padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("graphics_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Kembali",
                        tint = LvngTextPrimary
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "NOVA TOUCH",
                            style = MaterialTheme.typography.labelSmall,
                            color = LvngCrimsonSoft,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.2.sp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(LvngCrimsonDark)
                                .border(1.dp, LvngBorderCrimson, RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = game.appName,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Text(
                        text = game.packageName,
                        style = MaterialTheme.typography.labelSmall,
                        color = LvngTextMuted,
                        fontSize = 11.sp
                    )
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(LvngElevated)
                    .border(1.dp, LvngBorderSubtle, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "${config.mode.label} • $downscalePercent%",
                    style = MaterialTheme.typography.labelSmall,
                    color = LvngCrimsonBright,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Body with Blur-Gate Overlay if incompatible
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val blurModifier = if (isIncompatibleBlocked) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Modifier.blur(12.dp)
                } else {
                    Modifier.alpha(0.24f)
                }
            } else {
                Modifier
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(blurModifier)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 2. Judul Graphics Engine
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Graphics Engine",
                            style = MaterialTheme.typography.headlineSmall,
                            color = LvngTextPrimary,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.testTag("graphics_engine_title")
                        )
                        Text(
                            text = "Penyesuaian skala render & profil grafis khusus ${game.appName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = LvngTextSecondary
                        )
                    }
                    Icon(
                        imageVector = Icons.Filled.Tune,
                        contentDescription = null,
                        tint = LvngCrimsonBright,
                        modifier = Modifier.size(28.dp)
                    )
                }

                // 3. Preview Grafis + "TAHAN UNTUK LIHAT TAMPILAN ASLI"
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(LvngCarbon)
                        .border(1.dp, LvngBorderSubtle, RoundedCornerShape(20.dp))
                        .padding(12.dp)
                ) {
                    val previewConfig = if (isHoldingOriginal) GraphicsEngineConfig() else config
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, LvngBorderCrimson, RoundedCornerShape(14.dp))
                    ) {
                        GraphicsEngineScenePreviewCanvas(
                            config = previewConfig,
                            modifier = Modifier.fillMaxSize()
                        )

                        // Top-left preview status pill
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(10.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xB809050E))
                                .border(1.dp, LvngCrimson.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (isHoldingOriginal) {
                                    "TAMPILAN ASLI (100%)"
                                } else {
                                    "${previewConfig.mode.label} • ${previewConfig.textureDetail.label}" +
                                        if (previewConfig.sharpPixels) " • Pixel Tajam" else ""
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isHoldingOriginal) LvngEmerald else LvngCrimsonSoft,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isHoldingOriginal) LvngCrimsonDark else LvngElevated)
                            .border(
                                width = 1.dp,
                                color = if (isHoldingOriginal) LvngCrimsonBright else LvngBorderSubtle,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onPress = {
                                        isHoldingOriginal = true
                                        tryAwaitRelease()
                                        isHoldingOriginal = false
                                    }
                                )
                            }
                            .testTag("graphics_hold_original_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Compare,
                                contentDescription = "Bandingkan tampilan asli",
                                tint = if (isHoldingOriginal) LvngEmerald else LvngCrimsonSoft,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "TAHAN UNTUK LIHAT TAMPILAN ASLI",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isHoldingOriginal) Color.White else LvngTextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Preview menggambarkan target efek visual; sistem menerapkan mode kinerja & skala render GameManager Android tanpa mengubah resolusi layar HP atau file game.",
                        style = MaterialTheme.typography.labelSmall,
                        color = LvngTextMuted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }

                // 4. Pilihan Mode Grafis (4 kartu)
                Text(
                    text = "Mode Grafis",
                    style = MaterialTheme.typography.titleMedium,
                    color = LvngTextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GraphicsMode.entries.chunked(2).forEach { rowModes ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            rowModes.forEach { mode ->
                                val isSupported = !compat.isChecked ||
                                    !compat.isFeatureCompatible ||
                                    mode in compat.supportedModes
                                val isSelected = config.mode == mode
                                GraphicsModeCard(
                                    mode = mode,
                                    selected = isSelected,
                                    enabled = isSupported && !isIncompatibleBlocked,
                                    onClick = {
                                        if (isSupported && !isIncompatibleBlocked) {
                                            val suggestedDetail = when (mode) {
                                                GraphicsMode.ORIGINAL -> TextureDetail.ASLI
                                                GraphicsMode.LITE -> TextureDetail.RINGAN
                                                GraphicsMode.RETRO -> TextureDetail.RETRO
                                                GraphicsMode.MC_GRAPHICS -> TextureDetail.KOTAK
                                            }
                                            onConfigChange(
                                                config.copy(
                                                    mode = mode,
                                                    textureDetail = suggestedDetail,
                                                    sharpPixels = mode == GraphicsMode.RETRO || mode == GraphicsMode.MC_GRAPHICS
                                                )
                                            )
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // 5. Kontrol Detail Tekstur
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(LvngCarbon)
                        .border(1.dp, LvngBorderSubtle, RoundedCornerShape(18.dp))
                        .padding(14.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Detail Tekstur",
                            style = MaterialTheme.typography.titleMedium,
                            color = LvngTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = config.textureDetail.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = LvngCrimsonSoft
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        TextureDetail.entries.forEach { detail ->
                            val selected = config.textureDetail == detail
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) LvngCrimson else LvngElevated)
                                    .border(
                                        width = 1.dp,
                                        color = if (selected) LvngCrimsonBright else LvngBorderSubtle,
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    .clickable(enabled = !isIncompatibleBlocked) {
                                        onConfigChange(config.copy(textureDetail = detail))
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                    .testTag("texture_detail_${detail.id.lowercase()}")
                            ) {
                                Text(
                                    text = detail.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) Color.White else LvngTextSecondary,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                // 6. Toggle Pixel Tajam
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(LvngCarbon)
                        .border(1.dp, LvngBorderSubtle, RoundedCornerShape(18.dp))
                        .clickable(enabled = !isIncompatibleBlocked) {
                            onConfigChange(config.copy(sharpPixels = !config.sharpPixels))
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .testTag("graphics_sharp_pixels_toggle")
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Pixel Tajam",
                            style = MaterialTheme.typography.titleMedium,
                            color = LvngTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Tegasin tepi blok & tingkatkan rasio downscale GPU game",
                            style = MaterialTheme.typography.bodySmall,
                            color = LvngTextSecondary
                        )
                    }
                    Switch(
                        checked = config.sharpPixels,
                        onCheckedChange = {
                            if (!isIncompatibleBlocked) {
                                onConfigChange(config.copy(sharpPixels = it))
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = LvngCrimson,
                            uncheckedThumbColor = LvngTextSecondary,
                            uncheckedTrackColor = LvngElevated
                        )
                    )
                }

                // 7. Status Kompatibilitas Perangkat
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(LvngCarbon)
                        .border(1.dp, LvngBorderSubtle, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Kompatibilitas Perangkat",
                            style = MaterialTheme.typography.titleMedium,
                            color = LvngTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(LvngElevated)
                                .clickable(onClick = onRecheckCompatibility)
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("graphics_recheck_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "Periksa ulang kompatibilitas",
                                tint = LvngCrimsonBright,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (compat.isChecking) "Mengecek..." else "Cek Ulang",
                                style = MaterialTheme.typography.labelSmall,
                                color = LvngCrimsonSoft,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    CompatRowItem("Shizuku / Nova", if (compat.shizukuReady) "Aktif" else "Belum Aktif", compat.shizukuReady)
                    CompatRowItem(
                        "Sistem Android",
                        if (compat.androidSdk > 0) "Android ${compat.androidRelease} (API ${compat.androidSdk})" else "-",
                        compat.androidSdk >= Build.VERSION_CODES.S
                    )
                    CompatRowItem(
                        "Perangkat",
                        "${compat.deviceManufacturer} ${compat.deviceModel}".trim().ifBlank { "-" },
                        true
                    )
                    CompatRowItem(
                        "Metode Aktif",
                        compat.activeMethodSummary.ifBlank { if (compat.isChecking) "Memeriksa layanan GameManager..." else "-" },
                        compat.isFeatureCompatible
                    )
                }

                // Result banner
                AnimatedVisibility(
                    visible = applyResult != null,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    applyResult?.let { res ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (res.ok) Color(0xFF0E2920) else Color(0xFF2E1220))
                                .border(
                                    1.dp,
                                    if (res.ok) LvngEmerald.copy(alpha = 0.6f) else LvngAmber.copy(alpha = 0.6f),
                                    RoundedCornerShape(14.dp)
                                )
                                .padding(12.dp)
                                .testTag("graphics_apply_result_banner")
                        ) {
                            Icon(
                                imageVector = if (res.ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                tint = if (res.ok) LvngEmerald else LvngAmber,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = res.summary,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                                if (res.detail.isNotBlank()) {
                                    Text(
                                        text = res.detail,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LvngTextSecondary
                                    )
                                }
                            }
                        }
                    }
                }

                // 8. Tombol Terapkan Pengaturan & Restore Original
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onRestoreOriginal,
                        enabled = !isApplying && !isIncompatibleBlocked,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = LvngTextPrimary),
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("graphics_restore_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Restore,
                            contentDescription = "Restore Original",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Restore Original",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Button(
                        onClick = { onApply(config) },
                        enabled = !isApplying && !isIncompatibleBlocked && compat.isFeatureCompatible,
                        colors = ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1.15f)
                            .height(50.dp)
                            .testTag("graphics_apply_button")
                    ) {
                        if (isApplying) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Text(
                                text = "Terapkan Pengaturan",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
            }

            // 9. Blur Incompatibility Gate Overlay (sharp text centered when device is unsupported)
            if (isIncompatibleBlocked) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xA609050E))
                        .pointerInput(Unit) {}
                        .padding(22.dp)
                        .testTag("graphics_incompatible_overlay")
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color(0xF5150D22))
                            .border(1.5.dp, LvngCrimsonBright.copy(alpha = 0.75f), RoundedCornerShape(22.dp))
                            .padding(22.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(LvngCrimsonDark)
                                .border(1.dp, LvngCrimsonBright, CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.WarningAmber,
                                contentDescription = "Perangkat tidak mendukung",
                                tint = LvngCrimsonBright,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        Text(
                            text = "HP KAMU BELUM BISA MENGGUNAKAN FITUR INI",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.Center
                        )

                        Text(
                            text = "Perangkat kamu belum mendukung metode optimasi grafis yang diperlukan.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = LvngTextSecondary,
                            textAlign = TextAlign.Center
                        )

                        if (compat.incompatibilityReason.isNotBlank()) {
                            Text(
                                text = compat.incompatibilityReason,
                                style = MaterialTheme.typography.labelSmall,
                                color = LvngAmber,
                                textAlign = TextAlign.Center
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = onRecheckCompatibility,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Text("Cek Ulang", color = LvngTextPrimary, fontWeight = FontWeight.Bold)
                            }
                            if (!compat.shizukuReady) {
                                Button(
                                    onClick = onOpenShizukuActivation,
                                    colors = ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                ) {
                                    Text("Aktivasi", color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Button(
                                    onClick = onBack,
                                    colors = ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                ) {
                                    Text("Kembali", color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GraphicsModeCard(
    mode: GraphicsMode,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = when {
        !enabled -> Color(0xFF120E19)
        selected -> LvngCrimsonDark
        else -> LvngCarbon
    }
    val borderColor = when {
        !enabled -> LvngBorderSubtle.copy(alpha = 0.45f)
        selected -> LvngCrimsonBright
        else -> LvngBorderSubtle
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(if (selected) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.48f)
            .padding(12.dp)
            .testTag("graphics_mode_${mode.id.lowercase()}")
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = mode.label,
                style = MaterialTheme.typography.titleSmall,
                color = if (selected) Color.White else LvngTextPrimary,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (selected) LvngCrimson else LvngElevated)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = if (enabled) "${(mode.downscaleRatio * 100).roundToInt()}%" else "N/A",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (enabled) mode.subtitle else "Mode belum didukung di perangkat ini.",
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) LvngCrimsonSoft else LvngTextSecondary,
            lineHeight = 14.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CompatRowItem(
    label: String,
    value: String,
    ok: Boolean
) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = LvngTextSecondary
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = if (ok) LvngEmerald else LvngAmber,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Interactive stylized 3D battle-royale preview Canvas reacting live to GraphicsMode, TextureDetail,
 * and Sharp Pixels (supports hold-to-compare Original view).
 */
@Composable
private fun GraphicsEngineScenePreviewCanvas(
    config: GraphicsEngineConfig,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val horizonY = h * 0.44f

        val isMc = config.mode == GraphicsMode.MC_GRAPHICS
        val isRetro = config.mode == GraphicsMode.RETRO
        val isLite = config.mode == GraphicsMode.LITE

        // Sky & terrain colors shift cleanly with mode
        val skyTop = when {
            isMc -> Color(0xFF429BF5)
            isRetro -> Color(0xFF281948)
            isLite -> Color(0xFF335C9E)
            else -> Color(0xFF1D4078)
        }
        val skyBottom = when {
            isMc -> Color(0xFF8CD3FF)
            isRetro -> Color(0xFF8C3DA8)
            isLite -> Color(0xFF7CA7D6)
            else -> Color(0xFF9AC5EB)
        }
        val groundNear = when {
            isMc -> Color(0xFF4FA641)
            isRetro -> Color(0xFF386B58)
            isLite -> Color(0xFF4E7843)
            else -> Color(0xFF447539)
        }
        val groundFar = when {
            isMc -> Color(0xFF3C8530)
            isRetro -> Color(0xFF24433B)
            isLite -> Color(0xFF395932)
            else -> Color(0xFF2E5229)
        }

        // 1. Sky
        if (isMc || isRetro) {
            val bands = if (isMc) 4 else 6
            val bandH = horizonY / bands
            for (b in 0 until bands) {
                val frac = b.toFloat() / (bands - 1).coerceAtLeast(1)
                drawRect(
                    color = androidx.compose.ui.graphics.lerp(skyTop, skyBottom, frac),
                    topLeft = Offset(0f, b * bandH),
                    size = Size(w, bandH + 1f)
                )
            }
        } else {
            drawRect(
                brush = Brush.verticalGradient(listOf(skyTop, skyBottom), startY = 0f, endY = horizonY),
                topLeft = Offset.Zero,
                size = Size(w, horizonY)
            )
        }

        // Sun / Square voxel sun in MC
        if (isMc) {
            drawRect(
                color = Color(0xFFFFF199),
                topLeft = Offset(w * 0.78f, h * 0.08f),
                size = Size(30f, 30f)
            )
        } else {
            drawCircle(
                color = if (isRetro) Color(0xFFFF8CE8) else Color(0xFFFFEAAD),
                radius = if (isLite) 18f else 22f,
                center = Offset(w * 0.80f, h * 0.16f)
            )
        }

        // 2. Ground terrain
        drawRect(
            brush = Brush.verticalGradient(listOf(groundFar, groundNear), startY = horizonY, endY = h),
            topLeft = Offset(0f, horizonY),
            size = Size(w, h - horizonY)
        )

        // Perspective field lines
        val gridStroke = if (config.sharpPixels) 1.8f else 1.0f
        val gridAlpha = if (isMc) 0.25f else 0.14f
        for (i in 1..4) {
            val y = horizonY + (h - horizonY) * (i / 5f) * (i / 5f)
            drawLine(
                color = Color.Black.copy(alpha = gridAlpha),
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = gridStroke
            )
        }

        // Distant hills
        val hillPath = Path().apply {
            moveTo(0f, horizonY)
            lineTo(w * 0.18f, horizonY - h * 0.10f)
            lineTo(w * 0.40f, horizonY - h * 0.04f)
            lineTo(w * 0.65f, horizonY - h * 0.12f)
            lineTo(w, horizonY - h * 0.03f)
            lineTo(w, horizonY)
            close()
        }
        drawPath(
            path = hillPath,
            color = if (isRetro) Color(0xFF422761) else Color(0xFF284737)
        )

        // 3. Compound 2-story building on the left-center
        val bLeft = w * 0.14f
        val bTop = horizonY - h * 0.20f
        val bWidth = w * 0.28f
        val bHeight = h * 0.34f
        val wallColor = when {
            isMc -> Color(0xFFC2B59B)
            isRetro -> Color(0xFF7D6B8F)
            else -> Color(0xFFB5A992)
        }
        val roofColor = when {
            isMc -> Color(0xFF8F4B32)
            isRetro -> Color(0xFF4D296E)
            else -> Color(0xFF7A4435)
        }
        // Shadow
        if (!isMc) {
            drawOval(
                color = Color.Black.copy(alpha = if (isLite) 0.18f else 0.32f),
                topLeft = Offset(bLeft - 6f, bTop + bHeight - 8f),
                size = Size(bWidth + 24f, 18f)
            )
        }
        // Main wall + 3D side face
        drawRect(color = wallColor, topLeft = Offset(bLeft, bTop), size = Size(bWidth * 0.78f, bHeight))
        drawRect(
            color = wallColor.copy(alpha = 0.74f),
            topLeft = Offset(bLeft + bWidth * 0.78f, bTop + 6f),
            size = Size(bWidth * 0.22f, bHeight - 6f)
        )
        // Roof
        drawRect(color = roofColor, topLeft = Offset(bLeft - 6f, bTop - 14f), size = Size(bWidth + 12f, 16f))
        // Door & windows
        drawRect(
            color = Color(0xFF241B29),
            topLeft = Offset(bLeft + bWidth * 0.28f, bTop + bHeight * 0.54f),
            size = Size(bWidth * 0.22f, bHeight * 0.46f)
        )
        drawRect(
            color = Color(0xFF1B2336),
            topLeft = Offset(bLeft + bWidth * 0.12f, bTop + bHeight * 0.18f),
            size = Size(bWidth * 0.22f, bHeight * 0.20f)
        )
        drawRect(
            color = Color(0xFF1B2336),
            topLeft = Offset(bLeft + bWidth * 0.45f, bTop + bHeight * 0.18f),
            size = Size(bWidth * 0.22f, bHeight * 0.20f)
        )

        // 4. Stylized trees on right
        val treeX = w * 0.80f
        val treeBaseY = horizonY + h * 0.10f
        drawRect(
            color = Color(0xFF5E3B24),
            topLeft = Offset(treeX - 7f, treeBaseY - h * 0.18f),
            size = Size(14f, h * 0.18f)
        )
        if (isMc) {
            drawRect(
                color = Color(0xFF3A8F32),
                topLeft = Offset(treeX - 30f, treeBaseY - h * 0.34f),
                size = Size(60f, 44f)
            )
            drawRect(
                color = Color(0xFF4CA842),
                topLeft = Offset(treeX - 20f, treeBaseY - h * 0.42f),
                size = Size(40f, 22f)
            )
        } else {
            drawCircle(
                color = if (isRetro) Color(0xFF2B6E5C) else Color(0xFF2F7836),
                radius = 30f,
                center = Offset(treeX, treeBaseY - h * 0.24f)
            )
            drawCircle(
                color = if (isRetro) Color(0xFF3E8E78) else Color(0xFF459642),
                radius = 22f,
                center = Offset(treeX - 8f, treeBaseY - h * 0.28f)
            )
        }

        // 5. Loot / Cover crates in mid-foreground
        val crateColor = if (isRetro) Color(0xFFB3623B) else Color(0xFFA86F38)
        val crateLeft = w * 0.54f
        val crateTop = horizonY + h * 0.18f
        drawRect(color = crateColor, topLeft = Offset(crateLeft, crateTop), size = Size(40f, 36f))
        drawRect(
            color = Color(0xFF4F3118),
            topLeft = Offset(crateLeft, crateTop),
            size = Size(40f, 36f),
            style = Stroke(width = if (config.sharpPixels) 2.5f else 1.5f)
        )
        drawLine(
            color = Color(0xFF4F3118),
            start = Offset(crateLeft, crateTop),
            end = Offset(crateLeft + 40f, crateTop + 36f),
            strokeWidth = 2f
        )

        // 6. Character silhouette on right-center foreground
        val charX = w * 0.68f
        val charBottomY = h * 0.86f
        val shirtColor = if (isMc) Color(0xFF2FB8C9) else LvngCrimsonBright
        val pantsColor = Color(0xFF221F30)
        if (isMc) {
            // Blocky Minecraft-style character
            drawRect(color = Color(0xFFE0B490), topLeft = Offset(charX - 11f, charBottomY - 82f), size = Size(22f, 22f))
            drawRect(color = shirtColor, topLeft = Offset(charX - 13f, charBottomY - 60f), size = Size(26f, 30f))
            drawRect(color = pantsColor, topLeft = Offset(charX - 12f, charBottomY - 30f), size = Size(11f, 30f))
            drawRect(color = pantsColor, topLeft = Offset(charX + 1f, charBottomY - 30f), size = Size(11f, 30f))
        } else {
            drawCircle(color = Color(0xFFE0B490), radius = 11f, center = Offset(charX, charBottomY - 72f))
            drawRoundRect(
                color = shirtColor,
                topLeft = Offset(charX - 13f, charBottomY - 59f),
                size = Size(26f, 30f),
                cornerRadius = CornerRadius(6f, 6f)
            )
            drawRect(color = pantsColor, topLeft = Offset(charX - 11f, charBottomY - 29f), size = Size(9f, 29f))
            drawRect(color = pantsColor, topLeft = Offset(charX + 2f, charBottomY - 29f), size = Size(9f, 29f))
        }

        // 7. Texture detail pixelation grid & sharp pixel edges
        val cellPx = when (config.textureDetail) {
            TextureDetail.ASLI -> 0f
            TextureDetail.RINGAN -> 10f
            TextureDetail.RETRO -> 14f
            TextureDetail.KOTAK -> 18f
            TextureDetail.EKSTREM -> 24f
        }
        if (cellPx > 0f) {
            val lineAlpha = if (config.sharpPixels) 0.22f else 0.10f
            var x = 0f
            while (x < w) {
                drawLine(Color.Black.copy(alpha = lineAlpha), Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
                x += cellPx
            }
            var y = 0f
            while (y < h) {
                drawLine(Color.Black.copy(alpha = lineAlpha), Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                y += cellPx
            }
        }
    }
}
