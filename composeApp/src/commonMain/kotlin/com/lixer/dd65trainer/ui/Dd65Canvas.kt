package com.lixer.dd65trainer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.lixer.dd65trainer.engine.PadFlash
import com.lixer.dd65trainer.engine.PlayAlongEngine
import com.lixer.dd65trainer.model.DrumLane
import com.lixer.dd65trainer.model.NoteEvent
import com.lixer.dd65trainer.model.VClass
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

data class PadGeometry(
    val lane: DrumLane,
    val center: Offset,
    val radius: Float = 0f,
    val rect: Rect? = null,
)

private fun computeDd65Geometry(originX: Float, originY: Float, boxW: Float, boxH: Float): Pair<Rect, List<PadGeometry>> {
    val maxChH = boxH * 0.78f
    val maxChW = boxW * 0.96f
    val aspect = 1.45f
    val chW: Float
    val chH: Float
    if (maxChW / max(1f, maxChH) > aspect) {
        chH = maxChH
        chW = chH * aspect
    } else {
        chW = maxChW
        chH = chW / aspect
    }
    val chLeft = originX + (boxW - chW) / 2f
    val chassis = Rect(chLeft, originY, chLeft + chW, originY + chH)

    val shapes = mutableListOf<PadGeometry>()
    for (lane in DrumLane.PADS) {
        val cx = chassis.left + lane.nx * chassis.width
        val cy = chassis.top + lane.ny * chassis.height
        shapes.add(PadGeometry(lane, Offset(cx, cy), radius = lane.rRel * chassis.width))
    }

    val pedAreaTop = chassis.bottom
    val pedAreaH = max(24f, boxH - chassis.height)
    val pedY = pedAreaTop + pedAreaH * 0.54f
    val pw = chassis.width * 0.28f
    val ph = (pedAreaH * 0.68f).coerceAtLeast(24f)
    for (lane in DrumLane.PEDALS) {
        val cx = chassis.left + lane.nx * chassis.width
        val r = Rect(cx - pw / 2f, pedY - ph / 2f, cx + pw / 2f, pedY + ph / 2f)
        shapes.add(PadGeometry(lane, Offset(cx, pedY), rect = r))
    }
    return chassis to shapes
}

private fun hitTestPad(pos: Offset, shapes: List<PadGeometry>): DrumLane? {
    for (sh in shapes) {
        val r = sh.rect
        if (r != null) {
            if (r.contains(pos)) return sh.lane
        } else if (hypot(pos.x - sh.center.x, pos.y - sh.center.y) <= sh.radius * 1.12f) {
            return sh.lane
        }
    }
    return null
}

/**
 * Combined vertical Note Highway + non-crossing guide lines + exact Yamaha DD-65 Kit 01 pad map.
 * When `bigPadMap = true`, only the large interactive DD-65 Kit 01 pad map is drawn.
 */
