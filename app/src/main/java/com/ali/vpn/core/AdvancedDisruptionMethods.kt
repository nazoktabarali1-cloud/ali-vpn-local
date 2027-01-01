package com.ali.vpn.core

import android.content.Context
import com.ali.vpn.VpnState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.random.Random

// ---------------------------------------------------------------------------
// تنظیمات روش‌های پیشرفته ضد اختلال
// ---------------------------------------------------------------------------
data class AdvancedDisruptionConfig(
    val smuxEnabled: Boolean = false,
    val smuxProtocol: String = "h2mux", // h2mux | smux | yamux
    val smuxPadding: Boolean = true,
    val smuxMaxConnections: Int = 4,
    val disableTfoForCellular: Boolean = true,
    val xrayFragmentBridgeEnabled: Boolean = false,
    val customBridgeNodeName: String = "",
    val hy2SalamanderPassword: String = "",
    val autoRecoveryEnabled: Boolean = true
)

object AdvancedDisruptionPrefs {
    private const val PREFS_NAME = "ali_vpn_adv_disruption"
    private const val KEY_SMUX_ENABLED = "smux_enabled"
    private const val KEY_SMUX_PROTO = "smux_proto"
    private const val KEY_SMUX_PADDING = "smux_padding"
    private const val KEY_SMUX_MAX_CONN = "smux_max_conn"
    private const val KEY_DISABLE_TFO = "disable_tfo"
    private const val KEY_XRAY_BRIDGE = "xray_bridge"
    private const val KEY_BRIDGE_NODE = "bridge_node"
    private const val KEY_HY2_OBFS = "hy2_obfs_pass"
    private const val KEY_AUTO_RECOVERY = "auto_recovery"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(ctx: Context): AdvancedDisruptionConfig {
        val p = sp(ctx)
        return AdvancedDisruptionConfig(
            smuxEnabled = p.getBoolean(KEY_SMUX_ENABLED, false),
            smuxProtocol = p.getString(KEY_SMUX_PROTO, "h2mux").orEmpty().ifBlank { "h2mux" },
            smuxPadding = p.getBoolean(KEY_SMUX_PADDING, true),
            smuxMaxConnections = p.getInt(KEY_SMUX_MAX_CONN, 4).coerceIn(1, 8),
            disableTfoForCellular = p.getBoolean(KEY_DISABLE_TFO, true),
            xrayFragmentBridgeEnabled = p.getBoolean(KEY_XRAY_BRIDGE, false),
            customBridgeNodeName = p.getString(KEY_BRIDGE_NODE, "").orEmpty().trim(),
            hy2SalamanderPassword = p.getString(KEY_HY2_OBFS, "").orEmpty().trim(),
            autoRecoveryEnabled = p.getBoolean(KEY_AUTO_RECOVERY, true)
        )
    }

    fun save(ctx: Context, cfg: AdvancedDisruptionConfig) {
        sp(ctx).edit()
            .putBoolean(KEY_SMUX_ENABLED, cfg.smuxEnabled)
            .putString(KEY_SMUX_PROTO, cfg.smuxProtocol)
            .putBoolean(KEY_SMUX_PADDING, cfg.smuxPadding)
            .putInt(KEY_SMUX_MAX_CONN, cfg.smuxMaxConnections.coerceIn(1, 8))
            .putBoolean(KEY_DISABLE_TFO, cfg.disableTfoForCellular)
            .putBoolean(KEY_XRAY_BRIDGE, cfg.xrayFragmentBridgeEnabled)
            .putString(KEY_BRIDGE_NODE, cfg.customBridgeNodeName.trim())
            .putString(KEY_HY2_OBFS, cfg.hy2SalamanderPassword.trim())
            .putBoolean(KEY_AUTO_RECOVERY, cfg.autoRecoveryEnabled)
            .apply()
    }
}

// ---------------------------------------------------------------------------
// 1. CleanIpScanner — اسکنر واقعی IP تمیز CDN (TCP + TLS/SNI + HTTP Verify)
// ---------------------------------------------------------------------------
data class CleanIpScanResult(
    val ip: String,
    val rttMs: Int,
    val tlsOk: Boolean,
    val httpOk: Boolean = false
)

data class CleanIpScanProgress(
    val scanned: Int,
    val total: Int,
    val foundCount: Int
)

object CleanIpScanner {

    // رنج‌های متنوع Cloudflare جهت نمونه‌برداری سریع‌تر روی اپراتورهای مختلف
    private val defaultPrefixes = listOf(
        "104.16", "104.17", "104.18", "104.19", "104.20", "104.21",
        "104.22", "104.24", "104.25", "104.26", "104.27",
        "172.64", "172.65", "172.66", "172.67",
        "162.159", "188.114", "198.41", "141.101"
    )

