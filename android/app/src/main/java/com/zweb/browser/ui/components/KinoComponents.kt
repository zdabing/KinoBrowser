package com.zweb.browser.ui.components

import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.zweb.browser.R
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zweb.browser.ui.theme.KinoElevation
import com.zweb.browser.ui.theme.KinoMotion
import com.zweb.browser.ui.theme.KinoRadius
import com.zweb.browser.ui.theme.KinoTheme
import kotlinx.coroutines.launch

@Composable
fun KinoBrandIcon(
    size: Dp = 54.dp,
    cornerRadius: Dp = 16.dp,
    modifier: Modifier = Modifier,
) {
    val colors = KinoTheme.colors
    val useTwoTone = !colors.isDark && colors.primary == Color(0xFF246BFD)
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(colors.surfaceCard)
            .border(0.8.dp, colors.borderHairline, shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(
                id = if (useTwoTone) R.drawable.ic_launcher_foreground else R.drawable.ic_launcher_monochrome,
            ),
            contentDescription = "KinoBrowser",
            tint = if (useTwoTone) Color.Unspecified else colors.primary,
            modifier = Modifier
                .size(size)
                .graphicsLayer(scaleX = 1.40f, scaleY = 1.40f),
        )
    }
}

@Composable
fun KinoCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = KinoRadius.Card,
    containerColor: Color = KinoTheme.colors.surfaceCard,
    borderColor: Color = KinoTheme.colors.borderHairline,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    elevated: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val shadowDp = if (elevated && !KinoTheme.colors.isDark) KinoElevation.Floating else KinoElevation.Resting
    val clickModifier = if (onClick != null) {
        val interactionSource = remember { MutableInteractionSource() }
        val pressed by interactionSource.collectIsPressedAsState()
        val scale by animateFloatAsState(
            targetValue = if (pressed) 0.985f else 1f,
            animationSpec = tween(KinoMotion.Fast, easing = KinoMotion.Easing),
            label = "cardScale",
        )
        Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick,
            )
    } else {
        Modifier
    }
    val baseModifier = modifier
        .then(
            if (shadowDp > 0.dp) {
                Modifier.shadow(
                    elevation = shadowDp,
                    shape = shape,
                    ambientColor = Color(0x100F172A),
                    spotColor = Color(0x0A0F172A),
                )
            } else Modifier
        )
        .clip(shape)
        .background(containerColor)
        .border(BorderStroke(0.6.dp, borderColor), shape)
        .then(clickModifier)

    Column(
        modifier = baseModifier.padding(contentPadding),
        content = content,
    )
}

@Composable
fun KinoIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = KinoTheme.colors.textPrimary,
    containerColor: Color = Color.Transparent,
    visualSize: Dp = 36.dp,
    iconSize: Dp = 20.dp,
) {
    KinoIconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        containerColor = containerColor,
        visualSize = visualSize,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else KinoTheme.colors.textMuted.copy(alpha = 0.38f),
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
fun KinoIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = Color.Transparent,
    visualSize: Dp = 36.dp,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.94f else 1f,
        animationSpec = tween(KinoMotion.Fast),
        label = "iconButtonScale",
    )
    Box(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(bounded = true, radius = 24.dp),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(visualSize)
                .clip(CircleShape)
                .then(if (containerColor != Color.Transparent) Modifier.background(containerColor) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

@Composable
fun KinoSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = KinoTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.textSecondary,
        )
        trailing?.invoke()
    }
}

@Composable
fun KinoDivider(
    modifier: Modifier = Modifier,
    horizontalInset: Dp = 16.dp,
) {
    HorizontalDivider(
        modifier = modifier.padding(horizontal = horizontalInset),
        thickness = 0.6.dp,
        color = KinoTheme.colors.divider,
    )
}

