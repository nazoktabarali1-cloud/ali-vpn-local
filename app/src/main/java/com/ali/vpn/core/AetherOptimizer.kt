package com.ali.vpn.core

import android.content.Context
import com.ali.vpn.VpnState
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

data class AetherParsedConfig(
    val rawUri: String,
    val name: String,
    val host: String,
    val port: Int,
    val protocol: String,      // masque | wireguard | ...
    val scanMode: String,      // balanced | fast | thorough | ...
    val ipVersion: String,     // v4 | v6 | dual
    val transport: String,     // h2 | h3 | quic
    val torMode: String,       // chain | off | ...
    val torBridges: String,    // auto | ...
    val torRelays: String      // auto | ...
) {
    val isTorChained: Boolean
        get() = torMode.equals("chain", ignoreCase = true) || torMode.equals("on", ignoreCase = true)

    val isHttp2Only: Boolean
        get() = transport.equals("h2", ignoreCase = true) || transport.equals("tcp", ignoreCase = true)
}

enum class AetherProfile(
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
    MASQUE_H2(
        id = "masque_h2",
        titleFa = "MASQUE / H2 (متعادل و پایدار)",
        tunnelMtu = 1280,
        hevConnectTimeoutMs = 12000,
        hevReadWriteTimeoutMs = 120000,
        hevTaskStackSize = 163840,
        keepAliveIdleSec = 20,
        keepAliveIntervalSec = 15,
        blockQuicUdp443 = true,
        disableSniffer = false
    ),
    MASQUE_TOR_CHAIN(
        id = "masque_tor_chain",
        titleFa = "MASQUE + Tor Chain (حداکثر پایداری و تاخیر بالا)",
        tunnelMtu = 1280,
        hevConnectTimeoutMs = 22000,
        hevReadWriteTimeoutMs = 200000,
        hevTaskStackSize = 196608,
        keepAliveIdleSec = 15,
        keepAliveIntervalSec = 15,
        blockQuicUdp443 = true,
        disableSniffer = true
    );

    companion object {
        fun fromId(raw: String?): AetherProfile =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: MASQUE_H2
    }
}

data class AetherConfig(
    val enabled: Boolean = false,
    val profile: AetherProfile = AetherProfile.MASQUE_H2,
    val bridgeHost: String = "127.0.0.1",
    val bridgePort: Int = 1081,
    val bridgeUdpEnabled: Boolean = false,
    val bypassDomesticIr: Boolean = true,
    val lastParsedUri: String = "",
    val endpointBypassList: List<String> = listOf("162.159.198.207")
)

object AetherPrefs {
    private const val PREFS_NAME = "ali_vpn_aether"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PROFILE = "profile"
    private const val KEY_BRIDGE_HOST = "bridge_host"
    private const val KEY_BRIDGE_PORT = "bridge_port"
    private const val KEY_BRIDGE_UDP = "bridge_udp"
    private const val KEY_BYPASS_IR = "bypass_ir"
    private const val KEY_LAST_URI = "last_uri"
    private const val KEY_ENDPOINTS = "endpoints"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(ctx: Context): AetherConfig {
        val p = sp(ctx)
        val rawEndpoints = p.getString(KEY_ENDPOINTS, "162.159.198.207").orEmpty()
        val endpoints = rawEndpoints.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && ModernTransportPrefs.isValidIpv4(it) }
            .distinct()
            .toList()
        return AetherConfig(
            enabled = p.getBoolean(KEY_ENABLED, false),
            profile = AetherProfile.fromId(p.getString(KEY_PROFILE, AetherProfile.MASQUE_H2.id)),
            bridgeHost = p.getString(KEY_BRIDGE_HOST, "127.0.0.1").orEmpty().ifBlank { "127.0.0.1" },
            bridgePort = p.getInt(KEY_BRIDGE_PORT, 1081).coerceIn(1024, 65535),
            bridgeUdpEnabled = p.getBoolean(KEY_BRIDGE_UDP, false),
            bypassDomesticIr = p.getBoolean(KEY_BYPASS_IR, true),
            lastParsedUri = p.getString(KEY_LAST_URI, "").orEmpty(),
            endpointBypassList = endpoints
        )
    }

    fun save(ctx: Context, cfg: AetherConfig) {
        sp(ctx).edit()
            .putBoolean(KEY_ENABLED, cfg.enabled)
            .putString(KEY_PROFILE, cfg.profile.id)
            .putString(KEY_BRIDGE_HOST, cfg.bridgeHost.trim().ifBlank { "127.0.0.1" })
            .putInt(KEY_BRIDGE_PORT, cfg.bridgePort.coerceIn(1024, 65535))
            .putBoolean(KEY_BRIDGE_UDP, cfg.bridgeUdpEnabled)
            .putBoolean(KEY_BYPASS_IR, cfg.bypassDomesticIr)
            .putString(KEY_LAST_URI, cfg.lastParsedUri.trim())
            .putString(KEY_ENDPOINTS, cfg.endpointBypassList.joinToString("\n"))
            .apply()
    }
}