    fun generateCandidateIps(count: Int = 48): List<String> {
        val out = LinkedHashSet<String>()
        val target = count.coerceIn(8, 120)
        var guard = 0
        while (out.size < target && guard < target * 6) {
            guard++
            val prefix = defaultPrefixes[Random.nextInt(defaultPrefixes.size)]
            val third = when (prefix) {
                "162.159" -> Random.nextInt(128, 145)
                "188.114" -> Random.nextInt(96, 100)
                "198.41" -> Random.nextInt(192, 224)
                "141.101" -> Random.nextInt(64, 127)
                else -> Random.nextInt(1, 250)
            }
            val fourth = Random.nextInt(2, 254)
            out.add("$prefix.$third.$fourth")
        }
        return out.toList()
    }

    /**
     * تست واقعی اتصال TCP + TLS Handshake با SNI و بررسی پاسخ HTTP روی پورت 443.
     * این روش در شرایط اختلال نسبت به پینگ ساده بسیار دقیق‌تر است.
     */
    suspend fun scan(
        candidates: List<String> = generateCandidateIps(48),
        sniHost: String = "speed.cloudflare.com",
        port: Int = 443,
        timeoutMs: Int = 2000,
        concurrency: Int = 12,
        maxResults: Int = 10,
        verifyHttp: Boolean = true,
        onProgress: (CleanIpScanProgress) -> Unit = {}
    ): List<CleanIpScanResult> = withContext(Dispatchers.IO) {
        val cleanList = candidates.map { it.trim() }.filter { ModernTransportPrefs.isValidIpv4(it) }.distinct()
        if (cleanList.isEmpty()) return@withContext emptyList()

        val sem = Semaphore(concurrency.coerceIn(2, 16))
        val doneCount = AtomicInteger(0)
        val foundCount = AtomicInteger(0)

        val results = coroutineScope {
            cleanList.map { ip ->
                async {
                    sem.withPermit {
                        val res = probeSingleIp(ip, port, sniHost, timeoutMs, verifyHttp)
                        if (res != null) foundCount.incrementAndGet()
                        val done = doneCount.incrementAndGet()
                        onProgress(CleanIpScanProgress(done, cleanList.size, foundCount.get()))
                        res
                    }
                }
            }.awaitAll()
        }

        results.filterNotNull()
            .sortedWith(
                compareByDescending<CleanIpScanResult> { it.httpOk }
                    .thenBy { it.rttMs }
            )
            .take(maxResults.coerceAtLeast(1))
    }

