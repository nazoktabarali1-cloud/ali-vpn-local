package com.ali.vpn.core

import android.content.Context
import java.util.Locale

enum class TransportStrategy(
    val id: String,
    val titleFa: String,
    val descriptionFa: String,
    val recommendedFingerprint: String,
    val enableWsEarlyData: Boolean,
    val useCleanIpRotation: Boolean
) {
    MODERN_DIRECT(
        id = "modern_direct",
        titleFa = "مستقیم مدرن (Reality / Hy2 / TUIC)",
        descriptionFa = "سریع‌ترین حالت با حداقل سربار؛ مناسب وقتی سرور مستقیم در دسترس است.",
        recommendedFingerprint = "chrome",
        enableWsEarlyData = true,
        useCleanIpRotation = false
    ),
    CLEAN_IP_WS_0RTT(
        id = "clean_ip_ws_0rtt",
        titleFa = "IP تمیز + WebSocket 0-RTT",
        descriptionFa = "جایگزینی server با IP تمیز CDN همراه با حفظ SNI/Host و کاهش تاخیر اولیه.",
        recommendedFingerprint = "firefox",
        enableWsEarlyData = true,
        useCleanIpRotation = true
    ),
    ANTI_DPI_RANDOMIZED(
        id = "anti_dpi_randomized",
        titleFa = "ضد DPI (اثرانگشت تصادفی)",
        descriptionFa = "استفاده از uTLS تصادفی و ایزوله‌سازی DNS برای عبور از محدودیت‌های الگویی.",
        recommendedFingerprint = "randomized",
        enableWsEarlyData = true,
        useCleanIpRotation = true
    );

    companion object {
        fun fromId(raw: String?): TransportStrategy =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: MODERN_DIRECT
    }
}

data class ModernTransportConfig(
    val strategy: TransportStrategy = TransportStrategy.MODERN_DIRECT,
    val cleanIps: List<String> = emptyList(),
    val activeCleanIpIndex: Int = 0,
    val enableProxyServerDnsPinning: Boolean = true,
    val proxyServerNameservers: List<String> = listOf(
        "https://1.1.1.1/dns-query",
        "https://dns.google/dns-query",
        "tls://8.8.8.8:853"
    ),
    val enableQuicTuning: Boolean = true,
    val hy2UpMbps: Int = 20,
    val hy2DownMbps: Int = 100
)

object ModernTransportPrefs {
    private const val PREFS_NAME = "ali_vpn_modern_transport"
    private const val KEY_STRATEGY = "strategy"
    private const val KEY_CLEAN_IPS = "clean_ips"
    private const val KEY_CLEAN_IP_INDEX = "clean_ip_index"
    private const val KEY_DNS_PINNING = "dns_pinning"
    private const val KEY_QUIC_TUNING = "quic_tuning"
    private const val KEY_HY2_UP = "hy2_up_mbps"
    private const val KEY_HY2_DOWN = "hy2_down_mbps"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(ctx: Context): ModernTransportConfig {
        val p = sp(ctx)
        val rawIps = p.getString(KEY_CLEAN_IPS, "").orEmpty()
        val ipList = rawIps.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && isValidIpv4(it) }
            .distinct()
            .toList()
        return ModernTransportConfig(
            strategy = TransportStrategy.fromId(p.getString(KEY_STRATEGY, TransportStrategy.MODERN_DIRECT.id)),
            cleanIps = ipList,
            activeCleanIpIndex = p.getInt(KEY_CLEAN_IP_INDEX, 0).coerceAtLeast(0),
            enableProxyServerDnsPinning = p.getBoolean(KEY_DNS_PINNING, true),
            enableQuicTuning = p.getBoolean(KEY_QUIC_TUNING, true),
            hy2UpMbps = p.getInt(KEY_HY2_UP, 20).coerceIn(5, 500),
            hy2DownMbps = p.getInt(KEY_HY2_DOWN, 100).coerceIn(10, 1000)
        )
    }

    fun save(ctx: Context, cfg: ModernTransportConfig) {
        sp(ctx).edit()
            .putString(KEY_STRATEGY, cfg.strategy.id)
            .putString(KEY_CLEAN_IPS, cfg.cleanIps.joinToString("\n"))
            .putInt(KEY_CLEAN_IP_INDEX, cfg.activeCleanIpIndex.coerceAtLeast(0))
            .putBoolean(KEY_DNS_PINNING, cfg.enableProxyServerDnsPinning)
            .putBoolean(KEY_QUIC_TUNING, cfg.enableQuicTuning)
            .putInt(KEY_HY2_UP, cfg.hy2UpMbps)
            .putInt(KEY_HY2_DOWN, cfg.hy2DownMbps)
            .apply()
    }

    fun isValidIpv4(ip: String): Boolean {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return false
        return parts.all {
            val n = it.toIntOrNull() ?: return false
            n in 0..255
        }
    }
}

