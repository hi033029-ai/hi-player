package com.example.ui.screens

import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import java.io.File
import java.io.IOException

/** These three names identify data already saved by earlier releases. */
internal object HiBrowserStorage {
    private const val OLD_PREFS = "orbit_browser"
    private const val OLD_FILTER = "orbit-filters.txt"
    private const val OLD_VERSION = "orbit-filters.version"

    @Synchronized
    fun preferences(context: Context): SharedPreferences {
        val current = context.getSharedPreferences("hibrowser", Context.MODE_PRIVATE)
        val old = context.getSharedPreferences(OLD_PREFS, Context.MODE_PRIVATE)
        if (current.contains("storage_migrated") || old.all.isEmpty()) return current
        val edit = current.edit()
        for ((key, value) in old.all) {
            if (current.contains(key)) continue
            when (value) {
                is String -> edit.putString(key, value)
                is Boolean -> edit.putBoolean(key, value)
                is Int -> edit.putInt(key, value)
                is Long -> edit.putLong(key, value)
                is Float -> edit.putFloat(key, value)
                is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        if (!edit.putBoolean("storage_migrated", true).commit()) return old
        old.edit().clear().apply()
        return current
    }

    fun filter(context: Context) = migratedFile(context, OLD_FILTER, "hibrowser-filters.txt")
    fun version(context: Context) = migratedFile(context, OLD_VERSION, "hibrowser-filters.version")

    @Synchronized
    private fun migratedFile(context: Context, oldName: String, newName: String): File {
        val current = File(context.filesDir, newName)
        val old = File(context.filesDir, oldName)
        if (current.exists() || File(current.path + ".bak").exists() ||
            (!old.exists() && !File(old.path + ".bak").exists())) return current
        return try {
            // Recover the previous install's complete file before renaming it in place.
            AtomicFile(old).openRead().close()
            if (old.renameTo(current)) current else old
        } catch (_: IOException) {
            old
        }
    }
}
