package com.ali.vpn.core

import android.content.Context
import org.json.JSONObject

object ServerFavoritesManager {
    private const val PREFS_NAME = "ali_vpn_server_meta"
    private const val KEY_FAVORITES = "favorite_server_ids"
    private const val KEY_NOTES_JSON = "server_notes_json"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getFavorites(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_FAVORITES, emptySet())?.toSet() ?: emptySet()

    fun isFavorite(context: Context, serverId: String): Boolean =
        serverId.trim() in getFavorites(context)

    fun toggleFavorite(context: Context, serverId: String): Boolean {
        val key = serverId.trim()
        if (key.isEmpty()) return false
        val current = getFavorites(context).toMutableSet()
        val added = if (key in current) {
            current.remove(key)
            false
        } else {
            current.add(key)
            true
        }
        prefs(context).edit().putStringSet(KEY_FAVORITES, HashSet(current)).apply()
        return added
    }

    fun setNote(context: Context, serverId: String, note: String) {
        val key = serverId.trim()
        if (key.isEmpty()) return
        val map = loadNotesJson(context)
        val clean = note.trim()
        if (clean.isEmpty()) {
            map.remove(key)
        } else {
            map.put(key, clean.take(120))
        }
        prefs(context).edit().putString(KEY_NOTES_JSON, map.toString()).apply()
    }

    fun getNote(context: Context, serverId: String): String =
        loadNotesJson(context).optString(serverId.trim(), "")

    private fun loadNotesJson(context: Context): JSONObject {
        val raw = prefs(context).getString(KEY_NOTES_JSON, "{}") ?: "{}"
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    fun clearAll(context: Context) {
        prefs(context).edit().clear().apply()
    }
}
