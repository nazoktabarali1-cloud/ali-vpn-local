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
import androidx.core.app.ServiceCompat
import hev.htproxy.TProxyService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID

object VpnState {
    const val MIXED_PORT = 7890
    const val CONTROLLER_PORT = 9090

    @Volatile
    var isConnected: Boolean = false

    @Volatile
    var isConnecting: Boolean = false

    @Volatile
    var statusText: String = "قطع است"

    @Volatile
    var lastError: String = ""

    @Volatile
    var activeProfileName: String = ""

    @Volatile
    var controllerSecret: String = ""

    @Volatile
    var downSpeedBps: Long = 0L

    @Volatile
    var upSpeedBps: Long = 0L

    @Volatile
    var downTotalBytes: Long = 0L

    @Volatile
    var upTotalBytes: Long = 0L

    @Volatile
    var connectedSinceMs: Long = 0L

    @Volatile
    var uiListener: ((String, String) -> Unit)? = null

    private val logs = ArrayDeque<String>()

    fun addLog(line: String) {
        val clean = line.trim()
        if (clean.isEmpty()) return
        synchronized(logs) {
            if (logs.size >= 140) logs.removeFirst()
            logs.addLast(clean)
        }
    }

    fun getLogsText(): String = synchronized(logs) {
        logs.joinToString("\n")
    }

    fun clearLogs() = synchronized(logs) {
        logs.clear()
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("connected", isConnected)
        put("connecting", isConnecting)
        put("status_text", statusText)
        put("error", lastError)
        put("profile_name", activeProfileName)
        put("down_speed", downSpeedBps)
        put("up_speed", upSpeedBps)
        put("down_total", downTotalBytes)
        put("up_total", upTotalBytes)
        put("since_ms", connectedSinceMs)
    }

    fun emitState() {
        uiListener?.invoke("vpn_state", toJson().toString())
    }

