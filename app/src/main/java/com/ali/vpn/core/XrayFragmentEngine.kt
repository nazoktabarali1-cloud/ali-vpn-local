package com.ali.vpn.core

import android.content.Context
import com.ali.vpn.VpnState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

enum class FragmentPreset(
    val id: String,
    val titleFa: String,
    val packets: String,
    val lengthRange: String,
    val intervalRange: String,
    val noiseEnabled: Boolean,
    val noisePacketRange: String,
    val noiseDelayRange: String
) {
    OFF(
        id = "off",
        titleFa = "خاموش",
        packets = "tlshello",
        lengthRange = "100-200",
        intervalRange = "10-20",
        noiseEnabled = false,
        noisePacketRange = "50-150",
        noiseDelayRange = "10-20"
    ),
    LIGHT(
        id = "light",
        titleFa = "سبک (سرعت بالا)",
        packets = "tlshello",
        lengthRange = "100-200",
        intervalRange = "10-20",
        noiseEnabled = false,
        noisePacketRange = "50-120",
        noiseDelayRange = "10-20"
    ),
    BALANCED(
        id = "balanced",
        titleFa = "متعادل (پیشنهادی)",
        packets = "tlshello",
        lengthRange = "50-100",
        intervalRange = "10-30",
        noiseEnabled = true,
        noisePacketRange = "50-150",
        noiseDelayRange = "10-20"
    ),
    AGGRESSIVE(
        id = "aggressive",
        titleFa = "تهاجمی (اختلال شدید)",
        packets = "1-3",
        lengthRange = "10-30",
        intervalRange = "5-15",
        noiseEnabled = true,
        noisePacketRange = "100-250",
        noiseDelayRange = "10-30"
    ),
    EXTREME_BLACKOUT(
        id = "extreme_blackout",
        titleFa = "فوق‌تهاجمی (حالت بقا)",
        packets = "1-5",
        lengthRange = "5-20",
        intervalRange = "20-45",
        noiseEnabled = true,
        noisePacketRange = "120-300",
        noiseDelayRange = "15-40"
    );

    companion object {
        fun fromId(raw: String?): FragmentPreset {
            return entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: BALANCED
        }
    }
}

data class XrayFragmentConfig(
    val enabled: Boolean = true,
    val preset: FragmentPreset = FragmentPreset.BALANCED,
    val localSocksPort: Int = 10808,
    val localHttpPort: Int = 10809,
    val packets: String = preset.packets,
    val lengthRange: String = preset.lengthRange,
    val intervalRange: String = preset.intervalRange,
    val udpNoiseEnabled: Boolean = preset.noiseEnabled,
    val noiseType: String = "rand",
    val noisePacketRange: String = preset.noisePacketRange,
    val noiseDelayRange: String = preset.noiseDelayRange,
    val logLevel: String = "warning"
)

object XrayFragmentPrefs {
    private const val PREFS_NAME = "ali_vpn_xray_fragment"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PRESET = "preset"
    private const val KEY_PACKETS = "packets"
    private const val KEY_LENGTH = "length"
    private const val KEY_INTERVAL = "interval"
    private const val KEY_NOISE_ENABLED = "noise_enabled"
    private const val KEY_NOISE_PACKET = "noise_packet"
    private const val KEY_NOISE_DELAY = "noise_delay"
    private const val KEY_SOCKS_PORT = "socks_port"
    private const val KEY_HTTP_PORT = "http_port"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(ctx: Context): XrayFragmentConfig {
        val p = sp(ctx)
        val preset = FragmentPreset.fromId(p.getString(KEY_PRESET, FragmentPreset.BALANCED.id))
        return XrayFragmentConfig(
            enabled = p.getBoolean(KEY_ENABLED, true),
            preset = preset,
            localSocksPort = p.getInt(KEY_SOCKS_PORT, 10808).coerceIn(1024, 65535),
            localHttpPort = p.getInt(KEY_HTTP_PORT, 10809).coerceIn(1024, 65535),
            packets = p.getString(KEY_PACKETS, preset.packets).orEmpty().ifBlank { preset.packets },
            lengthRange = p.getString(KEY_LENGTH, preset.lengthRange).orEmpty().ifBlank { preset.lengthRange },
            intervalRange = p.getString(KEY_INTERVAL, preset.intervalRange).orEmpty().ifBlank { preset.intervalRange },
            udpNoiseEnabled = p.getBoolean(KEY_NOISE_ENABLED, preset.noiseEnabled),
            noisePacketRange = p.getString(KEY_NOISE_PACKET, preset.noisePacketRange).orEmpty()
                .ifBlank { preset.noisePacketRange },
            noiseDelayRange = p.getString(KEY_NOISE_DELAY, preset.noiseDelayRange).orEmpty()
                .ifBlank { preset.noiseDelayRange }
        )
    }

