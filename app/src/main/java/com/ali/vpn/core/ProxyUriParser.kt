package com.ali.vpn.core

import android.util.Base64
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

object ProxyUriParser {

    private data class ParsedNode(
        val name: String,
        val yamlBlock: String
    )

    private val supportedSchemes = listOf(
        "vless://",
        "vmess://",
        "trojan://",
        "ss://",
        "hysteria2://",
        "hy2://",
        "tuic://",
        "wireguard://",
        "wg://"
    )

    /**
     * تبدیل یک یا چند لینک کانفیگ (یا لیست Base64 از لینک‌ها) به یک فایل کامل Clash YAML.
     * در صورت نبود هیچ نود معتبری مقدار null برمی‌گرداند.
     */
    fun parseBatchToClashYaml(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null

        var lines = extractUriLines(trimmed)
        if (lines.isEmpty()) {
            val decoded = decodeBase64Safe(trimmed)
            if (!decoded.isNullOrBlank()) {
                lines = extractUriLines(decoded)
            }
        }
        if (lines.isEmpty()) return null

        val usedNames = mutableSetOf<String>()
        val nodes = mutableListOf<ParsedNode>()
        var autoIndex = 1

        for (line in lines) {
            val parsed = parseSingleUri(line, autoIndex) ?: continue
            val uniqueName = makeUniqueName(parsed.name, usedNames)
            usedNames.add(uniqueName)
            autoIndex++

            val fixedBlock = if (uniqueName == parsed.name) {
                parsed.yamlBlock
            } else {
                parsed.yamlBlock.replaceFirst(
                    Regex("""^(\s*-\s*name:\s*)"[^"]*""""),
                    "$1\"${escapeYaml(uniqueName)}\""
                )
            }
            nodes.add(ParsedNode(uniqueName, fixedBlock))
        }

        if (nodes.isEmpty()) return null

        val groupProxyLines = nodes.joinToString("\n") { "      - \"${escapeYaml(it.name)}\"" }
        val proxiesSection = nodes.joinToString("\n") { it.yamlBlock }

        return buildString {
            appendLine("mode: rule")
            appendLine("proxies:")
            appendLine(proxiesSection)
            appendLine()
            appendLine("proxy-groups:")
            appendLine("  - name: PROXY")
            appendLine("    type: select")
            appendLine("    proxies:")
            appendLine(groupProxyLines)
            appendLine("      - DIRECT")
            appendLine()
            appendLine("rules:")
            appendLine("  - MATCH,PROXY")
        }
    }

    private fun extractUriLines(text: String): List<String> {
        return text.lineSequence()
            .map { it.trim() }
            .filter { line ->
                val lower = line.lowercase(Locale.US)
                supportedSchemes.any { scheme -> lower.startsWith(scheme) }
            }
            .toList()
    }

    private fun parseSingleUri(rawUri: String, index: Int): ParsedNode? {
        val lower = rawUri.lowercase(Locale.US)
        return runCatching {
            when {
                lower.startsWith("vless://") -> parseVless(rawUri, index)
                lower.startsWith("vmess://") -> parseVmess(rawUri, index)
                lower.startsWith("trojan://") -> parseTrojan(rawUri, index)
                lower.startsWith("ss://") -> parseShadowsocks(rawUri, index)
                lower.startsWith("hysteria2://") || lower.startsWith("hy2://") -> parseHysteria2(rawUri, index)
                lower.startsWith("tuic://") -> parseTuic(rawUri, index)
                lower.startsWith("wireguard://") || lower.startsWith("wg://") -> parseWireGuard(rawUri, index)
                else -> null
            }
        }.getOrNull()
    }

    // -------------------------------------------------------------------------
    // VLESS
    // -------------------------------------------------------------------------
    private fun parseVless(rawUri: String, index: Int): ParsedNode? {
        val uri = URI(rawUri)
        val host = cleanHost(uri.host ?: return null)
        val uuid = uri.rawUserInfo?.let { urlDecode(it) }?.trim().orEmpty()
        if (uuid.isEmpty()) return null

        val port = if (uri.port > 0) uri.port else 443
        val params = parseQueryParams(uri.rawQuery)
        val name = fragmentName(uri.rawFragment, "VLESS-$index")
        val security = params["security"]?.lowercase(Locale.US).orEmpty()
        val tls = security == "tls" || security == "reality"
        val network = params["type"]?.lowercase(Locale.US).orEmpty().ifBlank { "tcp" }
        val sni = params["sni"] ?: params["peer"] ?: host
        val fp = params["fp"].orEmpty()
        val flow = params["flow"].orEmpty()
        val alpnList = splitCsv(params["alpn"])
        val insecure = isTruthy(params["allowInsecure"] ?: params["insecure"])

        val sb = StringBuilder()
        sb.appendLine("  - name: \"${escapeYaml(name)}\"")
        sb.appendLine("    type: vless")
        sb.appendLine("    server: $host")
        sb.appendLine("    port: $port")
        sb.appendLine("    uuid: \"${escapeYaml(uuid)}\"")
        sb.appendLine("    udp: true")
        sb.appendLine("    network: $network")
        sb.appendLine("    tls: $tls")
        if (tls) {
            sb.appendLine("    servername: \"${escapeYaml(sni)}\"")
            sb.appendLine("    skip-cert-verify: $insecure")
            if (alpnList.isNotEmpty()) {
                sb.appendLine("    alpn: [${alpnList.joinToString(", ") { "\"${escapeYaml(it)}\"" }}]")
            }
        }
        if (fp.isNotBlank()) sb.appendLine("    client-fingerprint: ${escapeYaml(fp)}")
        if (flow.isNotBlank()) sb.appendLine("    flow: ${escapeYaml(flow)}")

