package com.laddder.tellyporter.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.laddder.tellyporter.receiver.Phase
import com.laddder.tellyporter.receiver.ReceiverState
import com.laddder.tellyporter.ui.components.Badge
import com.laddder.tellyporter.ui.components.Card
import com.laddder.tellyporter.ui.components.MonoButton
import com.laddder.tellyporter.ui.components.MonoText
import com.laddder.tellyporter.ui.components.Step
import com.laddder.tellyporter.ui.theme.Mono
import com.laddder.tellyporter.ui.theme.MonoType
import kotlinx.coroutines.delay

@Composable
fun ReadyScreen(
    state: ReceiverState,
    onOpenSettings: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onRetry: () -> Unit,
    onNoticeShown: () -> Unit,
) {
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { primaryFocus.requestFocus() } }
    LaunchedEffect(state.notice) {
        if (state.notice != null) {
            delay(6_000)
            onNoticeShown()
        }
    }

    Row(
        Modifier
            .fillMaxSize()
            .background(Mono.Background)
            .padding(Mono.ScreenPadding),
        horizontalArrangement = Arrangement.spacedBy(48.dp),
    ) {
        // ---- left: identity and status
        Column(Modifier.weight(1f).fillMaxHeight()) {
            when (state.phase) {
                Phase.Ready, Phase.Connecting, Phase.Mirroring -> Badge("Ready")
                Phase.Starting -> Badge("Starting", dotColor = Mono.Warning)
                Phase.Error -> Badge("Not available", dotColor = Mono.Danger)
            }
            Spacer(Modifier.height(28.dp))
            MonoText(state.deviceName.ifBlank { "This TV" }, MonoType.Display)
            Spacer(Modifier.height(12.dp))
            MonoText(
                text = if (state.phase == Phase.Error) state.error ?: "Something went wrong."
                else "Mirror your iPhone to this TV.",
                style = MonoType.Body,
                color = Mono.Muted,
            )
            if (state.notice != null) {
                Spacer(Modifier.height(20.dp))
                Badge(state.notice, dot = false)
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.phase == Phase.Error) {
                    MonoButton("Try again", onRetry, Modifier.focusRequester(primaryFocus))
                    Spacer(Modifier.width(12.dp))
                    MonoButton("Details", onOpenDiagnostics)
                } else {
                    MonoButton("Settings", onOpenSettings, Modifier.focusRequester(primaryFocus))
                }
                Spacer(Modifier.width(20.dp))
                MonoText(
                    text = state.ipAddress?.let { "Wi-Fi  ·  $it" } ?: "Not connected to Wi-Fi",
                    style = MonoType.Small,
                    color = Mono.Subtle,
                )
            }
        }

        // ---- right: how to connect
        Column(Modifier.width(400.dp).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
            Card {
                Column(Modifier.padding(28.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    MonoText("HOW TO CONNECT", MonoType.Label, color = Mono.Muted)
                    Step(1, "Open Control Center on your iPhone")
                    Step(2, "Tap Screen Mirroring")
                    Step(3, "Choose “${state.deviceName.ifBlank { "this TV" }}”")
                }
            }
            Spacer(Modifier.height(16.dp))
            MonoText(
                "Your iPhone and this TV need to be on the same Wi-Fi.",
                MonoType.Small,
                Modifier.padding(horizontal = 4.dp),
                color = Mono.Subtle,
            )
        }
    }
}
