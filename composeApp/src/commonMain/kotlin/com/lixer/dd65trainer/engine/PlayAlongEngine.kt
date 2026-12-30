package com.lixer.dd65trainer.engine

import com.lixer.dd65trainer.model.DrumLane
import com.lixer.dd65trainer.model.Isolation
import com.lixer.dd65trainer.model.NoteEvent
import com.lixer.dd65trainer.model.Song
import com.lixer.dd65trainer.model.VClass
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class PlaybackState { IDLE, RUNNING, PAUSED }

data class GuideHit(
    val lane: DrumLane,
    val vclass: VClass,
    val playAudio: Boolean,
    val timeSec: Double,
)

data class PadFlash(
    val lane: DrumLane,
    val vclass: VClass,
    val timeSec: Double,
)

/**
 * Pure Kotlin Play-Along engine (no platform/Compose dependencies).
 * Driven monotonically by `update(nowSec)`.
 */
class PlayAlongEngine {
    var song: Song? = null
        private set

    var state: PlaybackState = PlaybackState.IDLE
        private set

    var speedPercent: Int = 100
        private set

    var guideSound: Boolean = true
    var guideVolume: Float = 0.85f
    var metronome: Boolean = true
    var countIn: Boolean = true
    var listenRepeat: Boolean = false
    var autoLoopSong: Boolean = true
    var isolation: Isolation = Isolation.ALL

    var loopA: Int? = null
        private set
    var loopB: Int? = null
        private set

    var posBeats: Double = 0.0
        private set
    var playStartBeat: Double = 0.0
        private set

    private var lastSec: Double = 0.0
    private var nextClickBeat: Int = 0
    private var nextNoteIdx: Int = 0

    val pendingHits: MutableList<GuideHit> = mutableListOf()
    val pendingClicks: MutableList<Boolean> = mutableListOf() // true = strong beat 1
    val padFlashes: MutableMap<DrumLane, PadFlash> = mutableMapOf()
    val playedNoteIndices: MutableSet<Int> = mutableSetOf()

    val bpm: Double get() = song?.bpm ?: 120.0
    val effBpm: Double get() = bpm * (speedPercent / 100.0)
    val beatsPerSec: Double get() = effBpm / 60.0
    val bpb: Double get() = song?.beatsPerBar ?: 4.0
    val songEndBeat: Double get() = song?.totalBeats ?: 0.0

    val hasLoop: Boolean get() = loopA != null && loopB != null
    val loopStartBeat: Double get() = (loopA ?: 0) * bpb
    val loopEndBeat: Double get() = ((loopB ?: 0) + 1) * bpb

    val inCountIn: Boolean
        get() = state == PlaybackState.RUNNING && posBeats < playStartBeat - 1e-9

    val countInNumber: Int
        get() {
            if (!inCountIn) return 0
            val bpbI = max(1, bpb.roundToInt())
            val raw = floor(posBeats - playStartBeat).toInt() + bpbI + 1
            return raw.coerceIn(1, bpbI)
        }

    fun currentBar(): Int {
        val s = song ?: return 0
        val idx = floor(max(0.0, posBeats) / bpb).toInt()
        return idx.coerceIn(0, max(0, s.bars - 1))
    }

    fun currentBeatInBar(): Int {
        val bpbI = max(1, bpb.roundToInt())
        val raw = floor(max(0.0, posBeats) % bpb).toInt() + 1
        return raw.coerceIn(1, bpbI)
    }

    /**
     * In Listen & Repeat mode:
     * - bars 0..1 (relative to playStartBeat) = LISTEN (guide audio ON)
     * - bars 2..3 (relative to playStartBeat) = REPEAT (guide audio MUTED, visuals + click remain)
     */
    fun isListenPhase(): Boolean {
        if (!listenRepeat) return true
        if (inCountIn) return false
        val relBeat = max(0.0, posBeats - playStartBeat)
        val relBar = floor(relBeat / bpb).toInt()
        return (relBar % 4) < 2
    }

    fun listenRepeatLabel(): String {
        if (!listenRepeat) return ""
        if (inCountIn) return "COUNT-IN"
        return if (isListenPhase()) "LISTEN" else "REPEAT"
    }

    fun isLaneActive(lane: DrumLane): Boolean = lane in isolation.lanes

    fun isNoteInLoop(note: NoteEvent): Boolean =
        !hasLoop || (note.beat >= loopStartBeat - 1e-9 && note.beat < loopEndBeat - 1e-9)

    fun load(newSong: Song, resetLoop: Boolean = true) {
        song = newSong
        if (resetLoop) {
            loopA = null
            loopB = null
        }
        state = PlaybackState.IDLE
        posBeats = 0.0
        playStartBeat = 0.0
        nextNoteIdx = 0
        nextClickBeat = 0
        pendingHits.clear()
        pendingClicks.clear()
        padFlashes.clear()
        playedNoteIndices.clear()
    }

    fun start(nowSec: Double) {
        val s = song ?: return
        val startBar = if (hasLoop) loopA!! else 0
        playStartBeat = startBar.coerceIn(0, max(0, s.bars - 1)) * bpb
        posBeats = playStartBeat - if (countIn) bpb else 0.0
        lastSec = nowSec
        nextClickBeat = ceil(posBeats - 1e-9).toInt()
        nextNoteIdx = findFirstNoteAtOrAfter(s.notes, playStartBeat - 1e-9)
        pendingHits.clear()
        pendingClicks.clear()
        playedNoteIndices.clear()
        state = PlaybackState.RUNNING
    }

    fun stop() {
        state = PlaybackState.IDLE
        pendingHits.clear()
        pendingClicks.clear()
    }

