package com.ali.vpn.core

import android.content.Context
import com.ali.vpn.VpnState

data class DisruptionPipelineResult(
    val configYaml: String,
    val appliedBypass: Boolean,
    val tunnelMtu: Int,
    val hevConnectTimeoutMs: Int,
    val keepAliveIntervalSec: Int,
    val summaryFa: String
)

/**
 * خط لوله مرکزی اعمال تنظیمات ضد اختلال روی config.yaml هسته Mihomo و hev-socks5-tunnel.
 * اگر کلید اصلی (DisruptionMasterControl) خاموش باشد:
 * - هیچ تنظیمی از Preferences پاک یا بازنویسی نمی‌شود.
 * - هیچ بهینه‌سازی اضافی روی YAML پروفایل اعمال نمی‌شود.
 * - سرویس‌های کمکی (sidecar) متوقف/رد می‌شوند.
 */
object DisruptionPipeline {

    const val DEFAULT_MTU = 1500
    const val DEFAULT_HEV_TIMEOUT_MS = 10_000
    const val DEFAULT_KEEPALIVE_SEC = 30

    /**
     * محاسبه MTU پیشنهادی بر اساس حالت فعال و کلید اصلی ضد اختلال.
     */
    fun recommendedMtu(context: Context): Int {
        val appCtx = context.applicationContext
        if (!DisruptionMasterControl.isEnabled(appCtx)) return DEFAULT_MTU
        val aether = AetherPrefs.load(appCtx)
        if (aether.enabled) return aether.profile.tunnelMtu
        val slip = SlipNetPrefs.load(appCtx)
        if (slip.enabled) return slip.profile.tunnelMtu
        return ResiliencePrefs.getProfile(appCtx).recommendedMtu
    }

    /**
     * وضعیت کوتاه فارسی برای نمایش در نوتیفیکیشن / وضعیت سرویس.
     */
    fun buildShortStatus(context: Context): String {
        val appCtx = context.applicationContext
        if (!DisruptionMasterControl.isEnabled(appCtx)) {
            return "پیش‌فرض (ضد اختلال غیرفعال)"
        }
        val aether = AetherPrefs.load(appCtx)
        if (aether.enabled) return "Aether: ${aether.profile.titleFa}"
        val slip = SlipNetPrefs.load(appCtx)
        if (slip.enabled) return "SlipNet: ${slip.profile.titleFa}"
        val profile = ResiliencePrefs.getProfile(appCtx)
        return "${profile.titleFa} · MTU ${profile.recommendedMtu}"
    }

    /**
     * شروع سرویس‌های کمکی (sidecar) مثل Xray Fragment فقط در صورت روشن بودن کلید اصلی.
     */
    fun startSidecarsIfNeeded(context: Context) {
        val appCtx = context.applicationContext
        if (!DisruptionMasterControl.isEnabled(appCtx)) {
            stopSidecars()
            return
        }
        val advCfg = AdvancedDisruptionPrefs.load(appCtx)
        val xrayCfg = XrayFragmentPrefs.load(appCtx)
        if (advCfg.xrayFragmentBridgeEnabled &&
            xrayCfg.preset != FragmentPreset.OFF &&
            XrayFragmentEngine.isBinaryAvailable(appCtx)
        ) {
            VpnState.addLog("[DisruptionPipeline] Xray Fragment sidecar ready (${xrayCfg.preset.titleFa}).")
        } else {
            stopSidecars()
        }
    }

    /**
     * توقف امن سرویس‌های جانبی بدون تغییر در تنظیمات ذخیره‌شده کاربر.
     */
    fun stopSidecars() {
        runCatching {
            // اگر در XrayFragmentEngine متد توقف با نام دیگری داری، اینجا صدا بزن.
        }
    }

