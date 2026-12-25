package com.example.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoFolderSelectionTest {
    @Test fun treeFolderIncludesDescendantsButNotSiblingPrefixes() {
        assertTrue(videoBelongsToSelectedFolder("path:/storage/Movies", "/storage/Movies/a/b.mp4", "a"))
        assertFalse(videoBelongsToSelectedFolder("path:/storage/Movies", "/storage/Movies2/a.mp4", "Movies2"))
        assertFalse(videoBelongsToSelectedFolder("path:/storage/Movies", "", "Movies"))
    }

    @Test fun flatFolderMatchesOnlyItsDirectFilesEvenWhenNamesRepeat() {
        val key = com.example.model.videoFolderKey("/one/Movies/a.mp4", "Movies")
        assertTrue(videoBelongsToSelectedFolder(key, "/one/Movies/b.mp4", "Movies"))
        assertFalse(videoBelongsToSelectedFolder(key, "/two/Movies/a.mp4", "Movies"))
        assertFalse(videoBelongsToSelectedFolder(key, "/one/Movies/child/a.mp4", "child"))
        assertFalse(videoBelongsToSelectedFolder(key, "", "Movies"))
        assertTrue(videoBelongsToSelectedFolder("name:Movies", "", "Movies"))
    }

    @Test fun everyDownloadAndDownloadsFolderIsOneFolder() {
        val key = com.example.model.videoFolderKey("/storage/emulated/0/Download/a.mp4", "Download")
        assertTrue(videoBelongsToSelectedFolder(key, "/storage/emulated/0/Downloads/b.mp4", "Downloads"))
        assertTrue(videoBelongsToSelectedFolder(key, "/storage/emulated/0/Some App/Downloads/c.mp4", "Downloads"))
        assertTrue(videoBelongsToSelectedFolder(key, "", "Downloads"))
        assertFalse(videoBelongsToSelectedFolder(key, "/storage/emulated/0/Download/Telegram/d.mp4", "Telegram"))
    }
}
