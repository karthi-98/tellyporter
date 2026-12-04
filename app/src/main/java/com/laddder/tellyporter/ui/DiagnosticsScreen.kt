package com.laddder.tellyporter.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.laddder.tellyporter.BuildConfig
import com.laddder.tellyporter.receiver.LogLine
import com.laddder.tellyporter.receiver.ReceiverState
import com.laddder.tellyporter.ui.components.Card
import com.laddder.tellyporter.ui.components.MonoButton
import com.laddder.tellyporter.ui.components.MonoText
import com.laddder.tellyporter.ui.theme.Mono
import com.laddder.tellyporter.ui.theme.MonoType

/**
 * Everything needed to debug a session on a TV with no developer cable: status, network,
 * the announced service names and the recent receiver log. Take a photo of it and share.
 */
@Composable
fun DiagnosticsScreen(state: ReceiverState, deviceId: String, log: List<LogLine>, onDone: () -> Unit) {
    val done = remember { FocusRequester() }
    val listState = rememberLazyListState()
    LaunchedEffect(Unit) { runCatching { done.requestFocus() } }
    LaunchedEffect(log.size) { if (log.isNotEmpty()) listState.scrollToItem(log.lastIndex) }

    Column(
        Modifier
            .fillMaxSize()
            .background(Mono.Background)
            .padding(horizontal = Mono.ScreenPadding, vertical = 40.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                MonoText("Diagnostics", MonoType.Title)
                Spacer(Modifier.height(4.dp))
                MonoText("Take a photo of this screen to report a problem.", MonoType.Small, color = Mono.Muted)
            }
            MonoButton("Done", onDone, Modifier.focusRequester(done))
        }
        Spacer(Modifier.height(20.dp))

        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Card(Modifier.width(300.dp)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Fact("Status", state.phase.name)
                    Fact("Wi-Fi address", state.ipAddress ?: "none")
                    Fact("Port", if (state.port > 0) state.port.toString() else "—")
                    Fact("Device ID", deviceId)
                    state.announced.forEach { (type, name) -> Fact(type, name) }
                    if (state.announced.isEmpty()) Fact("Announced", "not yet")
                    Fact("Version", BuildConfig.VERSION_NAME)
                }
            }
            Card(Modifier.weight(1f)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        // Lets the D-pad scroll the log.
                        .focusable()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (log.isEmpty()) {
                        item { MonoText("No events yet.", MonoType.Small, color = Mono.Muted) }
                    }
                    items(log) { line ->
                        val color = when (line.level) {
                            LogLine.ERROR -> Mono.Danger
                            LogLine.WARN -> Mono.Warning
                            else -> Mono.Muted
                        }
                        val mark = when (line.level) {
                            LogLine.ERROR -> "ERR "
                            LogLine.WARN -> "WARN"
                            else -> "    "
                        }
                        MonoText(
                            "${line.time} $mark ${line.tag.padEnd(8)} ${line.message}",
                            MonoType.Small.copy(fontFamily = FontFamily.Monospace),
                            color = color,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Column {
        MonoText(label.uppercase(), MonoType.Label, color = Mono.Subtle)
        MonoText(value, MonoType.Small)
    }
}
