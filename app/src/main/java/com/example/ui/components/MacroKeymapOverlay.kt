package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.MacroConfig
import com.example.model.MacroTapMode
import com.example.model.MacroTriggerNode
import com.example.ui.theme.LvngCrimson
import com.example.ui.theme.LvngCrimsonBright
import com.example.ui.theme.LvngCrimsonSoft
import com.example.ui.theme.LvngTextPrimary
import com.example.ui.theme.LvngTextSecondary
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun MacroKeymapEditorOverlay(
    macroConfig: MacroConfig,
    onUpdateConfig: (MacroConfig) -> Unit,
    onSave: (MacroConfig) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedMacroId by remember {
        mutableStateOf(macroConfig.triggers.firstOrNull()?.id)
    }
    var editingMacroId by remember { mutableStateOf<String?>(null) }

    val latestConfig by rememberUpdatedState(macroConfig)
    val latestOnUpdate by rememberUpdatedState(onUpdateConfig)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0x66000000))
    ) {
        val screenW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val screenH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        val selectedMacro = selectedMacroId?.let { id ->
            macroConfig.triggers.find { it.id == id }
        }
        val selectedOffset: Offset? = selectedMacro?.let {
            Offset(it.xFraction * screenW, it.yFraction * screenH)
        }

        // Layer 1: Interactive Macro Canvas (Fixed-origin container coordinates for smooth 1:1 dragging)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(screenW, screenH) {
                    val macroHitRadiusPx = 56.dp.toPx()

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val cfg = latestConfig

                        val hitMacro = cfg.triggers
                            .map { trig ->
                                val cx = trig.xFraction * screenW
                                val cy = trig.yFraction * screenH
                                trig to hypot(down.position.x - cx, down.position.y - cy)
                            }
                            .filter { it.second <= macroHitRadiusPx }
                            .minByOrNull { it.second }
                            ?.first

                        if (hitMacro != null) {
                            down.consume()
                            selectedMacroId = hitMacro.id

                            val startCenter = Offset(
                                hitMacro.xFraction * screenW,
                                hitMacro.yFraction * screenH
                            )
                            val grabOffset = startCenter - down.position

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }
                                change.consume()
                                val newCenter = change.position + grabOffset
                                val newX = (newCenter.x / screenW).coerceIn(0.04f, 0.96f)
                                val newY = (newCenter.y / screenH).coerceIn(0.06f, 0.94f)
                                val currentCfg = latestConfig

                                latestOnUpdate(
                                    currentCfg.copy(
                                        triggers = currentCfg.triggers.map { t ->
                                            if (t.id == hitMacro.id) {
                                                t.copy(xFraction = newX, yFraction = newY)
                                            } else t
                                        }
                                    )
                                )
                            }
                        }
                    }
                }
        ) {
            // Dashed alignment crosshair lines passing through selected Macro node
            Canvas(modifier = Modifier.fillMaxSize()) {
                selectedOffset?.let { pos ->
                    val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
                    drawLine(
                        color = Color.White.copy(alpha = 0.6f),
                        start = Offset(0f, pos.y),
                        end = Offset(size.width, pos.y),
                        strokeWidth = 1.5f,
                        pathEffect = dash
                    )
                    drawLine(
                        color = Color.White.copy(alpha = 0.6f),
                        start = Offset(pos.x, 0f),
                        end = Offset(pos.x, size.height),
                        strokeWidth = 1.5f,
                        pathEffect = dash
                    )
                }
            }

            // Macro Nodes (Holding this circle auto-taps directly on the screen under it)
            val radiusPx = with(LocalDensity.current) { 45.dp.toPx() }.roundToInt()
            macroConfig.triggers.forEach { macro ->
                val isSelected = selectedMacroId == macro.id
                val centerX = (macro.xFraction * screenW).roundToInt()
                val centerY = (macro.yFraction * screenH).roundToInt()

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .offset { IntOffset(centerX - radiusPx, centerY - radiusPx) }
                        .size(90.dp)
                        .clip(CircleShape)
                        .background(if (isSelected) LvngCrimson.copy(alpha = 0.24f) else Color(0x18000000))
                        .border(
                            width = if (isSelected) 2.2.dp else 1.5.dp,
                            color = if (isSelected) LvngCrimsonBright else Color.White.copy(alpha = 0.85f),
                            shape = CircleShape
                        )
                        .testTag("macro_trigger_${macro.id}")
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = macro.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${macro.tapMode.label} • ${macro.effectiveIntervalMs()} ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) LvngCrimsonSoft else Color.White.copy(alpha = 0.78f),
                            fontSize = 9.sp
                        )
                    }
                }
            }
        }

        // Top Floating Macro Toolbar (Crimson LVNG theme)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 18.dp, start = 16.dp, end = 16.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xDB150A22))
                .border(1.dp, LvngCrimson.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(10.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // MACRO button (taps directly inside its own area on the screen)
                MacroToolbarIconButton(
                    icon = Icons.Filled.TouchApp,
                    label = "MACRO",
                    tint = Color.White,
                    onClick = {
                        val nextIdx = macroConfig.triggers.size + 1
                        val newMacro = MacroTriggerNode(
                            id = "macro_${System.currentTimeMillis()}_$nextIdx",
                            name = "Macro $nextIdx",
                            xFraction = (0.72f - ((nextIdx - 1) % 3) * 0.12f).coerceIn(0.15f, 0.88f),
                            yFraction = 0.62f,
                            tapMode = MacroTapMode.REPEAT_TAP,
                            intervalMs = com.example.model.MacroTapTiming.DEFAULT_INTERVAL_MS,
                            durationMs = 70
                        )
                        onUpdateConfig(macroConfig.copy(triggers = macroConfig.triggers + newMacro))
                        selectedMacroId = newMacro.id
                    },
                    tag = "macro_add_trigger_button"
                )

                // CANCEL (X)
                MacroToolbarIconButton(
                    icon = Icons.Filled.Close,
                    label = null,
                    tint = Color.White,
                    onClick = onCancel,
                    tag = "macro_cancel_button"
                )

                // SAVE (✓)
                MacroToolbarIconButton(
                    icon = Icons.Filled.Check,
                    label = null,
                    tint = LvngCrimsonBright,
                    onClick = {
                        onSave(macroConfig.copy(isMacroActive = macroConfig.triggers.isNotEmpty()))
                    },
                    tag = "macro_save_button"
                )
            }

            // Second row: Selected Macro + Delete + Settings + 4-way D-Pad
            selectedMacro?.let { sel ->
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, LvngCrimson.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF381254))
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = sel.name,
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Delete selected Macro node
                    MacroSmallSquareButton(
                        icon = Icons.Filled.Delete,
                        onClick = {
                            val remaining = macroConfig.triggers.filterNot { it.id == sel.id }
                            onUpdateConfig(macroConfig.copy(triggers = remaining))
                            selectedMacroId = remaining.firstOrNull()?.id
                            if (editingMacroId == sel.id) editingMacroId = null
                        },
                        tag = "macro_delete_node"
                    )

                    // Settings gear for Macro node (Tap mode, interval, hold duration)
                    MacroSmallSquareButton(
                        icon = Icons.Filled.Settings,
                        onClick = { editingMacroId = sel.id },
                        tag = "macro_target_settings_button"
                    )

                    // Fine-position 4-way D-Pad
                    val nudgeStepX = 4f / screenW
                    val nudgeStepY = 4f / screenH
                    val nudgeNode: (Float, Float) -> Unit = { dx, dy ->
                        onUpdateConfig(
                            macroConfig.copy(
                                triggers = macroConfig.triggers.map { t ->
                                    if (t.id == sel.id) {
                                        t.copy(
                                            xFraction = (t.xFraction + dx).coerceIn(0.05f, 0.95f),
                                            yFraction = (t.yFraction + dy).coerceIn(0.08f, 0.92f)
                                        )
                                    } else t
                                }
                            )
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        DpadArrowButton(Icons.Filled.KeyboardArrowUp) { nudgeNode(0f, -nudgeStepY) }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            DpadArrowButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft) { nudgeNode(-nudgeStepX, 0f) }
                            DpadArrowButton(Icons.AutoMirrored.Filled.KeyboardArrowRight) { nudgeNode(nudgeStepX, 0f) }
                        }
                        DpadArrowButton(Icons.Filled.KeyboardArrowDown) { nudgeNode(0f, nudgeStepY) }
                    }
                }
            }
        }

        // Right-side "Atur Macro" Drawer
        val editingMacro = editingMacroId?.let { id -> macroConfig.triggers.find { it.id == id } }
        AnimatedVisibility(
            visible = editingMacro != null,
            enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(tween(200)),
            exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.CenterEnd)
        ) {
            if (editingMacro != null) {
                MacroSettingsDrawer(
                    macro = editingMacro,
                    onCancel = { editingMacroId = null },
                    onSave = { updatedMacro ->
                        onUpdateConfig(
                            macroConfig.copy(
                                triggers = macroConfig.triggers.map {
                                    if (it.id == updatedMacro.id) updatedMacro else it
                                }
                            )
                        )
                        editingMacroId = null
                    }
                )
            }
        }
    }
}

