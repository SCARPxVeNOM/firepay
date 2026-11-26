package com.firepay.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.firepay.app.R

/** The carbon-copy bill book: same tokens as web/src/index.css. */
object FP {
    val Ground = Color(0xFFE9ECE6)
    val Ink = Color(0xFF1C3478)
    val InkSoft = Color(0xFF3D5293)
    val Text = Color(0xFF1D2129)
    val Muted = Color(0xFF5A6170)
    val Rule = Color(0xFFC9CEC4)
    val Chit = Color(0xFFF6E7A2)
    val ChitEdge = Color(0xFFE2CF78)
    val Dupe = Color(0xFFF3D3D9)
    val DupeEdge = Color(0xFFDFB0BA)
    val Stamp = Color(0xFFC2362B)
    val Device = Color(0xFF12795A)
    val Cloud = Color(0xFF6B46C1)
    val Rules = Color(0xFF6B7280)
    val Ok = Color(0xFF12795A)
    val Warn = Color(0xFFB8650B)
    val Paper = Color.White
}

@OptIn(ExperimentalTextApi::class)
private fun anek(weight: Int, width: Float) = Font(
    R.font.anek_latin,
    FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width)),
)

/** Anek Latin, condensed: headings and stamps. */
val DisplayFamily = FontFamily(anek(700, 75f), anek(800, 75f))

/** Anek Latin at its narrowest and heaviest: rupee amounts. */
val AmountFamily = FontFamily(anek(800, 75f))

/** Mukta: body text, with Devanagari coverage for Hindi names. */
val BodyFamily = FontFamily(
    Font(R.font.mukta_regular, FontWeight.Normal),
    Font(R.font.mukta_medium, FontWeight.Medium),
    Font(R.font.mukta_bold, FontWeight.Bold),
)

object FpText {
    val display = TextStyle(fontFamily = DisplayFamily, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 32.sp, color = FP.Ink)

    fun amount(size: TextUnit, color: Color = FP.Ink) = TextStyle(
        fontFamily = AmountFamily,
        fontWeight = FontWeight.ExtraBold,
        fontSize = size,
        lineHeight = size * 0.95f,
        fontFeatureSettings = "tnum",
        color = color,
    )
}

@Composable
fun FirePayTheme(content: @Composable () -> Unit) {
    val body = TextStyle(fontFamily = BodyFamily, color = FP.Text)
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = FP.Ink,
            onPrimary = Color.White,
            secondary = FP.InkSoft,
            background = FP.Ground,
            onBackground = FP.Text,
            surface = FP.Ground,
            onSurface = FP.Text,
            surfaceVariant = FP.Paper,
            onSurfaceVariant = FP.Muted,
            surfaceContainer = FP.Paper,
            outline = FP.Rule,
            error = FP.Stamp,
        ),
        typography = Typography(
            bodyLarge = body.copy(fontSize = 18.sp, lineHeight = 26.sp),
            bodyMedium = body.copy(fontSize = 16.sp, lineHeight = 23.sp),
            bodySmall = body.copy(fontSize = 14.sp, lineHeight = 20.sp, color = FP.Muted),
            titleMedium = body.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold),
            labelLarge = body.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold),
            labelMedium = body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
        ),
        content = content,
    )
}