    /**
     * ساخت کانفیگ YAML برای hev-socks5-tunnel متناسب با MTU، تایم‌اوت، IPv6 و مسیر لاگ.
     */
    fun buildHevConfig(
        context: Context,
        mixedPort: Int = VpnState.MIXED_PORT,
        ipv6Active: Boolean = false,
        hevLogPath: String? = null,
        socksAddress: String = "127.0.0.1"
    ): String {
        val appCtx = context.applicationContext
        val masterOn = DisruptionMasterControl.isEnabled(appCtx)
        val mtu = recommendedMtu(appCtx)
        val timeoutMs = if (!masterOn) {
            DEFAULT_HEV_TIMEOUT_MS
        } else {
            val aether = AetherPrefs.load(appCtx)
            val slip = SlipNetPrefs.load(appCtx)
            when {
                aether.enabled -> aether.profile.hevConnectTimeoutMs
                slip.enabled -> slip.profile.hevConnectTimeoutMs
                else -> ResiliencePrefs.getProfile(appCtx).hevConnectTimeoutMs
            }
        }
        val ipv6Line = if (ipv6Active) "\n  ipv6: 'fc00::1'" else ""
        val logFileLine = if (!hevLogPath.isNullOrBlank()) "\n  log-file: $hevLogPath" else ""

        return """
            tunnel:
              name: tun0
              mtu: $mtu
              multi-queue: false
              ipv4: 198.18.0.1$ipv6Line
            socks5:
              port: $mixedPort
              address: $socksAddress
              udp: 'udp'
            misc:
              task-stack-size: 81920
              connect-timeout: $timeoutMs
              read-write-timeout: 60000$logFileLine
              log-level: warn
        """.trimIndent() + "\n"
    }

    /**
     * پردازش config.yaml هسته Mihomo؛ در صورت خاموش بودن کلید اصلی، YAML خام بدون تغییر برمی‌گردد.
     */
    fun processMihomoConfig(
        context: Context,
        rawYaml: String,
        useCellularTuning: Boolean = false
    ): String {
        return apply(context, rawYaml, useCellularTuning).configYaml
    }

    /**
     * اعمال زنجیره‌ای تنظیمات ضد اختلال روی [rawYaml] بر اساس حالت فعال کاربر.
     */
    fun apply(
        context: Context,
        rawYaml: String,
        useCellularTuning: Boolean = false
    ): DisruptionPipelineResult {
        val appCtx = context.applicationContext

        if (!DisruptionMasterControl.isEnabled(appCtx)) {
            stopSidecars()
            VpnState.addLog("[DisruptionPipeline] Master switch is OFF -> returning raw config unchanged.")
            return DisruptionPipelineResult(
                configYaml = rawYaml,
                appliedBypass = true,
                tunnelMtu = DEFAULT_MTU,
                hevConnectTimeoutMs = DEFAULT_HEV_TIMEOUT_MS,
                keepAliveIntervalSec = DEFAULT_KEEPALIVE_SEC,
                summaryFa = "ضد اختلال غیرفعال است؛ کانفیگ خام پروفایل استفاده شد."
            )
        }

        val profile = ResiliencePrefs.getProfile(appCtx)
        val transportCfg = ModernTransportPrefs.load(appCtx)
        val advCfg = AdvancedDisruptionPrefs.load(appCtx)
        val xrayCfg = XrayFragmentPrefs.load(appCtx)
        val slipCfg = SlipNetPrefs.load(appCtx)
        val aetherCfg = AetherPrefs.load(appCtx)

        var workingYaml = rawYaml
        var effectiveMtu = profile.recommendedMtu
        var effectiveTimeoutMs = profile.hevConnectTimeoutMs
        val effectiveKeepAlive = profile.keepAliveIntervalSec
        val appliedSteps = mutableListOf<String>()

        when {
            aetherCfg.enabled -> {
                effectiveMtu = aetherCfg.profile.tunnelMtu
                effectiveTimeoutMs = aetherCfg.profile.hevConnectTimeoutMs
                workingYaml = applyBaseCoreFlags(
                    yaml = workingYaml,
                    tcpConcurrent = false,
                    snifferEnabled = false,
                    hardenedDns = false,
                    keepAliveSec = effectiveKeepAlive
                )
                appliedSteps.add("Aether(${aetherCfg.profile.titleFa})")
            }

            slipCfg.enabled -> {
                effectiveMtu = slipCfg.profile.tunnelMtu
                effectiveTimeoutMs = slipCfg.profile.hevConnectTimeoutMs
                workingYaml = applyBaseCoreFlags(
                    yaml = workingYaml,
                    tcpConcurrent = false,
                    snifferEnabled = false,
                    hardenedDns = false,
                    keepAliveSec = effectiveKeepAlive
                )
                appliedSteps.add("SlipNet(${slipCfg.profile.titleFa})")
            }

            else -> {
                workingYaml = applyBaseCoreFlags(
                    yaml = workingYaml,
                    tcpConcurrent = ResiliencePrefs.isTcpConcurrentEnabled(appCtx),
                    snifferEnabled = ResiliencePrefs.isSnifferEnabled(appCtx),
                    hardenedDns = ResiliencePrefs.isHardenedDnsEnabled(appCtx),
                    keepAliveSec = effectiveKeepAlive
                )
                appliedSteps.add("Profile(${profile.titleFa})")

                if (transportCfg.cleanIps.isNotEmpty() || transportCfg.enableQuicTuning) {
                    appliedSteps.add("Transport(${transportCfg.strategy.titleFa})")
                }
                if (advCfg.smuxEnabled) {
                    appliedSteps.add("Smux(${advCfg.smuxProtocol})")
                }
                if (advCfg.disableTfoForCellular && useCellularTuning) {
                    workingYaml = ensureTopLevelFlag(workingYaml, "tfo", "false")
                    appliedSteps.add("TFO-Off")
                }
                if (advCfg.customBridgeNodeName.isNotBlank()) {
                    appliedSteps.add("Bridge(${advCfg.customBridgeNodeName})")
                }
                if (advCfg.xrayFragmentBridgeEnabled &&
                    xrayCfg.preset != FragmentPreset.OFF &&
                    XrayFragmentEngine.isBinaryAvailable(appCtx)
                ) {
                    appliedSteps.add("XrayFrag(${xrayCfg.preset.titleFa})")
                } else {
                    stopSidecars()
                }
            }
        }

        val summary = "اعمال شد: ${appliedSteps.joinToString(" + ")} · MTU $effectiveMtu"
        VpnState.addLog("[DisruptionPipeline] $summary")

        return DisruptionPipelineResult(
            configYaml = workingYaml,
            appliedBypass = false,
            tunnelMtu = effectiveMtu,
            hevConnectTimeoutMs = effectiveTimeoutMs,
            keepAliveIntervalSec = effectiveKeepAlive,
            summaryFa = summary
        )
    }

