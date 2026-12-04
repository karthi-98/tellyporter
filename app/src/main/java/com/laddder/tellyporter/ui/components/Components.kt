package com.laddder.tellyporter.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.laddder.tellyporter.ui.theme.Mono
import com.laddder.tellyporter.ui.theme.MonoType

@Composable
fun MonoText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Mono.Foreground,
) {
    BasicText(text = text, modifier = modifier, style = style.copy(color = color))
}

/**
 * The one focus treatment used everywhere: unfocused = black card with a hairline border,
 * focused = white fill with black content and a slight lift. [content] receives the
 * current foreground colour so text and icons invert with the fill.
 */
@Composable
fun Focusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = Mono.Radius,
    content: @Composable (foreground: Color, focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val fill by animateColorAsState(if (focused) Mono.Foreground else Mono.Card, tween(120), label = "fill")
    val fg by animateColorAsState(if (focused) Mono.Background else Mono.Foreground, tween(120), label = "fg")
    val scale by animateFloatAsState(if (focused) 1.03f else 1f, tween(140), label = "scale")
    Box(
        modifier = modifier
            .scale(scale)
            .clip(shape)
            .background(fill)
            .border(Mono.BorderWidth, if (focused) Mono.Foreground else Mono.Border, shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
    ) {
        content(fg, focused)
    }
}

@Composable
fun MonoButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Focusable(onClick = onClick, modifier = modifier, shape = Mono.RadiusSm) { fg, _ ->
        MonoText(text, MonoType.BodyStrong, Modifier.padding(horizontal = 24.dp, vertical = 12.dp), fg)
    }
}

/** Outline pill with an optional status dot, like shadcn's Badge variant="outline". */
@Composable
fun Badge(text: String, modifier: Modifier = Modifier, dot: Boolean = true, dotColor: Color = Mono.Success) {
    Row(
        modifier = modifier
            .border(Mono.BorderWidth, Mono.BorderStrong, Mono.Pill)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(Mono.Pill)
                    .background(dotColor),
            )
            Spacer(Modifier.width(8.dp))
        }
        MonoText(text, MonoType.Small, color = Mono.Foreground)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .clip(Mono.RadiusLg)
            .background(Mono.Card)
            .border(Mono.BorderWidth, Mono.Border, Mono.RadiusLg),
    ) { content() }
}

@Composable
fun Step(number: Int, text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(36.dp)
                .border(Mono.BorderWidth, Mono.BorderStrong, Mono.Pill),
            contentAlignment = Alignment.Center,
        ) {
            MonoText(number.toString(), MonoType.BodyStrong)
        }
        Spacer(Modifier.width(16.dp))
        MonoText(text, MonoType.Body)
    }
}

/** Pill switch: green track when on, neutral grey when off, white knob. Readable on both row states. */
@Composable
fun Toggle(checked: Boolean) {
    val track by animateColorAsState(if (checked) Mono.Success else Mono.Subtle, tween(160), label = "track")
    Box(
        Modifier
            .size(width = 52.dp, height = 30.dp)
            .clip(Mono.Pill)
            .background(track)
            .padding(4.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .size(22.dp)
                .clip(Mono.Pill)
                .background(Color.White),
        )
    }
}

/** A settings row: title + description on the left, [trailing] (value or toggle) on the right. */
@Composable
fun SettingRow(
    title: String,
    description: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.(foreground: Color, background: Color) -> Unit,
) {
    Focusable(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = Mono.Radius) { fg, focused ->
        val bg = if (focused) Mono.Foreground else Mono.Card
        val muted = if (focused) Mono.Subtle else Mono.Muted
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                MonoText(title, MonoType.BodyStrong, color = fg)
                if (description != null) {
                    MonoText(description, MonoType.Small, color = muted)
                }
            }
            Spacer(Modifier.width(24.dp))
            trailing(fg, bg)
        }
    }
}
