package com.ali.vpn.core

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import com.ali.vpn.VpnState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs

// ---------------------------------------------------------------------------
// 1. SmartNodeSelector — Test nodes in parallel & switch to best healthy one
// ---------------------------------------------------------------------------
data class BestNodeResult(
    val ok: Boolean,
    val selectedName: String = "",
    val delayMs: Int = -1,
    val testedCount: Int = 0,
    val healthyCount: Int = 0,
    val message: String = ""
)

object SmartNodeSelector {
    suspend fun pickAndSwitchBest(
        groupName: String = "PROXY",
        maxNodesToTest: Int = 18
    ): BestNodeResult = withContext(Dispatchers.IO) {
        if (!VpnState.isConnected) {
            return@withContext BestNodeResult(ok = false, message = "ابتدا VPN را متصل کنید.")
        }

        val (code, body) = VpnState.mihomoApi("GET", "/proxies", null, 4000)
        if (code !in 200..299 || !body.startsWith("{")) {
            return@withContext BestNodeResult(ok = false, message = "ارتباط با کنترلر Mihomo برقرار نشد.")
        }

        val nodes = runCatching {
            val proxies = JSONObject(body).optJSONObject("proxies") ?: return@runCatching emptyList<String>()
            val grp = proxies.optJSONObject(groupName) ?: return@runCatching emptyList<String>()
            val all = grp.optJSONArray("all") ?: return@runCatching emptyList<String>()
            buildList {
                for (i in 0 until all.length()) {
                    val name = all.optString(i).trim()
                    if (name.isEmpty() || name == "DIRECT" || name == "REJECT") continue
                    if (NodeFilterHelper.isInfoNode(name)) continue
                    add(name)
                }
            }.take(maxNodesToTest)
        }.getOrDefault(emptyList())

        if (nodes.isEmpty()) {
            return@withContext BestNodeResult(ok = false, message = "نود معتبری برای تست پیدا نشد.")
        }

        val sem = Semaphore(5)
        val measured = coroutineScope {
            nodes.map { name ->
                async {
                    sem.withPermit {
                        val d = queryDelay(name)
                        VpnLatencyHistory.record(name, if (d > 0) d else -1)
                        name to d
                    }
                }
            }.awaitAll()
        }

        val healthy = measured.filter { it.second > 0 }.sortedBy { it.second }
        if (healthy.isEmpty()) {
            return@withContext BestNodeResult(
                ok = false,
                testedCount = nodes.size,
                healthyCount = 0,
                message = "هیچ سرور سالمی پاسخ نداد (${nodes.size} سرور تست شد)."
            )
        }

        val best = healthy.first()
        val encGroup = URLEncoder.encode(groupName, "UTF-8").replace("+", "%20")
        val payload = JSONObject().put("name", best.first).toString()
        val (putCode, _) = VpnState.mihomoApi("PUT", "/proxies/$encGroup", payload, 4000)

        if (putCode in 200..299) {
            VpnState.addLog("[SmartSelect] Switched to '${best.first}' (${best.second}ms)")
            BestNodeResult(
                ok = true,
                selectedName = best.first,
                delayMs = best.second,
                testedCount = nodes.size,
                healthyCount = healthy.size,
                message = "سوییچ شد روی «${best.first}» (${best.second} ms)"
            )
        } else {
            BestNodeResult(
                ok = false,
                testedCount = nodes.size,
                healthyCount = healthy.size,
                message = "خطا در تغییر سرور ($putCode)"
            )
        }
    }

    private fun queryDelay(proxyName: String): Int {
        val enc = URLEncoder.encode(proxyName, "UTF-8").replace("+", "%20")
        val (code, body) = VpnState.mihomoApi(
            method = "GET",
            path = "/proxies/$enc/delay?timeout=3500&url=http://www.gstatic.com/generate_204",
            body = null,
            timeoutMs = 5000
        )
        return if (code in 200..299 && body.startsWith("{")) {
            JSONObject(body).optInt("delay", 0)
        } else {
            0
        }
    }
}

// ---------------------------------------------------------------------------
// 2. NetworkTypeDetector — Detect Wi-Fi / Mobile / Offline
// ---------------------------------------------------------------------------
data class NetworkStateInfo(
    val labelFa: String,
    val type: String, // "wifi" | "cellular" | "ethernet" | "offline" | "other"
    val hasInternet: Boolean
)

object NetworkTypeDetector {
    fun getCurrent(context: Context): NetworkStateInfo {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetworkStateInfo("نامشخص", "other", false)
        val active = cm.activeNetwork ?: return NetworkStateInfo("آفلاین", "offline", false)
        val caps = cm.getNetworkCapabilities(active)
            ?: return NetworkStateInfo("آفلاین", "offline", false)
        val hasNet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)

        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                NetworkStateInfo("Wi-Fi", "wifi", hasNet)
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                NetworkStateInfo("داده همراه (Mobile Data)", "cellular", hasNet)
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                NetworkStateInfo("Ethernet", "ethernet", hasNet)
            else ->
                NetworkStateInfo("سایر شبکه", "other", hasNet)
        }
    }
}

