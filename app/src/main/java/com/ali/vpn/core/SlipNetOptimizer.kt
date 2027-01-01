package com.ali.vpn.core

import android.content.Context
import com.ali.vpn.VpnState
import java.util.Locale

enum class SlipNetProfile(
    val id: String,
    val titleFa: String,
    val tunnelMtu: Int,
    val hevConnectTimeoutMs: Int,
    val hevReadWriteTimeoutMs: Int,
    val hevTaskStackSize: Int,
    val keepAliveIdleSec: Int,
    val keepAliveIntervalSec: Int,
    val blockQuicUdp443: Boolean,
    val disableSniffer: Boolean
) {
    CONSERVATIVE(
        id = "conservative",
        titleFa = "پایداری حداکثری (مناسب DNS Tunnel)",
        tunnelMtu = 1280,
        hevConnectTimeoutMs = 18000,
        hevReadWriteTimeoutMs = 180000,
        hevTaskStackSize = 196608,
        keepAliveIdleSec = 20,
        keepAliveIntervalSec = 15,
        blockQuicUdp443 = true,
        disableSniffer = true
    ),
    BALANCED(
        id = "balanced",
        titleFa = "متعادل (وبگردی و پیام‌رسان)",
        tunnelMtu = 1280,
        hevConnectTimeoutMs = 12000,
        hevReadWriteTimeoutMs = 120000,
        hevTaskStackSize = 163840,
        keepAliveIdleSec = 25,
        keepAliveIntervalSec = 20,
        blockQuicUdp443 = true,
        disableSniffer = false
    );

    companion object {
        fun fromId(raw: String?): SlipNetProfile =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: CONSERVATIVE
    }
}

data class SlipNetConfig(
    val enabled: Boolean = false,
    val profile: SlipNetProfile = SlipNetProfile.CONSERVATIVE,
    val bridgeHost: String = "127.0.0.1",
    val bridgePort: Int = 1080,
    val bridgeUdpEnabled: Boolean = false,
    val bypassDomesticIr: Boolean = true,
    val resolverBypassList: List<String> = listOf(
        "1.1.1.1",
        "8.8.8.8",
        "9.9.9.9"
    )
)

object SlipNetPrefs {
    private const val PREFS_NAME = "ali_vpn_slipnet"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PROFILE = "profile"
    private const val KEY_BRIDGE_HOST = "bridge_host"
    private const val KEY_BRIDGE_PORT = "bridge_port"
    private const val KEY_BRIDGE_UDP = "bridge_udp"
    private const val KEY_BYPASS_IR = "bypass_ir"
    private const val KEY_RESOLVERS = "resolvers"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(ctx: Context): SlipNetConfig {
        val p = sp(ctx)
        val rawResolvers = p.getString(KEY_RESOLVERS, "1.1.1.1\n8.8.8.8\n9.9.9.9").orEmpty()
        val resolvers = rawResolvers.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
        return SlipNetConfig(
            enabled = p.getBoolean(KEY_ENABLED, false),
            profile = SlipNetProfile.fromId(p.getString(KEY_PROFILE, SlipNetProfile.CONSERVATIVE.id)),
            bridgeHost = p.getString(KEY_BRIDGE_HOST, "127.0.0.1").orEmpty().ifBlank { "127.0.0.1" },
            bridgePort = p.getInt(KEY_BRIDGE_PORT, 1080).coerceIn(1024, 65535),
            bridgeUdpEnabled = p.getBoolean(KEY_BRIDGE_UDP, false),
            bypassDomesticIr = p.getBoolean(KEY_BYPASS_IR, true),
            resolverBypassList = resolvers.ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
        )
    }

    fun save(ctx: Context, cfg: SlipNetConfig) {
        sp(ctx).edit()
            .putBoolean(KEY_ENABLED, cfg.enabled)
            .putString(KEY_PROFILE, cfg.profile.id)
            .putString(KEY_BRIDGE_HOST, cfg.bridgeHost.trim().ifBlank { "127.0.0.1" })
            .putInt(KEY_BRIDGE_PORT, cfg.bridgePort.coerceIn(1024, 65535))
            .putBoolean(KEY_BRIDGE_UDP, cfg.bridgeUdpEnabled)
            .putBoolean(KEY_BYPASS_IR, cfg.bypassDomesticIr)
            .putString(KEY_RESOLVERS, cfg.resolverBypassList.joinToString("\n"))
            .apply()
    }
}

