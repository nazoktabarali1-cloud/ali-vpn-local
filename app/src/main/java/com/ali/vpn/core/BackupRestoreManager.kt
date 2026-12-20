package com.ali.vpn.core

import android.content.Context
import com.ali.vpn.sync.CloudSyncConfig
import com.ali.vpn.sync.CloudSyncPrefs
import com.ali.vpn.ui.AccentPalette
import com.ali.vpn.ui.AppLanguage
import com.ali.vpn.ui.DnsProtocolMode
import com.ali.vpn.ui.IpStackMode
import com.ali.vpn.ui.SplitTunnelMode
import com.ali.vpn.ui.ThemeMode
import com.ali.vpn.ui.UiPrefs
import com.ali.vpn.ui.UiSettings
import com.ali.vpn.ui.VpnCoreSettings
import com.ali.vpn.ui.VpnSettingsPrefs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

object BackupRestoreManager {
    private const val BACKUP_VERSION = 1
    private const val LEGACY_PREFS = "vpn_prefs"

    fun exportJson(context: Context): String {
        val sp = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        val profilesDir = File(context.filesDir, "profiles")
        val rawProfiles = sp.getString("profiles_json", "[]") ?: "[]"
        val profilesArr = runCatching { JSONArray(rawProfiles) }.getOrDefault(JSONArray())

        val yamlMap = JSONObject()
        for (i in 0 until profilesArr.length()) {
            val id = profilesArr.optJSONObject(i)?.optString("id").orEmpty()
            if (id.isBlank()) continue
            val f = File(profilesDir, "$id.yaml")
            if (f.exists()) {
                yamlMap.put(id, f.readText(Charsets.UTF_8))
            }
        }

        val core = VpnSettingsPrefs.load(context)
        val ui = UiPrefs.load(context)
        val sync = CloudSyncPrefs.load(context)

        return JSONObject().apply {
            put("backupVersion", BACKUP_VERSION)
            put("exportedAt", System.currentTimeMillis())
            put("activeProfileId", sp.getString("active_profile_id", "").orEmpty())
            put("profiles", profilesArr)
            put("profileYamls", yamlMap)
            put("coreSettings", JSONObject().apply {
                put("ipStackMode", core.ipStackMode.name)
                put("allowLan", core.allowLan)
                put("dnsMode", core.dnsMode.name)
                put("primaryDns", core.primaryDns)
                put("fallbackDns", core.fallbackDns)
                put("fakeIpEnabled", core.fakeIpEnabled)
                put("splitTunnelMode", core.splitTunnelMode.name)
                put("splitTunnelPackages", JSONArray(core.splitTunnelPackages.toList()))
            })
            put("uiSettings", JSONObject().apply {
                put("language", ui.language.code)
                put("themeMode", ui.themeMode.id)
                put("accent", ui.accent.id)
            })
            put("cloudSync", JSONObject().apply {
                put("serverUrl", sync.serverUrl)
                put("userId", sync.userId)
            })
        }.toString(2)
    }

    fun importJson(context: Context, jsonStr: String): Result<Int> = runCatching {
        val root = JSONObject(jsonStr)
        val sp = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        val profilesDir = File(context.filesDir, "profiles").apply { mkdirs() }

        val profilesArr = root.optJSONArray("profiles") ?: JSONArray()
        val yamlMap = root.optJSONObject("profileYamls") ?: JSONObject()

        var restoredProfiles = 0
        for (i in 0 until profilesArr.length()) {
            val id = profilesArr.optJSONObject(i)?.optString("id").orEmpty()
            if (id.isBlank()) continue
            val yaml = yamlMap.optString(id, "")
            if (yaml.isNotBlank()) {
                File(profilesDir, "$id.yaml").writeText(yaml, Charsets.UTF_8)
            }
            restoredProfiles++
        }

        sp.edit()
            .putString("profiles_json", profilesArr.toString())
            .putString("active_profile_id", root.optString("activeProfileId", ""))
            .apply()

        root.optJSONObject("coreSettings")?.let { c ->
            val pkgsArr = c.optJSONArray("splitTunnelPackages") ?: JSONArray()
            val pkgs = buildSet {
                for (i in 0 until pkgsArr.length()) {
                    val p = pkgsArr.optString(i).trim()
                    if (p.isNotEmpty()) add(p)
                }
            }
            VpnSettingsPrefs.save(
                context,
                VpnCoreSettings(
                    ipStackMode = parseEnum(c.optString("ipStackMode"), IpStackMode.IPV4_ONLY),
                    allowLan = c.optBoolean("allowLan", false),
                    dnsMode = parseEnum(c.optString("dnsMode"), DnsProtocolMode.DOH),
                    primaryDns = c.optString("primaryDns", VpnSettingsPrefs.DEFAULT_DOH_URL),
                    fallbackDns = c.optString("fallbackDns", VpnSettingsPrefs.DEFAULT_FALLBACK_DNS),
                    fakeIpEnabled = c.optBoolean("fakeIpEnabled", true),
                    splitTunnelMode = parseEnum(c.optString("splitTunnelMode"), SplitTunnelMode.DISABLED),
                    splitTunnelPackages = pkgs
                )
            )
        }

        root.optJSONObject("uiSettings")?.let { u ->
            UiPrefs.save(
                context,
                UiSettings(
                    language = AppLanguage.fromCode(u.optString("language", "fa")),
                    themeMode = ThemeMode.fromId(u.optString("themeMode", "dark")),
                    accent = AccentPalette.fromId(u.optString("accent", "emerald"))
                )
            )
        }

        root.optJSONObject("cloudSync")?.let { s ->
            val existing = CloudSyncPrefs.load(context)
            CloudSyncPrefs.save(
                context,
                CloudSyncConfig(
                    serverUrl = s.optString("serverUrl", existing.serverUrl),
                    userId = s.optString("userId", existing.userId),
                    apiKey = existing.apiKey,
                    lastSyncAt = existing.lastSyncAt
                )
            )
        }

        restoredProfiles
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, default: T): T {
        if (raw.isNullOrBlank()) return default
        return runCatching { enumValueOf<T>(raw.trim().uppercase(Locale.US)) }
            .getOrDefault(default)
    }
}
