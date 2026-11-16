package com.airclip.airclip.ui.screens

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.blur
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import com.airclip.airclip.AppAppearanceSetting
import com.airclip.airclip.ClipItemRecord
import com.airclip.airclip.PairedDevice
import com.airclip.airclip.R
import com.airclip.airclip.MainViewModel
import com.airclip.airclip.parseClipboardColor
import com.airclip.airclip.SyncMode
import com.airclip.airclip.lan.LanRuntimeDiagnostic
import com.airclip.airclip.ui.theme.*
import kotlinx.coroutines.delay
import android.content.Intent
import android.net.Uri

private enum class Tab { HOME, SAVED, DEVICES, SETTINGS }

private data class NavItem(
    val tab: Tab,
    @DrawableRes val iconRes: Int,
    @DrawableRes val activeIconRes: Int,
    val label: String,
)

private val navItems = listOf(
    NavItem(Tab.HOME, R.drawable.ic_nav_home_06_stroke, R.drawable.ic_nav_home_06_solid, "Home"),
    NavItem(Tab.SAVED, R.drawable.ic_nav_bookmark_stroke, R.drawable.ic_nav_bookmark_solid, "Saved"),
    NavItem(Tab.DEVICES, R.drawable.ic_nav_devices_sync_stroke, R.drawable.ic_nav_devices_sync_solid, "Devices"),
    NavItem(Tab.SETTINGS, R.drawable.ic_nav_settings_01_stroke, R.drawable.ic_nav_settings_01_solid, "Settings"),
)

@Immutable
data class ClipboardTabUiState(
    val clipHistory: List<ClipItemRecord>,
    val syncMode: SyncMode,
    val remoteInsertionId: String?,
)

@Immutable
data class DevicesTabUiState(
    val spaceName: String,
    val pairedDevices: List<PairedDevice>,
    val connectedPeerCount: Int,
    val myDeviceId: String?,
    val syncMode: SyncMode,
    val lanRuntimeDiagnostic: LanRuntimeDiagnostic,
    val pairingError: String?,
)

@Immutable
data class SettingsTabUiState(
    val appearanceSetting: AppAppearanceSetting,
    val historyDepth: Int,
    val syncMode: SyncMode,
    val analyticsEnabled: Boolean,
    val updateStatus: String?,
    val isLastDeviceInSpace: Boolean,
)