object SlipNetOptimizer {
    const val SLIPNET_BRIDGE_NAME = "SLIPNET-BRIDGE"

    /**
     * تشخیص سریع اینکه آیا متن ورودی یا نام پروفایل مربوط به SlipNet / DNS Tunnel است یا خیر.
     */
    fun looksLikeSlipNetConfig(rawText: String): Boolean {
        val lower = rawText.lowercase(Locale.US)
        return lower.startsWith("slipnet://") ||
            lower.startsWith("slipstream://") ||
            lower.startsWith("dnstt://") ||
            lower.contains("slipnet") ||
            lower.contains("slipstream")
    }

    /**
     * اعمال بهینه‌سازی‌های مخصوص SlipNet روی فایل YAML هسته Mihomo:
     * - تزریق نود محلی SLIPNET-BRIDGE (پورت SOCKS5)
     * - افزودن آن به ابتدای گروه PROXY (در صورت نبود)
     * - تنظیم DNS و bypass کردن resolverها برای جلوگیری از لوپ داخل TUN
     * - غیرفعال کردن TFO و بلاک کردن QUIC/UDP:443 برای جلوگیری از اشباع تانل
     * - بهینه‌سازی keep-alive و unified-delay برای تاخیر بالا
     */
    fun applyToMihomoYaml(
        context: Context,
        baseYaml: String,
        cfg: SlipNetConfig = SlipNetPrefs.load(context)
    ): String {
        if (!cfg.enabled) return baseYaml

        var yaml = baseYaml.replace("\r\n", "\n")

        // ۱) تزریق یا جایگزینی هدرهای حساس به تاخیر بالا
        yaml = replaceTopLevelHeaders(yaml, cfg.profile)

        // ۲) تزریق نود محلی SOCKS5 برای اتصال به SlipNet
        yaml = injectBridgeProxy(yaml, cfg)

        // ۳) اضافه کردن SLIPNET-BRIDGE به گروه PROXY تا به راحتی انتخاب شود
        yaml = injectBridgeIntoProxyGroup(yaml)

        // ۴) تزریق قوانین ضد اشباع (بلاک QUIC روی UDP:443، مستقیم کردن Resolverها و دامنه‌های .ir)
        yaml = injectSlipNetRules(yaml, cfg)

        // ۵) خاموش کردن tfo روی نودها جهت جلوگیری از قطع خاموش در شبکه‌های همراه
        yaml = disableTfoOnNodes(yaml)

        VpnState.addLog("[SlipNetOptimizer] Applied (${cfg.profile.id}) -> ${cfg.bridgeHost}:${cfg.bridgePort}")
        return yaml
    }

    /**
     * تولید پیکربندی بهینه‌شده برای hev-socks5-tunnel در شرایط تاخیر بالای SlipNet / DNS Tunnel.
     */
    fun buildHevTunnelYaml(
        mixedPort: Int,
        ipv6Active: Boolean,
        hevLogPath: String,
        cfg: SlipNetConfig
    ): String {
        val p = cfg.profile
        val ipv6Line = if (ipv6Active) "\n  ipv6: fc00::1" else ""
        return """
            tunnel:
              name: tun0
              mtu: ${p.tunnelMtu}
              multi-queue: false
              ipv4: 172.19.0.1$ipv6Line
            socks5:
              port: $mixedPort
              address: 127.0.0.1
              udp: ${if (cfg.bridgeUdpEnabled) "udp" else "tcp"}
            misc:
              task-stack-size: ${p.hevTaskStackSize}
              connect-timeout: ${p.hevConnectTimeoutMs}
              read-write-timeout: ${p.hevReadWriteTimeoutMs}
              log-file: $hevLogPath
              log-level: warn
        """.trimIndent() + "\n"
    }

