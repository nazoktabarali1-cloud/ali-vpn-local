package com.ali.vpn.core

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DailyTrafficRecord(
    val date: String,
    val downloadBytes: Long,
    val uploadBytes: Long
) {
    val totalBytes: Long get() = downloadBytes + uploadBytes
}

object ConnectionStatsTracker {
    private const val PREFS_NAME = "ali_vpn_traffic_stats"
    private const val KEY_DAILY_JSON = "daily_traffic_json"
    private const val MAX_DAYS = 30

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun todayKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun addSessionDelta(context: Context, deltaDown: Long, deltaUp: Long) {
        if (deltaDown <= 0L && deltaUp <= 0L) return
        val sp = prefs(context)
        val raw = sp.getString(KEY_DAILY_JSON, "{}") ?: "{}"
        val root = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())

        val key = todayKey()
        val entry = root.optJSONObject(key) ?: JSONObject()
        val nextDown = entry.optLong("down", 0L) + deltaDown.coerceAtLeast(0L)
        val nextUp = entry.optLong("up", 0L) + deltaUp.coerceAtLeast(0L)

        entry.put("down", nextDown)
        entry.put("up", nextUp)
        root.put(key, entry)

        // نگه‌داشتن حداکثر ۳۰ روز اخیر
        val sortedKeys = root.keys().asSequence().toList().sorted()
        if (sortedKeys.size > MAX_DAYS) {
            sortedKeys.take(sortedKeys.size - MAX_DAYS).forEach { root.remove(it) }
        }

        sp.edit().putString(KEY_DAILY_JSON, root.toString()).apply()
    }

    fun getToday(context: Context): DailyTrafficRecord {
        val key = todayKey()
        return getHistory(context).firstOrNull { it.date == key }
            ?: DailyTrafficRecord(key, 0L, 0L)
    }

    fun getHistory(context: Context): List<DailyTrafficRecord> {
        val raw = prefs(context).getString(KEY_DAILY_JSON, "{}") ?: "{}"
        val root = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
        return root.keys().asSequence()
            .sortedDescending()
            .map { date ->
                val obj = root.optJSONObject(date)
                DailyTrafficRecord(
                    date = date,
                    downloadBytes = obj?.optLong("down", 0L) ?: 0L,
                    uploadBytes = obj?.optLong("up", 0L) ?: 0L
                )
            }
            .toList()
    }

    fun getTotal(context: Context): DailyTrafficRecord {
        val list = getHistory(context)
        return DailyTrafficRecord(
            date = "TOTAL",
            downloadBytes = list.sumOf { it.downloadBytes },
            uploadBytes = list.sumOf { it.uploadBytes }
        )
    }

    fun clearAll(context: Context) {
        prefs(context).edit().remove(KEY_DAILY_JSON).apply()
    }
}
