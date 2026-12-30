package com.moaz.nabd

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.ExperimentalTextApi

// ---- Tokens, copied from the preview he pasted ------------------------------

/** Screen background radial: circle at 50% 24%, #1e1912 -> #0e0f14 -> #08090c. */
val InkTop = Color(0xFF1E1912)
val InkMid = Color(0xFF0E0F14)
val Obsidian = Color(0xFF08090C)

/** Glass card: rgba(18,20,27,0.85), 1px border rgba(255,255,255,0.09). */
val GlassFill = Color(0xD912141B)
val GlassBorder = Color(0x17FFFFFF)
val GlassTopLight = Color(0x14FFFFFF)

/** Champagne gold ramp. */
val GoldDeep = Color(0xFF8E6D2F)
val Gold = Color(0xFFE5C27A)
val GoldLight = Color(0xFFF3DCA4)
val GoldMid = Color(0xFFC9A253)

val Cream = Color(0xFFEDE6D8)
val Muted = Color(0xFF9A9284)
val WarmError = Color(0xFFE0A79B)

/** Gold button: linear-gradient(90deg, #8e6d2f, #e5c27a, #f3dca4, #c9a253). */
val goldButtonBrush = Brush.linearGradient(listOf(GoldDeep, Gold, GoldLight, GoldMid))

/** Gold text: linear-gradient(120deg, #f3dca4, #e5c27a, #c9a253), clipped to the glyphs. */
val goldTextBrush = Brush.linearGradient(listOf(GoldLight, Gold, GoldMid))

val Amiri = FontFamily(
    Font(R.font.amiri_regular, FontWeight.Normal),
    Font(R.font.amiri_bold, FontWeight.Bold)
)

val Tajawal = FontFamily(
    Font(R.font.tajawal_regular, FontWeight.Normal),
    Font(R.font.tajawal_bold, FontWeight.Bold)
)

@OptIn(ExperimentalTextApi::class)
val NameStyle = TextStyle(
    fontFamily = Amiri,
    fontWeight = FontWeight.Bold,
    fontSize = 40.sp,
    brush = goldTextBrush,
    platformStyle = PlatformTextStyle(includeFontPadding = false)
)

@OptIn(ExperimentalTextApi::class)
val GoldTitleStyle = TextStyle(
    fontFamily = Amiri,
    fontWeight = FontWeight.Bold,
    fontSize = 30.sp,
    brush = goldTextBrush,
    platformStyle = PlatformTextStyle(includeFontPadding = false)
)

@OptIn(ExperimentalTextApi::class)
val BodyStyle = TextStyle(
    fontFamily = Tajawal,
    fontSize = 15.sp,
    color = Cream,
    platformStyle = PlatformTextStyle(includeFontPadding = false)
)

@OptIn(ExperimentalTextApi::class)
val SmallStyle = TextStyle(
    fontFamily = Tajawal,
    fontSize = 13.sp,
    color = Muted,
    platformStyle = PlatformTextStyle(includeFontPadding = false)
)
