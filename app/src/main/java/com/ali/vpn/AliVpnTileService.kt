package com.ali.vpn

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat

class AliVpnTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        if (VpnState.isConnected || VpnState.isConnecting) {
            val stopIntent = Intent(this, VpnCoreService::class.java).apply {
                action = VpnCoreService.ACTION_STOP
            }
            startService(stopIntent)
            updateTileState(Tile.STATE_INACTIVE, "Ali VPN", "قطع شد")
            return
        }

        val prefs = getSharedPreferences("vpn_prefs", Context.MODE_PRIVATE)
        val activeId = prefs.getString("active_profile_id", "").orEmpty()
        if (activeId.isBlank()) {
            openMainActivity()
            return
        }

        val proxyOnly = prefs.getBoolean("proxy_only", false)
        if (!proxyOnly && VpnService.prepare(this) != null) {
            openMainActivity()
            return
        }

        val startIntent = Intent(this, VpnCoreService::class.java).apply {
            action = VpnCoreService.ACTION_START
            putExtra("profile_id", activeId)
            putExtra("profile_name", VpnState.activeProfileName.ifBlank { "Ali VPN" })
        }
        ContextCompat.startForegroundService(this, startIntent)
        updateTileState(Tile.STATE_ACTIVE, "Ali VPN", "در حال اتصال...")
    }

    private fun refreshTile() {
        when {
            VpnState.isConnected -> {
                val sub = VpnState.activeProfileName.ifBlank { "متصل" }
                updateTileState(Tile.STATE_ACTIVE, "Ali VPN", sub)
            }
            VpnState.isConnecting -> {
                updateTileState(Tile.STATE_ACTIVE, "Ali VPN", "در حال اتصال...")
            }
            else -> {
                updateTileState(Tile.STATE_INACTIVE, "Ali VPN", "آفلاین")
            }
        }
    }

    private fun updateTileState(state: Int, label: String, subtitle: String) {
        val tile = qsTile ?: return
        tile.state = state
        tile.label = label
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.updateTile()
    }

    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                2001,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
