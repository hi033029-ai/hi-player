package com.example.backup

import android.accounts.Account
import android.content.Context
import com.example.db.HiPlayerDatabase
import com.example.db.PlaylistEntity
import com.example.db.PlaylistItemEntity
import com.example.db.VideoEntity
import com.example.drive.GoogleDriveSession
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Premium backup of watch progress, favorites and playlists to the user's own
 * Google Drive, in HiOne's hidden app folder (only HiOne can see it there).
 *
 * The access token is passed in from the consent step, used for this one
 * backup or restore, and never stored. Server details never reach the screen.
 */
internal object DriveBackup {
    const val APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
    private const val FILE_NAME = "hione-backup.json"
    private const val API = "https://www.googleapis.com/drive/v3"
    private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
    private const val PREFS = "hione_backup"
    private const val KEY_LAST = "last_backup_at"

    class BackupException(message: String) : IOException(message)

    private val http by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    fun request(owner: GoogleDriveSession.Owner): AuthorizationRequest =
        AuthorizationRequest.builder()
            .setAccount(Account(owner.email, "com.google"))
            .setRequestedScopes(listOf(Scope(APPDATA_SCOPE)))
            .build()

    fun tokenFrom(result: AuthorizationResult, expected: GoogleDriveSession.Owner): String {
        if (GoogleDriveSession.owner() != expected) throw BackupException("Your Google account changed. Please try again.")
        if (!result.grantedScopes.contains(APPDATA_SCOPE)) throw BackupException("Drive permission wasn't given, so nothing was backed up.")
        return result.accessToken?.takeIf(String::isNotBlank) ?: throw BackupException("Google didn't give Drive access. Please try again.")
    }

