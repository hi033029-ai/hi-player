package com.example.security

/**
 * Who may connect to HiOne's playback. Android's own controls, headsets, cars and watches are
 * trusted by Android; any other installed app would learn what is playing and could control it.
 */
internal object PlaybackVisitors {
    /**
     * [uid] comes from Android, so an app can't pretend to be another one. A headset button has
     * no app behind it and reports a negative one.
     */
    fun mayConnect(uid: Int, ownUid: Int, trustedByAndroid: Boolean, isUnknownBrowserApp: Boolean): Boolean =
        trustedByAndroid || uid == ownUid || (uid < 0 && !isUnknownBrowserApp)
}
