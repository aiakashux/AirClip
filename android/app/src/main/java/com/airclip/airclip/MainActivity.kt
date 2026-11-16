package com.airclip.airclip

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.util.VelocityTrackerAddPointsFix
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.airclip.airclip.clipboard.ClipboardMonitor
import com.airclip.airclip.device.PairingState
import com.airclip.airclip.ui.screens.MainScreen
import com.airclip.airclip.ui.screens.OnboardingScreen
import com.airclip.airclip.ui.screens.SyncActivityToast
import com.airclip.airclip.ui.screens.copyRecordToClipboard
import com.airclip.airclip.ui.theme.AirclipTheme
import kotlinx.coroutines.launch

@OptIn(ExperimentalComposeUiApi::class)
internal fun configureComposeVelocityTracking() {
    // Compose 1.6.8's legacy finger-up samples can reverse fast flings.
    VelocityTrackerAddPointsFix = true
}

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureComposeVelocityTracking()

        // Collect clipboard changes while Activity is in RESUMED state (has window focus).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                ClipboardMonitor.clipboardFlow(applicationContext).collect { text ->
                    viewModel.onClipboardChanged(text)
                }
            }
        }

        setContent {
            val uiState by viewModel.uiState.collectAsState()
            val isPaired = uiState.pairingState == PairingState.Paired
            AirclipTheme(appearanceSetting = uiState.appearanceSetting) {
                val darkTheme = com.airclip.airclip.ui.theme.LocalAirclipColors.current.isDark
                val density = LocalDensity.current
                SideEffect {
                    WindowCompat.setDecorFitsSystemWindows(window, false)
                    window.statusBarColor = AndroidColor.TRANSPARENT
                    window.navigationBarColor = AndroidColor.TRANSPARENT
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !darkTheme
                        isAppearanceLightNavigationBars = !darkTheme
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    var toastBounds by remember { mutableStateOf(Rect.Zero) }
                    Box(modifier = Modifier.fillMaxSize().pointerInput(uiState.activityNotice?.id, toastBounds) {
                        val notice = uiState.activityNotice ?: return@pointerInput
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val down = event.changes.firstOrNull { it.pressed && !it.previousPressed } ?: continue
                                if (toastBounds != Rect.Zero && !toastBounds.contains(down.position)) {
                                    viewModel.clearActivityNotice(notice.id)
                                }
                            }
                        }
                    }) {
                        AnimatedContent(
                            targetState = isPaired,
                            transitionSpec = {
                                fadeIn(tween(220, easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f))) togetherWith
                                    fadeOut(tween(140))
                            },
                            label = "onboarding to app",
                        ) { paired ->
                            if (paired) {
                                MainScreen(viewModel, uiState)
                            } else {
                                OnboardingScreen(viewModel, uiState)
                            }
                        }

                        if (isPaired) {
                            uiState.activityNotice?.let { notice ->
                                SyncActivityToast(
                                    notice = notice,
                                    onDismiss = { viewModel.clearActivityNotice(notice.id) },
                                    onCopy = { copyRecordToClipboard(this@MainActivity, notice.record) },
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(top = with(density) { WindowInsets.statusBars.getTop(this).toDp() } + 12.dp)
                                        .onGloballyPositioned { toastBounds = it.boundsInRoot() }
                                        .zIndex(10f),
                                )
                            }
                        }

                        if (uiState.showNetworkSwitchConfirmation) {
                            AlertDialog(
                                onDismissRequest = viewModel::onCancelNetworkSwitch,
                                title = { Text("Join this Airclip?") },
                                text = {
                                    Text(
                                        "This device is already part of another Airclip. Joining this one will leave the current Airclip on this device.",
                                    )
                                },
                                confirmButton = {
                                    TextButton(onClick = viewModel::onConfirmNetworkSwitch) {
                                        Text("Join this Airclip")
                                    }
                                },
                                dismissButton = {
                                    TextButton(onClick = viewModel::onCancelNetworkSwitch) {
                                        Text("Cancel")
                                    }
                                },
                            )
                        }

                    }
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Read clipboard only when window has focus — Android 10+ blocks reads without it.
        if (hasFocus) viewModel.onAppForegrounded()
    }
}