@Composable
fun KinoPrimaryPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    height: Dp = 52.dp,
    containerColor: Color = KinoTheme.colors.primary,
    contentColor: Color = KinoTheme.colors.onPrimary,
) {
    val colors = KinoTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (enabled && pressed) 0.98f else 1f,
        animationSpec = tween(KinoMotion.Fast, easing = KinoMotion.Easing),
        label = "pillBtnScale",
    )
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = colors.surfaceTrack,
            disabledContentColor = colors.textMuted,
        ),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = if (colors.isDark) 0.dp else KinoElevation.Floating,
            pressedElevation = 0.dp,
        ),
        contentPadding = PaddingValues(horizontal = 20.dp),
        modifier = modifier
            .height(height)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailingIcon != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(trailingIcon, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
fun KinoSecondaryPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    height: Dp = 44.dp,
    containerColor: Color = KinoTheme.colors.surfaceTrack,
    contentColor: Color = KinoTheme.colors.primaryDeep,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        modifier = modifier.height(height),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = text,
                color = contentColor,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun KinoTopBarActionPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    containerColor: Color = KinoTheme.colors.surfaceTrack,
    contentColor: Color = KinoTheme.colors.textPrimary,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        modifier = modifier.height(34.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(15.dp),
                )
            }
            Text(
                text = text,
                color = contentColor,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun KinoTabCountIcon(
    count: Int,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(21.dp)
            .clip(RoundedCornerShape(6.dp))
            .border(
                width = 1.8.dp,
                color = color,
                shape = RoundedCornerShape(6.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = count.coerceAtMost(99).toString(),
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
        )
    }
}

@Composable
fun KinoBadgePill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    leadingDot: Boolean = false,
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(containerColor)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (leadingDot) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(contentColor),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
        )
    }
}

@Composable
fun KinoSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactive: Boolean = true,
) {
    val colors = KinoTheme.colors
    val trackColor by animateColorAsState(
        targetValue = if (checked) colors.primary else colors.surfaceTrack,
        animationSpec = tween(KinoMotion.Standard),
        label = "switchTrack",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 21.dp else 3.dp,
        animationSpec = tween(KinoMotion.Standard),
        label = "switchThumb",
    )

    Box(
        modifier = modifier
            .then(
                if (interactive) {
                    Modifier
                        .defaultMinSize(minWidth = 52.dp, minHeight = 48.dp)
                        .clip(CircleShape)
                        .clickable(
                            enabled = enabled,
                            role = Role.Switch,
                            onClick = { onCheckedChange(!checked) },
                        )
                } else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 48.dp, height = 28.dp)
                .clip(CircleShape)
                .background(if (enabled) trackColor else trackColor.copy(alpha = 0.5f)),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(22.dp)
                    .shadow(1.5.dp, CircleShape)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }
}

