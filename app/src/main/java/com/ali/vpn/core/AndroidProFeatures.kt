package com.ali.vpn.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import com.ali.vpn.VpnCoreService
import com.ali.vpn.VpnState
import com.ali.vpn.ui.DnsProtocolMode
import com.ali.vpn.ui.IpStackMode
import com.ali.vpn.ui.VpnSettingsPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// ---------------------------------------------------------------------------
// 1. TrafficMonitor — Live Mihomo connection inspector & closer
// ---------------------------------------------------------------------------
data class ActiveConnectionUi(
    val id: String,
    val host: String,
    val port: String,
    val network: String,
    val rule: String,
    val chain: String,
    val downloadBytes: Long,
    val uploadBytes: Long
)

data class TrafficSnapshotResult(
    val ok: Boolean,
    val activeCount: Int = 0,
    val totalDownBytes: Long = 0L,
    val totalUpBytes: Long = 0L,
    val connections: List<ActiveConnectionUi> = emptyList(),
    val error: String = ""
)

object TrafficMonitor {
    suspend fun fetchSnapshot(): TrafficSnapshotResult = withContext(Dispatchers.IO) {
        val (code, body) = VpnState.mihomoApi("GET", "/connections", null, 3000)
        if (code !in 200..299 || !body.startsWith("{")) {
            return@withContext TrafficSnapshotResult(
                ok = false,
                error = body.take(120).ifBlank { "HTTP $code" }
            )
        }
        runCatching {
            val root = JSONObject(body)
            val arr = root.optJSONArray("connections") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length().coerceAtMost(80)) {
                    val c = arr.optJSONObject(i) ?: continue
                    val meta = c.optJSONObject("metadata")
                    val host = meta?.optString("host").orEmpty()
                        .ifBlank { meta?.optString("destinationIP").orEmpty() }
                        .ifBlank { "unknown" }
                    val chainsArr = c.optJSONArray("chains")
                    val chainStr = buildList {
                        if (chainsArr != null) {
                            for (j in 0 until chainsArr.length()) {
                                add(chainsArr.optString(j))
                            }
                        }
                    }.joinToString(" -> ")
                    add(
                        ActiveConnectionUi(
                            id = c.optString("id"),
                            host = host,
                            port = meta?.optString("destinationPort").orEmpty(),
                            network = meta?.optString("network", "tcp").orEmpty(),
                            rule = c.optString("rule"),
                            chain = chainStr,
                            downloadBytes = c.optLong("download", 0L),
                            uploadBytes = c.optLong("upload", 0L)
                        )
                    )
                }
            }
            TrafficSnapshotResult(
                ok = true,
                activeCount = arr.length(),
                totalDownBytes = root.optLong("downloadTotal", 0L),
                totalUpBytes = root.optLong("uploadTotal", 0L),
                connections = list
            )
        }.getOrElse { e ->
            TrafficSnapshotResult(ok = false, error = e.message ?: "Parse error")
        }
    }

    suspend fun closeConnection(id: String): Boolean = withContext(Dispatchers.IO) {
        val enc = URLEncoder.encode(id, "UTF-8")
        val (code, _) = VpnState.mihomoApi("DELETE", "/connections/$enc", null, 3000)
        code in 200..299
    }

    suspend fun closeAll(): Boolean = withContext(Dispatchers.IO) {
        val (code, _) = VpnState.mihomoApi("DELETE", "/connections", null, 3000)
        code in 200..299
    }
}

// ---------------------------------------------------------------------------
// 2. SpeedTestRunner — Real HTTP download throughput via local proxy
// ---------------------------------------------------------------------------
data class SpeedTestResult(
    val ok: Boolean,
    val mbps: Double = 0.0,
    val downloadedBytes: Long = 0L,
    val durationMs: Long = 0L,
    val error: String = ""
)

object SpeedTestRunner {
    suspend fun runDownloadTest(
        proxyPort: Int = VpnState.MIXED_PORT,
        targetUrl: String = "http://speed.cloudflare.com/__down?bytes=2000000",
        timeoutMs: Int = 15000
    ): SpeedTestResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        var conn: HttpURLConnection? = null
        var totalBytes = 0L
        try {
            val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort))
            conn = (URL(targetUrl).openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = "GET"
                setRequestProperty("User-Agent", "AliVPN-Android/1.0")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext SpeedTestResult(ok = false, error = "HTTP $code")
            }
            val buf = ByteArray(8192)
            conn.inputStream.use { inp ->
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    totalBytes += n
                }
            }
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            val mbps = (totalBytes * 8.0) / (elapsed / 1000.0) / 1_000_000.0
            SpeedTestResult(
                ok = true,
                mbps = String.format(Locale.US, "%.2f", mbps).toDouble(),
                downloadedBytes = totalBytes,
                durationMs = elapsed
            )
        } catch (e: Exception) {
            SpeedTestResult(
                ok = false,
                downloadedBytes = totalBytes,
                durationMs = System.currentTimeMillis() - start,
                error = (e.message ?: e.javaClass.simpleName).take(140)
            )
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }
}

