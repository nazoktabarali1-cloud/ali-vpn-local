package com.ali.vpn

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.ali.vpn.core.AdvancedVpnPrefs
import com.ali.vpn.core.ConnectionStatsTracker
import com.ali.vpn.core.DataQuotaGuard
import com.ali.vpn.core.QuotaStatus
import com.ali.vpn.core.RoutingRulesManager
import com.ali.vpn.core.SmartFailoverHelper
import com.ali.vpn.core.VpnConnectionWatchdog
import com.ali.vpn.ui.VpnSettingsPrefs
import com.ali.vpn.widget.AliVpnWidgetProvider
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.PrintWriter
import java.io.StringWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object CrashLog {
    const val BUILD_TAG = "v1.4.0-full"
    private val lock = Any()

    @Volatile
    private var installed = false
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private fun crashFile(ctx: Context) = File(ctx.filesDir, "last_crash.txt")
    private fun runLogFile(ctx: Context) = File(ctx.filesDir, "last_run.log")
    private fun hevLogFile(ctx: Context) = File(File(ctx.filesDir, "mihomo"), "hev.log")

    fun installHandler(ctx: Context) {
        if (installed) return
        val appCtx = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val report = "=== CRASH @ $ts (thread=${thread.name}) ===\n$sw\n"
                synchronized(lock) {
                    crashFile(appCtx).writeText(report, Charsets.UTF_8)
                }
            } catch (_: Throwable) {}
            prev?.uncaughtException(thread, throwable)
        }
        installed = true
    }

    fun clearRunLog(ctx: Context) {
        synchronized(lock) {
            try {
                runLogFile(ctx).writeText("", Charsets.UTF_8)
                val hev = hevLogFile(ctx)
                if (hev.exists()) hev.writeText("", Charsets.UTF_8)
            } catch (_: Exception) {}
        }
    }

    fun appendRunLog(ctx: Context, line: String) {
        val ts = synchronized(timeFmt) { timeFmt.format(Date()) }
        synchronized(lock) {
            try {
                val f = runLogFile(ctx)
                if (f.exists() && f.length() > 64 * 1024) {
                    val tail = f.readText(Charsets.UTF_8).takeLast(24 * 1024)
                    f.writeText(tail, Charsets.UTF_8)
                }
                f.appendText("[$ts] $line\n", Charsets.UTF_8)
            } catch (_: Exception) {}
        }
    }

    fun hasCrash(ctx: Context): Boolean = synchronized(lock) {
        val f = crashFile(ctx)
        f.exists() && f.length() > 0
    }

    private fun getAppVersion(ctx: Context): String {
        return try {
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            }
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pi.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pi.versionCode.toLong()
            }
            "${pi.versionName ?: "?"} ($code)"
        } catch (_: Exception) {
            "?"
        }
    }

    private fun buildInfo(ctx: Context): String {
        return "build=$BUILD_TAG app=${getAppVersion(ctx)} android=${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) device=${Build.MANUFACTURER} ${Build.MODEL}"
    }

    private fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_CRASH -> "CRASH_JAVA"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INIT_FAILURE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        else -> "CODE_$reason"
    }

    private fun signalName(status: Int): String = when (status) {
        4 -> "SIGILL"
        6 -> "SIGABRT"
        7 -> "SIGBUS"
        8 -> "SIGFPE"
        9 -> "SIGKILL"
        11 -> "SIGSEGV"
        13 -> "SIGPIPE"
        15 -> "SIGTERM"
        31 -> "SIGSYS"
        else -> status.toString()
    }

    private fun extractTracePreview(info: ApplicationExitInfo): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ""
        return try {
            val stream = info.traceInputStream ?: return ""
            val raw = stream.use { inp ->
                val buf = ByteArray(8192)
                val out = ByteArrayOutputStream()
                var total = 0
                while (total < 64 * 1024) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                out.toByteArray()
            }
            if (raw.isEmpty()) return ""
            val printableCount = raw.count {
                val c = it.toInt() and 0xFF
                c in 32..126 || c == 9 || c == 10 || c == 13
            }
            if (printableCount.toDouble() / raw.size > 0.85) {
                String(raw, Charsets.UTF_8).lines().take(32).joinToString("\n").take(1800)
            } else {
                val hits = mutableListOf<String>()
                val sb = StringBuilder()
                fun flushToken() {
                    if (sb.length >= 6) {
                        val s = sb.toString()
                        if (s.contains("libhev") || s.contains("mihomo") || s.contains("com.ali.vpn") ||
                            s.contains("SIG") || s.contains("TProxy") || s.contains("hev_") ||
                            s.contains("lwip") || s.contains("fault") || s.contains("abort") ||
                            s.contains("fdsan") || s.contains("libc") || s.contains("libart")
                        ) {
                            hits.add(s)
                        }
                    }
                    sb.setLength(0)
                }
                for (b in raw) {
                    val c = b.toInt() and 0xFF
                    if (c in 32..126) sb.append(c.toChar()) else flushToken()
                }
                flushToken()
                hits.distinct().take(30).joinToString("\n")
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun readExitReasons(ctx: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return "(unsupported on API ${Build.VERSION.SDK_INT})"
        }
        return try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return "(ActivityManager unavailable)"
            val list = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 5)
            if (list.isEmpty()) {
                return "(no exit records returned for ${ctx.packageName})"
            }
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            var tracePrinted = false
            buildString {
                list.forEachIndexed { idx, info ->
                    val ts = fmt.format(Date(info.timestamp))
                    val rName = reasonName(info.reason)
                    val extra = if (info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                        info.reason == ApplicationExitInfo.REASON_SIGNALED
                    ) {
                        " sig=${signalName(info.status)}"
                    } else {
                        " status=${info.status}"
                    }
                    append("#${idx + 1} [$ts] ${info.processName} reason=$rName$extra pss=${info.pss}KB rss=${info.rss}KB\n")
                    val desc = info.description?.trim().orEmpty()
                    if (desc.isNotBlank()) append("  desc: ").append(desc).append('\n')
                    if (!tracePrinted && (info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                            info.reason == ApplicationExitInfo.REASON_SIGNALED ||
                            info.reason == ApplicationExitInfo.REASON_ANR)
                    ) {
                        tracePrinted = true
                        val trace = extractTracePreview(info)
                        if (trace.isNotBlank()) {
                            append("  trace:\n").append(trace.prependIndent("    ")).append('\n')
                        } else {
                            append("  trace: (empty)\n")
                        }
                    }
                }
            }.trim()
        } catch (t: Throwable) {
            "exitReasons error: ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    fun readReport(ctx: Context): String = synchronized(lock) {
        val sb = StringBuilder()
        sb.append("=== BUILD INFO ===\n").append(buildInfo(ctx)).append("\n\n")
        val cf = crashFile(ctx)
        if (cf.exists() && cf.length() > 0) {
            sb.append(cf.readText(Charsets.UTF_8).trim()).append("\n\n")
        }
        sb.append("=== EXIT REASONS ===\n").append(readExitReasons(ctx)).append("\n\n")
        val rf = runLogFile(ctx)
        if (rf.exists() && rf.length() > 0) {
            sb.append("=== RUN LOG ===\n").append(rf.readText(Charsets.UTF_8).trim()).append("\n\n")
        }
        val hf = hevLogFile(ctx)
        sb.append("=== HEV TUNNEL LOG ===\n")
        if (hf.exists() && hf.length() > 0) {
            sb.append(hf.readLines(Charsets.UTF_8).takeLast(40).joinToString("\n"))
        } else {
            sb.append("(hev.log missing or empty)")
        }
        sb.toString().trim()
    }

    fun clearReport(ctx: Context) = synchronized(lock) {
        try { crashFile(ctx).delete() } catch (_: Exception) {}
        try { runLogFile(ctx).delete() } catch (_: Exception) {}
        try { hevLogFile(ctx).delete() } catch (_: Exception) {}
    }
}

