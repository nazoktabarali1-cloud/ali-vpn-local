package com.ali.vpn.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

enum class RuleMatchType(val clashKey: String) {
    DOMAIN_SUFFIX("DOMAIN-SUFFIX"),
    DOMAIN_KEYWORD("DOMAIN-KEYWORD"),
    DOMAIN("DOMAIN"),
    IP_CIDR("IP-CIDR")
}

enum class RuleAction(val clashTarget: String) {
    DIRECT("DIRECT"),
    PROXY("PROXY"),
    REJECT("REJECT")
}

data class CustomRoutingRule(
    val id: String = UUID.randomUUID().toString().substring(0, 8),
    val matchType: RuleMatchType,
    val pattern: String,
    val action: RuleAction,
    val enabled: Boolean = true
) {
    fun toClashRuleLine(): String {
        val clean = pattern.trim()
        return if (matchType == RuleMatchType.IP_CIDR) {
            "${matchType.clashKey},$clean,${action.clashTarget},no-resolve"
        } else {
            "${matchType.clashKey},$clean,${action.clashTarget}"
        }
    }
}

object RoutingRulesManager {
    private const val PREFS_NAME = "ali_vpn_custom_rules"
    private const val KEY_RULES = "rules_json"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(context: Context): List<CustomRoutingRule> {
        val raw = prefs(context).getString(KEY_RULES, "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        val out = mutableListOf<CustomRoutingRule>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val pattern = o.optString("pattern").trim()
            if (pattern.isEmpty()) continue
            val match = runCatching { RuleMatchType.valueOf(o.optString("matchType")) }
                .getOrDefault(RuleMatchType.DOMAIN_SUFFIX)
            val action = runCatching { RuleAction.valueOf(o.optString("action")) }
                .getOrDefault(RuleAction.DIRECT)
            out.add(
                CustomRoutingRule(
                    id = o.optString("id").ifBlank { UUID.randomUUID().toString().substring(0, 8) },
                    matchType = match,
                    pattern = pattern,
                    action = action,
                    enabled = o.optBoolean("enabled", true)
                )
            )
        }
        return out
    }

    fun save(context: Context, rules: List<CustomRoutingRule>) {
        val arr = JSONArray()
        rules.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("matchType", r.matchType.name)
                    put("pattern", r.pattern.trim())
                    put("action", r.action.name)
                    put("enabled", r.enabled)
                }
            )
        }
        prefs(context).edit().putString(KEY_RULES, arr.toString()).apply()
    }

    fun addRule(context: Context, rule: CustomRoutingRule): List<CustomRoutingRule> {
        val next = load(context) + rule
        save(context, next)
        return next
    }

    fun removeRule(context: Context, id: String): List<CustomRoutingRule> {
        val next = load(context).filterNot { it.id == id }
        save(context, next)
        return next
    }

    /**
     * قوانین فعال کاربر را در ابتدای بخش `rules:` کانفیگ Mihomo قرار می‌دهد
     * تا نسبت به قوانین پیش‌فرض اشتراک اولویت داشته باشند.
     */
    fun injectIntoMihomoYaml(context: Context, rawYaml: String): String {
        val activeRules = load(context).filter { it.enabled && it.pattern.isNotBlank() }
        if (activeRules.isEmpty()) return rawYaml

        val injectedLines = activeRules.joinToString("\n") { "  - ${it.toClashRuleLine()}" }
        val lines = rawYaml.replace("\r\n", "\n").split("\n")
        val idx = lines.indexOfFirst {
            it.isNotEmpty() && !it[0].isWhitespace() &&
                it.trim().lowercase(Locale.US).startsWith("rules:")
        }

        return if (idx >= 0) {
            buildString {
                for (i in 0..idx) appendLine(lines[i])
                appendLine(injectedLines)
                for (i in (idx + 1) until lines.size) appendLine(lines[i])
            }.trimEnd()
        } else {
            rawYaml.trimEnd() + "\n\nrules:\n" + injectedLines + "\n  - MATCH,PROXY\n"
        }
    }
}
