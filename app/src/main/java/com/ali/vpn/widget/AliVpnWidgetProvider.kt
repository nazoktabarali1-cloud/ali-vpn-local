package com.ali.vpn.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.ali.vpn.MainActivity
import com.ali.vpn.R
import com.ali.vpn.VpnCoreService
import com.ali.vpn.VpnState

class AliVpnWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (id in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, id)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE_VPN) {
            handleToggle(context)
            refreshAllWidgets(context)
        }
    }

    private fun handleToggle(context: Context) {
        if (VpnState.isConnected || VpnState.isConnecting) {
            val stopIntent = Intent(context, VpnCoreService::class.java).apply {
                action = VpnCoreService.ACTION_STOP
            }
            context.startService(stopIntent)
            return
        }

        val prefs = context.getSharedPreferences("vpn_prefs", Context.MODE_PRIVATE)
        val activeId = prefs.getString("active_profile_id", "").orEmpty()
        val proxyOnly = prefs.getBoolean("proxy_only", false)

        if (activeId.isBlank() || (!proxyOnly && VpnService.prepare(context) != null)) {
            val openApp = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            context.startActivity(openApp)
            return
        }

        val startIntent = Intent(context, VpnCoreService::class.java).apply {
            action = VpnCoreService.ACTION_START
            putExtra("profile_id", activeId)
            putExtra("profile_name", VpnState.activeProfileName.ifBlank { "Ali VPN" })
        }
        ContextCompat.startForegroundService(context, startIntent)
    }

    companion object {
        const val ACTION_TOGGLE_VPN = "com.ali.vpn.widget.TOGGLE_VPN"

        fun refreshAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, AliVpnWidgetProvider::class.java)
            )
            for (id in ids) {
                updateSingleWidget(context, manager, id)
            }
        }

        private fun updateSingleWidget(
            context: Context,
            manager: AppWidgetManager,
            widgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_ali_vpn)

            val isConnected = VpnState.isConnected
            val isConnecting = VpnState.isConnecting
            val serverLabel = VpnState.activeProfileName.ifBlank { "Ali VPN" }

            val statusText = when {
                isConnected -> "متصل · $serverLabel"
                isConnecting -> "در حال اتصال..."
                else -> "آفلاین · برای اتصال لمس کنید"
            }

            val btnText = when {
                isConnected -> "قطع"
                isConnecting -> "..."
                else -> "اتصال"
            }

            views.setTextViewText(R.id.widget_status, statusText)
            views.setTextViewText(R.id.widget_toggle_btn, btnText)

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPi = PendingIntent.getActivity(
                context,
                3001,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openPi)

            val toggleIntent = Intent(context, AliVpnWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE_VPN
            }
            val togglePi = PendingIntent.getBroadcast(
                context,
                3002,
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_toggle_btn, togglePi)

            manager.updateAppWidget(widgetId, views)
        }
    }
}
