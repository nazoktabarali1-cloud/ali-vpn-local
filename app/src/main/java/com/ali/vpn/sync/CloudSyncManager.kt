package com.ali.vpn.sync

import android.content.Context
import android.content.SharedPreferences
import com.ali.vpn.ui.AccentPalette
import com.ali.vpn.ui.AppLanguage
import com.ali.vpn.ui.DnsProtocolMode
import com.ali.vpn.ui.IpStackMode
import com.ali.vpn.ui.SplitTunnelMode
import com.ali.vpn.ui.SubscriptionSourceType
import com.ali.vpn.ui.ThemeMode
import com.ali.vpn.ui.UiPrefs
import com.ali.vpn.ui.UiSettings
import com.ali.vpn.ui.VpnCoreSettings
import com.ali.vpn.ui.VpnSettingsPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class CloudSyncConfig(
    val serverUrl: String = CloudSyncPrefs.DEFAULT_SERVER_URL,
    val userId: String = CloudSyncPrefs.DEFAULT_USER_ID,
    val apiKey: String = "",
    val lastSyncAt: Long = 0L
)

data class CloudSyncResult(
    val ok: Boolean,
    val message: String,
    val syncedCount: Int = 0,
    val updatedAt: Long = 0L
)

object CloudSyncPrefs {
    private const val PREFS_NAME = "ali_vpn_cloud_sync"
    private const val KEY_SERVER_URL = "server_url"
    private const val KEY_USER_ID = "user_id"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_LAST_SYNC_AT = "last_sync_at"
    private const val KEY_CORE_UPDATED_AT = "core_settings_updated_at"
    private const val KEY_UI_UPDATED_AT = "ui_settings_updated_at"
    private const val KEY_ACTIVE_PROFILE_UPDATED_AT = "active_profile_updated_at"

    const val DEFAULT_SERVER_URL = "https://ali-vpn-sync-server.onrender.com"
    const val DEFAULT_USER_ID = "ali"
    const val APP_NAME = "vpn"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(context: Context): CloudSyncConfig {
        val sp = prefs(context)
        return CloudSyncConfig(
            serverUrl = normalizeBaseUrl(sp.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL).orEmpty()),
            userId = sp.getString(KEY_USER_ID, DEFAULT_USER_ID).orEmpty().trim()
                .ifBlank { DEFAULT_USER_ID },
            apiKey = sp.getString(KEY_API_KEY, "").orEmpty().trim(),
            lastSyncAt = sp.getLong(KEY_LAST_SYNC_AT, 0L)
        )
    }

    fun save(context: Context, config: CloudSyncConfig) {
        prefs(context).edit()
            .putString(KEY_SERVER_URL, normalizeBaseUrl(config.serverUrl))
            .putString(KEY_USER_ID, config.userId.trim().ifBlank { DEFAULT_USER_ID })
            .putString(KEY_API_KEY, config.apiKey.trim())
            .putLong(KEY_LAST_SYNC_AT, config.lastSyncAt)
            .apply()
    }

    fun updateLastSyncAt(context: Context, timestamp: Long) {
        prefs(context).edit().putLong(KEY_LAST_SYNC_AT, timestamp).apply()
    }

    fun markCoreSettingsUpdated(context: Context, ts: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(KEY_CORE_UPDATED_AT, ts).apply()
    }

    fun getCoreSettingsUpdatedAt(context: Context): Long =
        prefs(context).getLong(KEY_CORE_UPDATED_AT, 0L)

    fun markUiSettingsUpdated(context: Context, ts: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(KEY_UI_UPDATED_AT, ts).apply()
    }

    fun getUiSettingsUpdatedAt(context: Context): Long =
        prefs(context).getLong(KEY_UI_UPDATED_AT, 0L)

    fun markActiveProfileUpdated(context: Context, ts: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(KEY_ACTIVE_PROFILE_UPDATED_AT, ts).apply()
    }

    fun getActiveProfileUpdatedAt(context: Context): Long =
        prefs(context).getLong(KEY_ACTIVE_PROFILE_UPDATED_AT, 0L)

    fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return DEFAULT_SERVER_URL
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }
}

object CloudSyncManager {
    private const val LEGACY_PREFS_NAME = "vpn_prefs"
    private const val CONNECT_TIMEOUT_MS = 12000
    private const val READ_TIMEOUT_MS = 20000
    private const val MAX_DIRECT_YAML_BYTES = 128 * 1024

    private fun buildEndpoint(config: CloudSyncConfig): String {
        val base = CloudSyncPrefs.normalizeBaseUrl(config.serverUrl)
        val encodedUser = URLEncoder.encode(
            config.userId.trim().ifBlank { CloudSyncPrefs.DEFAULT_USER_ID },
            "UTF-8"
        )
        return "$base/api/v1/${CloudSyncPrefs.APP_NAME}?userId=$encodedUser"
    }

