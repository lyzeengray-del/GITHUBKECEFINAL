package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.SensiSessionPhase
import com.example.model.SensitivityConfig
import com.example.model.SensitivityMath
import com.example.model.SensitivityNode
import com.example.overlay.OverlayRuntimeState
import com.example.ui.theme.LvngBorderSubtle
import com.example.ui.theme.LvngCrimson
import com.example.ui.theme.LvngCrimsonBright
import com.example.ui.theme.LvngCrimsonSoft
import com.example.ui.theme.LvngAmber
import com.example.ui.theme.LvngEmerald
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

private data class CameraRadiusPreset(
    val label: String,
    val radiusDp: Int
)

private val CAMERA_RADIUS_PRESETS = listOf(
    CameraRadiusPreset("Kecil", 45),
    CameraRadiusPreset("Sedang", 55),
    CameraRadiusPreset("Besar", 70)
)

@Composable
fun SensitivityEditorOverlay(
    sensitivityConfig: SensitivityConfig,
    onUpdateConfig: (SensitivityConfig) -> Unit,
    onSave: (SensitivityConfig) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedNodeId by remember {
        mutableStateOf(
            sensitivityConfig.nodes.firstOrNull()?.id
        )
    }
    var settingsTargetNodeId by remember { mutableStateOf<String?>(null) }

    val latestConfig by rememberUpdatedState(sensitivityConfig)
    val latestOnUpdate by rememberUpdatedState(onUpdateConfig)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0x66000000))
    ) {
        val screenW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val screenH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val density = LocalDensity.current

        val selectedNode = selectedNodeId?.let { id ->
            sensitivityConfig.nodes.find { it.id == id }
        }
        val selectedOffset: Offset? = selectedNode?.let {
            Offset(it.xFraction * screenW, it.yFraction * screenH)
        }

        // Layer 1: Full-screen interactive drag canvas for localized Camera Area Sensitivity circles
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(screenW, screenH) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val cfg = latestConfig

                        val hitNode = cfg.nodes
                            .map { node ->
                                val cx = node.xFraction * screenW
                                val cy = node.yFraction * screenH
                                val hitR = with(density) {
                                    (SensitivityMath.clampRadiusDp(node.radiusDp) + 10).dp.toPx()
                                }
                                Triple(node, hypot(down.position.x - cx, down.position.y - cy), hitR)
                            }
                            .filter { it.second <= it.third }
                            .minByOrNull { it.second }
                            ?.first

                        if (hitNode != null) {
                            down.consume()
                            selectedNodeId = hitNode.id

                            val startCenter = Offset(
                                hitNode.xFraction * screenW,
                                hitNode.yFraction * screenH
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
                                val newX = (newCenter.x / screenW).coerceIn(0.05f, 0.95f)
                                val newY = (newCenter.y / screenH).coerceIn(0.06f, 0.94f)
                                val currentCfg = latestConfig
                                latestOnUpdate(
                                    currentCfg.copy(
                                        globalEnabled = false,
                                        nodes = currentCfg.nodes.map { n ->
                                            if (n.id == hitNode.id) {
                                                n.copy(xFraction = newX, yFraction = newY)
                                            } else n
                                        }
                                    )
                                )
                            }
                        }
                    }
                }
        ) {
            // Alignment crosshair lines passing through selected Sensitivity node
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

            // Localized Camera Area circles (reflecting exact runtime diameter)
            sensitivityConfig.nodes.forEach { node ->
                val isSelected = selectedNodeId == node.id
                val clampedRadiusDp = SensitivityMath.clampRadiusDp(node.radiusDp)
                val radiusPx = with(density) { clampedRadiusDp.dp.toPx() }.roundToInt()
                val centerX = (node.xFraction * screenW).roundToInt()
                val centerY = (node.yFraction * screenH).roundToInt()

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .offset { IntOffset(centerX - radiusPx, centerY - radiusPx) }
                        .size((clampedRadiusDp * 2).dp)
                        .clip(CircleShape)
                        .background(if (isSelected) LvngCrimson.copy(alpha = 0.24f) else Color(0x18000000))
                        .border(
                            width = if (isSelected) 2.2.dp else 1.5.dp,
                            color = if (isSelected) LvngCrimsonBright else Color.White.copy(alpha = 0.85f),
                            shape = CircleShape
                        )
                        .testTag("sensi_node_${node.id}")
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = node.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${formatSensi(node.sensitivityX)}x/${formatSensi(node.sensitivityY)}y",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) LvngCrimsonSoft else Color.White.copy(alpha = 0.78f),
                            fontSize = 9.sp
                        )
                    }
                }
            }
        }

        // Layer 2: Top Floating Sensitivity Booster Toolbar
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // + SENSI button (adds localized Camera Area circle)
                SensiToolbarIconButton(
                    icon = Icons.Filled.Tune,
                    label = "+SENSI",
                    tint = Color.White,
                    onClick = {
                        val nextIdx = sensitivityConfig.nodes.size + 1
                        val newNode = SensitivityNode(
                            id = "sensi_${System.currentTimeMillis()}_$nextIdx",
                            name = "Sensi$nextIdx",
                            xFraction = (0.74f - ((nextIdx - 1) % 3) * 0.14f).coerceIn(0.20f, 0.88f),
                            yFraction = 0.44f,
                            sensitivityX = SensitivityMath.DEFAULT_SENSITIVITY,
                            sensitivityY = SensitivityMath.DEFAULT_SENSITIVITY,
                            accelerationEnabled = false,
                            radiusDp = SensitivityMath.DEFAULT_NODE_RADIUS_DP
                        )
                        onUpdateConfig(
                            sensitivityConfig.copy(
                                globalEnabled = false,
                                nodes = sensitivityConfig.nodes + newNode
                            )
                        )
                        selectedNodeId = newNode.id
                    },
                    tag = "sensi_add_node_button"
                )

                // Settings shortcut (opens settings of selected node, or explicitly creates Sensi1 on click if empty)
                SensiToolbarIconButton(
                    icon = Icons.Filled.Settings,
                    label = "ATUR",
                    tint = Color.White,
                    onClick = {
                        val target = selectedNode ?: sensitivityConfig.nodes.firstOrNull()
                        if (target != null) {
                            selectedNodeId = target.id
                            settingsTargetNodeId = target.id
                        } else {
                            val newNode = SensitivityNode(
                                id = "sensi_${System.currentTimeMillis()}_1",
                                name = "Sensi1",
                                xFraction = 0.74f,
                                yFraction = 0.44f,
                                sensitivityX = SensitivityMath.DEFAULT_SENSITIVITY,
                                sensitivityY = SensitivityMath.DEFAULT_SENSITIVITY,
                                accelerationEnabled = false,
                                radiusDp = SensitivityMath.DEFAULT_NODE_RADIUS_DP
                            )
                            onUpdateConfig(
                                sensitivityConfig.copy(
                                    globalEnabled = false,
                                    nodes = listOf(newNode)
                                )
                            )
                            selectedNodeId = newNode.id
                            settingsTargetNodeId = newNode.id
                        }
                    },
                    tag = "sensi_toolbar_settings_button"
                )

                // Toggle internal Diagnostics overlay
                SensiToolbarIconButton(
                    icon = Icons.Filled.Info,
                    label = "DIAG",
                    tint = if (sensitivityConfig.diagnosticsVisible) LvngCrimsonSoft else Color(0xFFB8BFC7),
                    onClick = {
                        onUpdateConfig(
                            sensitivityConfig.copy(
                                globalEnabled = false,
                                diagnosticsVisible = !sensitivityConfig.diagnosticsVisible
                            )
                        )
                    },
                    tag = "sensi_toolbar_diag_button"
                )

                // CANCEL (X)
                SensiToolbarIconButton(
                    icon = Icons.Filled.Close,
                    label = null,
                    tint = Color.White,
                    onClick = onCancel,
                    tag = "sensi_cancel_button"
                )

                // SAVE (✓)
                SensiToolbarIconButton(
                    icon = Icons.Filled.Check,
                    label = null,
                    tint = LvngCrimsonBright,
                    onClick = {
                        val clean = sensitivityConfig.copy(globalEnabled = false)
                        onSave(clean.copy(isActive = clean.hasAnyRule()))
                    },
                    tag = "sensi_save_button"
                )
            }

            if (sensitivityConfig.nodes.isEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Tap +SENSI lalu taruh di area geser kamera kosong (hindari HUD/Joystick)",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFD6B8E6),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
            }

            // Second row: Selected Node + Delete + Settings Gear + 4-way D-Pad
            selectedNode?.let { sel ->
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

                    // Delete selected node
                    SensiSmallSquareButton(
                        icon = Icons.Filled.Delete,
                        onClick = {
                            val remaining = sensitivityConfig.nodes.filterNot { it.id == sel.id }
                            onUpdateConfig(
                                sensitivityConfig.copy(
                                    globalEnabled = false,
                                    nodes = remaining
                                )
                            )
                            selectedNodeId = remaining.firstOrNull()?.id
                            if (settingsTargetNodeId == sel.id) settingsTargetNodeId = null
                        },
                        tag = "sensi_delete_node"
                    )

                    // Open Pengaturan Sensi modal
                    SensiSmallSquareButton(
                        icon = Icons.Filled.Settings,
                        onClick = { settingsTargetNodeId = sel.id },
                        tag = "sensi_node_settings_button"
                    )

                    // 4-way D-Pad fine adjustment
                    val nudgeStepX = 4f / screenW
                    val nudgeStepY = 4f / screenH
                    val nudgeNode: (Float, Float) -> Unit = { dx, dy ->
                        onUpdateConfig(
                            sensitivityConfig.copy(
                                globalEnabled = false,
                                nodes = sensitivityConfig.nodes.map { n ->
                                    if (n.id == sel.id) {
                                        n.copy(
                                            xFraction = (n.xFraction + dx).coerceIn(0.05f, 0.95f),
                                            yFraction = (n.yFraction + dy).coerceIn(0.06f, 0.94f)
                                        )
                                    } else n
                                }
                            )
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        SensiDpadArrowButton(Icons.Filled.KeyboardArrowUp) { nudgeNode(0f, -nudgeStepY) }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SensiDpadArrowButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft) { nudgeNode(-nudgeStepX, 0f) }
                            SensiDpadArrowButton(Icons.AutoMirrored.Filled.KeyboardArrowRight) { nudgeNode(nudgeStepX, 0f) }
                        }
                        SensiDpadArrowButton(Icons.Filled.KeyboardArrowDown) { nudgeNode(0f, nudgeStepY) }
                    }
                }
            }
        }

        // Layer 3: Sensitivity Booster Settings Modal
        val modalTargetNode = settingsTargetNodeId?.let { id ->
            sensitivityConfig.nodes.find { it.id == id }
        }

        AnimatedVisibility(
            visible = modalTargetNode != null,
            enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.95f, animationSpec = tween(180)),
            exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.96f, animationSpec = tween(150)),
            modifier = Modifier.fillMaxSize()
        ) {
            if (modalTargetNode != null) {
                SensitivitySettingsModal(
                    nodeId = modalTargetNode.id,
                    titleName = modalTargetNode.name,
                    initialSensX = modalTargetNode.sensitivityX,
                    initialSensY = modalTargetNode.sensitivityY,
                    initialAcceleration = modalTargetNode.accelerationEnabled,
                    initialRadiusDp = modalTargetNode.radiusDp,
                    initialDiagnosticsVisible = sensitivityConfig.diagnosticsVisible,
                    onDismiss = { settingsTargetNodeId = null },
                    onSave = { sensX, sensY, accel, radiusDp, diagVisible ->
                        val updatedNodes = sensitivityConfig.nodes.map { n ->
                            if (n.id == modalTargetNode.id) {
                                n.copy(
                                    sensitivityX = SensitivityMath.clampSensitivity(sensX),
                                    sensitivityY = SensitivityMath.clampSensitivity(sensY),
                                    accelerationEnabled = accel,
                                    radiusDp = SensitivityMath.clampRadiusDp(radiusDp)
                                )
                            } else n
                        }
                        onUpdateConfig(
                            sensitivityConfig.copy(
                                nodes = updatedNodes,
                                globalEnabled = false,
                                diagnosticsVisible = diagVisible
                            )
                        )
                        settingsTargetNodeId = null
                    }
                )
            }
        }
    }
}

