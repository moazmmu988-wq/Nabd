package com.moaz.nabd

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// ---- Palette, taken from the preview he sent --------------------------------

val InkTop = Color(0xFF1E1912)
val InkMid = Color(0xFF0E0F14)
val Obsidian = Color(0xFF08090C)

val GlassFill = Color(0xD912141B)      // rgba(18,20,27,0.85)
val GlassBorder = Color(0x17FFFFFF)    // rgba(255,255,255,0.09)
val GlassTopLight = Color(0x14FFFFFF)  // inset 0 1px 0 rgba(255,255,255,0.08)
val CardDark = Color(0xFF14161E)
val DockFill = Color(0xEB101218)       // rgba(16,18,24,0.92)

val GoldDeep = Color(0xFF8E6D2F)
val Gold = Color(0xFFE5C27A)
val GoldLight = Color(0xFFF3DCA4)
val GoldMid = Color(0xFFC9A253)

val Cream = Color(0xFFF5F1E8)
val Muted = Color(0xFF8F94A0)
val ChipText = Color(0xFFD6CEC0)
val Placeholder = Color(0xFF5D626E)

val Success = Color(0xFF3CB88A)
val Danger = Color(0xFFD46464)
val Amber = Color(0xFFE0A458)

// ---- The orb's halo, one family per state -----------------------------------
// The halo is the largest thing on screen, so it carries the state: dim gold asleep, warm gold
// listening, hotter while it hears him, amber thinking, blue touching the screen, cream speaking,
// green done, red failed.
val HaloDim = Color(0xFF9A7B44)
val HaloGold = Color(0xFFFFDE9E)
val HaloWarm = Color(0xFFFFF1CE)
val HaloAmber = Color(0xFFE8B87A)
val HaloBlue = Color(0xFF9CC2E6)
val HaloCream = Color(0xFFF2E8D4)
val HaloGreen = Color(0xFF8CD696)
val HaloRed = Color(0xFFE87050)

/** The colour of a closed microphone. Gold means it can hear him; this means it cannot. */
val HaloOff = Color(0xFF6E737E)

/** Working the screen has its own colour, so «acting» never reads as «thinking». */
val ActionBlue = Color(0xFF9CC2E6)

val goldButtonBrush = Brush.linearGradient(listOf(GoldDeep, Gold, GoldLight, GoldMid))
val goldTextBrush = Brush.linearGradient(listOf(GoldLight, Gold, GoldMid))

/** IBM Plex Sans Arabic, bundled. */
val Plex = FontFamily(
    Font(R.font.ibm_regular, FontWeight.Normal),
    Font(R.font.ibm_medium, FontWeight.Medium),
    Font(R.font.ibm_semibold, FontWeight.SemiBold),
    Font(R.font.ibm_bold, FontWeight.Bold)
)

fun st(
    size: Float,
    weight: FontWeight,
    color: Color = Cream
) = TextStyle(
    fontFamily = Plex,
    fontSize = size.sp,
    fontWeight = weight,
    color = color,
    platformStyle = PlatformTextStyle(includeFontPadding = false)
)

val TitleStyle = st(24f, FontWeight.Bold)
val ScreenTitleStyle = st(20f, FontWeight.Bold)
val SubStyle = st(12f, FontWeight.Normal, Muted)
val BodyStyle = st(14f, FontWeight.Medium)
val SmallStyle = st(12f, FontWeight.Normal, Muted)
val LabelStyle = st(12f, FontWeight.SemiBold)
val GoldLabelStyle = st(12f, FontWeight.SemiBold, Gold)
val AmberLabelStyle = st(12f, FontWeight.SemiBold, Amber)
val KpiLabelStyle = st(12f, FontWeight.Normal, Muted)
val KpiValueStyle = st(18f, FontWeight.Bold)
val GoldNumStyle = st(18f, FontWeight.Bold, GoldLight)
val ChipStyle = st(12f, FontWeight.Normal, ChipText)
val GoldTextStyle = st(12f, FontWeight.SemiBold, GoldLight)
val ButtonLabelStyle = st(16f, FontWeight.Bold, Obsidian)
val SplashWordStyle = st(36f, FontWeight.Bold, Cream)
val SplashSubStyle = st(12f, FontWeight.Normal, Gold)