    fun lastBackupAt(context: Context): Long =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST, 0L)

    data class Summary(val videos: Int, val playlists: Int)

    suspend fun backUp(context: Context, token: String): Summary = withContext(Dispatchers.IO) {
        val dao = HiPlayerDatabase.getInstance(context).videoDao()
        val records = dao.getRecentHistory().first().filter { it.uriString.isNotBlank() }
        val playlists = dao.getAllPlaylists().first()
        val json = JSONObject()
            .put("format", 1)
            .put("createdAt", System.currentTimeMillis())
            .put("videos", JSONArray().apply { records.forEach { put(it.toJson()) } })
            .put("playlists", JSONArray().apply {
                playlists.forEach { playlist ->
                    val items = dao.getPlaylistVideos(playlist.id).first()
                    put(JSONObject()
                        .put("name", playlist.name)
                        .put("createdAt", playlist.createdAt)
                        .put("items", JSONArray(items)))
                }
            })
        val body = json.toString().toByteArray()
        val existing = findBackupId(token)
        val jsonType = "application/json; charset=utf-8".toMediaType()
        val request = if (existing != null) {
            Request.Builder()
                .url("$UPLOAD/files/$existing?uploadType=media")
                .patch(body.toRequestBody(jsonType))
        } else {
            val meta = JSONObject().put("name", FILE_NAME).put("parents", JSONArray().put("appDataFolder"))
            val multipart = MultipartBody.Builder().setType("multipart/related".toMediaType())
                .addPart(meta.toString().toRequestBody(jsonType))
                .addPart(body.toRequestBody(jsonType))
                .build()
            Request.Builder().url("$UPLOAD/files?uploadType=multipart").post(multipart)
        }
        call(request, token).close()
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putLong(KEY_LAST, System.currentTimeMillis()).apply()
        Summary(records.size, playlists.size)
    }

    /** Adds what the backup holds; never deletes anything on this phone. */
    suspend fun restore(context: Context, token: String): Summary = withContext(Dispatchers.IO) {
        val id = findBackupId(token) ?: throw BackupException("No HiOne backup was found in this Google account's Drive.")
        val text = call(Request.Builder().url("$API/files/$id?alt=media").get(), token).use { response ->
            response.body?.string() ?: throw BackupException("Couldn't read the backup. Please try again.")
        }
        val json = runCatching { JSONObject(text) }.getOrElse { throw BackupException("The backup couldn't be read.") }
        val dao = HiPlayerDatabase.getInstance(context).videoDao()
        var videos = 0
        val videoArray = json.optJSONArray("videos") ?: JSONArray()
        for (i in 0 until videoArray.length()) {
            val incoming = videoArray.optJSONObject(i)?.toVideoEntity() ?: continue
            val current = dao.getVideoRecord(incoming.uriString)
            val merged = when {
                current == null -> incoming
                incoming.lastWatchedTimestamp > current.lastWatchedTimestamp ->
                    incoming.copy(isFavorite = incoming.isFavorite || current.isFavorite)
                incoming.isFavorite && !current.isFavorite -> current.copy(isFavorite = true)
                else -> null
            }
            if (merged != null) { dao.insertOrUpdate(merged); videos++ }
        }
        var playlists = 0
        val existingByName = dao.getAllPlaylists().first().associateBy { it.name }
        val playlistArray = json.optJSONArray("playlists") ?: JSONArray()
        for (i in 0 until playlistArray.length()) {
            val p = playlistArray.optJSONObject(i) ?: continue
            val name = p.optString("name").trim().takeIf { it.isNotEmpty() } ?: continue
            val playlistId = existingByName[name]?.id
                ?: dao.insertPlaylist(PlaylistEntity(name = name, createdAt = p.optLong("createdAt", System.currentTimeMillis()))).also { playlists++ }
            val items = p.optJSONArray("items") ?: continue
            for (j in 0 until items.length()) {
                val uri = items.optString(j).takeIf { it.isNotBlank() } ?: continue
                dao.insertPlaylistItem(PlaylistItemEntity(playlistId = playlistId, videoUriString = uri, addedAt = System.currentTimeMillis() + j))
            }
        }
        Summary(videos, playlists)
    }

    private fun findBackupId(token: String): String? {
        val url = "$API/files?spaces=appDataFolder&fields=files(id,modifiedTime)&orderBy=modifiedTime%20desc&q=" +
            java.net.URLEncoder.encode("name='$FILE_NAME' and trashed=false", "UTF-8")
        val text = call(Request.Builder().url(url).get(), token).use { it.body?.string().orEmpty() }
        val files = runCatching { JSONObject(text).optJSONArray("files") }.getOrNull() ?: return null
        return files.optJSONObject(0)?.optString("id")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,200}")) }
    }

    private fun call(builder: Request.Builder, token: String): okhttp3.Response {
        val response = try {
            http.newCall(builder.header("Authorization", "Bearer $token").build()).execute()
        } catch (_: IOException) {
            throw BackupException("Couldn't reach Google Drive. Check your internet and try again.")
        }
        if (!response.isSuccessful) {
            val code = response.code
            response.close()
            throw BackupException(
                when (code) {
                    401, 403 -> "Google Drive didn't allow the backup. Drive backup may not be set up for HiOne yet."
                    507 -> "Your Google Drive is full."
                    else -> "Google Drive couldn't finish this. Please try again later."
                }
            )
        }
        return response
    }

    private fun VideoEntity.toJson() = JSONObject()
        .put("uri", uriString)
        .put("title", title)
        .put("position", lastPositionMs)
        .put("duration", durationMs)
        .put("watchedAt", lastWatchedTimestamp)
        .put("favorite", isFavorite)
        .put("audioDelay", audioDelayMs)
        .put("subtitleOffset", subtitleOffsetMs)
        .put("speed", playbackSpeed.toDouble())
        .put("aspect", customAspectRatio)

    private fun JSONObject.toVideoEntity(): VideoEntity? {
        val uri = optString("uri").takeIf { it.isNotBlank() } ?: return null
        return VideoEntity(
            uriString = uri,
            title = optString("title"),
            lastPositionMs = optLong("position"),
            durationMs = optLong("duration"),
            lastWatchedTimestamp = optLong("watchedAt"),
            isFavorite = optBoolean("favorite"),
            audioDelayMs = optLong("audioDelay"),
            subtitleOffsetMs = optLong("subtitleOffset"),
            playbackSpeed = optDouble("speed", 1.0).toFloat(),
            customAspectRatio = optString("aspect", "FIT"),
        )
    }
}
