package com.example.lyrics

import org.junit.Assert.*
import org.junit.Test

class LyricsQueryTest {
    @Test fun extractsArtistAndTitleFromDownloadedFilename() {
        assertEquals(LyricsQuery("Yellow", "Coldplay"), LyricsQuery.from("Coldplay - Yellow (Official Video).mp3", "Unknown Artist"))
    }
    @Test fun knownArtistIsNotOverwrittenByTitleHyphen() {
        assertEquals(LyricsQuery("Part One - Part Two", "Artist"), LyricsQuery.from("Part One - Part Two", "Artist"))
    }
    @Test fun unicodeTitlesRemainSearchable() {
        val q = LyricsQuery.from("हिंदी गीत", "कलाकार")
        assertEquals(1.0, q.score("हिंदी गीत", "कलाकार", 180000, 180.0), 0.001)
        assertTrue(LyricsQuery.normalize("أغنية عربية").contains("أغنية"))
    }
    @Test fun wrongSongArtistAndDurationAreRejected() {
        val q = LyricsQuery("Yellow", "Coldplay")
        assertEquals(0.0, q.score("Other Song", "Coldplay", 267000, 267.0), 0.001)
        assertEquals(0.0, q.score("Yellow", "Unrelated Singer", 267000, 267.0), 0.001)
        assertEquals(0.0, q.score("Yellow", "Coldplay", 267000, 30.0), 0.001)
    }
    @Test fun unknownArtistSearchStillRequiresTitleMatch() {
        val q = LyricsQuery.from("Yellow.mp3", "<unknown>")
        assertEquals("", q.artist)
        assertTrue(q.score("Yellow", "Coldplay", 0, 267.0) >= 0.6)
        assertEquals(0.0, q.score("Different", "Coldplay", 0, 267.0), 0.001)
    }
    @Test fun trackNumbersAreNotTreatedAsArtistOrTitle() {
        assertEquals(LyricsQuery("Yellow", ""), LyricsQuery.from("01 - Yellow.mp3", "<unknown>"))
        assertEquals(LyricsQuery("Yellow", "Coldplay"), LyricsQuery.from("07. Coldplay - Yellow.mp3", "Unknown Artist"))
        assertEquals(LyricsQuery("7 Rings", "Ariana Grande"), LyricsQuery.from("7 Rings", "Ariana Grande"))
        assertEquals(LyricsQuery("99 Problems", "Jay-Z"), LyricsQuery.from("99 Problems.mp3", "Jay-Z"))
    }
    @Test fun downloadSiteNamesAreCleaned() {
        assertEquals(LyricsQuery("Warriors", "Imagine Dragon"), LyricsQuery.from("Imagine_Dragon_-_Warriors_(mp3.pm)", "Unknown Artist"))
        assertEquals(LyricsQuery("Believer", "Imagine Dragons"), LyricsQuery.from("Imagine Dragons - Believer [www.songs.pk].mp3", "<unknown>"))
        assertEquals(LyricsQuery("Mr. Brightside", "The Killers"), LyricsQuery.from("Mr. Brightside", "The Killers"))
    }
}
