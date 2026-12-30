package com.lixer.dd65trainer.model

import kotlinx.serialization.Serializable

@Serializable
enum class DrumGroup { KICK, SNARE, HAT, TOM }

/**
 * Exact Yamaha DD-65 Kit 01 (Stereo Kit 1) layout.
 * Coordinates (nx, ny) and radius rRel are relative to the 1.45:1 trapezoid chassis.
 */
enum class DrumLane(
    val id: String,
    val code: String,
    val label: String,
    val group: DrumGroup,
    val midiNotes: List<Int>,
    val isPedal: Boolean,
    val nx: Float,
    val ny: Float,
    val rRel: Float,
) {
    CRASH("crash", "U1", "CRASH", DrumGroup.HAT, listOf(49), false, 0.11f, 0.16f, 0.084f),
    HIHAT("hihat", "U2", "HI-HAT", DrumGroup.HAT, listOf(42, 46), false, 0.17f, 0.42f, 0.084f),
    SNARE("snare", "D1", "SNARE", DrumGroup.SNARE, listOf(38), false, 0.26f, 0.71f, 0.116f),
    HIHAT_PEDAL("hihat_pedal", "P2", "PEDAL HH", DrumGroup.HAT, listOf(44), true, 0.31f, 1.0f, 0.0f),
    TOM_HI("tom_hi", "D2", "TOM HI", DrumGroup.TOM, listOf(50, 48), false, 0.375f, 0.32f, 0.116f),
    TOM_MID("tom_mid", "D3", "TOM MID", DrumGroup.TOM, listOf(47, 45), false, 0.625f, 0.32f, 0.116f),
    KICK("kick", "P1", "KICK", DrumGroup.KICK, listOf(36), true, 0.69f, 1.0f, 0.0f),
    TOM_FLOOR("tom_floor", "D4", "FLOOR TOM", DrumGroup.TOM, listOf(43, 41), false, 0.74f, 0.71f, 0.116f),
    SPLASH("splash", "U3", "SPLASH", DrumGroup.HAT, listOf(55), false, 0.83f, 0.42f, 0.084f),
    RIDE("ride", "U4", "RIDE", DrumGroup.HAT, listOf(51), false, 0.89f, 0.16f, 0.084f);

    companion object {
        /** Left-to-right highway columns strictly sorted by physical X coordinate (zero crossing guide lines). */
        val HIGHWAY_ORDER: List<DrumLane> = listOf(
            CRASH, HIHAT, SNARE, HIHAT_PEDAL, TOM_HI,
            TOM_MID, KICK, TOM_FLOOR, SPLASH, RIDE
        )

        val PADS: List<DrumLane> = entries.filter { !it.isPedal }
        val PEDALS: List<DrumLane> = listOf(HIHAT_PEDAL, KICK)
        val BY_ID: Map<String, DrumLane> = entries.associateBy { it.id }

        fun fromId(id: String): DrumLane? = BY_ID[id]
    }
}

enum class VClass(val code: String, val vel: Int, val volScale: Float) {
    G("G", 40, 0.32f),
    N("N", 76, 0.70f),
    A("A", 112, 1.00f);

    companion object {
        fun fromCode(code: String): VClass = when (code.uppercase()) {
            "G" -> G
            "A" -> A
            else -> N
        }
    }
}

enum class Isolation(val label: String, val lanes: Set<DrumLane>) {
    ALL("ALL", DrumLane.entries.toSet()),
    HANDS("HANDS", DrumLane.entries.filter { !it.isPedal }.toSet()),
    KICK_SNARE("KICK+SNARE", setOf(DrumLane.KICK, DrumLane.SNARE)),
    HIHAT("HI-HAT", setOf(DrumLane.HIHAT, DrumLane.HIHAT_PEDAL));
}

@Serializable
data class NoteJson(
    val beat: Double,
    val lane: String,
    val vclass: String,
)

@Serializable
data class SongJson(
    val title: String,
    val artist: String,
    val bpm: Double,
    val bars: Int,
    val beatsPerBar: Double = 4.0,
    val blurb: String = "",
    val notes: List<NoteJson> = emptyList(),
)

data class NoteEvent(
    val beat: Double,
    val lane: DrumLane,
    val vclass: VClass,
)

data class Song(
    val title: String,
    val artist: String,
    val bpm: Double,
    val bars: Int,
    val beatsPerBar: Double,
    val blurb: String,
    val notes: List<NoteEvent>,
) {
    val totalBeats: Double get() = bars * beatsPerBar

    companion object {
        fun fromJson(src: SongJson): Song {
            val parsed = src.notes.mapNotNull { n ->
                val lane = DrumLane.fromId(n.lane) ?: return@mapNotNull null
                NoteEvent(n.beat, lane, VClass.fromCode(n.vclass))
            }.sortedWith(compareBy({ it.beat }, { DrumLane.HIGHWAY_ORDER.indexOf(it.lane) }))
            return Song(src.title, src.artist, src.bpm, src.bars, src.beatsPerBar, src.blurb, parsed)
        }
    }
}

/**
 * Default per-pad multipliers tuned so hihat_pedal never masks kick or snare.
 */
fun defaultPadVolumes(): Map<String, Float> = mapOf(
    "kick" to 1.00f,
    "snare" to 1.00f,
    "hihat" to 0.72f,
    "hihat_pedal" to 0.42f,
    "tom_hi" to 0.88f,
    "tom_mid" to 0.88f,
    "tom_floor" to 0.92f,
    "crash" to 0.75f,
    "ride" to 0.72f,
    "splash" to 0.72f,
)

@Serializable
data class AppConfig(
    val speedPercent: Int = 100,
    val guideSound: Boolean = true,
    val guideVolume: Float = 0.85f,
    val metronome: Boolean = true,
    val countIn: Boolean = true,
    val listenRepeat: Boolean = false,
    val bigPadMap: Boolean = false,
    val isolationName: String = "ALL",
    val padVolumes: Map<String, Float> = defaultPadVolumes(),
    val lastSongIndex: Int = 0,
) {
    fun padVolume(lane: DrumLane): Float =
        (padVolumes[lane.id] ?: defaultPadVolumes()[lane.id] ?: 1.0f).coerceIn(0f, 1.5f)
}

data class UpdateInfo(
    val tagName: String,
    val version: String,
    val notes: String,
    val htmlUrl: String,
    val assetName: String,
    val downloadUrl: String,
    val sha256Url: String? = null,
    val expectedSha256: String? = null,
)