@Composable
fun MainScreen(viewModel: MainViewModel, uiState: MainViewModel.UiState) {
    val c = LocalAirclipColors.current
    val context = LocalContext.current
    var showDeviceCodeInput by remember { mutableStateOf(false) }
    var currentTab by remember {
        mutableStateOf(if (uiState.openDevicesOnFirstLaunch) Tab.DEVICES else Tab.HOME)
    }
    val alertHostState = rememberAirclipAlertHostState()
    val homeListState = rememberLazyListState()
    val savedListState = rememberLazyListState()
    val devicesListState = rememberLazyListState()
    val clipboardTabState = remember(uiState.clipHistory, uiState.syncMode) {
        ClipboardTabUiState(
            clipHistory = uiState.clipHistory,
            syncMode = uiState.syncMode,
            remoteInsertionId = uiState.remoteInsertionId,
        )
    }
    val devicesTabState = remember(
        uiState.pairedDevices,
        uiState.spaceName,
        uiState.connectedPeerCount,
        uiState.myDeviceId,
        uiState.syncMode,
        uiState.lanRuntimeDiagnostic,
        uiState.lastError,
    ) {
        DevicesTabUiState(
            spaceName = uiState.spaceName,
            pairedDevices = uiState.pairedDevices,
            connectedPeerCount = uiState.connectedPeerCount,
            myDeviceId = uiState.myDeviceId,
            syncMode = uiState.syncMode,
            lanRuntimeDiagnostic = uiState.lanRuntimeDiagnostic,
            pairingError = uiState.lastError,
        )
    }
    val settingsTabState = remember(
        uiState.appearanceSetting,
        uiState.historyDepth,
        uiState.syncMode,
        uiState.analyticsEnabled,
        uiState.updateStatus,
        uiState.pairedDevices,
    ) {
        SettingsTabUiState(
            appearanceSetting = uiState.appearanceSetting,
            historyDepth = uiState.historyDepth,
            syncMode = uiState.syncMode,
            analyticsEnabled = uiState.analyticsEnabled,
            updateStatus = uiState.updateStatus,
            isLastDeviceInSpace = uiState.pairedDevices.isEmpty(),
        )
    }
    LaunchedEffect(uiState.openDevicesOnFirstLaunch) {
        if (uiState.openDevicesOnFirstLaunch) {
            currentTab = Tab.DEVICES
            viewModel.onInitialDevicesTabShown()
        }
    }

    CompositionLocalProvider(LocalAirclipAlertHostState provides alertHostState) {
        Scaffold(
            bottomBar = {
                AnimatedVisibility(
                    visible = !showDeviceCodeInput,
                    enter = fadeIn(tween(120, easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f))),
                    exit = fadeOut(tween(120)),
                ) {
                    AirclipBottomNavigation(
                        currentTab = currentTab,
                        onTabSelected = { tab -> currentTab = tab },
                    )
                }
            },
            containerColor = c.bgBase,
            contentWindowInsets = WindowInsets(0.dp),
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                AnimatedContent(
                    targetState = currentTab,
                    transitionSpec = {
                        fadeIn(tween(150, easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f))) togetherWith
                            fadeOut(tween(120))
                    },
                    label = "main tabs",
                ) { tab ->
                    when (tab) {
                        Tab.HOME, Tab.SAVED -> ClipboardScreen(
                            viewModel,
                            clipboardTabState,
                            listState = if (tab == Tab.SAVED) savedListState else homeListState,
                            savedTab = tab == Tab.SAVED,
                        )
                        Tab.DEVICES -> DevicesScreen(
                            viewModel, devicesTabState, listState = devicesListState,
                            showCodeInput = showDeviceCodeInput,
                            onCodeInputChanged = { showDeviceCodeInput = it },
                        )
                        Tab.SETTINGS -> SettingsScreen(viewModel, settingsTabState)
                    }
                }

                AirclipAlertHost(
                    state = alertHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                )

            }
        }
    }

    uiState.updateInfo?.let { info ->
        AlertDialog(
            onDismissRequest = viewModel::onUpdateLater,
            title = { Text("Airclip ${info.versionName} is available") },
            text = { Text(info.releaseNotes) },
            confirmButton = {
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.downloadUrl)))
                    }.onSuccess {
                        viewModel.onUpdateOpened()
                    }.onFailure {
                        viewModel.onUpdateOpenFailed()
                    }
                }) { Text("Update") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::onUpdateLater) { Text("Later") }
            },
        )
    }

}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun SyncActivityToast(
    notice: com.airclip.airclip.SyncActivityNotice,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalAirclipColors.current
    val toastBackground = Color(0xFF252525)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var copied by remember(notice.id) { mutableStateOf(false) }
    val message = if (copied) "Copied" else if (notice.received && notice.kind != "TEXT" && notice.kind != "EMAIL" && !notice.senderName.isNullOrBlank()) {
        "${notice.title} · from ${notice.senderName}"
    } else {
        notice.title.ifBlank { "Shared with your space" }
    }
    val toastWidth = (message.length * 6.5f + 52f).coerceIn(160f, 220f).dp
    var visible by remember(notice.id) { mutableStateOf(false) }
    val availableTextWidth = toastWidth.value - 52f
    val estimatedScrollMs = (((message.length * 7.2f) - availableTextWidth).coerceAtLeast(0f) / 24f * 1000f).toLong() + 650L
    LaunchedEffect(notice.id, lifecycle, copied) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            visible = true
            delay(if (copied) 1_000L else minOf(10_000L, if (estimatedScrollMs > 650L) estimatedScrollMs + 1_000L else 10_000L))
            visible = false
            delay(180)
            onDismiss()
        }
    }
    val scale by animateFloatAsState(if (visible) 1f else 0.96f, spring(dampingRatio = 0.72f, stiffness = 420f), label = "sync toast scale")
    val rotation by animateFloatAsState(if (visible) 0f else 9f, spring(dampingRatio = 0.78f, stiffness = 380f), label = "sync toast rotation")
    val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(if (visible) 180 else 140), label = "sync toast alpha")

    Box(modifier = modifier.width(toastWidth).height(36.dp)
        .clip(RoundedCornerShape(50))
        .background(toastBackground)
        .clickable {
            if (!copied) {
                onCopy()
                copied = true
            }
        }
        .graphicsLayer {
        this.alpha = alpha
        scaleX = scale
        scaleY = scale
        rotationY = rotation
        cameraDistance = 18 * density
    }) {
        val colorValue = if (notice.kind == "COLOR") parseClipboardColor(notice.title)?.let { Color(it.toInt()) } else null
        val iconRes = when (notice.kind) {
            "URL" -> R.drawable.ic_activity_toast_link_solid
            "IMAGE" -> R.drawable.ic_activity_toast_image_solid
            "FILE" -> R.drawable.ic_activity_toast_file_solid
            "AUDIO" -> R.drawable.ic_activity_toast_audio_solid
            "VIDEO" -> R.drawable.ic_activity_toast_video_solid
            "COLOR" -> R.drawable.ic_activity_toast_color_solid
            else -> R.drawable.ic_activity_toast_text_solid
        }

        Text(
            text = message,
            modifier = Modifier.align(Alignment.CenterStart).fillMaxWidth().padding(start = 38.dp)
                .basicMarquee(iterations = 1, initialDelayMillis = 650, velocity = 24.dp),
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
        )
        Box(
            Modifier.align(Alignment.CenterStart).fillMaxHeight().width(64.dp)
                .background(
                    Brush.horizontalGradient(
                        0f to toastBackground,
                        0.625f to toastBackground,
                        1f to toastBackground.copy(alpha = 0f),
                    ),
                ),
        )
        Box(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(64.dp)
                .background(
                    Brush.horizontalGradient(
                        0f to toastBackground.copy(alpha = 0f),
                        0.6131f to toastBackground.copy(alpha = 0.8f),
                        1f to toastBackground,
                    ),
                ),
        )
        if (colorValue != null) {
            Box(
                Modifier.align(Alignment.CenterStart).padding(start = 12.dp).size(12.dp)
                    .clip(RoundedCornerShape(3.dp)).background(colorValue)
                    .border(0.5.dp, c.borderDefault, RoundedCornerShape(3.dp)),
            )
        } else {
            Image(
                painter = painterResource(iconRes),
                contentDescription = if (notice.received) "Received from ${notice.senderName ?: "a device"}" else "Shared to your space",
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 12.dp).size(16.dp),
            )
        }
        Box(
            Modifier.align(Alignment.TopCenter).offset(y = (-14).dp).size(175.dp, 28.dp)
                .background(Color(0xFFDD9F7E).copy(alpha = 0.5f), RoundedCornerShape(50))
                .blur(15.dp),
        )
    }
}

