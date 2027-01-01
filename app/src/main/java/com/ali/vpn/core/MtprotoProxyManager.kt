package com.ali.vpn.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID

data class MtprotoProxyItem(
    val id: String = UUID.randomUUID().toString().take(8),
    val server: String,
    val port: Int,
    val secret: String,
    val label: String = "",
    val pingMs: Int? = null, // null = تست‌نشده، -1 = خطا/تایم‌اوت، >0 = پینگ سالم
    val lastTestedAtMs: Long = 0L,
    val addedAtMs: Long = System.currentTimeMillis()
) {
    val displayTitle: String
        get() = label.ifBlank { server }

    val secretTag: String
        get() = when {
            secret.lowercase(Locale.US).startsWith("ee") -> "Fake-TLS"
            secret.lowercase(Locale.US).startsWith("dd") -> "Random-Pad"
            else -> "Classic"
        }

    fun toTgUri(): String {
        val encServer = URLEncoder.encode(server, "UTF-8")
        val encSecret = URLEncoder.encode(secret, "UTF-8")
        return "tg://proxy?server=$encServer&port=$port&secret=$encSecret"
    }

    fun toHttpsUri(): String {
        val encServer = URLEncoder.encode(server, "UTF-8")
        val encSecret = URLEncoder.encode(secret, "UTF-8")
        return "https://t.me/proxy?server=$encServer&port=$port&secret=$encSecret"
    }
}

object MtprotoProxyStore {
    private const val PREFS_NAME = "ali_vpn_mtproto"
    private const val KEY_LIST = "proxies_json"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadAll(ctx: Context): List<MtprotoProxyItem> {
        val raw = sp(ctx).getString(KEY_LIST, "[]").orEmpty()
        val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val server = obj.optString("server").trim()
                val port = obj.optInt("port", 0)
                val secret = obj.optString("secret").trim()
                if (server.isEmpty() || port !in 1..65535 || secret.isEmpty()) continue
                add(
                    MtprotoProxyItem(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString().take(8) },
                        server = server,
                        port = port,
                        secret = secret,
                        label = obj.optString("label"),
                        pingMs = if (obj.has("ping") && !obj.isNull("ping")) obj.optInt("ping") else null,
                        lastTestedAtMs = obj.optLong("tested_at", 0L),
                        addedAtMs = obj.optLong("added_at", System.currentTimeMillis())
                    )
                )
            }
        }
    }

    fun saveAll(ctx: Context, items: List<MtprotoProxyItem>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("server", item.server)
                    put("port", item.port)
                    put("secret", item.secret)
                    put("label", item.label)
                    if (item.pingMs != null) put("ping", item.pingMs)
                    put("tested_at", item.lastTestedAtMs)
                    put("added_at", item.addedAtMs)
                }
            )
        }
        sp(ctx).edit().putString(KEY_LIST, arr.toString()).apply()
    }

    /**
     * افزودن یک یا چند پروکسی بدون تکرار (بر اساس server:port:secret).
     * خروجی: Pair(لیست به‌روزشده، تعداد موارد جدید اضافه‌شده)
     */
    fun addUnique(ctx: Context, incoming: List<MtprotoProxyItem>): Pair<List<MtprotoProxyItem>, Int> {
        val current = loadAll(ctx).toMutableList()
        val existingKeys = current.map { dedupKey(it) }.toMutableSet()
        var added = 0
        for (item in incoming) {
            val k = dedupKey(item)
            if (k !in existingKeys) {
                current.add(0, item)
                existingKeys.add(k)
                added++
            }
        }
        saveAll(ctx, current)
        return current to added
    }

    fun deleteById(ctx: Context, id: String): List<MtprotoProxyItem> {
        val updated = loadAll(ctx).filterNot { it.id == id }
        saveAll(ctx, updated)
        return updated
    }

    fun clearAll(ctx: Context): List<MtprotoProxyItem> {
        sp(ctx).edit().remove(KEY_LIST).apply()
        return emptyList()
    }

    private fun dedupKey(item: MtprotoProxyItem): String =
        "${item.server.lowercase(Locale.US)}:${item.port}:${item.secret.lowercase(Locale.US)}"
}

object MtprotoProxyManager {

    private val proxyLinkRegex = Regex(
        """(?:tg://proxy\?|https?://t\.me/proxy\?)[^\s"'<>]+""",
        RegexOption.IGNORE_CASE
    )

    /**
     * استخراج تمام لینک‌های MTProto از یک متن دلخواه (تک‌لینک یا چندلینک).
     */
    fun parseBatch(rawText: String, defaultLabel: String = ""): List<MtprotoProxyItem> {
        if (rawText.isBlank()) return emptyList()
        val found = mutableListOf<MtprotoProxyItem>()
        proxyLinkRegex.findAll(rawText).forEach { match ->
            parseSingle(match.value, defaultLabel)?.let { found.add(it) }
        }
        return found
    }

