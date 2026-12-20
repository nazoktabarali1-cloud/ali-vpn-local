package com.ali.vpn.core

import android.content.Context

data class DataQuotaConfig(
    val enabled: Boolean = false,
    val dailyLimitMb: Long = 2048L,
    val autoDisconnectOnLimit: Boolean = false
)

enum class QuotaStatus {
    OK,
    WARNING_80,
    WARNING_95,
    EXCEEDED
}

data class QuotaCheckResult(
    val usedBytes: Long,
    val limitBytes: Long,
    val percent: Int,
    val status: QuotaStatus
)

object DataQuotaGuard {
    private const val PREFS_NAME = "ali_vpn_quota"
    private const val KEY_ENABLED = "quota_enabled"
    private const val KEY_LIMIT_MB = "quota_daily_limit_mb"
    private const val KEY_AUTO_DISCONNECT = "quota_auto_disconnect"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(context: Context): DataQuotaConfig {
        val sp = prefs(context)
        return DataQuotaConfig(
            enabled = sp.getBoolean(KEY_ENABLED, false),
            dailyLimitMb = sp.getLong(KEY_LIMIT_MB, 2048L).coerceAtLeast(50L),
            autoDisconnectOnLimit = sp.getBoolean(KEY_AUTO_DISCONNECT, false)
        )
    }

    fun save(context: Context, config: DataQuotaConfig) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, config.enabled)
            .putLong(KEY_LIMIT_MB, config.dailyLimitMb.coerceAtLeast(50L))
            .putBoolean(KEY_AUTO_DISCONNECT, config.autoDisconnectOnLimit)
            .apply()
    }

    fun evaluateToday(context: Context): QuotaCheckResult {
        val cfg = load(context)
        val today = ConnectionStatsTracker.getToday(context)
        val used = today.totalBytes
        val limitBytes = cfg.dailyLimitMb * 1024L * 1024L
        if (!cfg.enabled || limitBytes <= 0L) {
            return QuotaCheckResult(used, limitBytes, 0, QuotaStatus.OK)
        }

        val pct = ((used * 100L) / limitBytes).toInt().coerceIn(0, 999)
        val status = when {
            pct >= 100 -> QuotaStatus.EXCEEDED
            pct >= 95 -> QuotaStatus.WARNING_95
            pct >= 80 -> QuotaStatus.WARNING_80
            else -> QuotaStatus.OK
        }
        return QuotaCheckResult(used, limitBytes, pct, status)
    }
}
