package com.ali.vpn.core

import android.util.Base64
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

object ProxyUriParser {

    fun parseBatchToClashYaml(rawInput: String): String? {
        val lines = extractLines(rawInput)
        if (lines.isEmpty()) return null

        val proxyEntries = mutableListOf<String>()
        val proxyNames = mutableListOf<String>()
        var index = 1

        for (line in lines) {
            val parsed = when {
                line.startsWith("vless://", ignoreCase = true) -> parseVless(line, index)
                line.startsWith("vmess://", ignoreCase = true) -> parseVmess(line, index)
                line.startsWith("trojan://", ignoreCase = true) -> parseTrojan(line, index)
                line.startsWith("ss://", ignoreCase = true) -> parseShadowsocks(line, index)
                else -> null
            } ?: continue

            val (name, yamlBlock) = parsed
            val uniqueName = ensureUniqueName(name, proxyNames)
            proxyNames.add(uniqueName)
            proxyEntries.add(yamlBlock.replace("__NODE_NAME__", escapeYaml(uniqueName)))
            index++
        }

        if (proxyEntries.isEmpty()) return null

        return buildString {
            appendLine("mode: rule")
            appendLine("proxies:")
            proxyEntries.forEach { appendLine(it) }
            appendLine()
            appendLine("proxy-groups:")
            appendLine("  - name: PROXY")
            appendLine("    type: select")
            appendLine("    proxies:")
            proxyNames.forEach { appendLine("      - \"${escapeYaml(it)}\"") }
            appendLine("      - DIRECT")
            appendLine()
            appendLine("rules:")
            appendLine("  - MATCH,PROXY")
        }
    }

    private fun extractLines(raw: String): List<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        val directLines = trimmed.lineSequence()
            .map { it.trim() }
            .filter { it.contains("://") }
            .toList()
        if (directLines.isNotEmpty()) return directLines