    private fun probeSingleIp(
        ip: String,
        port: Int,
        sniHost: String,
        timeoutMs: Int,
        verifyHttp: Boolean
    ): CleanIpScanResult? {
        val start = System.currentTimeMillis()
        var rawSocket: Socket? = null
        var sslSocket: SSLSocket? = null
        return try {
            rawSocket = Socket()
            rawSocket.tcpNoDelay = true
            rawSocket.connect(InetSocketAddress(ip, port), timeoutMs)
            rawSocket.soTimeout = timeoutMs

            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            sslSocket = factory.createSocket(rawSocket, sniHost, port, true) as SSLSocket
            val params = sslSocket.sslParameters
            params.serverNames = listOf(SNIHostName(sniHost))
            sslSocket.sslParameters = params
            sslSocket.startHandshake()

            var httpOk = false
            if (verifyHttp) {
                val req = "HEAD /cdn-cgi/trace HTTP/1.1\r\nHost: $sniHost\r\nConnection: close\r\n\r\n"
                val out = sslSocket.outputStream
                out.write(req.toByteArray(Charsets.US_ASCII))
                out.flush()
                val statusLine = BufferedReader(InputStreamReader(sslSocket.inputStream, Charsets.US_ASCII)).readLine().orEmpty()
                httpOk = statusLine.startsWith("HTTP/1.") && (
                    statusLine.contains(" 200") ||
                        statusLine.contains(" 204") ||
                        statusLine.contains(" 301") ||
                        statusLine.contains(" 302") ||
                        statusLine.contains(" 403") ||
                        statusLine.contains(" 404")
                    )
            }

            val elapsed = (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
            CleanIpScanResult(ip = ip, rttMs = elapsed, tlsOk = true, httpOk = httpOk)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { sslSocket?.close() }
            runCatching { rawSocket?.close() }
        }
    }
}

// ---------------------------------------------------------------------------
// 2. AmneziaWgAndWarpBuilder — سازنده نود WireGuard / AmneziaWG ضد فیلترینگ
// ---------------------------------------------------------------------------
data class AmneziaWgParams(
    val name: String = "AmneziaWG-Node",
    val server: String,
    val port: Int = 2408,
    val ip: String = "172.16.0.2/32",
    val privateKey: String,
    val publicKey: String,
    val mtu: Int = 1280,
    val jc: Int = 4,
    val jmin: Int = 40,
    val jmax: Int = 70,
    val s1: Int = 0,
    val s2: Int = 0,
    val h1: Int = 1,
    val h2: Int = 2,
    val h3: Int = 3,
    val h4: Int = 4
)

object AmneziaWgAndWarpBuilder {
    fun buildMihomoYamlNode(p: AmneziaWgParams): String {
        val esc = { v: String -> v.replace("\\", "\\\\").replace("\"", "\\\"") }
        return """
            |  - name: "${esc(p.name)}"
            |    type: wireguard
            |    server: ${p.server.trim()}
            |    port: ${p.port}
            |    ip: ${p.ip.trim()}
            |    private-key: "${esc(p.privateKey.trim())}"
            |    public-key: "${esc(p.publicKey.trim())}"
            |    udp: true
            |    mtu: ${p.mtu.coerceIn(1280, 1420)}
            |    remote-dns-resolve: true
            |    dns: [1.1.1.1, 8.8.8.8]
            |    amnezia-wg-option:
            |      jc: ${p.jc}
            |      jmin: ${p.jmin}
            |      jmax: ${p.jmax}
            |      s1: ${p.s1}
            |      s2: ${p.s2}
            |      h1: ${p.h1}
            |      h2: ${p.h2}
            |      h3: ${p.h3}
            |      h4: ${p.h4}
        """.trimMargin()
    }
}

// ---------------------------------------------------------------------------
// 3. EgressRecoveryEngine — تست واقعی خروج و بازیابی پله‌ای هنگام اختلال
// ---------------------------------------------------------------------------
data class RecoveryActionReport(
    val ok: Boolean,
    val stepReached: Int,
    val needsHotReload: Boolean,
    val messageFa: String
)

object EgressRecoveryEngine {

    /**
     * بررسی واقعی دسترسی به اینترنت آزاد از طریق پورت پروکسی محلی Mihomo
     */
    suspend fun checkRealEgress(
        proxyPort: Int = VpnState.MIXED_PORT,
        timeoutMs: Int = 4000
    ): Pair<Boolean, Int> = withContext(Dispatchers.IO) {
        val urls = listOf(
            "http://www.gstatic.com/generate_204",
            "http://cp.cloudflare.com/generate_204"
        )
        for (target in urls) {
            val start = System.currentTimeMillis()
            var conn: HttpURLConnection? = null
            try {
                val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort))
                conn = (URL(target).openConnection(proxy) as HttpURLConnection).apply {
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                }
                val code = conn.responseCode
                if (code == 204 || code in 200..299) {
                    val rtt = (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
                    return@withContext true to rtt
                }
            } catch (_: Exception) {
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
        false to -1
    }

    /**
     * بازیابی خودکار سه‌مرحله‌ای هنگام افت یا قطع ترافیک در اختلال:
     * پله ۱: سوییچ روی سالم‌ترین نود فعلی
     * پله ۲: چرخش IP تمیز + تغییر اثرانگشت uTLS و درخواست Reload
     * پله ۳: ارتقا به پروفایل EXTREME_BLACKOUT (حالت بقا) و درخواست Reload
     */
    suspend fun runAutoRecovery(context: Context): RecoveryActionReport = withContext(Dispatchers.IO) {
        if (!VpnState.isConnected) {
            return@withContext RecoveryActionReport(
                ok = false,
                stepReached = 0,
                needsHotReload = false,
                messageFa = "VPN متصل نیست."
            )
        }

        val (aliveNow, rttNow) = checkRealEgress()
        if (aliveNow) {
            return@withContext RecoveryActionReport(
                ok = true,
                stepReached = 0,
                needsHotReload = false,
                messageFa = "اتصال خروجی کاملاً سالم است ($rttNow ms)."
            )
        }

        // پله ۱: انتخاب خودکار سالم‌ترین نود
        VpnState.addLog("[Recovery] Egress stalled. Step 1: SmartNodeSelector...")
        val switched = SmartNodeSelector.pickAndSwitchBest()
        if (switched.ok) {
            val (aliveAfterSwitch, rtt2) = checkRealEgress()
            if (aliveAfterSwitch) {
                return@withContext RecoveryActionReport(
                    ok = true,
                    stepReached = 1,
                    needsHotReload = false,
                    messageFa = "پله ۱ موفق: سوییچ روی «${switched.selectedName}» ($rtt2 ms)."
                )
            }
        }

        // پله ۲: چرخش Clean IP و تغییر استراتژی به ANTI_DPI_RANDOMIZED
        VpnState.addLog("[Recovery] Step 2: Rotating Clean IP & uTLS strategy...")
        val nextIp = CleanIpRotator.rotateNext(context)
        val tCfg = ModernTransportPrefs.load(context)
        val nextStrategy = if (nextIp != null) {
            TransportStrategy.CLEAN_IP_WS_0RTT
        } else {
            TransportStrategy.ANTI_DPI_RANDOMIZED
        }
        ModernTransportPrefs.save(context, tCfg.copy(strategy = nextStrategy))

        // پله ۳: ارتقای پروفایل پایداری به EXTREME_BLACKOUT در صورت نیاز
        val curProfile = ResiliencePrefs.getProfile(context)
        if (curProfile != ResilienceProfile.EXTREME_BLACKOUT) {
            ResiliencePrefs.setProfile(context, ResilienceProfile.EXTREME_BLACKOUT)
            VpnState.addLog("[Recovery] Step 3: Escalated profile to EXTREME_BLACKOUT")
            return@withContext RecoveryActionReport(
                ok = true,
                stepReached = 3,
                needsHotReload = true,
                messageFa = "پله ۲ و ۳ اعمال شد: ارتقا به حالت بقا (MTU 1280)" +
                    (if (nextIp != null) " + IP تمیز $nextIp" else " + uTLS تصادفی") +
                    ". در حال بارگذاری مجدد هسته..."
            )
        }

        RecoveryActionReport(
            ok = true,
            stepReached = 2,
            needsHotReload = true,
            messageFa = "پله ۲ اعمال شد: تغییر استراتژی به ${nextStrategy.titleFa}" +
                (if (nextIp != null) " ($nextIp)" else "") +
                ". در حال بارگذاری مجدد هسته..."
        )
    }
}

// ---------------------------------------------------------------------------
// 4. AdvancedDisruptionMethods — اعمال Smux، TFO-Off، Salamander و Bridge Chain
// ---------------------------------------------------------------------------
object AdvancedDisruptionMethods {
    const val XRAY_BRIDGE_NODE_NAME = "XRAY-FRAG-BRIDGE"