// ---------------------------------------------------------------------------
// 3. CoreHealthTelemetry — Memory, uptime & Mihomo controller latency
// ---------------------------------------------------------------------------
data class CoreHealthReport(
    val coreReachable: Boolean,
    val coreLatencyMs: Long,
    val usedMemoryMb: Long,
    val maxMemoryMb: Long,
    val uptimeSec: Long
)

object CoreHealthTelemetry {
    suspend fun collect(): CoreHealthReport = withContext(Dispatchers.IO) {
        val rt = Runtime.getRuntime()
        val usedMb = ((rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)).coerceAtLeast(1L)
        val maxMb = (rt.maxMemory() / (1024 * 1024)).coerceAtLeast(1L)
        val uptime = if (VpnState.isConnected && VpnState.connectedSinceMs > 0L) {
            ((System.currentTimeMillis() - VpnState.connectedSinceMs) / 1000L).coerceAtLeast(0L)
        } else {
            0L
        }

        val start = System.currentTimeMillis()
        val (code, _) = VpnState.mihomoApi("GET", "/version", null, 1500)
        val latency = (System.currentTimeMillis() - start).coerceAtLeast(0L)

        CoreHealthReport(
            coreReachable = code in 200..299,
            coreLatencyMs = if (code in 200..299) latency else -1L,
            usedMemoryMb = usedMb,
            maxMemoryMb = maxMb,
            uptimeSec = uptime
        )
    }
}

// ---------------------------------------------------------------------------
// 4. KeepAliveHelper — Battery Saver & Data Saver checks
// ---------------------------------------------------------------------------
data class KeepAliveStatus(
    val isBatterySaverOn: Boolean,
    val isDataSaverOn: Boolean,
    val isBatteryExempt: Boolean
)

object KeepAliveHelper {
    fun check(context: Context): KeepAliveStatus {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

        val saverOn = pm?.isPowerSaveMode == true
        val dataSaver = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            cm?.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        } else {
            false
        }
        val exempt = BatteryOptimizationHelper.isIgnoringOptimizations(context)

        return KeepAliveStatus(
            isBatterySaverOn = saverOn,
            isDataSaverOn = dataSaver,
            isBatteryExempt = exempt
        )
    }
}

// ---------------------------------------------------------------------------
// 5. ConfigShareHelper — Build deep link & open Android Share Sheet
// ---------------------------------------------------------------------------
object ConfigShareHelper {
    fun buildDeepLink(name: String, url: String): String {
        val encName = URLEncoder.encode(name.trim(), "UTF-8")
        val encUrl = URLEncoder.encode(url.trim(), "UTF-8")
        return "alivpn://import?name=$encName&url=$encUrl"
    }

    fun shareText(context: Context, title: String, content: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, content)
        }
        val chooser = Intent.createChooser(intent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(chooser) }
    }
}

// ---------------------------------------------------------------------------
// 6. PingStatsAnalyzer — Stability score (0–100) from latency samples
// ---------------------------------------------------------------------------
data class PingStatsReport(
    val avgMs: Int,
    val minMs: Int,
    val maxMs: Int,
    val jitterMs: Int,
    val lossPercent: Int,
    val score: Int
)

object PingStatsAnalyzer {
    fun evaluate(samples: List<Int>): PingStatsReport {
        if (samples.isEmpty()) {
            return PingStatsReport(-1, -1, -1, 0, 100, 0)
        }
        val valid = samples.filter { it > 0 }
        val loss = (((samples.size - valid.size) * 100) / samples.size).coerceIn(0, 100)
        if (valid.isEmpty()) {
            return PingStatsReport(-1, -1, -1, 0, loss, 0)
        }

        val avg = valid.average().toInt()
        val min = valid.minOrNull() ?: avg
        val max = valid.maxOrNull() ?: avg
        var jitterSum = 0
        for (i in 1 until valid.size) {
            jitterSum += abs(valid[i] - valid[i - 1])
        }
        val jitter = if (valid.size > 1) jitterSum / (valid.size - 1) else 0

        val latPenalty = (avg / 10).coerceAtMost(60)
        val jitPenalty = (jitter / 5).coerceAtMost(20)
        val lossPenalty = (loss * 0.6).toInt()
        val score = (100 - latPenalty - jitPenalty - lossPenalty).coerceIn(0, 100)

        return PingStatsReport(avg, min, max, jitter, loss, score)
    }

    fun formatUptime(totalSec: Long): String {
        val s = totalSec.coerceAtLeast(0L)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, sec)
    }
}