object TlsFingerprintRotator {
    private val profiles = listOf("chrome", "firefox", "safari", "randomized")

    fun nextAfter(current: String): String {
        val idx = profiles.indexOfFirst { it.equals(current, ignoreCase = true) }
        return profiles[(idx + 1) % profiles.size]
    }
}

object CleanIpRotator {
    fun currentCleanIp(cfg: ModernTransportConfig): String? {
        if (cfg.cleanIps.isEmpty()) return null
        return cfg.cleanIps[cfg.activeCleanIpIndex % cfg.cleanIps.size]
    }

    fun rotateNext(context: Context): String? {
        val cfg = ModernTransportPrefs.load(context)
        if (cfg.cleanIps.isEmpty()) return null
        val nextIndex = (cfg.activeCleanIpIndex + 1) % cfg.cleanIps.size
        ModernTransportPrefs.save(context, cfg.copy(activeCleanIpIndex = nextIndex))
        return cfg.cleanIps[nextIndex]
    }

    /**
     * روی نودهای چندخطی که server آن‌ها دامنه یا IP است، server را با IP تمیز جایگزین می‌کند
     * و اگر servername/sni تنظیم نشده باشد، مقدار قبلی server را به عنوان servername حفظ می‌کند.
     */
    fun applyToProxyBlock(blockLines: List<String>, cleanIp: String): List<String> {
        val joined = blockLines.joinToString("\n")
        val isWsOrGrpc = Regex("""\bnetwork\s*:\s*(ws|grpc|h2|http)\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(joined)
        if (!isWsOrGrpc) return blockLines

        val serverRegex = Regex("""^(\s*server\s*:\s*)["']?([^"',}\s]+)["']?(.*)$""", RegexOption.IGNORE_CASE)
        val hasServerName = Regex("""\b(servername|sni)\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(joined)
        var originalServer = ""

        val updated = blockLines.map { line ->
            val m = serverRegex.find(line)
            if (m != null) {
                originalServer = m.groupValues[2].trim()
                "${m.groupValues[1]}$cleanIp${m.groupValues[3]}"
            } else {
                line
            }
        }.toMutableList()

        if (!hasServerName && originalServer.isNotBlank() && !ModernTransportPrefs.isValidIpv4(originalServer)) {
            val indent = blockLines.drop(1).firstOrNull { it.isNotBlank() }?.takeWhile { it == ' ' } ?: "    "
            updated.add("${indent}servername: \"$originalServer\"")
        }
        return updated
    }
}

object DisruptionFallbackPlanner {
    /**
     * ترتیب پیشنهادی تلاش برای اتصال در شرایط اختلال شدید.
     */
    fun buildPlan(cfg: ModernTransportConfig): List<TransportStrategy> {
        val plan = mutableListOf(TransportStrategy.MODERN_DIRECT)
        if (cfg.cleanIps.isNotEmpty()) {
            plan.add(TransportStrategy.CLEAN_IP_WS_0RTT)
        }
        plan.add(TransportStrategy.ANTI_DPI_RANDOMIZED)
        return plan.distinct()
    }
}

object ModernTransportEngine {

    /**
     * اعمال بهینه‌سازی‌های مدرن روی کانفیگ Mihomo:
     * - تزریق proxy-server-nameserver داخل dns: (در صورت فعال بودن)
     * - WebSocket 0-RTT (max-early-data + early-data-header-name)
     * - چرخش Clean IP همراه با حفظ SNI
     * - تنظیمات TUIC v5 / Hysteria2 برای پکت‌لاس بالا
     * - اعمال client-fingerprint انتخابی
     */
    fun apply(
        context: Context,
        baseYaml: String,
        config: ModernTransportConfig = ModernTransportPrefs.load(context)
    ): String {
        var yaml = baseYaml.replace("\r\n", "\n")

        if (config.enableProxyServerDnsPinning) {
            yaml = injectProxyServerNameserver(yaml, config.proxyServerNameservers)
        }

        val cleanIp = if (config.strategy.useCleanIpRotation) {
            CleanIpRotator.currentCleanIp(config)
        } else {
            null
        }

        yaml = transformProxyNodes(
            yaml = yaml,
            strategy = config.strategy,
            config = config,
            cleanIp = cleanIp
        )

        return yaml
    }

