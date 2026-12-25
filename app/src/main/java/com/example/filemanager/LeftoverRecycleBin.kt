package com.example.filemanager

import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.Properties
import java.util.UUID

/**
 * HiOne no longer has a Recycle Bin. Anything an earlier version left in it is moved
 * back where it came from, so no file stays somewhere the app cannot show. Nothing is
 * removed from the bin until it is in place again.
 */
internal class LeftoverRecycleBin(private val storageRoot: File, appFiles: File) {
    private val roots = listOf(File(storageRoot, ".hi_player_recycle_bin"), File(appFiles, "recycle_bin"))

    /** Returns the paths that were put back. Entries that can't be read now are tried again next time. */
    fun putBack(): List<String> = roots.flatMap { root ->
        val restored = root.listFiles().orEmpty().mapNotNull { entry -> runCatching { putBack(entry) }.getOrNull() }
        // Only the marker is left: the folder itself can go.
        if (root.list()?.all { it == ".nomedia" } == true) {
            File(root, ".nomedia").delete()
            root.delete()
        }
        restored
    }

    private fun putBack(entry: File): String? {
        if (!OsConstants.S_ISDIR(Os.lstat(entry.path).st_mode)) return null
        val payload = File(entry, "payload")
        if (!payload.exists()) {
            // A move that was interrupted: the original never left, so only scraps are here.
            removeTree(entry)
            return null
        }
        val details = Properties()
        FileInputStream(File(entry, "metadata.properties")).use { details.load(it) }
        val original = File(details.getProperty("originalPath") ?: return null).canonicalFile
        if (!original.path.startsWith(storageRoot.canonicalPath + File.separator)) return null
        val target = freeName(original)
        target.parentFile?.mkdirs()
        if (!payload.renameTo(target)) {
            // The older bin is private to the app, on another volume: copy, then drop our copy.
            val stage = File(target.parentFile, ".hi-restore-${UUID.randomUUID()}")
            try {
                copy(payload, stage)
                if (target.exists() || !stage.renameTo(target)) return null
            } finally {
                if (stage.exists()) removeTree(stage)
            }
        }
        removeTree(entry)
        return target.path
    }

    /** Never overwrites: a newer file with the old name keeps it. */
    private fun freeName(original: File): File {
        var candidate = original
        var index = 1
        while (candidate.exists()) {
            val extension = if (original.extension.isBlank()) "" else ".${original.extension}"
            candidate = File(original.parentFile, "${original.nameWithoutExtension} ($index)$extension")
            index++
        }
        return candidate
    }

    private fun copy(source: File, destination: File) {
        if (OsConstants.S_ISLNK(Os.lstat(source.path).st_mode)) throw IOException("Cannot copy a file link")
        if (source.isDirectory) {
            if (!destination.mkdirs()) throw IOException("Cannot create the folder")
            val children = source.listFiles() ?: throw IOException("Cannot read the folder")
            children.forEach { copy(it, File(destination, it.name)) }
        } else {
            FileInputStream(source).use { input ->
                FileOutputStream(destination).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            destination.setLastModified(source.lastModified())
        }
    }

    // A moved folder may hold a link to something outside the bin: remove the link, never follow it.
    private fun removeTree(file: File) {
        val mode = runCatching { Os.lstat(file.path).st_mode }.getOrNull() ?: return
        if (OsConstants.S_ISDIR(mode)) file.listFiles()?.forEach(::removeTree)
        file.delete()
    }
}
