package com.ali.vpn.core

import android.content.Context
import com.ali.vpn.VpnState

object DisruptionPipeline {

    /**
     * اجرای ترتیبی تمام موتورهای ضد اختلال روی فایل YAML هسته Mihomo:
     * 1. ResilienceEngine (MTU/KeepAlive/TCP-Concurrent/Sniffer/Anti-Poisoning DNS/Auto Groups)
     * 2. ModernTransportEngine (Clean IP Rotation, WS 0-RTT, uTLS Fingerprint, QUIC/Hy2/TUIC)
     * 3. AdvancedDisruptionMethods (Smux Padding, TFO-Off, Salamander Obfs, Bridge/Xray Fragment Chain)
     * 4. SlipNetOptimizer (SLIPNET-BRIDGE SOCKS5, Resolver Bypass, QUIC Block, High-Latency Tuning)
     * 5. AetherOptimizer (AETHER-BRIDGE SOCKS5, Endpoint Bypass, MASQUE/H2/Tor-Chain Tuning)
     */
    fun processMihomoConfig(context: Context, baseYaml: String): String {
        val step1 = ResilienceEngine.enhanceMihomoYaml(context, baseYaml)
        val step2 = ModernTransportEngine.apply(context, step1)
        val step3 = AdvancedDisruptionMethods.applyAll(context, step2)
        val step4 = SlipNetOptimizer.applyToMihomoYaml(context, step3)
        val step5 = AetherOptimizer.applyToMihomoYaml(context, step4)
        VpnState.addLog("[DisruptionPipeline] Applied: ${buildShortStatus(context)}")
        return step5
    }

    /**
     * تولید کانفیگ بهینه‌شده برای hev-socks5-tunnel.
     * در صورت فعال بودن Aether یا SlipNet، تنظیمات پر‌تاخیر و کنترل UDP آن‌ها اولویت می‌گیرد.
     */
    fun buildHevConfig(
        context: Context,
        mixedPort: Int,
        ipv6Active: Boolean,
        hevLogPath: String
    ): String {
        val aetherCfg = AetherPrefs.load(context)
        if (aetherCfg.enabled) {
            return AetherOptimizer.buildHevTunnelYaml(
                mixedPort = mixedPort,
                ipv6Active = ipv6Active,
                hevLogPath = hevLogPath,
                cfg = aetherCfg
            )
        }
        val slipCfg = SlipNetPrefs.load(context)
        if (slipCfg.enabled) {
            return SlipNetOptimizer.buildHevTunnelYaml(
                mixedPort = mixedPort,
                ipv6Active = ipv6Active,
                hevLogPath = hevLogPath,
                cfg = slipCfg
            )
        }
        return ResilienceEngine.buildHevTunnelYaml(
            context = context,
            mixedPort = mixedPort,
            ipv6Active = ipv6Active,
            hevLogPath = hevLogPath
        )
    }

    fun recommendedMtu(context: Context): Int {
        val aetherCfg = AetherPrefs.load(context)
        if (aetherCfg.enabled) {
            return aetherCfg.profile.tunnelMtu
        }
        val slipCfg = SlipNetPrefs.load(context)
        if (slipCfg.enabled) {
            return slipCfg.profile.tunnelMtu
        }
        return ResiliencePrefs.getProfile(context).recommendedMtu
    }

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
        val slip = SlipNetPrefs.load(context)
        val aether = AetherPrefs.load(context)
        val flags = buildList {
            add("Profile=${res.id}")
            add("MTU=${recommendedMtu(context)}")
            add("Strategy=${tr.strategy.id}")
            if (tr.cleanIps.isNotEmpty()) add("CleanIPs=${tr.cleanIps.size}")
            if (adv.smuxEnabled) add("Smux=${adv.smuxProtocol}")
            if (adv.xrayFragmentBridgeEnabled) add("XrayFrag=ON")
            if (adv.customBridgeNodeName.isNotBlank()) add("Bridge=${adv.customBridgeNodeName}")
            if (slip.enabled) add("SlipNet=${slip.profile.id}@${slip.bridgeHost}:${slip.bridgePort}")
            if (aether.enabled) add("Aether=${aether.profile.id}@${aether.bridgeHost}:${aether.bridgePort}")
        }
        return flags.joinToString(", ")
    }
}