@Composable
fun KinoSegmentedControl(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KinoTheme.colors
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(colors.surfaceTrack)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .then(
                        if (selected) {
                            Modifier
                                .shadow(if (colors.isDark) 0.dp else 2.dp, CircleShape)
                                .clip(CircleShape)
                                .background(colors.surfaceCard)
                        } else {
                            Modifier.clip(CircleShape)
                        }
                    )
                    .clickable { onSelect(index) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (selected) colors.primaryDeep else colors.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun KinoSettingRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleMaxLines: Int = 1,
    icon: ImageVector? = null,
    iconTint: Color = KinoTheme.colors.primary,
    iconBg: Color = KinoTheme.colors.primarySoft,
    valueText: String? = null,
    showChevron: Boolean = false,
    checked: Boolean? = null,
    enabled: Boolean = true,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = KinoTheme.colors
    val clickModifier = when {
        checked != null && onCheckedChange != null -> Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        )
        onClick != null -> Modifier.clickable(enabled = enabled, onClick = onClick)
        else -> Modifier
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .then(clickModifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(iconBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) colors.textPrimary else colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    maxLines = subtitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (checked != null && onCheckedChange != null) {
            KinoSwitch(
                checked = checked,
                onCheckedChange = {},
                enabled = enabled,
                interactive = false,
            )
        } else if (trailing != null) {
            trailing()
        } else {
            if (!valueText.isNullOrBlank()) {
                Text(
                    text = valueText,
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
            if (showChevron) {
                Icon(
                    imageVector = KinoIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
fun KinoTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = KinoTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.background)
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            KinoIconButton(
                icon = KinoIcons.ChevronLeft,
                contentDescription = "返回",
                onClick = onBack,
                tint = colors.textPrimary,
                visualSize = 40.dp,
                iconSize = 22.dp,
            )
            Spacer(modifier = Modifier.width(2.dp))
        } else {
            Spacer(modifier = Modifier.width(6.dp))
        }

        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = actions,
        )
    }
}

@Composable
fun KinoTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    val colors = KinoTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(14.dp)

    if (visualTransformation != VisualTransformation.None) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            minLines = minLines.coerceAtLeast(1),
            visualTransformation = visualTransformation,
            interactionSource = interactionSource,
            textStyle = TextStyle(
                color = colors.textPrimary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
            cursorBrush = SolidColor(colors.primary),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = if (singleLine) 46.dp else (minLines * 22 + 24).dp)
                        .clip(shape)
                        .background(colors.surfaceSubtle)
                        .border(
                            width = if (isFocused) 1.5.dp else 1.dp,
                            color = if (isFocused) colors.primary else colors.borderHairline,
                            shape = shape,
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            color = colors.textMuted,
                            fontSize = 14.sp,
                            maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
            },
            modifier = modifier.fillMaxWidth(),
        )
        return
    }

    val textFieldState = rememberTextFieldState(initialText = value)
    val scrollState = rememberScrollState()
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    var lastSyncedText by remember { mutableStateOf(value) }

    LaunchedEffect(value) {
        if (value != lastSyncedText && textFieldState.text.toString() != value) {
            lastSyncedText = value
            textFieldState.edit {
                replace(0, length, value)
                placeCursorAtEnd()
            }
        } else {
            lastSyncedText = value
        }
    }

    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }
            .collect { current ->
                if (current != lastSyncedText) {
                    lastSyncedText = current
                    latestOnValueChange(current)
                }
            }
    }

    BasicTextField(
        state = textFieldState,
        lineLimits = if (singleLine) {
            TextFieldLineLimits.SingleLine
        } else {
            TextFieldLineLimits.MultiLine(minHeightInLines = minLines.coerceAtLeast(1))
        },
        scrollState = scrollState,
        interactionSource = interactionSource,
        textStyle = TextStyle(
            color = colors.textPrimary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        ),
        cursorBrush = SolidColor(colors.primary),
        decorator = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = if (singleLine) 46.dp else (minLines * 22 + 24).dp)
                    .clip(shape)
                    .background(colors.surfaceSubtle)
                    .border(
                        width = if (isFocused) 1.5.dp else 1.dp,
                        color = if (isFocused) colors.primary else colors.borderHairline,
                        shape = shape,
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
            ) {
                if (textFieldState.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = colors.textMuted,
                        fontSize = 14.sp,
                        maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                innerTextField()
            }
        },
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
fun KinoEmptyStateCard(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    actionIcon: ImageVector? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = KinoTheme.colors
    KinoCard(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 22.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceSubtle),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(26.dp),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(2.dp))
                KinoSecondaryPillButton(
                    text = actionLabel,
                    leadingIcon = actionIcon,
                    onClick = onAction,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KinoModalBottomSheet(
    onDismiss: () -> Unit,
    title: String? = null,
    subtitle: String? = null,
    content: @Composable ColumnScope.(hide: () -> Unit) -> Unit,
) {
    val colors = KinoTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val hide: () -> Unit = remember(sheetState, onDismiss) {
        {
            scope.launch { sheetState.hide() }.invokeOnCompletion {
                onDismiss()
            }
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = KinoRadius.Overlay, topEnd = KinoRadius.Overlay),
        containerColor = colors.surfaceCard,
        scrimColor = Color(0x8C090A0D),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .size(width = 40.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(colors.textMuted.copy(alpha = 0.35f)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            if (!title.isNullOrBlank()) {
                Column(modifier = Modifier.padding(bottom = 12.dp)) {
                    Text(
                        text = title,
                        color = colors.textPrimary,
                        fontSize = 18.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
            content(hide)
        }
    }
}

enum class KinoBottomNavTab {
    HOME,
    MEDIA,
    TABS,
    SETTINGS,
}

@Composable
fun KinoAppBottomNavBar(
    activeTab: KinoBottomNavTab,
    tabCount: Int,
    hasActiveDownloads: Boolean = false,
    onSelectHome: () -> Unit,
    onSelectMedia: () -> Unit,
    onOpenTabs: () -> Unit,
    onSelectSettings: () -> Unit,
) {
    val colors = KinoTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceCard),
    ) {
        HorizontalDivider(thickness = 0.6.dp, color = colors.borderHairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            BottomNavSlot(
                label = "浏览",
                icon = KinoIcons.Home,
                selected = activeTab == KinoBottomNavTab.HOME,
                onClick = onSelectHome,
            )
            BottomNavSlot(
                label = "媒体",
                icon = KinoIcons.Download,
                selected = activeTab == KinoBottomNavTab.MEDIA,
                showBadgeDot = hasActiveDownloads,
                onClick = onSelectMedia,
            )
            // Tab Counter Slot
            Column(
                modifier = Modifier
                    .defaultMinSize(minWidth = 56.dp, minHeight = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenTabs)
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                KinoTabCountIcon(
                    count = tabCount,
                    color = if (activeTab == KinoBottomNavTab.TABS) colors.primary else colors.textSecondary,
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "标签页",
                    color = if (activeTab == KinoBottomNavTab.TABS) colors.primary else colors.textMuted,
                    fontSize = 10.sp,
                    fontWeight = if (activeTab == KinoBottomNavTab.TABS) FontWeight.SemiBold else FontWeight.Medium,
                )
            }
            BottomNavSlot(
                label = "设置",
                icon = KinoIcons.Settings,
                selected = activeTab == KinoBottomNavTab.SETTINGS,
                onClick = onSelectSettings,
            )
        }
    }
}

@Composable
private fun BottomNavSlot(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    showBadgeDot: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = KinoTheme.colors
    val tint = if (selected) colors.primary else colors.textSecondary
    Column(
        modifier = Modifier
            .defaultMinSize(minWidth = 56.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
            if (showBadgeDot) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = (-1).dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(colors.primary),
                )
            }
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            color = if (selected) colors.primary else colors.textMuted,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

/**
 * China-friendly, privacy-first website favicon with automatic colorful monogram fallback.
 * Loads directly from `https://<host>/favicon.ico` (never blocked Google S2 API) and
 * renders a deterministic brand-tinted initial badge if offline or icon unavailable.
 */
@Composable
fun KinoSiteFavicon(
    url: String,
    title: String = "",
    containerSize: Dp = 44.dp,
    iconSize: Dp = 24.dp,
    cornerRadius: Dp = 14.dp,
    modifier: Modifier = Modifier,
) {
    val colors = KinoTheme.colors
    val context = LocalContext.current
    val parsed = remember(url) { runCatching { Uri.parse(url) }.getOrNull() }
    val host = remember(parsed) { parsed?.host.orEmpty().lowercase() }
    val faviconHost = remember(host) {
        when (host) {
            "m.bilibili.com" -> "www.bilibili.com"
            "m.youtube.com" -> "www.youtube.com"
            "zh.m.wikipedia.org" -> "zh.wikipedia.org"
            else -> host
        }
    }
    val scheme = remember(parsed) {
        parsed?.scheme?.takeIf { it == "http" || it == "https" } ?: "https"
    }
    val faviconUrl = remember(scheme, faviconHost) {
        if (faviconHost.isNotBlank()) "$scheme://$faviconHost/favicon.ico" else ""
    }
    val monogram = remember(title, host) {
        val cleanTitle = title.trim()
        val cleanHost = host.removePrefix("www.").removePrefix("m.")
        val ch = cleanTitle.firstOrNull { !it.isWhitespace() }
            ?: cleanHost.firstOrNull { it.isLetterOrDigit() }
            ?: 'K'
        ch.uppercase()
    }
    val accentPalette = remember {
        listOf(
            Color(0xFF246BFD),
            Color(0xFF16A369),
            Color(0xFF5B5CE6),
            Color(0xFFE06C1F),
            Color(0xFFDB2777),
            Color(0xFF0D9488),
        )
    }
    val isDark = colors.isDark
    val accent = remember(host, isDark) {
        when {
            host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be" -> Color(0xFFE53935)
            host == "bilibili.com" || host.endsWith(".bilibili.com") -> Color(0xFFFB7299)
            host == "github.com" || host.endsWith(".github.com") -> if (isDark) Color(0xFFE2E8F0) else Color(0xFF1F2328)
            host == "wikipedia.org" || host.endsWith(".wikipedia.org") -> if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155)
            host == "google.com" || host.endsWith(".google.com") -> Color(0xFF246BFD)
            host == "baidu.com" || host.endsWith(".baidu.com") -> Color(0xFF2932E1)
            host == "bing.com" || host.endsWith(".bing.com") -> Color(0xFF008373)
            host == "zhihu.com" || host.endsWith(".zhihu.com") -> Color(0xFF0066FF)
            host == "douyin.com" || host.endsWith(".douyin.com") -> if (isDark) Color(0xFFE2E8F0) else Color(0xFF111827)
            host == "weibo.com" || host.endsWith(".weibo.com") -> Color(0xFFE6162D)
            else -> {
                val idx = ((host.hashCode() and 0x7FFFFFFF) % accentPalette.size)
                accentPalette[idx]
            }
        }
    }
    var loaded by remember(faviconUrl) { mutableStateOf(false) }
    val shape = RoundedCornerShape(cornerRadius)

    Box(
        modifier = modifier
            .size(containerSize)
            .clip(shape)
            .background(if (loaded) colors.surfaceSubtle else accent.copy(alpha = 0.14f))
            .then(
                if (loaded) Modifier.border(0.6.dp, colors.borderHairline, shape) else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) {
            Text(
                text = monogram,
                color = accent,
                fontSize = (containerSize.value * 0.42f).coerceIn(9f, 20f).sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            )
        }
        if (faviconUrl.isNotBlank()) {
            val req = remember(faviconUrl) {
                ImageRequest.Builder(context)
                    .data(faviconUrl)
                    .crossfade(true)
                    .build()
            }
            AsyncImage(
                model = req,
                contentDescription = title.ifBlank { host },
                contentScale = ContentScale.Fit,
                onSuccess = { loaded = true },
                onError = { loaded = false },
                modifier = Modifier
                    .size(iconSize)
                    .clip(RoundedCornerShape((cornerRadius.value * 0.45f).dp)),
            )
        }
    }
}

@Composable
fun KinoLinearProgressBar(
    progress: Float?,
    modifier: Modifier = Modifier,
    color: Color = KinoTheme.colors.primary,
    trackColor: Color = KinoTheme.colors.surfaceTrack,
    cornerRadius: Dp = 999.dp,
) {
    val shape = RoundedCornerShape(cornerRadius)
    if (progress != null) {
        val target = progress.coerceIn(0f, 1f)
        val animated by animateFloatAsState(
            targetValue = target,
            animationSpec = tween(durationMillis = 150, easing = KinoMotion.Easing),
            label = "kinoProgressFill",
        )
        Box(
            modifier = modifier
                .clip(shape)
                .background(trackColor),
        ) {
            if (animated > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animated)
                        .fillMaxHeight()
                        .clip(shape)
                        .background(color),
                )
            }
        }
    } else {
        val infinite = rememberInfiniteTransition(label = "kinoIndeterminate")
        val phase by infinite.animateFloat(
            initialValue = -0.35f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "kinoIndeterminatePhase",
        )
        BoxWithConstraints(
            modifier = modifier
                .clip(shape)
                .background(trackColor),
        ) {
            val barWidth = (maxWidth * 0.35f).coerceAtLeast(24.dp)
            Box(
                modifier = Modifier
                    .offset(x = maxWidth * phase)
                    .width(barWidth)
                    .fillMaxHeight()
                    .clip(shape)
                    .background(color),
            )
        }
    }
}