// ---------------------------------------------------------------------------
// 3. SecurityVault — AES-256-GCM encrypted backup & security audit
// ---------------------------------------------------------------------------
data class SecurityAuditCheck(
    val level: String, // "ok" | "warn" | "info"
    val message: String
)

data class SecurityAuditResult(
    val score: Int,
    val checks: List<SecurityAuditCheck>
)

object SecurityVault {
    private const val FORMAT_TAG = "ali-vpn-vault-v1"
    private const val ITERATIONS = 10_000

    private fun deriveKey(password: String, salt: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        var hash = password.toByteArray(Charsets.UTF_8) + salt
        repeat(ITERATIONS) {
            digest.reset()
            digest.update(hash)
            digest.update(salt)
            hash = digest.digest()
        }
        return hash
    }

    fun encryptBackup(plainJson: String, password: String): String {
        require(password.length >= 4) { "رمز عبور باید حداقل ۴ کاراکتر باشد." }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val keyBytes = deriveKey(password, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val cipherBytes = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))

        return JSONObject().apply {
            put("format", FORMAT_TAG)
            put("alg", "aes-256-gcm")
            put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            put("data", Base64.encodeToString(cipherBytes, Base64.NO_WRAP))
            put("createdAt", System.currentTimeMillis())
        }.toString(2)
    }

    fun decryptBackup(vaultJson: String, password: String): String {
        val obj = JSONObject(vaultJson)
        require(obj.optString("format") == FORMAT_TAG) { "فرمت بکاپ رمزنگاری‌شده نامعتبر است." }
        val salt = Base64.decode(obj.getString("salt"), Base64.NO_WRAP)
        val iv = Base64.decode(obj.getString("iv"), Base64.NO_WRAP)
        val cipherBytes = Base64.decode(obj.getString("data"), Base64.NO_WRAP)
        val keyBytes = deriveKey(password, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val plainBytes = cipher.doFinal(cipherBytes)
        return String(plainBytes, Charsets.UTF_8)
    }

    fun runAudit(context: Context): SecurityAuditResult {
        val core = VpnSettingsPrefs.load(context)
        val checks = mutableListOf<SecurityAuditCheck>()
        var score = 100

        if (core.allowLan) {
            score -= 20
            checks.add(SecurityAuditCheck("warn", "Allow LAN فعال است؛ دستگاه‌های هم‌شبکه به پروکسی دسترسی دارند."))
        } else {
            checks.add(SecurityAuditCheck("ok", "پروکسی فقط روی 127.0.0.1 بسته است."))
        }

        if (core.dnsMode == DnsProtocolMode.SYSTEM) {
            score -= 20
            checks.add(SecurityAuditCheck("warn", "DNS روی حالت پیش‌فرض است؛ DoH یا DoT توصیه می‌شود."))
        } else {
            checks.add(SecurityAuditCheck("ok", "DNS رمزنگاری‌شده (${core.dnsMode.name}) فعال است."))
        }

        if (core.isIpv6Enabled) {
            score -= 10
            checks.add(SecurityAuditCheck("info", "IPv6 فعال است؛ از عدم نشت IPv6 مطمئن شوید."))
        } else {
            checks.add(SecurityAuditCheck("ok", "IPv6 برای جلوگیری از نشت غیرفعال است."))
        }

        if (!BatteryOptimizationHelper.isIgnoringOptimizations(context)) {
            score -= 10
            checks.add(SecurityAuditCheck("warn", "بهینه‌سازی باتری فعال است؛ ممکن است سرویس در پس‌زمینه بسته شود."))
        } else {
            checks.add(SecurityAuditCheck("ok", "برنامه از بهینه‌سازی باتری معاف است."))
        }

        if (AppPinLockManager.isEnabled(context)) {
            checks.add(SecurityAuditCheck("ok", "قفل PIN برنامه فعال است."))
        } else {
            score -= 5
            checks.add(SecurityAuditCheck("info", "قفل PIN برنامه خاموش است."))
        }

        return SecurityAuditResult(score.coerceIn(0, 100), checks)
    }
}