        if (security == "reality") {
            val pbk = params["pbk"].orEmpty()
            val sid = params["sid"].orEmpty()
            if (pbk.isNotBlank()) {
                sb.appendLine("    reality-opts:")
                sb.appendLine("      public-key: \"${escapeYaml(pbk)}\"")
                if (sid.isNotBlank()) sb.appendLine("      short-id: \"${escapeYaml(sid)}\"")
            }
        }

        appendTransportOpts(sb, network, params)
        return ParsedNode(name, sb.toString().trimEnd())
    }

    // -------------------------------------------------------------------------
    // VMess
    // -------------------------------------------------------------------------
    private fun parseVmess(rawUri: String, index: Int): ParsedNode? {
        val payload = rawUri.substring(8).substringBefore('#').trim()
        val decoded = decodeBase64Safe(payload) ?: return null
        val j = JSONObject(decoded)
        val host = cleanHost(j.optString("add").trim())
        val uuid = j.optString("id").trim()
        if (host.isEmpty() || uuid.isEmpty()) return null

        val port = j.optInt("port", 443).let { if (it > 0) it else 443 }
        val name = j.optString("ps").trim().ifBlank { "VMess-$index" }
        val network = j.optString("net", "tcp").lowercase(Locale.US).ifBlank { "tcp" }
        val tls = j.optString("tls").equals("tls", ignoreCase = true)
        val sni = j.optString("sni").ifBlank { j.optString("host") }.ifBlank { host }
        val aid = j.optInt("aid", 0)
        val fp = j.optString("fp").trim()
        val alpnList = splitCsv(j.optString("alpn"))
        val cipher = j.optString("scy").ifBlank { "auto" }

        val sb = StringBuilder()
        sb.appendLine("  - name: \"${escapeYaml(name)}\"")
        sb.appendLine("    type: vmess")
        sb.appendLine("    server: $host")
        sb.appendLine("    port: $port")
        sb.appendLine("    uuid: \"${escapeYaml(uuid)}\"")
        sb.appendLine("    alterId: $aid")
        sb.appendLine("    cipher: $cipher")
        sb.appendLine("    udp: true")
        sb.appendLine("    network: $network")
        sb.appendLine("    tls: $tls")
        if (tls) {
            sb.appendLine("    servername: \"${escapeYaml(sni)}\"")
            sb.appendLine("    skip-cert-verify: false")
            if (alpnList.isNotEmpty()) {
                sb.appendLine("    alpn: [${alpnList.joinToString(", ") { "\"${escapeYaml(it)}\"" }}]")
            }
        }
        if (fp.isNotBlank()) sb.appendLine("    client-fingerprint: ${escapeYaml(fp)}")

        val fakeParams = mapOf(
            "path" to j.optString("path"),
            "host" to j.optString("host"),
            "serviceName" to j.optString("path")
        )
        appendTransportOpts(sb, network, fakeParams)
        return ParsedNode(name, sb.toString().trimEnd())
    }

    // -------------------------------------------------------------------------
    // Trojan
    // -------------------------------------------------------------------------
    private fun parseTrojan(rawUri: String, index: Int): ParsedNode? {
        val uri = URI(rawUri)
        val host = cleanHost(uri.host ?: return null)
        val password = uri.rawUserInfo?.let { urlDecode(it) }.orEmpty()
        if (password.isEmpty()) return null

        val port = if (uri.port > 0) uri.port else 443
        val params = parseQueryParams(uri.rawQuery)
        val name = fragmentName(uri.rawFragment, "Trojan-$index")
        val sni = params["sni"] ?: params["peer"] ?: host
        val network = params["type"]?.lowercase(Locale.US).orEmpty().ifBlank { "tcp" }
        val insecure = isTruthy(params["allowInsecure"] ?: params["insecure"])
        val fp = params["fp"].orEmpty()
        val alpnList = splitCsv(params["alpn"])

        val sb = StringBuilder()
        sb.appendLine("  - name: \"${escapeYaml(name)}\"")
        sb.appendLine("    type: trojan")
        sb.appendLine("    server: $host")
        sb.appendLine("    port: $port")
        sb.appendLine("    password: \"${escapeYaml(password)}\"")
        sb.appendLine("    udp: true")
        sb.appendLine("    sni: \"${escapeYaml(sni)}\"")
        sb.appendLine("    skip-cert-verify: $insecure")
        if (alpnList.isNotEmpty()) {
            sb.appendLine("    alpn: [${alpnList.joinToString(", ") { "\"${escapeYaml(it)}\"" }}]")
        }
        if (fp.isNotBlank()) sb.appendLine("    client-fingerprint: ${escapeYaml(fp)}")
        if (network != "tcp") {
            sb.appendLine("    network: $network")
            appendTransportOpts(sb, network, params)
        }
        return ParsedNode(name, sb.toString().trimEnd())
    }

    // -------------------------------------------------------------------------
    // Shadowsocks (SIP002 & Legacy)
    // -------------------------------------------------------------------------
    private fun parseShadowsocks(rawUri: String, index: Int): ParsedNode? {
        val withoutScheme = rawUri.substring(5)
        val mainAndQuery = withoutScheme.substringBefore('#')
        val rawFragment = withoutScheme.substringAfter('#', "")
        val mainPart = mainAndQuery.substringBefore('?')
        val name = fragmentName(rawFragment, "SS-$index")

        val method: String
        val password: String
        val host: String
        val port: Int

        if (mainPart.contains('@')) {
            val userInfo = mainPart.substringBefore('@')
            val hostPort = mainPart.substringAfter('@')
            val decodedCred = if (userInfo.contains(':')) userInfo else (decodeBase64Safe(userInfo) ?: userInfo)
            method = decodedCred.substringBefore(':').trim()
            password = decodedCred.substringAfter(':', "")
            val parsedHp = splitHostPort(hostPort) ?: return null
            host = parsedHp.first
            port = parsedHp.second
        } else {
            val decoded = decodeBase64Safe(mainPart) ?: return null
            if (!decoded.contains('@')) return null
            val creds = decoded.substringBefore('@')
            val hostPort = decoded.substringAfter('@')
            method = creds.substringBefore(':').trim()
            password = creds.substringAfter(':', "")
            val parsedHp = splitHostPort(hostPort) ?: return null
            host = parsedHp.first
            port = parsedHp.second
        }

        if (method.isEmpty() || host.isEmpty()) return null

        val sb = StringBuilder()
        sb.appendLine("  - name: \"${escapeYaml(name)}\"")
        sb.appendLine("    type: ss")
        sb.appendLine("    server: $host")
        sb.appendLine("    port: $port")
        sb.appendLine("    cipher: \"${escapeYaml(method)}\"")
        sb.appendLine("    password: \"${escapeYaml(password)}\"")
        sb.appendLine("    udp: true")
        return ParsedNode(name, sb.toString().trimEnd())
    }

    // -------------------------------------------------------------------------
    // Hysteria2 (hysteria2:// و hy2://)
    // -------------------------------------------------------------------------
    private fun parseHysteria2(rawUri: String, index: Int): ParsedNode? {
        val uri = URI(rawUri)
        val host = cleanHost(uri.host ?: return null)
        val password = uri.rawUserInfo?.let { urlDecode(it) }.orEmpty()
        if (password.isEmpty()) return null

        val port = if (uri.port > 0) uri.port else 443
        val params = parseQueryParams(uri.rawQuery)
        val name = fragmentName(uri.rawFragment, "Hy2-$index")
        val sni = params["sni"] ?: params["peer"] ?: host
        val insecure = isTruthy(params["insecure"] ?: params["allowInsecure"])
        val obfs = params["obfs"]?.lowercase(Locale.US).orEmpty()
        val obfsPassword = params["obfs-password"] ?: params["obfs_password"].orEmpty()
        val mport = params["mport"] ?: params["ports"].orEmpty()
        val pinSha256 = params["pinSHA256"] ?: params["pinsha256"].orEmpty()
        val alpnList = splitCsv(params["alpn"])
        val up = params["up"].orEmpty()
        val down = params["down"].orEmpty()

        val sb = StringBuilder()
        sb.appendLine("  - name: \"${escapeYaml(name)}\"")
        sb.appendLine("    type: hysteria2")
        sb.appendLine("    server: $host")
        sb.appendLine("    port: $port")
        if (mport.isNotBlank()) {
            sb.appendLine("    ports: \"${escapeYaml(mport)}\"")
        }
        sb.appendLine("    password: \"${escapeYaml(password)}\"")
        sb.appendLine("    sni: \"${escapeYaml(sni)}\"")
        sb.appendLine("    skip-cert-verify: $insecure")
        if (obfs.isNotBlank() && obfs != "none") {
            sb.appendLine("    obfs: ${escapeYaml(obfs)}")
            if (obfsPassword.isNotBlank()) {
                sb.appendLine("    obfs-password: \"${escapeYaml(obfsPassword)}\"")
            }
        }
        if (pinSha256.isNotBlank()) {
            sb.appendLine("    fingerprint: \"${escapeYaml(pinSha256)}\"")
        }
        if (alpnList.isNotEmpty()) {
            sb.appendLine("    alpn: [${alpnList.joinToString(", ") { "\"${escapeYaml(it)}\"" }}]")
        }
        if (up.isNotBlank()) sb.appendLine("    up: \"${escapeYaml(up)}\"")
        if (down.isNotBlank()) sb.appendLine("    down: \"${escapeYaml(down)}\"")
        return ParsedNode(name, sb.toString().trimEnd())
    }

    // -------------------------------------------------------------------------
    // TUIC v5 (tuic://uuid:password@host:port?...)
    // -------------------------------------------------------------------------
    private fun parseTuic(rawUri: String, index: Int): ParsedNode? {
        val uri = URI(rawUri)
        val host = cleanHost(uri.host ?: return null)
        val rawCreds = uri.rawUserInfo?.let { urlDecode(it) }.orEmpty()
        if (!rawCreds.contains(':')) return null

        val uuid = rawCreds.substringBefore(':').trim()
        val password = rawCreds.substringAfter(':').trim()
        if (uuid.isEmpty()) return null

        val port = if (uri.port > 0) uri.port else 443
        val params = parseQueryParams(uri.rawQuery)
        val name = fragmentName(uri.rawFragment, "TUIC-$index")
        val sni = params["sni"] ?: params["peer"] ?: host
        val alpnList = splitCsv(params["alpn"])
        val congestion = params["congestion_control"] ?: params["congestion-controller"] ?: "bbr"
        val udpRelay = params["udp_relay_mode"] ?: params["udp-relay-mode"] ?: "native"
        val reduceRtt = isTruthy(params["reduce_rtt"] ?: params["reduce-rtt"])
        val insecure = isTruthy(params["allow_insecure"] ?: params["allowInsecure"] ?: params["insecure"])
        val disableSni = isTruthy(params["disable_sni"] ?: params["disable-sni"])

        val sb = StringBuilder()
        sb.appendLine("  - name: \"${escapeYaml(name)}\"")
        sb.appendLine("    type: tuic")
        sb.appendLine("    server: $host")
        sb.appendLine("    port: $port")
        sb.appendLine("    uuid: \"${escapeYaml(uuid)}\"")
        sb.appendLine("    password: \"${escapeYaml(password)}\"")
        sb.appendLine("    sni: \"${escapeYaml(sni)}\"")
        sb.appendLine("    congestion-controller: ${escapeYaml(congestion)}")
        sb.appendLine("    udp-relay-mode: ${escapeYaml(udpRelay)}")
        sb.appendLine("    reduce-rtt: $reduceRtt")
        sb.appendLine("    disable-sni: $disableSni")
        sb.appendLine("    skip-cert-verify: $insecure")
        if (alpnList.isNotEmpty()) {
            sb.appendLine("    alpn: [${alpnList.joinToString(", ") { "\"${escapeYaml(it)}\"" }}]")
        } else {
            sb.appendLine("    alpn: [\"h3\"]")
        }
        return ParsedNode(name, sb.toString().trimEnd())
    }

    // -------------------------------------------------------------------------
    // WireGuard / AmneziaWG (wireguard://privateKey@host:port?publickey=...&address=...)
    // -------------------------------------------------------------------------
    private fun parseWireGuard(rawUri: String, index: Int): ParsedNode? {
        val uri = URI(rawUri)
        val host = cleanHost(uri.host ?: return null)
        val privateKey = uri.rawUserInfo?.let { urlDecode(it) }?.trim().orEmpty()
        if (privateKey.isEmpty()) return null

        val port = if (uri.port > 0) uri.port else 2408
        val params = parseQueryParams(uri.rawQuery)
        val name = fragmentName(uri.rawFragment, "WG-$index")
        val publicKey = params["publickey"] ?: params["public_key"] ?: params["public-key"].orEmpty()
        if (publicKey.isEmpty()) return null

        val presharedKey = params["presharedkey"] ?: params["preshared_key"] ?: params["psk"].orEmpty()
        val addresses = splitCsv(params["address"] ?: params["ip"])
        val ipv4 = addresses.firstOrNull { !it.contains(':') } ?: "172.16.0.2/32"
        val ipv6 = addresses.firstOrNull { it.contains(':') }.orEmpty()
        val mtu = params["mtu"]?.toIntOrNull()?.coerceIn(1280, 1420) ?: 1280
        val reserved = splitCsv(params["reserved"]).mapNotNull { it.toIntOrNull() }

        val sb = StringBuilder()
        sb.appendLine("  - name: \"${escapeYaml(name)}\"")
        sb.appendLine("    type: wireguard")
        sb.appendLine("    server: $host")
        sb.appendLine("    port: $port")
        sb.appendLine("    ip: ${ipv4.substringBefore('/')}")
        if (ipv6.isNotBlank()) {
            sb.appendLine("    ipv6: ${ipv6.substringBefore('/')}")
        }
        sb.appendLine("    private-key: \"${escapeYaml(privateKey)}\"")
        sb.appendLine("    public-key: \"${escapeYaml(publicKey)}\"")
        if (presharedKey.isNotBlank()) {
            sb.appendLine("    pre-shared-key: \"${escapeYaml(presharedKey)}\"")
        }
        if (reserved.size == 3) {
            sb.appendLine("    reserved: [${reserved.joinToString(", ")}]")
        }
        sb.appendLine("    udp: true")
        sb.appendLine("    mtu: $mtu")
        sb.appendLine("    remote-dns-resolve: true")
        sb.appendLine("    dns: [1.1.1.1, 8.8.8.8]")

        // پشتیبانی از پارامترهای اختیاری AmneziaWG در صورت وجود در لینک
        val awgKeys = listOf("jc", "jmin", "jmax", "s1", "s2", "h1", "h2", "h3", "h4")
        val awgPairs = awgKeys.mapNotNull { k ->
            val v = params[k]?.toIntOrNull()
            if (v != null) k to v else null
        }
        if (awgPairs.isNotEmpty()) {
            sb.appendLine("    amnezia-wg-option:")
            awgPairs.forEach { (k, v) ->
                sb.appendLine("      $k: $v")
            }
        }

        return ParsedNode(name, sb.toString().trimEnd())
    }

    // -------------------------------------------------------------------------
    // توابع کمکی
    // -------------------------------------------------------------------------
    private fun appendTransportOpts(sb: StringBuilder, network: String, params: Map<String, String>) {
        when (network) {
            "ws" -> {
                val path = params["path"].orEmpty().ifBlank { "/" }
                val hostHeader = params["host"].orEmpty()
                sb.appendLine("    ws-opts:")
                sb.appendLine("      path: \"${escapeYaml(path)}\"")
                if (hostHeader.isNotBlank()) {
                    sb.appendLine("      headers:")
                    sb.appendLine("        Host: \"${escapeYaml(hostHeader)}\"")
                }
            }
            "grpc" -> {
                val serviceName = params["serviceName"] ?: params["service-name"].orEmpty()
                if (serviceName.isNotBlank()) {
                    sb.appendLine("    grpc-opts:")
                    sb.appendLine("      grpc-service-name: \"${escapeYaml(serviceName)}\"")
                }
            }
            "h2", "http" -> {
                val path = params["path"].orEmpty().ifBlank { "/" }
                val hosts = splitCsv(params["host"])
                sb.appendLine("    h2-opts:")
                sb.appendLine("      path: \"${escapeYaml(path)}\"")
                if (hosts.isNotEmpty()) {
                    sb.appendLine("      host: [${hosts.joinToString(", ") { "\"${escapeYaml(it)}\"" }}]")
                }
            }
        }
    }

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val key = urlDecode(pair.substringBefore('=')).trim()
            val value = if (pair.contains('=')) urlDecode(pair.substringAfter('=')) else ""
            if (key.isNotEmpty()) {
                map[key] = value
                map[key.lowercase(Locale.US)] = value
            }
        }
        return map
    }

    private fun fragmentName(rawFragment: String?, fallback: String): String {
        if (rawFragment.isNullOrBlank()) return fallback
        return urlDecode(rawFragment).trim().ifBlank { fallback }
    }

    private fun splitHostPort(hostPort: String): Pair<String, Int>? {
        val trimmed = hostPort.trim()
        return if (trimmed.startsWith('[')) {
            val endBracket = trimmed.indexOf(']')
            if (endBracket <= 0) return null
            val host = trimmed.substring(1, endBracket)
            val port = trimmed.substring(endBracket + 1).removePrefix(":").toIntOrNull() ?: return null
            host to port
        } else {
            val idx = trimmed.lastIndexOf(':')
            if (idx <= 0) return null
            val host = cleanHost(trimmed.substring(0, idx))
            val port = trimmed.substring(idx + 1).toIntOrNull() ?: return null
            host to port
        }
    }

    private fun splitCsv(raw: String?): List<String> =
        raw.orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private fun isTruthy(raw: String?): Boolean {
        val v = raw?.trim()?.lowercase(Locale.US) ?: return false
        return v == "1" || v == "true" || v == "yes"
    }

    private fun cleanHost(host: String): String =
        host.trim().removePrefix("[").removeSuffix("]")

    private fun escapeYaml(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", "")

    private fun makeUniqueName(baseName: String, usedNames: Set<String>): String {
        if (baseName !in usedNames) return baseName
        var i = 2
        while ("$baseName #$i" in usedNames) i++
        return "$baseName #$i"
    }

    private fun urlDecode(value: String): String = runCatching {
        URLDecoder.decode(value, "UTF-8")
    }.getOrDefault(value)

    private fun decodeBase64Safe(input: String): String? = runCatching {
        var clean = input.trim().replace(Regex("\\s+"), "").replace('-', '+').replace('_', '/')
        while (clean.length % 4 != 0) clean += '='
        String(Base64.decode(clean, Base64.DEFAULT), Charsets.UTF_8)
    }.getOrNull()
}
