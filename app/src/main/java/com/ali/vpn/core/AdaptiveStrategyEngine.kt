package com.ali.vpn.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import com.ali.vpn.VpnState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Calendar
import java.util.Locale
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

// ---------------------------------------------------------------------------
// ۱. مدل‌های زمینه‌محور، کلاس‌های اختلال و استراتژی‌ها
// ---------------------------------------------------------------------------

enum class DetectedNetworkType(val id: String, val titleFa: String) {
    CELLULAR("cellular", "دیتای همراه"),
    WIFI("wifi", "وای‌فای"),
    OTHER("other", "سایر"),
    OFFLINE("offline", "آفلاین")
}

enum class TimeOfDayBucket(val id: String, val titleFa: String) {
    MORNING("morning", "صبح"),
    DAY("day", "روز"),
    PEAK_EVENING("peak", "اوج مصرف عصر/شب"),
    LATE_NIGHT("night", "بامداد");

    companion object {
        fun current(): TimeOfDayBucket {
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            return when (hour) {
                in 6..11 -> MORNING
                in 12..17 -> DAY
                in 18..23, 0 -> PEAK_EVENING
                else -> LATE_NIGHT
            }
        }
    }
}

enum class SignatureClass(val id: String, val titleFa: String) {
    CLEAN("clean", "سالم"),
    DNS("dns", "اختلال DNS"),
    DPI("dpi", "فیلترینگ DPI/SNI"),
    UDP_RESTRICTED("udp", "محدودیت UDP/QUIC"),
    MTU_LOSS("loss", "پکت‌لاس/MTU"),
    BLACKOUT("blackout", "اختلال شدید"),
    OFFLINE_OR_PORTAL("offline", "آفلاین/پورتال")
}

data class NetworkContextKey(
    val networkType: DetectedNetworkType,
    val operatorTag: String,
    val timeBucket: TimeOfDayBucket,
    val isMetered: Boolean
) {
    fun exactKey(sig: SignatureClass): String = "${networkType.id}:$operatorTag:${timeBucket.id}:${sig.id}"
    fun carrierSigKey(sig: SignatureClass): String = "${networkType.id}:$operatorTag:${sig.id}"
    val carrierKey: String get() = "${networkType.id}:$operatorTag"
    fun globalSigKey(sig: SignatureClass): String = "global:${sig.id}"

    val displayFa: String
        get() = buildString {
            append(networkType.titleFa)
            if (operatorTag != "generic") append(" ($operatorTag)")
            append(" · ")
            append(timeBucket.titleFa)
        }
}

enum class ProbeFailurePhase {
    OK,
    TCP_TIMEOUT,
    TCP_REFUSED,
    TLS_FAST_RST,
    TLS_TIMEOUT,
    TLS_OTHER_ERR
}

enum class DisruptionSignature(val titleFa: String, val severityWeight: Int) {
    CLEAN("شبکه سالم", 0),
    OFFLINE_NO_ROUTE("عدم دسترسی به شبکه پایه", 100),
    CAPTIVE_PORTAL("پشت صفحه لاگین وای‌فای (Captive Portal)", 90),
    DNS_POISONING("مسموم‌سازی یا دستکاری DNS", 26),
    DOH_BLOCKED("مسدودیت مستقیم DoH", 18),
    ACTIVE_DPI_RST("تزریق RST فعال توسط DPI", 38),
    SNI_BLACKHOLE("فیلترینگ/قطع روی SNI", 36),
    UDP_443_THROTTLED("محدودیت QUIC روی UDP:443", 22),
    UDP_HIGH_PORT_OPEN("پورت‌های غیرمتعارف UDP باز هستند", 0),
    UDP_ALL_BLOCKED("انسداد کامل مسیر UDP", 32),
    HIGH_PACKET_LOSS("پکت‌لاس و نوسان (Jitter) بالا", 32),
    MTU_OR_STREAM_STALL("گیرکردن انتقال داده / MTU Blackhole", 36),
    NODE_SPECIFIC_FAULT("احتمال خرابی نود فعلی (اینترنت پایه سالم)", 14),
    SEVERE_BLACKOUT("اختلال شدید همه‌جانبه", 46)
}

enum class StrategyArchetype(val id: String, val titleFa: String) {
    BALANCED_FAST("balanced_fast", "متعادل و پرسرعت"),
    DNS_HARDENED_SNIFFER("dns_hardened_sniffer", "ضد مسمومیت DNS + Sniffer"),
    QUIC_HIGH_SPEED("quic_high_speed", "شتاب‌دهی QUIC / Hysteria2 / TUIC"),
    CLEAN_IP_WS_0RTT("clean_ip_ws_0rtt", "IP تمیز تاییدشده + WS 0-RTT"),
    XRAY_TLS_FRAGMENT("xray_tls_fragment", "تکه‌تکه‌سازی Xray TLS Fragment + uTLS"),
    ANTI_DPI_SMUX_SURVIVAL("anti_dpi_smux_survival", "حالت بقا ضد DPI (Smux + Padding + MTU 1280)"),
    REALITY_STEALTH("reality_stealth", "مخفی‌سازی Reality / Vision (بدون تداخل Smux)"),
    AETHER_LOCAL_BRIDGE("aether_local_bridge", "پل فعال Aether (MASQUE / H2)"),
    SLIPNET_LOCAL_BRIDGE("slipnet_local_bridge", "پل فعال SlipNet (DNS Tunnel)")
}

// ---------------------------------------------------------------------------
// ۲. بازرس عمیق پروفایل و تله‌متری زنده هسته Mihomo (Protocol & Core Aware)
// ---------------------------------------------------------------------------

data class ProfileCapabilities(
    val totalNodes: Int = 0,
    val wsOrCdnCount: Int = 0,
    val realityOrVisionCount: Int = 0,
    val quicCount: Int = 0,
    val smuxCompatibleCount: Int = 0,
    val grpcOrHttpUpgradeCount: Int = 0,
    val non443PortCount: Int = 0
) {
    val hasWsOrCdnNodes: Boolean get() = wsOrCdnCount > 0
    val hasRealityOrVisionNodes: Boolean get() = realityOrVisionCount > 0
    val hasQuicNodes: Boolean get() = quicCount > 0
    val hasSmuxCompatibleNodes: Boolean get() = smuxCompatibleCount > 0
    val hasGrpcOrHttpUpgrade: Boolean get() = grpcOrHttpUpgradeCount > 0
    val wsRatio: Double get() = if (totalNodes > 0) wsOrCdnCount.toDouble() / totalNodes else 0.0
    val realityRatio: Double get() = if (totalNodes > 0) realityOrVisionCount.toDouble() / totalNodes else 0.0
    val quicRatio: Double get() = if (totalNodes > 0) quicCount.toDouble() / totalNodes else 0.0
}

data class LiveCoreTelemetry(
    val activeGroupName: String = "",
    val activeNodeName: String = "",
    val activeNodeType: String = "",
    val latestNodeDelayMs: Int = -1
) {
    val isActiveNodeQuic: Boolean
        get() = activeNodeType.lowercase(Locale.US) in setOf("hysteria2", "hysteria", "tuic", "wireguard")
}

object ProfileCapabilityInspector {

    fun inspectActiveProfile(context: Context): ProfileCapabilities {
        val sp = context.getSharedPreferences("vpn_prefs", Context.MODE_PRIVATE)
        val activeId = sp.getString("active_profile_id", "").orEmpty()
        if (activeId.isBlank()) return ProfileCapabilities()

        val file = File(File(context.filesDir, "profiles"), "$activeId.yaml")
        if (!file.exists()) return ProfileCapabilities()

        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
        if (raw.isBlank()) return ProfileCapabilities()

        val normalized = YamlNodeNormalizer.normalizeInlineProxies(raw)
        val lines = normalized.split('\n')

        var inProxies = false
        var block = StringBuilder()
        var total = 0
        var wsCount = 0
        var realityOrVisionCount = 0
        var quicCount = 0
        var smuxOkCount = 0
        var grpcCount = 0
        var non443Count = 0

        val typeRx = Regex("""\btype\s*:\s*([a-z0-9_-]+)""")
        val portRx = Regex("""\bport\s*:\s*(\d+)""")

        fun flush() {
            if (block.isEmpty()) return
            val text = block.toString().lowercase(Locale.US)
            block = StringBuilder()

            val type = typeRx.find(text)?.groupValues?.getOrNull(1).orEmpty()
            if (type.isBlank()) return
            total++

            val port = portRx.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 443
            if (port != 443 && port != 80) non443Count++

            val hasWs = text.contains("network: ws") || text.contains("ws-opts:")
            val hasGrpc = text.contains("network: grpc") || text.contains("httpupgrade") || text.contains("xhttp")
            val hasReality = text.contains("reality-opts:")
            val hasVision = text.contains("vision")
            val isQuic = type in setOf("hysteria2", "hysteria", "tuic", "wireguard")
            val isSmuxProto = type in setOf("vless", "vmess", "trojan", "ss")

            if (hasWs) wsCount++
            if (hasGrpc) grpcCount++
            if (hasReality || hasVision) realityOrVisionCount++
            if (isQuic) quicCount++
            if (isSmuxProto && !hasVision && !hasReality) smuxOkCount++
        }

        for (line in lines) {
            val isTop = line.isNotEmpty() && !line[0].isWhitespace() && !line.trimStart().startsWith("#")
            if (isTop) {
                flush()
                inProxies = line.trim().lowercase(Locale.US).startsWith("proxies:")
                continue
            }
            if (inProxies) {
                if (Regex("""^\s{2}-\s""").containsMatchIn(line)) flush()
                block.appendLine(line)
            }
        }
        flush()

        return ProfileCapabilities(
            totalNodes = total,
            wsOrCdnCount = wsCount,
            realityOrVisionCount = realityOrVisionCount,
            quicCount = quicCount,
            smuxCompatibleCount = smuxOkCount,
            grpcOrHttpUpgradeCount = grpcCount,
            non443PortCount = non443Count
        )
    }

    fun readLiveCoreTelemetry(): LiveCoreTelemetry {
        if (!VpnState.isConnected) return LiveCoreTelemetry()
        return runCatching {
            val (code, body) = VpnState.mihomoApi("GET", "/proxies", null, 2000)
            if (code !in 200..299 || !body.startsWith("{")) return@runCatching LiveCoreTelemetry()
            val proxies = JSONObject(body).optJSONObject("proxies") ?: return@runCatching LiveCoreTelemetry()

            val preferredGroups = listOf("PROXY", "GLOBAL")
            var groupObj: JSONObject? = null
            var groupName = ""
            for (g in preferredGroups) {
                val cand = proxies.optJSONObject(g)
                if (cand != null && cand.optString("now").isNotBlank()) {
                    groupObj = cand
                    groupName = g
                    break
                }
            }
            if (groupObj == null) {
                val keys = proxies.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val obj = proxies.optJSONObject(k) ?: continue
                    if (obj.optString("type").equals("selector", true) && obj.optString("now").isNotBlank()) {
                        groupObj = obj
                        groupName = k
                        break
                    }
                }
            }
            if (groupObj == null) return@runCatching LiveCoreTelemetry()

            // پیگیری زنجیره‌ای تا رسیدن به نود واقعی (مثلاً PROXY -> AUTO-FAST -> Node1)
            var currentName = groupObj.optString("now")
            var guard = 0
            while (guard < 4) {
                guard++
                val nextObj = proxies.optJSONObject(currentName) ?: break
                val nestedNow = nextObj.optString("now")
                if (nestedNow.isNotBlank() && nestedNow != currentName) {
                    currentName = nestedNow
                } else {
                    break
                }
            }

            val leafObj = proxies.optJSONObject(currentName)
            val leafType = leafObj?.optString("type").orEmpty()
            val history = leafObj?.optJSONArray("history")
            val lastDelay = if (history != null && history.length() > 0) {
                history.optJSONObject(history.length() - 1)?.optInt("delay", -1) ?: -1
            } else -1

            LiveCoreTelemetry(
                activeGroupName = groupName,
                activeNodeName = currentName,
                activeNodeType = leafType,
                latestNodeDelayMs = lastDelay
            )
        }.getOrDefault(LiveCoreTelemetry())
    }
}