// ---------------------------------------------------------------------------
// 4. GeoDataUpdater — Update Country.mmdb, geoip.dat & geosite.dat
// ---------------------------------------------------------------------------
data class GeoUpdateResult(
    val fileName: String,
    val ok: Boolean,
    val sizeBytes: Long = 0L,
    val error: String = ""
)

object GeoDataUpdater {
    private val SOURCES = linkedMapOf(
        "Country.mmdb" to "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/country.mmdb",
        "geoip.dat" to "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/geoip.dat",
        "geosite.dat" to "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/geosite.dat"
    )

    suspend fun updateAll(context: Context): List<GeoUpdateResult> = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "mihomo").apply { mkdirs() }
        SOURCES.map { (name, url) ->
            downloadSingle(File(dir, name), name, url)
        }
    }

    private fun downloadSingle(dst: File, name: String, urlStr: String): GeoUpdateResult {
        var conn: HttpURLConnection? = null
        val tmp = File(dst.parentFile, "$name.tmp")
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15000
                readTimeout = 45000
                setRequestProperty("User-Agent", "AliVPN-Android/1.0")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return GeoUpdateResult(name, false, error = "HTTP $code")
            }
            conn.inputStream.use { inp ->
                tmp.outputStream().use { out -> inp.copyTo(out) }
            }
            if (tmp.length() < 100 * 1024L) {
                tmp.delete()
                return GeoUpdateResult(name, false, error = "فایل دریافتی ناقص است.")
            }
            if (dst.exists()) dst.delete()
            tmp.renameTo(dst)
            GeoUpdateResult(name, true, sizeBytes = dst.length())
        } catch (e: Exception) {
            tmp.delete()
            GeoUpdateResult(name, false, error = (e.message ?: "Error").take(100))
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }
}

// ---------------------------------------------------------------------------
// 5. LogAnalyzer — Classify Mihomo log errors with Persian hints
// ---------------------------------------------------------------------------
data class LogFinding(val category: String, val count: Int, val hintFa: String)

object LogAnalyzer {
    private val patterns = listOf(
        Triple("timeout", Regex("""timeout|i/o timeout|deadline exceeded""", RegexOption.IGNORE_CASE), "تایم‌اوت: سرور کند است یا روی اینترنت فعلی فیلتر شده."),
        Triple("dns", Regex("""dns|no such host|lookup .* failed""", RegexOption.IGNORE_CASE), "خطای DNS: دامنه یا سرور resolve نمی‌شود."),
        Triple("tls", Regex("""tls|x509|handshake|reality|certificate""", RegexOption.IGNORE_CASE), "خطای TLS/Reality: SNI، ساعت گوشی یا public-key را بررسی کنید."),
        Triple("port", Regex("""address already in use|bind:""", RegexOption.IGNORE_CASE), "پورت 7890 یا 9090 اشغال است."),
        Triple("auth", Regex("""authentication|unauthorized|invalid uuid|rejected""", RegexOption.IGNORE_CASE), "خطای احراز هویت: UUID یا رمز کانفیگ را چک کنید.")
    )

    fun analyze(logText: String): List<LogFinding> {
        val lines = logText.lineSequence().filter { it.isNotBlank() }.toList()
        return patterns.mapNotNull { (key, regex, hint) ->
            val count = lines.count { regex.containsMatchIn(it) }
            if (count > 0) LogFinding(key, count, hint) else null
        }.sortedByDescending { it.count }
    }
}

// ---------------------------------------------------------------------------
// 6. AutoDisconnectTimer — Sleep timer
// ---------------------------------------------------------------------------
object AutoDisconnectTimer {
    private var timerJob: Job? = null
    @Volatile
    var endsAtMs: Long = 0L
        private set

    fun start(context: Context, scope: CoroutineScope, minutes: Int) {
        cancel()
        val appCtx = context.applicationContext
        val ms = minutes.coerceAtLeast(1) * 60_000L
        endsAtMs = System.currentTimeMillis() + ms
        timerJob = scope.launch {
            delay(ms)
            endsAtMs = 0L
            VpnState.addLog("[SleepTimer] Auto-disconnect triggered")
            val stopIntent = Intent(appCtx, VpnCoreService::class.java).apply {
                action = VpnCoreService.ACTION_STOP
            }
            runCatching { appCtx.startService(stopIntent) }
        }
    }

