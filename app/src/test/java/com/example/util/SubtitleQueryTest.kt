package com.example.util

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleQueryTest {
    @Test fun splitsEpisodeTags() {
        assertEquals(SubtitleQuery("Show Name", season = 1, episode = 2), SubtitleQuery.from("Show Name S01E02"))
        assertEquals(SubtitleQuery("Show Name", season = 3, episode = 10), SubtitleQuery.from("Show.Name.3x10"))
    }
    @Test fun splitsTrailingYearButKeepsNumericTitles() {
        assertEquals(SubtitleQuery("Movie Name", year = 2020), SubtitleQuery.from("Movie.Name.2020"))
        assertEquals(SubtitleQuery("1917"), SubtitleQuery.from("1917"))
        assertEquals(SubtitleQuery("Blade Runner 2049", year = 2017), SubtitleQuery.from("Blade Runner 2049 (2017)"))
        assertEquals(SubtitleQuery("Blade Runner 2049"), SubtitleQuery.from("Blade Runner 2049"))
    }
    @Test fun openSubtitlesHashAddsSizeAndLittleEndianSums() {
        val size = 200_000L
        val bytes = ByteArray(size.toInt()).also { it[0] = 1; it[size.toInt() - 65_536] = 2 }
        val hash = FreeSubtitles.openSubtitlesHash(size) { buffer, position ->
            val count = minOf(buffer.remaining().toLong(), size - position).toInt()
            buffer.put(bytes, position.toInt(), count); count
        }
        assertEquals("%016x".format(size + 1 + 2), hash)
        assertEquals(null, FreeSubtitles.openSubtitlesHash(1_000) { _, _ -> 0 })
    }
}