    fun save(ctx: Context, cfg: XrayFragmentConfig) {
        sp(ctx).edit()
            .putBoolean(KEY_ENABLED, cfg.enabled)
            .putString(KEY_PRESET, cfg.preset.id)
            .putString(KEY_PACKETS, cfg.packets.trim())
            .putString(KEY_LENGTH, cfg.lengthRange.trim())
            .putString(KEY_INTERVAL, cfg.intervalRange.trim())
            .putBoolean(KEY_NOISE_ENABLED, cfg.udpNoiseEnabled)
            .putString(KEY_NOISE_PACKET, cfg.noisePacketRange.trim())
            .putString(KEY_NOISE_DELAY, cfg.noiseDelayRange.trim())
            .putInt(KEY_SOCKS_PORT, cfg.localSocksPort)
            .putInt(KEY_HTTP_PORT, cfg.localHttpPort)
            .apply()
    }

    fun applyPreset(ctx: Context, preset: FragmentPreset): XrayFragmentConfig {
        val current = load(ctx)
        val updated = current.copy(
            enabled = preset != FragmentPreset.OFF,
            preset = preset,
            packets = preset.packets,
            lengthRange = preset.lengthRange,
            intervalRange = preset.intervalRange,
            udpNoiseEnabled = preset.noiseEnabled,
            noisePacketRange = preset.noisePacketRange,
            noiseDelayRange = preset.noiseDelayRange
        )
        save(ctx, updated)
        return updated
    }
}

object XrayFragmentEngine {
    const val FRAGMENT_OUTBOUND_TAG = "fragment-out"

    @Volatile
    private var xrayProcess: Process? = null

    fun isRunning(): Boolean {
        val proc = xrayProcess ?: return false
        return try {
            proc.exitValue()
            false
        } catch (_: IllegalThreadStateException) {
            true
        }
    }

    fun findXrayBinary(context: Context): File? {
        val candidates = listOf(
            File(context.applicationInfo.nativeLibraryDir, "libxray.so"),
            File(context.filesDir, "xray/libxray.so"),
            File(context.filesDir, "xray/xray")
        )
        return candidates.firstOrNull { it.exists() && it.length() > 100_000L }
    }

    fun isBinaryAvailable(context: Context): Boolean = findXrayBinary(context) != null

    /**
     * ساخت بلوک خروجی freedom برای TLS Fragmentation و UDP Noise
     */
    fun buildFragmentFreedomOutbound(config: XrayFragmentConfig): JSONObject {
        val settings = JSONObject()

        if (config.enabled && config.preset != FragmentPreset.OFF) {
            settings.put(
                "fragment",
                JSONObject()
                    .put("packets", config.packets)
                    .put("length", config.lengthRange)
                    .put("interval", config.intervalRange)
            )
        }

        if (config.udpNoiseEnabled && config.preset != FragmentPreset.OFF) {
            val noiseObj = JSONObject()
                .put("type", config.noiseType.lowercase(Locale.US))
                .put("packet", config.noisePacketRange)
                .put("delay", config.noiseDelayRange)
            settings.put("noises", JSONArray().put(noiseObj))
        }

        return JSONObject()
            .put("tag", FRAGMENT_OUTBOUND_TAG)
            .put("protocol", "freedom")
            .put("settings", settings)
            .put(
                "streamSettings",
                JSONObject().put(
                    "sockopt",
                    JSONObject()
                        .put("tcpNoDelay", true)
                        .put("tcpKeepAliveIdle", 15)
                        .put("tcpKeepAliveInterval", 15)
                )
            )
    }