    fun cancel() {
        timerJob?.cancel()
        timerJob = null
        endsAtMs = 0L
    }

    fun remainingSeconds(): Long {
        if (endsAtMs <= 0L) return 0L
        return ((endsAtMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
    }
}

// ---------------------------------------------------------------------------
// 7. ModePresets — One-tap core configuration presets
// ---------------------------------------------------------------------------
data class VpnPreset(
    val id: String,
    val titleFa: String,
    val ipStack: IpStackMode,
    val dnsMode: DnsProtocolMode,
    val primaryDns: String,
    val fallbackDns: String,
    val fakeIp: Boolean,
    val allowLan: Boolean
)

object ModePresets {
    val all = listOf(
        VpnPreset("gaming", "گیمینگ (پینگ پایین)", IpStackMode.IPV4_ONLY, DnsProtocolMode.DOH, "https://1.1.1.1/dns-query", "1.1.1.1", true, false),
        VpnPreset("streaming", "استریم و دانلود", IpStackMode.IPV4_ONLY, DnsProtocolMode.DOH, "https://dns.google/dns-query", "8.8.8.8", true, false),
        VpnPreset("privacy", "حریم خصوصی حداکثری", IpStackMode.IPV4_ONLY, DnsProtocolMode.DOT, "tls://dns.quad9.net:853", "9.9.9.9", false, false),
        VpnPreset("lan", "اشتراک‌گذاری LAN", IpStackMode.IPV4_ONLY, DnsProtocolMode.DOH, "https://1.1.1.1/dns-query", "1.1.1.1", true, true)
    )

    fun apply(context: Context, preset: VpnPreset) {
        val updated = VpnSettingsPrefs.load(context).copy(
            ipStackMode = preset.ipStack,
            dnsMode = preset.dnsMode,
            primaryDns = preset.primaryDns,
            fallbackDns = preset.fallbackDns,
            fakeIpEnabled = preset.fakeIp,
            allowLan = preset.allowLan
        )
        VpnSettingsPrefs.save(context, updated)
    }
}

// ---------------------------------------------------------------------------
// 8. LanShareInfo — Local IPv4 endpoints when Allow LAN is on
// ---------------------------------------------------------------------------
object LanShareInfo {
    fun getLocalEndpoints(port: Int = VpnState.MIXED_PORT): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList().asSequence() }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
            .filter { it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.") }
            .distinct()
            .map { "$it:$port" }
            .toList()
    }.getOrDefault(emptyList())
}

// ---------------------------------------------------------------------------
// 9. NodeFilterHelper — Hide info/ad/remaining nodes
// ---------------------------------------------------------------------------
object NodeFilterHelper {
    private val excludeKeywords = listOf(
        "expired", "expire", "traffic", "remain", "website", "channel",
        "منقضی", "حجم", "باقیمانده", "باقی‌مانده", "کانال", "سایت"
    )

    fun isInfoNode(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return excludeKeywords.any { lower.contains(it) }
    }
}

// ---------------------------------------------------------------------------
// 10. BatteryOptimizationHelper — Crucial for Xiaomi/HyperOS/MIUI
// ---------------------------------------------------------------------------
object BatteryOptimizationHelper {
    fun isIgnoringOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun requestIgnore(context: Context) {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(fallback) }
        }
    }
}

// ---------------------------------------------------------------------------
// 11. AppPinLockManager — Salted SHA-256 PIN lock
// ---------------------------------------------------------------------------
object AppPinLockManager {
    private const val PREFS_NAME = "ali_vpn_pin_lock"
    private const val KEY_HASH = "pin_hash"
    private const val KEY_SALT = "pin_salt"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = !prefs(context).getString(KEY_HASH, "").isNullOrBlank()

    fun setPin(context: Context, pin: String) {
        val clean = pin.trim()
        require(clean.length >= 4) { "PIN باید حداقل ۴ رقم باشد." }
        val salt = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        val hash = sha256(clean + saltB64)
        prefs(context).edit()
            .putString(KEY_SALT, saltB64)
            .putString(KEY_HASH, hash)
            .apply()
    }

    fun verify(context: Context, pin: String): Boolean {
        val sp = prefs(context)
        val savedHash = sp.getString(KEY_HASH, "").orEmpty()
        val salt = sp.getString(KEY_SALT, "").orEmpty()
        if (savedHash.isBlank()) return true
        return sha256(pin.trim() + salt) == savedHash
    }

    fun disable(context: Context) {
        prefs(context).edit().clear().apply()
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }
}