    fun applyAll(
        context: Context,
        baseYaml: String,
        cfg: AdvancedDisruptionConfig = AdvancedDisruptionPrefs.load(context)
    ): String {
        var yaml = baseYaml.replace("\r\n", "\n")

        val xrayCfg = XrayFragmentPrefs.load(context)
        val useXrayBridge = cfg.xrayFragmentBridgeEnabled &&
            xrayCfg.enabled &&
            xrayCfg.preset != FragmentPreset.OFF &&
            XrayFragmentEngine.isBinaryAvailable(context)

        val effectiveDialerProxy = when {
            useXrayBridge -> XRAY_BRIDGE_NODE_NAME
            cfg.customBridgeNodeName.isNotBlank() -> cfg.customBridgeNodeName
            else -> ""
        }

        // تزریق نود محلی Xray Fragment Bridge در ابتدای proxies:
        if (useXrayBridge) {
            yaml = injectXrayBridgeNode(yaml, xrayCfg.localSocksPort)
        }

        // اعمال بهینه‌سازی‌ها روی تک‌تک نودها
        yaml = transformNodes(
            yaml = yaml,
            cfg = cfg,
            dialerProxyTarget = effectiveDialerProxy
        )

        return yaml
    }

    private fun injectXrayBridgeNode(yaml: String, socksPort: Int): String {
        if (yaml.contains("name: \"$XRAY_BRIDGE_NODE_NAME\"")) return yaml
        val bridgeBlock = """
            |  - name: "$XRAY_BRIDGE_NODE_NAME"
            |    type: socks5
            |    server: 127.0.0.1
            |    port: $socksPort
            |    udp: true
        """.trimMargin()
        val regex = Regex("""^proxies\s*:""", RegexOption.MULTILINE)
        return if (regex.containsMatchIn(yaml)) {
            regex.replaceFirst(yaml, "proxies:\n$bridgeBlock")
        } else {
            yaml
        }
    }

