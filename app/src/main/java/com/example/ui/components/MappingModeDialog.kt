package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LvngCrimson
import com.example.ui.theme.LvngCrimsonBright
import com.example.ui.theme.LvngEmerald
import com.example.ui.theme.LvngTextPrimary
import com.example.ui.theme.LvngTextSecondary

@Composable
fun MappingModeDialog(
    isKeymapActive: Boolean,
    isMacroActive: Boolean,
    isOwnerRole: Boolean = false,
    isSensitivityActive: Boolean = false,
    onSelectKeymap: () -> Unit,
    onSelectMacro: () -> Unit,
    onSelectSensitivity: () -> Unit = {},
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .background(Color(0x88000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .padding(20.dp)
            .testTag("mapping_mode_dialog")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .widthIn(max = if (isOwnerRole) 420.dp else 360.dp)
                .fillMaxWidth()
                .shadow(18.dp, RoundedCornerShape(20.dp), ambientColor = LvngCrimson, spotColor = LvngCrimson)
                .clip(RoundedCornerShape(20.dp))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0xF5190A26), Color(0xF50B0612))
                    )
                )
                .border(1.4.dp, LvngCrimsonBright.copy(alpha = 0.85f), RoundedCornerShape(20.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "MAPPING",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.2.sp
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("mapping_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Tutup Mapping",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(if (isOwnerRole) 8.dp else 12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                MappingChoiceButton(
                    title = "KEYMAP",
                    subtitle = if (isKeymapActive) "Aktif" else "Key & Mouse",
                    icon = Icons.Filled.Keyboard,
                    isActive = isKeymapActive,
                    onClick = onSelectKeymap,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mapping_select_keymap_button")
                )

                MappingChoiceButton(
                    title = "MACRO",
                    subtitle = if (isMacroActive) "Aktif" else "Auto Tap",
                    icon = Icons.Filled.TouchApp,
                    isActive = isMacroActive,
                    onClick = onSelectMacro,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mapping_select_macro_button")
                )

                if (isOwnerRole) {
                    MappingChoiceButton(
                        title = "SENSIVITAS",
                        subtitle = if (isSensitivityActive) "Booster Aktif" else "Booster",
                        icon = Icons.Filled.Tune,
                        isActive = isSensitivityActive,
                        onClick = onSelectSensitivity,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mapping_select_sensitivity_button")
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun MappingChoiceButton(
    title: String,
    subtitle: String,
    icon: ImageVector,
    isActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = if (isActive) LvngEmerald else LvngCrimson.copy(alpha = 0.7f)
    val bgBrush = if (isActive) {
        Brush.verticalGradient(listOf(Color(0x52123828), Color(0xCC0D1814)))
    } else {
        Brush.verticalGradient(listOf(Color(0x663B0F5C), Color(0xD9160A22)))
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .height(106.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bgBrush)
            .border(1.4.dp, borderColor, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (isActive) LvngEmerald.copy(alpha = 0.22f) else LvngCrimson.copy(alpha = 0.24f))
                .border(1.dp, borderColor, CircleShape)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = if (isActive) LvngEmerald else LvngCrimsonBright,
                modifier = Modifier.size(21.dp)
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = LvngTextPrimary,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.9.sp
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = if (isActive) LvngEmerald else LvngTextSecondary,
            fontSize = 10.sp,
            textAlign = TextAlign.Center,
            maxLines = 1
        )
    }
}