        val decoded = decodeBase64Flexible(trimmed) ?: return emptyList()
        return decoded.lineSequence()
            .map { it.trim() }
            .filter { it.contains("://") }
            .toList()
    }

    private fun parseVless(uriStr: String, index: Int): Pair<String, String>? = runCatching {
        val uri = URI(uriStr)
        val uuid = uri.userInfo?.takeIf { it.isNotBlank() } ?: return null
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
        val port = if (uri.port > 0) uri.port else 443
        val params = parseQuery(uri.rawQuery)
        val name = decodeFragment(uri.rawFragment) ?: "VLESS-$index"

        val tls = params["security"] in setOf("tls", "reality")
        val net = params["type"]?.lowercase(Locale.US)?.ifBlank { "tcp" } ?: "tcp"
        val sni = params["sni"].orEmpty().ifBlank { host }
        val fp = params["fp"].orEmpty()
        val flow = params["flow"].orEmpty()
        val pbk = params["pbk"].orEmpty()
        val sid = params["sid"].orEmpty()

        val yaml = buildString {
            appendLine("  - name: \"__NODE_NAME__\"")
            appendLine("    type: vless")
            appendLine("    server: $host")
            appendLine("    port: $port")
            appendLine("    uuid: \"$uuid\"")
            appendLine("    udp: true")
            appendLine("    network: $net")
            appendLine("    tls: $tls")
            if (tls) {
                appendLine("    servername: \"$sni\"")
                appendLine("    skip-cert-verify: ${params["allowInsecure"] == "1"}")
            }
            if (fp.isNotBlank()) appendLine("    client-fingerprint: $fp")
            if (flow.isNotBlank()) appendLine("    flow: $flow")
            if (params["security"] == "reality" && pbk.isNotBlank()) {
                appendLine("    reality-opts:")
                appendLine("      public-key: \"$pbk\"")
                if (sid.isNotBlank()) appendLine("      short-id: \"$sid\"")
            }
            appendTransportOpts(this, net, params)
        }.trimEnd()

        name to yaml
    }.getOrNull()

    private fun parseVmess(uriStr: String, index: Int): Pair<String, String>? = runCatching {
        val b64 = uriStr.substringAfter("://").trim()
        val jsonStr = decodeBase64Flexible(b64) ?: return null
        val json = JSONObject(jsonStr)
        val host = json.optString("add").trim().ifBlank { return null }
        val port = json.optInt("port", 443)
        val uuid = json.optString("id").trim().ifBlank { return null }
        val alterId = json.optInt("aid", 0)
        val net = json.optString("net", "tcp").lowercase(Locale.US).ifBlank { "tcp" }
        val tls = json.optString("tls").equals("tls", ignoreCase = true)
        val sni = json.optString("sni").ifBlank { json.optString("host").ifBlank { host } }
        val name = json.optString("ps").trim().ifBlank { "VMess-$index" }
        val params = mapOf(
            "path" to json.optString("path"),
            "host" to json.optString("host"),
            "serviceName" to json.optString("path")
        )

        val yaml = buildString {
            appendLine("  - name: \"__NODE_NAME__\"")
            appendLine("    type: vmess")
            appendLine("    server: $host")
            appendLine("    port: $port")
            appendLine("    uuid: \"$uuid\"")
            appendLine("    alterId: $alterId")
            appendLine("    cipher: auto")
            appendLine("    udp: true")
            appendLine("    network: $net")
            appendLine("    tls: $tls")
            if (tls) appendLine("    servername: \"$sni\"")
            appendTransportOpts(this, net, params)
        }.trimEnd()

        name to yaml
    }.getOrNull()

    private fun parseTrojan(uriStr: String, index: Int): Pair<String, String>? = runCatching {
        val uri = URI(uriStr)
        val password = uri.userInfo?.takeIf { it.isNotBlank() } ?: return null
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
        val port = if (uri.port > 0) uri.port else 443
        val params = parseQuery(uri.rawQuery)
        val name = decodeFragment(uri.rawFragment) ?: "Trojan-$index"
        val sni = params["sni"].orEmpty().ifBlank { host }
        val net = params["type"]?.lowercase(Locale.US)?.ifBlank { "tcp" } ?: "tcp"

        val yaml = buildString {
            appendLine("  - name: \"__NODE_NAME__\"")
            appendLine("    type: trojan")
            appendLine("    server: $host")
            appendLine("    port: $port")
            appendLine("    password: \"${escapeYaml(password)}\"")
            appendLine("    udp: true")
            appendLine("    sni: \"$sni\"")
            appendLine("    skip-cert-verify: ${params["allowInsecure"] == "1"}")
            if (net != "tcp") {
                appendLine("    network: $net")
                appendTransportOpts(this, net, params)
            }
        }.trimEnd()

        name to yaml
    }.getOrNull()

    private fun parseShadowsocks(uriStr: String, index: Int): Pair<String, String>? = runCatching {
        val withoutScheme = uriStr.substringAfter("://")
        val name = decodeFragment(withoutScheme.substringAfter("#", "")) ?: "SS-$index"
        val mainPart = withoutScheme.substringBefore("#").substringBefore("?")

        val (method, password, host, port) = if (mainPart.contains("@")) {
            val userPart = mainPart.substringBefore("@")
            val serverPart = mainPart.substringAfter("@")
            val decodedUser = decodeBase64Flexible(userPart) ?: userPart
            val m = decodedUser.substringBefore(":")
            val p = decodedUser.substringAfter(":", "")
            val h = serverPart.substringBeforeLast(":")
            val pt = serverPart.substringAfterLast(":").toIntOrNull() ?: return null
            arrayOf(m, p, h, pt.toString())
        } else {
            val decoded = decodeBase64Flexible(mainPart) ?: return null
            val userPart = decoded.substringBefore("@")
            val serverPart = decoded.substringAfter("@", "")
            if (serverPart.isBlank()) return null
            val m = userPart.substringBefore(":")
            val p = userPart.substringAfter(":", "")
            val h = serverPart.substringBeforeLast(":")
            val pt = serverPart.substringAfterLast(":").toIntOrNull() ?: return null
            arrayOf(m, p, h, pt.toString())
        }

        val yaml = buildString {
            appendLine("  - name: \"__NODE_NAME__\"")
            appendLine("    type: ss")
            appendLine("    server: $host")
            appendLine("    port: $port")
            appendLine("    cipher: \"$method\"")
            appendLine("    password: \"${escapeYaml(password)}\"")
            appendLine("    udp: true")
        }.trimEnd()

        name to yaml
    }.getOrNull()

    private fun appendTransportOpts(sb: StringBuilder, net: String, params: Map<String, String>) {
        when (net) {
            "ws" -> {
                val path = params["path"].orEmpty().ifBlank { "/" }
                val wsHost = params["host"].orEmpty()
                sb.appendLine("    ws-opts:")
                sb.appendLine("      path: \"${escapeYaml(path)}\"")
                if (wsHost.isNotBlank()) {
                    sb.appendLine("      headers:")
                    sb.appendLine("        Host: \"${escapeYaml(wsHost)}\"")
                }
            }
            "grpc" -> {
                val serviceName = params["serviceName"].orEmpty()
                if (serviceName.isNotBlank()) {
                    sb.appendLine("    grpc-opts:")
                    sb.appendLine("      grpc-service-name: \"${escapeYaml(serviceName)}\"")
                }
            }
        }
    }

    private fun parseQuery(query: String?): Map<String, String> {
        if (query.isNullOrBlank()) return emptyMap()
        return query.split("&").mapNotNull { pair ->
            val key = pair.substringBefore("=").trim()
            if (key.isEmpty()) return@mapNotNull null
            val value = pair.substringAfter("=", "")
            key to runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
        }.toMap()
    }

    private fun decodeFragment(frag: String?): String? {
        if (frag.isNullOrBlank()) return null
        return runCatching { URLDecoder.decode(frag, "UTF-8").trim() }
            .getOrDefault(frag.trim())
            .ifBlank { null }
    }

    private fun decodeBase64Flexible(input: String): String? = runCatching {
        val cleaned = input.trim().replace("\n", "").replace("\r", "")
            .replace('-', '+').replace('_', '/')
        val padded = when (cleaned.length % 4) {
            2 -> "$cleaned=="
            3 -> "$cleaned="
            else -> cleaned
        }
        String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
    }.getOrNull()

    private fun ensureUniqueName(base: String, existing: List<String>): String {
        if (base !in existing) return base
        var n = 2
        while ("$base #$n" in existing) n++
        return "$base #$n"
    }

    private fun escapeYaml(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").trim()
}
