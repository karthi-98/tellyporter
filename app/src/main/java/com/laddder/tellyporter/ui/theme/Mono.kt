package com.laddder.tellyporter.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Monochrome tokens in the spirit of shadcn/ui's neutral palette.
 * There is no accent colour: emphasis comes from contrast, weight and size only,
 * and focus is shown by inverting fill and text.
 */
object Mono {
    val Background = Color(0xFF000000)
    val Card = Color(0xFF0A0A0A)
    val Raised = Color(0xFF171717)
    val Border = Color(0xFF262626)
    val BorderStrong = Color(0xFF404040)
    val Subtle = Color(0xFF525252)
    val Muted = Color(0xFFA3A3A3)
    val Foreground = Color(0xFFFAFAFA)

    /** Status colours (Tailwind green/amber/red 500), used only for state: switches, dots, errors. */
    val Success = Color(0xFF22C55E)
    val Warning = Color(0xFFF59E0B)
    val Danger = Color(0xFFEF4444)

    val RadiusSm = RoundedCornerShape(8.dp)
    val Radius = RoundedCornerShape(12.dp)
    val RadiusLg = RoundedCornerShape(16.dp)
    val Pill = RoundedCornerShape(percent = 50)

    val BorderWidth = 1.dp
    /** Safe area for TVs that overscan the picture edges. */
    val ScreenPadding = 48.dp
}

object MonoType {
    private val Sans = FontFamily.SansSerif
    private val Mono = FontFamily.Monospace

    val Display = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 56.sp,
        letterSpacing = (-0.03).em, lineHeight = 60.sp,
    )
    val Title = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 30.sp,
        letterSpacing = (-0.02).em, lineHeight = 36.sp,
    )
    val Body = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 20.sp, lineHeight = 28.sp)
    val BodyStrong = Body.copy(fontWeight = FontWeight.Medium)
    val Small = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp)
    val Label = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 14.sp,
        letterSpacing = 0.08.em, lineHeight = 18.sp,
    )
    val Pin = TextStyle(fontFamily = Mono, fontWeight = FontWeight.SemiBold, fontSize = 72.sp, lineHeight = 80.sp)
}