@Composable
private fun MacroSettingsDrawer(
    macro: MacroTriggerNode,
    onCancel: () -> Unit,
    onSave: (MacroTriggerNode) -> Unit
) {
    var tapMode by remember(macro.id) { mutableStateOf(macro.tapMode) }
    var intervalMs by remember(macro.id) { mutableIntStateOf(macro.effectiveIntervalMs()) }
    var durationMs by remember(macro.id) { mutableIntStateOf(com.example.model.MacroTapTiming.clampDurationMs(macro.durationMs)) }

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .widthIn(min = 300.dp, max = 380.dp)
            .background(Color(0xF5150A22))
            .border(1.dp, LvngCrimson.copy(alpha = 0.55f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .padding(20.dp)
    ) {
        Text(
            text = "Atur ${macro.name}",
            style = MaterialTheme.typography.titleLarge,
            color = LvngTextPrimary,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = "Tahan Macro buat auto-tap di area ini.",
            style = MaterialTheme.typography.labelSmall,
            color = LvngTextSecondary
        )

        Spacer(modifier = Modifier.height(14.dp))

        // Mode Tabs: Tap | Repeat Tap | Double Tap | Release Tap
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF210E33))
                .padding(4.dp)
        ) {
            MacroTapMode.entries.forEach { mode ->
                val active = tapMode == mode
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) LvngCrimson else Color.Transparent)
                        .clickable { tapMode = mode }
                        .padding(horizontal = 4.dp)
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (active) Color.White else LvngTextSecondary,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        MacroSpeedSliderRow(
            label = "Kecepatan Tap (50–100 ms)",
            intervalMs = intervalMs,
            onValueChange = { intervalMs = com.example.model.MacroTapTiming.clampIntervalMs(it) }
        )

        Spacer(modifier = Modifier.height(18.dp))

        MacroIntervalSliderRow(
            label = "Durasi Tap",
            valueMs = durationMs,
            onValueChange = { durationMs = com.example.model.MacroTapTiming.clampDurationMs(it) }
        )

        Spacer(modifier = Modifier.weight(1f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)
        ) {
            Button(
                onClick = onCancel,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A143D)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.height(44.dp)
            ) {
                Text("Batal", color = LvngTextPrimary, fontWeight = FontWeight.Bold)
            }

            Button(
                onClick = {
                    onSave(
                        macro.copy(
                            tapMode = tapMode,
                            intervalMs = com.example.model.MacroTapTiming.clampIntervalMs(intervalMs),
                            durationMs = com.example.model.MacroTapTiming.clampDurationMs(durationMs)
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .height(44.dp)
                    .testTag("macro_target_save_button")
            ) {
                Text("Simpan", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun MacroSpeedSliderRow(
    label: String,
    intervalMs: Int,
    onValueChange: (Int) -> Unit
) {
    val minMs = com.example.model.MacroTapTiming.MIN_INTERVAL_MS
    val maxMs = com.example.model.MacroTapTiming.MAX_INTERVAL_MS
    val clamped = com.example.model.MacroTapTiming.clampIntervalMs(intervalMs)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = LvngTextPrimary
            )
            Text(
                text = "$clamped ms",
                style = MaterialTheme.typography.titleMedium,
                color = LvngCrimsonSoft,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF2F1245))
                    .clickable { onValueChange((clamped - 1).coerceAtLeast(minMs)) }
            ) {
                Icon(Icons.Filled.Remove, contentDescription = "Kurangi", tint = LvngCrimsonBright, modifier = Modifier.size(18.dp))
            }

            Slider(
                value = clamped.toFloat(),
                onValueChange = { onValueChange(it.roundToInt()) },
                valueRange = minMs.toFloat()..maxMs.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = LvngCrimsonBright,
                    activeTrackColor = LvngCrimson,
                    inactiveTrackColor = Color(0xFF2B183D)
                ),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
            )

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF2F1245))
                    .clickable { onValueChange((clamped + 1).coerceAtMost(maxMs)) }
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Tambah", tint = LvngCrimsonBright, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun MacroIntervalSliderRow(
    label: String,
    valueMs: Int,
    onValueChange: (Int) -> Unit
) {
    val minDur = com.example.model.MacroTapTiming.MIN_DURATION_MS
    val maxDur = com.example.model.MacroTapTiming.MAX_DURATION_MS
    val clamped = com.example.model.MacroTapTiming.clampDurationMs(valueMs)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = LvngTextPrimary
            )
            Text(
                text = "$clamped ms",
                style = MaterialTheme.typography.titleMedium,
                color = LvngCrimsonSoft,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF2F1245))
                    .clickable { onValueChange((clamped - 5).coerceAtLeast(minDur)) }
            ) {
                Icon(Icons.Filled.Remove, contentDescription = "Kurangi", tint = LvngCrimsonBright, modifier = Modifier.size(18.dp))
            }

            Slider(
                value = clamped.toFloat(),
                onValueChange = { onValueChange(it.roundToInt()) },
                valueRange = minDur.toFloat()..maxDur.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = LvngCrimsonBright,
                    activeTrackColor = LvngCrimson,
                    inactiveTrackColor = Color(0xFF2B183D)
                ),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
            )

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF2F1245))
                    .clickable { onValueChange((clamped + 5).coerceAtMost(maxDur)) }
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Tambah", tint = LvngCrimsonBright, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun MacroToolbarIconButton(
    icon: ImageVector,
    label: String?,
    tint: Color,
    onClick: () -> Unit,
    tag: String
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF2F1245))
            .border(1.dp, LvngCrimson.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag(tag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label ?: "Aksi",
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        if (label != null) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun MacroSmallSquareButton(
    icon: ImageVector,
    onClick: () -> Unit,
    tag: String
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF2F1245))
            .border(1.dp, LvngCrimson.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun DpadArrowButton(
    icon: ImageVector,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(26.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF2F1245))
            .clickable(onClick = onClick)
    ) {
        Icon(icon, contentDescription = null, tint = LvngCrimsonBright, modifier = Modifier.size(16.dp))
    }
}

@Composable
fun MacroRuntimeTriggerCircle(
    triggerName: String,
    isPressed: Boolean,
    modifier: Modifier = Modifier
) {
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1f,
        animationSpec = tween(70),
        label = "macroScale"
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(86.dp)
            .scale(scale)
            .clip(CircleShape)
            .background(if (isPressed) LvngCrimson.copy(alpha = 0.28f) else Color(0x14000000))
            .border(
                width = if (isPressed) 2.4.dp else 1.5.dp,
                color = if (isPressed) LvngCrimsonBright else Color.White.copy(alpha = 0.80f),
                shape = CircleShape
            )
    ) {
        Text(
            text = triggerName,
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            fontWeight = FontWeight.Bold
        )
    }
}
