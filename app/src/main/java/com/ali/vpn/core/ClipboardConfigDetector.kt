package com.ali.vpn.core

import android.content.ClipboardManager
import android.content.Context
import java.util.Locale

enum class DetectedConfigType {
    NONE,
    SUBSCRIPTION_URL,
    PROXY_URI,
    CLASH_YAML
}

data class ClipboardDetection(
    val type: DetectedConfigType,
    val content: String,
    val suggestedName: String = ""
)

object ClipboardConfigDetector {
    private val proxySchemes = listOf(
        "vless://", "vmess://", "trojan://", "ss://",
        "ssr://", "hysteria2://", "hy2://", "tuic://"
    )

    fun inspectClipboard(context: Context): ClipboardDetection {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return ClipboardDetection(DetectedConfigType.NONE, "")
        val raw = cm.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        return detect(raw)
    }

    fun detect(raw: String): ClipboardDetection {
        val text = raw.trim()
        if (text.length < 10) return ClipboardDetection(DetectedConfigType.NONE, "")
        val lower = text.lowercase(Locale.US)

        if (lower.contains("proxies:") && lower.contains("type:")) {
            return ClipboardDetection(
                type = DetectedConfigType.CLASH_YAML,
                content = text,
                suggestedName = "Clash Config"
            )
        }

        if (proxySchemes.any { lower.startsWith(it) || lower.contains("\n$it") }) {
            val label = when {
                lower.startsWith("vless://") -> "VLESS Node"
                lower.startsWith("vmess://") -> "VMess Node"
                lower.startsWith("trojan://") -> "Trojan Node"
                lower.startsWith("ss://") -> "Shadowsocks"
                lower.startsWith("hysteria2://") || lower.startsWith("hy2://") -> "Hysteria2"
                lower.startsWith("tuic://") -> "TUIC Node"
                else -> "Imported Config"
            }
            return ClipboardDetection(
                type = DetectedConfigType.PROXY_URI,
                content = text,
                suggestedName = label
            )
        }

        if ((lower.startsWith("http://") || lower.startsWith("https://")) &&
            !text.contains(" ") && !text.contains("\n")
        ) {
            val host = runCatching {
                text.substringAfter("://").substringBefore("/").substringBefore("?")
            }.getOrDefault("Subscription")
            return ClipboardDetection(
                type = DetectedConfigType.SUBSCRIPTION_URL,
                content = text,
                suggestedName = host.ifBlank { "Subscription" }
            )
        }

        return ClipboardDetection(DetectedConfigType.NONE, "")
    }
}