@Composable
fun SensitivitySettingsModal(
    nodeId: String,
    titleName: String,
    initialSensX: Float,
    initialSensY: Float,
    initialAcceleration: Boolean,
    initialRadiusDp: Int,
    initialDiagnosticsVisible: Boolean,
    onDismiss: () -> Unit,
    onSave: (
        sensX: Float,
        sensY: Float,
        accel: Boolean,
        radiusDp: Int,
        diagVisible: Boolean
    ) -> Unit,
    modifier: Modifier = Modifier
) {
    var sensY by remember(nodeId) { mutableFloatStateOf(SensitivityMath.clampSensitivity(initialSensY)) }
    var sensX by remember(nodeId) { mutableFloatStateOf(SensitivityMath.clampSensitivity(initialSensX)) }
    var accelerationEnabled by remember(nodeId) { mutableStateOf(initialAcceleration) }
    var radiusDp by remember(nodeId) { mutableIntStateOf(SensitivityMath.clampRadiusDp(initialRadiusDp)) }
    var diagnosticsVisible by remember(nodeId) { mutableStateOf(initialDiagnosticsVisible) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xD80A0C0E))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .padding(horizontal = 16.dp, vertical = 18.dp)
            .testTag("sensi_settings_modal")
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF101316))
                .border(1.2.dp, LvngCrimson.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(horizontal = 18.dp, vertical = 18.dp)
        ) {
            // Fixed Title + Description
            Text(
                text = "Sensitivity Booster — $titleName",
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Memperkuat kecepatan geser kamera khusus pada Area Kamera ini (1.0x sentuhan asli hingga 3.0x boost maksimal) tanpa mengganggu HUD & joystick.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFA0A7B0),
                lineHeight = 18.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Scrollable Settings Body (fits comfortably in landscape or portrait)
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                // Card 1: Camera Area Circle Size (Kecil | Sedang | Besar)
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF171B1E))
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Ukuran Area Kamera",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${radiusDp * 2}dp",
                            style = MaterialTheme.typography.labelMedium,
                            color = LvngCrimsonSoft,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF111417))
                            .border(1.dp, LvngBorderSubtle, RoundedCornerShape(14.dp))
                    ) {
                        CAMERA_RADIUS_PRESETS.forEach { preset ->
                            val isSelected = radiusDp == preset.radiusDp
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (isSelected) LvngCrimson else Color.Transparent)
                                    .clickable { radiusDp = preset.radiusDp }
                                    .testTag("sensi_radius_${preset.radiusDp}")
                            ) {
                                Text(
                                    text = preset.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (isSelected) Color.White else Color(0xFF8E959E),
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                // Card 2: Sensitivity Y & Sensitivity X Sliders (1.0x .. 3.0x, step 0.1x)
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF171B1E))
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    SensitivityAxisSliderRow(
                        label = "Sensitivity Y:",
                        value = sensY,
                        onValueChange = { sensY = SensitivityMath.clampSensitivity(it) },
                        testTagPrefix = "sensi_y"
                    )

                    SensitivityAxisSliderRow(
                        label = "Sensitivity X:",
                        value = sensX,
                        onValueChange = { sensX = SensitivityMath.clampSensitivity(it) },
                        testTagPrefix = "sensi_x"
                    )

                    Text(
                        text = "1.0x (Asli) – 3.0x (Booster Maks) • Step 0.1x",
                        style = MaterialTheme.typography.bodyMedium,
                        fontStyle = FontStyle.Italic,
                        color = Color(0xFFA0A7B0),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Card 3: Akselerasi Sentuhan
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF171B1E))
                        .clickable { accelerationEnabled = !accelerationEnabled }
                        .padding(horizontal = 16.dp, vertical = 16.dp)
                        .testTag("sensi_acceleration_row")
                ) {
                    Text(
                        text = "Akselerasi Sentuhan",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Medium
                    )

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(if (accelerationEnabled) LvngCrimson else Color.Transparent)
                            .border(
                                width = 2.dp,
                                color = if (accelerationEnabled) LvngCrimsonBright else Color(0xFF8E959E),
                                shape = CircleShape
                            )
                    ) {
                        if (accelerationEnabled) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = "Akselerasi Aktif",
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }

                // Card 4: Diagnostik Internal Overlay
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF171B1E))
                        .clickable { diagnosticsVisible = !diagnosticsVisible }
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .testTag("sensi_diagnostics_row")
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Diagnostik Internal",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Tampilkan delta fisik, delta boost & status injeksi di layar",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF8E959E),
                            fontSize = 11.sp
                        )
                    }

                    LvngRedSwitch(
                        checked = diagnosticsVisible,
                        onCheckedChange = { diagnosticsVisible = it }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Bottom Right Action Buttons: BATAL & SIMPAN (Crimson LVNG Theme)
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A143D)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("sensi_modal_cancel")
                ) {
                    Text(
                        text = "BATAL",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                }

                Button(
                    onClick = {
                        onSave(
                            SensitivityMath.clampSensitivity(sensX),
                            SensitivityMath.clampSensitivity(sensY),
                            accelerationEnabled,
                            SensitivityMath.clampRadiusDp(radiusDp),
                            diagnosticsVisible
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("sensi_modal_save")
                ) {
                    Text(
                        text = "SIMPAN",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun LvngSensitivityDiagnosticsOverlay(
    state: OverlayRuntimeState,
    modifier: Modifier = Modifier
) {
    val diag = state.sensitivityDiagnostics
    val phaseColor = when (diag.sessionState) {
        SensiSessionPhase.ACTIVE -> LvngEmerald
        SensiSessionPhase.STARTING -> LvngAmber
        SensiSessionPhase.ERROR -> LvngCrimsonBright
        else -> Color(0xFFD6DCE2)
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 12.dp, top = 12.dp)
                .widthIn(max = 276.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xD612081C))
                .border(1.dp, LvngCrimson.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .testTag("sensi_diagnostics_overlay")
        ) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "SENSI DIAG (${diag.activeNodeName})",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = diag.sessionState.label,
                    color = phaseColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(
                text = "Sensi: X=${formatSensi(diag.activeSensX)}x Y=${formatSensi(diag.activeSensY)}x" +
                    if (diag.accelEnabled) " +Accel" else "",
                color = LvngCrimsonSoft,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "Start->End: (${diag.startX.roundToInt()},${diag.startY.roundToInt()}) -> (${diag.endX.roundToInt()},${diag.endY.roundToInt()})",
                color = Color(0xFFE0E5EC),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "Delta Fisik: dX=${"%.1f".format(Locale.US, diag.physDeltaX)} dY=${"%.1f".format(Locale.US, diag.physDeltaY)}",
                color = Color(0xFFB8C1CC),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "Delta Boost: dX=${"%.1f".format(Locale.US, diag.transformedDeltaX)} dY=${"%.1f".format(Locale.US, diag.transformedDeltaY)}",
                color = LvngEmerald,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
            val injectLabel = when (diag.injectOk) {
                true -> "OK"
                false -> "GAGAL"
                null -> "-"
            }
            Text(
                text = "Injeksi: $injectLabel | ${diag.injectStatus} (m=${diag.moveCount}, r=${diag.recenterCount})",
                color = if (diag.injectOk == false) LvngCrimsonBright else Color(0xFFD6DCE2),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
            diag.errorDetail?.takeIf { it.isNotBlank() }?.let { err ->
                Text(
                    text = "Err: $err",
                    color = LvngCrimsonBright,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 13.sp
                )
            }
        }
    }
}

@Composable
private fun LvngRedSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 24.dp else 3.dp,
        animationSpec = tween(160),
        label = "redSwitchOffset"
    )
    Box(
        modifier = Modifier
            .size(width = 52.dp, height = 28.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (checked) LvngCrimsonBright else Color(0xFF2B3036))
            .border(
                width = 1.dp,
                color = if (checked) LvngCrimsonSoft else Color(0xFF3E444C),
                shape = RoundedCornerShape(14.dp)
            )
            .clickable { onCheckedChange(!checked) }
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset, y = 3.dp)
                .size(22.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(Color.White)
        )
    }
}

@Composable
private fun SensitivityAxisSliderRow(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    testTagPrefix: String
) {
    val clampedVal = SensitivityMath.clampSensitivity(value)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "${formatSensi(clampedVal)}x",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("${testTagPrefix}_value")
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
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF32144A))
                    .border(1.dp, LvngCrimson.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .clickable {
                        onValueChange(SensitivityMath.stepSensitivity(clampedVal, -SensitivityMath.STEP_SENSITIVITY))
                    }
                    .testTag("${testTagPrefix}_minus")
            ) {
                Icon(
                    imageVector = Icons.Filled.Remove,
                    contentDescription = "Kurangi $label",
                    tint = Color(0xFFD6B8E6),
                    modifier = Modifier.size(20.dp)
                )
            }

            Slider(
                value = clampedVal,
                onValueChange = { onValueChange(SensitivityMath.clampSensitivity(it)) },
                valueRange = SensitivityMath.MIN_SENSITIVITY..SensitivityMath.MAX_SENSITIVITY,
                steps = 19,
                colors = SliderDefaults.colors(
                    thumbColor = LvngCrimsonBright,
                    activeTrackColor = LvngCrimson,
                    inactiveTrackColor = Color(0xFF2C183D)
                ),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp)
                    .testTag("${testTagPrefix}_slider")
            )

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF32144A))
                    .border(1.dp, LvngCrimson.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .clickable {
                        onValueChange(SensitivityMath.stepSensitivity(clampedVal, SensitivityMath.STEP_SENSITIVITY))
                    }
                    .testTag("${testTagPrefix}_plus")
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = "Tambah $label",
                    tint = Color(0xFFD6B8E6),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun SensiToolbarIconButton(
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
            .padding(horizontal = 11.dp, vertical = 8.dp)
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
private fun SensiSmallSquareButton(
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
private fun SensiDpadArrowButton(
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
fun SensitivityRuntimeCircle(
    nodeName: String,
    sensX: Float,
    sensY: Float,
    isPressed: Boolean,
    modifier: Modifier = Modifier
) {
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1f,
        animationSpec = tween(70),
        label = "sensiScale"
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(86.dp)
            .scale(scale)
            .clip(CircleShape)
            .background(if (isPressed) LvngCrimson.copy(alpha = 0.26f) else Color(0x14000000))
            .border(
                width = if (isPressed) 2.4.dp else 1.5.dp,
                color = if (isPressed) LvngCrimsonBright else Color.White.copy(alpha = 0.80f),
                shape = CircleShape
            )
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = nodeName,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "${formatSensi(sensX)}x/${formatSensi(sensY)}y",
                style = MaterialTheme.typography.labelSmall,
                color = if (isPressed) LvngCrimsonSoft else Color.White.copy(alpha = 0.72f),
                fontSize = 9.sp
            )
        }
    }
}

private fun formatSensi(value: Float): String =
    String.format(Locale.US, "%.1f", SensitivityMath.clampSensitivity(value))
