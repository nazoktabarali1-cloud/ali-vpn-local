package com.ali.vpn.core

import android.content.Context
import java.util.Locale

enum class ResilienceProfile(
    val id: String,
    val titleFa: String,
    val recommendedMtu: Int,
    val hevConnectTimeoutMs: Int,
    val hevReadWriteTimeoutMs: Int,
    val urlTestIntervalSec: Int,
    val urlTestToleranceMs: Int,
    val keepAliveIntervalSec: Int
) {
    BALANCED(
        id = "balanced",
        titleFa = "متعادل (پیش‌فرض)",
        recommendedMtu = 1420,
        hevConnectTimeoutMs = 7000,
        hevReadWriteTimeoutMs = 90000,
        urlTestIntervalSec = 180,
        urlTestToleranceMs = 80,
        keepAliveIntervalSec = 30
    ),
    HEAVY_DISRUPTION(
        id = "heavy_disruption",
        titleFa = "اختلال شدید (پایداری حداکثری)",
        recommendedMtu = 1280,
        hevConnectTimeoutMs = 12000,
        hevReadWriteTimeoutMs = 120000,
        urlTestIntervalSec = 60,
        urlTestToleranceMs = 150,
        keepAliveIntervalSec = 15
    ),
    LOW_BANDWIDTH_CELLULAR(
        id = "low_bandwidth",
        titleFa = "اینترنت ضعیف همراه",
        recommendedMtu = 1360,
        hevConnectTimeoutMs = 10000,
        hevReadWriteTimeoutMs = 100000,
        urlTestIntervalSec = 90,
        urlTestToleranceMs = 120,
        keepAliveIntervalSec = 20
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
}

object ResilienceEngine {

    /**
     * تزریق بهینه‌سازی‌های سطح هسته Mihomo برای عبور از اختلال شدید،
     * پکت‌لاس بالا و تایم‌اوت‌های مکرر.
     */
    fun enhanceMihomoYaml(context: Context, baseYaml: String): String {
        val profile = ResiliencePrefs.getProfile(context)
        val enableSniffer = ResiliencePrefs.isSnifferEnabled(context)
        val tcpConcurrent = ResiliencePrefs.isTcpConcurrentEnabled(context)
        val injectAutoGroups = ResiliencePrefs.isAutoGroupsEnabled(context)

        val headerKeysToReplace = setOf(
            "tcp-concurrent",
            "unified-delay",
            "keep-alive-idle",
            "keep-alive-interval",
            "find-process-mode",
            "global-client-fingerprint",
            "sniffer"
        )

        val cleanedLines = mutableListOf<String>()
        var skipping = false
        for (line in baseYaml.replace("\r\n", "\n").split('\n')) {
            val isTop = line.isNotEmpty() && !line[0].isWhitespace() && !line.trimStart().startsWith("#")
            if (isTop && line.contains(':')) {
                val key = line.substringBefore(':').trim().lowercase(Locale.US)
                skipping = key in headerKeysToReplace
            }
            if (!skipping) cleanedLines.add(line)
        }

        val header = buildString {
            append("tcp-concurrent: ").append(tcpConcurrent).append('\n')
            append("unified-delay: true\n")
            append("keep-alive-idle: ").append(profile.keepAliveIntervalSec).append('\n')
            append("keep-alive-interval: ").append(profile.keepAliveIntervalSec).append('\n')
            append("find-process-mode: off\n")
            append("global-client-fingerprint: chrome\n")
            if (enableSniffer) {
                append(
                    """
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
                )
                append('\n')
            }
            append('\n')
        }

        var result = header + cleanedLines.joinToString("\n").trim() + "\n"

        if (injectAutoGroups) {
            result = injectResilientProxyGroups(result, profile)
        }

        return result
    }

    /**
     * تولید فایل پیکربندی بهینه‌شده برای hev-socks5-tunnel متناسب با پروفایل اختلال.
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
              task-stack-size: 131072
              connect-timeout: ${profile.hevConnectTimeoutMs}
              read-write-timeout: ${profile.hevReadWriteTimeoutMs}
              log-file: $hevLogPath
              log-level: warn
        """.trimIndent() + "\n"
    }

    /**
     * استخراج نام نودها و افزودن دو گروه هوشمند:
     * - AUTO-FAST (url-test): انتخاب سریع‌ترین سرور
     * - AUTO-FALLBACK (fallback): سوییچ خودکار روی سرور سالم بعدی هنگام قطع شدن
     */
    private fun injectResilientProxyGroups(yaml: String, profile: ResilienceProfile): String {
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
            |    url: http://www.gstatic.com/generate_204
            |    interval: ${profile.urlTestIntervalSec}
            |    tolerance: ${profile.urlTestToleranceMs}
            |    lazy: false
            |    proxies:
            |$nodeLines
            |  - name: "AUTO-FALLBACK"
            |    type: fallback
            |    url: http://www.gstatic.com/generate_204
            |    interval: ${(profile.urlTestIntervalSec / 2).coerceAtLeast(30)}
            |    lazy: false
            |    proxies:
            |$nodeLines
        """.trimMargin()

        return if (Regex("""^proxy-groups\s*:""", RegexOption.MULTILINE).containsMatchIn(yaml)) {
            Regex("""^proxy-groups\s*:""", RegexOption.MULTILINE).replaceFirst(
                yaml,
                "proxy-groups:\n$extraGroups"
            )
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
