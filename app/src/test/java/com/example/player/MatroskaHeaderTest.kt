package com.example.player

import com.example.playback.keepsLoadingPastLimit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

class MatroskaHeaderTest {
    private fun header(name: String): MatroskaHeader.Info? {
        val url = requireNotNull(javaClass.classLoader?.getResource(name))
        return RandomAccessFile(File(url.toURI()), "r").channel.use { MatroskaHeader.readChannel(it) }
    }

    @Test
    fun `an HEVC film is known from its own header and lists its key frames`() {
        val info = requireNotNull(header("hevc_keyframes_fixture.mkv"))
        assertTrue(info.alwaysMedia3)
        assertEquals("V_MPEGH/ISO/HEVC", info.videoTracks.single().codec)
        assertEquals(64 to 36, info.videoTracks.single().displaySize)
        assertArrayEquals(longArrayOf(0L, 4_000L, 8_000L), info.keyFramesMs)
    }

    @Test
    fun `a film in another format still gets the full check`() {
        val info = header("chapters_fixture.mkv")
        assertNotNull(info)
        assertFalse(info!!.alwaysMedia3)
    }

    @Test
    fun `a file that is not matroska has no header`() {
        val file = File.createTempFile("not-a-film", ".mkv").apply { writeBytes(ByteArray(4_096) { 7 }) }
        try {
            RandomAccessFile(file, "r").channel.use { assertNull(MatroskaHeader.readChannel(it)) }
        } finally { file.delete() }
    }

    @Test
    fun `continuing starts at the key frame just before the saved place`() {
        val keyFrames = longArrayOf(0L, 4_000L, 8_000L, 40_000L)
        assertEquals(4_000L, resumeAtKeyFrame(7_999L, keyFrames))
        assertEquals(8_000L, resumeAtKeyFrame(8_000L, keyFrames))
        assertEquals("Never jumps far back", 30_000L, resumeAtKeyFrame(30_000L, keyFrames))
        assertEquals("Starting over stays at the start", 0L, resumeAtKeyFrame(0L, keyFrames))
        assertEquals("Unknown key frames keep the exact place", 7_999L, resumeAtKeyFrame(7_999L, LongArray(0)))
    }

    @Test
    fun `the next seconds keep loading past the limit only while memory is free`() {
        val mb = 1024L * 1024
        assertTrue(keepsLoadingPastLimit(1_000_000L, 1f, 200 * mb, 512 * mb))
        assertFalse("Enough is ready", keepsLoadingPastLimit(4_000_000L, 1f, 200 * mb, 512 * mb))
        assertTrue("Faster playback needs more", keepsLoadingPastLimit(4_000_000L, 2f, 200 * mb, 512 * mb))
        assertFalse("Memory is short", keepsLoadingPastLimit(1_000_000L, 1f, 400 * mb, 512 * mb))
    }
}
