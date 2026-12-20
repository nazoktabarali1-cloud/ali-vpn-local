package com.ali.vpn.core

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import com.ali.vpn.MainActivity
import com.ali.vpn.R

object AppShortcutHelper {
    const val ACTION_QUICK_CONNECT = "com.ali.vpn.SHORTCUT_CONNECT"
    const val ACTION_QUICK_DISCONNECT = "com.ali.vpn.SHORTCUT_DISCONNECT"

    fun registerDefaultShortcuts(context: Context, isPersian: Boolean = true) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
        val sm = context.getSystemService(ShortcutManager::class.java) ?: return

        val connectIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_QUICK_CONNECT
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val disconnectIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_QUICK_DISCONNECT
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val connectShortcut = ShortcutInfo.Builder(context, "shortcut_connect")
            .setShortLabel(if (isPersian) "اتصال سریع" else "Quick Connect")
            .setLongLabel(if (isPersian) "اتصال سریع به Ali VPN" else "Connect Ali VPN")
            .setIcon(Icon.createWithResource(context, R.drawable.ic_app_logo))
            .setIntent(connectIntent)
            .build()

        val disconnectShortcut = ShortcutInfo.Builder(context, "shortcut_disconnect")
            .setShortLabel(if (isPersian) "قطع اتصال" else "Disconnect")
            .setLongLabel(if (isPersian) "قطع اتصال Ali VPN" else "Disconnect Ali VPN")
            .setIcon(Icon.createWithResource(context, R.drawable.ic_app_logo))
            .setIntent(disconnectIntent)
            .build()

        runCatching {
            sm.dynamicShortcuts = listOf(connectShortcut, disconnectShortcut)
        }
    }
}
