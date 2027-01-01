package com.ali.vpn.core

import android.content.Context
import com.ali.vpn.VpnState

/**
 * کلید اصلی (Master Switch) برای غیرفعال‌سازی موقت کل قابلیت‌های ضد اختلال
 * بدون پاک کردن یا بازگرداندن هیچ‌یک از تنظیمات ذخیره‌شده کاربر.
 */
object DisruptionMasterControl {
    private const val PREFS_NAME = "ali_vpn_disruption_master"
    private const val KEY_ENABLED = "master_enabled"

    private fun sp(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_ENABLED, true)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (!enabled) {
            runCatching { EgressWatchdog.stop() }
            runCatching { DisruptionPipeline.stopSidecars() }
            VpnState.addLog("[DisruptionMaster] Anti-disruption temporarily DISABLED (all settings preserved).")
        } else {
            VpnState.addLog("[DisruptionMaster] Anti-disruption ENABLED (previous settings active).")
        }
    }
}
