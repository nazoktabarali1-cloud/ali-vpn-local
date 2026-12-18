package com.ali.vpn

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pendingProfileId: String? = null
    private var pendingProfileName: String? = null

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val pid = pendingProfileId
            val pname = pendingProfileName.orEmpty()
            if (!pid.isNullOrBlank()) launchVpnService(pid, pname)
        } else {
            sendToWeb("toast", JSONObject().put("msg", "اجازه اتصال VPN داده نشد").toString())
        }
        pendingProfileId = null
        pendingProfileName = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.installHandler(this)
        VpnState.attachContext(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }

        webView = WebView(this)
        setContentView(webView)

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
        }

        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(VpnBridge(), "Android")

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                VpnState.emitState()
            }
        }

        VpnState.uiListener = { event, json -> sendToWeb(event, json) }
        webView.loadUrl("file:///android_asset/index.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })
    }

    private fun launchVpnService(profileId: String, profileName: String) {
        val intent = Intent(this, VpnCoreService::class.java).apply {
            action = VpnCoreService.ACTION_START
            putExtra("profile_id", profileId)
            putExtra("profile_name", profileName)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun sendToWeb(event: String, jsonPayload: String) {
        val safe = jsonPayload
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")
        runOnUiThread {
            if (::webView.isInitialized) {
                webView.evaluateJavascript(
                    "window.onNativeEvent && window.onNativeEvent(${JSONObject.quote(event)}, $safe);",
                    null
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        VpnState.uiListener = null
        scope.cancel()
    }

    private fun prefs() = getSharedPreferences("vpn_prefs", Context.MODE_PRIVATE)
    private fun profilesDir(): File = File(filesDir, "profiles").apply { mkdirs() }

    private fun loadProfilesArray(): JSONArray {
        val raw = prefs().getString("profiles_json", "[]") ?: "[]"
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    private fun saveProfilesArray(arr: JSONArray) {
        prefs().edit().putString("profiles_json", arr.toString()).apply()
    }

    private fun findProfileById(id: String): JSONObject? {
        val arr = loadProfilesArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optString("id") == id) return obj
        }
        return null
    }

    private fun encodeSegment(name: String): String {
        return URLEncoder.encode(name, "UTF-8").replace("+", "%20")
    }

    private fun parseUserInfo(header: String): JSONObject {
        val out = JSONObject()
        Regex("""([a-zA-Z]+)\s*=\s*(\d+)""").findAll(header).forEach { m ->
            val k = m.groupValues[1].lowercase(Locale.US)
            val v = m.groupValues[2].toLongOrNull() ?: 0L
            out.put(k, v)
        }
        return out
    }

    private fun parseProfileTitle(conn: HttpURLConnection, fallback: String): String {
        val pt = conn.getHeaderField("profile-title") ?: conn.getHeaderField("Profile-Title")
        if (!pt.isNullOrBlank()) {
            return if (pt.startsWith("base64:", ignoreCase = true)) {
                try {
                    String(Base64.decode(pt.substringAfter(":").trim(), Base64.DEFAULT), Charsets.UTF_8).trim()
                } catch (_: Exception) { fallback }
            } else pt.trim()
        }
        val cd = conn.getHeaderField("Content-Disposition") ?: ""
        val utf8 = Regex("""filename\*=UTF-8''([^;]+)""", RegexOption.IGNORE_CASE).find(cd)?.groupValues?.getOrNull(1)
        if (!utf8.isNullOrBlank()) {
            return try { URLDecoder.decode(utf8, "UTF-8").removeSuffix(".yaml").removeSuffix(".yml") } catch (_: Exception) { utf8 }
        }
        val plain = Regex("""filename="?([^";]+)"?""", RegexOption.IGNORE_CASE).find(cd)?.groupValues?.getOrNull(1)
        if (!plain.isNullOrBlank()) return plain.trim().removeSuffix(".yaml").removeSuffix(".yml")
        return fallback
    }

    private fun countYamlProxies(yaml: String): Int {
        var inProxies = false
        var count = 0
        yaml.lineSequence().forEach { line ->
            val isTop = line.isNotEmpty() && !line[0].isWhitespace() && !line.trimStart().startsWith("#")
            if (isTop) {
                inProxies = line.trim().lowercase(Locale.US).startsWith("proxies:")
            } else if (inProxies && Regex("""^\s*-\s*\{?\s*name\s*:""").containsMatchIn(line)) {
                count++
            }
        }
        return count
    }

    inner class VpnBridge {

        @JavascriptInterface
        fun getClipboard(): String {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            return cm.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()?.trim() ?: ""
        }

        @JavascriptInterface
        fun copyText(text: String) {
            runOnUiThread {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("ali_vpn", text))
            }
        }

        @JavascriptInterface
        fun getVpnState(): String = VpnState.toJson().toString()

        @JavascriptInterface
        fun hasCrashLog(): Boolean = CrashLog.hasCrash(applicationContext)

        @JavascriptInterface
        fun getProfiles(): String {
            val out = JSONObject()
            out.put("active_id", prefs().getString("active_profile_id", ""))
            out.put("profiles", loadProfilesArray())
            return out.toString()
        }

        @JavascriptInterface
        fun fetchProfile(customName: String, urlStr: String, existingId: String) {
            scope.launch {
                val cleanUrl = urlStr.trim()
                if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
                    sendToWeb("profile_result", JSONObject().put("ok", false).put("error", "لینک ساب باید با http:// یا https:// شروع شود.").toString())
                    return@launch
                }
                var conn: HttpURLConnection? = null
                try {
                    conn = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = true
                        connectTimeout = 15000
                        readTimeout = 20000
                        setRequestProperty("User-Agent", "FlClash/0.8.0 clash.meta mihomo")
                    }
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        throw Exception("سرور ساب کد خطای HTTP $code برگرداند.")
                    }
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    if (!body.contains("proxies:", ignoreCase = true)) {
                        throw Exception("پاسخ این لینک به فرمت Clash YAML (دارای بخش proxies:) نیست.")
                    }

                    val userInfoHeader = conn.getHeaderField("Subscription-Userinfo")
                        ?: conn.getHeaderField("subscription-userinfo")
                        ?: ""
                    val info = parseUserInfo(userInfoHeader)
                    val detectedName = customName.trim().ifBlank { parseProfileTitle(conn, "پروفایل اشتراک") }
                    val nodeCount = countYamlProxies(body)

                    val id = existingId.trim().ifBlank { UUID.randomUUID().toString().substring(0, 8) }
                    File(profilesDir(), "$id.yaml").writeText(body, Charsets.UTF_8)

                    val arr = loadProfilesArray()
                    val newArr = JSONArray()
                    var replaced = false
                    val entry = JSONObject().apply {
                        put("id", id)
                        put("name", detectedName)
                        put("url", cleanUrl)
                        put("upload", info.optLong("upload", 0L))
                        put("download", info.optLong("download", 0L))
                        put("total", info.optLong("total", 0L))
                        put("expire", info.optLong("expire", 0L))
                        put("node_count", nodeCount)
                        put("updated_at", System.currentTimeMillis())
                    }

                    for (i in 0 until arr.length()) {
                        val old = arr.optJSONObject(i) ?: continue
                        if (old.optString("id") == id) {
                            newArr.put(entry)
                            replaced = true
                        } else {
                            newArr.put(old)
                        }
                    }
                    if (!replaced) newArr.put(entry)

                    saveProfilesArray(newArr)
                    prefs().edit().putString("active_profile_id", id).apply()

                    if (VpnState.isConnected) {
                        val cfgFile = File(File(filesDir, "mihomo"), "config.yaml")
                        val patched = VpnState.buildPatchedConfig(body, VpnState.controllerSecret)
                        cfgFile.writeText(patched, Charsets.UTF_8)
                        val reloadBody = JSONObject().put("path", cfgFile.absolutePath).toString()
                        VpnState.mihomoApi("PUT", "/configs?force=true", reloadBody, 5000)
                        VpnState.activeProfileName = detectedName
                        VpnState.emitState()
                    }

                    sendToWeb(
                        "profile_result",
                        JSONObject().put("ok", true).put("profile", entry).toString()
                    )
                } catch (e: Exception) {
                    sendToWeb(
                        "profile_result",
                        JSONObject().put("ok", false).put("error", (e.message ?: "خطا در دریافت ساب").take(260)).toString()
                    )
                } finally {
                    try { conn?.disconnect() } catch (_: Exception) {}
                }
            }
        }

        @JavascriptInterface
        fun setActiveProfile(id: String) {
            prefs().edit().putString("active_profile_id", id).apply()
            sendToWeb("profiles_changed", getProfiles())
        }

        @JavascriptInterface
        fun deleteProfile(id: String) {
            val arr = loadProfilesArray()
            val newArr = JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("id") != id) newArr.put(obj)
            }
            saveProfilesArray(newArr)
            File(profilesDir(), "$id.yaml").delete()
            if (prefs().getString("active_profile_id", "") == id) {
                val nextId = if (newArr.length() > 0) newArr.getJSONObject(0).optString("id") else ""
                prefs().edit().putString("active_profile_id", nextId).apply()
            }
            sendToWeb("profiles_changed", getProfiles())
        }

        @JavascriptInterface
        fun connectVpn() {
            val activeId = prefs().getString("active_profile_id", "").orEmpty()
            val profile = if (activeId.isNotBlank()) findProfileById(activeId) else null
            if (profile == null) {
                sendToWeb("toast", JSONObject().put("msg", "ابتدا در تب اشتراک، لینک ساب را اضافه کن").toString())
                return
            }
            val pname = profile.optString("name", "Ali VPN")
            val proxyOnly = prefs().getBoolean("proxy_only", false)
            runOnUiThread {
                if (proxyOnly) {
                    launchVpnService(activeId, pname)
                    return@runOnUiThread
                }
                val prepIntent = VpnService.prepare(this@MainActivity)
                if (prepIntent != null) {
                    pendingProfileId = activeId
                    pendingProfileName = pname
                    vpnPermissionLauncher.launch(prepIntent)
                } else {
                    launchVpnService(activeId, pname)
                }
            }
        }

        @JavascriptInterface
        fun disconnectVpn() {
            val intent = Intent(this@MainActivity, VpnCoreService::class.java).apply {
                action = VpnCoreService.ACTION_STOP
            }
            startService(intent)
        }

        @JavascriptInterface
        fun fetchProxies() {
            scope.launch {
                if (!VpnState.isConnected) {
                    sendToWeb("proxies_result", JSONObject().put("ok", false).put("offline", true).toString())
                    return@launch
                }
                val (code, body) = VpnState.mihomoApi("GET", "/proxies", null, 4000)
                if (code in 200..299 && body.startsWith("{")) {
                    sendToWeb("proxies_result", JSONObject().put("ok", true).put("data", JSONObject(body)).toString())
                } else {
                    sendToWeb("proxies_result", JSONObject().put("ok", false).put("error", body.take(200)).toString())
                }
            }
        }

        @JavascriptInterface
        fun selectProxy(groupName: String, proxyName: String) {
            scope.launch {
                val encodedGroup = encodeSegment(groupName)
                val payload = JSONObject().put("name", proxyName).toString()
                val (code, resp) = VpnState.mihomoApi("PUT", "/proxies/$encodedGroup", payload, 4000)
                if (code in 200..299) {
                    sendToWeb("toast", JSONObject().put("msg", "✅ روی «$proxyName» تنظیم شد").toString())
                    fetchProxies()
                } else {
                    sendToWeb("toast", JSONObject().put("msg", "❌ تغییر نود ناموفق بود: ${resp.take(60)}").toString())
                }
            }
        }

        @JavascriptInterface
        fun testDelay(proxyName: String) {
            scope.launch {
                val enc = encodeSegment(proxyName)
                val (code, body) = VpnState.mihomoApi(
                    "GET",
                    "/proxies/$enc/delay?timeout=4500&url=http://www.gstatic.com/generate_204",
                    null,
                    6000
                )
                val delayMs = if (code in 200..299 && body.startsWith("{")) {
                    JSONObject(body).optInt("delay", 0)
                } else 0
                sendToWeb(
                    "delay_single",
                    JSONObject().put("name", proxyName).put("delay", delayMs).toString()
                )
            }
        }

        @JavascriptInterface
        fun testGroupAndPickBest(groupName: String, pickBest: Boolean) {
            scope.launch {
                if (!VpnState.isConnected) {
                    sendToWeb("toast", JSONObject().put("msg", "ابتدا VPN را متصل کن").toString())
                    return@launch
                }
                val (pCode, pBody) = VpnState.mihomoApi("GET", "/proxies", null, 4000)
                if (pCode !in 200..299 || !pBody.startsWith("{")) {
                    sendToWeb("test_done", JSONObject().put("ok", false).toString())
                    return@launch
                }
                val proxiesMap = JSONObject(pBody).optJSONObject("proxies") ?: JSONObject()
                val grp = proxiesMap.optJSONObject(groupName) ?: return@launch
                val allArr = grp.optJSONArray("all") ?: JSONArray()
                val names = mutableListOf<String>()
                for (i in 0 until allArr.length()) {
                    val n = allArr.optString(i)
                    if (n.isNotBlank()) names.add(n)
                }

                val sem = Semaphore(6)
                val results = names.map { name ->
                    async {
                        sem.withPermit {
                            val enc = encodeSegment(name)
                            val (code, body) = VpnState.mihomoApi(
                                "GET",
                                "/proxies/$enc/delay?timeout=4500&url=http://www.gstatic.com/generate_204",
                                null,
                                6000
                            )
                            val ms = if (code in 200..299 && body.startsWith("{")) {
                                JSONObject(body).optInt("delay", 0)
                            } else 0
                            name to ms
                        }
                    }
                }.awaitAll()

                val resObj = JSONObject()
                var bestName = ""
                var bestMs = Int.MAX_VALUE
                results.forEach { (name, ms) ->
                    resObj.put(name, ms)
                    val itemObj = proxiesMap.optJSONObject(name)
                    val type = itemObj?.optString("type").orEmpty().lowercase(Locale.US)
                    val isLeaf = type !in listOf("selector", "urltest", "fallback", "loadbalance", "relay")
                    if (ms in 1 until bestMs && (isLeaf || bestName.isEmpty())) {
                        bestMs = ms
                        bestName = name
                    }
                }

                if (pickBest && bestName.isNotBlank()) {
                    val grpType = grp.optString("type").lowercase(Locale.US)
                    if (grpType == "selector") {
                        val enc = encodeSegment(groupName)
                        val body = JSONObject().put("name", bestName).toString()
                        VpnState.mihomoApi("PUT", "/proxies/$enc", body, 4000)
                        sendToWeb("toast", JSONObject().put("msg", "⚡ بهترین نود سالم انتخاب شد: $bestName ($bestMs ms)").toString())
                    } else {
                        sendToWeb("toast", JSONObject().put("msg", "سریع‌ترین نود: $bestName ($bestMs ms)").toString())
                    }
                } else if (pickBest) {
                    sendToWeb("toast", JSONObject().put("msg", "هیچ نود سالمی در این تست پاسخ نداد").toString())
                }

                sendToWeb("test_done", JSONObject().put("ok", true).put("delays", resObj).toString())
                fetchProxies()
            }
        }

        @JavascriptInterface
        fun getInstalledApps() {
            scope.launch {
                val pm = packageManager
                val excluded = prefs().getStringSet("excluded_apps", emptySet()) ?: emptySet()
                val intent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                }
                val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(intent, 0)
                }
                val seen = linkedSetOf<String>()
                val list = mutableListOf<JSONObject>()
                resolved.forEach { ri ->
                    val pkg = ri.activityInfo.packageName
                    if (pkg != packageName && seen.add(pkg)) {
                        val label = ri.loadLabel(pm).toString()
                        list.add(
                            JSONObject().apply {
                                put("pkg", pkg)
                                put("label", label)
                                put("excluded", pkg in excluded)
                            }
                        )
                    }
                }
                list.sortBy { it.optString("label").lowercase(Locale.US) }
                val arr = JSONArray()
                list.forEach { arr.put(it) }
                sendToWeb("apps_list", JSONObject().put("apps", arr).toString())
            }
        }

        @JavascriptInterface
        fun saveExcludedApps(jsonArrayStr: String) {
            val arr = JSONArray(jsonArrayStr)
            val set = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                val p = arr.optString(i)
                if (p.isNotBlank()) set.add(p)
            }
            prefs().edit().putStringSet("excluded_apps", set).apply()
            sendToWeb("toast", JSONObject().put("msg", "✅ لیست Split Tunneling ذخیره شد (در اتصال بعدی اعمال می‌شود)").toString())
        }

        @JavascriptInterface
        fun getSettings(): String {
            return JSONObject().apply {
                put("mtu", prefs().getInt("mtu", 1500))
                put("dns1", prefs().getString("dns1", "1.1.1.1"))
                put("dns2", prefs().getString("dns2", "8.8.8.8"))
                put("proxy_only", prefs().getBoolean("proxy_only", false))
            }.toString()
        }

        @JavascriptInterface
        fun saveSettings(jsonStr: String) {
            val obj = JSONObject(jsonStr)
            prefs().edit()
                .putInt("mtu", obj.optInt("mtu", 1500).coerceIn(1280, 9000))
                .putString("dns1", obj.optString("dns1", "1.1.1.1").ifBlank { "1.1.1.1" })
                .putString("dns2", obj.optString("dns2", "8.8.8.8").ifBlank { "8.8.8.8" })
                .putBoolean("proxy_only", obj.optBoolean("proxy_only", false))
                .apply()
            sendToWeb("toast", JSONObject().put("msg", "✅ تنظیمات ذخیره شد").toString())
        }

        @JavascriptInterface
        fun getLogs(): String {
            val report = CrashLog.readReport(applicationContext)
            return if (report.isNotBlank()) report else VpnState.getLogsText()
        }

        @JavascriptInterface
        fun clearLogs() {
            CrashLog.clearReport(applicationContext)
            VpnState.clearLogs()
        }
    }
}