    fun togglePause(nowSec: Double) {
        when (state) {
            PlaybackState.RUNNING -> state = PlaybackState.PAUSED
            PlaybackState.PAUSED -> {
                lastSec = nowSec
                state = PlaybackState.RUNNING
            }
            PlaybackState.IDLE -> start(nowSec)
        }
    }

    fun setSpeed(pct: Int) {
        val snapped = ((pct / 5.0).roundToInt() * 5).coerceIn(40, 100)
        speedPercent = snapped
    }

    fun setGuideVol(vol: Float) {
        guideVolume = ((vol * 100f).roundToInt() / 100f).coerceIn(0f, 1f)
    }

    fun setLoopA() {
        val b = currentBar()
        loopA = b
        if (loopB == null || loopB!! < b) loopB = b
    }

    fun setLoopB() {
        val b = currentBar()
        if (loopA == null) loopA = 0
        loopB = max(b, loopA!!)
    }

    fun clearLoop() {
        loopA = null
        loopB = null
    }

    fun toggleLoop() {
        val s = song ?: return
        if (hasLoop) {
            clearLoop()
        } else {
            val a = currentBar()
            loopA = a
            loopB = min(s.bars - 1, a + 3)
        }
    }

    fun seekBars(deltaBars: Int, nowSec: Double) {
        val s = song ?: return
        val cur = floor(max(0.0, posBeats) / bpb).toInt()
        val lo = if (hasLoop) loopA!! else 0
        val hi = if (hasLoop) loopB!! else max(0, s.bars - 1)
        val target = (cur + deltaBars).coerceIn(lo, hi)
        posBeats = target * bpb
        nextNoteIdx = findFirstNoteAtOrAfter(s.notes, posBeats - 1e-9)
        nextClickBeat = ceil(posBeats - 1e-9).toInt()
        lastSec = nowSec
        pendingHits.clear()
        pendingClicks.clear()
        playedNoteIndices.clear()
    }

    fun registerManualHit(lane: DrumLane, vclass: VClass, nowSec: Double) {
        padFlashes[lane] = PadFlash(lane, vclass, nowSec)
    }

    fun update(nowSec: Double) {
        val s = song ?: return
        if (state != PlaybackState.RUNNING) {
            lastSec = nowSec
            return
        }
        val dt = (nowSec - lastSec).coerceIn(0.0, 0.1)
        lastSec = nowSec
        posBeats += dt * beatsPerSec

        if (hasLoop && posBeats >= loopEndBeat) {
            posBeats = loopStartBeat + (posBeats - loopEndBeat)
            if (posBeats < loopStartBeat || posBeats >= loopEndBeat) posBeats = loopStartBeat
            nextNoteIdx = findFirstNoteAtOrAfter(s.notes, loopStartBeat - 1e-9)
            nextClickBeat = ceil(posBeats - 1e-9).toInt()
            playedNoteIndices.clear()
        }

        val bpbI = max(1, bpb.roundToInt())
        while (posBeats >= nextClickBeat) {
            if (metronome || nextClickBeat < playStartBeat - 1e-9) {
                val mod = ((nextClickBeat % bpbI) + bpbI) % bpbI
                pendingClicks.add(mod == 0)
            }
            nextClickBeat += 1
        }

        triggerNotes(s, nowSec)

        if (!hasLoop && posBeats >= songEndBeat) {
            if (autoLoopSong) {
                posBeats -= songEndBeat
                if (posBeats < 0.0 || posBeats >= songEndBeat) posBeats = 0.0
                playStartBeat = 0.0
                nextNoteIdx = 0
                nextClickBeat = ceil(posBeats - 1e-9).toInt()
                playedNoteIndices.clear()
                triggerNotes(s, nowSec)
            } else {
                state = PlaybackState.IDLE
            }
        }
    }

    private fun triggerNotes(s: Song, nowSec: Double) {
        if (posBeats < playStartBeat - 1e-9) return
        val notes = s.notes
        while (nextNoteIdx < notes.size) {
            val n = notes[nextNoteIdx]
            if (n.beat > posBeats + 1e-9) break
            val idx = nextNoteIdx
            nextNoteIdx += 1
            if (!isLaneActive(n.lane) || !isNoteInLoop(n)) continue
            playedNoteIndices.add(idx)
            val playAudio = guideSound && isListenPhase()
            padFlashes[n.lane] = PadFlash(n.lane, n.vclass, nowSec)
            pendingHits.add(GuideHit(n.lane, n.vclass, playAudio, nowSec))
        }
    }

    /**
     * Earliest upcoming active note per lane within [posBeats - 0.05, posBeats + lookBeats].
     */
    fun upcomingByLane(lookBeats: Double): Map<DrumLane, NoteEvent> {
        val s = song ?: return emptyMap()
        if (state != PlaybackState.RUNNING && state != PlaybackState.PAUSED) return emptyMap()
        val out = mutableMapOf<DrumLane, NoteEvent>()
        val lo = findFirstNoteAtOrAfter(s.notes, posBeats - 0.05)
        for (i in lo until s.notes.size) {
            val n = s.notes[i]
            if (n.beat > posBeats + lookBeats) break
            if (i in playedNoteIndices) continue
            if (!isLaneActive(n.lane) || !isNoteInLoop(n)) continue
            if (n.lane !in out) out[n.lane] = n
        }
        return out
    }

    private fun findFirstNoteAtOrAfter(notes: List<NoteEvent>, targetBeat: Double): Int {
        var lo = 0
        var hi = notes.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (notes[mid].beat < targetBeat) lo = mid + 1 else hi = mid
        }
        return lo
    }
}
