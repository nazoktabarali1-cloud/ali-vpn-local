package com.ali.vpn.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.Locale

data class PublicIpInfo(
    val ip: String = "",
    val country: String = "",
    val countryCode: String = "",
    val city: String = "",
    val isp: String = "",
    val error: String? = null
) {
    val isValid: Boolean
        get() = ip.isNotBlank() && error.isNullOrBlank()

    val flagEmoji: String
        get() = TrafficFormatters.countryCodeToFlag(countryCode)
}

object TrafficFormatters {

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L).toDouble()
        val raw = when {
            safe < 1024.0 -> String.format(Locale.US, "%.0f B", safe)
            safe < 1024.0 * 1024.0 -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            safe < 1024.0 * 1024.0 * 1024.0 -> String.format(
                Locale.US,
                "%.2f MB",
                safe / (1024.0 * 1024.0)
            )
            else -> String.format(
                Locale.US,
                "%.2f GB",
                safe / (1024.0 * 1024.0 * 1024.0)
            )
        }
        return ltrText(raw)
    }

    fun formatSpeed(bytesPerSec: Long): String {
        val safe = bytesPerSec.coerceAtLeast(0L).toDouble()
        val raw = when {
            safe < 1024.0 -> String.format(Locale.US, "%.0f B/s", safe)
            safe < 1024.0 * 1024.0 -> String.format(Locale.US, "%.1f KB/s", safe / 1024.0)
            safe < 1024.0 * 1024.0 * 1024.0 -> String.format(
                Locale.US,
                "%.2f MB/s",
                safe / (1024.0 * 1024.0)
            )
            else -> String.format(
                Locale.US,
                "%.2f GB/s",
                safe / (1024.0 * 1024.0 * 1024.0)
            )
        }
        return ltrText(raw)
    }

    fun formatDuration(totalSeconds: Long): String {
        val safe = totalSeconds.coerceAtLeast(0L)
        val hours = safe / 3600L
        val minutes = (safe % 3600L) / 60L
        val seconds = safe % 60L
        return ltrText(String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds))
    }

    fun countryCodeToFlag(countryCode: String): String {
        val code = countryCode.trim().uppercase(Locale.US)
        if (code.length != 2 || !code[0].isLetter() || !code[1].isLetter()) return ""
        val first = Character.codePointAt(code, 0) - 0x41 + 0x1F1E6
        val second = Character.codePointAt(code, 1) - 0x41 + 0x1F1E6
        return String(Character.toChars(first)) + String(Character.toChars(second))
    }
}

object IpInfoFetcher {
    private const val DEFAULT_PROXY_HOST = "127.0.0.1"
    private const val DEFAULT_PROXY_PORT = 7890
    private const val CONNECT_TIMEOUT_MS = 6000
    private const val READ_TIMEOUT_MS = 7000

    /**
     * استعلام IP عمومی و کشور از مسیر پروکسی محلی Mihomo (پورت 7890).
     * در صورت خطا روی سرویس اول، به‌صورت خودکار سراغ سرویس‌های پشتیبان می‌رود.
     */
    suspend fun fetch(
        useLocalProxy: Boolean = true,
        proxyHost: String = DEFAULT_PROXY_HOST,
        proxyPort: Int = DEFAULT_PROXY_PORT
    ): PublicIpInfo = withContext(Dispatchers.IO) {
        val proxy = if (useLocalProxy) {
            Proxy(Proxy.Type.HTTP, InetSocketAddress(proxyHost, proxyPort))
        } else {
            Proxy.NO_PROXY
        }

        val providers: List<() -> PublicIpInfo?> = listOf(
            { fetchFromIpWhoIs(proxy) },
            { fetchFromIpApi(proxy) },
            { fetchFromIpInfo(proxy) }
        )

        var lastError: String? = null
        for (provider in providers) {
            try {
                val result = provider()
                if (result != null && result.ip.isNotBlank()) {
                    return@withContext result
                }
            } catch (e: Exception) {
                lastError = e.message
            }
        }

        PublicIpInfo(
            error = lastError?.take(120)?.ifBlank { null }
                ?: "خطا در دریافت IP از مسیر پروکسی"
        )
    }

    private fun fetchFromIpWhoIs(proxy: Proxy): PublicIpInfo? {
        val body = httpGet("https://ipwho.is/", proxy) ?: return null
        val json = JSONObject(body)
        if (!json.optBoolean("success", true)) return null
        val ip = json.optString("ip").trim()
        if (ip.isEmpty()) return null
        val conn = json.optJSONObject("connection")
        return PublicIpInfo(
            ip = ip,
            country = json.optString("country").trim(),
            countryCode = json.optString("country_code").trim().uppercase(Locale.US),
            city = json.optString("city").trim(),
            isp = conn?.optString("isp")?.trim().orEmpty()
        )
    }

    private fun fetchFromIpApi(proxy: Proxy): PublicIpInfo? {
        val body = httpGet(
            "http://ip-api.com/json/?fields=status,country,countryCode,city,isp,query",
            proxy
        ) ?: return null
        val json = JSONObject(body)
        if (!json.optString("status").equals("success", ignoreCase = true)) return null
        val ip = json.optString("query").trim()
        if (ip.isEmpty()) return null
        return PublicIpInfo(
            ip = ip,
            country = json.optString("country").trim(),
            countryCode = json.optString("countryCode").trim().uppercase(Locale.US),
            city = json.optString("city").trim(),
            isp = json.optString("isp").trim()
        )
    }

    private fun fetchFromIpInfo(proxy: Proxy): PublicIpInfo? {
        val body = httpGet("https://ipinfo.io/json", proxy) ?: return null
        val json = JSONObject(body)
        val ip = json.optString("ip").trim()
        if (ip.isEmpty()) return null
        val code = json.optString("country").trim().uppercase(Locale.US)
        val countryName = if (code.length == 2) {
            runCatching { Locale("", code).getDisplayCountry(Locale.ENGLISH) }
                .getOrDefault(code)
        } else {
            code
        }
        return PublicIpInfo(
            ip = ip,
            country = countryName,
            countryCode = code,
            city = json.optString("city").trim(),
            isp = json.optString("org").trim()
        )
    }

    private fun httpGet(urlStr: String, proxy: Proxy): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection(proxy) as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "AliVPN/1.0")
            }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }
}
