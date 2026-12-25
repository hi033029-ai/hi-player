package com.example.player

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

class MatroskaChaptersTest {
    @Test
    fun `reads chapter names and start times from an mkv`() {
        val url = requireNotNull(javaClass.classLoader?.getResource("chapters_fixture.mkv"))
        val chapters = RandomAccessFile(File(url.toURI()), "r").channel.use { MatroskaChapters.readChannel(it) }
        assertEquals(listOf(VideoChapter("Intro", 0L), VideoChapter("Fight", 2000L)), chapters)
    }

    @Test
    fun `recognises matroska names`() {
        assertEquals(true, MatroskaChapters.looksLikeMatroska("/x/Movie.MKV", "video/x-matroska", "Movie"))
        assertEquals(false, MatroskaChapters.looksLikeMatroska("/x/Movie.mp4", "video/mp4", "Movie"))
    }
}
