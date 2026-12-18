package com.ali.vpn

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

enum class AppLanguage(val code: String) {
    FA("fa"),
    EN("en");

    companion object {
        fun from(v: String?) = entries.firstOrNull { it.code == v } ?: FA
    }
}

enum class AppThemeMode(val key: String) {
    DARK("dark"),
    LIGHT("light"),
    AMOLED("amoled");

    companion object {
        fun from(v: String?) = entries.firstOrNull { it.key == v } ?: DARK
    }
}

enum class AccentPreset(val key: String, val colorLong: Long, val labelFa: String, val labelEn: String) {
    CYAN("cyan", 0xFF06B6D4, "فیروزه‌ای", "Cyan"),
    EMERALD("emerald", 0xFF10B981, "زمردی", "Emerald"),
    INDIGO("indigo", 0xFF6366F1, "نیلی", "Indigo"),
    VIOLET("violet", 0xFF8B5CF6, "بنفش", "Violet"),
    ROSE("rose", 0xFFF43F5E, "رز", "Rose"),
    AMBER("amber", 0xFFF59E0B, "کهربایی", "Amber");

    companion object {
        fun from(v: String?) = entries.firstOrNull { it.key == v } ?: CYAN
    }
}

enum class IpMode(val key: String) {
    IPV4_ONLY("ipv4"),
    DUAL_STACK("dual"),
    BLOCK_IPV6("block_v6");

    companion object {
        fun from(v: String?) = entries.firstOrNull { it.key == v } ?: IPV4_ONLY
    }
}

enum class DnsMode(val key: String) {
    STANDARD("standard"),
    DOH("doh"),
    DOT("dot");

    companion object {
        fun from(v: String?) = entries.firstOrNull { it.key == v } ?: STANDARD
    }
}

enum class SplitMode(val key: String) {
    EXCLUDE_SELECTED("exclude"),
    INCLUDE_ONLY("include");

    companion object {
        fun from(v: String?) = entries.firstOrNull { it.key == v } ?: EXCLUDE_SELECTED
    }
}

data class VpnSettings(
    val language: AppLanguage = AppLanguage.FA,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val accent: AccentPreset = AccentPreset.CYAN,
    val ipMode: IpMode = IpMode.IPV4_ONLY,
    val dnsMode: DnsMode = DnsMode.STANDARD,
    val dns1: String = "1.1.1.1",
    val dns2: String = "8.8.8.8",
    val mtu: Int = 1500,
    val mixedPort: Int = 7890,
    val allowLan: Boolean = false,
    val bypassLan: Boolean = true,
    val proxyOnly: Boolean = false,
    val splitMode: SplitMode = SplitMode.EXCLUDE_SELECTED,
    val splitApps: Set<String> = emptySet()
)

data class ProfileItem(
    val id: String,
    val name: String,
    val url: String,
    val upload: Long = 0L,
    val download: Long = 0L,
    val total: Long = 0L,
    val expire: Long = 0L,
    val nodeCount: Int = 0,
    val updatedAt: Long = 0L
)

data class ProxyNodeItem(
    val name: String,
    val type: String,
    val delayMs: Int = -1
)

data class ProxyGroupItem(
    val name: String,
    val type: String,
    val now: String,
    val all: List<String>
)

data class IpGeoInfo(
    val ip: String = "",
    val country: String = "",
    val countryCode: String = "",
    val city: String = "",
    val isp: String = "",
    val viaProxy: Boolean = false,
    val loading: Boolean = false,
    val error: String = ""
)

data class AppEntry(
    val pkg: String,
    val label: String,
    val selected: Boolean
)

data class SpeedSample(
    val downBps: Long,
    val upBps: Long
)

data class VpnUiSnapshot(
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val statusText: String = "",
    val error: String = "",
    val profileName: String = "",
    val activeNodeName: String = "",
    val activeMixedPort: Int = 7890,
    val downSpeedBps: Long = 0L,
    val upSpeedBps: Long = 0L,
    val downTotalBytes: Long = 0L,
    val upTotalBytes: Long = 0L,
    val connectedSinceMs: Long = 0L,
    val speedHistory: List<SpeedSample> = emptyList()
)

object StorageManager {
    private const val PREFS_NAME = "vpn_prefs"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    fun profilesDir(ctx: Context): File = File(ctx.filesDir, "profiles").apply { mkdirs() }
    fun profileFile(ctx: Context, id: String): File = File(profilesDir(ctx), "$id.yaml")

