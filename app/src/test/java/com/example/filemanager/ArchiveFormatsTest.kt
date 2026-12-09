package com.example.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveFormatsTest {
    @Test fun recognisesSplitSetsByWhatWasSplit() {
        assertEquals(ArchiveFormats.Kind.SEVEN_Z, ArchiveFormats.kind("Movie.7z.001"))
        assertEquals(ArchiveFormats.Kind.ZIP, ArchiveFormats.kind("Movie.zip.002"))
        assertEquals(ArchiveFormats.Kind.RAR, ArchiveFormats.kind("Movie.part2.rar"))
        assertEquals(ArchiveFormats.Kind.RAR, ArchiveFormats.kind("Movie.r00"))
        assertEquals(ArchiveFormats.Kind.OTHER, ArchiveFormats.kind("Movie.z01"))
        assertNull(ArchiveFormats.kind("Movie.mp4.001"))
        assertNull(ArchiveFormats.kind("Movie.mkv"))
    }

    @Test fun canExtractEveryKnownKindButOther() {
        assertTrue(ArchiveFormats.canExtract("a.rar"))
        assertTrue(ArchiveFormats.canExtract("a.tar.gz"))
        assertFalse(ArchiveFormats.canExtract("a.z01"))
        assertFalse(ArchiveFormats.canExtract("a.cab"))
    }

    @Test fun folderNameDropsArchiveAndPartExtensions() {
        assertEquals("Movie", ArchiveFormats.baseName("Movie.part01.rar"))
        assertEquals("Movie", ArchiveFormats.baseName("Movie.r03"))
        assertEquals("Movie", ArchiveFormats.baseName("Movie.7z.001"))
        assertEquals("Movie", ArchiveFormats.baseName("Movie.tar.gz"))
        assertEquals("Movie.2024", ArchiveFormats.baseName("Movie.2024.zip"))
    }

    @Test fun splitNamesAreSpotted() {
        assertTrue(ArchiveParts.looksSplit("Movie.part1.rar"))
        assertTrue(ArchiveParts.looksSplit("Movie.7z.001"))
        assertTrue(ArchiveParts.looksSplit("Movie.r00"))
        assertFalse(ArchiveParts.looksSplit("Movie.rar"))
        assertFalse(ArchiveParts.looksSplit("Movie.zip"))
    }

    @Test fun episodesSortInNaturalOrder() {
        val names = listOf("Episode 10.mkv", "Episode 2.mkv", "Episode 1.mkv", "episode 3.mkv")
        assertEquals(listOf("Episode 1.mkv", "Episode 2.mkv", "episode 3.mkv", "Episode 10.mkv"), names.sortedWith(naturalNameOrder))
    }
}
