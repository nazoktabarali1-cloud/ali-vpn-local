package com.ali.vpn.ui

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.VpnService
import android.util.Log
import java.net.InetAddress
import java.util.Locale

data class VpnCoreSettings(
    val ipStackMode: IpStackMode = IpStackMode.IPV4_ONLY,
    val allowLan: Boolean = false,
    val dnsMode: DnsProtocolMode = DnsProtocolMode.DOH,
    val primaryDns: String = VpnSettingsPrefs.DEFAULT_DOH_URL,
    val fallbackDns: String = VpnSettingsPrefs.DEFAULT_FALLBACK_DNS,
    val fakeIpEnabled: Boolean = true,
    val splitTunnelMode: SplitTunnelMode = SplitTunnelMode.DISABLED,
    val splitTunnelPackages: Set<String> = emptySet()
) {
    val isIpv6Enabled: Boolean
        get() = ipStackMode == IpStackMode.DUAL_STACK || ipStackMode == IpStackMode.IPV6_PREFER

    val preferIpv6: Boolean
        get() = ipStackMode == IpStackMode.IPV6_PREFER

    fun applyTo(uiState: VpnSettingsUiState): VpnSettingsUiState = uiState.copy(
        ipStackMode = ipStackMode,
        allowLan = allowLan,
        dnsMode = dnsMode,
        primaryDns = primaryDns,
        fallbackDns = fallbackDns,
        fakeIpEnabled = fakeIpEnabled,
        splitTunnelMode = splitTunnelMode,
        splitTunnelPackages = splitTunnelPackages
    )
}

object VpnSettingsPrefs {
    private const val TAG = "VpnSettingsPrefs"
    private const val PREFS_NAME = "ali_vpn_core_settings"

    private const val KEY_IP_STACK_MODE = "ip_stack_mode"
    private const val KEY_ALLOW_LAN = "allow_lan"
    private const val KEY_DNS_MODE = "dns_mode"
    private const val KEY_PRIMARY_DNS = "primary_dns"
    private const val KEY_FALLBACK_DNS = "fallback_dns"
    private const val KEY_FAKE_IP = "fake_ip_enabled"
    private const val KEY_SPLIT_MODE = "split_tunnel_mode"
    private const val KEY_SPLIT_PACKAGES = "split_tunnel_packages"

    const val DEFAULT_DOH_URL = "https://1.1.1.1/dns-query"
    const val DEFAULT_DOT_URL = "tls://1.1.1.1:853"
    const val DEFAULT_FALLBACK_DNS = "8.8.8.8"
    private const val SECONDARY_BOOTSTRAP_DNS = "1.1.1.1"

    private val IPV4_REGEX = Regex(
        """^((25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\.){3}(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)$"""
    )

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @JvmStatic
    fun load(context: Context): VpnCoreSettings {
        val sp = prefs(context)

        val ipStack = parseEnum(
            raw = sp.getString(KEY_IP_STACK_MODE, null),
            default = IpStackMode.IPV4_ONLY
        )
        val allowLan = sp.getBoolean(KEY_ALLOW_LAN, false)
        val dnsMode = parseEnum(
            raw = sp.getString(KEY_DNS_MODE, null),
            default = DnsProtocolMode.DOH
        )
        val defaultPrimary = when (dnsMode) {
            DnsProtocolMode.DOT -> DEFAULT_DOT_URL
            else -> DEFAULT_DOH_URL
        }
        val primaryDns = sanitizeInline(sp.getString(KEY_PRIMARY_DNS, defaultPrimary).orEmpty())
            .ifBlank { defaultPrimary }
        val fallbackDns = sanitizeInline(sp.getString(KEY_FALLBACK_DNS, DEFAULT_FALLBACK_DNS).orEmpty())
            .ifBlank { DEFAULT_FALLBACK_DNS }
        val fakeIp = sp.getBoolean(KEY_FAKE_IP, true)
        val splitMode = parseEnum(
            raw = sp.getString(KEY_SPLIT_MODE, null),
            default = SplitTunnelMode.DISABLED
        )
        // کپی دفاعی از StringSet چون SharedPreferences ارجاع داخلی برمی‌گرداند
        val rawPackages = sp.getStringSet(KEY_SPLIT_PACKAGES, null)
        val selfPkg = context.applicationContext.packageName
        val packages = rawPackages
            ?.asSequence()
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() && it != selfPkg }
            ?.toSet()
            ?: emptySet()