// ---------------------------------------------------------------------------
// ۳. مدل‌های خروجی جرم‌شناسی، کیفیت انتقال داده و گزارش قابل توضیح
// ---------------------------------------------------------------------------

data class EgressQualityReport(
    val reachable: Boolean,
    val ttfbMs: Int,
    val payloadBytes: Int,
    val payloadMs: Int,
    val throughputKBps: Int,
    val stabilityOk: Boolean,
    val qualityScore: Int // 0..100
)

data class NetworkProbeSnapshot(
    val contextKey: NetworkContextKey,
    val profileCaps: ProfileCapabilities,
    val liveTelemetry: LiveCoreTelemetry,
    val internetOffline: Boolean,
    val captivePortalDetected: Boolean,
    val avgTcpRttMs: Int,
    val p95TcpRttMs: Int,
    val avgTlsRttMs: Int,
    val jitterMs: Int,
    val tcpLossPercent: Int,
    val tlsLossPercent: Int,
    val fastRstCount: Int,
    val dpiConfidence: Int, // 0..100
    val dnsPoisoned: Boolean,
    val dnsSubnetMismatch: Boolean,
    val dohDirectReachable: Boolean,
    val udp53Reachable: Boolean,
    val udp443Reachable: Boolean,
    val udpHighPortReachable: Boolean,
    val vpnConnected: Boolean,
    val egressQuality: EgressQualityReport?,
    val xrayBinaryReady: Boolean,
    val slipNetBridgeAlive: Boolean,
    val aetherBridgeAlive: Boolean,
    val foundCleanIps: List<CleanIpScanResult>,
    val cleanIpsFromCache: Boolean,
    val disruptionIndex: Int, // 0..100
    val primarySignatureClass: SignatureClass,
    val signatures: List<DisruptionSignature>
)

data class StrategyCandidateScore(
    val archetype: StrategyArchetype,
    val score: Int,
    val technicalScore: Int,
    val profileFitBonus: Int,
    val bayesianMeanPct: Int,
    val banditAdjustment: Int,
    val thompsonSampleBonus: Int,
    val confidencePct: Int,
    val reasonFa: String
)

data class AdaptiveDecisionReport(
    val snapshot: NetworkProbeSnapshot,
    val winner: StrategyCandidateScore,
    val selectedProfile: ResilienceProfile,
    val selectedStrategy: TransportStrategy,
    val enableSmux: Boolean,
    val smuxProtocol: String,
    val smuxMaxConnections: Int,
    val disableTfo: Boolean,
    val enableXrayFragment: Boolean,
    val recommendedFragmentPreset: FragmentPreset?,
    val enableQuicTuning: Boolean,
    val cleanIpsApplied: List<String>,
    val rankedCandidates: List<StrategyCandidateScore>,
    val decisionTraceFa: List<String>,
    val summaryFa: String,
    val needsHotReload: Boolean
)

data class ClosedLoopAttempt(
    val stepLabel: String,
    val archetype: StrategyArchetype?,
    val egressQuality: EgressQualityReport,
    val nodeSwitchedTo: String = ""
)

data class ClosedLoopReport(
    val ok: Boolean,
    val finalDecision: AdaptiveDecisionReport,
    val attempts: List<ClosedLoopAttempt>,
    val rolledBack: Boolean,
    val fixedByNodeSwitchOnly: Boolean,
    val messageFa: String
)

// ---------------------------------------------------------------------------
// ۴. حافظه یادگیرنده بیزی ۴سطحی با Thompson Sampling + کش امتیازدار Clean IP
// ---------------------------------------------------------------------------

data class BetaBanditArm(
    val alpha: Double = 1.0, // prior Beta(1, 1)
    val beta: Double = 1.0,
    val emaRttMs: Double = 0.0,
    val emaQuality: Double = 50.0,
    val consecutiveFailures: Int = 0,
    val lastUpdatedMs: Long = 0L
) {
    val effectiveSamples: Double get() = max(0.0, (alpha - 1.0) + (beta - 1.0))
    val mean: Double get() = alpha / (alpha + beta)
}

object AdaptiveMemoryStore {
    private const val PREFS_NAME = "ali_vpn_adaptive_memory_v3"
    private const val KEY_BANDIT = "beta_arms_v3"
    private const val KEY_CLEAN_IP_CACHE = "clean_ip_cache_v3"
    private const val HALF_LIFE_HOURS = 16.0
    private const val CLEAN_IP_CACHE_TTL_MS = 8 * 3_600_000L

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun recordOutcome(
        ctx: Context,
        netCtx: NetworkContextKey,
        sigClass: SignatureClass,
        archetype: StrategyArchetype,
        success: Boolean,
        qualityScore: Int,
        rttMs: Int = -1
    ) {
        // اگر شبکه آفلاین یا Captive Portal بوده، حافظه را آلوده نکن
        if (sigClass == SignatureClass.OFFLINE_OR_PORTAL || netCtx.networkType == DetectedNetworkType.OFFLINE) return

        val root = loadJson(ctx, KEY_BANDIT)
        val now = System.currentTimeMillis()
        val scopes = listOf(
            netCtx.exactKey(sigClass) to 1.0,
            netCtx.carrierSigKey(sigClass) to 0.85,
            netCtx.carrierKey to 0.65,
            netCtx.globalSigKey(sigClass) to 0.45
        )

        val qNorm = (qualityScore.coerceIn(0, 100)) / 100.0
        val reward = if (success) (0.45 + 0.55 * qNorm).coerceIn(0.45, 1.0) else (0.15 * qNorm).coerceIn(0.0, 0.20)

        for ((scope, weight) in scopes) {
            val key = "$scope::${archetype.id}"
            val old = parseArm(root.optJSONObject(key), now)
            val nextAlpha = (old.alpha + reward * weight).coerceAtMost(80.0)
            val nextBeta = (old.beta + (1.0 - reward) * weight).coerceAtMost(80.0)
            val nextConsecFail = if (success) 0 else (old.consecutiveFailures + 1).coerceAtMost(12)
            val nextEmaRtt = when {
                success && rttMs > 0 && old.emaRttMs > 0.0 -> old.emaRttMs * 0.65 + rttMs * 0.35
                success && rttMs > 0 -> rttMs.toDouble()
                else -> old.emaRttMs
            }
            val nextEmaQ = old.emaQuality * 0.62 + qualityScore.coerceIn(0, 100) * 0.38

            root.put(
                key,
                JSONObject().apply {
                    put("a", nextAlpha)
                    put("b", nextBeta)
                    put("rtt", nextEmaRtt)
                    put("q", nextEmaQ)
                    put("cf", nextConsecFail)
                    put("ts", now)
                }
            )
        }
        sp(ctx).edit().putString(KEY_BANDIT, root.toString()).apply()
    }

    data class BanditEvaluation(
        val bayesianMeanPct: Int,
        val exploitAdjustment: Int, // -26..+18
        val thompsonBonus: Int,     // 0..+9
        val confidencePct: Int      // 0..100
    )

    fun evaluateBandit(
        ctx: Context,
        netCtx: NetworkContextKey,
        sigClass: SignatureClass,
        archetype: StrategyArchetype,
        stochasticExploration: Boolean,
        explorationScale: Double = 1.0
    ): BanditEvaluation {
        val root = loadJson(ctx, KEY_BANDIT)
        val now = System.currentTimeMillis()

        val exact = parseArm(root.optJSONObject("${netCtx.exactKey(sigClass)}::${archetype.id}"), now)
        val carrierSig = parseArm(root.optJSONObject("${netCtx.carrierSigKey(sigClass)}::${archetype.id}"), now)
        val carrier = parseArm(root.optJSONObject("${netCtx.carrierKey}::${archetype.id}"), now)
        val globalSig = parseArm(root.optJSONObject("${netCtx.globalSigKey(sigClass)}::${archetype.id}"), now)

        // ترکیب سلسله‌مراتبی بیزی بر اساس تعداد نمونه‌های موثر در هر سطح
        val blendedAlpha = 1.0 +
            (exact.alpha - 1.0) * 1.0 +
            (carrierSig.alpha - 1.0) * 0.55 +
            (carrier.alpha - 1.0) * 0.30 +
            (globalSig.alpha - 1.0) * 0.15

        val blendedBeta = 1.0 +
            (exact.beta - 1.0) * 1.0 +
            (carrierSig.beta - 1.0) * 0.55 +
            (carrier.beta - 1.0) * 0.30 +
            (globalSig.beta - 1.0) * 0.15

        val effectiveN = (blendedAlpha - 1.0) + (blendedBeta - 1.0)
        val mean = blendedAlpha / (blendedAlpha + blendedBeta)
        val confidencePct = ((1.0 - exp(-effectiveN / 6.0)) * 100.0).roundToInt().coerceIn(5, 99)

        if (effectiveN < 0.15) {
            val initExplore = (3.0 * explorationScale).roundToInt().coerceIn(0, 6)
            return BanditEvaluation(
                bayesianMeanPct = 50,
                exploitAdjustment = 0,
                thompsonBonus = initExplore,
                confidencePct = 10
            )
        }

        val winTerm = (mean - 0.5) * 28.0
        val qualityTerm = ((exact.emaQuality * 0.6 + carrierSig.emaQuality * 0.4 - 50.0) / 50.0) * 7.0
        val rttVal = if (exact.emaRttMs > 0.0) exact.emaRttMs else carrierSig.emaRttMs
        val rttTerm = when {
            rttVal in 1.0..170.0 -> 4.0
            rttVal in 171.0..380.0 -> 2.0
            rttVal > 950.0 -> -4.0
            else -> 0.0
        }

        val ageMin = if (exact.lastUpdatedMs > 0L) (now - exact.lastUpdatedMs) / 60_000.0 else 999.0
        val cf = max(exact.consecutiveFailures, carrierSig.consecutiveFailures)
        val cooldownPenalty = when {
            cf >= 3 && ageMin < 45.0 -> -24.0
            cf == 2 && ageMin < 25.0 -> -15.0
            cf == 1 && ageMin < 8.0 -> -8.0
            else -> -(cf * 2.0)
        }

        val exploitAdj = (winTerm + qualityTerm + rttTerm + cooldownPenalty)
            .roundToInt()
            .coerceIn(-26, 18)

        // نمونه‌برداری واقعی تامپسون از Beta(blendedAlpha, blendedBeta) برای شکستن بن‌بست‌های محلی
        val thompsonBonus = if (cooldownPenalty <= -14.0) {
            0
        } else if (stochasticExploration) {
            val sample = sampleBeta(blendedAlpha, blendedBeta)
            val uplift = max(0.0, sample - mean) * 22.0 * explorationScale
            uplift.roundToInt().coerceIn(0, 9)
        } else {
            // انحراف معیار توزیع Beta به‌عنوان پاداش عدم قطعیت (در حالت نمایش قطعی)
            val variance = (blendedAlpha * blendedBeta) /
                ((blendedAlpha + blendedBeta).pow(2.0) * (blendedAlpha + blendedBeta + 1.0))
            (sqrt(variance) * 18.0 * explorationScale).roundToInt().coerceIn(0, 7)
        }

        return BanditEvaluation(
            bayesianMeanPct = (mean * 100.0).roundToInt().coerceIn(1, 99),
            exploitAdjustment = exploitAdj,
            thompsonBonus = thompsonBonus,
            confidencePct = confidencePct
        )
    }

    // --- کش امتیازدار Clean IP به تفکیک اپراتور ---

