package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.AppLanguage
import com.example.model.GameProfile
import com.example.model.isFreeFireFamilyPackage
import com.example.ui.theme.LvngAmber
import com.example.ui.theme.LvngBorderSubtle
import com.example.ui.theme.LvngCrimson
import com.example.ui.theme.LvngElevated
import com.example.ui.theme.LvngTextPrimary
import com.example.ui.theme.LvngTextSecondary
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun GameLaunchSlideSheet(
    game: GameProfile?,
    userTokens: Int,
    language: AppLanguage,
    onDismiss: () -> Unit,
    onSlideLaunchConfirmed: (GameProfile) -> Unit,
    onOpenGraphicsEngine: (GameProfile) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val isId = language == AppLanguage.ID
    var activeGame by remember { mutableStateOf<GameProfile?>(null) }
    if (game != null) {
        activeGame = game
    }

    if (game != null) {
        BackHandler(onBack = onDismiss)
    }

    AnimatedVisibility(
        visible = game != null,
        enter = fadeIn(tween(240)),
        exit = fadeOut(tween(200)),
        modifier = modifier.fillMaxSize()
    ) {
        val currentGame = activeGame ?: return@AnimatedVisibility
        val hasEnoughTokens = userTokens >= com.example.model.GAME_LAUNCH_TOKEN_COST
        var dragProgress by remember(currentGame.packageName, userTokens) { mutableFloatStateOf(0f) }
        var isDragging by remember(currentGame.packageName, userTokens) { mutableStateOf(false) }
        var triggered by remember(currentGame.packageName, userTokens) { mutableStateOf(false) }

        val animatedProgress by animateFloatAsState(
            targetValue = dragProgress,
            animationSpec = if (isDragging) tween(0) else spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "launch_slide_progress"
        )

        Box(
            contentAlignment = Alignment.BottomCenter,
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.68f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .animateEnterExit(
                        enter = slideInVertically(
                            initialOffsetY = { it },
                            animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing)
                        ),
                        exit = slideOutVertically(
                            targetOffsetY = { it },
                            animationSpec = tween(durationMillis = 220)
                        )
                    )
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .background(Color(0xFF100B18))
                    .border(
                        width = 1.dp,
                        color = LvngBorderSubtle,
                        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                // Top handle bar
                Box(
                    modifier = Modifier
                        .width(42.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.28f))
                )

                Spacer(modifier = Modifier.height(14.dp))

                // Top Game Banner Card matching Screenshot 2: Left (Name + Package), Center (Circular Logo), Right (Mode Game / Balance)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(104.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFF191324))
                        .border(1.dp, LvngBorderSubtle, RoundedCornerShape(20.dp))
                ) {
                    if (currentGame.iconBitmap != null) {
                        Image(
                            bitmap = currentGame.iconBitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            alpha = 0.22f,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        Color(0xE0140E1F),
                                        Color(0xAA1D132B),
                                        Color(0xE0140E1F)
                                    )
                                )
                            )
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 18.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.Start
                        ) {
                            Text(
                                text = currentGame.appName,
                                style = MaterialTheme.typography.titleMedium,
                                color = LvngTextPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("launch_sheet_game_name")
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = currentGame.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = LvngTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("launch_sheet_game_package")
                            )
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        if (currentGame.iconBitmap != null) {
                            Image(
                                bitmap = currentGame.iconBitmap,
                                contentDescription = currentGame.appName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(62.dp)
                                    .clip(CircleShape)
                                    .border(1.5.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                            )
                        } else {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(62.dp)
                                    .clip(CircleShape)
                                    .background(LvngElevated)
                                    .border(1.5.dp, LvngCrimson.copy(alpha = 0.55f), CircleShape)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.SportsEsports,
                                    contentDescription = currentGame.appName,
                                    tint = LvngCrimson,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.End
                        ) {
                            Text(
                                text = "Mode Game",
                                style = MaterialTheme.typography.titleMedium,
                                color = LvngTextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Balance",
                                style = MaterialTheme.typography.bodySmall,
                                color = LvngTextSecondary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // BALANCE Card ONLY (Competitive removed per user request) styled in Nova Purple
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(com.example.ui.theme.LvngCrimsonDark.copy(alpha = 0.72f))
                        .border(1.dp, LvngCrimson.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
                        .padding(vertical = 18.dp, horizontal = 16.dp)
                        .testTag("launch_balance_mode_card")
                ) {
                    // Half-filled purple Balance circle icon matching Screenshot 2
                    androidx.compose.foundation.Canvas(modifier = Modifier.size(44.dp)) {
                        val strokePx = 2.6.dp.toPx()
                        val radius = (size.minDimension - strokePx) / 2f
                        drawArc(
                            color = com.example.ui.theme.LvngCrimsonBright,
                            startAngle = 0f,
                            sweepAngle = 180f,
                            useCenter = true,
                            topLeft = androidx.compose.ui.geometry.Offset(strokePx / 2f, strokePx / 2f),
                            size = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f)
                        )
                        drawCircle(
                            color = com.example.ui.theme.LvngCrimsonBright,
                            radius = radius,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokePx)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = "Balance",
                        style = MaterialTheme.typography.titleMedium,
                        color = LvngTextPrimary,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(com.example.ui.theme.LvngCrimsonBright)
                            .padding(horizontal = 14.dp, vertical = 4.dp)
                            .testTag("launch_balance_token_cost")
                    ) {
                        Text(
                            text = "${com.example.model.GAME_LAUNCH_TOKEN_COST} Token",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFF140422),
                            fontWeight = FontWeight.ExtraBold
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = if (hasEnoughTokens) {
                            "Token kamu: $userTokens Token"
                        } else {
                            "Token kamu: $userTokens (Kurang! Butuh ${com.example.model.GAME_LAUNCH_TOKEN_COST} Token)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (hasEnoughTokens) com.example.ui.theme.LvngCrimsonSoft else LvngAmber,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (isFreeFireFamilyPackage(currentGame.packageName)) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF211334))
                            .border(1.dp, LvngCrimson.copy(alpha = 0.72f), RoundedCornerShape(16.dp))
                            .clickable { onOpenGraphicsEngine(currentGame) }
                            .testTag("open_graphics_engine_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Tune,
                            contentDescription = "Pengaturan Grafik",
                            tint = com.example.ui.theme.LvngCrimsonBright,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "PENGATURAN GRAFIK",
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Bottom Slide-to-Open Track ("Geser untuk Membuka") with purple capsule & 3 triangles ▶▶▶
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(62.dp)
                        .clip(RoundedCornerShape(31.dp))
                        .background(Color(0xFF171220))
                        .border(1.dp, Color(0xFF332642), RoundedCornerShape(31.dp))
                        .testTag("launch_slide_track")
                ) {
                    val density = LocalDensity.current
                    val thumbWidth = 98.dp
                    val trackWidthPx = constraints.maxWidth.toFloat()
                    val thumbWidthPx = with(density) { thumbWidth.toPx() }
                    val maxDragPx = (trackWidthPx - thumbWidthPx - with(density) { 10.dp.toPx() }).coerceAtLeast(1f)
                    val offsetXPx = (animatedProgress * maxDragPx).roundToInt()

                    Text(
                        text = if (isId) "Geser untuk Membuka" else "Slide to Launch",
                        style = MaterialTheme.typography.titleSmall,
                        color = LvngTextSecondary,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(start = 66.dp)
                            .alpha((1f - animatedProgress * 1.4f).coerceIn(0f, 1f))
                    )

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 5.dp)
                            .offset { IntOffset(offsetXPx, 0) }
                            .width(thumbWidth)
                            .height(52.dp)
                            .clip(RoundedCornerShape(26.dp))
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        LvngCrimson,
                                        com.example.ui.theme.LvngCrimsonBright
                                    )
                                )
                            )
                            .pointerInput(currentGame.packageName, maxDragPx, userTokens) {
                                detectHorizontalDragGestures(
                                    onDragStart = {
                                        isDragging = true
                                    },
                                    onHorizontalDrag = { change, dragAmount ->
                                        change.consume()
                                        if (!triggered) {
                                            val next = ((dragProgress * maxDragPx + dragAmount) / maxDragPx)
                                                .coerceIn(0f, 1f)
                                            dragProgress = next
                                            if (next >= 0.80f) {
                                                triggered = true
                                                dragProgress = if (hasEnoughTokens) 1f else 0f
                                                isDragging = false
                                                onSlideLaunchConfirmed(currentGame)
                                            }
                                        }
                                    },
                                    onDragEnd = {
                                        isDragging = false
                                        if (!triggered) {
                                            dragProgress = 0f
                                        }
                                    },
                                    onDragCancel = {
                                        isDragging = false
                                        if (!triggered) {
                                            dragProgress = 0f
                                        }
                                    }
                                )
                            }
                            .testTag("launch_slide_thumb")
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy((-6).dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            repeat(3) {
                                Icon(
                                    imageVector = Icons.Filled.PlayArrow,
                                    contentDescription = if (it == 0) "Geser ke kanan untuk membuka game" else null,
                                    tint = Color(0xFF140422),
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }
}

/**
 * Animated circular LVNG bubble transition:
 * Pops out large at screen center -> smoothly glides to the left edge while shrinking to compact bubble size.
 */
@Composable
fun LvngBubblePopOutOverlay(
    visible: Boolean,
    onAnimationComplete: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!visible) return

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val heightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        val baseSizeDp = 96.dp
        val baseSizePx = with(density) { baseSizeDp.toPx() }
        val startCenterX = widthPx / 2f
        val startCenterY = heightPx / 2f
        val targetCenterX = with(density) { 25.dp.toPx() }
        val targetCenterY = heightPx * 0.36f + with(density) { 21.dp.toPx() }

        val alphaProgress = remember { Animatable(0f) }
        val popProgress = remember { Animatable(0f) }
        val moveProgress = remember { Animatable(0f) }

        LaunchedEffect(Unit) {
            alphaProgress.snapTo(0f)
            popProgress.snapTo(0f)
            moveProgress.snapTo(0f)
            val fadeJob = launch {
                alphaProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
                )
            }
            popProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
            fadeJob.join()
            kotlinx.coroutines.delay(50L)
            moveProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 520,
                    easing = androidx.compose.animation.core.CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
                )
            )
            onAnimationComplete()
        }

        val currentScale = if (moveProgress.value <= 0f) {
            0.35f + (1.16f - 0.35f) * popProgress.value
        } else {
            1.16f + (0.4375f - 1.16f) * moveProgress.value
        }

        val currentCenterX = startCenterX + (targetCenterX - startCenterX) * moveProgress.value
        val currentCenterY = startCenterY + (targetCenterY - startCenterY) * moveProgress.value

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .offset {
                    IntOffset(
                        (currentCenterX - baseSizePx / 2f).roundToInt(),
                        (currentCenterY - baseSizePx / 2f).roundToInt()
                    )
                }
                .size(baseSizeDp)
                .alpha(alphaProgress.value)
                .scale(currentScale)
                .shadow(18.dp, CircleShape, ambientColor = LvngCrimson, spotColor = LvngCrimson)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF4A126B), Color(0xFF0A0510))
                    )
                )
                .border(2.5.dp, LvngCrimson, CircleShape)
                .padding(8.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.lvng_space_logo),
                contentDescription = "Nova Bubble Pop Out",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
            )
        }
    }
}