        return VpnCoreSettings(
            ipStackMode = ipStack,
            allowLan = allowLan,
            dnsMode = dnsMode,
            primaryDns = primaryDns,
            fallbackDns = fallbackDns,
            fakeIpEnabled = fakeIp,
            splitTunnelMode = splitMode,
            splitTunnelPackages = packages
        )
    }

    @JvmStatic
    fun save(context: Context, settings: VpnCoreSettings) {
        val selfPkg = context.applicationContext.packageName
        val cleanedPackages = settings.splitTunnelPackages
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != selfPkg }
            .toSet()

        prefs(context).edit()
            .putString(KEY_IP_STACK_MODE, settings.ipStackMode.name)
            .putBoolean(KEY_ALLOW_LAN, settings.allowLan)
            .putString(KEY_DNS_MODE, settings.dnsMode.name)
            .putString(KEY_PRIMARY_DNS, sanitizeInline(settings.primaryDns))
            .putString(KEY_FALLBACK_DNS, sanitizeInline(settings.fallbackDns))
            .putBoolean(KEY_FAKE_IP, settings.fakeIpEnabled)
            .putString(KEY_SPLIT_MODE, settings.splitTunnelMode.name)
            .putStringSet(KEY_SPLIT_PACKAGES, HashSet(cleanedPackages))
            .apply()
    }

    @JvmStatic
    fun updateIpStack(context: Context, mode: IpStackMode): VpnCoreSettings {
        val updated = load(context).copy(ipStackMode = mode)
        save(context, updated)
        return updated
    }

    @JvmStatic
    fun updateAllowLan(context: Context, allowLan: Boolean): VpnCoreSettings {
        val updated = load(context).copy(allowLan = allowLan)
        save(context, updated)
        return updated
    }

    @JvmStatic
    fun updateDns(
        context: Context,
        mode: DnsProtocolMode,
        primaryDns: String,
        fallbackDns: String,
        fakeIpEnabled: Boolean
    ): VpnCoreSettings {
        val updated = load(context).copy(
            dnsMode = mode,
            primaryDns = sanitizeInline(primaryDns),
            fallbackDns = sanitizeInline(fallbackDns),
            fakeIpEnabled = fakeIpEnabled
        )
        save(context, updated)
        return updated
    }

    @JvmStatic
    fun updateSplitTunnel(
        context: Context,
        mode: SplitTunnelMode,
        packages: Set<String>
    ): VpnCoreSettings {
        val updated = load(context).copy(
            splitTunnelMode = mode,
            splitTunnelPackages = packages
        )
        save(context, updated)
        return updated
    }

    @JvmStatic
    fun reset(context: Context): VpnCoreSettings {
        val defaults = VpnCoreSettings()
        save(context, defaults)
        return defaults
    }

    // -------------------------------------------------------------------------
    // بخش انتقال تنظیمات به VpnService.Builder (سازگار با TProxyService.java)
    // -------------------------------------------------------------------------

    @JvmStatic
    fun isIpv6Enabled(context: Context): Boolean = load(context).isIpv6Enabled

    /**
     * اعمال Split Tunneling دوحالته روی VpnService.Builder.
     * - همیشه پکیج خود اپلیکیشن (com.ali.vpn) را از حلقه تونل خارج نگه می‌دارد.
     * - اگر یکی از پکیج‌های ذخیره‌شده حذف شده باشد، بدون کرش از آن رد می‌شود.
     */
    @JvmStatic
    fun applySplitTunneling(context: Context, builder: VpnService.Builder) {
        applySplitTunneling(context, builder, load(context))
    }

    @JvmStatic
    fun applySplitTunneling(
        context: Context,
        builder: VpnService.Builder,
        settings: VpnCoreSettings
    ) {
        val selfPkg = context.applicationContext.packageName
        val candidates = settings.splitTunnelPackages
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != selfPkg }
            .toList()

        when (settings.splitTunnelMode) {
            SplitTunnelMode.DISABLED -> {
                safeAddDisallowed(builder, selfPkg)
            }

            SplitTunnelMode.BYPASS_SELECTED -> {
                safeAddDisallowed(builder, selfPkg)
                for (pkg in candidates) {
                    safeAddDisallowed(builder, pkg)
                }
            }

            SplitTunnelMode.ONLY_SELECTED -> {
                var addedCount = 0
                for (pkg in candidates) {
                    if (safeAddAllowed(builder, pkg)) {
                        addedCount++
                    }
                }
                // اگر هیچ اپلیکیشن معتبری انتخاب/نصب نشده باشد، به حالت امن پیش‌فرض برمی‌گردد
                if (addedCount == 0) {
                    Log.w(TAG, "ONLY_SELECTED had no installed packages; falling back to disallowing self only.")
                    safeAddDisallowed(builder, selfPkg)
                }
            }
        }
    }

    /**
     * در صورت فعال بودن IPv6 در تنظیمات، آدرس و مسیر پیش‌فرض IPv6 را به VpnService.Builder اضافه می‌کند.
     * نکته: فقط زمانی فراخوانی شود که فایل کانفیگ hev-socks5-tunnel نیز ipv6 را پشتیبانی کند.
     */
    @JvmStatic
    @JvmOverloads
    fun applyIpv6RoutesIfEnabled(
        context: Context,
        builder: VpnService.Builder,
        tunnelIpv6Address: String = "fc00::1",
        prefixLength: Int = 128
    ): Boolean {
        val settings = load(context)
        if (!settings.isIpv6Enabled) return false
        return runCatching {
            builder.addAddress(tunnelIpv6Address, prefixLength)
            builder.addRoute("::", 0)
            true
        }.onFailure { err ->
            Log.w(TAG, "Failed to apply IPv6 TUN route: ${err.message}")
        }.getOrDefault(false)
    }

    /**
     * اضافه کردن سرور DNS به VpnService.Builder بر اساس تنظیمات کاربر.
     */
    @JvmStatic
    fun applyBuilderDns(
        context: Context,
        builder: VpnService.Builder,
        settings: VpnCoreSettings = load(context)
    ) {
        val primaryIp = resolveBootstrapIp(settings.fallbackDns)
        runCatching {
            builder.addDnsServer(primaryIp)
            if (primaryIp != SECONDARY_BOOTSTRAP_DNS) {
                builder.addDnsServer(SECONDARY_BOOTSTRAP_DNS)
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to set builder DNS server: ${err.message}")
        }
    }

    // -------------------------------------------------------------------------
    // بخش تزریق تنظیمات به فایل YAML کانفیگ Mihomo
    // -------------------------------------------------------------------------

    @JvmStatic
    fun patchMihomoConfig(context: Context, rawYaml: String): String =
        patchMihomoConfig(rawYaml, load(context))

    /**
     * کلیدهای سطح بالای allow-lan، ipv6 و کل بلوک dns را در کانفیگ Mihomo به‌روزرسانی می‌کند
     * بدون اینکه به mixed-port، external-controller، proxies، proxy-groups یا rules آسیبی بزند.
     */
    @JvmStatic
    fun patchMihomoConfig(rawYaml: String, settings: VpnCoreSettings): String {
        val normalized = rawYaml.replace("\r\n", "\n").replace("\r", "\n")
        val lines = normalized.split("\n")

        var hasDocStart = false
        val bodyLines = ArrayList<String>(lines.size)
        var inTopLevelDnsBlock = false

        for (index in lines.indices) {
            val line = lines[index]

            if (index == 0 && line.trim() == "---") {
                hasDocStart = true
                continue
            }

            if (inTopLevelDnsBlock) {
                // هر خط غیرخالی در ستون ۰ به معنای پایان بلوک dns است
                if (line.isNotEmpty() && !line[0].isWhitespace()) {
                    inTopLevelDnsBlock = false
                } else {
                    continue
                }
            }

            val isTopLevel = line.isNotEmpty() && !line[0].isWhitespace()
            if (isTopLevel) {
                val trimmed = line.trimStart()
                if (
                    trimmed.startsWith("allow-lan:") ||
                    trimmed.startsWith("ipv6:")
                ) {
                    continue
                }
                if (trimmed == "dns:" || trimmed.startsWith("dns:") && !trimmed.startsWith("dns-")) {
                    inTopLevelDnsBlock = true
                    continue
                }
            }

            bodyLines.add(line)
        }

        val headerBlock = buildString {
            if (hasDocStart) {
                append("---\n")
            }
            append("allow-lan: ").append(settings.allowLan).append('\n')
            append("ipv6: ").append(settings.isIpv6Enabled).append('\n')
            append(buildMihomoDnsYaml(settings))
            append('\n')
        }

        val remaining = bodyLines.joinToString("\n").trimStart('\n')
        return if (remaining.isEmpty()) {
            headerBlock
        } else {
            headerBlock + "\n" + remaining
        }
    }

    /**
     * تولید بلوک استاندارد `dns:` برای هسته Mihomo شامل DoH / DoT، Bootstrap IP و Fake-IP.
     */
    @JvmStatic
    fun buildMihomoDnsYaml(settings: VpnCoreSettings): String {
        val ipv6 = settings.isIpv6Enabled
        val bootstrapPrimary = resolveBootstrapIp(settings.fallbackDns)
        val bootstrapList = linkedSetOf(bootstrapPrimary, SECONDARY_BOOTSTRAP_DNS, DEFAULT_FALLBACK_DNS)
            .filter { isValidIpLiteral(it) }
            .ifEmpty { listOf(SECONDARY_BOOTSTRAP_DNS, DEFAULT_FALLBACK_DNS) }

        val primaryResolver = resolveEffectiveResolver(settings)
        val fallbackResolvers = buildFallbackResolvers(settings, primaryResolver)

        return buildString {
            appendLine("dns:")
            appendLine("  enable: true")
            appendLine("  ipv6: $ipv6")
            appendLine("  prefer-h3: false")
            appendLine("  use-hosts: true")
            appendLine("  respect-rules: false")
            if (settings.fakeIpEnabled) {
                appendLine("  enhanced-mode: fake-ip")
                appendLine("  fake-ip-range: 198.18.0.1/16")
                appendLine("  fake-ip-filter:")
                appendLine("    - \"*.lan\"")
                appendLine("    - \"*.local\"")
                appendLine("    - \"localhost.ptlogin2.qq.com\"")
                appendLine("    - \"+.msftconnecttest.com\"")
                appendLine("    - \"+.msftncsi.com\"")
                appendLine("    - \"connectivitycheck.gstatic.com\"")
                appendLine("    - \"connectivitycheck.android.com\"")
            } else {
                appendLine("  enhanced-mode: redir-host")
            }

            // Mihomo برای resolve دامنه سرورهای DoH/DoT نیاز به IP خالص در default-nameserver دارد
            appendLine("  default-nameserver:")
            for (ip in bootstrapList) {
                appendLine("    - $ip")
            }

            appendLine("  nameserver:")
            appendLine("    - ${quoteYamlValue(primaryResolver)}")
            if (settings.dnsMode == DnsProtocolMode.SYSTEM && bootstrapPrimary != primaryResolver) {
                appendLine("    - ${quoteYamlValue(bootstrapPrimary)}")
            }

            if (fallbackResolvers.isNotEmpty()) {
                appendLine("  fallback:")
                for (fb in fallbackResolvers) {
                    appendLine("    - ${quoteYamlValue(fb)}")
                }
                appendLine("  fallback-filter:")
                appendLine("    geoip: false")
                appendLine("    ipcidr:")
                appendLine("      - 240.0.0.0/4")
                appendLine("      - 0.0.0.0/32")
            }
        }.trimEnd()
    }

    // -------------------------------------------------------------------------
    // توابع کمکی داخلی
    // -------------------------------------------------------------------------

    private fun resolveEffectiveResolver(settings: VpnCoreSettings): String {
        val raw = sanitizeInline(settings.primaryDns)
        return when (settings.dnsMode) {
            DnsProtocolMode.SYSTEM -> {
                resolveBootstrapIp(settings.fallbackDns)
            }
            DnsProtocolMode.DOH -> {
                when {
                    raw.startsWith("https://", ignoreCase = true) -> raw
                    raw.isBlank() -> DEFAULT_DOH_URL
                    raw.contains("://") -> DEFAULT_DOH_URL
                    else -> "https://$raw/dns-query"
                }
            }
            DnsProtocolMode.DOT -> {
                when {
                    raw.startsWith("tls://", ignoreCase = true) -> raw
                    raw.isBlank() -> DEFAULT_DOT_URL
                    raw.contains("://") -> DEFAULT_DOT_URL
                    raw.contains(":") -> "tls://$raw"
                    else -> "tls://$raw:853"
                }
            }
        }
    }

    private fun buildFallbackResolvers(
        settings: VpnCoreSettings,
        primaryResolver: String
    ): List<String> {
        val result = linkedSetOf<String>()
        val rawFallback = sanitizeInline(settings.fallbackDns)
        if (rawFallback.isNotEmpty() && rawFallback != primaryResolver) {
            result.add(rawFallback)
        }
        when (settings.dnsMode) {
            DnsProtocolMode.DOH -> {
                if (primaryResolver != "https://dns.google/dns-query") {
                    result.add("https://dns.google/dns-query")
                }
            }
            DnsProtocolMode.DOT -> {
                if (primaryResolver != "tls://dns.google:853") {
                    result.add("tls://dns.google:853")
                }
            }
            DnsProtocolMode.SYSTEM -> {
                if (primaryResolver != DEFAULT_FALLBACK_DNS) {
                    result.add(DEFAULT_FALLBACK_DNS)
                }
            }
        }
        return result.toList()
    }

    private fun resolveBootstrapIp(candidate: String): String {
        val cleaned = sanitizeInline(candidate)
        return if (isValidIpLiteral(cleaned)) cleaned else DEFAULT_FALLBACK_DNS
    }

    private fun isValidIpLiteral(value: String): Boolean {
        if (value.isBlank()) return false
        if (IPV4_REGEX.matches(value)) return true
        // بررسی IPv6 بدون ایجاد درخواست DNS
        if (!value.contains(':')) return false
        return runCatching {
            val bytes = InetAddress.getByName(value).address
            bytes.size == 16
        }.getOrDefault(false)
    }

    private fun safeAddDisallowed(builder: VpnService.Builder, packageName: String): Boolean {
        return try {
            builder.addDisallowedApplication(packageName)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            Log.w(TAG, "Skip disallowing missing package: $packageName")
            false
        } catch (e: Exception) {
            Log.w(TAG, "Error disallowing package $packageName: ${e.message}")
            false
        }
    }

    private fun safeAddAllowed(builder: VpnService.Builder, packageName: String): Boolean {
        return try {
            builder.addAllowedApplication(packageName)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            Log.w(TAG, "Skip allowing missing package: $packageName")
            false
        } catch (e: Exception) {
            Log.w(TAG, "Error allowing package $packageName: ${e.message}")
            false
        }
    }

    private fun sanitizeInline(input: String): String =
        input
            .replace("\r", "")
            .replace("\n", "")
            .replace("\"", "")
            .replace("'", "")
            .trim()

    private fun quoteYamlValue(value: String): String {
        val safe = sanitizeInline(value)
        return "\"$safe\""
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, default: T): T {
        if (raw.isNullOrBlank()) return default
        return runCatching { enumValueOf<T>(raw.trim().uppercase(Locale.US)) }
            .getOrDefault(default)
    }
}
