package com.laddder.tellyporter.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.laddder.tellyporter.BuildConfig
import com.laddder.tellyporter.ui.components.Card
import com.laddder.tellyporter.ui.components.MonoButton
import com.laddder.tellyporter.ui.components.MonoText
import com.laddder.tellyporter.ui.components.SettingRow
import com.laddder.tellyporter.ui.theme.Mono
import com.laddder.tellyporter.ui.theme.MonoType
import kotlinx.coroutines.launch

/** One piece of software inside the app, and the licence text bundled in assets/licenses/. */
private data class Component(
    val name: String,
    val licence: String,
    val credit: String,
    val url: String,
    val asset: String,
)

private val COMPONENTS = listOf(
    Component(
        name = "TellyPorter",
        licence = "GPL-3.0-or-later",
        credit = "This app. You may share and change it under the GPL; the full source is online.",
        url = BuildConfig.SOURCE_URL,
        asset = "GPL-3.0.txt",
    ),
    Component(
        name = "UxPlay",
        licence = "GPL-3.0 (lib/ mostly LGPL-2.1)",
        credit = "AirPlay protocol. © F. Duncanh, Antimof, Juho Vähä-Herttua, Florian Draschbacher, Jaslo Ziska and others.",
        url = "https://github.com/FDH2/UxPlay",
        asset = "GPL-3.0.txt",
    ),
    Component(
        name = "libplist",
        licence = "LGPL-2.1-or-later",
        credit = "Apple property lists. © Nikias Bassen, Martin Szulecki, Zach C. and others.",
        url = "https://github.com/libimobiledevice/libplist",
        asset = "LGPL-2.1.txt",
    ),
    Component(
        name = "llhttp",
        licence = "MIT",
        credit = "HTTP parser. © Fedor Indutny.",
        url = "https://github.com/nodejs/llhttp",
        asset = "llhttp-MIT.txt",
    ),
    Component(
        name = "OpenSSL",
        licence = "Apache-2.0",
        credit = "Cryptography. © The OpenSSL Project Authors.",
        url = "https://www.openssl.org",
        asset = "Apache-2.0.txt",
    ),
    Component(
        name = "AndroidX and Jetpack Compose",
        licence = "Apache-2.0",
        credit = "App framework and UI. © The Android Open Source Project.",
        url = "https://developer.android.com/jetpack/androidx",
        asset = "Apache-2.0.txt",
    ),
)

@Composable
fun LicensesScreen(onDone: () -> Unit) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val component = COMPONENTS.firstOrNull { it.name == open }
    BackHandler(enabled = component != null) { open = null }
    if (component == null) {
        ComponentList(onOpen = { open = it.name }, onDone = onDone)
    } else {
        LicenceText(component, onDone = { open = null })
    }
}

@Composable
private fun ComponentList(onOpen: (Component) -> Unit, onDone: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

    Column(
        Modifier
            .fillMaxSize()
            .background(Mono.Background)
            .padding(horizontal = Mono.ScreenPadding, vertical = 40.dp),
    ) {
        Header(
            title = "Open-source licences",
            subtitle = "Source code: ${BuildConfig.SOURCE_URL}",
            onDone = onDone,
        )
        Spacer(Modifier.height(24.dp))
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 8.dp, horizontal = 8.dp),
        ) {
            items(COMPONENTS) { c ->
                SettingRow(
                    title = "${c.name}  ·  ${c.licence}",
                    description = "${c.credit}\n${c.url}",
                    onClick = { onOpen(c) },
                    modifier = if (c == COMPONENTS.first()) Modifier.focusRequester(first) else Modifier,
                ) { fg, _ -> Arrow(fg) }
            }
        }
    }
}

@Composable
private fun LicenceText(component: Component, onDone: () -> Unit) {
    val context = LocalContext.current
    val paragraphs = remember(component.asset) {
        runCatching {
            context.assets.open("licenses/${component.asset}").bufferedReader().use { it.readText() }
        }.getOrElse { "Licence text missing: ${component.asset}" }
            .split(Regex("\\n\\s*\\n"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val text = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { text.requestFocus() } }

    Column(
        Modifier
            .fillMaxSize()
            .background(Mono.Background)
            .padding(horizontal = Mono.ScreenPadding, vertical = 40.dp),
    ) {
        Header(
            title = component.name,
            subtitle = "${component.licence}  ·  Up and down to scroll, Back to return.",
            onDone = onDone,
        )
        Spacer(Modifier.height(20.dp))
        Card(Modifier.weight(1f)) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .focusRequester(text)
                    // The D-pad moves focus, not scroll position, so page through the text by hand.
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val step = when (event.key) {
                            Key.DirectionDown -> 320f
                            Key.DirectionUp -> -320f
                            else -> return@onPreviewKeyEvent false
                        }
                        scope.launch { listState.animateScrollBy(step) }
                        true
                    }
                    .focusable()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(paragraphs) { p ->
                    MonoText(
                        p.replace(Regex("\\s*\\n\\s*"), " "),
                        MonoType.Small.copy(fontFamily = FontFamily.Monospace),
                        color = Mono.Muted,
                    )
                }
            }
        }
    }
}

@Composable
private fun Header(title: String, subtitle: String, onDone: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            MonoText(title, MonoType.Title)
            Spacer(Modifier.height(4.dp))
            MonoText(subtitle, MonoType.Small, color = Mono.Muted)
        }
        MonoButton("Done", onDone)
    }
}

@Composable
private fun Arrow(color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        MonoText("View", MonoType.Body, color = color)
        Spacer(Modifier.width(10.dp))
        MonoText("›", MonoType.Title, color = color)
    }
}