    fun parseSingle(rawUri: String, defaultLabel: String = ""): MtprotoProxyItem? {
        val clean = rawUri.trim()
        val queryPart = clean.substringAfter("?", "").substringBefore("#")
        if (queryPart.isBlank()) return null

        val params = LinkedHashMap<String, String>()
        queryPart.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val k = decode(pair.substringBefore('=')).trim().lowercase(Locale.US)
            val v = if (pair.contains('=')) decode(pair.substringAfter('=')).trim() else ""
            if (k.isNotEmpty()) params[k] = v
        }

        val server = params["server"].orEmpty().trim()
        val port = params["port"]?.toIntOrNull() ?: 0
        val secret = params["secret"].orEmpty().trim()
        if (server.isEmpty() || port !in 1..65535 || secret.length < 16) return null

        val fragLabel = if (clean.contains('#')) decode(clean.substringAfter('#')).trim() else ""
        return MtprotoProxyItem(
            server = server,
            port = port,
            secret = secret,
            label = fragLabel.ifBlank { defaultLabel.trim() }
        )
    }

    /**
     * تست پینگ واقعی TCP روی شبکه فیزیکی (حتی اگر VPN متصل باشد، بدون عبور از تونل).
     */
    suspend fun testSinglePing(
        context: Context,
        item: MtprotoProxyItem,
        timeoutMs: Int = 2800
    ): Int = withContext(Dispatchers.IO) {
        val physicalNet = getPhysicalNetwork(context)
        var socket: Socket? = null
        try {
            val start = System.currentTimeMillis()
            socket = runCatching { physicalNet?.socketFactory?.createSocket() }.getOrNull() ?: Socket()
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(item.server, item.port), timeoutMs)
            (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
        } catch (_: Exception) {
            -1
        } finally {
            runCatching { socket?.close() }
        }
    }

    /**
     * تست هم‌زمان همه پروکسی‌ها و مرتب‌سازی خودکار از سریع‌ترین به کندترین.
     */
    suspend fun testAllAndSort(
        context: Context,
        items: List<MtprotoProxyItem>,
        concurrency: Int = 8,
        timeoutMs: Int = 2800,
        onItemTested: (MtprotoProxyItem) -> Unit = {}
    ): List<MtprotoProxyItem> = coroutineScope {
        val sem = Semaphore(concurrency.coerceIn(1, 16))
        val tested = items.map { item ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    val ms = testSinglePing(context, item, timeoutMs)
                    val updated = item.copy(
                        pingMs = ms,
                        lastTestedAtMs = System.currentTimeMillis()
                    )
                    withContext(Dispatchers.Main.immediate) { onItemTested(updated) }
                    updated
                }
            }
        }.awaitAll()

        val sorted = sortByPing(tested)
        MtprotoProxyStore.saveAll(context, sorted)
        sorted
    }

    fun sortByPing(items: List<MtprotoProxyItem>): List<MtprotoProxyItem> {
        return items.sortedWith(
            compareBy<MtprotoProxyItem>(
                { item ->
                    when {
                        (item.pingMs ?: -999) > 0 -> 0
                        item.pingMs == null -> 1
                        else -> 2
                    }
                },
                { item -> if ((item.pingMs ?: -1) > 0) item.pingMs!! else Int.MAX_VALUE },
                { item -> -item.addedAtMs }
            )
        )
    }

    /**
     * باز کردن مستقیم پروکسی در تلگرام (در صورت نصب نبودن، لینک https://t.me/proxy باز می‌شود).
     */
    fun activateInTelegram(context: Context, item: MtprotoProxyItem): Boolean {
        val tgIntent = Intent(Intent.ACTION_VIEW, Uri.parse(item.toTgUri())).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val openedTg = runCatching {
            context.startActivity(tgIntent)
            true
        }.getOrDefault(false)
        if (openedTg) return true

        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(item.toHttpsUri())).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(webIntent)
            true
        }.getOrDefault(false)
    }

    fun readClipboardText(context: Context): String {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
        val clip = cm.primaryClip ?: return ""
        if (clip.itemCount <= 0) return ""
        return clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
    }

    fun copyToClipboard(context: Context, item: MtprotoProxyItem) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("MTProto Proxy", item.toHttpsUri()))
    }

    private fun getPhysicalNetwork(context: Context): Network? {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.allNetworks.firstOrNull { net ->
                val caps = cm.getNetworkCapabilities(net) ?: return@firstOrNull false
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } ?: cm.activeNetwork
        }.getOrNull()
    }

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
}