object AetherUriParser {

    fun isAetherUri(raw: String): Boolean =
        raw.trim().lowercase(Locale.US).startsWith("aether://")

    /**
     * تجزیه لینک aether:// مانند:
     * aether://162.159.198.207:443?protocol=masque&scan=balanced&ip=v4&transport=h2&tor=chain&tor_bridges=auto&tor_relays=auto#VPN_PATTNG%40
     */
    fun parse(rawUri: String): AetherParsedConfig? = runCatching {
        val trimmed = rawUri.trim()
        if (!isAetherUri(trimmed)) return@runCatching null

        val uri = URI(trimmed)
        val host = uri.host?.trim()?.removePrefix("[")?.removeSuffix("]").orEmpty()
        if (host.isEmpty()) return@runCatching null
        val port = if (uri.port > 0) uri.port else 443

        val params = LinkedHashMap<String, String>()
        uri.rawQuery.orEmpty().split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val k = urlDecode(pair.substringBefore('=')).trim().lowercase(Locale.US)
            val v = if (pair.contains('=')) urlDecode(pair.substringAfter('=')).trim() else ""
            if (k.isNotEmpty()) params[k] = v
        }

        val name = uri.rawFragment
            ?.let { urlDecode(it).trim() }
            ?.takeIf { it.isNotEmpty() }
            ?: "Aether-$host"

        AetherParsedConfig(
            rawUri = trimmed,
            name = name,
            host = host,
            port = port,
            protocol = params["protocol"].orEmpty().ifBlank { "masque" },
            scanMode = params["scan"].orEmpty().ifBlank { "balanced" },
            ipVersion = params["ip"].orEmpty().ifBlank { "v4" },
            transport = params["transport"].orEmpty().ifBlank { "h2" },
            torMode = params["tor"].orEmpty().ifBlank { "off" },
            torBridges = params["tor_bridges"].orEmpty().ifBlank { "auto" },
            torRelays = params["tor_relays"].orEmpty().ifBlank { "auto" }
        )
    }.getOrNull()

    /**
     * اعمال خودکار بهترین پروفایل بر اساس لینک aether:// ورودی
     * و اضافه کردن IP اندپوینت آن به لیست Bypass برای جلوگیری از لوپ شدن TUN.
     */
    fun importAndOptimize(context: Context, rawUri: String): AetherParsedConfig? {
        val parsed = parse(rawUri) ?: return null
        val current = AetherPrefs.load(context)

        val recommendedProfile = if (parsed.isTorChained) {
            AetherProfile.MASQUE_TOR_CHAIN
        } else {
            AetherProfile.MASQUE_H2
        }

        val updatedEndpoints = buildList {
            if (ModernTransportPrefs.isValidIpv4(parsed.host)) add(parsed.host)
            addAll(current.endpointBypassList)
        }.distinct()

        val updatedCfg = current.copy(
            enabled = true,
            profile = recommendedProfile,
            bridgeUdpEnabled = !parsed.isTorChained && !parsed.isHttp2Only,
            lastParsedUri = parsed.rawUri,
            endpointBypassList = updatedEndpoints
        )
        AetherPrefs.save(context, updatedCfg)
        VpnState.addLog(
            "[AetherOptimizer] Imported '${parsed.name}' (${parsed.protocol}/${parsed.transport}, tor=${parsed.torMode}) -> profile=${recommendedProfile.id}"
        )
        return parsed
    }

    private fun urlDecode(value: String): String = runCatching {
        URLDecoder.decode(value, "UTF-8")
    }.getOrDefault(value)
}

