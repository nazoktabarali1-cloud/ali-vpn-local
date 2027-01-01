package com.ali.vpn.core

import android.content.Context
import com.ali.vpn.VpnState

object DisruptionPipeline {

    /**
     * اجرای ترتیبی تمام موتورهای ضد اختلال روی فایل YAML هسته Mihomo:
     * 1. ResilienceEngine (MTU/KeepAlive/TCP-Concurrent/Sniffer/Anti-Poisoning DNS/Auto Groups)
     * 2. ModernTransportEngine (Clean IP Rotation, WS 0-RTT, uTLS Fingerprint, QUIC/Hy2/TUIC)
     * 3. AdvancedDisruptionMethods (Smux Padding, TFO-Off, Salamander Obfs, Bridge/Xray Fragment Chain)
     */
    fun processMihomoConfig(context: Context, baseYaml: String): String {
        val step1 = ResilienceEngine.enhanceMihomoYaml(context, baseYaml)
        val step2 = ModernTransportEngine.apply(context, step1)
        val step3 = AdvancedDisruptionMethods.applyAll(context, step2)
        VpnState.addLog("[DisruptionPipeline] Applied: ${buildShortStatus(context)}")
        return step3
    }

    /**
     * تولید کانفیگ بهینه‌شده برای hev-socks5-tunnel
     */
    fun buildHevConfig(
        context: Context,
        mixedPort: Int,
        ipv6Active: Boolean,
        hevLogPath: String
    ): String {
        return ResilienceEngine.buildHevTunnelYaml(
            context = context,
            mixedPort = mixedPort,
            ipv6Active = ipv6Active,
            hevLogPath = hevLogPath
        )
    }

    fun recommendedMtu(context: Context): Int =
        ResiliencePrefs.getProfile(context).recommendedMtu

    /**
     * در صورت فعال بودن پل Xray Fragment و وجود باینری libxray.so، هسته کمکی Xray را روشن می‌کند.
     */
    fun startSidecarsIfNeeded(context: Context) {
        val adv = AdvancedDisruptionPrefs.load(context)
        val xrayCfg = XrayFragmentPrefs.load(context)
        if (adv.xrayFragmentBridgeEnabled && xrayCfg.enabled && xrayCfg.preset != FragmentPreset.OFF) {
            if (XrayFragmentEngine.isBinaryAvailable(context)) {
                XrayFragmentEngine.startProcess(context, xrayCfg)
            } else {
                VpnState.addLog("[DisruptionPipeline] Xray bridge requested but libxray.so not found; continuing with Mihomo only.")
            }
        }
    }

    fun stopSidecars() {
        XrayFragmentEngine.stopProcess()
    }

    fun buildShortStatus(context: Context): String {
        val res = ResiliencePrefs.getProfile(context)
        val tr = ModernTransportPrefs.load(context)
        val adv = AdvancedDisruptionPrefs.load(context)
        val flags = buildList {
            add("Profile=${res.id}")
            add("MTU=${res.recommendedMtu}")
            add("Strategy=${tr.strategy.id}")
            if (tr.cleanIps.isNotEmpty()) add("CleanIPs=${tr.cleanIps.size}")
            if (adv.smuxEnabled) add("Smux=${adv.smuxProtocol}")
            if (adv.xrayFragmentBridgeEnabled) add("XrayFrag=ON")
            if (adv.customBridgeNodeName.isNotBlank()) add("Bridge=${adv.customBridgeNodeName}")
        }
        return flags.joinToString(", ")
    }
}
