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
 * خط لوله مرکزی اعمال تنظیمات ضد اختلال روی config.yaml اجرایی هسته Mihomo.
 * اگر کلید اصلی (DisruptionMasterControl) خاموش باشد:
 * - هیچ تنظیمی پاک یا بازنویسی نمی‌شود.
 * - هیچ تغییر اضافی روی YAML پروفایل اعمال نمی‌شود.
 * - سرویس‌های کمکی (sidecar) متوقف می‌شوند.
 */
object DisruptionPipeline {

    const val DEFAULT_MTU = 1500
    const val DEFAULT_HEV_TIMEOUT_MS = 10_000
    const val DEFAULT_KEEPALIVE_SEC = 30

    /**
     * اعمال زنجیره‌ای تنظیمات ضد اختلال روی [rawYaml] بر اساس حالت فعال کاربر.
     */
    fun apply(
        context: Context,
        rawYaml: String,
        useCellularTuning: Boolean = false
    ): DisruptionPipelineResult {
        val appCtx = context.applicationContext

        // گارد کلید اصلی: غیرفعال‌سازی کامل بدون حذف یا ریست تنظیمات ذخیره‌شده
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

        // ۱) بررسی حالت اختصاصی پل‌های محلی (انحصار متقابل Aether و SlipNet)
        when {
            aetherCfg.enabled -> {
                val aetherRes = runCatching {
                    AetherOptimizer.applyToYaml(workingYaml, aetherCfg)
                }.getOrNull()
                if (aetherRes != null) {
                    workingYaml = aetherRes
                }
                effectiveMtu = aetherCfg.profile.tunnelMtu
                effectiveTimeoutMs = aetherCfg.profile.hevConnectTimeoutMs
                appliedSteps.add("Aether(${aetherCfg.profile.titleFa})")
            }

            slipCfg.enabled -> {
                val slipRes = runCatching {
                    SlipNetOptimizer.applyToYaml(workingYaml, slipCfg)
                }.getOrNull()
                if (slipRes != null) {
                    workingYaml = slipRes
                }
                effectiveMtu = slipCfg.profile.tunnelMtu
                effectiveTimeoutMs = slipCfg.profile.hevConnectTimeoutMs
                appliedSteps.add("SlipNet(${slipCfg.profile.titleFa})")
            }

            else -> {
                // ۲) تنظیمات پایه هسته Mihomo (TCP Concurrent / Sniffer / DNS / Auto Groups)
                workingYaml = applyBaseCoreFlags(
                    yaml = workingYaml,
                    tcpConcurrent = ResiliencePrefs.isTcpConcurrentEnabled(appCtx),
                    snifferEnabled = ResiliencePrefs.isSnifferEnabled(appCtx),
                    hardenedDns = ResiliencePrefs.isHardenedDnsEnabled(appCtx),
                    keepAliveSec = effectiveKeepAlive
                )
                appliedSteps.add("Profile(${profile.titleFa})")

                // ۳) استراتژی ترنسپورت مدرن (Clean IP / uTLS / QUIC)
                if (transportCfg.cleanIps.isNotEmpty() || transportCfg.enableQuicTuning) {
                    appliedSteps.add("Transport(${transportCfg.strategy.titleFa})")
                }

                // ۴) تنظیمات پیشرفته (Smux / TFO-Off / dialer-proxy / Salamander)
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

                // ۵) پل کمکی Xray TLS Fragmentation (فقط در صورت موجود بودن libxray.so)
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

    /**
     * توقف امن سرویس‌های جانبی (مانند هسته کمکی Xray Fragment)
     * بدون تغییر در تنظیمات ذخیره‌شده کاربر.
     */
    fun stopSidecars() {
        runCatching { XrayFragmentEngine.stop() }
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