@Composable
fun Dd65StageCanvas(
    engine: PlayAlongEngine,
    nowSec: Double,
    bigPadMap: Boolean,
    showApproachRings: Boolean,
    modifier: Modifier = Modifier,
    onPadTap: (DrumLane) -> Unit,
) {
    val measurer = rememberTextMeasurer()

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(bigPadMap) {
                detectTapGestures { offset ->
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    val padY = if (bigPadMap) 12f else h * 0.57f
                    val padH = h - padY - 8f
                    val (_, shapes) = computeDd65Geometry(12f, padY, w - 24f, padH)
                    hitTestPad(offset, shapes)?.let(onPadTap)
                }
            }
    ) {
        val w = size.width
        val h = size.height
        val s = (h / 760f).coerceIn(0.6f, 1.35f)
        drawRect(Palette.Bg)

        val upcoming = if (showApproachRings) engine.upcomingByLane(engine.bpb) else emptyMap()
        val flashes = engine.padFlashes

        if (bigPadMap) {
            val padRect = Rect(0f, 0f, w, h)
            drawRect(Palette.Panel, padRect.topLeft, padRect.size)
            drawRect(Palette.Grid, padRect.topLeft, padRect.size, style = Stroke(1f))
            val (chassis, shapes) = computeDd65Geometry(12f, 12f, w - 24f, h - 24f)
            drawDd65Chassis(chassis, s, measurer)
            drawDd65Pads(shapes, engine, upcoming, flashes, nowSec, big = true, s = s, measurer = measurer)
            return@Canvas
        }

        // Split: top 55% vertical highway, bottom 45% DD-65 pad map
        val gap = 10f * s
        val tlH = h * 0.55f
        val tlRect = Rect(0f, 0f, w, tlH)
        val padRect = Rect(0f, tlH + gap, w, h)

        drawRect(Palette.Panel, tlRect.topLeft, tlRect.size)
        drawRect(Palette.Grid, tlRect.topLeft, tlRect.size, style = Stroke(1f))
        drawRect(Palette.Panel, padRect.topLeft, padRect.size)
        drawRect(Palette.Grid, padRect.topLeft, padRect.size, style = Stroke(1f))

        val (chassis, shapes) = computeDd65Geometry(12f, padRect.top + 10f, w - 24f, padRect.height - 16f)
        val guideAnchors = drawVerticalHighway(tlRect, engine, nowSec, s, measurer)

        // Draw non-crossing guide lines from highway column bottoms to each pad's top edge
        val padTopPts = shapes.associate { sh ->
            sh.lane to if (sh.rect != null) Offset(sh.center.x, sh.rect.top) else Offset(sh.center.x, sh.center.y - sh.radius)
        }
        for ((lane, src) in guideAnchors) {
            val dst = padTopPts[lane] ?: continue
            val active = engine.isLaneActive(lane)
            val col = blend(lane.color(), Palette.Bg, if (active) 0.52f else 0.85f)
            drawLine(col, src, dst, strokeWidth = 1f)
        }

        drawDd65Chassis(chassis, s, measurer)
        drawDd65Pads(shapes, engine, upcoming, flashes, nowSec, big = false, s = s, measurer = measurer)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawVerticalHighway(
    rect: Rect,
    engine: PlayAlongEngine,
    nowSec: Double,
    s: Float,
    measurer: TextMeasurer,
): Map<DrumLane, Offset> {
    val padX = 14f * s
    val headH = 26f * s
    val footH = 18f * s
    val grid = Rect(rect.left + padX, rect.top + headH, rect.right - padX, rect.bottom - footH)
    val lanes = DrumLane.HIGHWAY_ORDER
    val colW = grid.width / lanes.size
    val hitY = grid.bottom - 14f * s
    val viewBeats = 6.0
    val ppb = ((hitY - grid.top) / viewBeats).toFloat()
    val pos = engine.posBeats
    val bpb = engine.bpb
    val spb = max(1, (bpb * 4).roundToInt())
    val songEnd = engine.songEndBeat

    val anchors = mutableMapOf<DrumLane, Offset>()
    for ((i, lane) in lanes.withIndex()) {
        val x0 = grid.left + i * colW
        val cx = x0 + colW / 2f
        if (i % 2 == 0) {
            drawRect(Color(0xFF0F1115), Offset(x0, grid.top), Size(colW, grid.height))
        }
        drawLine(Palette.Grid, Offset(x0, grid.top), Offset(x0, grid.bottom), 1f)
        val active = engine.isLaneActive(lane)
        val barCol = if (active) lane.color() else blend(lane.color(), Palette.Panel, 0.75f)
        drawRect(barCol, Offset(x0 + 3f * s, rect.top + 5f * s), Size(colW - 6f * s, 3f * s))
        drawCenteredText(
            measurer, lane.code, Offset(cx, rect.top + 17f * s),
            TextStyle(color = if (active) Palette.Text else Palette.Muted, fontSize = (11f * s).sp,
                fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        )
        anchors[lane] = Offset(cx, rect.bottom)
    }
    drawLine(Palette.Grid, Offset(grid.right, grid.top), Offset(grid.right, grid.bottom), 1f)

    // Horizontal beat & bar lines
    val k0 = floor((pos - 0.8) * 4).toInt() - 1
    val k1 = ceil((pos + viewBeats + 0.5) * 4).toInt() + 1
    for (k in k0..k1) {
        val b = k * 0.25
        if (b < engine.playStartBeat - bpb - 1e-6 || b > songEnd + 1e-6) continue
        val y = (hitY - (b - pos) * ppb).toFloat()
        if (y < grid.top || y > grid.bottom) continue
        val step = ((k % spb) + spb) % spb
        when {
            step == 0 -> {
                drawLine(Palette.BarGrid, Offset(grid.left, y), Offset(grid.right, y), 2f)
                val bn = k / spb + 1
                val tot = engine.song?.bars ?: 0
                if (bn in 1..tot) {
                    drawText(
                        measurer.measure("B$bn", TextStyle(color = Palette.Muted, fontSize = (8.5f * s).sp, fontFamily = FontFamily.Monospace)),
                        topLeft = Offset(rect.left + 2f, y - 6f * s)
                    )
                }
            }
            k % 4 == 0 -> drawLine(Palette.BeatGrid, Offset(grid.left, y), Offset(grid.right, y), 1f)
            k % 2 == 0 -> drawLine(Color(0xFF20242C), Offset(grid.left, y), Offset(grid.right, y), 1f)
        }
    }

    // A-B loop lines
    if (engine.hasLoop) {
        for ((barI, tag) in listOf(engine.loopA!! to "A", (engine.loopB!! + 1) to "B")) {
            val y = (hitY - (barI * bpb - pos) * ppb).toFloat()
            if (y in grid.top..grid.bottom) {
                drawLine(Palette.Amber, Offset(grid.left, y), Offset(grid.right, y), 2f)
                drawText(
                    measurer.measure(tag, TextStyle(color = Palette.Amber, fontSize = (10f * s).sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)),
                    topLeft = Offset(rect.left + 4f, y - 7f * s)
                )
            }
        }
    }

    // Hit line flash
    for ((i, lane) in lanes.withIndex()) {
        val fl = engine.padFlashes[lane] ?: continue
        val age = (nowSec - fl.timeSec).toFloat()
        if (age in 0f..0.4f) {
            val inten = exp(-age / 0.12f) * (0.3f + 0.7f * fl.vclass.volScale)
            val x0 = grid.left + i * colW
            drawRect(blend(Palette.Panel, lane.color(), inten), Offset(x0 + 2f, hitY - 5f * s), Size(colW - 4f, 10f * s))
        }
    }

    // Falling notes
    val song = engine.song
    if (song != null) {
        for (i in song.notes.indices) {
            val n = song.notes[i]
            if (engine.hasLoop && !engine.isNoteInLoop(n)) continue
            val y = (hitY - (n.beat - pos) * ppb).toFloat()
            if (y in (grid.top - 16f * s)..(grid.bottom + 12f * s)) {
                drawHighwayNote(n, grid, colW, y, engine, i in engine.playedNoteIndices, s, measurer)
            }
            if (engine.hasLoop && pos + viewBeats + 0.5 > engine.loopEndBeat) {
                val loopLen = engine.loopEndBeat - engine.loopStartBeat
                val yPrev = (hitY - (n.beat + loopLen - pos) * ppb).toFloat()
                if (yPrev in (grid.top - 16f * s)..(grid.bottom + 12f * s)) {
                    drawHighwayNote(n, grid, colW, yPrev, engine, false, s, measurer)
                }
            }
        }
    }

    drawLine(Palette.Text, Offset(grid.left, hitY), Offset(grid.right, hitY), 2f)

    // Bottom sockets matching guide lines
    for ((i, lane) in lanes.withIndex()) {
        val cx = grid.left + (i + 0.5f) * colW
        val active = engine.isLaneActive(lane)
        val col = if (active) lane.color() else blend(lane.color(), Palette.Panel, 0.72f)
        drawCircle(col, radius = max(3f, 3.8f * s), center = Offset(cx, rect.bottom - footH / 2f))
    }

    if (engine.inCountIn) {
        drawCenteredText(
            measurer, engine.countInNumber.toString(), Offset(grid.center.x, grid.center.y),
            TextStyle(color = Palette.Text, fontSize = (78f * s).sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        )
    }

    return anchors
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawHighwayNote(
    n: NoteEvent,
    grid: Rect,
    colW: Float,
    y: Float,
    engine: PlayAlongEngine,
    played: Boolean,
    s: Float,
    measurer: TextMeasurer,
) {
    val idx = DrumLane.HIGHWAY_ORDER.indexOf(n.lane)
    if (idx < 0 || played) return
    val cx = grid.left + (idx + 0.5f) * colW
    val active = engine.isLaneActive(n.lane)
    val fg = if (active) n.lane.color() else blend(n.lane.color(), Palette.Panel, 0.80f)
    val txtStyle = TextStyle(
        color = if (n.vclass == VClass.G) fg else Palette.Bg,
        fontSize = (8.5f * s).sp,
        fontWeight = FontWeight.Bold,
        fontFamily = FontFamily.Monospace,
    )
    when (n.vclass) {
        VClass.G -> {
            val rw = colW * 0.64f
            val rh = 18f * s
            drawRoundRect(fg, Offset(cx - rw / 2f, y - rh / 2f), Size(rw, rh), CornerRadius(9f * s), style = Stroke(2f))
            drawCenteredText(measurer, n.lane.code, Offset(cx, y), txtStyle)
        }
        VClass.N -> {
            val rw = colW * 0.74f
            val rh = 20f * s
            drawRoundRect(fg, Offset(cx - rw / 2f, y - rh / 2f), Size(rw, rh), CornerRadius(3f * s))
            drawCenteredText(measurer, n.lane.code, Offset(cx, y), txtStyle)
        }
        VClass.A -> {
            val rw = colW * 0.86f
            val rh = 25f * s
            drawRoundRect(fg, Offset(cx - rw / 2f, y - rh / 2f), Size(rw, rh), CornerRadius(3f * s))
            drawRoundRect(
                Palette.Bg,
                Offset(cx - rw / 2f + 3f * s, y - rh / 2f + 3f * s),
                Size(rw - 6f * s, rh - 6f * s),
                CornerRadius(2f * s),
                style = Stroke(max(1.2f, 2f * s))
            )
            drawCenteredText(measurer, ">${n.lane.code}", Offset(cx, y), txtStyle)
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDd65Chassis(
    box: Rect,
    s: Float,
    measurer: TextMeasurer,
) {
    val path = Path().apply {
        moveTo(box.left + 0.03f * box.width, box.top + 0.02f * box.height)
        lineTo(box.left + 0.97f * box.width, box.top + 0.02f * box.height)
        lineTo(box.left + 0.82f * box.width, box.top + 0.94f * box.height)
        lineTo(box.left + 0.18f * box.width, box.top + 0.97f * box.height)
        close()
    }
    drawPath(path, Color(0xFF0F1115))
    drawPath(path, Color(0xFF303642), style = Stroke(max(1.5f, 2f * s)))

    // Bottom-center display & buttons block (x: 0.42–0.58, y: 0.56–0.92)
    val ctrl = Rect(
        box.left + 0.42f * box.width,
        box.top + 0.56f * box.height,
        box.left + 0.58f * box.width,
        box.top + 0.92f * box.height,
    )
    drawRoundRect(Color(0xFF090A0D), ctrl.topLeft, ctrl.size, CornerRadius(6f * s))
    drawRoundRect(Palette.Grid, ctrl.topLeft, ctrl.size, CornerRadius(6f * s), style = Stroke(1f))

    drawCenteredText(
        measurer, "DD-65", Offset(ctrl.center.x, ctrl.top + ctrl.height * 0.28f),
        TextStyle(color = Palette.Muted, fontSize = ((if (box.width < 520f) 7f else 9f) * s).sp, fontWeight = FontWeight.Bold)
    )
    val ledW = ctrl.width * 0.56f
    val ledH = ctrl.height * 0.23f
    val led = Rect(ctrl.center.x - ledW / 2f, ctrl.top + ctrl.height * 0.46f, ctrl.center.x + ledW / 2f, ctrl.top + ctrl.height * 0.46f + ledH)
    drawRoundRect(Palette.LedBg, led.topLeft, led.size, CornerRadius(2f))
    drawRoundRect(Color(0xFF3C1414), led.topLeft, led.size, CornerRadius(2f), style = Stroke(1f))
    drawCenteredText(
        measurer, "001", led.center,
        TextStyle(color = Palette.LedText, fontSize = ((if (box.width < 520f) 7f else 9f) * s).sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
    )
    val by = ctrl.top + ctrl.height * 0.83f
    for (bi in 0..3) {
        val bx = ctrl.left + ctrl.width * (0.20f + bi * 0.20f)
        drawCircle(Color(0xFF383E4A), radius = max(1.8f, 2.5f * s), center = Offset(bx, by))
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDd65Pads(
    shapes: List<PadGeometry>,
    engine: PlayAlongEngine,
    upcoming: Map<DrumLane, NoteEvent>,
    flashes: Map<DrumLane, PadFlash>,
    nowSec: Double,
    big: Boolean,
    s: Float,
    measurer: TextMeasurer,
) {
    val lookBeats = engine.bpb
    val barS = if (engine.beatsPerSec > 0) max(0.05, lookBeats / engine.beatsPerSec) else 1.0

    for (sh in shapes) {
        val lane = sh.lane
        val col = lane.color()
        val active = engine.isLaneActive(lane)
        val baseCol = if (active) col else blend(col, Palette.Panel, 0.72f)

        val fl = flashes[lane]
        val hitInten = if (fl != null) {
            val age = (nowSec - fl.timeSec).toFloat()
            if (age >= 0f) exp(-age / 0.16f) * (0.30f + 0.70f * fl.vclass.volScale) else 0f
        } else 0f

        val note = upcoming[lane]
        var ringP: Float? = null
        var pulse = 0f
        if (note != null && engine.beatsPerSec > 0) {
            val ttS = max(0.0, (note.beat - engine.posBeats) / engine.beatsPerSec)
            ringP = (1.0 - (ttS / barS).coerceIn(0.0, 1.0)).toFloat()
            if (ttS <= 0.250) {
                pulse = 0.45f + 0.55f * (0.5f + 0.5f * sin(nowSec * 28.0).toFloat())
            }
        }

        val inten = max(hitInten * 0.9f, pulse * 0.55f)
        val fill = blend(Color(0xFF0F1115), col, inten)
        val edge = if (pulse > 0.6f) Palette.Text else blend(baseCol, Palette.Panel, 0.25f)
        val bright = hitInten > 0.55f || pulse > 0.65f
        val labCol = if (bright) Palette.Bg else if (active) Palette.Text else Palette.Muted

        if (sh.rect == null) {
            val r = sh.radius
            drawCircle(fill, r, sh.center)
            drawCircle(edge, r, sh.center, style = Stroke(max(1.8f, 2.2f * s)))
            if (hitInten > 0.25f) {
                val ext = (3f + 7f * hitInten) * s
                drawCircle(if (hitInten > 0.6f) Palette.Text else col, r + ext, sh.center, style = Stroke(max(1.2f, (1f + 2.5f * hitInten) * s)))
            }
            if (ringP != null && note != null) {
                val rr = r * (1.0f + 0.85f * (1.0f - ringP))
                val rw = (when (note.vclass) { VClass.G -> 1.2f; VClass.N -> 2.8f; VClass.A -> 4.0f }) * s
                drawCircle(col, rr, sh.center, style = Stroke(rw))
                if (note.vclass == VClass.A) {
                    drawCircle(col, rr + 5f * s, sh.center, style = Stroke(1f))
                }
            }
            drawCenteredText(
                measurer, lane.code, Offset(sh.center.x, sh.center.y - (if (big) 8f else 5f) * s),
                TextStyle(color = labCol, fontSize = ((if (big) 19f else 13f) * s).sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            )
            drawCenteredText(
                measurer, lane.label, Offset(sh.center.x, sh.center.y + (if (big) 12f else 9f) * s),
                TextStyle(color = if (bright) labCol else Palette.Muted, fontSize = ((if (big) 8.5f else 6.5f) * s).sp, fontFamily = FontFamily.Monospace)
            )
        } else {
            val r = sh.rect
            drawRoundRect(fill, r.topLeft, r.size, CornerRadius(4f * s))
            drawRoundRect(edge, r.topLeft, r.size, CornerRadius(4f * s), style = Stroke(max(1.8f, 2.2f * s)))
            if (hitInten > 0.25f) {
                val inf = (3f + 7f * hitInten) * s
                drawRoundRect(
                    if (hitInten > 0.6f) Palette.Text else col,
                    Offset(r.left - inf / 2f, r.top - inf / 2f),
                    Size(r.width + inf, r.height + inf),
                    CornerRadius(5f * s),
                    style = Stroke(max(1.2f, (1f + 2f * hitInten) * s))
                )
            }
            if (ringP != null && note != null) {
                val inf = 2f * r.height * 0.72f * (1f - ringP)
                val rw = (when (note.vclass) { VClass.G -> 1.2f; VClass.N -> 2.8f; VClass.A -> 4.0f }) * s
                drawRoundRect(
                    col,
                    Offset(r.left - inf / 2f, r.top - inf / 2f),
                    Size(r.width + inf, r.height + inf),
                    CornerRadius(5f * s),
                    style = Stroke(rw)
                )
            }
            val pTag = if (lane == DrumLane.HIHAT_PEDAL) "P2  PEDAL 2 · HH" else "P1  PEDAL 1 · KICK"
            val shortTag = if (lane == DrumLane.HIHAT_PEDAL) "P2  HH" else "P1  KICK"
            drawCenteredText(
                measurer, if (big) pTag else shortTag, r.center,
                TextStyle(color = labCol, fontSize = ((if (big) 11f else 9.5f) * s).sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCenteredText(
    measurer: TextMeasurer,
    text: String,
    center: Offset,
    style: TextStyle,
) {
    val result = measurer.measure(text, style)
    drawText(result, topLeft = Offset(center.x - result.size.width / 2f, center.y - result.size.height / 2f))
}