object VpnState {
    const val MIXED_PORT = 7890
    const val CONTROLLER_PORT = 9090

    @Volatile
    private var appCtx: Context? = null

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

    fun attachContext(ctx: Context) {
        appCtx = ctx.applicationContext
    }

    fun addLog(line: String) {
        val clean = line.trim()
        if (clean.isEmpty()) return
        synchronized(logs) {
            if (logs.size >= 160) logs.removeFirst()
            logs.addLast(clean)
        }
        appCtx?.let { CrashLog.appendRunLog(it, clean) }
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

    fun buildPatchedConfig(
        rawYaml: String,
        secret: String,
        allowLan: Boolean = false
    ): String {
        val bindAddress = if (allowLan) "0.0.0.0" else "127.0.0.1"
        val skipKeys = setOf(
            "port", "socks-port", "redir-port", "tproxy-port", "mixed-port",
            "allow-lan", "bind-address", "external-controller", "external-controller-tls",
            "external-ui", "secret", "tun", "profile", "log-level", "ipv6"
        )
        val out = StringBuilder()
        out.append("mixed-port: ").append(MIXED_PORT).append('\n')
        out.append("allow-lan: ").append(allowLan).append('\n')
        out.append("bind-address: ").append(bindAddress).append('\n')
        out.append("ipv6: false\n")
        out.append("log-level: info\n")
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
    private var tunThread: Thread? = null
    private var statsJob: Job? = null
    private var startJob: Job? = null

    @Volatile
    private var tproxyStarted = false
    private val channelId = "ali_vpn_channel"
    private val notifId = 7101

    override fun onCreate() {
        super.onCreate()
        CrashLog.installHandler(this)
        VpnState.attachContext(this)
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
        VpnState.attachContext(this)
        CrashLog.clearRunLog(this)
        VpnState.isConnecting = true
        VpnState.isConnected = false
        VpnState.lastError = ""
        VpnState.statusText = "در حال آماده‌سازی هسته Mihomo..."
        VpnState.activeProfileName = profileName
        VpnState.clearLogs()
        VpnState.addLog("[Step 1] build=${CrashLog.BUILD_TAG} beginConnect profile=$profileId")
        VpnState.emitState()
        AliVpnWidgetProvider.refreshAllWidgets(this)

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

                val coreSettings = VpnSettingsPrefs.load(this@VpnCoreService)
                val basePatched = VpnState.buildPatchedConfig(
                    rawYaml = rawFile.readText(Charsets.UTF_8),
                    secret = secret,
                    allowLan = coreSettings.allowLan
                )
                val withSettings = VpnSettingsPrefs.patchMihomoConfig(basePatched, coreSettings)
                val finalYaml = RoutingRulesManager.injectIntoMihomoYaml(this@VpnCoreService, withSettings)

                val cfgFile = File(workDir, "config.yaml")
                cfgFile.writeText(finalYaml, Charsets.UTF_8)

                val mihomoBin = File(applicationInfo.nativeLibraryDir, "libmihomo.so")
                VpnState.addLog("[Step 2] mihomoBin exists=${mihomoBin.exists()} size=${mihomoBin.length()}")
                if (!mihomoBin.exists()) {
                    throw IOException("باینری libmihomo.so در بسته نصب پیدا نشد.")
                }

                val pb = ProcessBuilder(
                    mihomoBin.absolutePath,
                    "-d", workDir.absolutePath,
                    "-f", cfgFile.absolutePath
                )
                pb.redirectErrorStream(true)
                val proc = pb.start()
                mihomoProcess = proc

                launch {
                    try {
                        BufferedReader(InputStreamReader(proc.inputStream)).use { br ->
                            var ln: String?
                            while (br.readLine().also { ln = it } != null) {
                                ln?.let { VpnState.addLog("[Mihomo] $it") }
                            }
                        }
                    } catch (_: Exception) {}
                }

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
                    }
                    delay(250)
                }
                if (!ready) {
                    throw IOException("هسته Mihomo در زمان مقرر آماده نشد. لاگ تنظیمات را بررسی کن.")
                }
                VpnState.addLog("[Step 3] Mihomo API ready")

                val prefs = getSharedPreferences("vpn_prefs", Context.MODE_PRIVATE)
                val proxyOnly = prefs.getBoolean("proxy_only", false)
                if (proxyOnly) {
                    VpnState.addLog("[Step 4] proxy_only=true -> skipping TUN & hev-socks5-tunnel")
                    VpnState.isConnecting = false
                    VpnState.isConnected = true
                    VpnState.statusText = "متصل (تست بدون TUN)"
                    VpnState.downSpeedBps = 0L
                    VpnState.upSpeedBps = 0L
                    VpnState.downTotalBytes = 0L
                    VpnState.upTotalBytes = 0L
                    VpnState.connectedSinceMs = System.currentTimeMillis()
                    VpnState.emitState()
                    AliVpnWidgetProvider.refreshAllWidgets(this@VpnCoreService)
                    updateNotification("Ali VPN • تست بدون TUN", profileName.ifBlank { "فقط هسته Mihomo فعال است" })
                    startStatsLoop(profileName)
                    startWatchdog()
                    return@launch
                }

                VpnState.statusText = "در حال ساخت تونل VPN..."
                VpnState.emitState()

                val mtu = prefs.getInt("mtu", 1500).coerceIn(1280, 9000)

                val builder = Builder()
                    .setSession("Ali VPN")
                    .setMtu(mtu)
                    .addAddress("172.19.0.1", 30)
                    .addRoute("0.0.0.0", 0)

                VpnSettingsPrefs.applyBuilderDns(this@VpnCoreService, builder, coreSettings)
                val ipv6Active = VpnSettingsPrefs.applyIpv6RoutesIfEnabled(this@VpnCoreService, builder)
                VpnSettingsPrefs.applySplitTunneling(this@VpnCoreService, builder, coreSettings)

                VpnState.addLog("[Step 4] Calling builder.establish() mtu=$mtu ipv6=$ipv6Active split=${coreSettings.splitTunnelMode}")
                val pfd = builder.establish()
                    ?: throw IOException("اجازه ایجاد اینترفیس تونل VPN توسط سیستم رد شد.")
                tunInterface = pfd
                val tunFd = pfd.fd
                VpnState.addLog("[Step 5] TUN established fd=$tunFd")

                val hevBin = File(applicationInfo.nativeLibraryDir, "libhev-socks5-tunnel.so")
                VpnState.addLog("[Step 6a] hevBin exists=${hevBin.exists()} size=${hevBin.length()}")
                if (!hevBin.exists()) {
                    throw IOException("کتابخانه libhev-socks5-tunnel.so در بسته نصب پیدا نشد.")
                }

                val hevLog = File(workDir, "hev.log")
                val hevCfg = File(workDir, "hev-socks5-tunnel.yaml")
                val ipv6Line = if (ipv6Active) "\n                      ipv6: fc00::1" else ""
                hevCfg.writeText(
                    """
                    tunnel:
                      name: tun0
                      mtu: $mtu
                      multi-queue: false
                      ipv4: 172.19.0.1$ipv6Line
                    socks5:
                      port: ${VpnState.MIXED_PORT}
                      address: 127.0.0.1
                      udp: udp
                    misc:
                      task-stack-size: 131072
                      connect-timeout: 5000
                      read-write-timeout: 60000
                      log-file: ${hevLog.absolutePath}
                      log-level: debug
                    """.trimIndent() + "\n",
                    Charsets.UTF_8
                )

                val cfgPath = hevCfg.absolutePath
                tproxyStarted = true
                val t = Thread({
                    try {
                        VpnState.addLog("[Step 6b] Calling TProxyStartService(fd=$tunFd)")
                        TProxyService.TProxyStartService(cfgPath, tunFd)
                        VpnState.addLog("[Step 6c] TProxyStartService returned")
                    } catch (e: Throwable) {
                        tproxyStarted = false
                        VpnState.addLog("[Tunnel ERR] ${e.javaClass.simpleName}: ${e.message}")
                        stopVpnInternal(errorMsg = "خطای تونل: ${e.message ?: e.javaClass.simpleName}")
                    }
                }, "hev-tunnel-thread")
                tunThread = t
                t.start()

                delay(350)
                if (!isActive) return@launch
                VpnState.isConnecting = false
                VpnState.isConnected = true
                VpnState.statusText = "متصل"
                VpnState.downSpeedBps = 0L
                VpnState.upSpeedBps = 0L
                VpnState.downTotalBytes = 0L
                VpnState.upTotalBytes = 0L
                VpnState.connectedSinceMs = System.currentTimeMillis()
                VpnState.addLog("[Step 7] Connected successfully")
                VpnState.addLog("[Step 7b] hevLog exists=${hevLog.exists()} size=${hevLog.length()}")
                VpnState.emitState()
                AliVpnWidgetProvider.refreshAllWidgets(this@VpnCoreService)

                updateNotification("Ali VPN • متصل", profileName.ifBlank { "تونل فعال است" })
                startStatsLoop(profileName)
                startWatchdog()
            } catch (t: Throwable) {
                val msg = (t.message ?: t.javaClass.simpleName).take(260)
                VpnState.addLog("[ERR] ${t.javaClass.simpleName}: $msg")
                stopVpnInternal(errorMsg = msg)
                stopSelf()
            }
        }
    }

    private fun startWatchdog() {
        VpnConnectionWatchdog.start(scope) {
            val adv = AdvancedVpnPrefs.load(this@VpnCoreService)
            if (adv.smartFailoverEnabled && SmartFailoverHelper.trySwitchToNextHealthyServer()) {
                return@start
            }
            VpnState.addLog("[Watchdog] Core unresponsive -> stopping VPN cleanly")
            stopVpnInternal(errorMsg = "اتصال به هسته Mihomo قطع شد.")
            stopSelf()
        }
    }

    private fun startStatsLoop(profileName: String) {
        statsJob?.cancel()
        statsJob = scope.launch {
            var prevDown = 0L
            var prevUp = 0L
            var prevTime = System.currentTimeMillis()
            var quotaWarned = false

            while (isActive && VpnState.isConnected) {
                val (code, body) = VpnState.mihomoApi("GET", "/connections", null, 2000)
                if (code in 200..299 && body.startsWith("{")) {
                    try {
                        val obj = JSONObject(body)
                        val curDown = obj.optLong("downloadTotal", prevDown)
                        val curUp = obj.optLong("uploadTotal", prevUp)
                        val now = System.currentTimeMillis()
                        val dtSec = ((now - prevTime).coerceAtLeast(100L)) / 1000.0
                        val deltaDown = (curDown - prevDown).coerceAtLeast(0L)
                        val deltaUp = (curUp - prevUp).coerceAtLeast(0L)

                        if (prevDown > 0 || prevUp > 0) {
                            VpnState.downSpeedBps = (deltaDown / dtSec).toLong()
                            VpnState.upSpeedBps = (deltaUp / dtSec).toLong()
                            ConnectionStatsTracker.addSessionDelta(
                                this@VpnCoreService,
                                deltaDown = deltaDown,
                                deltaUp = deltaUp
                            )
                        }

                        VpnState.downTotalBytes = curDown
                        VpnState.upTotalBytes = curUp
                        prevDown = curDown
                        prevUp = curUp
                        prevTime = now
                        VpnState.emitState()

                        val quotaCfg = DataQuotaGuard.load(this@VpnCoreService)
                        if (quotaCfg.enabled) {
                            val quota = DataQuotaGuard.evaluateToday(this@VpnCoreService)
                            if (quota.status == QuotaStatus.EXCEEDED && quotaCfg.autoDisconnectOnLimit) {
                                VpnState.addLog("[Quota] Daily limit exceeded (${quota.percent}%) -> disconnecting")
                                stopVpnInternal(errorMsg = "سقف مصرف روزانه تکمیل شد.")
                                stopSelf()
                                return@launch
                            } else if (quota.status == QuotaStatus.WARNING_95 && !quotaWarned) {
                                quotaWarned = true
                                VpnState.addLog("[Quota] Warning: ${quota.percent}% of daily limit used")
                            }
                        }

                        val notifText = "↓ ${formatBytes(VpnState.downSpeedBps)}/s  •  ↑ ${formatBytes(VpnState.upSpeedBps)}/s"
                        updateNotification("Ali VPN • ${profileName.ifBlank { "متصل" }}", notifText)
                    } catch (_: Exception) {}
                }
                delay(1200)
            }
        }
    }

    private fun stopVpnInternal(errorMsg: String) {
        VpnConnectionWatchdog.stop()
        statsJob?.cancel()
        statsJob = null
        startJob?.cancel()
        startJob = null

        val t = tunThread
        tunThread = null
        if (tproxyStarted) {
            tproxyStarted = false
            try { TProxyService.TProxyStopService() } catch (_: Throwable) {}
            if (t != null && t !== Thread.currentThread()) {
                try { t.join(1000) } catch (_: InterruptedException) {}
            }
        }

        val pfd = tunInterface
        tunInterface = null
        try { pfd?.close() } catch (_: Exception) {}

        val proc = mihomoProcess
        mihomoProcess = null
        try { proc?.destroy() } catch (_: Exception) {}

        VpnState.isConnected = false
        VpnState.isConnecting = false
        VpnState.downSpeedBps = 0L
        VpnState.upSpeedBps = 0L
        VpnState.connectedSinceMs = 0L
        VpnState.lastError = errorMsg
        VpnState.statusText = if (errorMsg.isBlank()) "قطع است" else "خطا در اتصال"
        VpnState.emitState()
        AliVpnWidgetProvider.refreshAllWidgets(this)

        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
    }

    override fun onRevoke() {
        VpnState.addLog("[App] onRevoke called")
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
        } catch (_: Exception) {}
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
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(notifId, buildNotification(title, text))
        } catch (_: Exception) {}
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
