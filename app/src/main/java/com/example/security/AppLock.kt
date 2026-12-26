package com.example.security

import android.content.Context
import android.os.SystemClock
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Fingerprint, face or the phone's own PIN, pattern or password. */
internal const val UNLOCK_AUTHENTICATORS = Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL

internal fun phoneCanUnlock(context: Context): Boolean =
    BiometricManager.from(context).canAuthenticate(UNLOCK_AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

/**
 * Optional lock for the whole app, off until the user turns it on. HiOne then opens only after
 * Android itself confirms the fingerprint or screen lock; HiOne never sees or stores either.
 *
 * Main thread only.
 */
object AppLock {
    /** Long enough for a file picker or a sign-in page, too short for someone else to pick up the phone. */
    const val AWAY_MS = 30_000L
    private const val PREFS = "hione_app_lock"
    private const val KEY_ENABLED = "enabled"

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()
    private val _locked = MutableStateFlow(false)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()
    private var started = false
    private var leftAt: Long? = null

    /** Read before the first screen is drawn, so nothing shows ahead of the lock. */
    fun start(context: Context, canUnlock: () -> Boolean = { phoneCanUnlock(context) }) {
        if (started) return
        started = true
        _enabled.value = prefs(context).getBoolean(KEY_ENABLED, false)
        _locked.value = _enabled.value && canUnlock()
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        _enabled.value = enabled
        _locked.value = false
    }

    fun left() {
        if (leftAt == null) leftAt = SystemClock.elapsedRealtime()
    }

    fun returned(context: Context, canUnlock: () -> Boolean = { phoneCanUnlock(context) }) {
        val away = SystemClock.elapsedRealtime() - (leftAt ?: return)
        leftAt = null
        // A phone whose screen lock was removed can't be asked for one; it must not shut the user out.
        if (_enabled.value && away >= AWAY_MS && canUnlock()) _locked.value = true
    }

    fun unlock() { _locked.value = false }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Starts over as a new process would. */
    @androidx.annotation.VisibleForTesting
    internal fun forgetForTest() {
        started = false
        leftAt = null
        _enabled.value = false
        _locked.value = false
    }
}
