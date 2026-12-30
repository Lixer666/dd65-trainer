package com.lixer.dd65trainer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.lixer.dd65trainer.model.DrumGroup
import com.lixer.dd65trainer.model.DrumLane

object Palette {
    val Bg = Color(0xFF0B0C0E)
    val Panel = Color(0xFF13151A)
    val Panel2 = Color(0xFF1A1D24)
    val Grid = Color(0xFF232730)
    val BeatGrid = Color(0xFF313643)
    val BarGrid = Color(0xFF5C6478)
    val Text = Color(0xFFF2F2EE)
    val Muted = Color(0xFF7A8291)
    val Kick = Color(0xFFFF3B30)
    val Snare = Color(0xFFF2F2EE)
    val Amber = Color(0xFFFFB000)
    val Cyan = Color(0xFF00D1D1)
    val Green = Color(0xFF2EE56D)
    val LedBg = Color(0xFF1A0808)
    val LedText = Color(0xFFFF483A)
}

fun DrumGroup.color(): Color = when (this) {
    DrumGroup.KICK -> Palette.Kick
    DrumGroup.SNARE -> Palette.Snare
    DrumGroup.HAT -> Palette.Amber
    DrumGroup.TOM -> Palette.Cyan
}

fun DrumLane.color(): Color = group.color()

fun blend(a: Color, b: Color, t: Float): Color = lerp(a, b, t.coerceIn(0f, 1f))