    private fun replaceTopLevelHeaders(yaml: String, profile: SlipNetProfile): String {
        val skipKeys = buildSet {
            add("keep-alive-idle")
            add("keep-alive-interval")
            add("disable-keep-alive")
            add("unified-delay")
            add("tcp-concurrent")
            if (profile.disableSniffer) add("sniffer")
        }

        val cleaned = mutableListOf<String>()
        var skipping = false
        for (line in yaml.split('\n')) {
            val isTop = line.isNotEmpty() && !line[0].isWhitespace() && !line.trimStart().startsWith("#")
            if (isTop && line.contains(':')) {
                val key = line.substringBefore(':').trim().lowercase(Locale.US)
                skipping = key in skipKeys
            }
            if (!skipping) cleaned.add(line)
        }

        val header = buildString {
            appendLine("unified-delay: true")
            appendLine("tcp-concurrent: false")
            appendLine("disable-keep-alive: false")
            appendLine("keep-alive-idle: ${profile.keepAliveIdleSec}")
            appendLine("keep-alive-interval: ${profile.keepAliveIntervalSec}")
            if (profile.disableSniffer) {
                appendLine("sniffer:")
                appendLine("  enable: false")
            }
            appendLine()
        }
        return header + cleaned.joinToString("\n").trim() + "\n"
    }

    private fun injectBridgeProxy(yaml: String, cfg: SlipNetConfig): String {
        if (yaml.contains("name: \"$SLIPNET_BRIDGE_NAME\"")) return yaml
        val block = """
            |  - name: "$SLIPNET_BRIDGE_NAME"
            |    type: socks5
            |    server: ${cfg.bridgeHost}
            |    port: ${cfg.bridgePort}
            |    udp: ${cfg.bridgeUdpEnabled}
        """.trimMargin()

        val regex = Regex("""^proxies\s*:""", RegexOption.MULTILINE)
        return if (regex.containsMatchIn(yaml)) {
            regex.replaceFirst(yaml, "proxies:\n$block")
        } else {
            "proxies:\n$block\n\n$yaml"
        }
    }

    private fun injectBridgeIntoProxyGroup(yaml: String): String {
        if (Regex("""^\s*-\s*["']?$SLIPNET_BRIDGE_NAME["']?\s*$""", RegexOption.MULTILINE).containsMatchIn(yaml)) {
            return yaml
        }
        val groupRegex = Regex(
            """(-\s*name:\s*["']?PROXY["']?[\s\S]*?proxies:\s*\n)""",
            RegexOption.IGNORE_CASE
        )
        return if (groupRegex.containsMatchIn(yaml)) {
            groupRegex.replaceFirst(yaml) { m ->
                "${m.groupValues[1]}      - \"$SLIPNET_BRIDGE_NAME\"\n"
            }
        } else {
            yaml
        }
    }

    private fun injectSlipNetRules(yaml: String, cfg: SlipNetConfig): String {
        val ruleLines = buildList {
            // جلوگیری از لوپ شدن resolverهای تانل داخل TUN
            cfg.resolverBypassList.forEach { ip ->
                if (ModernTransportPrefs.isValidIpv4(ip)) {
                    add("  - IP-CIDR,$ip/32,DIRECT,no-resolve")
                }
            }
            // جلوگیری از لوپ شدن خود پل محلی
            if (ModernTransportPrefs.isValidIpv4(cfg.bridgeHost)) {
                add("  - IP-CIDR,${cfg.bridgeHost}/32,DIRECT,no-resolve")
            }
            // بستن QUIC روی UDP:443 تا مرورگر سریع روی HTTP/2 (TCP) بیفتد
            if (cfg.profile.blockQuicUdp443) {
                add("  - AND,((NETWORK,UDP),(DST-PORT,443)),REJECT")
            }
            if (cfg.bypassDomesticIr) {
                add("  - DOMAIN-SUFFIX,ir,DIRECT")
            }
        }

        if (ruleLines.isEmpty()) return yaml
        val block = ruleLines.joinToString("\n")
        val rulesRegex = Regex("""^rules\s*:""", RegexOption.MULTILINE)
        return if (rulesRegex.containsMatchIn(yaml)) {
            rulesRegex.replaceFirst(yaml, "rules:\n$block")
        } else {
            "$yaml\nrules:\n$block\n  - MATCH,$SLIPNET_BRIDGE_NAME\n"
        }
    }

    private fun disableTfoOnNodes(yaml: String): String {
        val tfoRegex = Regex("""^(\s*tfo\s*:\s*).*$""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
        return tfoRegex.replace(yaml) { m -> "${m.groupValues[1]}false" }
    }

    fun buildSummary(cfg: SlipNetConfig): String {
        if (!cfg.enabled) return "بهینه‌ساز SlipNet خاموش است."
        return "SlipNet فعال (${cfg.profile.titleFa}) | پل: ${cfg.bridgeHost}:${cfg.bridgePort} | MTU: ${cfg.profile.tunnelMtu}"
    }
}
