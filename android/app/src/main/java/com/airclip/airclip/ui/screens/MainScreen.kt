package com.airclip.airclip.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.airclip.airclip.AppAppearanceSetting
import com.airclip.airclip.ClipLayoutStyle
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
    val layoutStyle: ClipLayoutStyle,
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
    var searchActive by remember { mutableStateOf(false) }
    var addExpanded by remember { mutableStateOf(false) }
    var composingText by remember { mutableStateOf(false) }
    var textDraft by remember { mutableStateOf("") }
    var showingCamera by remember { mutableStateOf(false) }
    var currentTab by remember {
        mutableStateOf(if (uiState.openDevicesOnFirstLaunch) Tab.DEVICES else Tab.HOME)
    }
    val alertHostState = rememberAirclipAlertHostState()
    BackHandler(enabled = addExpanded) { addExpanded = false }
    val share: (Intent) -> Unit = { intent ->
        context.startActivity(intent.setClass(context, com.airclip.airclip.share.AirclipShareActivity::class.java))
    }
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            share(Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
                type = if (uris.size == 1) context.contentResolver.getType(uris.first()) ?: "application/octet-stream" else "*/*"
                if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.first())
                else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }
    }
    val cameraPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            showingCamera = true
        } else {
            alertHostState.show("Camera access is needed to capture a photo or video")
        }
    }
    fun openCamera() {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            alertHostState.show("This device has no camera")
            return
        }
        val missing = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) showingCamera = true else cameraPermissions.launch(missing.toTypedArray())
    }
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
        uiState.layoutStyle,
        uiState.historyDepth,
        uiState.syncMode,
        uiState.analyticsEnabled,
        uiState.updateStatus,
        uiState.pairedDevices,
    ) {
        SettingsTabUiState(
            appearanceSetting = uiState.appearanceSetting,
            layoutStyle = uiState.layoutStyle,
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
    LaunchedEffect(currentTab, searchActive) {
        if ((currentTab != Tab.HOME && currentTab != Tab.SAVED) || searchActive) addExpanded = false
    }

    CompositionLocalProvider(LocalAirclipAlertHostState provides alertHostState) {
      Box(Modifier.fillMaxSize()) {
        Scaffold(
            bottomBar = {
                AnimatedVisibility(
                    visible = !showDeviceCodeInput && !searchActive && !showingCamera,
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
                            layoutStyle = uiState.layoutStyle,
                            listState = if (tab == Tab.SAVED) savedListState else homeListState,
                            savedTab = tab == Tab.SAVED,
                            onSearchActiveChange = { searchActive = it },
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
                        .padding(horizontal = 16.dp, vertical = 28.dp),
                )

            }
        }
        if ((currentTab == Tab.HOME || currentTab == Tab.SAVED) && !searchActive && !showingCamera) {
            AirclipAddControls(
                expanded = addExpanded,
                bottomOffset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 88.dp,
                onExpandedChange = { addExpanded = it },
                onWriteText = { addExpanded = false; composingText = true },
                onAttachFile = { addExpanded = false; documents.launch(arrayOf("*/*")) },
                onOpenCamera = { addExpanded = false; openCamera() },
            )
        }
        if (showingCamera) {
            AirclipCameraScreen(
                onClose = { showingCamera = false },
                onCaptured = { uri, mimeType ->
                    showingCamera = false
                    share(Intent(Intent.ACTION_SEND).apply {
                        type = mimeType
                        putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = ClipData.newUri(context.contentResolver, "Airclip capture", uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    })
                },
                onError = { showingCamera = false; alertHostState.show(it) },
            )
        }
        AirclipTextComposerSheet(
            visible = composingText,
            draft = textDraft,
            onDraftChange = { textDraft = it },
            onDismiss = { composingText = false },
            onShare = {
                if (textDraft.isNotBlank()) {
                    share(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, textDraft)
                    })
                    textDraft = ""
                    composingText = false
                }
            },
        )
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
internal fun SyncActivityToast(
    notice: com.airclip.airclip.SyncActivityNotice,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalAirclipColors.current
    val message = if (notice.received && notice.kind != "TEXT" && notice.kind != "EMAIL" && !notice.senderName.isNullOrBlank()) {
        "${notice.title} · from ${notice.senderName}"
    } else {
        notice.title.ifBlank { "Shared with your space" }
    }
    var visible by remember(notice.id) { mutableStateOf(false) }
    LaunchedEffect(notice.id) {
        visible = true
        delay(3_000L)
        visible = false
        delay(180L)
        onDismiss()
    }

    val colorValue = if (notice.kind == "COLOR") parseClipboardColor(notice.title)?.let { Color(it.toInt()) } else null
    val iconRes = when (notice.kind) {
        "URL" -> R.drawable.ic_filter_type_link_stroke
        "IMAGE" -> R.drawable.ic_filter_type_image_stroke
        "FILE" -> R.drawable.ic_filter_type_file_stroke
        "AUDIO" -> R.drawable.ic_filter_type_audio_stroke
        "VIDEO" -> R.drawable.ic_filter_type_video_stroke
        "COLOR" -> R.drawable.ic_filter_type_color_stroke
        else -> R.drawable.ic_filter_type_text_stroke
    }

    BoxWithConstraints(modifier = modifier) {
        val requestedWidth = (message.length * 7f + 88f).coerceIn(208f, 360f).dp
        val toastWidth = minOf(requestedWidth, maxWidth)

        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(180, easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f))) +
                slideInVertically(tween(180, easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f))) { it / 3 },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(140)) { -it / 4 },
        ) {
            Row(
                modifier = Modifier
                    .width(toastWidth)
                    .heightIn(min = 48.dp)
                    .shadow(8.dp, RoundedCornerShape(16.dp))
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF1C1C1E))
                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (colorValue != null) {
                    Box(
                        Modifier
                            .size(20.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(colorValue)
                            .border(0.5.dp, c.borderDefault, RoundedCornerShape(4.dp)),
                    )
                } else {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.92f),
                        modifier = Modifier.size(20.dp),
                    )
                }

                Spacer(Modifier.width(12.dp))
                Text(
                    text = message,
                    modifier = Modifier.weight(1f),
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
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
            .background(if (c.isDark) Color(0xFF121416) else c.bgBase)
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
        targetValue = if (isSelected) c.accent else c.textPrimary,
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
            .padding(vertical = 6.dp),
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
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
}
