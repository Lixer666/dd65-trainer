package com.lixer.dd65trainer

import com.lixer.dd65trainer.engine.PlayAlongEngine
import com.lixer.dd65trainer.engine.PlaybackState
import com.lixer.dd65trainer.model.DrumLane
import com.lixer.dd65trainer.model.Isolation
import com.lixer.dd65trainer.model.NoteEvent
import com.lixer.dd65trainer.model.Song
import com.lixer.dd65trainer.model.VClass
import com.lixer.dd65trainer.updater.GitHubReleaseParser
import com.lixer.dd65trainer.updater.SemVer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineTest {
    private fun demoSong(): Song {
        val notes = mutableListOf<NoteEvent>()
        for (bar in 0 until 8) {
            val base = bar * 4.0
            notes.add(NoteEvent(base + 0.0, DrumLane.KICK, VClass.N))
            notes.add(NoteEvent(base + 1.0, DrumLane.SNARE, VClass.A))
            notes.add(NoteEvent(base + 2.0, DrumLane.HIHAT, VClass.G))
            notes.add(NoteEvent(base + 3.0, DrumLane.RIDE, VClass.N))
        }
        return Song("Test", "Artist", 120.0, 8, 4.0, "", notes)
    }

    @Test
    fun kit01LayoutMatchesDd65() {
        assertEquals("RIDE", DrumLane.RIDE.label)
        assertEquals("U4", DrumLane.RIDE.code)
        assertEquals("SPLASH", DrumLane.SPLASH.label)
        assertEquals("U3", DrumLane.SPLASH.code)
        assertEquals(
            listOf("U1", "U2", "D1", "P2", "D2", "D3", "P1", "D4", "U3", "U4"),
            DrumLane.HIGHWAY_ORDER.map { it.code }
        )
    }

    @Test
    fun listenRepeatMutesBars3And4() {
        val e = PlayAlongEngine()
        e.load(demoSong())
        e.countIn = false
        e.listenRepeat = true
        e.start(0.0)

        var audioOn = 0
        var audioOff = 0
        var t = 0.0
        for (i in 0 until 60 * 10) {
            t += 1.0 / 60.0
            e.update(t)
            for (h in e.pendingHits) {
                if (h.playAudio) audioOn++ else audioOff++
            }
            e.pendingHits.clear()
        }
        assertTrue(audioOn > 0, "Expected audio ON hits during LISTEN bars")
        assertTrue(audioOff > 0, "Expected audio MUTE hits during REPEAT bars")
    }

    @Test
    fun seekAndLoopWorkCleanly() {
        val e = PlayAlongEngine()
        e.load(demoSong())
        e.countIn = false
        e.start(0.0)
        e.seekBars(3, 0.0)
        assertEquals(3, e.currentBar())
        e.toggleLoop()
        assertTrue(e.hasLoop)
        assertEquals(3, e.loopA)
        assertEquals(6, e.loopB)
        e.isolation = Isolation.KICK_SNARE
        assertTrue(e.isLaneActive(DrumLane.KICK))
        assertFalse(e.isLaneActive(DrumLane.HIHAT))
        assertEquals(PlaybackState.RUNNING, e.state)
    }

    @Test
    fun semverAndReleaseParser() {
        assertTrue(SemVer.isNewer("1.0.1", "1.0.0"))
        assertTrue(SemVer.isNewer("v1.2.0", "1.1.9"))
        assertFalse(SemVer.isNewer("1.0.0", "1.0.0"))
        assertFalse(SemVer.isNewer("0.9.9", "1.0.0"))

        val payload = """
            {
              "tag_name": "v1.1.0",
              "body": "Новий фікс аудіо",
              "html_url": "https://github.com/Lixer666/dd65-trainer/releases/tag/v1.1.0",
              "assets": [
                {"name": "dd65-trainer-v1.1.0.apk", "browser_download_url": "https://example.com/app.apk"},
                {"name": "dd65-trainer-v1.1.0-linux.tar.gz", "browser_download_url": "https://example.com/app.tar.gz"},
                {"name": "SHA256SUMS.txt", "browser_download_url": "https://example.com/SHA256SUMS.txt"}
              ]
            }
        """.trimIndent()
        val linux = GitHubReleaseParser.parseLatest(payload, "1.0.0") { it.endsWith("-linux.tar.gz") }
        assertNotNull(linux)
        assertEquals("1.1.0", linux.version)
        assertEquals("dd65-trainer-v1.1.0-linux.tar.gz", linux.assetName)
        assertNotNull(linux.sha256Url)

        val sameVer = GitHubReleaseParser.parseLatest(payload, "1.1.0") { it.endsWith(".apk") }
        assertNull(sameVer)
    }
}
