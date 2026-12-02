package com.airclip.airclip.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.activity.compose.BackHandler
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airclip.airclip.ui.theme.LocalAirclipColors
import coil.compose.AsyncImage
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import kotlinx.coroutines.delay

private val addEaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

@Composable
internal fun BoxScope.AirclipAddControls(
    expanded: Boolean,
    bottomOffset: Dp,
    onExpandedChange: (Boolean) -> Unit,
    onWriteText: () -> Unit,
    onAttachFile: () -> Unit,
    onOpenCamera: () -> Unit,
) {
    val c = LocalAirclipColors.current
    AnimatedVisibility(
        visible = expanded,
        enter = fadeIn(tween(180, easing = addEaseOut)),
        exit = fadeOut(tween(130, easing = addEaseOut)),
    ) {
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.40f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { onExpandedChange(false) },
        )
    }

    Column(
        modifier = Modifier.align(Alignment.BottomEnd)
            .padding(end = 20.dp, bottom = bottomOffset),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AddMenuAction(expanded, 0, "Write text", "write_text.svg", 17.9167.dp, 17.9174.dp, onWriteText)
        AddMenuAction(expanded, 1, "Attach file", "attach_file.svg", 13.75.dp, 16.2501.dp, onAttachFile)
        AddMenuAction(expanded, 2, "Open camera", "open_camera.svg", 17.9167.dp, 17.9167.dp, onOpenCamera)

        val rotation by animateFloatAsState(
            targetValue = if (expanded) 45f else 0f,
            animationSpec = tween(210, easing = addEaseOut),
            label = "Add button rotation",
        )
        val interactionSource = remember { MutableInteractionSource() }
        val pressed by interactionSource.collectIsPressedAsState()
        val pressScale by animateFloatAsState(
            targetValue = if (pressed) 0.97f else 1f,
            animationSpec = tween(130, easing = addEaseOut),
            label = "Add button press",
        )
        Surface(
            onClick = { onExpandedChange(!expanded) },
            interactionSource = interactionSource,
            modifier = Modifier.size(52.dp)
                .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
                .shadow(
                    elevation = 10.dp,
                    shape = CircleShape,
                    ambientColor = Color.Black.copy(alpha = 0.08f),
                    spotColor = Color.Black.copy(alpha = 0.12f),
                )
                .semantics { contentDescription = if (expanded) "Close add menu" else "Add to Airclip" },
            shape = CircleShape,
            color = if (c.isDark) Color(0xFF2E3139) else Color(0xFF16191E),
            contentColor = Color.White,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(24.dp).graphicsLayer { rotationZ = rotation }) {
                    val stroke = 1.5.dp.toPx()
                    val start = 3.25.dp.toPx()
                    val end = 20.75.dp.toPx()
                    val center = 12.dp.toPx()
                    drawLine(Color.White, Offset(start, center), Offset(end, center), stroke, cap = StrokeCap.Round)
                    drawLine(Color.White, Offset(center, start), Offset(center, end), stroke, cap = StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
private fun AddMenuAction(
    visible: Boolean,
    index: Int,
    label: String,
    asset: String,
    iconWidth: Dp,
    iconHeight: Dp,
    onClick: () -> Unit,
) {
    val delay = (2 - index) * 25
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(190, delayMillis = delay, easing = addEaseOut)) +
            scaleIn(tween(190, delayMillis = delay, easing = addEaseOut), initialScale = 0.95f,
                transformOrigin = TransformOrigin(1f, 1f)),
        exit = fadeOut(tween(115, easing = addEaseOut)) +
            scaleOut(tween(115, easing = addEaseOut), targetScale = 0.97f,
                transformOrigin = TransformOrigin(1f, 1f)),
    ) {
        val c = LocalAirclipColors.current
        val interactionSource = remember { MutableInteractionSource() }
        val pressed by interactionSource.collectIsPressedAsState()
        val scale by animateFloatAsState(if (pressed) 0.97f else 1f,
            tween(130, easing = addEaseOut), label = "Add action press")
        Surface(
            onClick = onClick,
            interactionSource = interactionSource,
            modifier = Modifier.height(40.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .shadow(8.dp, CircleShape,
                    ambientColor = Color.Black.copy(alpha = 0.04f),
                    spotColor = Color.Black.copy(alpha = 0.10f)),
            shape = CircleShape,
            color = if (c.isDark) Color(0xFF3C4048) else c.bgElevated,
            contentColor = c.textPrimary,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    AsyncImage(
                        model = ImageRequest.Builder(LocalContext.current)
                            .data("file:///android_asset/add_menu/$asset")
                            .decoderFactory(SvgDecoder.Factory())
                            .build(),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(c.textPrimary),
                        modifier = Modifier.size(iconWidth, iconHeight),
                    )
                }
                Text(label, fontSize = 14.sp, fontWeight = FontWeight.Normal,
                    color = c.textPrimary)
            }
        }
    }
}

@Composable
internal fun BoxScope.AirclipTextComposerSheet(
    visible: Boolean,
    draft: String,
    onDraftChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
) {
    val c = LocalAirclipColors.current
    val inputFocus = remember { FocusRequester() }
    BackHandler(visible) { onDismiss() }
    LaunchedEffect(visible) {
        if (visible) {
            delay(180)
            inputFocus.requestFocus()
        }
    }
    AnimatedVisibility(
        visible = visible,
        modifier = Modifier.fillMaxSize(),
        enter = fadeIn(tween(180, easing = addEaseOut)),
        exit = fadeOut(tween(140, easing = addEaseOut)),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.40f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() })
    }
    AnimatedVisibility(
        visible = visible,
        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .imePadding(),
        enter = slideInVertically(tween(230, easing = addEaseOut)) { it / 3 } +
            fadeIn(tween(190, easing = addEaseOut)),
        exit = slideOutVertically(tween(160, easing = addEaseOut)) { it / 3 } +
            fadeOut(tween(140, easing = addEaseOut)),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = c.sheetSurface,
            contentColor = c.textPrimary,
            shadowElevation = 8.dp,
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
                AirclipSheetHandle()
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text("Write text", fontSize = 18.sp, lineHeight = 24.sp,
                        fontWeight = FontWeight.Medium, color = c.textPrimary)
                    BasicTextField(
                        value = draft,
                        onValueChange = onDraftChange,
                        modifier = Modifier.fillMaxWidth().height(148.dp)
                            .focusRequester(inputFocus)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (c.isDark) Color(0xFF131415) else c.bgBase)
                            .border(
                                1.dp,
                                if (c.isDark) Color(0xFF272829) else c.borderDefault,
                                RoundedCornerShape(14.dp),
                            )
                            .padding(16.dp),
                        textStyle = TextStyle(color = c.textPrimary, fontSize = 17.sp, lineHeight = 25.sp),
                        decorationBox = { inner ->
                            Box {
                                if (draft.isEmpty()) Text("Type something to share…",
                                    color = c.textSecondary, fontSize = 17.sp)
                                inner()
                            }
                        },
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = onDismiss, modifier = Modifier.weight(1f).height(52.dp)) {
                            Text("Cancel", color = c.textSecondary)
                        }
                        Button(
                            onClick = onShare,
                            enabled = draft.isNotBlank(),
                            modifier = Modifier.weight(1f).height(52.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = c.textPrimary,
                                contentColor = c.bgBase,
                            ),
                        ) { Text("Share text") }
                    }
                }
            }
        }
    }
}