object AetherOptimizer {
    const val AETHER_BRIDGE_NAME = "AETHER-BRIDGE"

    /**
     * اعمال بهینه‌سازی‌های مخصوص Aether (MASQUE / H2 / Tor Chain) روی فایل YAML هسته Mihomo:
     * - تزریق نود محلی AETHER-BRIDGE (SOCKS5)
     * - افزودن آن به ابتدای گروه PROXY
     * - مستقیم کردن IP اندپوینت و پل محلی جهت جلوگیری از لوپ شدن در TUN
     * - بستن QUIC روی UDP:443 در حالت‌های h2 و tor=chain
     * - تنظیم ipv6، keep-alive و unified-delay متناسب با تاخیر بالای Aether/Tor
     */
    fun applyToMihomoYaml(
        context: Context,
        baseYaml: String,
        cfg: AetherConfig = AetherPrefs.load(context)
    ): String {
        if (!cfg.enabled) return baseYaml

        val parsed = if (cfg.lastParsedUri.isNotBlank()) AetherUriParser.parse(cfg.lastParsedUri) else null
        var yaml = baseYaml.replace("\r\n", "\n")

        // ۱) تنظیم هدرهای حساس به تاخیر بالا و جلوگیری از اختلال IPv6 در حالت ip=v4
        yaml = replaceTopLevelHeaders(yaml, cfg.profile, forceIpv4Only = parsed?.ipVersion.equals("v4", true))

        // ۲) تزریق پل محلی SOCKS5 برای اتصال به هسته Aether
        yaml = injectBridgeProxy(yaml, cfg)

        // ۳) افزودن AETHER-BRIDGE به ابتدای گروه PROXY
        yaml = injectBridgeIntoProxyGroup(yaml)

        // ۴) تزریق قوانین ضد لوپ و ضد اشباع (endpoint bypass + QUIC block + .ir direct)
        yaml = injectAetherRules(yaml, cfg, parsed)

        // ۵) خاموش کردن TCP Fast Open روی نودها
        yaml = disableTfoOnNodes(yaml)

        VpnState.addLog("[AetherOptimizer] Applied (${cfg.profile.id}) -> ${cfg.bridgeHost}:${cfg.bridgePort}")
        return yaml
    }

    /**
     * تولید کانفیگ بهینه‌شده برای hev-socks5-tunnel در شرایط تاخیر بالای Aether / Tor Chain.
     */
    fun buildHevTunnelYaml(
        mixedPort: Int,
        ipv6Active: Boolean,
        hevLogPath: String,
        cfg: AetherConfig
    ): String {
        val p = cfg.profile
        val parsed = if (cfg.lastParsedUri.isNotBlank()) AetherUriParser.parse(cfg.lastParsedUri) else null
        val effectiveIpv6 = ipv6Active && !parsed?.ipVersion.equals("v4", ignoreCase = true)
        val ipv6Line = if (effectiveIpv6) "\n  ipv6: fc00::1" else ""
        val udpMode = if (cfg.bridgeUdpEnabled && parsed?.isTorChained != true) "udp" else "tcp"

        return """
            tunnel:
              name: tun0
              mtu: ${p.tunnelMtu}
              multi-queue: false
              ipv4: 172.19.0.1$ipv6Line
            socks5:
              port: $mixedPort
              address: 127.0.0.1
              udp: $udpMode
            misc:
              task-stack-size: ${p.hevTaskStackSize}
              connect-timeout: ${p.hevConnectTimeoutMs}
              read-write-timeout: ${p.hevReadWriteTimeoutMs}
              log-file: $hevLogPath
              log-level: warn
        """.trimIndent() + "\n"
    }