@Composable
private fun AirclipBottomNavigation(
    currentTab: Tab,
    onTabSelected: (Tab) -> Unit,
) {
    val c = LocalAirclipColors.current
    val navigationBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.bgBase)
            .padding(bottom = navigationBarBottom),
    ) {
        HorizontalDivider(
            modifier = Modifier.align(Alignment.TopCenter),
            thickness = 1.dp,
            color = c.borderSubtle,
        )
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth(),
        ) {
            navItems.forEach { item ->
                AirclipBottomNavigationItem(
                    item = item,
                    isSelected = currentTab == item.tab,
                    onClick = { onTabSelected(item.tab) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun AirclipBottomNavigationItem(
    item: NavItem,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalAirclipColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val itemColor by animateColorAsState(
        targetValue = if (isSelected) c.accent else c.textSecondary,
        animationSpec = tween(140),
        label = "navigation color",
    )
    val indicatorColor by animateColorAsState(
        targetValue = if (isPressed) c.activeFill else Color.Transparent,
        animationSpec = tween(140),
        label = "navigation indicator",
    )
    Column(
        modifier = modifier
            .semantics { selected = isSelected }
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(width = 56.dp, height = 32.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(indicatorColor),
            contentAlignment = Alignment.Center,
        ) {
            Crossfade(targetState = isSelected, animationSpec = tween(120), label = "navigation icon") { selected ->
                Icon(
                    painter = painterResource(id = if (selected) item.activeIconRes else item.iconRes),
                    contentDescription = item.label,
                    modifier = Modifier.size(24.dp),
                    tint = itemColor,
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = item.label,
            modifier = Modifier.fillMaxWidth(),
            color = itemColor,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
}
