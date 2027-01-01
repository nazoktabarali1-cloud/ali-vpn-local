package com.ali.vpn.core

import java.util.Locale

/**
 * تبدیل امن نودهای تک‌خطی (Inline Flow Mapping) داخل بخش proxies:
 * مثل:  - { name: "Node1", type: vless, server: 1.2.3.4, port: 443, tls: true }
 * به فرمت چندخطی استاندارد تا تمام موتورهای ضد اختلال روی آن‌ها کار کنند.
 */
object YamlNodeNormalizer {

    fun normalizeInlineProxies(yaml: String): String {
        val lines = yaml.replace("\r\n", "\n").split('\n')
        val out = mutableListOf<String>()
        var inProxies = false

        for (line in lines) {
            val isTop = line.isNotEmpty() && !line[0].isWhitespace() && !line.trimStart().startsWith("#")
            if (isTop) {
                inProxies = line.trim().lowercase(Locale.US).startsWith("proxies:")
                out.add(line)
                continue
            }

            if (inProxies) {
                val trimmed = line.trim()
                if (trimmed.startsWith("- {") && trimmed.endsWith("}")) {
                    val expanded = expandInlineNode(trimmed)
                    if (expanded != null) {
                        out.addAll(expanded)
                        continue
                    }
                }
            }
            out.add(line)
        }
        return out.joinToString("\n")
    }

    private fun expandInlineNode(trimmedLine: String): List<String>? {
        val inner = trimmedLine
            .removePrefix("- {")
            .removeSuffix("}")
            .trim()
        if (inner.isEmpty()) return null

        val entries = splitTopLevelEntries(inner)
        if (entries.isEmpty()) return null

        val block = mutableListOf<String>()
        entries.forEachIndexed { idx, rawPair ->
            val colonIdx = findTopLevelColon(rawPair)
            if (colonIdx <= 0) return null
            val key = rawPair.substring(0, colonIdx).trim()
            val value = rawPair.substring(colonIdx + 1).trim()
            if (key.isEmpty()) return null

            if (idx == 0) {
                block.add("  - $key: $value")
            } else {
                // اگر مقدار خودش یک map تو در تو باشد (مثل ws-opts: {path: /, headers: {Host: a.com}})
                // آن را به صورت flow map حفظ می‌کنیم تا ساختار خراب نشود.
                block.add("    $key: $value")
            }
        }
        return block
    }

    /**
     * جداسازی جفت‌های کلید:مقدار با در نظر گرفتن کوتیشن‌ها و آکولاد/براکت‌های تو در تو.
     */
    private fun splitTopLevelEntries(text: String): List<String> {
        val result = mutableListOf<String>()
        val sb = StringBuilder()
        var braceDepth = 0
        var bracketDepth = 0
        var inSingleQuote = false
        var inDoubleQuote = false
        var escaped = false

        for (ch in text) {
            if (escaped) {
                sb.append(ch)
                escaped = false
                continue
            }
            if (ch == '\\' && (inSingleQuote || inDoubleQuote)) {
                sb.append(ch)
                escaped = true
                continue
            }

            when (ch) {
                '\'' -> if (!inDoubleQuote) inSingleQuote = !inSingleQuote
                '"' -> if (!inSingleQuote) inDoubleQuote = !inDoubleQuote
                '{' -> if (!inSingleQuote && !inDoubleQuote) braceDepth++
                '}' -> if (!inSingleQuote && !inDoubleQuote && braceDepth > 0) braceDepth--
                '[' -> if (!inSingleQuote && !inDoubleQuote) bracketDepth++
                ']' -> if (!inSingleQuote && !inDoubleQuote && bracketDepth > 0) bracketDepth--
                ',' -> if (!inSingleQuote && !inDoubleQuote && braceDepth == 0 && bracketDepth == 0) {
                    val part = sb.toString().trim()
                    if (part.isNotEmpty()) result.add(part)
                    sb.clear()
                    continue
                }
            }
            sb.append(ch)
        }

        val last = sb.toString().trim()
        if (last.isNotEmpty()) result.add(last)
        return result
    }

    private fun findTopLevelColon(pair: String): Int {
        var inSingleQuote = false
        var inDoubleQuote = false
        var escaped = false

        for (i in pair.indices) {
            val ch = pair[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && (inSingleQuote || inDoubleQuote)) {
                escaped = true
                continue
            }
            when (ch) {
                '\'' -> if (!inDoubleQuote) inSingleQuote = !inSingleQuote
                '"' -> if (!inSingleQuote) inDoubleQuote = !inDoubleQuote
                ':' -> if (!inSingleQuote && !inDoubleQuote) return i
            }
        }
        return -1
    }
}