    private fun injectProxyServerNameserver(yaml: String, nameservers: List<String>): String {
        if (nameservers.isEmpty()) return yaml
        if (Regex("""^\s*proxy-server-nameserver\s*:""", RegexOption.MULTILINE).containsMatchIn(yaml)) {
            return yaml
        }
        if (!Regex("""^dns\s*:""", RegexOption.MULTILINE).containsMatchIn(yaml)) {
            return yaml
        }
        val block = buildString {
            append("  proxy-server-nameserver:\n")
            nameservers.forEach { ns ->
                append("    - \"").append(ns).append("\"\n")
            }
        }.trimEnd()

        return Regex("""^dns\s*:""", RegexOption.MULTILINE).replaceFirst(yaml, "dns:\n$block")
    }

    private fun transformProxyNodes(
        yaml: String,
        strategy: TransportStrategy,
        config: ModernTransportConfig,
        cleanIp: String?
    ): String {
        val lines = yaml.split('\n')
        val out = mutableListOf<String>()
        var inProxies = false
        var blockLines = mutableListOf<String>()

        fun flushBlock() {
            if (blockLines.isEmpty()) return
            var current = blockLines.toList()
            val joined = current.joinToString("\n")
            val isInline = joined.trimStart().startsWith("- {")

            if (!isInline) {
                // 1) Clean IP rotation برای نودهای WS/gRPC/H2
                if (!cleanIp.isNullOrBlank()) {
                    current = CleanIpRotator.applyToProxyBlock(current, cleanIp)
                }

                val updatedJoined = current.joinToString("\n")
                val indent = current.drop(1).firstOrNull { it.isNotBlank() }?.takeWhile { it == ' ' } ?: "    "

                // 2) به‌روزرسانی یا افزودن client-fingerprint برای نودهای TLS
                val isTls = Regex("""\b(tls\s*:\s*true|type\s*:\s*trojan)\b""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(updatedJoined)
                val isTlsProto = Regex("""\btype\s*:\s*(vless|vmess|trojan)\b""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(updatedJoined)
                if (isTls && isTlsProto) {
                    val fpRegex = Regex("""^(\s*client-fingerprint\s*:\s*).*$""", RegexOption.IGNORE_CASE)
                    val idx = current.indexOfFirst { fpRegex.containsMatchIn(it) }
                    if (idx >= 0) {
                        val m = current.toMutableList()
                        m[idx] = fpRegex.replace(m[idx]) { mr -> "${mr.groupValues[1]}${strategy.recommendedFingerprint}" }
                        current = m
                    } else {
                        current = current + "${indent}client-fingerprint: ${strategy.recommendedFingerprint}"
                    }
                }

                // 3) فعال‌سازی WebSocket 0-RTT (max-early-data)
                if (strategy.enableWsEarlyData &&
                    Regex("""\bws-opts\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(updatedJoined) &&
                    !Regex("""\bmax-early-data\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(updatedJoined)
                ) {
                    val m = current.toMutableList()
                    val wsIdx = m.indexOfFirst { Regex("""^\s*ws-opts\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(it) }
                    if (wsIdx >= 0) {
                        val subIndent = "$indent  "
                        m.add(wsIdx + 1, "${subIndent}max-early-data: 2048")
                        m.add(wsIdx + 2, "${subIndent}early-data-header-name: Sec-WebSocket-Protocol")
                        current = m
                    }
                }

                // 4) تنظیمات QUIC / TUIC v5 / Hysteria2
                if (config.enableQuicTuning) {
                    val m = current.toMutableList()
                    val isTuic = Regex("""\btype\s*:\s*tuic\b""", RegexOption.IGNORE_CASE).containsMatchIn(updatedJoined)
                    val isHy2 = Regex("""\btype\s*:\s*hysteria2\b""", RegexOption.IGNORE_CASE).containsMatchIn(updatedJoined)

                    if (isTuic) {
                        if (!Regex("""\breduce-rtt\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(updatedJoined)) {
                            m.add("${indent}reduce-rtt: true")
                        }
                        if (!Regex("""\bcongestion-controller\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(updatedJoined)) {
                            m.add("${indent}congestion-controller: bbr")
                        }
                    } else if (isHy2) {
                        if (!Regex("""\bup\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(updatedJoined)) {
                            m.add("${indent}up: \"${config.hy2UpMbps} Mbps\"")
                        }
                        if (!Regex("""\bdown\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(updatedJoined)) {
                            m.add("${indent}down: \"${config.hy2DownMbps} Mbps\"")
                        }
                    }
                    current = m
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
