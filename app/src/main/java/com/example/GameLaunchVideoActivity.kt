package com.example

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.overlay.LvngRuntimeBus
import com.example.ui.theme.LvngBorderSubtle
import com.example.ui.theme.LvngCrimson
import com.example.ui.theme.LvngCrimsonBright
import com.example.ui.theme.LvngCrimsonSoft
import com.example.ui.theme.LvngSpaceTheme
import com.example.ui.theme.LvngTextPrimary
import com.example.ui.theme.LvngTextSecondary
import com.example.ui.theme.LvngVoid
import com.example.ui.theme.RajdhaniFontFamily
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class GameLaunchVideoActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_GAME_PACKAGE = "extra_game_package"
        private const val EXTRA_GAME_NAME = "extra_game_name"
        private const val LAUNCH_SPLASH_DURATION_MS = 2_100L
        private const val SAFETY_TIMEOUT_MS = 6_000L

        fun launch(context: Context, packageName: String, gameName: String) {
            val intent = Intent(context, GameLaunchVideoActivity::class.java).apply {
                putExtra(EXTRA_GAME_PACKAGE, packageName)
                putExtra(EXTRA_GAME_NAME, gameName)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
        }
    }

    private val launchedTarget = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        LvngRuntimeBus.update { it.copy(isLaunchVideoPlaying = true) }

        val targetPackage = intent.getStringExtra(EXTRA_GAME_PACKAGE).orEmpty()
        val targetGameName = intent.getStringExtra(EXTRA_GAME_NAME).orEmpty().ifBlank { "Nova Touch" }

        setContent {
            LvngSpaceTheme {
                BackHandler {
                    launchTargetGameAndFinish(targetPackage)
                }
                LaunchedEffect(Unit) {
                    delay(SAFETY_TIMEOUT_MS)
                    launchTargetGameAndFinish(targetPackage)
                }
                NovaGameLaunchScreen(
                    gameName = targetGameName,
                    durationMs = LAUNCH_SPLASH_DURATION_MS,
                    onFinished = {
                        launchTargetGameAndFinish(targetPackage)
                    },
                    onSkip = {
                        launchTargetGameAndFinish(targetPackage)
                    }
                )
            }
        }
    }

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun launchTargetGameAndFinish(targetPackage: String) {
        if (!launchedTarget.compareAndSet(false, true)) return
        LvngRuntimeBus.update { it.copy(isLaunchVideoPlaying = false) }
        if (targetPackage.isNotBlank()) {
            val launchIntent = packageManager.getLaunchIntentForPackage(targetPackage)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launchIntent != null) {
                runCatching { startActivity(launchIntent) }
            }
        }
        finish()
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, android.R.anim.fade_out)
        } else {
            overridePendingTransition(0, android.R.anim.fade_out)
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
    }

    override fun onDestroy() {
        super.onDestroy()
        LvngRuntimeBus.update { it.copy(isLaunchVideoPlaying = false) }
    }
}

