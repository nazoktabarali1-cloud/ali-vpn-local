package com.ali.vpn.core

import android.content.Context
import java.util.Locale

enum class ResilienceProfile(
    val id: String,
    val titleFa: String,
    val recommendedMtu: Int,
    val hevConnectTimeoutMs: Int,
    val hevReadWriteTimeoutMs: Int,
    val hevTaskStackSize: Int,
    val urlTestIntervalSec: Int,
    val urlTestToleranceMs: Int,
    val fallbackIntervalSec: Int,
    val keepAliveIdleSec: Int,
    val keepAliveIntervalSec: Int,
    val probeTimeoutMs: Int
) {
    BALANCED(
        id = "balanced",
        titleFa = "متعادل (پیش‌فرض)",
        recommendedMtu = 1420,
        hevConnectTimeoutMs = 7000,
        hevReadWriteTimeoutMs = 90000,
        hevTaskStackSize = 131072,
        urlTestIntervalSec = 180,
        urlTestToleranceMs = 80,
        fallbackIntervalSec = 90,
        keepAliveIdleSec = 30,
        keepAliveIntervalSec = 30,
        probeTimeoutMs = 3500
    ),
    LOW_BANDWIDTH_CELLULAR(
        id = "low_bandwidth",
        titleFa = "اینترنت ضعیف همراه",
        recommendedMtu = 1360,
        hevConnectTimeoutMs = 10000,
        hevReadWriteTimeoutMs = 110000,
        hevTaskStackSize = 131072,
        urlTestIntervalSec = 90,
        urlTestToleranceMs = 120,
        fallbackIntervalSec = 45,
        keepAliveIdleSec = 20,
        keepAliveIntervalSec = 18,
        probeTimeoutMs = 4500
    ),
    HEAVY_DISRUPTION(
        id = "heavy_disruption",
        titleFa = "اختلال شدید (پایداری بالا)",
        recommendedMtu = 1280,
        hevConnectTimeoutMs = 12000,
        hevReadWriteTimeoutMs = 135000,
        hevTaskStackSize = 163840,
        urlTestIntervalSec = 60,
        urlTestToleranceMs = 150,
        fallbackIntervalSec = 30,
        keepAliveIdleSec = 15,
        keepAliveIntervalSec = 12,
        probeTimeoutMs = 5500
    ),
    EXTREME_BLACKOUT(
        id = "extreme_blackout",
        titleFa = "اختلال فوق‌العاده شدید (حالت بقا)",
        recommendedMtu = 1280,
        hevConnectTimeoutMs = 16000,
        hevReadWriteTimeoutMs = 180000,
        hevTaskStackSize = 196608,
        urlTestIntervalSec = 40,
        urlTestToleranceMs = 220,
        fallbackIntervalSec = 20,
        keepAliveIdleSec = 10,
        keepAliveIntervalSec = 10,
        probeTimeoutMs = 7000
    );

    companion object {
        fun fromId(raw: String?): ResilienceProfile {
            return entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: HEAVY_DISRUPTION
        }
    }
}

object ResiliencePrefs {
    private const val PREFS_NAME = "ali_vpn_resilience"
    private const val KEY_PROFILE = "resilience_profile"
    private const val KEY_AUTO_GROUPS = "inject_auto_groups"
    private const val KEY_SNIFFER = "enable_sniffer"
    private const val KEY_TCP_CONCURRENT = "tcp_concurrent"
    private const val KEY_HARDEN_DNS = "harden_dns"
    private const val KEY_FINGERPRINT_HARDEN = "fingerprint_harden"
    private const val KEY_PROBE_URL = "probe_url"

    const val DEFAULT_PROBE_URL = "http://www.gstatic.com/generate_204"
    val FALLBACK_PROBE_URLS = listOf(
        "http://www.gstatic.com/generate_204",
        "http://cp.cloudflare.com/generate_204",
        "http://connectivitycheck.gstatic.com/generate_204"
    )

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getProfile(ctx: Context): ResilienceProfile =
        ResilienceProfile.fromId(sp(ctx).getString(KEY_PROFILE, ResilienceProfile.HEAVY_DISRUPTION.id))

    fun setProfile(ctx: Context, profile: ResilienceProfile) {
        sp(ctx).edit().putString(KEY_PROFILE, profile.id).apply()
    }

