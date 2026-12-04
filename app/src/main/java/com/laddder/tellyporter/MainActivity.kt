package com.laddder.tellyporter

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laddder.tellyporter.receiver.MirrorService
import com.laddder.tellyporter.receiver.Phase
import com.laddder.tellyporter.ui.ConnectingOverlay
import com.laddder.tellyporter.ui.DiagnosticsScreen
import com.laddder.tellyporter.ui.LicensesScreen
import com.laddder.tellyporter.ui.MirroringOverlay
import com.laddder.tellyporter.ui.PinOverlay
import com.laddder.tellyporter.ui.ReadyScreen
import com.laddder.tellyporter.ui.SettingsScreen
import com.laddder.tellyporter.ui.VideoSurface
import com.laddder.tellyporter.ui.theme.Mono
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private val app get() = application as TellyPorterApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Root() }
    }

    override fun onStart() {
        super.onStart()
        isVisible = true
        MirrorService.start(this)
    }

    override fun onStop() {
        isVisible = false
        super.onStop()
    }

    // The receiver lives in MirrorService and keeps running when the app is left, so the TV
    // stays in the iPhone's Screen Mirroring list; the app comes back by itself on connect.

    @Composable
    private fun Root() {
        val state by app.receiver.state.collectAsStateWithLifecycle()
        val config by app.settings.state.collectAsStateWithLifecycle()
        val log by app.receiver.log.collectAsStateWithLifecycle()
        var showSettings by rememberSaveable { mutableStateOf(false) }
        var showDiagnostics by rememberSaveable { mutableStateOf(false) }
        var showLicenses by rememberSaveable { mutableStateOf(false) }
        var backHint by rememberSaveable { mutableStateOf(false) }
        val mirroring = state.phase == Phase.Mirroring

        LaunchedEffect(mirroring) {
            if (mirroring) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            backHint = false
        }
        LaunchedEffect(backHint) {
            if (backHint) {
                delay(4_000)
                backHint = false
            }
        }
        LaunchedEffect(config) { app.receiver.applySettings(config) }

        // Back while mirroring: first press explains how to stop, second press leaves.
        BackHandler(enabled = mirroring) {
            if (backHint) moveTaskToBack(true) else backHint = true
        }
        BackHandler(enabled = !mirroring && (showSettings || showDiagnostics || showLicenses)) {
            when {
                showLicenses -> showLicenses = false
                showDiagnostics -> showDiagnostics = false
                else -> showSettings = false
            }
        }
        // Back on the Ready screen hides the app instead of closing it: the receiver keeps
        // running and the activity is reused, so it reappears instantly when an iPhone connects.
        BackHandler(enabled = !mirroring && !showSettings && !showDiagnostics && !showLicenses) {
            moveTaskToBack(true)
        }

        Box(Modifier.fillMaxSize().background(Mono.Background)) {
            VideoSurface(state.videoWidth, state.videoHeight)
            when {
                mirroring -> MirroringOverlay(state.clientName, backHint)
                showLicenses -> LicensesScreen(onDone = { showLicenses = false })
                showDiagnostics -> DiagnosticsScreen(
                    state = state,
                    deviceId = app.settings.deviceId,
                    log = log,
                    onDone = { showDiagnostics = false },
                )
                showSettings -> SettingsScreen(
                    config = config,
                    nameChoices = app.settings.nameChoices,
                    onChange = app.settings::update,
                    onOpenDiagnostics = { showDiagnostics = true },
                    onOpenLicenses = { showLicenses = true },
                    onDone = { showSettings = false },
                )
                else -> ReadyScreen(
                    state = state,
                    onOpenSettings = { showSettings = true },
                    onOpenDiagnostics = { showDiagnostics = true },
                    onRetry = { app.receiver.start() },
                    onNoticeShown = app.receiver::clearNotice,
                )
            }
            val pin = state.pin
            if (pin != null && !mirroring) {
                PinOverlay(pin)
            } else if (state.phase == Phase.Connecting) {
                ConnectingOverlay(state.clientName)
            }
        }
    }

    companion object {
        @Volatile
        var isVisible = false
            private set
    }
}
