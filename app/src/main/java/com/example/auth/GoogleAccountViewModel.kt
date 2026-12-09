package com.example.auth

import android.app.Activity
import android.app.Application
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

internal data class GoogleAccountProfile(val uid: String, val name: String, val email: String, val photoUrl: String?)

/** Google issues the credential; Firebase validates it before the UI trusts a profile.
 * Firebase owns persistence/refresh. No password, raw ID token or refresh token is
 * copied into app preferences, browser cookies, logs, URLs, or stream headers. */
internal class GoogleAccountViewModel(application: Application) : AndroidViewModel(application) {
    private val auth = runCatching {
        FirebaseApp.initializeApp(application)
        FirebaseAuth.getInstance()
    }.getOrNull()
    private val credentials = CredentialManager.create(application)
    private val _profile = MutableStateFlow(auth?.currentUser.toProfile())
    val profile = _profile.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    /** True only while Google's account chooser should be on screen. */
    private val _awaitingChooser = MutableStateFlow(false)
    val awaitingChooser = _awaitingChooser.asStateFlow()
    private var signInJob: Job? = null
    val configured: Boolean get() = auth != null && GoogleSignInConfiguration.clientId(getApplication()).isNotBlank()
    private val listener = FirebaseAuth.AuthStateListener {
        val updated = it.currentUser.toProfile()
        if (_profile.value?.uid != updated?.uid) com.example.drive.GoogleDriveSession.clear()
        _profile.value = updated
    }
    init { auth?.addAuthStateListener(listener) }

    fun signIn(activity: Activity) {
        if (_busy.value) return
        if (!configured) {
            _message.value = "Google sign-in setup is missing. Enable Google in Firebase Authentication and configure the app's OAuth clients."
            return
        }
        _busy.value = true
        _message.value = null
        signInJob = viewModelScope.launch {
            try {
                _awaitingChooser.value = true
                // Waiting for a person to choose is open-ended, but not forever: a chooser that
                // never answers is cancelled, which also closes it.
                val response = try {
                    withTimeoutOrNull(CHOOSER_TIMEOUT_MS) {
                        requestGoogleCredential(activity, GoogleSignInConfiguration.clientId(activity))
                    }
                } finally { _awaitingChooser.value = false }
                if (response == null) {
                    android.util.Log.w("HiOneAuth", "Google sign-in: chooser timed out")
                    _message.value = "Google didn't return an account. Please try again. If it keeps happening, update Google Play services and restart your phone."
                    return@launch
                }
                val custom = response.credential as? CustomCredential
                    ?: error("Unexpected credential type")
                require(custom.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL)
                val google = GoogleIdTokenCredential.createFrom(custom.data)
                // This backend exchange validates signature, issuer, audience and expiry.
                // Parsing a JWT or choosing an Android account alone is NOT sign-in.
                val result = checkNotNull(auth).signInWithCredential(GoogleAuthProvider.getCredential(google.idToken, null)).await()
                _profile.value = checkNotNull(result.user.toProfile())
            } catch (cancelled: GetCredentialCancellationException) {
                // Closing the chooser is not a failure and changes no account. Google also reports
                // an account it couldn't re-confirm on this phone as "cancelled": say so instead
                // of doing nothing.
                if (cancelled.message.orEmpty().contains("reauth", ignoreCase = true)) {
                    logFailure(cancelled)
                    _message.value = "Google couldn't confirm that account on this phone. Open Android Settings > Accounts, " +
                        "sign in to that Google account again, then retry. You can also choose another account."
                }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (error: NoCredentialException) {
                logFailure(error)
                _message.value = "No Google account is available. Add an account in Android settings and check Google Play services."
            } catch (error: GetCredentialInterruptedException) {
                logFailure(error)
                _message.value = "Google sign-in was interrupted. Please try again."
            } catch (error: GetCredentialProviderConfigurationException) {
                logFailure(error)
                _message.value = "Google sign-in needs an up-to-date Google Play services. Update it from the Play Store, then retry."
            } catch (error: FirebaseNetworkException) {
                logFailure(error)
                _message.value = "Google sign-in needs an internet connection. Please try again."
            } catch (error: FirebaseAuthException) {
                logFailure(error)
                _message.value = "Google could not complete sign-in. Check the enabled Google provider, Web client ID, Android package and signing fingerprints."
            } catch (error: Exception) {
                logFailure(error)
                _message.value = "Google sign-in couldn't finish. Check Google Play services and the app's OAuth setup, then retry."
            } finally { _busy.value = false }
        }
    }

    /**
     * Stops waiting for Google. Cancelling the request also closes Google's chooser if it is
     * still open. Nothing has been signed in at this point, so nothing needs undoing.
     */
    fun cancelSignIn(message: String? = null) {
        val job = signInJob ?: return
        if (!job.isActive) return
        job.cancel()
        _awaitingChooser.value = false
        _busy.value = false
        if (message != null) {
            android.util.Log.w("HiOneAuth", "Google sign-in: chooser gave no answer")
            _message.value = message
        }
    }

    /**
     * Google's recommended order: first the accounts already on this phone in Google's account
     * sheet, then, if the phone has none it can use, the full "Sign in with Google" chooser, which
     * can also add an account.
     */
    private suspend fun requestGoogleCredential(activity: Activity, clientId: String): GetCredentialResponse {
        val deviceAccounts = GetGoogleIdOption.Builder()
            .setServerClientId(clientId)
            .setFilterByAuthorizedAccounts(false)
            .setAutoSelectEnabled(false)
            .build()
        return try {
            credentials.getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(deviceAccounts).build())
        } catch (_: NoCredentialException) {
            val chooser = GetSignInWithGoogleOption.Builder(clientId).build()
            credentials.getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(chooser).build())
        }
    }

    /** Type names only: never the message, token, account or e-mail. */
    private fun logFailure(error: Exception) {
        val type = (error as? GetCredentialException)?.type?.substringAfterLast('.')
        android.util.Log.w("HiOneAuth", "Google sign-in failed: ${error.javaClass.simpleName}${type?.let { " ($it)" }.orEmpty()}")
    }

    private companion object {
        const val CHOOSER_TIMEOUT_MS = 120_000L
    }

    fun deleteAccount() {
        val user = auth?.currentUser ?: return
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                user.delete().await()
                com.example.drive.GoogleDriveSession.clear()
                _profile.value = null
                _message.value = "Your HiOne account was deleted."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException) {
                _message.value = "Sign out, sign in again with the same Google account, then retry deletion."
            } catch (_: Exception) {
                _message.value = "Could not confirm account deletion. Check your connection and try again."
            } finally {
                _busy.value = false
            }
        }
    }

    fun signOut() {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                com.example.drive.GoogleDriveSession.clear()
                auth?.signOut()
                _profile.value = null
                _message.value = null
                credentials.clearCredentialState(ClearCredentialStateRequest())
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: Exception) {
                _message.value = "Signed out of HiOne. The credential provider could not clear its account selection; website sessions are separate."
            } finally { _busy.value = false }
        }
    }
    override fun onCleared() { auth?.removeAuthStateListener(listener); super.onCleared() }
}

private fun FirebaseUser?.toProfile(): GoogleAccountProfile? {
    if (this == null || providerData.none { it.providerId == GoogleAuthProvider.PROVIDER_ID }) return null
    return GoogleAccountProfile(uid, displayName.orEmpty(), email.orEmpty(), photoUrl?.toString()?.takeIf { it.startsWith("https://") })
}