    fun isAutoGroupsEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_AUTO_GROUPS, true)
    fun setAutoGroupsEnabled(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean(KEY_AUTO_GROUPS, enabled).apply()
    }

    fun isSnifferEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_SNIFFER, true)
    fun setSnifferEnabled(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean(KEY_SNIFFER, enabled).apply()
    }

    fun isTcpConcurrentEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_TCP_CONCURRENT, true)
    fun setTcpConcurrentEnabled(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean(KEY_TCP_CONCURRENT, enabled).apply()
    }

    fun isHardenedDnsEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_HARDEN_DNS, true)
    fun setHardenedDnsEnabled(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean(KEY_HARDEN_DNS, enabled).apply()
    }

    fun isFingerprintHardenEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_FINGERPRINT_HARDEN, true)
    fun setFingerprintHardenEnabled(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean(KEY_FINGERPRINT_HARDEN, enabled).apply()
    }

    fun getProbeUrl(ctx: Context): String =
        sp(ctx).getString(KEY_PROBE_URL, DEFAULT_PROBE_URL).orEmpty().ifBlank { DEFAULT_PROBE_URL }

    fun setProbeUrl(ctx: Context, url: String) {
        sp(ctx).edit().putString(KEY_PROBE_URL, url.trim().ifBlank { DEFAULT_PROBE_URL }).apply()
    }
}

data class ResilienceMetricsInput(
    val avgPingMs: Int,
    val jitterMs: Int,
    val lossPercent: Int
)

data class ResilienceRecommendation(
    val profile: ResilienceProfile,
    val reasonFa: String
)

object AdaptiveResilienceAdvisor {
    /**
     * بر اساس وضعیت واقعی شبکه (پینگ، Jitter و پکت‌لاس)، مناسب‌ترین پروفایل
     * را برای پایداری اتصال پیشنهاد می‌دهد.
     */
    fun recommend(metrics: ResilienceMetricsInput): ResilienceRecommendation {
        return when {
            metrics.avgPingMs <= 0 || metrics.lossPercent >= 40 ->
                ResilienceRecommendation(
                    profile = ResilienceProfile.EXTREME_BLACKOUT,
                    reasonFa = "پکت‌لاس بالا (${metrics.lossPercent}%) یا قطع مکرر؛ حالت بقا با MTU 1280 و تایم‌اوت بالا توصیه می‌شود."
                )

            metrics.lossPercent >= 18 || metrics.avgPingMs >= 700 || metrics.jitterMs >= 160 ->
                ResilienceRecommendation(
                    profile = ResilienceProfile.HEAVY_DISRUPTION,
                    reasonFa = "تاخیر یا نوسان شدید (${metrics.avgPingMs}ms / jitter ${metrics.jitterMs}ms)؛ پروفایل اختلال شدید مناسب‌تر است."
                )

            metrics.avgPingMs >= 320 || metrics.jitterMs >= 70 ->
                ResilienceRecommendation(
                    profile = ResilienceProfile.LOW_BANDWIDTH_CELLULAR,
                    reasonFa = "شبکه نسبتاً ضعیف یا همراه؛ پروفایل اینترنت ضعیف همراه تعادل خوبی می‌سازد."
                )

            else ->
                ResilienceRecommendation(
                    profile = ResilienceProfile.BALANCED,
                    reasonFa = "کیفیت شبکه مناسب است؛ پروفایل متعادل کمترین مصرف منابع را دارد."
                )
        }
    }
}

object ResilienceEngine {