    private fun replaceTopLevelHeaders(
        yaml: String,
        profile: AetherProfile,
        forceIpv4Only: Boolean
    ): String {
        val skipKeys = buildSet {
            add("keep-alive-idle")
            add("keep-alive-interval")
            add("disable-keep-alive")
            add("unified-delay")
            add("tcp-concurrent")
            if (forceIpv4Only) add("ipv6")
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
            if (forceIpv4Only) appendLine("ipv6: false")
            if (profile.disableSniffer) {
                appendLine("sniffer:")
                appendLine("  enable: false")
            }
            appendLine()
        }
        return header + cleaned.joinToString("\n").trim() + "\n"
    }

    private fun injectBridgeProxy(yaml: String, cfg: AetherConfig): String {
        if (yaml.contains("name: \"$AETHER_BRIDGE_NAME\"")) return yaml
        val block = """
            |  - name: "$AETHER_BRIDGE_NAME"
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
        if (Regex("""^\s*-\s*["']?$AETHER_BRIDGE_NAME["']?\s*$""", RegexOption.MULTILINE).containsMatchIn(yaml)) {
            return yaml
        }
        val groupRegex = Regex(
            """(-\s*name:\s*["']?PROXY["']?[\s\S]*?proxies:\s*\n)""",
            RegexOption.IGNORE_CASE
        )
        return if (groupRegex.containsMatchIn(yaml)) {
            groupRegex.replaceFirst(yaml) { m ->
                "${m.groupValues[1]}      - \"$AETHER_BRIDGE_NAME\"\n"
            }
        } else {
            yaml
        }
    }

    private fun injectAetherRules(
        yaml: String,
        cfg: AetherConfig,
        parsed: AetherParsedConfig?
    ): String {
        val ruleLines = buildList {
            // جلوگیری از لوپ شدن IP اندپوینت Aether (مثل 162.159.198.207) داخل TUN
            cfg.endpointBypassList.forEach { ip ->
                if (ModernTransportPrefs.isValidIpv4(ip)) {
                    add("  - IP-CIDR,$ip/32,DIRECT,no-resolve")
                }
            }
            if (parsed != null && ModernTransportPrefs.isValidIpv4(parsed.host) && parsed.host !in cfg.endpointBypassList) {
                add("  - IP-CIDR,${parsed.host}/32,DIRECT,no-resolve")
            }
            // جلوگیری از لوپ شدن خود پل محلی
            if (ModernTransportPrefs.isValidIpv4(cfg.bridgeHost)) {
                add("  - IP-CIDR,${cfg.bridgeHost}/32,DIRECT,no-resolve")
            }
            // بستن QUIC روی UDP:443 در حالت‌های h2 یا tor=chain
            if (cfg.profile.blockQuicUdp443 || parsed?.isHttp2Only == true || parsed?.isTorChained == true) {
                add("  - AND,((NETWORK,UDP),(DST-PORT,443)),REJECT")
            }
            if (cfg.bypassDomesticIr) {
                add("  - DOMAIN-SUFFIX,ir,DIRECT")
            }
        }.distinct()

        if (ruleLines.isEmpty()) return yaml
        val block = ruleLines.joinToString("\n")
        val rulesRegex = Regex("""^rules\s*:""", RegexOption.MULTILINE)
        return if (rulesRegex.containsMatchIn(yaml)) {
            rulesRegex.replaceFirst(yaml, "rules:\n$block")
        } else {
            "$yaml\nrules:\n$block\n  - MATCH,$AETHER_BRIDGE_NAME\n"
        }
    }

    private fun disableTfoOnNodes(yaml: String): String {
        val tfoRegex = Regex("""^(\s*tfo\s*:\s*).*$""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
        return tfoRegex.replace(yaml) { m -> "${m.groupValues[1]}false" }
    }

    fun buildSummary(cfg: AetherConfig): String {
        if (!cfg.enabled) return "بهینه‌ساز Aether خاموش است."
        val parsed = if (cfg.lastParsedUri.isNotBlank()) AetherUriParser.parse(cfg.lastParsedUri) else null
        val protoInfo = if (parsed != null) {
            " | ${parsed.protocol}/${parsed.transport} (tor=${parsed.torMode}, ip=${parsed.ipVersion})"
        } else ""
        return "Aether فعال (${cfg.profile.titleFa}) | پل: ${cfg.bridgeHost}:${cfg.bridgePort}$protoInfo"
    }
}
