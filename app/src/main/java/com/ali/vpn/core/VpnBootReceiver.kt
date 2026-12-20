package com.ali.vpn.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.content.ContextCompat
import com.ali.vpn.VpnCoreService
import com.ali.vpn.VpnState

object BootConnectPrefs {
    private const val PREFS_NAME = "vpn_prefs"
    private const val KEY_AUTO_CONNECT = "auto_connect_on_boot"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_CONNECT, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_CONNECT, enabled)
            .apply()
    }
}

class VpnBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != "android.intent.action.QUICKBOOT_POWERON"
        ) {
            return
        }

        if (!BootConnectPrefs.isEnabled(context)) return

        val prefs = context.getSharedPreferences("vpn_prefs", Context.MODE_PRIVATE)
        val activeId = prefs.getString("active_profile_id", "").orEmpty()
        if (activeId.isBlank()) return

        val proxyOnly = prefs.getBoolean("proxy_only", false)
        if (!proxyOnly && VpnService.prepare(context) != null) return

        val startIntent = Intent(context, VpnCoreService::class.java).apply {
            this.action = VpnCoreService.ACTION_START
            putExtra("profile_id", activeId)
            putExtra("profile_name", VpnState.activeProfileName.ifBlank { "Ali VPN" })
        }
        runCatching {
            ContextCompat.startForegroundService(context, startIntent)
        }
    }
}