    @Synchronized
    fun saveCleanIpCache(ctx: Context, netCtx: NetworkContextKey, results: List<CleanIpScanResult>) {
        if (results.isEmpty()) return
        val root = loadJson(ctx, KEY_CLEAN_IP_CACHE)
        val arr = JSONArray()
        results.take(12).forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("ip", r.ip)
                    put("rtt", r.rttMs)
                    put("http", r.httpOk)
                }
            )
        }
        root.put(
            netCtx.carrierKey,
            JSONObject().apply {
                put("ts", System.currentTimeMillis())
                put("items", arr)
            }
        )
        sp(ctx).edit().putString(KEY_CLEAN_IP_CACHE, root.toString()).apply()
    }

    @Synchronized
    fun loadFreshCachedCleanIps(ctx: Context, netCtx: NetworkContextKey): List<String> {
        val root = loadJson(ctx, KEY_CLEAN_IP_CACHE)
        val entry = root.optJSONObject(netCtx.carrierKey) ?: return emptyList()
        if (System.currentTimeMillis() - entry.optLong("ts", 0L) > CLEAN_IP_CACHE_TTL_MS) return emptyList()
        val arr = entry.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val ip = arr.optJSONObject(i)?.optString("ip").orEmpty().trim()
                if (ModernTransportPrefs.isValidIpv4(ip)) add(ip)
            }
        }
    }

    fun buildLearnedSummaryFa(ctx: Context, netCtx: NetworkContextKey, sigClass: SignatureClass): String {
        val root = loadJson(ctx, KEY_BANDIT)
        val now = System.currentTimeMillis()
        val ranked = StrategyArchetype.entries.mapNotNull { arch ->
            val arm = parseArm(root.optJSONObject("${netCtx.carrierSigKey(sigClass)}::${arch.id}"), now)
            if (arm.effectiveSamples < 0.4) null else arch to arm
        }.sortedByDescending { it.second.mean * 100.0 + it.second.emaQuality }
            .take(3)

        if (ranked.isEmpty()) return "حافظه برای ${netCtx.displayFa} (${sigClass.titleFa}) در حال شکل‌گیری است."
        return ranked.joinToString(" | ") { (arch, arm) ->
            "${arch.titleFa}: ${(arm.mean * 100).roundToInt()}% (کیفیت ${arm.emaQuality.roundToInt()})"
        }
    }

    @Synchronized
    fun reset(ctx: Context) {
        sp(ctx).edit().clear().apply()
    }

    private fun parseArm(obj: JSONObject?, nowMs: Long): BetaBanditArm {
        if (obj == null) return BetaBanditArm()
        val ts = obj.optLong("ts", 0L)
        val ageHours = if (ts > 0L) ((nowMs - ts).coerceAtLeast(0L)) / 3_600_000.0 else 0.0
        val decay = exp(-0.693 * (ageHours / HALF_LIFE_HOURS))
        val rawA = obj.optDouble("a", 1.0)
        val rawB = obj.optDouble("b", 1.0)
        return BetaBanditArm(
            alpha = 1.0 + max(0.0, rawA - 1.0) * decay,
            beta = 1.0 + max(0.0, rawB - 1.0) * decay,
            emaRttMs = obj.optDouble("rtt", 0.0),
            emaQuality = obj.optDouble("q", 50.0),
            consecutiveFailures = obj.optInt("cf", 0),
            lastUpdatedMs = ts
        )
    }

    private fun loadJson(ctx: Context, key: String): JSONObject {
        val raw = sp(ctx).getString(key, "{}").orEmpty()
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    // --- نمونه‌برداری دقیق Beta(a, b) از طریق Marsaglia-Tsang Gamma ---

    private fun sampleBeta(alpha: Double, beta: Double): Double {
        val x = sampleGamma(alpha.coerceAtLeast(0.05))
        val y = sampleGamma(beta.coerceAtLeast(0.05))
        val sum = x + y
        return if (sum > 0.0) (x / sum).coerceIn(0.0, 1.0) else 0.5
    }

    private fun sampleGamma(shape: Double): Double {
        if (shape < 1.0) {
            val u = Random.nextDouble().coerceAtLeast(1e-9)
            return sampleGamma(shape + 1.0) * u.pow(1.0 / shape)
        }
        val d = shape - 1.0 / 3.0
        val c = 1.0 / sqrt(9.0 * d)
        var guard = 0
        while (guard < 32) {
            guard++
            val z = nextGaussian()
            val v = (1.0 + c * z).pow(3.0)
            if (v <= 0.0) continue
            val u = Random.nextDouble().coerceAtLeast(1e-9)
            if (u < 1.0 - 0.0331 * z * z * z * z) return d * v
            if (ln(u) < 0.5 * z * z + d * (1.0 - v + ln(v))) return d * v
        }
        return shape
    }

    private fun nextGaussian(): Double {
        val u1 = Random.nextDouble().coerceIn(1e-9, 1.0)
        val u2 = Random.nextDouble()
        return sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * u2)
    }
}

// ---------------------------------------------------------------------------
// ۵. گارد ضد نوسان (Anti-Flapping Hysteresis) و Snapshot اتمیک Rollback
// ---------------------------------------------------------------------------

private object HysteresisGuard {
    private const val MIN_SWITCH_DWELL_MS = 90_000L // حداقل ۹۰ ثانیه پایداری قبل از تعویض غیرضروری
    private const val MIN_SCORE_MARGIN_TO_SWITCH = 10

    @Volatile
    private var lastSwitchTimeMs: Long = 0L

    @Volatile
    private var activeArchetype: StrategyArchetype? = null

    fun markApplied(archetype: StrategyArchetype) {
        if (activeArchetype != archetype) {
            lastSwitchTimeMs = System.currentTimeMillis()
            activeArchetype = archetype
        }
    }

    /**
     * اگر استراتژی فعلی هنوز سالم است و زمان کافی از تغییر قبلی نگذشته،
     * فقط در صورتی تغییر می‌دهد که استراتژی جدید حداقل +10 امتیاز بهتر باشد.
     */
    fun shouldHoldCurrent(
        currentEgressHealthy: Boolean,
        ranked: List<StrategyCandidateScore>
    ): StrategyCandidateScore? {
        val cur = activeArchetype ?: return null
        if (!currentEgressHealthy) return null
        val elapsed = System.currentTimeMillis() - lastSwitchTimeMs
        if (elapsed >= MIN_SWITCH_DWELL_MS) return null

        val top = ranked.firstOrNull() ?: return null
        if (top.archetype == cur) return null
        val curEntry = ranked.firstOrNull { it.archetype == cur } ?: return null
        return if (top.score - curEntry.score < MIN_SCORE_MARGIN_TO_SWITCH) curEntry else null
    }
}

private data class SettingsTransactionSnapshot(
    val profile: ResilienceProfile,
    val tcpConcurrent: Boolean,
    val sniffer: Boolean,
    val hardenedDns: Boolean,
    val autoGroups: Boolean,
    val transport: ModernTransportConfig,
    val advanced: AdvancedDisruptionConfig,
    val xrayPreset: FragmentPreset,
    val slipNet: SlipNetConfig,
    val aether: AetherConfig
) {
    companion object {
        fun capture(ctx: Context): SettingsTransactionSnapshot = SettingsTransactionSnapshot(
            profile = ResiliencePrefs.getProfile(ctx),
            tcpConcurrent = ResiliencePrefs.isTcpConcurrentEnabled(ctx),
            sniffer = ResiliencePrefs.isSnifferEnabled(ctx),
            hardenedDns = ResiliencePrefs.isHardenedDnsEnabled(ctx),
            autoGroups = ResiliencePrefs.isAutoGroupsEnabled(ctx),
            transport = ModernTransportPrefs.load(ctx),
            advanced = AdvancedDisruptionPrefs.load(ctx),
            xrayPreset = XrayFragmentPrefs.load(ctx).preset,
            slipNet = SlipNetPrefs.load(ctx),
            aether = AetherPrefs.load(ctx)
        )
    }

    fun restore(ctx: Context) {
        ResiliencePrefs.setProfile(ctx, profile)
        ResiliencePrefs.setTcpConcurrentEnabled(ctx, tcpConcurrent)
        ResiliencePrefs.setSnifferEnabled(ctx, sniffer)
        ResiliencePrefs.setHardenedDnsEnabled(ctx, hardenedDns)
        ResiliencePrefs.setAutoGroupsEnabled(ctx, autoGroups)
        ModernTransportPrefs.save(ctx, transport)
        AdvancedDisruptionPrefs.save(ctx, advanced)
        XrayFragmentPrefs.applyPreset(ctx, xrayPreset)
        SlipNetPrefs.save(ctx, slipNet)
        AetherPrefs.save(ctx, aether)
    }
}

// ---------------------------------------------------------------------------
// ۶. موتور هوشمند اصلی (AdaptiveStrategyEngine v3)
// ---------------------------------------------------------------------------

object AdaptiveStrategyEngine {

    @Volatile
    var lastAppliedArchetype: StrategyArchetype? = null
        private set

    @Volatile
    var lastNetworkContext: NetworkContextKey? = null
        private set

    @Volatile
    var lastSignatureClass: SignatureClass = SignatureClass.CLEAN
        private set

    @Volatile
    var lastReport: AdaptiveDecisionReport? = null
        private set

    /**
     * دریافت بازخورد پیوسته از Watchdog پس‌زمینه برای یادگیری آنلاین بدون مزاحمت برای کاربر.
     */
    fun notifyRuntimeHealthFeedback(
        context: Context,
        healthy: Boolean,
        rttMs: Int = -1
    ) {
        val arch = lastAppliedArchetype ?: return
        val appCtx = context.applicationContext
        val netCtx = lastNetworkContext ?: detectNetworkContext(appCtx)
        val quality = when {
            !healthy -> 0
            rttMs in 1..180 -> 96
            rttMs in 181..380 -> 84
            rttMs in 381..750 -> 68
            else -> 52
        }
        AdaptiveMemoryStore.recordOutcome(
            ctx = appCtx,
            netCtx = netCtx,
            sigClass = lastSignatureClass,
            archetype = arch,
            success = healthy,
            qualityScore = quality,
            rttMs = rttMs
        )
    }

    /**
     * تحلیل کامل جرم‌شناسی شبکه + پروفایل + حافظه بیزی و انتخاب بهترین استراتژی.
     */
    suspend fun analyzeAndSelectBest(
        context: Context,
        applyAutomatically: Boolean = true,
        scanCleanIpsIfNeeded: Boolean = true,
        respectHysteresis: Boolean = true,
        onStage: (String) -> Unit = {}
    ): AdaptiveDecisionReport = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val snapshot = runDeepForensics(appCtx, scanCleanIpsIfNeeded, onStage)

        onStage("امتیازدهی بیزی (فنی + پروفایل + حافظه ۴سطحی)...")
        val ranked = rankStrategies(appCtx, snapshot, stochasticExploration = false)

        val currentHealthy = snapshot.egressQuality?.let { it.reachable && it.qualityScore >= 65 } ?: false
        val chosen = if (respectHysteresis) {
            HysteresisGuard.shouldHoldCurrent(currentHealthy, ranked) ?: ranked.first()
        } else {
            ranked.first()
        }

        val decision = buildDecision(snapshot, chosen, ranked)
        lastReport = decision

        if (applyAutomatically && !snapshot.internetOffline && !snapshot.captivePortalDetected) {
            applyDecision(appCtx, decision)
        }