    /**
     * اعمال بهینه‌سازی‌های عمیق سطح هسته Mihomo:
     * - اتصال همزمان TCP و حذف سربار handshake از پینگ
     * - Keep-Alive تهاجمی برای شبکه‌های همراه
     * - Sniffer برای بازرسی SNI در زمان اختلال DNS
     * - DNS مقاوم در برابر مسمومیت (Anti-Poisoning)
     * - اضافه کردن client-fingerprint: chrome روی نودهای TLS فاقد fingerprint
     * - تزریق گروه‌های هوشمند AUTO-FAST / AUTO-FALLBACK / AUTO-BALANCE
     */
    fun enhanceMihomoYaml(context: Context, baseYaml: String): String {
        val profile = ResiliencePrefs.getProfile(context)
        val enableSniffer = ResiliencePrefs.isSnifferEnabled(context)
        val tcpConcurrent = ResiliencePrefs.isTcpConcurrentEnabled(context)
        val hardenDns = ResiliencePrefs.isHardenedDnsEnabled(context)
        val fingerprintHarden = ResiliencePrefs.isFingerprintHardenEnabled(context)
        val injectAutoGroups = ResiliencePrefs.isAutoGroupsEnabled(context)
        val probeUrl = ResiliencePrefs.getProbeUrl(context)

        val keysToReplace = buildSet {
            add("tcp-concurrent")
            add("unified-delay")
            add("keep-alive-idle")
            add("keep-alive-interval")
            add("disable-keep-alive")
            add("find-process-mode")
            add("global-client-fingerprint")
            add("sniffer")
            if (hardenDns) add("dns")
        }

        val cleanedLines = mutableListOf<String>()
        var skipping = false
        for (line in baseYaml.replace("\r\n", "\n").split('\n')) {
            val isTop = line.isNotEmpty() && !line[0].isWhitespace() && !line.trimStart().startsWith("#")
            if (isTop && line.contains(':')) {
                val key = line.substringBefore(':').trim().lowercase(Locale.US)
                skipping = key in keysToReplace
            }
            if (!skipping) cleanedLines.add(line)
        }

        val header = buildString {
            append("tcp-concurrent: ").append(tcpConcurrent).append('\n')
            append("unified-delay: true\n")
            append("disable-keep-alive: false\n")
            append("keep-alive-idle: ").append(profile.keepAliveIdleSec).append('\n')
            append("keep-alive-interval: ").append(profile.keepAliveIntervalSec).append('\n')
            append("find-process-mode: off\n")
            append("global-client-fingerprint: chrome\n")
            if (enableSniffer) {
                append(buildSnifferBlock()).append('\n')
            }
            if (hardenDns) {
                append(buildHardenedDnsBlock()).append('\n')
            }
            append('\n')
        }

        var result = header + cleanedLines.joinToString("\n").trim() + "\n"

        if (fingerprintHarden) {
            result = hardenProxyNodes(result)
        }

        if (injectAutoGroups) {
            result = injectResilientProxyGroups(result, profile, probeUrl)
        }

        return result
    }

    /**
     * پیکربندی بهینه‌شده برای تونل hev-socks5-tunnel متناسب با پروفایل اختلال.
     */
    fun buildHevTunnelYaml(
        context: Context,
        mixedPort: Int,
        ipv6Active: Boolean,
        hevLogPath: String
    ): String {
        val profile = ResiliencePrefs.getProfile(context)
        val ipv6Line = if (ipv6Active) "\n  ipv6: fc00::1" else ""
        return """
            tunnel:
              name: tun0
              mtu: ${profile.recommendedMtu}
              multi-queue: false
              ipv4: 172.19.0.1$ipv6Line
            socks5:
              port: $mixedPort
              address: 127.0.0.1
              udp: udp
            misc:
              task-stack-size: ${profile.hevTaskStackSize}
              connect-timeout: ${profile.hevConnectTimeoutMs}
              read-write-timeout: ${profile.hevReadWriteTimeoutMs}
              log-file: $hevLogPath
              log-level: warn
        """.trimIndent() + "\n"
    }

    private fun buildSnifferBlock(): String = """
        sniffer:
          enable: true
          parse-pure-ip: true
          override-destination: true
          sniff:
            HTTP:
              ports: [80, 8080-8880]
              override-destination: true
            TLS:
              ports: [443, 8443]
            QUIC:
              ports: [443, 8443]
          skip-domain:
            - "Mijia Cloud"
            - "+.push.apple.com"
    """.trimIndent()

    private fun buildHardenedDnsBlock(): String = """
        dns:
          enable: true
          ipv6: false
          prefer-h3: false
          use-hosts: true
          respect-rules: false
          enhanced-mode: fake-ip
          fake-ip-range: 198.18.0.1/16
          fake-ip-filter:
            - "*.lan"
            - "*.local"
            - "+.msftconnecttest.com"
            - "+.msftncsi.com"
            - "+.pool.ntp.org"
          default-nameserver:
            - 1.1.1.1
            - 8.8.8.8
            - 223.5.5.5
          nameserver:
            - "https://1.1.1.1/dns-query"
            - "https://dns.google/dns-query"
            - "tls://1.1.1.1:853"
          fallback:
            - "https://dns.quad9.net/dns-query"
            - "tls://dns.google:853"
          fallback-filter:
            geoip: false
            ipcidr:
              - 240.0.0.0/4
              - 0.0.0.0/32
          nameserver-policy:
            "+.ir": "223.5.5.5"
            "+.local": "223.5.5.5"
    """.trimIndent()