@Composable
fun ShizukuNotReadyDialog(
    isInstalled: Boolean,
    isRunning: Boolean,
    isPermissionGranted: Boolean,
    onRequestPermission: () -> Unit,
    onOpenShizuku: () -> Unit,
    onOpenActivationPage: (() -> Unit)? = null,
    onRecheck: () -> Unit,
    onDismiss: () -> Unit
) {
    val titleText = when {
        !isRunning -> "AKTIVASI BELUM SIAP"
        !isPermissionGranted -> "SHIZUKU BELUM DIIZINKAN"
        else -> "AKTIVASI SIAP"
    }
    val bodyText = when {
        !isInstalled -> "Shizuku belum terpasang dan Via Nova Touch belum terhubung. Aktifkan lewat Halaman Aktivasi (Via Nova Touch / Shizuku) dulu sebelum membuka game."
        !isRunning -> "Aktifkan Shizuku atau hubungkan Via Nova Touch (Wireless Debugging mandiri) agar kontrol sentuhan & Macro bisa berjalan di dalam game."
        !isPermissionGranted -> "Shizuku sudah nyala, tinggal pencet Izinkan di bawah atau gunakan Via Nova Touch di halaman Aktivasi."
        else -> "Layanan aktivasi sudah aktif & siap dipake."
    }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF131518),
        titleContentColor = LvngTextPrimary,
        textContentColor = LvngTextSecondary,
        title = {
            Text(
                text = titleText,
                style = MaterialTheme.typography.titleMedium,
                color = LvngCrimson,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = bodyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = LvngTextSecondary
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF1D2024))
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = if (isRunning) "Shizuku: Nyala" else "Shizuku: Mati",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isRunning) Color(0xFF34D399) else LvngCrimson
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF1D2024))
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = if (isPermissionGranted) "Izin: OK" else "Izin: Belum",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isPermissionGranted) Color(0xFF34D399) else LvngAmber
                        )
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.Button(
                onClick = {
                    if (isRunning && !isPermissionGranted) {
                        onRequestPermission()
                    } else if (onOpenActivationPage != null) {
                        onOpenActivationPage()
                    } else {
                        onOpenShizuku()
                    }
                },
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = LvngCrimson),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("shizuku_gate_action_button")
            ) {
                Text(
                    text = when {
                        isRunning && !isPermissionGranted -> "Izinkan Shizuku"
                        onOpenActivationPage != null -> "Buka Aktivasi"
                        isInstalled -> "Buka Shizuku"
                        else -> "Cek Lagi"
                    },
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                androidx.compose.material3.TextButton(
                    onClick = onRecheck,
                    modifier = Modifier.testTag("shizuku_gate_recheck_button")
                ) {
                    Text("Cek Lagi", color = LvngTextPrimary)
                }
                androidx.compose.material3.TextButton(onClick = onDismiss) {
                    Text("Tutup", color = LvngTextSecondary)
                }
            }
        }
    )
}
