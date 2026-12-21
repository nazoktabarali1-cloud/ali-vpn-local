package com.ali.vpn.core

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.ali.vpn.VpnState
import org.json.JSONObject

data class AdvancedVpnPrefsState(
    val killSwitchEnabled: Boolean = false,
    val smartFailoverEnabled: Boolean = true,
    val mtu: Int = 1500,
    val proxyOnly: Boolean = false,
    val autoConnectOnBoot: Boolean = false
)

object AdvancedVpnPrefs {
    private const val PREFS_NAME = "vpn_prefs"
    private const val KEY_KILL_SWITCH = "kill_switch_enabled"
    private const val KEY_SMART_FAILOVER = "smart_failover_enabled"
    private const val KEY_MTU = "mtu"
    private const val KEY_PROXY_ONLY = "proxy_only"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(ctx: Context): AdvancedVpnPrefsState {
        val p = sp(ctx)
        return AdvancedVpnPrefsState(
            killSwitchEnabled = p.getBoolean(KEY_KILL_SWITCH, false),
            smartFailoverEnabled = p.getBoolean(KEY_SMART_FAILOVER, true),
            mtu = p.getInt(KEY_MTU, 1500).coerceIn(1280, 9000),
            proxyOnly = p.getBoolean(KEY_PROXY_ONLY, false),
            autoConnectOnBoot = BootConnectPrefs.isEnabled(ctx)
        )
    }

    fun save(ctx: Context, state: AdvancedVpnPrefsState) {
        sp(ctx).edit()
            .putBoolean(KEY_KILL_SWITCH, state.killSwitchEnabled)
            .putBoolean(KEY_SMART_FAILOVER, state.smartFailoverEnabled)
            .putInt(KEY_MTU, state.mtu.coerceIn(1280, 9000))
            .putBoolean(KEY_PROXY_ONLY, state.proxyOnly)
            .apply()
        BootConnectPrefs.setEnabled(ctx, state.autoConnectOnBoot)
    }

    /**
     * باز کردن صفحه تنظیمات Always-On VPN و Block connections without VPN
     * (امن‌ترین روش سیستمی برای Kill Switch در اندروید بدون نیاز به روت).
     */
    fun openSystemVpnSettings(ctx: Context) {
        val intent = Intent(Settings.ACTION_VPN_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { ctx.startActivity(intent) }
    }
}

object SmartFailoverHelper {
    /**
     * تلاش برای سوییچ سریع روی سالم‌ترین سرور موجود از طریق API کنترلر Mihomo
     * قبل از قطع کامل VPN.
     */
    fun trySwitchToNextHealthyServer(groupName: String = "PROXY"): Boolean {
        val (code, body) = VpnState.mihomoApi("GET", "/proxies", null, 3000)
        if (code !in 200..299 || !body.startsWith("{")) return false

        return runCatching {
            val proxies = JSONObject(body).optJSONObject("proxies") ?: return false
            val grp = proxies.optJSONObject(groupName) ?: return false
            val current = grp.optString("now", "")
            val all = grp.optJSONArray("all") ?: return false

            var bestName: String? = null
            var bestDelay = Int.MAX_VALUE

            for (i in 0 until all.length()) {
                val node = all.optString(i).trim()
                if (node.isEmpty() || node == current || node == "DIRECT" || node == "REJECT") continue
                val nodeObj = proxies.optJSONObject(node) ?: continue
                val hist = nodeObj.optJSONArray("history") ?: continue
                if (hist.length() == 0) continue
                val delay = hist.optJSONObject(hist.length() - 1)?.optInt("delay", 0) ?: 0
                if (delay in 1 until bestDelay) {
                    bestDelay = delay
                    bestName = node
                }
            }

            if (bestName == null) return false
            val payload = JSONObject().put("name", bestName).toString()
            val (putCode, _) = VpnState.mihomoApi("PUT", "/proxies/$groupName", payload, 3500)
            if (putCode in 200..299) {
                VpnState.addLog("[Failover] Switched from '$current' to '$bestName' (${bestDelay}ms)")
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }
}