    fun loadSettings(ctx: Context): VpnSettings {
        val p = prefs(ctx)
        val apps = p.getStringSet("excluded_apps", emptySet())?.toSet() ?: emptySet()
        return VpnSettings(
            language = AppLanguage.from(p.getString("app_lang", "fa")),
            themeMode = AppThemeMode.from(p.getString("app_theme", "dark")),
            accent = AccentPreset.from(p.getString("app_accent", "cyan")),
            ipMode = IpMode.from(p.getString("ip_mode", "ipv4")),
            dnsMode = DnsMode.from(p.getString("dns_mode", "standard")),
            dns1 = p.getString("dns1", "1.1.1.1").orEmpty().ifBlank { "1.1.1.1" },
            dns2 = p.getString("dns2", "8.8.8.8").orEmpty().ifBlank { "8.8.8.8" },
            mtu = p.getInt("mtu", 1500).coerceIn(1280, 9000),
            mixedPort = p.getInt("mixed_port", 7890).coerceIn(1024, 65535),
            allowLan = p.getBoolean("allow_lan", false),
            bypassLan = p.getBoolean("bypass_lan", true),
            proxyOnly = p.getBoolean("proxy_only", false),
            splitMode = SplitMode.from(p.getString("split_mode", "exclude")),
            splitApps = apps
        )
    }

    fun saveSettings(ctx: Context, s: VpnSettings) {
        prefs(ctx).edit()
            .putString("app_lang", s.language.code)
            .putString("app_theme", s.themeMode.key)
            .putString("app_accent", s.accent.key)
            .putString("ip_mode", s.ipMode.key)
            .putString("dns_mode", s.dnsMode.key)
            .putString("dns1", s.dns1.trim().ifBlank { "1.1.1.1" })
            .putString("dns2", s.dns2.trim().ifBlank { "8.8.8.8" })
            .putInt("mtu", s.mtu.coerceIn(1280, 9000))
            .putInt("mixed_port", s.mixedPort.coerceIn(1024, 65535))
            .putBoolean("allow_lan", s.allowLan)
            .putBoolean("bypass_lan", s.bypassLan)
            .putBoolean("proxy_only", s.proxyOnly)
            .putString("split_mode", s.splitMode.key)
            .putStringSet("excluded_apps", s.splitApps.toSet())
            .apply()
    }

    fun loadProfiles(ctx: Context): List<ProfileItem> {
        val raw = prefs(ctx).getString("profiles_json", "[]") ?: "[]"
        val arr = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        val out = mutableListOf<ProfileItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            out.add(
                ProfileItem(
                    id = id,
                    name = o.optString("name", "Profile"),
                    url = o.optString("url", ""),
                    upload = o.optLong("upload", 0L),
                    download = o.optLong("download", 0L),
                    total = o.optLong("total", 0L),
                    expire = o.optLong("expire", 0L),
                    nodeCount = o.optInt("node_count", 0),
                    updatedAt = o.optLong("updated_at", 0L)
                )
            )
        }
        return out
    }

    fun saveProfiles(ctx: Context, list: List<ProfileItem>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("url", p.url)
                    put("upload", p.upload)
                    put("download", p.download)
                    put("total", p.total)
                    put("expire", p.expire)
                    put("node_count", p.nodeCount)
                    put("updated_at", p.updatedAt)
                }
            )
        }
        prefs(ctx).edit().putString("profiles_json", arr.toString()).apply()
    }

    fun getActiveProfileId(ctx: Context): String = prefs(ctx).getString("active_profile_id", "").orEmpty()

    fun setActiveProfileId(ctx: Context, id: String) {
        prefs(ctx).edit().putString("active_profile_id", id).apply()
    }

    fun deleteProfile(ctx: Context, id: String): List<ProfileItem> {
        val next = loadProfiles(ctx).filterNot { it.id == id }
        saveProfiles(ctx, next)
        profileFile(ctx, id).delete()
        if (getActiveProfileId(ctx) == id) {
            setActiveProfileId(ctx, next.firstOrNull()?.id.orEmpty())
        }
        return next
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var idx = 0
        while (v >= 1024.0 && idx < units.lastIndex) {
            v /= 1024.0
            idx++
        }
        return if (idx >= 2) String.format(Locale.US, "%.1f %s", v, units[idx])
        else String.format(Locale.US, "%.0f %s", v, units[idx])
    }

    fun countryCodeToFlag(code: String): String {
        val cc = code.trim().uppercase(Locale.US)
        if (cc.length != 2 || !cc[0].isLetter() || !cc[1].isLetter()) return "\uD83C\uDF10"
        val first = Character.codePointAt(cc, 0) - 0x41 + 0x1F1E6
        val second = Character.codePointAt(cc, 1) - 0x41 + 0x1F1E6
        return String(Character.toChars(first)) + String(Character.toChars(second))
    }
}

fun tr(lang: AppLanguage, fa: String, en: String): String = if (lang == AppLanguage.FA) fa else en
