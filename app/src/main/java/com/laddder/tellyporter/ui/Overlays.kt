package com.laddder.tellyporter.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.laddder.tellyporter.ui.components.Card
import com.laddder.tellyporter.ui.components.MonoText
import com.laddder.tellyporter.ui.theme.Mono
import com.laddder.tellyporter.ui.theme.MonoType
import kotlinx.coroutines.delay

/** Full-screen black scrim with a centred card. */
@Composable
private fun Scrim(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Mono.Background.copy(alpha = 0.92f)),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
fun PinOverlay(pin: String) {
    Scrim {
        Card {
            Column(
                Modifier.padding(horizontal = 56.dp, vertical = 44.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                MonoText("PAIRING CODE", MonoType.Label, color = Mono.Muted)
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    pin.take(4).forEach { digit ->
                        Box(
                            Modifier
                                .size(width = 84.dp, height = 104.dp)
                                .clip(Mono.Radius)
                                .background(Mono.Raised)
                                .border(Mono.BorderWidth, Mono.BorderStrong, Mono.Radius),
                            contentAlignment = Alignment.Center,
                        ) {
                            MonoText(digit.toString(), MonoType.Pin)
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
                MonoText("Enter this code on your iPhone", MonoType.Body, color = Mono.Muted)
            }
        }
    }
}

@Composable
fun ConnectingOverlay(clientName: String?) {
    Scrim {
        Card {
            Column(
                Modifier.padding(horizontal = 48.dp, vertical = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                MonoText("Connecting", MonoType.Title)
                Spacer(Modifier.height(8.dp))
                MonoText(clientName ?: "iPhone", MonoType.Body, color = Mono.Muted)
            }
        }
    }
}

/** Shown over the live picture: a short "connected" card, and the back-button hint. */
@Composable
fun MirroringOverlay(clientName: String?, showBackHint: Boolean) {
    var showConnected by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(3_000)
        showConnected = false
    }
    Box(Modifier.fillMaxSize().padding(32.dp)) {
        AnimatedVisibility(
            visible = showConnected,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Toast("${clientName ?: "iPhone"} connected")
        }
        AnimatedVisibility(
            visible = showBackHint,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Toast("To stop, tap Stop Mirroring on your iPhone. Press Back again to leave.")
        }
    }
}

@Composable
private fun Toast(text: String) {
    Box(
        Modifier
            .clip(Mono.Pill)
            .background(Mono.Card.copy(alpha = 0.94f))
            .border(Mono.BorderWidth, Mono.BorderStrong, Mono.Pill)
            .padding(horizontal = 22.dp, vertical = 10.dp),
    ) {
        MonoText(text, MonoType.Small)
    }
}