    fun mihomoApi(method: String, path: String, body: String? = null, timeoutMs: Int = 5000): Pair<Int, String> {
        val url = URL("http://127.0.0.1:$CONTROLLER_PORT$path")
        var conn: HttpURLConnection? = null
        return try {
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                if (controllerSecret.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $controllerSecret")
                }
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..399) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            code to text
        } catch (e: Exception) {
            0 to (e.message ?: "API error")
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    fun buildPatchedConfig(rawYaml: String, secret: String): String {
        val skipKeys = setOf(
            "port", "socks-port", "redir-port", "tproxy-port", "mixed-port",
            "allow-lan", "bind-address", "external-controller", "external-controller-tls",
            "external-ui", "secret", "tun", "profile", "log-level", "ipv6"
        )
        val out = StringBuilder()
        out.append("mixed-port: ").append(MIXED_PORT).append('\n')
        out.append("allow-lan: false\n")
        out.append("bind-address: 127.0.0.1\n")
        out.append("ipv6: false\n")
        out.append("log-level: warning\n")
        out.append("external-controller: 127.0.0.1:").append(CONTROLLER_PORT).append('\n')
        out.append("secret: \"").append(secret).append("\"\n")
        out.append("profile:\n")
        out.append("  store-selected: true\n")
        out.append("  store-fake-ip: false\n")
        out.append("tun:\n")
        out.append("  enable: false\n\n")

        var skipping = false
        var hasDns = false

        rawYaml.lineSequence().forEach { line ->
            val isTopLevel = line.isNotEmpty() && !line[0].isWhitespace() && !line.trimStart().startsWith("#")
            if (isTopLevel) {
                val colonIdx = line.indexOf(':')
                if (colonIdx > 0) {
                    val key = line.substring(0, colonIdx).trim().lowercase(Locale.US)
                    skipping = key in skipKeys
                    if (key == "dns") hasDns = true
                } else {
                    skipping = false
                }
            }
            if (!skipping) {
                out.append(line).append('\n')
            }
        }

        if (!hasDns) {
            out.append("\ndns:\n")
            out.append("  enable: true\n")
            out.append("  ipv6: false\n")
            out.append("  default-nameserver:\n")
            out.append("    - 1.1.1.1\n")
            out.append("    - 8.8.8.8\n")
            out.append("  nameserver:\n")
            out.append("    - 1.1.1.1\n")
            out.append("    - 8.8.8.8\n")
        }

        return out.toString()
    }
}

class VpnCoreService : VpnService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var mihomoProcess: Process? = null
    private var tunInterface: ParcelFileDescriptor? = null
    private var statsJob: Job? = null
    private var startJob: Job? = null
    private val channelId = "ali_vpn_channel"
    private val notifId = 7101

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpnInternal(errorMsg = "")
                stopSelf()
            }
            ACTION_START -> {
                if (VpnState.isConnecting || VpnState.isConnected) {
                    stopVpnInternal(errorMsg = "")
                }
                val profileId = intent.getStringExtra("profile_id").orEmpty()
                val profileName = intent.getStringExtra("profile_name").orEmpty()
                beginConnect(profileId, profileName)
            }
        }
        return START_NOT_STICKY
    }

    private fun beginConnect(profileId: String, profileName: String) {
        VpnState.isConnecting = true
        VpnState.isConnected = false
        VpnState.lastError = ""
        VpnState.statusText = "در حال آماده‌سازی هسته Mihomo..."
        VpnState.activeProfileName = profileName
        VpnState.clearLogs()
        VpnState.emitState()

        startForegroundCompat(buildNotification("Ali VPN", "در حال اتصال..."))

        startJob = scope.launch {
            try {
                val rawFile = File(File(filesDir, "profiles"), "$profileId.yaml")
                if (!rawFile.exists()) {
                    throw IOException("فایل پروفایل انتخاب‌شده پیدا نشد؛ لینک ساب را دوباره بروزرسانی کن.")
                }

                val workDir = File(filesDir, "mihomo").apply { mkdirs() }
                copyAssetIfMissing("Country.mmdb", File(workDir, "Country.mmdb"))

                val secret = UUID.randomUUID().toString().replace("-", "").take(16)
                VpnState.controllerSecret = secret

                val patchedYaml = VpnState.buildPatchedConfig(rawFile.readText(Charsets.UTF_8), secret)
                val cfgFile = File(workDir, "config.yaml")
                cfgFile.writeText(patchedYaml, Charsets.UTF_8)

                val mihomoBin = File(applicationInfo.nativeLibraryDir, "libmihomo.so")
                if (!mihomoBin.exists()) {
                    throw IOException("باینری libmihomo.so در بسته نصب پیدا نشد.")
                }

                VpnState.addLog("[App] Starting mihomo from ${mihomoBin.absolutePath}")
                val pb = ProcessBuilder(
                    mihomoBin.absolutePath,
                    "-d", workDir.absolutePath,
                    "-f", cfgFile.absolutePath
                )
                pb.redirectErrorStream(true)
                val proc = pb.start()
                mihomoProcess = proc

                // خواندن زنده لاگ هسته Mihomo
                launch {
                    try {
                        BufferedReader(InputStreamReader(proc.inputStream)).use { br ->
                            var ln: String?
                            while (br.readLine().also { ln = it } != null) {
                                ln?.let { VpnState.addLog(it) }
                            }
                        }
                    } catch (_: Exception) {}
                }

                // انتظار تا بالا آمدن کنترلر محلی Mihomo
                VpnState.statusText = "در حال راه‌اندازی کنترلر محلی..."
                VpnState.emitState()

                var ready = false
                for (i in 0 until 40) {
                    if (!isActive) return@launch
                    val (code, _) = VpnState.mihomoApi("GET", "/version", null, 800)
                    if (code in 200..299) {
                        ready = true
                        break
                    }
                    try {
                        val exitVal = proc.exitValue()
                        throw IOException("هسته Mihomo متوقف شد (کد $exitVal). لاگ را در تنظیمات بررسی کن.")
                    } catch (_: IllegalThreadStateException) {
                        // هنوز در حال اجرا است
                    }
                    delay(250)
                }
                if (!ready) {
                    throw IOException("هسته Mihomo در زمان مقرر آماده نشد. لاگ تنظیمات را بررسی کن.")
                }

                VpnState.statusText = "در حال ساخت تونل VPN..."
                VpnState.emitState()

                val prefs = getSharedPreferences("vpn_prefs", Context.MODE_PRIVATE)
                val mtu = prefs.getInt("mtu", 8500).coerceIn(1280, 9000)
                val dns1 = prefs.getString("dns1", "1.1.1.1").orEmpty().ifBlank { "1.1.1.1" }
                val dns2 = prefs.getString("dns2", "8.8.8.8").orEmpty().ifBlank { "8.8.8.8" }
                val excluded = prefs.getStringSet("excluded_apps", emptySet()) ?: emptySet()

                val builder = Builder()
                    .setSession("Ali VPN")
                    .setMtu(mtu)
                    .addAddress("198.18.0.1", 30)
                    .addRoute("0.0.0.0", 0)
                    .addDnsServer(dns1)
                    .addDnsServer(dns2)

                try {
                    builder.addDisallowedApplication(packageName)
                } catch (_: Exception) {}

                excluded.forEach { pkg ->
                    if (pkg.isNotBlank() && pkg != packageName) {
                        try {
                            builder.addDisallowedApplication(pkg)
                        } catch (_: Exception) {}
                    }
                }

                val pfd = builder.establish()
                    ?: throw IOException("اجازه ایجاد اینترفیس تونل VPN توسط سیستم رد شد.")
                tunInterface = pfd

                val hevCfg = File(workDir, "hev-socks5-tunnel.yaml")
                hevCfg.writeText(
                    """
                    tunnel:
                      name: tun0
                      mtu: $mtu
                      multi-queue: false
                      ipv4: 198.18.0.1
                    socks5:
                      port: ${VpnState.MIXED_PORT}
                      address: 127.0.0.1
                      udp: 'udp'
                    misc:
                      task-stack-size: 81920
                      log-level: warn
                    """.trimIndent() + "\n",
                    Charsets.UTF_8
                )

                val cfgPath = hevCfg.absolutePath
                val tunFd = pfd.fd
                Thread {
                    try {
                        VpnState.addLog("[App] Starting hev-socks5-tunnel fd=$tunFd")
                        TProxyService.TProxyStartService(cfgPath, tunFd)
                    } catch (t: Throwable) {
                        VpnState.addLog("[Tunnel ERR] ${t.message}")
                    }
                }.start()

                delay(300)
                VpnState.isConnecting = false
                VpnState.isConnected = true
                VpnState.statusText = "متصل"
                VpnState.downSpeedBps = 0L
                VpnState.upSpeedBps = 0L
                VpnState.downTotalBytes = 0L
                VpnState.upTotalBytes = 0L
                VpnState.connectedSinceMs = System.currentTimeMillis()
                VpnState.emitState()

                updateNotification("Ali VPN • متصل", profileName.ifBlank { "تونل فعال است" })
                startStatsLoop(profileName)
            } catch (t: Throwable) {
                val msg = (t.message ?: t.javaClass.simpleName).take(260)
                VpnState.addLog("[ERR] $msg")
                stopVpnInternal(errorMsg = msg)
                stopSelf()
            }
        }
    }

    private fun startStatsLoop(profileName: String) {
        statsJob?.cancel()
        statsJob = scope.launch {
            var prevDown = 0L
            var prevUp = 0L
            var prevTime = System.currentTimeMillis()
            while (isActive && VpnState.isConnected) {
                val (code, body) = VpnState.mihomoApi("GET", "/connections", null, 2000)
                if (code in 200..299 && body.startsWith("{")) {
                    try {
                        val obj = JSONObject(body)
                        val curDown = obj.optLong("downloadTotal", prevDown)
                        val curUp = obj.optLong("uploadTotal", prevUp)
                        val now = System.currentTimeMillis()
                        val dtSec = ((now - prevTime).coerceAtLeast(100L)) / 1000.0
                        if (prevDown > 0 || prevUp > 0) {
                            VpnState.downSpeedBps = ((curDown - prevDown).coerceAtLeast(0L) / dtSec).toLong()
                            VpnState.upSpeedBps = ((curUp - prevUp).coerceAtLeast(0L) / dtSec).toLong()
                        }
                        VpnState.downTotalBytes = curDown
                        VpnState.upTotalBytes = curUp
                        prevDown = curDown
                        prevUp = curUp
                        prevTime = now
                        VpnState.emitState()

                        val notifText = "↓ ${formatBytes(VpnState.downSpeedBps)}/s  •  ↑ ${formatBytes(VpnState.upSpeedBps)}/s"
                        updateNotification("Ali VPN • ${profileName.ifBlank { "متصل" }}", notifText)
                    } catch (_: Exception) {}
                }
                delay(1200)
            }
        }
    }

    private fun stopVpnInternal(errorMsg: String) {
        statsJob?.cancel()
        statsJob = null
        startJob?.cancel()
        startJob = null

        try { TProxyService.TProxyStopService() } catch (_: Throwable) {}
        try { tunInterface?.close() } catch (_: Exception) {}
        tunInterface = null

        try { mihomoProcess?.destroy() } catch (_: Exception) {}
        mihomoProcess = null

        VpnState.isConnected = false
        VpnState.isConnecting = false
        VpnState.downSpeedBps = 0L
        VpnState.upSpeedBps = 0L
        VpnState.connectedSinceMs = 0L
        VpnState.lastError = errorMsg
        VpnState.statusText = if (errorMsg.isBlank()) "قطع است" else "خطا در اتصال"
        VpnState.emitState()

        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onRevoke() {
        stopVpnInternal("دسترسی VPN لغو شد.")
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopVpnInternal("")
        scope.cancel()
        super.onDestroy()
    }

    private fun copyAssetIfMissing(assetName: String, dst: File) {
        if (dst.exists() && dst.length() > 1000) return
        try {
            assets.open(assetName).use { inp ->
                dst.outputStream().use { out -> inp.copyTo(out) }
            }
        } catch (_: Exception) {
            // فایل اختیاری است
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(channelId, "وضعیت اتصال Ali VPN", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE)
        val stopIntent = Intent(this, VpnCoreService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE)

        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "قطع اتصال", stopPi)
            .build()
    }

    private fun startForegroundCompat(notif: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(this, notifId, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(notifId, notif)
        }
    }

    private fun updateNotification(title: String, text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(notifId, buildNotification(title, text))
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        var v = bytes.toDouble()
        var idx = 0
        while (v >= 1024 && idx < units.lastIndex) {
            v /= 1024.0
            idx++
        }
        return if (idx >= 2) String.format(Locale.US, "%.1f %s", v, units[idx])
        else String.format(Locale.US, "%.0f %s", v, units[idx])
    }

    companion object {
        const val ACTION_START = "com.ali.vpn.START"
        const val ACTION_STOP = "com.ali.vpn.STOP"
    }
}