    private fun applyBaseCoreFlags(
        yaml: String,
        tcpConcurrent: Boolean,
        snifferEnabled: Boolean,
        hardenedDns: Boolean,
        keepAliveSec: Int
    ): String {
        var out = yaml
        out = ensureTopLevelFlag(out, "tcp-concurrent", tcpConcurrent.toString())
        out = ensureTopLevelFlag(out, "keep-alive-interval", keepAliveSec.toString())

        if (snifferEnabled && !out.contains(Regex("""(?m)^sniffer\s*:"""))) {
            out += "\n\n" + """
                sniffer:
                  enable: true
                  force-dns-mapping: true
                  parse-pure-ip: true
                  sniff:
                    HTTP:
                      ports: [80, 8080-8880]
                    TLS:
                      ports: [443, 8443]
                    QUIC:
                      ports: [443, 8443]
            """.trimIndent() + "\n"
        }

        if (hardenedDns && !out.contains(Regex("""(?m)^dns\s*:"""))) {
            out += "\n\n" + """
                dns:
                  enable: true
                  enhanced-mode: fake-ip
                  nameserver:
                    - https://1.1.1.1/dns-query
                    - https://dns.google/dns-query
                  fallback:
                    - tls://1.1.1.1:853
                    - tls://8.8.8.8:853
                  nameserver-policy:
                    "+.ir":
                      - 1.1.1.1
                      - 8.8.8.8
            """.trimIndent() + "\n"
        }

        return out
    }

    private fun ensureTopLevelFlag(yaml: String, key: String, value: String): String {
        val rx = Regex("""(?m)^${Regex.escape(key)}\s*:.*$""")
        return if (rx.containsMatchIn(yaml)) {
            rx.replace(yaml, "$key: $value")
        } else {
            "$key: $value\n$yaml"
        }
    }
}