    /**
     * ساخت کانفیگ کامل Xray که می‌تواند کنار Mihomo روی پورت محلی مستقل اجرا شود.
     * - پورت‌های ورودی محلی: SOCKS5 و HTTP
     * - در صورت فعال بودن upstream، ترافیک را از طریق dialerProxy عبور می‌دهد.
     */
    fun buildXrayChainConfig(
        config: XrayFragmentConfig,
        upstreamProxyHost: String? = null,
        upstreamProxyPort: Int? = null
    ): JSONObject {
        val logObj = JSONObject().put("loglevel", config.logLevel)

        val inbounds = JSONArray()
            .put(
                JSONObject()
                    .put("tag", "socks-in")
                    .put("listen", "127.0.0.1")
                    .put("port", config.localSocksPort)
                    .put("protocol", "socks")
                    .put(
                        "settings",
                        JSONObject()
                            .put("auth", "noauth")
                            .put("udp", true)
                    )
                    .put(
                        "sniffing",
                        JSONObject()
                            .put("enabled", true)
                            .put("destOverride", JSONArray().put("http").put("tls").put("quic"))
                    )
            )
            .put(
                JSONObject()
                    .put("tag", "http-in")
                    .put("listen", "127.0.0.1")
                    .put("port", config.localHttpPort)
                    .put("protocol", "http")
            )

        val outbounds = JSONArray()
        val fragmentOut = buildFragmentFreedomOutbound(config)

        if (!upstreamProxyHost.isNullOrBlank() && upstreamProxyPort != null && upstreamProxyPort > 0) {
            val upstreamOut = JSONObject()
                .put("tag", "proxy-out")
                .put("protocol", "socks")
                .put(
                    "settings",
                    JSONObject().put(
                        "servers",
                        JSONArray().put(
                            JSONObject()
                                .put("address", upstreamProxyHost.trim())
                                .put("port", upstreamProxyPort)
                        )
                    )
                )
                .put(
                    "streamSettings",
                    JSONObject().put(
                        "sockopt",
                        JSONObject()
                            .put("dialerProxy", FRAGMENT_OUTBOUND_TAG)
                            .put("tcpNoDelay", true)
                    )
                )
            outbounds.put(upstreamOut)
            outbounds.put(fragmentOut)
        } else {
            outbounds.put(fragmentOut)
        }

        outbounds.put(JSONObject().put("tag", "block").put("protocol", "blackhole"))

        val routing = JSONObject()
            .put("domainStrategy", "IPIfNonMatch")
            .put("rules", JSONArray())

        return JSONObject()
            .put("log", logObj)
            .put("inbounds", inbounds)
            .put("outbounds", outbounds)
            .put("routing", routing)
    }

    fun writeConfigFile(context: Context, configJson: JSONObject): File {
        val dir = File(context.filesDir, "xray").apply { mkdirs() }
        val file = File(dir, "config.json")
        file.writeText(configJson.toString(2), Charsets.UTF_8)
        return file
    }

    /**
     * اجرای مستقل هسته Xray (نیازمند قرار دادن libxray.so در jniLibs/arm64-v8a/)
     */
    @Synchronized
    fun startProcess(
        context: Context,
        config: XrayFragmentConfig = XrayFragmentPrefs.load(context),
        upstreamProxyHost: String? = null,
        upstreamProxyPort: Int? = null
    ): Result<Int> = runCatching {
        stopProcess()
        val binary = findXrayBinary(context)
            ?: throw IllegalStateException("باینری libxray.so پیدا نشد.")

        if (!binary.canExecute()) {
            binary.setExecutable(true)
        }

        val jsonCfg = buildXrayChainConfig(
            config = config,
            upstreamProxyHost = upstreamProxyHost,
            upstreamProxyPort = upstreamProxyPort
        )
        val cfgFile = writeConfigFile(context, jsonCfg)

        val pb = ProcessBuilder(binary.absolutePath, "run", "-c", cfgFile.absolutePath)
            .directory(cfgFile.parentFile)
            .redirectErrorStream(true)

        val proc = pb.start()
        xrayProcess = proc
        VpnState.addLog("[XrayFragment] Started (${config.preset.id}) on 127.0.0.1:${config.localSocksPort}")

        Thread {
            try {
                proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { line ->
                        if (line.isNotBlank()) {
                            VpnState.addLog("[Xray] ${line.take(240)}")
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                VpnState.addLog("[XrayFragment] Process exited")
            }
        }.apply {
            isDaemon = true
            name = "xray-fragment-logger"
            start()
        }

        config.localSocksPort
    }

    @Synchronized
    fun stopProcess() {
        val proc = xrayProcess ?: return
        xrayProcess = null
        runCatching {
            proc.destroy()
        }
        VpnState.addLog("[XrayFragment] Stopped")
    }

    fun buildSummary(config: XrayFragmentConfig): String {
        if (!config.enabled || config.preset == FragmentPreset.OFF) {
            return "TLS Fragmentation خاموش است."
        }
        val noiseTxt = if (config.udpNoiseEnabled) {
            "روشن (${config.noisePacketRange}B / ${config.noiseDelayRange}ms)"
        } else {
            "خاموش"
        }
        return "پروفایل: ${config.preset.titleFa} | Fragment: ${config.packets} (${config.lengthRange}B / ${config.intervalRange}ms) | UDP Noise: $noiseTxt"
    }
}