    private fun openConfiguredConnection(
        endpoint: String,
        method: String,
        config: CloudSyncConfig
    ): HttpURLConnection {
        val userId = config.userId.trim().ifBlank { CloudSyncPrefs.DEFAULT_USER_ID }
        return (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("X-App-Name", "ali-${CloudSyncPrefs.APP_NAME}")
            setRequestProperty("X-User-Id", userId)
            val key = config.apiKey.trim()
            if (key.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $key")
            }
            if (method == "POST") {
                doOutput = true
            }
        }
    }

    suspend fun push(
        context: Context,
        config: CloudSyncConfig = CloudSyncPrefs.load(context),
        isRtl: Boolean = true
    ): CloudSyncResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        var conn: HttpURLConnection? = null

        try {
            val dataArray = collectLocalDataAsJsonArray(appCtx, now)
            val payload = JSONObject().apply {
                put("app", CloudSyncPrefs.APP_NAME)
                put("userId", config.userId.trim().ifBlank { CloudSyncPrefs.DEFAULT_USER_ID })
                put("updatedAt", now)
                put("data", dataArray)
            }

            val endpoint = buildEndpoint(config)
            conn = openConfiguredConnection(endpoint, "POST", config)
            conn.outputStream.use { os ->
                os.write(payload.toString().toByteArray(Charsets.UTF_8))
                os.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (code !in 200..299) {
                val errMsg = body.take(160).ifBlank { "HTTP $code" }
                return@withContext CloudSyncResult(
                    ok = false,
                    message = if (isRtl) "خطا در آپلود ($code):$errMsg" else "Push failed ($code):$errMsg"
                )
            }

            CloudSyncPrefs.save(appCtx, config.copy(lastSyncAt = now))
            CloudSyncResult(
                ok = true,
                message = if (isRtl) {
                    "آپلود با موفقیت انجام شد (${dataArray.length()} آیتم)."
                } else {
                    "Uploaded successfully (${dataArray.length()} items)."
                },
                syncedCount = dataArray.length(),
                updatedAt = now
            )
        } catch (e: Exception) {
            val detail = (e.message ?: e.javaClass.simpleName).take(180)
            CloudSyncResult(
                ok = false,
                message = if (isRtl) "خطای شبکه در آپلود: $detail" else "Network error during push: $detail"
            )
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    suspend fun pull(
        context: Context,
        config: CloudSyncConfig = CloudSyncPrefs.load(context),
        isRtl: Boolean = true
    ): CloudSyncResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        var conn: HttpURLConnection? = null

        try {
            val endpoint = buildEndpoint(config)
            conn = openConfiguredConnection(endpoint, "GET", config)

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (code !in 200..299) {
                val errMsg = body.take(160).ifBlank { "HTTP $code" }
                return@withContext CloudSyncResult(
                    ok = false,
                    message = if (isRtl) "خطا در دریافت ($code):$errMsg" else "Pull failed ($code):$errMsg"
                )
            }

            if (body.isBlank()) {
                return@withContext CloudSyncResult(
                    ok = true,
                    message = if (isRtl) "داده‌ای روی سرور یافت نشد." else "No data found on server.",
                    syncedCount = 0
                )
            }

            val root = JSONObject(body)
            val remoteArray = root.optJSONArray(CloudSyncPrefs.APP_NAME)
                ?: root.optJSONArray("data")
                ?: JSONArray()

            val appliedCount = mergeRemoteDataIntoLocal(appCtx, remoteArray)
            val now = System.currentTimeMillis()
            CloudSyncPrefs.save(appCtx, config.copy(lastSyncAt = now))

            CloudSyncResult(
                ok = true,
                message = if (isRtl) {
                    "دریافت و ادغام انجام شد ($appliedCount آیتم بروزرسانی شد)."
                } else {
                    "Pulled and merged ($appliedCount items updated)."
                },
                syncedCount = appliedCount,
                updatedAt = now
            )
        } catch (e: Exception) {
            val detail = (e.message ?: e.javaClass.simpleName).take(180)
            CloudSyncResult(
                ok = false,
                message = if (isRtl) "خطای شبکه در دریافت: $detail" else "Network error during pull: $detail"
            )
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun collectLocalDataAsJsonArray(context: Context, fallbackTs: Long): JSONArray {
        val result = JSONArray()
        val legacyPrefs = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        val profilesDir = File(context.filesDir, "profiles")

        // ۱. اشتراک‌ها و کانفیگ‌های مستقیم
        val rawProfiles = legacyPrefs.getString("profiles_json", "[]") ?: "[]"
        val profilesArr = runCatching { JSONArray(rawProfiles) }.getOrDefault(JSONArray())
        for (i in 0 until profilesArr.length()) {
            val obj = profilesArr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isEmpty()) continue

            val payload = JSONObject(obj.toString())
            val sourceType = obj.optString("source_type", SubscriptionSourceType.URL.name)
            if (sourceType == SubscriptionSourceType.DIRECT_CONFIG.name) {
                val yamlFile = File(profilesDir, "$id.yaml")
                if (yamlFile.exists() && yamlFile.length() in 1..MAX_DIRECT_YAML_BYTES) {
                    payload.put("yamlContent", yamlFile.readText(Charsets.UTF_8))
                }
            }

            val updatedAt = obj.optLong("updated_at", 0L).takeIf { it > 0L } ?: fallbackTs
            result.put(
                JSONObject().apply {
                    put("type", "subscription")
                    put("id", id)
                    put("updatedAt", updatedAt)
                    put("payload", payload)
                }
            )
        }

        // ۲. اشتراک فعال
        val activeProfileId = legacyPrefs.getString("active_profile_id", "").orEmpty()
        if (activeProfileId.isNotBlank()) {
            result.put(
                JSONObject().apply {
                    put("type", "active_profile")
                    put("id", "__active_profile__")
                    put(
                        "updatedAt",
                        CloudSyncPrefs.getActiveProfileUpdatedAt(context).takeIf { it > 0L } ?: fallbackTs
                    )
                    put("payload", JSONObject().put("activeProfileId", activeProfileId))
                }
            )
        }

        // ۳. تنظیمات هسته شبکه (IPv4/IPv6، DNS، Split Tunneling)
        val core = VpnSettingsPrefs.load(context)
        val corePayload = JSONObject().apply {
            put("ipStackMode", core.ipStackMode.name)
            put("allowLan", core.allowLan)
            put("dnsMode", core.dnsMode.name)
            put("primaryDns", core.primaryDns)
            put("fallbackDns", core.fallbackDns)
            put("fakeIpEnabled", core.fakeIpEnabled)
            put("splitTunnelMode", core.splitTunnelMode.name)
            put("splitTunnelPackages", JSONArray(core.splitTunnelPackages.toList()))
        }
        result.put(
            JSONObject().apply {
                put("type", "core_settings")
                put("id", "__core_settings__")
                put(
                    "updatedAt",
                    CloudSyncPrefs.getCoreSettingsUpdatedAt(context).takeIf { it > 0L } ?: fallbackTs
                )
                put("payload", corePayload)
            }
        )

        // ۴. تنظیمات ظاهری (زبان، تم، رنگ Accent)
        val ui = UiPrefs.load(context)
        val uiPayload = JSONObject().apply {
            put("language", ui.language.code)
            put("themeMode", ui.themeMode.id)
            put("accent", ui.accent.id)
        }
        result.put(
            JSONObject().apply {
                put("type", "ui_settings")
                put("id", "__ui_settings__")
                put(
                    "updatedAt",
                    CloudSyncPrefs.getUiSettingsUpdatedAt(context).takeIf { it > 0L } ?: fallbackTs
                )
                put("payload", uiPayload)
            }
        )

        return result
    }

    private fun mergeRemoteDataIntoLocal(context: Context, remoteArray: JSONArray): Int {
        val legacyPrefs = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        val profilesDir = File(context.filesDir, "profiles").apply { mkdirs() }

        val rawLocalProfiles = legacyPrefs.getString("profiles_json", "[]") ?: "[]"
        val localProfilesArr = runCatching { JSONArray(rawLocalProfiles) }.getOrDefault(JSONArray())
        val mergedProfiles = linkedMapOf<String, JSONObject>()

        for (i in 0 until localProfilesArr.length()) {
            val obj = localProfilesArr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isNotEmpty()) {
                mergedProfiles[id] = obj
            }
        }

        var updatedCount = 0
        var remoteActiveProfileId: String? = null
        var remoteActiveUpdatedAt = 0L

        for (i in 0 until remoteArray.length()) {
            val envelope = remoteArray.optJSONObject(i) ?: continue
            val type = envelope.optString("type").trim().lowercase(Locale.US)
            val remoteUpdatedAt = envelope.optLong("updatedAt", 0L)
            val payload = envelope.optJSONObject("payload") ?: continue

            when (type) {
                "subscription" -> {
                    val id = envelope.optString("id").ifBlank { payload.optString("id") }.trim()
                    if (id.isEmpty()) continue

                    val localObj = mergedProfiles[id]
                    val localTs = localObj?.optLong("updated_at", 0L) ?: -1L
                    val effectiveRemoteTs = remoteUpdatedAt.takeIf { it > 0L }
                        ?: payload.optLong("updated_at", 0L)

                    if (localObj == null || effectiveRemoteTs >= localTs) {
                        val yamlContent = payload.optString("yamlContent", "")
                        val cleanEntry = JSONObject(payload.toString())
                        cleanEntry.remove("yamlContent")
                        cleanEntry.put("id", id)
                        if (effectiveRemoteTs > 0L) {
                            cleanEntry.put("updated_at", effectiveRemoteTs)
                        }
                        if (yamlContent.isNotBlank()) {
                            runCatching {
                                File(profilesDir, "$id.yaml").writeText(yamlContent, Charsets.UTF_8)
                            }
                        }
                        mergedProfiles[id] = cleanEntry
                        updatedCount++
                    }
                }

                "active_profile" -> {
                    val candidateId = payload.optString("activeProfileId").trim()
                    if (candidateId.isNotEmpty() && remoteUpdatedAt >= remoteActiveUpdatedAt) {
                        remoteActiveProfileId = candidateId
                        remoteActiveUpdatedAt = remoteUpdatedAt
                    }
                }

                "core_settings" -> {
                    val localTs = CloudSyncPrefs.getCoreSettingsUpdatedAt(context)
                    if (remoteUpdatedAt >= localTs) {
                        val pkgsArr = payload.optJSONArray("splitTunnelPackages") ?: JSONArray()
                        val pkgSet = buildSet {
                            for (j in 0 until pkgsArr.length()) {
                                val p = pkgsArr.optString(j).trim()
                                if (p.isNotEmpty()) add(p)
                            }
                        }
                        val nextCore = VpnCoreSettings(
                            ipStackMode = parseEnum(
                                payload.optString("ipStackMode"),
                                IpStackMode.IPV4_ONLY
                            ),
                            allowLan = payload.optBoolean("allowLan", false),
                            dnsMode = parseEnum(
                                payload.optString("dnsMode"),
                                DnsProtocolMode.DOH
                            ),
                            primaryDns = payload.optString(
                                "primaryDns",
                                VpnSettingsPrefs.DEFAULT_DOH_URL
                            ),
                            fallbackDns = payload.optString(
                                "fallbackDns",
                                VpnSettingsPrefs.DEFAULT_FALLBACK_DNS
                            ),
                            fakeIpEnabled = payload.optBoolean("fakeIpEnabled", true),
                            splitTunnelMode = parseEnum(
                                payload.optString("splitTunnelMode"),
                                SplitTunnelMode.DISABLED
                            ),
                            splitTunnelPackages = pkgSet
                        )
                        VpnSettingsPrefs.save(context, nextCore)
                        CloudSyncPrefs.markCoreSettingsUpdated(
                            context,
                            remoteUpdatedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
                        )
                        updatedCount++
                    }
                }

                "ui_settings" -> {
                    val localTs = CloudSyncPrefs.getUiSettingsUpdatedAt(context)
                    if (remoteUpdatedAt >= localTs) {
                        val nextUi = UiSettings(
                            language = AppLanguage.fromCode(payload.optString("language", "fa")),
                            themeMode = ThemeMode.fromId(payload.optString("themeMode", "dark")),
                            accent = AccentPalette.fromId(payload.optString("accent", "emerald"))
                        )
                        UiPrefs.save(context, nextUi)
                        CloudSyncPrefs.markUiSettingsUpdated(
                            context,
                            remoteUpdatedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
                        )
                        updatedCount++
                    }
                }
            }
        }

        val outArr = JSONArray()
        mergedProfiles.values.forEach { outArr.put(it) }

        val editor = legacyPrefs.edit().putString("profiles_json", outArr.toString())

        val currentActive = legacyPrefs.getString("active_profile_id", "").orEmpty()
        val localActiveTs = CloudSyncPrefs.getActiveProfileUpdatedAt(context)
        if (!remoteActiveProfileId.isNullOrBlank() &&
            mergedProfiles.containsKey(remoteActiveProfileId) &&
            (currentActive.isBlank() || remoteActiveUpdatedAt >= localActiveTs)
        ) {
            editor.putString("active_profile_id", remoteActiveProfileId)
            CloudSyncPrefs.markActiveProfileUpdated(
                context,
                remoteActiveUpdatedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
            )
            updatedCount++
        } else if (currentActive.isBlank() && mergedProfiles.isNotEmpty()) {
            editor.putString("active_profile_id", mergedProfiles.keys.first())
        }

        editor.apply()
        return updatedCount
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, default: T): T {
        if (raw.isNullOrBlank()) return default
        return runCatching { enumValueOf<T>(raw.trim().uppercase(Locale.US)) }
            .getOrDefault(default)
    }
}