        VpnState.addLog("[AdaptiveEngine v3] ${decision.summaryFa}")
        decision
    }

    /**
     * چرخه بسته هوشمند و خوداصلاح‌گر (Closed-Loop Auto-Pilot):
     * پله ۰: بررسی آفلاین / Captive Portal
     * پله ۱: اگر اینترنت پایه سالم است ولی تونل خراب است، اول فقط نود را سوییچ می‌کند (بدون ری‌استارت تنظیمات)
     * پله ۲: آزمایش تا [maxAttempts] استراتژی برتر با Thompson Sampling، ارزیابی سرعت واقعی Payload (KB/s) و یادگیری بیزی
     * پله ۳: حفظ بهترین نتیجه یا Rollback کامل به وضعیت قبل در صورت نبود بهبود.
     */
    suspend fun runClosedLoopOptimization(
        context: Context,
        maxAttempts: Int = 3,
        settleDelayMs: Long = 2500L,
        minAcceptableQuality: Int = 64,
        onStage: (String) -> Unit = {},
        onApplyAndHotReload: suspend () -> Unit
    ): ClosedLoopReport = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val backup = SettingsTransactionSnapshot.capture(appCtx)
        val snapshot = runDeepForensics(appCtx, scanCleanIpsIfNeeded = true, onStage = onStage)
        val ranked = rankStrategies(appCtx, snapshot, stochasticExploration = true)
        val attempts = mutableListOf<ClosedLoopAttempt>()

        // پله ۰: گارد آفلاین / Captive Portal
        if (snapshot.internetOffline || snapshot.captivePortalDetected) {
            val diagDecision = buildDecision(snapshot, ranked.first(), ranked)
            lastReport = diagDecision
            val msg = if (snapshot.captivePortalDetected) {
                "وای‌فای نیازمند ورود در صفحه لاگین (Captive Portal) است؛ تنظیمات تغییر داده نشد."
            } else {
                "اتصال پایه به اینترنت برقرار نیست؛ لطفاً آنتن/وای‌فای را بررسی کنید."
            }
            return@withContext ClosedLoopReport(
                ok = false,
                finalDecision = diagDecision,
                attempts = attempts,
                rolledBack = false,
                fixedByNodeSwitchOnly = false,
                messageFa = msg
            )
        }

        val baselineScore = snapshot.egressQuality?.qualityScore ?: 0

        // پله ۱: اگر VPN متصل است و اینترنت پایه نسبتاً سالم است، قبل از تغییر استراتژی فقط نود سالم‌تر را امتحان کن
        if (VpnState.isConnected && baselineScore < minAcceptableQuality && snapshot.disruptionIndex < 55) {
            onStage("تست سریع سوییچ نود قبل از تغییر استراتژی...")
            val switched = runCatching { SmartNodeSelector.pickAndSwitchBest() }.getOrNull()
            if (switched != null && switched.ok) {
                delay(900L)
                val eq = measureRealEgressQuality(proxyPort = VpnState.MIXED_PORT)
                attempts.add(ClosedLoopAttempt("سوییچ سریع نود", lastAppliedArchetype, eq, switched.selectedName))
                if (eq.reachable && eq.qualityScore >= minAcceptableQuality) {
                    val keepDecision = buildDecision(snapshot, ranked.first(), ranked)
                    lastReport = keepDecision
                    val msg = "بدون تغییر تنظیمات و فقط با سوییچ روی «${switched.selectedName}» مشکل برطرف شد (کیفیت ${eq.qualityScore}/100 · ${eq.throughputKBps} KB/s)."
                    VpnState.addLog("[AdaptiveEngine v3] Node-only fix -> $msg")
                    return@withContext ClosedLoopReport(
                        ok = true,
                        finalDecision = keepDecision,
                        attempts = attempts,
                        rolledBack = false,
                        fixedByNodeSwitchOnly = true,
                        messageFa = msg
                    )
                }
            }
        }

        // پله ۲: اجرای استراتژی‌های برتر با ارزیابی واقعی و یادگیری بیزی
        val tryCount = maxAttempts.coerceIn(1, ranked.size)
        var bestDecision: AdaptiveDecisionReport? = null
        var bestScore = baselineScore

        for (idx in 0 until tryCount) {
            val candidate = ranked[idx]
            val decision = buildDecision(snapshot, candidate, ranked)

            onStage("آزمایش روش ${idx + 1}/$tryCount: ${candidate.archetype.titleFa}...")
            applyDecision(appCtx, decision)

            if (!VpnState.isConnected) {
                lastReport = decision
                return@withContext ClosedLoopReport(
                    ok = true,
                    finalDecision = decision,
                    attempts = attempts,
                    rolledBack = false,
                    fixedByNodeSwitchOnly = false,
                    messageFa = "بهترین روش (${candidate.archetype.titleFa}) با اطمینان ${candidate.confidencePct}% ذخیره شد و در اتصال بعدی اعمال می‌شود."
                )
            }

            onApplyAndHotReload()
            delay(settleDelayMs)

            onStage("سنجش واقعی انتقال داده و سرعت برای ${candidate.archetype.titleFa}...")
            var eq = measureRealEgressQuality(proxyPort = VpnState.MIXED_PORT)
            var switchedNode = ""

            if (!eq.reachable || eq.qualityScore < minAcceptableQuality) {
                val pick = runCatching { SmartNodeSelector.pickAndSwitchBest() }.getOrNull()
                if (pick != null && pick.ok) {
                    switchedNode = pick.selectedName
                    delay(850L)
                    eq = measureRealEgressQuality(proxyPort = VpnState.MIXED_PORT)
                }
            }

            AdaptiveMemoryStore.recordOutcome(
                ctx = appCtx,
                netCtx = snapshot.contextKey,
                sigClass = snapshot.primarySignatureClass,
                archetype = candidate.archetype,
                success = eq.reachable && eq.qualityScore >= 48,
                qualityScore = eq.qualityScore,
                rttMs = eq.ttfbMs
            )
            attempts.add(
                ClosedLoopAttempt(
                    stepLabel = "روش ${idx + 1}: ${candidate.archetype.titleFa}",
                    archetype = candidate.archetype,
                    egressQuality = eq,
                    nodeSwitchedTo = switchedNode
                )
            )

            if (eq.qualityScore > bestScore) {
                bestScore = eq.qualityScore
                bestDecision = decision
            }

            if (eq.reachable && eq.qualityScore >= minAcceptableQuality) {
                lastReport = decision
                val nodeNote = if (switchedNode.isNotBlank()) " · نود: $switchedNode" else ""
                val msg = "موفق در تلاش ${idx + 1}: «${candidate.archetype.titleFa}» | کیفیت ${eq.qualityScore}/100 · TTFB ${eq.ttfbMs}ms · ${eq.throughputKBps} KB/s$nodeNote"
                VpnState.addLog("[AdaptiveEngine v3] ClosedLoop WIN -> $msg")
                return@withContext ClosedLoopReport(
                    ok = true,
                    finalDecision = decision,
                    attempts = attempts,
                    rolledBack = false,
                    fixedByNodeSwitchOnly = false,
                    messageFa = msg
                )
            }
        }

        // پله ۳: انتخاب بهترین تلاش واقعی یا Rollback کامل به وضعیت اولیه
        if (bestDecision != null && bestScore > baselineScore && bestScore >= 38) {
            applyDecision(appCtx, bestDecision)
            if (VpnState.isConnected) onApplyAndHotReload()
            lastReport = bestDecision
            return@withContext ClosedLoopReport(
                ok = true,
                finalDecision = bestDecision,
                attempts = attempts,
                rolledBack = false,
                fixedByNodeSwitchOnly = false,
                messageFa = "بهترین گزینه بهبودیافته انتخاب شد: «${bestDecision.winner.archetype.titleFa}» (کیفیت $bestScore/100 در برابر پایه $baselineScore/100)."
            )
        } else {
            backup.restore(appCtx)
            if (VpnState.isConnected) onApplyAndHotReload()
            val fallback = buildDecision(snapshot, ranked.first(), ranked)
            lastReport = fallback
            VpnState.addLog("[AdaptiveEngine v3] Rolled back to baseline (baseline=$baselineScore, best=$bestScore)")
            return@withContext ClosedLoopReport(
                ok = false,
                finalDecision = fallback,
                attempts = attempts,
                rolledBack = true,
                fixedByNodeSwitchOnly = false,
                messageFa = "هیچ روش جدیدی بهتر از حالت قبلی نبود؛ تنظیمات قبلی با امنیت کامل بازیابی شد (Rollback)."
            )
        }
    }

    /**
     * خروجی متنی خلاصه برای نمایش در لاگ یا مرکز ضد اختلال
     */
    fun exportDiagnosticsReportFa(context: Context): String {
        val rep = lastReport ?: return "هنوز آنالیز هوشمندی اجرا نشده است."
        val s = rep.snapshot
        return buildString {
            appendLine("شبکه: ${s.contextKey.displayFa}")
            appendLine("شاخص اختلال: ${s.disruptionIndex}/100 (${s.primarySignatureClass.titleFa}) · اطمینان DPI: ${s.dpiConfidence}%")
            appendLine("TCP p50/p95: ${s.avgTcpRttMs}/${s.p95TcpRttMs}ms · Jitter: ${s.jitterMs}ms · Loss TLS: ${s.tlsLossPercent}%")
            appendLine("UDP: 53=${yn(s.udp53Reachable)}, 443=${yn(s.udp443Reachable)}, High=${yn(s.udpHighPortReachable)} | DNS Poison=${yn(s.dnsPoisoned)} | DoH=${yn(s.dohDirectReachable)}")
            appendLine("پروفایل: ${s.profileCaps.totalNodes} نود (WS=${s.profileCaps.wsOrCdnCount}, Reality=${s.profileCaps.realityOrVisionCount}, QUIC=${s.profileCaps.quicCount})")
            appendLine("منتخب: ${rep.winner.archetype.titleFa} (${rep.winner.score}/100 · اطمینان ${rep.winner.confidencePct}%)")
            appendLine("حافظه اپراتور: ${AdaptiveMemoryStore.buildLearnedSummaryFa(context, s.contextKey, s.primarySignatureClass)}")
        }.trim()
    }

    private fun yn(v: Boolean): String = if (v) "✓" else "✕"

    // -------------------------------------------------------------------------
    // ۷. لایه جرم‌شناسی عمیق چندبرداره (Deep Forensics Prober)
    // -------------------------------------------------------------------------

    private suspend fun runDeepForensics(
        appCtx: Context,
        scanCleanIpsIfNeeded: Boolean,
        onStage: (String) -> Unit
    ): NetworkProbeSnapshot = coroutineScope {
        onStage("تشخیص اپراتور، شبکه فیزیکی و آنالیز پروفایل...")
        val physicalNet = getPhysicalNetwork(appCtx)
        val netCtx = detectNetworkContext(appCtx)
        lastNetworkContext = netCtx

        val profileCaps = ProfileCapabilityInspector.inspectActiveProfile(appCtx)
        val liveTelemetry = ProfileCapabilityInspector.readLiveCoreTelemetry()

        // گارد آفلاین و Captive Portal
        if (netCtx.networkType == DetectedNetworkType.OFFLINE) {
            return@coroutineScope buildOfflineSnapshot(netCtx, profileCaps, liveTelemetry, captive = false)
        }
        val captivePortal = async(Dispatchers.IO) { detectCaptivePortal(physicalNet) }

        onStage("اجرای جرم‌شناسی TCP Burst / DPI-RST / SNI Matrix / DNS-DoH / UDP...")
        val targets = listOf(
            "www.cloudflare.com" to 443,
            "www.gstatic.com" to 443,
            "github.com" to 443,
            "1.1.1.1" to 443
        )

        val pairDeferreds = targets.map { (h, p) ->
            async(Dispatchers.IO) { probeTcpTlsForensic(physicalNet, h, p, timeoutMs = 2200) }
        }
        val burstDeferred = async(Dispatchers.IO) { probeTcpMicroBurst(physicalNet, "1.1.1.1", 443) }
        val sniMatrixDeferred = async(Dispatchers.IO) { probeMultiSniMatrix(physicalNet) }
        val dnsIntegrityDeferred = async(Dispatchers.IO) { probeDnsIntegrityVsDoh() }
        val udp53Deferred = async(Dispatchers.IO) { probeUdp53Reachable() }
        val udp443Deferred = async(Dispatchers.IO) { probeUdpQuicPortReachable("1.1.1.1", 443) }
        val udpHighDeferred = async(Dispatchers.IO) { probeUdpQuicPortReachable("162.159.192.1", 2408) }

        val slipCfg = SlipNetPrefs.load(appCtx)
        val aetherCfg = AetherPrefs.load(appCtx)
        val slipAliveDef = async(Dispatchers.IO) { isLocalPortListening(slipCfg.bridgeHost, slipCfg.bridgePort, 280) }
        val aetherAliveDef = async(Dispatchers.IO) { isLocalPortListening(aetherCfg.bridgeHost, aetherCfg.bridgePort, 280) }

        val isCaptive = captivePortal.await()
        if (isCaptive) {
            return@coroutineScope buildOfflineSnapshot(netCtx, profileCaps, liveTelemetry, captive = true)
        }

        val pairs = pairDeferreds.awaitAll()
        val burstSamples = burstDeferred.await()
        val sniMatrix = sniMatrixDeferred.await()
        val dnsIntegrity = dnsIntegrityDeferred.await()
        val udp53Ok = udp53Deferred.await()
        val udp443Ok = udp443Deferred.await()
        val udpHighOk = udpHighDeferred.await()
        val slipAlive = slipAliveDef.await()
        val aetherAlive = aetherAliveDef.await()

        val tcpRtts = (pairs.mapNotNull { it.tcpRttMs.takeIf { v -> v > 0 } } + burstSamples).sorted()
        val tlsRtts = pairs.mapNotNull { it.tlsRttMs.takeIf { v -> v > 0 } }.sorted()
        val fastRstCount = pairs.count { it.phase == ProbeFailurePhase.TLS_FAST_RST } + sniMatrix.fastRstCount

        val tcpLoss = (((pairs.size - pairs.count { it.tcpRttMs > 0 }).toFloat() / pairs.size) * 100f).roundToInt()
        val tlsLoss = (((pairs.size - tlsRtts.size).toFloat() / pairs.size) * 100f).roundToInt()
        val avgTcp = if (tcpRtts.isNotEmpty()) tcpRtts[tcpRtts.size / 2] else -1 // median (p50)
        val p95Tcp = if (tcpRtts.isNotEmpty()) tcpRtts[((tcpRtts.size - 1) * 0.95).roundToInt()] else -1
        val avgTls = if (tlsRtts.isNotEmpty()) tlsRtts.average().roundToInt() else -1
        val jitter = computeJitter(if (burstSamples.size >= 2) burstSamples else tcpRtts)

        val internetOffline = tcpLoss == 100 && !udp53Ok && !dnsIntegrity.dohReachable
        if (internetOffline) {
            return@coroutineScope buildOfflineSnapshot(netCtx, profileCaps, liveTelemetry, captive = false)
        }

        // محاسبه ضریب اطمینان DPI (0..100)
        val dpiConfidence = computeDpiConfidence(
            fastRstCount = fastRstCount,
            sniMatrix = sniMatrix,
            tcpLoss = tcpLoss,
            tlsLoss = tlsLoss
        )

        val vpnConnected = VpnState.isConnected
        val egressQuality = if (vpnConnected) {
            onStage("تست کیفیت انتقال داده و سرعت واقعی از تونل...")
            measureRealEgressQuality(proxyPort = VpnState.MIXED_PORT)
        } else null

        val xrayReady = XrayFragmentEngine.isBinaryAvailable(appCtx)

        // اسکن/کش هوشمند Clean IP فقط وقتی پروفایل نود WS/CDN دارد یا پروفایل خالی است
        val cdnRelevant = profileCaps.totalNodes == 0 || profileCaps.hasWsOrCdnNodes
        val needsCleanIps = scanCleanIpsIfNeeded && cdnRelevant && (
            dpiConfidence >= 35 ||
                tlsLoss >= 25 ||
                avgTls > 360 ||
                netCtx.networkType == DetectedNetworkType.CELLULAR ||
                (egressQuality != null && (!egressQuality.reachable || egressQuality.qualityScore < 62))
            )

        var cleanIps: List<CleanIpScanResult> = emptyList()
        var fromCache = false
        if (needsCleanIps) {
            val cached = AdaptiveMemoryStore.loadFreshCachedCleanIps(appCtx, netCtx)
            if (cached.isNotEmpty()) {
                onStage("راستی‌آزمایی سریع IPهای کش‌شده ${netCtx.operatorTag}...")
                val verified = CleanIpScanner.scan(
                    candidates = cached,
                    timeoutMs = 1450,
                    concurrency = 8,
                    maxResults = 6,
                    verifyHttp = true
                )
                if (verified.count { it.httpOk } >= 2 && verified.first().rttMs < 550) {
                    cleanIps = verified
                    fromCache = true
                }
            }
            if (cleanIps.isEmpty()) {
                onStage("اسکن زنده IP تمیز Cloudflare (تایید TLS + HTTP)...")
                cleanIps = CleanIpScanner.scan(
                    candidates = CleanIpScanner.generateCandidateIps(36),
                    timeoutMs = 1850,
                    concurrency = 12,
                    maxResults = 8,
                    verifyHttp = true
                )
                if (cleanIps.any { it.httpOk }) {
                    AdaptiveMemoryStore.saveCleanIpCache(appCtx, netCtx, cleanIps)
                }
            }
        }

        val signatures = classifySignatures(
            dnsIntegrity = dnsIntegrity,
            fastRstCount = fastRstCount,
            dpiConfidence = dpiConfidence,
            udp53Ok = udp53Ok,
            udp443Ok = udp443Ok,
            udpHighOk = udpHighOk,
            tcpLoss = tcpLoss,
            tlsLoss = tlsLoss,
            jitter = jitter,
            avgTls = avgTls,
            egress = egressQuality
        )

        val disruptionIndex = computeDisruptionIndex(signatures, dpiConfidence, tlsLoss, jitter, avgTls, egressQuality)
        val primaryClass = resolvePrimarySignatureClass(signatures, disruptionIndex)
        lastSignatureClass = primaryClass

        NetworkProbeSnapshot(
            contextKey = netCtx,
            profileCaps = profileCaps,
            liveTelemetry = liveTelemetry,
            internetOffline = false,
            captivePortalDetected = false,
            avgTcpRttMs = avgTcp,
            p95TcpRttMs = p95Tcp,
            avgTlsRttMs = avgTls,
            jitterMs = jitter,
            tcpLossPercent = tcpLoss,
            tlsLossPercent = tlsLoss,
            fastRstCount = fastRstCount,
            dpiConfidence = dpiConfidence,
            dnsPoisoned = dnsIntegrity.poisoned,
            dnsSubnetMismatch = dnsIntegrity.subnetMismatch,
            dohDirectReachable = dnsIntegrity.dohReachable,
            udp53Reachable = udp53Ok,
            udp443Reachable = udp443Ok,
            udpHighPortReachable = udpHighOk,
            vpnConnected = vpnConnected,
            egressQuality = egressQuality,
            xrayBinaryReady = xrayReady,
            slipNetBridgeAlive = slipAlive,
            aetherBridgeAlive = aetherAlive,
            foundCleanIps = cleanIps,
            cleanIpsFromCache = fromCache,
            disruptionIndex = disruptionIndex,
            primarySignatureClass = primaryClass,
            signatures = signatures
        )
    }

    private fun buildOfflineSnapshot(
        netCtx: NetworkContextKey,
        caps: ProfileCapabilities,
        tele: LiveCoreTelemetry,
        captive: Boolean
    ): NetworkProbeSnapshot {
        val sig = if (captive) DisruptionSignature.CAPTIVE_PORTAL else DisruptionSignature.OFFLINE_NO_ROUTE
        lastSignatureClass = SignatureClass.OFFLINE_OR_PORTAL
        return NetworkProbeSnapshot(
            contextKey = netCtx,
            profileCaps = caps,
            liveTelemetry = tele,
            internetOffline = !captive,
            captivePortalDetected = captive,
            avgTcpRttMs = -1,
            p95TcpRttMs = -1,
            avgTlsRttMs = -1,
            jitterMs = 0,
            tcpLossPercent = 100,
            tlsLossPercent = 100,
            fastRstCount = 0,
            dpiConfidence = 0,
            dnsPoisoned = false,
            dnsSubnetMismatch = false,
            dohDirectReachable = false,
            udp53Reachable = false,
            udp443Reachable = false,
            udpHighPortReachable = false,
            vpnConnected = VpnState.isConnected,
            egressQuality = null,
            xrayBinaryReady = false,
            slipNetBridgeAlive = false,
            aetherBridgeAlive = false,
            foundCleanIps = emptyList(),
            cleanIpsFromCache = false,
            disruptionIndex = 100,
            primarySignatureClass = SignatureClass.OFFLINE_OR_PORTAL,
            signatures = listOf(sig)
        )
    }

    private fun computeDpiConfidence(
        fastRstCount: Int,
        sniMatrix: SniMatrixResult,
        tcpLoss: Int,
        tlsLoss: Int
    ): Int {
        var c = 0
        if (fastRstCount >= 2) c += 55 else if (fastRstCount == 1) c += 35
        if (sniMatrix.benignOk && !sniMatrix.filteredOk) c += 40
        if (sniMatrix.benignOk && !sniMatrix.midTierOk) c += 20
        if (tlsLoss > tcpLoss && tlsLoss >= 25) c += ((tlsLoss - tcpLoss) / 2)
        return c.coerceIn(0, 100)
    }

    private fun classifySignatures(
        dnsIntegrity: DnsIntegrityResult,
        fastRstCount: Int,
        dpiConfidence: Int,
        udp53Ok: Boolean,
        udp443Ok: Boolean,
        udpHighOk: Boolean,
        tcpLoss: Int,
        tlsLoss: Int,
        jitter: Int,
        avgTls: Int,
        egress: EgressQualityReport?
    ): List<DisruptionSignature> {
        val list = mutableListOf<DisruptionSignature>()
        if (dnsIntegrity.poisoned || dnsIntegrity.subnetMismatch) list.add(DisruptionSignature.DNS_POISONING)
        if (!dnsIntegrity.dohReachable) list.add(DisruptionSignature.DOH_BLOCKED)
        if (fastRstCount >= 1) list.add(DisruptionSignature.ACTIVE_DPI_RST)
        if (dpiConfidence >= 45) list.add(DisruptionSignature.SNI_BLACKHOLE)

        if (!udp53Ok && !udp443Ok && !udpHighOk) {
            list.add(DisruptionSignature.UDP_ALL_BLOCKED)
        } else if (!udp443Ok) {
            list.add(DisruptionSignature.UDP_443_THROTTLED)
            if (udpHighOk) list.add(DisruptionSignature.UDP_HIGH_PORT_OPEN)
        }

        if (tcpLoss >= 45 || tlsLoss >= 50 || jitter >= 120) list.add(DisruptionSignature.HIGH_PACKET_LOSS)
        if (egress != null && egress.reachable && (egress.payloadBytes == 0 || egress.throughputKBps in 1..4)) {
            list.add(DisruptionSignature.MTU_OR_STREAM_STALL)
        }
        if (egress != null && !egress.reachable && tlsLoss <= 25 && dpiConfidence < 35) {
            list.add(DisruptionSignature.NODE_SPECIFIC_FAULT)
        }
        if ((tlsLoss >= 75 && !udp443Ok) || (avgTls < 0 && tcpLoss >= 75) || (egress != null && !egress.reachable && dpiConfidence >= 65)) {
            list.add(DisruptionSignature.SEVERE_BLACKOUT)
        }
        if (list.isEmpty()) list.add(DisruptionSignature.CLEAN)
        return list
    }

    private fun computeDisruptionIndex(
        sigs: List<DisruptionSignature>,
        dpiConfidence: Int,
        tlsLoss: Int,
        jitter: Int,
        avgTls: Int,
        egress: EgressQualityReport?
    ): Int {
        if (sigs.size == 1 && sigs.first() == DisruptionSignature.CLEAN) {
            return ((avgTls.coerceAtLeast(0) / 28) + (jitter / 14)).coerceIn(0, 18)
        }
        val sigSum = sigs.sumOf { it.severityWeight }
        val dpiTerm = (dpiConfidence * 0.25).roundToInt()
        val lossTerm = (tlsLoss * 0.30).roundToInt()
        val egressPenalty = if (egress != null && !egress.reachable) 18 else 0
        return (sigSum * 0.72 + dpiTerm + lossTerm + egressPenalty).roundToInt().coerceIn(15, 100)
    }

    private fun resolvePrimarySignatureClass(
        sigs: List<DisruptionSignature>,
        index: Int
    ): SignatureClass = when {
        DisruptionSignature.OFFLINE_NO_ROUTE in sigs || DisruptionSignature.CAPTIVE_PORTAL in sigs -> SignatureClass.OFFLINE_OR_PORTAL
        DisruptionSignature.SEVERE_BLACKOUT in sigs || index >= 76 -> SignatureClass.BLACKOUT
        DisruptionSignature.ACTIVE_DPI_RST in sigs || DisruptionSignature.SNI_BLACKHOLE in sigs -> SignatureClass.DPI
        DisruptionSignature.MTU_OR_STREAM_STALL in sigs || DisruptionSignature.HIGH_PACKET_LOSS in sigs -> SignatureClass.MTU_LOSS
        DisruptionSignature.UDP_ALL_BLOCKED in sigs || DisruptionSignature.UDP_443_THROTTLED in sigs -> SignatureClass.UDP_RESTRICTED
        DisruptionSignature.DNS_POISONING in sigs -> SignatureClass.DNS
        else -> SignatureClass.CLEAN
    }

    // -------------------------------------------------------------------------
    // ۸. موتور امتیازدهی چندبعدی با Thompson Sampling و تناسب پروفایل
    // -------------------------------------------------------------------------

    private fun rankStrategies(
        ctx: Context,
        s: NetworkProbeSnapshot,
        stochasticExploration: Boolean
    ): List<StrategyCandidateScore> {
        val hasVerifiedCleanIp = s.foundCleanIps.any { it.httpOk }
        val isSevere = s.disruptionIndex >= 68 || s.primarySignatureClass == SignatureClass.BLACKOUT
        val isModerate = s.disruptionIndex in 30..67
        val isClean = s.disruptionIndex < 25
        val isPeak = s.contextKey.timeBucket == TimeOfDayBucket.PEAK_EVENING
        val isMtuStall = DisruptionSignature.MTU_OR_STREAM_STALL in s.signatures
        val caps = s.profileCaps

        val exploreScale = when {
            isSevere -> 1.35
            isModerate -> 1.0
            else -> 0.45
        }

        fun makeScore(
            arch: StrategyArchetype,
            tech: Int,
            profileFit: Int,
            reason: String
        ): StrategyCandidateScore {
            val eval = AdaptiveMemoryStore.evaluateBandit(
                ctx = ctx,
                netCtx = s.contextKey,
                sigClass = s.primarySignatureClass,
                archetype = arch,
                stochasticExploration = stochasticExploration,
                explorationScale = exploreScale
            )
            val total = (tech + profileFit + eval.exploitAdjustment + eval.thompsonBonus).coerceIn(1, 100)
            val parts = buildList {
                add(reason)
                if (profileFit != 0) add("پروفایل ${if (profileFit > 0) "+$profileFit" else "$profileFit"}")
                if (eval.exploitAdjustment != 0) add("بیزی ${if (eval.exploitAdjustment > 0) "+${eval.exploitAdjustment}" else "${eval.exploitAdjustment}"}")
                if (eval.thompsonBonus > 0) add("اکتشاف +${eval.thompsonBonus}")
            }
            return StrategyCandidateScore(
                archetype = arch,
                score = total,
                technicalScore = tech,
                profileFitBonus = profileFit,
                bayesianMeanPct = eval.bayesianMeanPct,
                banditAdjustment = eval.exploitAdjustment,
                thompsonSampleBonus = eval.thompsonBonus,
                confidencePct = eval.confidencePct,
                reasonFa = parts.joinToString(" · ")
            )
        }

        val list = mutableListOf<StrategyCandidateScore>()

        // ۱) Clean IP + WS 0-RTT
        val cleanTech = when {
            hasVerifiedCleanIp && (isSevere || s.dpiConfidence >= 50) -> 88
            hasVerifiedCleanIp && (isModerate || isPeak) -> 83
            hasVerifiedCleanIp -> 74
            s.foundCleanIps.isNotEmpty() -> 54
            else -> 16
        }
        val cleanFit = when {
            caps.hasWsOrCdnNodes -> (6 + (caps.wsRatio * 8).roundToInt())
            caps.totalNodes > 0 -> -30
            else -> 0
        }
        val srcNote = if (s.cleanIpsFromCache) "کش اپراتور" else "اسکن زنده"
        list.add(
            makeScore(
                StrategyArchetype.CLEAN_IP_WS_0RTT,
                cleanTech,
                cleanFit,
                if (hasVerifiedCleanIp) "IP تمیز HTTP+TLS ($srcNote: ${s.foundCleanIps.first().ip} · ${s.foundCleanIps.first().rttMs}ms)"
                else "IP تمیز تاییدشده موجود نیست"
            )
        )

        // ۲) Xray TLS Fragmentation
        if (s.xrayBinaryReady) {
            val fragTech = when {
                s.dpiConfidence >= 70 -> 93
                s.dpiConfidence >= 45 -> 88
                isSevere -> 81
                isModerate -> 68
                else -> 32
            }
            val fragFit = if (caps.hasWsOrCdnNodes || caps.hasGrpcOrHttpUpgrade) 6 else 0
            list.add(
                makeScore(
                    StrategyArchetype.XRAY_TLS_FRAGMENT,
                    fragTech,
                    fragFit,
                    "اطمینان DPI برابر ${s.dpiConfidence}% و باینری libxray.so آماده تکه‌تکه‌سازی است"
                )
            )
        }

        // ۳) Reality / Vision Stealth
        if (caps.hasRealityOrVisionNodes) {
            val realTech = when {
                s.dpiConfidence >= 55 && !isMtuStall -> 87
                isSevere -> 81
                isModerate -> 78
                else -> 73
            }
            val realFit = (8 + (caps.realityRatio * 7).roundToInt())
            list.add(
                makeScore(
                    StrategyArchetype.REALITY_STEALTH,
                    realTech,
                    realFit,
                    "پروفایل دارای ${caps.realityOrVisionCount} نود Reality/Vision است (بهینه‌سازی بدون تداخل Smux)"
                )
            )
        }

        // ۴) حالت بقا ضد DPI (Smux + Padding + MTU 1280)
        val smuxTech = when {
            isMtuStall -> 91
            isSevere -> 87
            s.dpiConfidence >= 50 -> 82
            !s.udp443Reachable && s.contextKey.networkType == DetectedNetworkType.CELLULAR -> 77
            isModerate -> 67
            else -> 30
        }
        val smuxFit = when {
            caps.hasSmuxCompatibleNodes -> 6
            caps.totalNodes > 0 -> -22
            else -> 0
        }
        list.add(
            makeScore(
                StrategyArchetype.ANTI_DPI_SMUX_SURVIVAL,
                smuxTech,
                smuxFit,
                if (isMtuStall) "گیرکردن انتقال داده شناسایی شد (MTU 1280 + Smux Padding)"
                else "حداکثر تاب‌آوری برای اختلال شدید و شبکه‌های همراه"
            )
        )

        // ۵) شتاب‌دهی QUIC / Hysteria2 / TUIC
        if (caps.hasQuicNodes || caps.totalNodes == 0) {
            val udpGoodForQuic = s.udp443Reachable || (s.udpHighPortReachable && caps.non443PortCount > 0)
            val quicTech = when {
                s.udp443Reachable && isClean -> 87
                udpGoodForQuic && isModerate -> 79
                !udpGoodForQuic -> 14
                else -> 60
            }
            val quicFit = when {
                caps.hasQuicNodes && udpGoodForQuic -> (7 + (caps.quicRatio * 6).roundToInt())
                !udpGoodForQuic -> -18
                else -> 0
            }
            list.add(
                makeScore(
                    StrategyArchetype.QUIC_HIGH_SPEED,
                    quicTech,
                    quicFit,
                    when {
                        s.udp443Reachable -> "UDP:443 باز است؛ عالی برای Hysteria2/TUIC"
                        s.udpHighPortReachable -> "UDP:443 محدود ولی پورت‌های غیرمتعارف UDP باز هستند"
                        else -> "مسیر UDP مسدود است"
                    }
                )
            )
        }

        // ۶) ضد مسمومیت DNS + Sniffer
        val dnsTech = when {
            (s.dnsPoisoned || s.dnsSubnetMismatch) && !isSevere -> 86
            (s.dnsPoisoned || s.dnsSubnetMismatch) -> 74
            isModerate -> 64
            else -> 58
        }
        list.add(
            makeScore(
                StrategyArchetype.DNS_HARDENED_SNIFFER,
                dnsTech,
                0,
                if (s.dnsPoisoned || s.dnsSubnetMismatch) "مسمومیت یا ناهماهنگی DNS با DoH کشف شد"
                else "محافظت پایه DNS بدون سربار اضافی"
            )
        )

        // ۷) متعادل و پرسرعت
        val balTech = when {
            isClean && s.avgTlsRttMs in 1..220 && s.jitterMs < 50 -> 90
            isClean -> 79
            else -> 22
        }
        list.add(
            makeScore(
                StrategyArchetype.BALANCED_FAST,
                balTech,
                0,
                if (isClean) "شبکه سالم (شاخص اختلال ${s.disruptionIndex}/100)"
                else "در شرایط اختلال فعلی روش‌های مقاوم‌تر ترجیح دارند"
            )
        )

        // ۸) پل‌های محلی زنده Aether و SlipNet
        if (s.aetherBridgeAlive) {
            val aTech = if (isSevere || s.dpiConfidence >= 60) 94 else 79
            list.add(makeScore(StrategyArchetype.AETHER_LOCAL_BRIDGE, aTech, 5, "پل محلی Aether روی گوشی فعال است"))
        }
        if (s.slipNetBridgeAlive) {
            val sTech = if (s.primarySignatureClass == SignatureClass.BLACKOUT) 93 else 73
            list.add(makeScore(StrategyArchetype.SLIPNET_LOCAL_BRIDGE, sTech, 5, "پل محلی SlipNet روی گوشی فعال است"))
        }

        return list.sortedByDescending { it.score }
    }

    // -------------------------------------------------------------------------
    // ۹. سنتز پویا و ریزدانه پارامترها و اعمال تصمیم
    // -------------------------------------------------------------------------

    private fun buildDecision(
        s: NetworkProbeSnapshot,
        winner: StrategyCandidateScore,
        ranked: List<StrategyCandidateScore>
    ): AdaptiveDecisionReport {
        val isSevere = s.disruptionIndex >= 64 || s.primarySignatureClass == SignatureClass.BLACKOUT
        val isHighLoss = DisruptionSignature.HIGH_PACKET_LOSS in s.signatures || s.jitterMs >= 110
        val isCellular = s.contextKey.networkType == DetectedNetworkType.CELLULAR
        val disableTfo = isCellular || !s.udp443Reachable || isSevere || s.dpiConfidence >= 40
        val quicTuning = s.udp443Reachable || s.udpHighPortReachable

        val profile: ResilienceProfile
        val strategy: TransportStrategy
        var enableSmux = false
        var smuxProto = if (isHighLoss) "yamux" else "h2mux"
        // در شبکه همراه با پکت‌لاس بالا، تعداد کانکشن کمتر از اشباع و ریست جلوگیری می‌کند
        var smuxMaxConn = if (isHighLoss || isCellular) 2 else 4
        var enableXray = false
        var fragPreset: FragmentPreset? = null
        var cleanIps = emptyList<String>()

        when (winner.archetype) {
            StrategyArchetype.CLEAN_IP_WS_0RTT -> {
                profile = resolveResilienceProfile(preferExtreme = isSevere)
                strategy = TransportStrategy.CLEAN_IP_WS_0RTT
                enableSmux = isSevere && s.profileCaps.hasSmuxCompatibleNodes
                cleanIps = s.foundCleanIps.map { it.ip }
            }
            StrategyArchetype.XRAY_TLS_FRAGMENT -> {
                profile = ResilienceProfile.EXTREME_BLACKOUT
                strategy = TransportStrategy.ANTI_DPI_RANDOMIZED
                enableSmux = false
                enableXray = s.xrayBinaryReady
                fragPreset = resolveFragmentPreset(aggressive = s.fastRstCount >= 1 || s.dpiConfidence >= 65)
            }
            StrategyArchetype.REALITY_STEALTH -> {
                profile = resolveResilienceProfile(preferExtreme = isSevere)
                strategy = TransportStrategy.ANTI_DPI_RANDOMIZED
                enableSmux = false
            }
            StrategyArchetype.ANTI_DPI_SMUX_SURVIVAL -> {
                profile = ResilienceProfile.EXTREME_BLACKOUT
                strategy = TransportStrategy.ANTI_DPI_RANDOMIZED
                enableSmux = true
                smuxProto = if (isHighLoss) "yamux" else "h2mux"
                smuxMaxConn = if (isHighLoss) 2 else 3
            }
            StrategyArchetype.QUIC_HIGH_SPEED -> {
                profile = resolveResilienceProfile(preferExtreme = false)
                strategy = resolveTransportStrategy("QUIC", "AUTO", "BALANCED", "DEFAULT")
                enableSmux = false
            }
            StrategyArchetype.DNS_HARDENED_SNIFFER -> {
                profile = resolveResilienceProfile(preferExtreme = false)
                strategy = resolveTransportStrategy("AUTO", "OPTIMAL", "BALANCED", "DEFAULT")
            }
            StrategyArchetype.AETHER_LOCAL_BRIDGE,
            StrategyArchetype.SLIPNET_LOCAL_BRIDGE -> {
                profile = ResilienceProfile.EXTREME_BLACKOUT
                strategy = resolveTransportStrategy("AUTO", "DEFAULT")
            }
            StrategyArchetype.BALANCED_FAST -> {
                profile = resolveResilienceProfile(preferExtreme = false)
                strategy = resolveTransportStrategy("DEFAULT", "STANDARD", "OFF", "BALANCED")
            }
        }

        val trace = buildList {
            add("محیط: ${s.contextKey.displayFa} | کلاس اختلال: ${s.primarySignatureClass.titleFa} (${s.disruptionIndex}/100)")
            add("جرم‌شناسی: DPI=${s.dpiConfidence}% · RST=${s.fastRstCount} · Loss TLS=${s.tlsLossPercent}% · Jitter=${s.jitterMs}ms")
            add("مسیرها: UDP53=${yn(s.udp53Reachable)} · UDP443=${yn(s.udp443Reachable)} · HighUDP=${yn(s.udpHighPortReachable)} · DoH=${yn(s.dohDirectReachable)}")
            if (s.profileCaps.totalNodes > 0) {
                add("تطبیق پروفایل: ${s.profileCaps.totalNodes} نود (WS=${s.profileCaps.wsOrCdnCount}, Reality=${s.profileCaps.realityOrVisionCount}, QUIC=${s.profileCaps.quicCount})")
            }
            add("تصمیم نهایی: ${winner.archetype.titleFa} (امتیاز ${winner.score}/100 · نرخ موفقیت بیزی ${winner.bayesianMeanPct}% · اطمینان ${winner.confidencePct}%)")
        }

        val sigText = s.signatures.take(3).joinToString(" + ") { it.titleFa }
        val summary = "${s.contextKey.displayFa} | اختلال ${s.disruptionIndex}/100 ($sigText) → ${winner.archetype.titleFa} (${winner.score}/100)"

        return AdaptiveDecisionReport(
            snapshot = s,
            winner = winner,
            selectedProfile = profile,
            selectedStrategy = strategy,
            enableSmux = enableSmux,
            smuxProtocol = smuxProto,
            smuxMaxConnections = smuxMaxConn,
            disableTfo = disableTfo,
            enableXrayFragment = enableXray,
            recommendedFragmentPreset = fragPreset,
            enableQuicTuning = quicTuning,
            cleanIpsApplied = cleanIps,
            rankedCandidates = ranked,
            decisionTraceFa = trace,
            summaryFa = summary,
            needsHotReload = s.vpnConnected
        )
    }

    private fun applyDecision(context: Context, decision: AdaptiveDecisionReport) {
        val arch = decision.winner.archetype
        lastAppliedArchetype = arch
        lastNetworkContext = decision.snapshot.contextKey
        lastSignatureClass = decision.snapshot.primarySignatureClass
        HysteresisGuard.markApplied(arch)

        ResiliencePrefs.setProfile(context, decision.selectedProfile)
        ResiliencePrefs.setHardenedDnsEnabled(context, true)
        ResiliencePrefs.setSnifferEnabled(context, true)
        ResiliencePrefs.setAutoGroupsEnabled(context, true)
        ResiliencePrefs.setTcpConcurrentEnabled(
            context,
            decision.selectedProfile != ResilienceProfile.EXTREME_BLACKOUT
        )

        val currentTransport = ModernTransportPrefs.load(context)
        ModernTransportPrefs.save(
            context,
            currentTransport.copy(
                strategy = decision.selectedStrategy,
                cleanIps = if (decision.cleanIpsApplied.isNotEmpty()) decision.cleanIpsApplied else currentTransport.cleanIps,
                activeCleanIpIndex = 0,
                enableQuicTuning = decision.enableQuicTuning,
                enableProxyServerDnsPinning = true
            )
        )

        val currentAdv = AdvancedDisruptionPrefs.load(context)
        AdvancedDisruptionPrefs.save(
            context,
            currentAdv.copy(
                smuxEnabled = decision.enableSmux,
                smuxProtocol = decision.smuxProtocol,
                smuxPadding = decision.enableSmux,
                smuxMaxConnections = decision.smuxMaxConnections,
                disableTfoForCellular = decision.disableTfo,
                xrayFragmentBridgeEnabled = decision.enableXrayFragment
            )
        )

        if (decision.enableXrayFragment && decision.recommendedFragmentPreset != null) {
            XrayFragmentPrefs.applyPreset(context, decision.recommendedFragmentPreset)
        }

        val slip = SlipNetPrefs.load(context)
        val aether = AetherPrefs.load(context)
        when (arch) {
            StrategyArchetype.AETHER_LOCAL_BRIDGE -> {
                AetherPrefs.save(context, aether.copy(enabled = true))
                if (slip.enabled) SlipNetPrefs.save(context, slip.copy(enabled = false))
            }
            StrategyArchetype.SLIPNET_LOCAL_BRIDGE -> {
                SlipNetPrefs.save(context, slip.copy(enabled = true))
                if (aether.enabled) AetherPrefs.save(context, aether.copy(enabled = false))
            }
            else -> {
                if (aether.enabled && !decision.snapshot.aetherBridgeAlive) {
                    AetherPrefs.save(context, aether.copy(enabled = false))
                }
                if (slip.enabled && !decision.snapshot.slipNetBridgeAlive) {
                    SlipNetPrefs.save(context, slip.copy(enabled = false))
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // ۱۰. سنجش کیفیت واقعی خروج + توان عملیاتی (TTFB + Stability + Payload KB/s)
    // -------------------------------------------------------------------------

    suspend fun measureRealEgressQuality(
        proxyPort: Int = VpnState.MIXED_PORT,
        timeoutMs: Int = 4200
    ): EgressQualityReport = withContext(Dispatchers.IO) {
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort))

        val ttfb1 = httpStatusProbe(proxy, "http://www.gstatic.com/generate_204", timeoutMs)
            .takeIf { it > 0 }
            ?: httpStatusProbe(proxy, "http://cp.cloudflare.com/generate_204", timeoutMs)

        if (ttfb1 <= 0) {
            return@withContext EgressQualityReport(
                reachable = false,
                ttfbMs = -1,
                payloadBytes = 0,
                payloadMs = -1,
                throughputKBps = 0,
                stabilityOk = false,
                qualityScore = 0
            )
        }

        val ttfb2 = httpStatusProbe(proxy, "http://cp.cloudflare.com/generate_204", timeoutMs)
        val stabilityOk = ttfb2 > 0
        val avgTtfb = if (ttfb2 > 0) (ttfb1 + ttfb2) / 2 else ttfb1

        // دریافت واقعی بدنه HTTPS (برای تشخیص MTU Blackhole و اندازه‌گیری سرعت واقعی)
        val (bytesRead, payloadMs) = httpPayloadProbe(
            proxy = proxy,
            urlStr = "https://speed.cloudflare.com/__down?bytes=24576",
            maxBytes = 24576,
            timeoutMs = timeoutMs
        ).let { res ->
            if (res.first > 0) res
            else httpPayloadProbe(proxy, "https://www.cloudflare.com/cdn-cgi/trace", 4096, timeoutMs)
        }

        val kbps = if (bytesRead > 0 && payloadMs > 0) {
            ((bytesRead.toDouble() / 1024.0) / (payloadMs.toDouble() / 1000.0)).roundToInt().coerceAtLeast(1)
        } else 0

        var score = 0
        score += when {
            avgTtfb <= 200 -> 40
            avgTtfb <= 420 -> 32
            avgTtfb <= 850 -> 20
            else -> 10
        }
        if (stabilityOk) score += 18
        score += when {
            bytesRead >= 8192 && kbps >= 80 -> 42
            bytesRead >= 2048 && kbps >= 25 -> 34
            bytesRead >= 120 -> 24
            bytesRead > 0 -> 12
            else -> 0
        }

        EgressQualityReport(
            reachable = true,
            ttfbMs = avgTtfb,
            payloadBytes = bytesRead,
            payloadMs = payloadMs,
            throughputKBps = kbps,
            stabilityOk = stabilityOk,
            qualityScore = score.coerceIn(0, 100)
        )
    }

    private fun httpStatusProbe(proxy: Proxy, urlStr: String, timeoutMs: Int): Int {
        var conn: HttpURLConnection? = null
        return try {
            val start = System.currentTimeMillis()
            conn = (URL(urlStr).openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = "GET"
                instanceFollowRedirects = false
            }
            val code = conn.responseCode
            if (code == 204 || code in 200..299) {
                (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
            } else -1
        } catch (_: Exception) {
            -1
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun httpPayloadProbe(
        proxy: Proxy,
        urlStr: String,
        maxBytes: Int,
        timeoutMs: Int
    ): Pair<Int, Int> {
        var conn: HttpURLConnection? = null
        return try {
            val start = System.currentTimeMillis()
            conn = (URL(urlStr).openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = "GET"
            }
            if (conn.responseCode !in 200..299) return 0 to -1
            val buf = ByteArray(4096)
            var total = 0
            conn.inputStream.use { inp ->
                while (total < maxBytes) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    total += n
                }
            }
            total to (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
        } catch (_: Exception) {
            0 to -1
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    // -------------------------------------------------------------------------
    // ۱۱. توابع جرم‌شناسی سطح پایین (Physical Network Bound)
    // -------------------------------------------------------------------------

    private data class ForensicPair(
        val tcpRttMs: Int,
        val tlsRttMs: Int,
        val phase: ProbeFailurePhase
    )

    private fun createPhysicalSocket(network: Network?): Socket {
        return runCatching { network?.socketFactory?.createSocket() }.getOrNull() ?: Socket()
    }

    private fun detectCaptivePortal(network: Network?): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("http://connectivitycheck.gstatic.com/generate_204")
            conn = (runCatching { network?.openConnection(url) }.getOrNull() ?: url.openConnection()) as HttpURLConnection
            conn.connectTimeout = 1800
            conn.readTimeout = 1800
            conn.instanceFollowRedirects = false
            val code = conn.responseCode
            code in 300..399 && !conn.getHeaderField("Location").isNullOrBlank()
        } catch (_: Exception) {
            false
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun probeTcpMicroBurst(network: Network?, ip: String, port: Int): List<Int> {
        val out = mutableListOf<Int>()
        repeat(3) {
            var s: Socket? = null
            runCatching {
                val t0 = System.currentTimeMillis()
                s = createPhysicalSocket(network)
                s?.tcpNoDelay = true
                s?.connect(InetSocketAddress(ip, port), 1400)
                out.add((System.currentTimeMillis() - t0).toInt().coerceAtLeast(1))
            }
            runCatching { s?.close() }
        }
        return out
    }

    private fun probeTcpTlsForensic(
        network: Network?,
        host: String,
        port: Int,
        timeoutMs: Int
    ): ForensicPair {
        var raw: Socket? = null
        var ssl: SSLSocket? = null
        var tcpRtt = -1
        var tlsStart = 0L
        return try {
            val t0 = System.currentTimeMillis()
            raw = createPhysicalSocket(network)
            raw.tcpNoDelay = true
            raw.connect(InetSocketAddress(host, port), timeoutMs)
            tcpRtt = (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1)
            raw.soTimeout = timeoutMs

            tlsStart = System.currentTimeMillis()
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            ssl = factory.createSocket(raw, host, port, true) as SSLSocket
            val params = ssl.sslParameters
            if (!ModernTransportPrefs.isValidIpv4(host)) {
                params.serverNames = listOf(SNIHostName(host))
            }
            ssl.sslParameters = params
            ssl.startHandshake()

            val tlsElapsed = (System.currentTimeMillis() - tlsStart).toInt().coerceAtLeast(1)
            ForensicPair(tcpRtt, tcpRtt + tlsElapsed, ProbeFailurePhase.OK)
        } catch (e: Exception) {
            val phase = when {
                tcpRtt < 0 && e is ConnectException -> ProbeFailurePhase.TCP_REFUSED
                tcpRtt < 0 -> ProbeFailurePhase.TCP_TIMEOUT
                e is SocketTimeoutException -> ProbeFailurePhase.TLS_TIMEOUT
                (e is SocketException || e is SSLException) &&
                    (System.currentTimeMillis() - tlsStart) < 240L -> ProbeFailurePhase.TLS_FAST_RST
                else -> ProbeFailurePhase.TLS_OTHER_ERR
            }
            ForensicPair(tcpRtt, -1, phase)
        } finally {
            runCatching { ssl?.close() }
            runCatching { raw?.close() }
        }
    }

    private data class SniMatrixResult(
        val benignOk: Boolean,
        val midTierOk: Boolean,
        val filteredOk: Boolean,
        val fastRstCount: Int
    )

    private fun probeMultiSniMatrix(network: Network?, timeoutMs: Int = 2100): SniMatrixResult {
        val benign = probeTlsToIpWithSni(network, "1.1.1.1", "one.one.one.one", timeoutMs)
        if (benign != ProbeFailurePhase.OK) {
            return SniMatrixResult(benignOk = false, midTierOk = false, filteredOk = false, fastRstCount = 0)
        }
        val mid = probeTlsToIpWithSni(network, "1.1.1.1", "github.com", timeoutMs)
        val filtered = probeTlsToIpWithSni(network, "1.1.1.1", "www.youtube.com", timeoutMs)
        val rsts = listOf(mid, filtered).count { it == ProbeFailurePhase.TLS_FAST_RST }
        return SniMatrixResult(
            benignOk = true,
            midTierOk = mid == ProbeFailurePhase.OK,
            filteredOk = filtered == ProbeFailurePhase.OK,
            fastRstCount = rsts
        )
    }

    private fun probeTlsToIpWithSni(
        network: Network?,
        ip: String,
        sni: String,
        timeoutMs: Int
    ): ProbeFailurePhase {
        var raw: Socket? = null
        var ssl: SSLSocket? = null
        var tlsStart = 0L
        return try {
            raw = createPhysicalSocket(network)
            raw.tcpNoDelay = true
            raw.connect(InetSocketAddress(ip, 443), timeoutMs)
            raw.soTimeout = timeoutMs

            tlsStart = System.currentTimeMillis()
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            ssl = factory.createSocket(raw, sni, 443, true) as SSLSocket
            val params = ssl.sslParameters
            params.serverNames = listOf(SNIHostName(sni))
            ssl.sslParameters = params
            ssl.startHandshake()
            ProbeFailurePhase.OK
        } catch (e: Exception) {
            when {
                tlsStart == 0L -> ProbeFailurePhase.TCP_TIMEOUT
                e is SocketTimeoutException -> ProbeFailurePhase.TLS_TIMEOUT
                (e is SocketException || e is SSLException) &&
                    (System.currentTimeMillis() - tlsStart) < 240L -> ProbeFailurePhase.TLS_FAST_RST
                else -> ProbeFailurePhase.TLS_OTHER_ERR
            }
        } finally {
            runCatching { ssl?.close() }
            runCatching { raw?.close() }
        }
    }

    private data class DnsIntegrityResult(
        val poisoned: Boolean,
        val subnetMismatch: Boolean,
        val dohReachable: Boolean
    )

    private fun probeDnsIntegrityVsDoh(): DnsIntegrityResult {
        val canaryHosts = listOf("www.youtube.com", "telegram.org", "x.com")
        var poisoned = false
        val sysIps = mutableMapOf<String, List<String>>()

        for (host in canaryHosts) {
            val addrs = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: continue
            val v4List = mutableListOf<String>()
            for (addr in addrs) {
                if (addr is Inet4Address) {
                    val ip = addr.hostAddress.orEmpty()
                    v4List.add(ip)
                    if (addr.isAnyLocalAddress ||
                        addr.isLoopbackAddress ||
                        addr.isSiteLocalAddress ||
                        addr.isLinkLocalAddress ||
                        ip.startsWith("10.10.34.")
                    ) {
                        poisoned = true
                    }
                }
            }
            if (v4List.isNotEmpty()) sysIps[host] = v4List
        }

        // مقایسه خروجی DNS سیستم با DoH واقعی برای کشف مسمومیت پنهان با IP عمومی جعلی
        val dohIps = queryDohA("www.youtube.com")
        val dohReachable = dohIps != null
        var mismatch = false
        if (dohIps != null && dohIps.isNotEmpty()) {
            val sysYt = sysIps["www.youtube.com"].orEmpty()
            if (sysYt.isNotEmpty()) {
                val dohPrefixes = dohIps.map { it.substringBeforeLast('.') }.toSet()
                val sysMatch = sysYt.any { it.substringBeforeLast('.') in dohPrefixes }
                if (!sysMatch) mismatch = true
            }
        }

        return DnsIntegrityResult(
            poisoned = poisoned,
            subnetMismatch = mismatch,
            dohReachable = dohReachable
        )
    }

    private fun queryDohA(domain: String, timeoutMs: Int = 2100): List<String>? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("https://1.1.1.1/dns-query?name=$domain&type=A").openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/dns-json")
            }
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val answers = JSONObject(text).optJSONArray("Answer") ?: return emptyList()
            buildList {
                for (i in 0 until answers.length()) {
                    val obj = answers.optJSONObject(i) ?: continue
                    if (obj.optInt("type", -1) == 1) {
                        val ip = obj.optString("data").trim()
                        if (ModernTransportPrefs.isValidIpv4(ip)) add(ip)
                    }
                }
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun probeUdp53Reachable(timeoutMs: Int = 1500): Boolean {
        var sock: DatagramSocket? = null
        return try {
            val query = byteArrayOf(
                0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                0x01, 'a'.code.toByte(),
                0x0c, 'r'.code.toByte(), 'o'.code.toByte(), 'o'.code.toByte(), 't'.code.toByte(),
                '-'.code.toByte(), 's'.code.toByte(), 'e'.code.toByte(), 'r'.code.toByte(),
                'v'.code.toByte(), 'e'.code.toByte(), 'r'.code.toByte(), 's'.code.toByte(),
                0x03, 'n'.code.toByte(), 'e'.code.toByte(), 't'.code.toByte(),
                0x00, 0x00, 0x01, 0x00, 0x01
            )
            sock = DatagramSocket().apply { soTimeout = timeoutMs }
            sock.send(DatagramPacket(query, query.size, InetAddress.getByName("1.1.1.1"), 53))
            val buf = ByteArray(512)
            val recv = DatagramPacket(buf, buf.size)
            sock.receive(recv)
            recv.length >= 12 && buf[0] == 0x12.toByte() && buf[1] == 0x34.toByte()
        } catch (_: Exception) {
            false
        } finally {
            runCatching { sock?.close() }
        }
    }

    private fun probeUdpQuicPortReachable(ip: String, port: Int, timeoutMs: Int = 1500): Boolean {
        var sock: DatagramSocket? = null
        return try {
            val pkt = ByteArray(1200)
            pkt[0] = 0xC0.toByte()
            pkt[1] = 0x0A; pkt[2] = 0x0A; pkt[3] = 0x0A; pkt[4] = 0x0A
            pkt[5] = 0x08
            for (i in 6..13) pkt[i] = (i * 17).toByte()
            pkt[14] = 0x08
            for (i in 15..22) pkt[i] = (i * 31).toByte()

            sock = DatagramSocket().apply { soTimeout = timeoutMs }
            sock.send(DatagramPacket(pkt, pkt.size, InetAddress.getByName(ip), port))
            val buf = ByteArray(1500)
            val recv = DatagramPacket(buf, buf.size)
            sock.receive(recv)
            recv.length >= 12
        } catch (_: Exception) {
            false
        } finally {
            runCatching { sock?.close() }
        }
    }

    private fun isLocalPortListening(host: String, port: Int, timeoutMs: Int): Boolean {
        var s: Socket? = null
        return try {
            s = Socket()
            s.connect(InetSocketAddress(host, port), timeoutMs)
            true
        } catch (_: Exception) {
            false
        } finally {
            runCatching { s?.close() }
        }
    }

    private fun computeJitter(samples: List<Int>): Int {
        if (samples.size < 2) return 0
        var sum = 0
        for (i in 1 until samples.size) sum += abs(samples[i] - samples[i - 1])
        return (sum.toDouble() / (samples.size - 1)).roundToInt()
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

    fun detectNetworkContext(context: Context): NetworkContextKey {
        val (type, metered) = runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = getPhysicalNetwork(context) ?: return@runCatching DetectedNetworkType.OFFLINE to false
            val caps = cm.getNetworkCapabilities(network) ?: return@runCatching DetectedNetworkType.OFFLINE to false
            val isMet = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            val netType = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> DetectedNetworkType.CELLULAR
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> DetectedNetworkType.WIFI
                else -> DetectedNetworkType.OTHER
            }
            netType to isMet
        }.getOrDefault(DetectedNetworkType.OTHER to false)

        val operatorTag = if (type == DetectedNetworkType.CELLULAR) {
            runCatching {
                val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                val raw = tm?.networkOperatorName?.takeIf { it.isNotBlank() }
                    ?: tm?.simOperatorName?.takeIf { it.isNotBlank() }
                    ?: "generic"
                raw.lowercase(Locale.US)
                    .replace(Regex("""[^a-z0-9]+"""), "_")
                    .trim('_')
                    .take(20)
                    .ifBlank { "generic" }
            }.getOrDefault("generic")
        } else {
            "generic"
        }

        return NetworkContextKey(
            networkType = type,
            operatorTag = operatorTag,
            timeBucket = TimeOfDayBucket.current(),
            isMetered = metered
        )
    }

    // -------------------------------------------------------------------------
    // ۱۲. انتخاب ایمن مقادیر enum
    // -------------------------------------------------------------------------

    private fun resolveResilienceProfile(preferExtreme: Boolean): ResilienceProfile {
        if (preferExtreme) return ResilienceProfile.EXTREME_BLACKOUT
        val preferred = listOf("BALANCED", "MODERATE", "NORMAL", "STANDARD")
        for (key in preferred) {
            ResilienceProfile.entries.firstOrNull {
                it.name.uppercase(Locale.US).contains(key) || it.id.uppercase(Locale.US).contains(key)
            }?.let { return it }
        }
        return ResilienceProfile.entries.firstOrNull { it != ResilienceProfile.EXTREME_BLACKOUT }
            ?: ResilienceProfile.EXTREME_BLACKOUT
    }

    private fun resolveTransportStrategy(vararg keywords: String): TransportStrategy {
        for (kw in keywords) {
            val upper = kw.uppercase(Locale.US)
            TransportStrategy.entries.firstOrNull {
                it.name.uppercase(Locale.US).contains(upper) || it.id.uppercase(Locale.US).contains(upper)
            }?.let { return it }
        }
        return TransportStrategy.entries.first()
    }

    private fun resolveFragmentPreset(aggressive: Boolean): FragmentPreset? {
        val keywords = if (aggressive) listOf("AGGRESSIVE", "STRONG", "EXTREME", "DPI") else listOf("BALANCED", "NORMAL", "LIGHT")
        for (kw in keywords) {
            FragmentPreset.entries.firstOrNull {
                it != FragmentPreset.OFF && it.name.uppercase(Locale.US).contains(kw)
            }?.let { return it }
        }
        return FragmentPreset.entries.firstOrNull { it != FragmentPreset.OFF }
    }
}
