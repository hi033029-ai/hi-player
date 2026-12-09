package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class NamedSettingsProfilesTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val repository get() = PlayerPreferencesRepository(context)
    @Before fun clear() = runBlocking { context.dataStore.edit { it.clear() }; Unit }
    @Test fun playbackRoundTripDoesNotSnapshotSecretsOrTheme() = runBlocking {
        val repo = repository
        repo.setOpenSubtitlesAccount("old-test-key", "old-test-user")
        repo.setPlaybackSpeedPercent(125)
        repo.setEqualizer("Custom", listOf(1f, 2f, 3f, 4f, 5f))
        repo.saveProfile("Movie", "playback")
        val id = repo.profilesFlow.first().single().id
        val serialized = context.dataStore.data.first()[stringPreferencesKey("named_profiles_v1")]!!
        assertFalse(serialized.contains("old-test-key")); assertFalse(serialized.contains("opensubtitles"))
        repo.setOpenSubtitlesAccount("new-test-key", "new-test-user")
        repo.setThemeMode(AppThemeMode.DEEP_SEA)
        repo.setPlaybackSpeedPercent(200)
        repo.applyProfile(id)
        val settings = repo.settingsFlow.first()
        assertEquals(125, settings.playbackSpeedPercent)
        assertEquals(listOf(1f, 2f, 3f, 4f, 5f), settings.equalizerBandsDb)
        assertEquals("new-test-key", settings.openSubtitlesApiKey)
        assertEquals("", settings.openSubtitlesPassword)
        assertEquals(AppThemeMode.DEEP_SEA, settings.themeMode)
    }
    @Test fun missingSnapshotValuesRestoreDefaultsAndThemeIsIndependent() = runBlocking {
        val repo = repository
        repo.saveProfile("Defaults", "playback")
        val defaultId = repo.profilesFlow.first().single().id
        repo.setPlaybackSpeedPercent(175)
        repo.applyProfile(defaultId)
        assertEquals(100, repo.settingsFlow.first().playbackSpeedPercent)
        repo.setThemeMode(AppThemeMode.DEEP_SEA)
        repo.saveProfile("Night", "theme")
        val themeId = repo.profilesFlow.first().first { it.kind == "theme" }.id
        repo.setThemeMode(AppThemeMode.SYSTEM)
        repo.setPlaybackSpeedPercent(150)
        repo.applyProfile(themeId)
        assertEquals(AppThemeMode.DEEP_SEA, repo.settingsFlow.first().themeMode)
        assertEquals(150, repo.settingsFlow.first().playbackSpeedPercent)
        repo.deleteProfile(themeId)
        assertFalse(repo.profilesFlow.first().any { it.id == themeId })
    }
}
