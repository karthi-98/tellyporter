package com.laddder.tellyporter.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.laddder.tellyporter.BuildConfig
import com.laddder.tellyporter.settings.MirrorConfig
import com.laddder.tellyporter.settings.Resolution
import com.laddder.tellyporter.ui.components.MonoButton
import com.laddder.tellyporter.ui.components.MonoText
import com.laddder.tellyporter.ui.components.SettingRow
import com.laddder.tellyporter.ui.components.Toggle
import com.laddder.tellyporter.ui.theme.Mono
import com.laddder.tellyporter.ui.theme.MonoType

@Composable
fun SettingsScreen(
    config: MirrorConfig,
    nameChoices: List<String>,
    onChange: ((MirrorConfig) -> MirrorConfig) -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenLicenses: () -> Unit,
    onDone: () -> Unit,
) {
    val firstRow = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstRow.requestFocus() } }

    Column(
        Modifier
            .fillMaxSize()
            .background(Mono.Background)
            .padding(horizontal = Mono.ScreenPadding, vertical = 40.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                MonoText("Settings", MonoType.Title)
                Spacer(Modifier.height(4.dp))
                MonoText("Changes apply to the next connection.", MonoType.Small, color = Mono.Muted)
            }
            MonoButton("Done", onDone)
        }
        Spacer(Modifier.height(24.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 8.dp, horizontal = 8.dp),
        ) {
            item {
                SettingRow(
                    title = "Name on iPhone",
                    description = "Shown in the Screen Mirroring list. Press to change.",
                    onClick = {
                        onChange { c ->
                            val i = nameChoices.indexOf(c.deviceName)
                            c.copy(deviceName = nameChoices[(i + 1).mod(nameChoices.size)])
                        }
                    },
                    modifier = Modifier.focusRequester(firstRow),
                ) { fg, _ -> Value(config.deviceName, fg) }
            }
            item {
                SettingRow(
                    title = "Resolution",
                    description = "720p is smoother on slower Wi-Fi.",
                    onClick = {
                        onChange { c ->
                            c.copy(resolution = if (c.resolution == Resolution.P1080) Resolution.P720 else Resolution.P1080)
                        }
                    },
                ) { fg, _ -> Value(config.resolution.label, fg) }
            }
            item {
                SettingRow(
                    title = "Frame rate",
                    description = "60 fps is smoother; 30 fps uses less Wi-Fi.",
                    onClick = { onChange { c -> c.copy(fps = if (c.fps == 30) 60 else 30) } },
                ) { fg, _ -> Value("${config.fps} fps", fg) }
            }
            item {
                SettingRow(
                    title = "Require PIN",
                    description = "Ask for a code shown on the TV the first time an iPhone connects.",
                    onClick = { onChange { c -> c.copy(requirePin = !c.requirePin) } },
                ) { _, _ -> Toggle(config.requirePin) }
            }
            item {
                SettingRow(
                    title = "Sound",
                    description = "Play iPhone audio through the TV.",
                    onClick = { onChange { c -> c.copy(audio = !c.audio) } },
                ) { _, _ -> Toggle(config.audio) }
            }
            item {
                SettingRow(
                    title = "Start when TV turns on",
                    description = "Stay ready in the background, even when the app is closed.",
                    onClick = { onChange { c -> c.copy(startOnBoot = !c.startOnBoot) } },
                ) { _, _ -> Toggle(config.startOnBoot) }
            }
            item {
                SettingRow(
                    title = "Diagnostics",
                    description = "Connection details and recent events, for troubleshooting.",
                    onClick = onOpenDiagnostics,
                ) { fg, _ -> Value("Open", fg) }
            }
            item {
                SettingRow(
                    title = "About and licences",
                    description = "Free and open source (GPL-3.0). No ads, no tracking. Not affiliated with Apple.",
                    onClick = onOpenLicenses,
                ) { fg, _ -> Value("v${BuildConfig.VERSION_NAME}", fg) }
            }
        }
    }
}

@Composable
private fun Value(text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        MonoText(text, MonoType.Body, color = color)
        Spacer(Modifier.width(10.dp))
        MonoText("›", MonoType.Title, color = color)
    }
}
