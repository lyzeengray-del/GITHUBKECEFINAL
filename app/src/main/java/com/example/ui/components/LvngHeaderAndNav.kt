package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AppLanguage
import com.example.ui.theme.LvngBorderSubtle
import com.example.ui.theme.LvngCarbon
import com.example.ui.theme.LvngCrimson
import com.example.ui.theme.LvngCrimsonDark
import com.example.ui.theme.LvngTextPrimary
import com.example.ui.theme.LvngTextSecondary

@Composable
fun LvngHomeHeader(
    language: AppLanguage,
    onToggleLanguage: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(id = R.drawable.lvng_space_logo),
                contentDescription = "Nova Touch",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, LvngCrimson.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = "Nova Touch",
                    style = MaterialTheme.typography.titleLarge,
                    color = LvngTextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "NOVA Game Engine",
                    style = MaterialTheme.typography.labelSmall,
                    color = LvngTextSecondary
                )
            }
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .clip(RoundedCornerShape(18.dp))
                .background(LvngCrimsonDark.copy(alpha = 0.7f))
                .border(1.dp, LvngCrimson.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                .clickable(onClick = onToggleLanguage)
                .padding(horizontal = 18.dp, vertical = 7.dp)
                .testTag("language_pill_button")
        ) {
            Text(
                text = language.code,
                style = MaterialTheme.typography.labelLarge,
                color = LvngTextPrimary,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

enum class LvngMainTab(
    val route: String,
    val labelId: String,
    val labelEn: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    GAMES("games", "Mulai Game", "Start Game", Icons.Filled.SportsEsports, Icons.Outlined.SportsEsports),
    TOUCH("touch", "Touch", "Touch", Icons.Filled.TouchApp, Icons.Outlined.TouchApp),
    SETTINGS("settings", "Setelan", "Settings", Icons.Filled.Settings, Icons.Outlined.Settings)
}

@Composable
fun LvngBottomPillBar(
    currentTab: LvngMainTab,
    language: AppLanguage,
    onSelectTab: (LvngMainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(34.dp))
                .background(LvngCarbon)
                .border(1.dp, LvngBorderSubtle, RoundedCornerShape(34.dp))
                .padding(6.dp)
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = 0.82f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
        ) {
            LvngMainTab.entries.forEach { tab ->
                val selected = tab == currentTab
                val label = if (language == AppLanguage.ID) tab.labelId else tab.labelEn
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()

                val pillBgColor by animateColorAsState(
                    targetValue = if (selected) LvngCrimson.copy(alpha = 0.22f) else Color.Transparent,
                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                    label = "tab_pill_bg_${tab.route}"
                )
                val pillBorderColor by animateColorAsState(
                    targetValue = if (selected) LvngCrimson.copy(alpha = 0.55f) else Color.Transparent,
                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                    label = "tab_pill_border_${tab.route}"
                )
                val iconTint by animateColorAsState(
                    targetValue = if (selected) LvngCrimson else LvngTextSecondary,
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                    label = "tab_icon_tint_${tab.route}"
                )
                val horizontalPad by animateDpAsState(
                    targetValue = if (selected) 20.dp else 16.dp,
                    animationSpec = spring(
                        dampingRatio = 0.80f,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    label = "tab_pad_${tab.route}"
                )
                val itemScale by animateFloatAsState(
                    targetValue = when {
                        isPressed -> 0.93f
                        selected -> 1.0f
                        else -> 0.97f
                    },
                    animationSpec = spring(
                        dampingRatio = 0.65f,
                        stiffness = Spring.StiffnessMedium
                    ),
                    label = "tab_scale_${tab.route}"
                )
                val iconScale by animateFloatAsState(
                    targetValue = if (selected) 1.08f else 1.0f,
                    animationSpec = spring(
                        dampingRatio = 0.62f,
                        stiffness = Spring.StiffnessMedium
                    ),
                    label = "tab_icon_scale_${tab.route}"
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = itemScale
                            scaleY = itemScale
                        }
                        .minimumInteractiveComponentSize()
                        .height(48.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(pillBgColor)
                        .border(
                            width = 1.dp,
                            color = pillBorderColor,
                            shape = RoundedCornerShape(28.dp)
                        )
                        .clickable(
                            interactionSource = interactionSource,
                            indication = androidx.compose.material3.ripple(
                                color = LvngCrimson
                            ),
                            onClick = { onSelectTab(tab) }
                        )
                        .padding(horizontal = horizontalPad)
                        .testTag("bottom_tab_${tab.route}")
                ) {
                    Icon(
                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                        contentDescription = label,
                        tint = iconTint,
                        modifier = Modifier
                            .size(22.dp)
                            .graphicsLayer {
                                scaleX = iconScale
                                scaleY = iconScale
                            }
                    )
                    AnimatedVisibility(
                        visible = selected,
                        enter = fadeIn(
                            animationSpec = tween(durationMillis = 200, delayMillis = 40, easing = FastOutSlowInEasing)
                        ) + expandHorizontally(
                            animationSpec = spring(
                                dampingRatio = 0.82f,
                                stiffness = Spring.StiffnessMediumLow
                            ),
                            expandFrom = Alignment.Start
                        ),
                        exit = fadeOut(
                            animationSpec = tween(durationMillis = 130, easing = FastOutSlowInEasing)
                        ) + shrinkHorizontally(
                            animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                            shrinkTowards = Alignment.Start
                        )
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = label,
                                style = MaterialTheme.typography.titleMedium,
                                color = LvngTextPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip
                            )
                        }
                    }
                }
            }
        }
    }
}