    /**
     * روی نودهای چندخطی TLS (vless / trojan / vmess) اگر client-fingerprint تعریف نشده باشد،
     * به‌صورت امن chrome اضافه می‌کند تا الگوی TLS کمتر در DPI متمایز شود.
     */
    private fun hardenProxyNodes(yaml: String): String {
        val lines = yaml.split('\n')
        val out = mutableListOf<String>()
        var inProxies = false
        var blockLines = mutableListOf<String>()

        fun flushBlock() {
            if (blockLines.isEmpty()) return
            val joined = blockLines.joinToString("\n")
            val isInlineMap = joined.trimStart().startsWith("- {")
            val isTlsNode = Regex("""\b(tls\s*:\s*true|type\s*:\s*trojan)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(joined)
            val isSupportedProto = Regex("""\btype\s*:\s*(vless|vmess|trojan)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(joined)
            val hasFingerprint = Regex("""\bclient-fingerprint\s*:""", RegexOption.IGNORE_CASE)
                .containsMatchIn(joined)

            if (!isInlineMap && isTlsNode && isSupportedProto && !hasFingerprint) {
                val indent = blockLines.drop(1)
                    .firstOrNull { it.isNotBlank() }
                    ?.takeWhile { it == ' ' }
                    ?: "    "
                blockLines.add("${indent}client-fingerprint: chrome")
            }
            out.addAll(blockLines)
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

    /**
     * تزریق سه گروه هوشمند بدون دست زدن به گروه اصلی PROXY:
     * - AUTO-FAST (url-test)
     * - AUTO-FALLBACK (fallback)
     * - AUTO-BALANCE (load-balance با consistent-hashing)
     */
    private fun injectResilientProxyGroups(
        yaml: String,
        profile: ResilienceProfile,
        probeUrl: String
    ): String {
        if (yaml.contains("name: \"AUTO-FAST\"") || yaml.contains("name: AUTO-FAST")) {
            return yaml
        }

        val nodeNames = extractProxyNodeNames(yaml)
        if (nodeNames.size < 2) return yaml

        val esc = { v: String -> v.replace("\\", "\\\\").replace("\"", "\\\"") }
        val nodeLines = nodeNames.joinToString("\n") { "      - \"${esc(it)}\"" }

        val extraGroups = """
            |  - name: "AUTO-FAST"
            |    type: url-test
            |    url: $probeUrl
            |    interval: ${profile.urlTestIntervalSec}
            |    tolerance: ${profile.urlTestToleranceMs}
            |    timeout: ${profile.probeTimeoutMs}
            |    lazy: false
            |    proxies:
            |$nodeLines
            |  - name: "AUTO-FALLBACK"
            |    type: fallback
            |    url: $probeUrl
            |    interval: ${profile.fallbackIntervalSec}
            |    timeout: ${profile.probeTimeoutMs}
            |    lazy: false
            |    proxies:
            |$nodeLines
            |  - name: "AUTO-BALANCE"
            |    type: load-balance
            |    strategy: consistent-hashing
            |    url: $probeUrl
            |    interval: ${profile.urlTestIntervalSec}
            |    timeout: ${profile.probeTimeoutMs}
            |    lazy: false
            |    proxies:
            |$nodeLines
        """.trimMargin()

        val regex = Regex("""^proxy-groups\s*:""", RegexOption.MULTILINE)
        return if (regex.containsMatchIn(yaml)) {
            regex.replaceFirst(yaml, "proxy-groups:\n$extraGroups")
        } else {
            yaml
        }
    }

    private fun extractProxyNodeNames(yaml: String): List<String> {
        val names = mutableListOf<String>()
        var inProxies = false
        val nameRegex = Regex("""name\s*:\s*["']?([^"',}\n]+)["']?""")
        for (line in yaml.lineSequence()) {
            val isTop = line.isNotEmpty() && !line[0].isWhitespace() && !line.trimStart().startsWith("#")
            if (isTop) {
                inProxies = line.trim().lowercase(Locale.US).startsWith("proxies:")
            } else if (inProxies && line.trimStart().startsWith("-")) {
                val n = nameRegex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                if (n.isNotEmpty() && !NodeFilterHelper.isInfoNode(n)) {
                    names.add(n)
                }
            }
        }
        return names.distinct()
    }
}
