package com.ali.vpn.core

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray

object SubscriptionAutoUpdater {
    private const val PREFS_NAME = "vpn_prefs"
    private const val DEFAULT_INTERVAL_MS = 6L * 60L * 60L * 1000L // ۶ ساعت

    private var loopJob: Job? = null

    fun start(
        context: Context,
        scope: CoroutineScope,
        intervalMs: Long = DEFAULT_INTERVAL_MS,
        onDueProfile: (id: String, name: String, url: String) -> Unit
    ) {
        stop()
        val appCtx = context.applicationContext
        loopJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                checkAndTriggerDueProfiles(appCtx, intervalMs, onDueProfile)
                delay(15L * 60L * 1000L) // بررسی هر ۱۵ دقیقه
            }
        }
    }

    fun stop() {
        loopJob?.cancel()
        loopJob = null
    }

    private fun checkAndTriggerDueProfiles(
        context: Context,
        intervalMs: Long,
        onDueProfile: (id: String, name: String, url: String) -> Unit
    ) {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = sp.getString("profiles_json", "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        val now = System.currentTimeMillis()

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val autoUpdate = obj.optBoolean("auto_update", true)
            if (!autoUpdate) continue
            val url = obj.optString("url", "").trim()
            if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) continue
            val lastUpdated = obj.optLong("updated_at", 0L)
            if (now - lastUpdated >= intervalMs) {
                val id = obj.optString("id").trim()
                val name = obj.optString("name", "Subscription")
                if (id.isNotEmpty()) {
                    onDueProfile(id, name, url)
                }
            }
        }
    }
}
