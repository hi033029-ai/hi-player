package com.example.player

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.view.KeyEvent

/**
 * TV remote keys for the video player. While the player's controls are hidden,
 * OK plays or pauses, left and right skip 10 seconds, and up or down shows the
 * controls. Once the controls are showing, the keys move between buttons as usual.
 */
object TvRemote {
    /** Set by the player screen while it is on screen; returns true when it used the key. */
    @Volatile var playerKeys: ((KeyEvent) -> Boolean)? = null

    fun isTelevision(context: Context): Boolean {
        val uiMode = (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType
        return uiMode == Configuration.UI_MODE_TYPE_TELEVISION ||
            !context.packageManager.hasSystemFeature("android.hardware.touchscreen")
    }

    fun isRemoteKey(keyCode: Int): Boolean = keyCode in setOf(
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
    )
}
