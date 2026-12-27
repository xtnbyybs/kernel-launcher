package com.example.myapplication.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * iOS 26 风格静态玻璃配色：浅色柔和渐变 + 半透明白玻璃卡片 + iOS 蓝强调色。
 * 没有动态追踪，所有层次来自固定渐变与半透明面板。
 */
object Palette {
    val Background = Color(0xFFEAF2FB)
    val Surface = Color(0xB8FFFFFF)
    val SurfaceHigh = Color(0xD0FFFFFF)
    val SurfaceHighest = Color(0xE8FFFFFF)
    val Outline = Color(0x66FFFFFF)
    val OutlineStrong = Color(0x99FFFFFF)

    val TextPrimary = Color(0xFF0B1220)
    val TextSecondary = Color(0xFF465466)
    val TextTertiary = Color(0xFF7C8AA0)

    val Accent = Color(0xFF0A84FF)
    val AccentDim = Color(0x330A84FF)
    val AccentOn = Color(0xFFFFFFFF)

    val Success = Color(0xFF1F9D55)
    val Warning = Color(0xFFC27C0E)
    val Danger = Color(0xFFE5484D)
    val Info = Color(0xFF0A84FF)
    val Purple = Color(0xFF7C5CFF)
}

/** 语义色集合，由调用方按状态取。 */
enum class Semantic(val color: Color, val subtle: Color) {
    Success(Palette.Success, Color(0x1F1F9D55)),
    Warning(Palette.Warning, Color(0x1FC27C0E)),
    Danger(Palette.Danger, Color(0x1FE5484D)),
    Info(Palette.Info, Color(0x1F0A84FF)),
    Neutral(Palette.TextSecondary, Color(0x14FFFFFF)),
    Accent(Palette.Accent, Color(0x1F0A84FF))
}
