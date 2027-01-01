package com.ali.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.ali.vpn.core.AetherPrefs
import com.ali.vpn.core.AetherUriParser
import com.ali.vpn.core.DisruptionPipeline
import com.ali.vpn.core.EgressWatchdog
import com.ali.vpn.core.RoutingRulesManager
import com.ali.vpn.ui.IpStackMode
import com.ali.vpn.ui.SplitTunnelMode
import com.ali.vpn.ui.VpnSettingsPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.util.Locale

class VpnCoreService : VpnService() {

    companion object {
        const val ACTION_START = "com.ali.vpn.ACTION_START"
        const val ACTION_STOP = "com.ali.vpn.ACTION_STOP"

        private const val CHANNEL_ID = "ali_vpn_foreground"
        private const val NOTIFICATION_ID = 7001
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var connectJob: Job? = null
    private var trafficJob: Job? = null

    @Volatile
    private var mihomoProcess: Process? = null

    @Volatile
    private var hevProcess: Process? = null

    @Volatile
    private var tunInterface: ParcelFileDescriptor? = null

    @Volatile
    private var currentProfileId: String = ""

    @Volatile
    private var currentProfileName: String = ""

    override fun onCreate() {
        super.onCreate()
        VpnState.attachContext(this)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpnInternal(stopSelfAfter = true)
                return START_NOT_STICKY
            }

            ACTION_START, null -> {
                val profileId = intent?.getStringExtra("profile_id")
                    ?.takeIf { it.isNotBlank() }
                    ?: prefs().getString("active_profile_id", "").orEmpty()
                val profileName = intent?.getStringExtra("profile_name")
                    ?.takeIf { it.isNotBlank() }
                    ?: "Ali VPN"

                if (profileId.isBlank()) {
                    VpnState.lastError = "پروفایل فعالی برای اتصال انتخاب نشده است."
                    VpnState.emitState()
                    stopSelf()
                    return START_NOT_STICKY
                }

                startForegroundSafe(buildNotification("در حال اتصال به $profileName..."))
                beginConnect(profileId, profileName)
                return START_STICKY
            }

            else -> return START_NOT_STICKY
        }
    }

    override fun onRevoke() {
        VpnState.addLog("[VpnCoreService] VPN permission revoked by system.")
        stopVpnInternal(stopSelfAfter = true)
        super.onRevoke()
    }

    override fun onDestroy() {
        stopVpnInternal(stopSelfAfter = false)
        serviceScope.cancel()
        super.onDestroy()
    }

    // -------------------------------------------------------------------------
    // شروع اتصال کامل (Sidecars + Mihomo + TUN + hev-socks5-tunnel + Watchdog)
    // -------------------------------------------------------------------------

    private fun beginConnect(profileId: String, profileName: String) {
        connectJob?.cancel()
        connectJob = serviceScope.launch {
            try {
                // پاک‌سازی نشست قبلی بدون بستن سرویس
                stopProcessesAndTunOnly()

                currentProfileId = profileId
                currentProfileName = profileName

                VpnState.isConnecting = true
                VpnState.isConnected = false
                VpnState.lastError = ""
                VpnState.activeProfileName = profileName
                VpnState.emitState()

                val rawFile = File(File(filesDir, "profiles"), "$profileId.yaml")
                if (!rawFile.exists()) {
                    throw IllegalStateException("فایل پروفایل ($profileId.yaml) پیدا نشد.")
                }

                val mihomoBin = findBinary("libmihomo.so", "mihomo/libmihomo.so", "mihomo/mihomo")
                    ?: throw IllegalStateException("باینری هسته Mihomo (libmihomo.so) پیدا نشد.")
                if (!mihomoBin.canExecute()) {
                    runCatching { mihomoBin.setExecutable(true) }
                }

                // ۱) اجرای هسته‌های کمکی در صورت فعال بودن (مثل Xray Fragment)
                DisruptionPipeline.startSidecarsIfNeeded(this@VpnCoreService)

                // ۲) ساخت فایل نهایی config.yaml با تمام بهینه‌سازی‌های ضد اختلال
                val mihomoDir = File(filesDir, "mihomo").apply { mkdirs() }
                val cfgFile = File(mihomoDir, "config.yaml")
                val finalYaml = buildFinalMihomoYaml(rawFile.readText(Charsets.UTF_8))
                cfgFile.writeText(finalYaml, Charsets.UTF_8)

                // ۳) اجرای هسته Mihomo
                startMihomoProcess(mihomoBin, mihomoDir, cfgFile)

                val coreReady = waitForMihomoController(timeoutMs = 10_000L)
                if (!coreReady) {
                    throw IllegalStateException("هسته Mihomo پاسخ نداد. لطفاً کانفیگ را بررسی کنید.")
                }

                // ۴) ایجاد تونل VPN و اجرای hev-socks5-tunnel (در حالت غير Proxy-Only)
                val proxyOnly = prefs().getBoolean("proxy_only", false)
                if (!proxyOnly) {
                    val coreSettings = VpnSettingsPrefs.load(this@VpnCoreService)
                    val mtu = DisruptionPipeline.recommendedMtu(this@VpnCoreService)
                    val ipv6Active = shouldEnableIpv6(coreSettings.ipStackMode)

                    val pfd = establishTun(mtu = mtu, ipv6Active = ipv6Active)
                        ?: throw IllegalStateException("ساخت اینترفیس TUN ناموفق بود.")
                    tunInterface = pfd

                    val hevDir = File(filesDir, "hev").apply { mkdirs() }
                    val hevCfg = File(hevDir, "hev-socks5-tunnel.yaml")
                    val hevLog = File(hevDir, "hev.log")
                    val hevCfgText = DisruptionPipeline.buildHevConfig(
                        context = this@VpnCoreService,
                        mixedPort = VpnState.MIXED_PORT,
                        ipv6Active = ipv6Active,
                        hevLogPath = hevLog.absolutePath
                    )
                    hevCfg.writeText(hevCfgText, Charsets.UTF_8)

                    val hevBin = findBinary(
                        "libhev-socks5-tunnel.so",
                        "hev/libhev-socks5-tunnel.so",
                        "hev/hev-socks5-tunnel"
                    )
                    if (hevBin != null) {
                        if (!hevBin.canExecute()) {
                            runCatching { hevBin.setExecutable(true) }
                        }
                        startHevProcess(hevBin, hevCfg, pfd.fd)
                    } else {
                        VpnState.addLog("[VpnCoreService] libhev-socks5-tunnel.so not found; TUN established without hev process.")
                    }
                }

                // ۵) اعلام وضعیت متصل
                VpnState.isConnecting = false
                VpnState.isConnected = true
                VpnState.connectedSinceMs = System.currentTimeMillis()
                VpnState.downSpeedBps = 0L
                VpnState.upSpeedBps = 0L
                VpnState.emitState()

                updateNotification("متصل · $profileName")
                VpnState.addLog("[VpnCoreService] Connected ($profileName) | ${DisruptionPipeline.buildShortStatus(this@VpnCoreService)}")

                // ۶) شروع پایش ترافیک و Watchdog بازیابی خودکار
                startTrafficPolling()
                EgressWatchdog.start(
                    context = this@VpnCoreService,
                    scope = serviceScope,
                    onHotReloadRequested = {
                        serviceScope.launch {
                            hotReloadActiveProfile()
                        }
                    }
                )
            } catch (e: Exception) {
                val msg = e.message?.take(200) ?: "خطا در راه‌اندازی VPN"
                VpnState.addLog("[VpnCoreService] Connect failed: $msg")
                VpnState.lastError = msg
                stopVpnInternal(stopSelfAfter = true)
            }
        }
    }

    // -------------------------------------------------------------------------
    // بارگذاری مجدد فوری هسته با تنظیمات جدید ضد اختلال (Hot Reload)
    // -------------------------------------------------------------------------

    private fun hotReloadActiveProfile() {
        val pid = currentProfileId.ifBlank { prefs().getString("active_profile_id", "").orEmpty() }
        if (pid.isBlank() || !VpnState.isConnected) return
        val rawFile = File(File(filesDir, "profiles"), "$pid.yaml")
        if (!rawFile.exists()) return

        runCatching {
            DisruptionPipeline.startSidecarsIfNeeded(this@VpnCoreService)
            val mihomoDir = File(filesDir, "mihomo").apply { mkdirs() }
            val cfgFile = File(mihomoDir, "config.yaml")
            val finalYaml = buildFinalMihomoYaml(rawFile.readText(Charsets.UTF_8))
            cfgFile.writeText(finalYaml, Charsets.UTF_8)

            val payload = JSONObject().put("path", cfgFile.absolutePath).toString()
            val (code, resp) = VpnState.mihomoApi("PUT", "/configs?force=true", payload, 5000)
            if (code in 200..299) {
                VpnState.addLog("[VpnCoreService] Hot reload succeeded: ${DisruptionPipeline.buildShortStatus(this@VpnCoreService)}")
                VpnState.emitState()
            } else {
                VpnState.addLog("[VpnCoreService] Hot reload failed ($code): ${resp.take(120)}")
            }
        }.onFailure { err ->
            VpnState.addLog("[VpnCoreService] Hot reload exception: ${err.message}")
        }
    }

    private fun buildFinalMihomoYaml(rawProfileYaml: String): String {
        val coreSettings = VpnSettingsPrefs.load(this)
        val basePatched = VpnState.buildPatchedConfig(
            rawProfileYaml,
            VpnState.controllerSecret,
            coreSettings.allowLan
        )
        val withSettings = VpnSettingsPrefs.patchMihomoConfig(basePatched, coreSettings)
        val withRules = RoutingRulesManager.injectIntoMihomoYaml(this, withSettings)
        return DisruptionPipeline.processMihomoConfig(this, withRules)
    }

    // -------------------------------------------------------------------------
    // مدیریت TUN، پروسه‌ها و پایش ترافیک
    // -------------------------------------------------------------------------

    private fun establishTun(mtu: Int, ipv6Active: Boolean): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession("Ali VPN")
            .setMtu(mtu.coerceIn(1280, 1500))
            .addAddress("172.19.0.1", 30)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("1.1.1.1")
            .addDnsServer("8.8.8.8")

        if (ipv6Active) {
            runCatching {
                builder.addAddress("fc00::1", 126)
                builder.addRoute("::", 0)
            }
        }

        // همیشه خود برنامه را از تونل مستثنی می‌کنیم تا لوپ ایجاد نشود
        runCatching { builder.addDisallowedApplication(packageName) }

        val coreSettings = VpnSettingsPrefs.load(this)
        if (coreSettings.splitTunnelMode == SplitTunnelMode.BYPASS_SELECTED) {
            val excluded = prefs().getStringSet("excluded_apps", emptySet()).orEmpty() +
                coreSettings.splitTunnelPackages
            excluded.forEach { pkg ->
                val clean = pkg.trim()
                if (clean.isNotEmpty() && clean != packageName) {
                    runCatching { builder.addDisallowedApplication(clean) }
                }
            }
        } else if (
            coreSettings.splitTunnelMode != SplitTunnelMode.BYPASS_SELECTED &&
            (
                coreSettings.splitTunnelMode.name.contains("PROXY", ignoreCase = true) ||
                    coreSettings.splitTunnelMode.name.contains("ONLY", ignoreCase = true) ||
                    coreSettings.splitTunnelMode.name.contains("INCLUDE", ignoreCase = true)
                ) &&
            coreSettings.splitTunnelPackages.isNotEmpty()
        ) {
            coreSettings.splitTunnelPackages.forEach { pkg ->
                val clean = pkg.trim()
                if (clean.isNotEmpty() && clean != packageName) {
                    runCatching { builder.addAllowedApplication(clean) }
                }
            }
        }

        return builder.establish()
    }

    private fun shouldEnableIpv6(ipStackMode: IpStackMode): Boolean {
        val aetherCfg = AetherPrefs.load(this)
        if (aetherCfg.enabled && aetherCfg.lastParsedUri.isNotBlank()) {
            val parsed = AetherUriParser.parse(aetherCfg.lastParsedUri)
            if (parsed?.ipVersion.equals("v4", ignoreCase = true)) return false
        }
        val modeName = ipStackMode.name.uppercase(Locale.US)
        return modeName.contains("IPV6") || modeName.contains("DUAL")
    }

    private fun startMihomoProcess(bin: File, workDir: File, cfgFile: File) {
        val pb = ProcessBuilder(bin.absolutePath, "-d", workDir.absolutePath, "-f", cfgFile.absolutePath)
            .directory(workDir)
            .redirectErrorStream(true)
        val proc = pb.start()
        mihomoProcess = proc
        streamLogs(proc, "Mihomo")
    }

    private fun startHevProcess(bin: File, cfgFile: File, tunFd: Int) {
        val pb = ProcessBuilder(bin.absolutePath, cfgFile.absolutePath)
            .directory(cfgFile.parentFile)
            .redirectErrorStream(true)
        pb.environment()["TUN_FD"] = tunFd.toString()
        val proc = pb.start()
        hevProcess = proc
        streamLogs(proc, "HevTun")
    }

    private fun streamLogs(proc: Process, tag: String) {
        Thread {
            try {
                proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { line ->
                        if (line.isNotBlank()) {
                            VpnState.addLog("[$tag] ${line.take(240)}")
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                VpnState.addLog("[$tag] Process exited")
            }
        }.apply {
            isDaemon = true
            name = "${tag.lowercase(Locale.US)}-logger"
            start()
        }
    }

    private suspend fun waitForMihomoController(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val (code, _) = VpnState.mihomoApi("GET", "/version", null, 1000)
            if (code in 200..299) return true
            delay(250L)
        }
        return false
    }

    private fun startTrafficPolling() {
        trafficJob?.cancel()
        trafficJob = serviceScope.launch {
            var lastDown = VpnState.downTotalBytes
            var lastUp = VpnState.upTotalBytes

            while (isActive && VpnState.isConnected) {
                val (code, body) = VpnState.mihomoApi("GET", "/connections", null, 1500)
                if (code in 200..299 && body.startsWith("{")) {
                    runCatching {
                        val obj = JSONObject(body)
                        val curDown = obj.optLong("downloadTotal", lastDown)
                        val curUp = obj.optLong("uploadTotal", lastUp)
                        VpnState.downSpeedBps = (curDown - lastDown).coerceAtLeast(0L)
                        VpnState.upSpeedBps = (curUp - lastUp).coerceAtLeast(0L)
                        VpnState.downTotalBytes = curDown
                        VpnState.upTotalBytes = curUp
                        lastDown = curDown
                        lastUp = curUp
                        VpnState.emitState()
                    }
                }
                delay(1000L)
            }
        }
    }

    // -------------------------------------------------------------------------
    // توقف ایمن و پاک‌سازی منابع
    // -------------------------------------------------------------------------

    private fun stopVpnInternal(stopSelfAfter: Boolean) {
        connectJob?.cancel()
        connectJob = null
        stopProcessesAndTunOnly()

        VpnState.isConnecting = false
        VpnState.isConnected = false
        VpnState.connectedSinceMs = 0L
        VpnState.downSpeedBps = 0L
        VpnState.upSpeedBps = 0L
        VpnState.emitState()

        if (stopSelfAfter) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
            }
            stopSelf()
        }
    }

    private fun stopProcessesAndTunOnly() {
        EgressWatchdog.stop()
        DisruptionPipeline.stopSidecars()

        trafficJob?.cancel()
        trafficJob = null

        hevProcess?.let { proc ->
            hevProcess = null
            runCatching { proc.destroy() }
        }
        mihomoProcess?.let { proc ->
            mihomoProcess = null
            runCatching { proc.destroy() }
        }
        tunInterface?.let { pfd ->
            tunInterface = null
            runCatching { pfd.close() }
        }
    }

    // -------------------------------------------------------------------------
    // نوتیفیکیشن Foreground و توابع کمکی
    // -------------------------------------------------------------------------

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Ali VPN Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "وضعیت اتصال فعال Ali VPN"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            1,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, VpnCoreService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("Ali VPN")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_media_pause, "قطع", stopPi)
            .build()
    }

    private fun startForegroundSafe(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun findBinary(nativeLibName: String, vararg filesDirCandidates: String): File? {
        val native = File(applicationInfo.nativeLibraryDir, nativeLibName)
        if (native.exists() && native.length() > 50_000L) return native
        for (rel in filesDirCandidates) {
            val f = File(filesDir, rel)
            if (f.exists() && f.length() > 50_000L) return f
        }
        return null
    }

    private fun prefs() = getSharedPreferences("vpn_prefs", Context.MODE_PRIVATE)
}