@Composable
private fun NovaGameLaunchScreen(
    gameName: String,
    durationMs: Long,
    onFinished: () -> Unit,
    onSkip: () -> Unit
) {
    val emblemScale = remember { Animatable(0.84f) }
    val emblemAlpha = remember { Animatable(0f) }
    val glowAlpha = remember { Animatable(0f) }
    val sheenProgress = remember { Animatable(-0.6f) }
    val textAlpha = remember { Animatable(0f) }
    val textSlideY = remember { Animatable(14f) }
    val bootProgress = remember { Animatable(0f) }

    val infiniteTransition = rememberInfiniteTransition(label = "nova_launch_orbit")
    val haloAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "nova_halo_angle"
    )

    LaunchedEffect(Unit) {
        coroutineScope {
            launch { emblemAlpha.animateTo(1f, tween(300, easing = FastOutSlowInEasing)) }
            launch {
                emblemScale.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
            launch { glowAlpha.animateTo(1f, tween(450, easing = FastOutSlowInEasing)) }
            launch {
                delay(180L)
                sheenProgress.animateTo(1.6f, tween(650, easing = FastOutSlowInEasing))
            }
            launch {
                delay(120L)
                launch { textAlpha.animateTo(1f, tween(320, easing = FastOutSlowInEasing)) }
                launch { textSlideY.animateTo(0f, tween(340, easing = FastOutSlowInEasing)) }
            }
            launch {
                delay(100L)
                bootProgress.animateTo(
                    1f,
                    tween(durationMillis = (durationMs - 220L).coerceAtLeast(800L).toInt(), easing = FastOutSlowInEasing)
                )
            }
        }
        delay(120L)
        onFinished()
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF210A38),
                        Color(0xFF0E0518),
                        LvngVoid
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("nova_game_launch_splash")
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.44f
            val bloomRadius = size.minDimension * 0.52f

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        LvngCrimson.copy(alpha = 0.28f * glowAlpha.value),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = bloomRadius
                ),
                radius = bloomRadius,
                center = Offset(cx, cy)
            )

            val orbitR = 66.dp.toPx() * emblemScale.value
            rotate(degrees = haloAngle, pivot = Offset(cx, cy)) {
                drawArc(
                    brush = Brush.sweepGradient(
                        0.0f to Color.Transparent,
                        0.45f to LvngCrimsonBright.copy(alpha = 0.65f * emblemAlpha.value),
                        0.7f to Color.Transparent
                    ),
                    startAngle = 0f,
                    sweepAngle = 220f,
                    useCenter = false,
                    topLeft = Offset(cx - orbitR, cy - orbitR),
                    size = Size(orbitR * 2f, orbitR * 2f),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 32.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(96.dp)
                    .scale(emblemScale.value)
                    .alpha(emblemAlpha.value)
                    .clip(RoundedCornerShape(26.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(Color(0xFF280E42), Color(0xFF12081E))
                        )
                    )
                    .border(
                        width = 1.4.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.25f),
                                LvngCrimsonBright.copy(alpha = 0.7f),
                                Color.White.copy(alpha = 0.1f)
                            )
                        ),
                        shape = RoundedCornerShape(26.dp)
                    )
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_nova_logo),
                    contentDescription = "Nova Touch",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(26.dp))
                )

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val p = sheenProgress.value
                    if (p in -0.55f..1.55f) {
                        val startX = size.width * p
                        drawLine(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.White.copy(alpha = 0.24f),
                                    Color.Transparent
                                ),
                                start = Offset(startX - size.width * 0.28f, 0f),
                                end = Offset(startX + size.width * 0.28f, size.height)
                            ),
                            start = Offset(startX - size.width * 0.12f, -12f),
                            end = Offset(startX + size.width * 0.12f, size.height + 12f),
                            strokeWidth = size.width * 0.26f
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.graphicsLayer {
                    alpha = textAlpha.value
                    translationY = textSlideY.value
                }
            ) {
                Text(
                    text = "Nova Touch",
                    fontFamily = RajdhaniFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 28.sp,
                    letterSpacing = 4.sp,
                    color = LvngTextPrimary
                )

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "NOVA ENGINE",
                        style = MaterialTheme.typography.labelSmall,
                        color = LvngCrimsonSoft,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.6.sp
                    )
                    Text(
                        text = "•",
                        style = MaterialTheme.typography.labelSmall,
                        color = LvngTextSecondary
                    )
                    Text(
                        text = "Membuka $gameName",
                        style = MaterialTheme.typography.labelMedium,
                        color = LvngTextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Box(
                    modifier = Modifier
                        .width(196.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF251538))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(bootProgress.value.coerceIn(0f, 1f))
                            .height(3.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(LvngCrimson, LvngCrimsonBright)
                                )
                            )
                    )
                }
            }
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xCC160C24))
                .border(1.dp, LvngBorderSubtle, RoundedCornerShape(20.dp))
                .clickable(onClick = onSkip)
                .padding(horizontal = 18.dp, vertical = 12.dp)
                .testTag("launch_video_skip_button")
        ) {
            Text(
                text = stringResource(id = R.string.launch_video_skip),
                style = MaterialTheme.typography.labelLarge,
                color = LvngTextPrimary,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
