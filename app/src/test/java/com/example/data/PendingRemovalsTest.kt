package com.example.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingRemovalsTest {
    @Test fun hidesExactPathsOnlyWhileTheDeleteRuns() {
        val movie = "/test-delete/movie.mp4"
        val song = "/test-delete/song.mp3"
        fun hidden(path: String) = PendingRemovals.isHidden(path, PendingRemovals.hiddenPaths.value)
        try {
            PendingRemovals.begin(setOf(movie, song))
            assertTrue(hidden(movie))
            assertTrue(hidden(song))
            assertFalse(hidden("/test-delete/movie.mp4.part"))
            assertFalse(hidden(""))
            PendingRemovals.finish(setOf(song))
            assertTrue(hidden(movie))
            assertFalse(hidden(song))
        } finally {
            PendingRemovals.finish(setOf(movie, song))
        }
        assertFalse(hidden(movie))
    }
}
