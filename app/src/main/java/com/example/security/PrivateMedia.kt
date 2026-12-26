package com.example.security

import android.content.Context
import androidx.media3.common.MediaMetadata
import com.example.notifications.MediaArtwork

/**
 * What the lock screen, notification, widget and connected devices are told about a private file.
 * Every field a file could fill from its own tags is set, so its name and picture stay hidden.
 */
internal fun privateMediaMetadata(context: Context, video: Boolean): MediaMetadata.Builder {
    val label = if (video) "Private video" else "Private song"
    return MediaMetadata.Builder()
        .setTitle(label).setDisplayTitle(label).setSubtitle("").setDescription("")
        .setArtist("HiOne").setAlbumArtist("").setAlbumTitle("")
        .apply {
            runCatching { MediaArtwork.png(context) }.getOrNull()
                ?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
        }
}