    private fun transformNodes(
        yaml: String,
        cfg: AdvancedDisruptionConfig,
        dialerProxyTarget: String
    ): String {
        val lines = yaml.split('\n')
        val out = mutableListOf<String>()
        var inProxies = false
        var blockLines = mutableListOf<String>()
        val nameRegex = Regex("""name\s*:\s*["']?([^"',}\n]+)["']?""")

        fun flushBlock() {
            if (blockLines.isEmpty()) return
            var current = blockLines.toMutableList()
            val joined = current.joinToString("\n")
            val isInline = joined.trimStart().startsWith("- {")

            if (!isInline) {
                val nodeName = nameRegex.find(joined)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                val indent = current.drop(1).firstOrNull { it.isNotBlank() }?.takeWhile { it == ' ' } ?: "    "
                val isBridgeItself = nodeName.equals(XRAY_BRIDGE_NODE_NAME, ignoreCase = true) ||
                    (dialerProxyTarget.isNotBlank() && nodeName.equals(dialerProxyTarget, ignoreCase = true))

                // 1) غیرفعال کردن TCP Fast Open روی شبکه همراه (جلوگیری از قطع خاموش)
                if (cfg.disableTfoForCellular) {
                    val tfoRegex = Regex("""^\s*tfo\s*:.*$""", RegexOption.IGNORE_CASE)
                    val idx = current.indexOfFirst { tfoRegex.containsMatchIn(it) }
                    if (idx >= 0) current[idx] = "${indent}tfo: false"
                }

                // 2) فعال‌سازی Smux با Padding (فقط روی نودهای سازگار و غیر Vision)
                if (cfg.smuxEnabled && !isBridgeItself) {
                    val isSmuxProto = Regex("""\btype\s*:\s*(vless|vmess|trojan|ss)\b""", RegexOption.IGNORE_CASE)
                        .containsMatchIn(joined)
                    val hasVisionFlow = Regex("""\bflow\s*:\s*.*vision""", RegexOption.IGNORE_CASE)
                        .containsMatchIn(joined)
                    val alreadyHasSmux = Regex("""^\s*smux\s*:""", RegexOption.MULTILINE)
                        .containsMatchIn(joined)

                    if (isSmuxProto && !hasVisionFlow && !alreadyHasSmux) {
                        current.add("${indent}smux:")
                        current.add("${indent}  enabled: true")
                        current.add("${indent}  protocol: ${cfg.smuxProtocol}")
                        current.add("${indent}  max-connections: ${cfg.smuxMaxConnections}")
                        current.add("${indent}  min-streams: 4")
                        current.add("${indent}  padding: ${cfg.smuxPadding}")
                    }
                }

                // 3) تزریق Salamander Obfs برای Hysteria2 در صورت تنظیم رمز توسط کاربر
                if (cfg.hy2SalamanderPassword.isNotBlank()) {
                    val isHy2 = Regex("""\btype\s*:\s*hysteria2\b""", RegexOption.IGNORE_CASE)
                        .containsMatchIn(joined)
                    val hasObfs = Regex("""^\s*obfs\s*:""", RegexOption.MULTILINE)
                        .containsMatchIn(joined)
                    if (isHy2 && !hasObfs) {
                        val safePass = cfg.hy2SalamanderPassword.replace("\"", "\\\"")
                        current.add("${indent}obfs: salamander")
                        current.add("${indent}obfs-password: \"$safePass\"")
                    }
                }

                // 4) اتصال به Bridge / Xray Fragment از طریق dialer-proxy
                if (dialerProxyTarget.isNotBlank() && !isBridgeItself) {
                    val isChainable = Regex(
                        """\btype\s*:\s*(vless|vmess|trojan|ss|socks5|http|anytls)\b""",
                        RegexOption.IGNORE_CASE
                    ).containsMatchIn(joined)
                    val hasDialer = Regex("""^\s*dialer-proxy\s*:""", RegexOption.MULTILINE)
                        .containsMatchIn(joined)
                    if (isChainable && !hasDialer) {
                        val escTarget = dialerProxyTarget.replace("\\", "\\\\").replace("\"", "\\\"")
                        current.add("${indent}dialer-proxy: \"$escTarget\"")
                    }
                }
            }

            out.addAll(current)
            blockLines = mutableListOf()
        }

        for (line in lines) {
            val isTop = line.isNotEmpty() && !line[0].isWhitespace() && !line.trimStart().startsWith("#")
            if (isTop) {
                flushBlock()
                inProxies = line.trim().lowercase(Locale.US).startsWith("proxies:")
                out.add(line)
                continue
            }

            if (inProxies) {
                if (Regex("""^\s{2}-\s""").containsMatchIn(line)) {
                    flushBlock()
                    blockLines.add(line)
                } else if (blockLines.isNotEmpty()) {
                    blockLines.add(line)
                } else {
                    out.add(line)
                }
            } else {
                out.add(line)
            }
        }
        flushBlock()
        return out.joinToString("\n")
    }
}
