package com.example.data

import android.net.Uri
import com.example.model.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OwnDownloadsTest {
    private val folder = "/storage/emulated/0/Download"
    private fun growing(title: String, file: String, directory: String = folder) = VideoItem(
        id = file.hashCode().toLong(), uri = Uri.parse("file://$directory/$file"), title = title, path = "$directory/$file",
        folderName = directory.substringAfterLast('/'), isPartialDownload = true)
    private val own = growing("Film.S01E16.2160p.mkv", "17.part", "/data/user/0/com.hiOne.og/no_backup/browser_downloads")
        .copy(libraryFolderPath = folder, downloadTotalBytes = 100)

    @Test fun aRunningDownloadIsOneCard() {
        val hidden = growing("Film.S01E16.2160p.mkv", ".pending-1767-Film.S01E16.2160p.mkv")
        assertEquals(listOf(own), withOwnDownloads(listOf(hidden), listOf(own)))
        // The name was taken by an earlier download, so Android numbered the new file.
        val numbered = growing("Film.S01E16.2160p (1).mkv", ".pending-1767-Film.S01E16.2160p (1).mkv")
        assertEquals(listOf(own), withOwnDownloads(listOf(numbered), listOf(own)))
    }

    @Test fun otherVideosStay() {
        val finished = VideoItem(id = 5, uri = Uri.parse("content://media/external/video/media/5"),
            title = "Film.S01E16.2160p.mkv", path = "$folder/Film.S01E16.2160p.mkv", folderName = "Download")
        val another = growing("Film.S01E17.2160p.mkv", "Film.S01E17.2160p.mkv.crdownload")
        val elsewhere = growing("Film.S01E16.2160p.mkv", "Film.S01E16.2160p.mkv.part", "/storage/emulated/0/Movies")
        assertEquals(listOf(finished, another, elsewhere, own), withOwnDownloads(listOf(finished, another, elsewhere), listOf(own)))
        // Two downloads of the same file are two downloads.
        val second = own.copy(id = 18, uri = Uri.parse("file:///data/18.part"), path = "/data/18.part")
        assertEquals(listOf(own, second), withOwnDownloads(emptyList(), listOf(own, second)))
    }

    @Test fun aFinishedDownloadIsAddedOnlyWhileThePhoneDoesNotListIt() {
        val published = VideoItem(id = 9, uri = Uri.parse("content://media/external_primary/downloads/9"), title = "Film.mkv", path = "")
        val indexed = VideoItem(id = 9, uri = Uri.parse("content://media/external/video/media/9"), title = "Film.mkv", path = "$folder/Film.mkv")
        assertEquals(listOf(indexed), withOwnDownloads(listOf(indexed), listOf(published)))
        assertEquals(listOf(published), withOwnDownloads(emptyList(), listOf(published)))
    }
}
