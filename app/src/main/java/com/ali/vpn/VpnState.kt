package com.ali.vpn

import android.content.Context
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

object VpnState {

    const val MIXED_PORT = 7890
    const val CONTROLLER_PORT = 9090
    private const val MAX_LOGS = 400

    @Volatile
    private var appContext: Context? = null

    @Volatile
    var isConnected: Boolean = false

    @Volatile
    var isConnecting: Boolean = false

    @Volatile
    var activeProfileName: String = ""

    @Volatile
    var lastError: String = ""

    @Volatile
    var connectedSinceMs: Long = 0L

    @Volatile
    var downSpeedBps: Long = 0L

    @Volatile
    var upSpeedBps: Long = 0L

    @Volatile
    var downTotalBytes: Long = 0L

    @Volatile
    var upTotalBytes: Long = 0L

    @Volatile
    var controllerSecret: String = ""

    @Volatile
    var uiListener: ((String, Any?) -> Unit)? = null

    private val logs = CopyOnWriteArrayList<String>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun attachContext(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (controllerSecret.isBlank()) {
            val sp = ctx.getSharedPreferences("vpn_prefs", Context.MODE_PRIVATE)
            val saved = sp.getString("controller_secret", "").orEmpty()
            controllerSecret = if (saved.isNotBlank()) {
                saved
            } else {
                val created = UUID.randomUUID().toString().replace("-", "").take(16)
                sp.edit().putString("controller_secret", created).apply()
                created
            }
        }
    }

    fun emitState() {
        runCatching {
            uiListener?.invoke("vpn_state", null)
        }
    }

    fun addLog(message: String) {
        val ts = synchronized(timeFmt) { timeFmt.format(Date()) }
        logs.add("[$ts] $message")
        while (logs.size > MAX_LOGS) {
            runCatching { logs.removeAt(0) }
        }
    }

    fun getLogs(): List<String> = logs.toList()

    fun getLogsText(): String = logs.joinToString("\n")

    fun clearLogs() {
        logs.clear()
    }

    fun mihomoApi(
        method: String,
        path: String,
        body: String? = null,
        timeoutMs: Int = 4000
    ): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        return try {
            val cleanPath = if (path.startsWith("/")) path else "/$path"
            val url = URL("http://127.0.0.1:$CONTROLLER_PORT$cleanPath")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method.uppercase(Locale.US)
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/json")
                if (controllerSecret.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $controllerSecret")
                }
                if (body != null && (requestMethod == "POST" || requestMethod == "PUT" || requestMethod == "PATCH")) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    OutputStreamWriter(outputStream, Charsets.UTF_8).use { writer ->
                        writer.write(body)
                        writer.flush()
                    }
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            code to text
        } catch (e: Exception) {
            -1 to (e.message ?: "API error")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /**
     * تزریق تنظیمات پایه کنترلر، پورت mixed-port و allow-lan روی YAML هسته Mihomo.
     */
    fun buildPatchedConfig(
        rawYaml: String,
        secret: String = controllerSecret,
        allowLan: Boolean = false
    ): String {
        val overrideKeys = setOf(
            "mixed-port",
            "port",
            "socks-port",
            "allow-lan",
            "bind-address",
            "external-controller",
            "secret"
        )

        val cleaned = mutableListOf<String>()
        var skipping = false
        for (line in rawYaml.replace("\r\n", "\n").split('\n')) {
            val isTop = line.isNotEmpty() && !line[0].isWhitespace() && !line.trimStart().startsWith("#")
            if (isTop && line.contains(':')) {
                val key = line.substringBefore(':').trim().lowercase(Locale.US)
                skipping = key in overrideKeys
            }
            if (!skipping) cleaned.add(line)
        }

        val header = buildString {
            appendLine("mixed-port: $MIXED_PORT")
            appendLine("allow-lan: $allowLan")
            appendLine("bind-address: \"${if (allowLan) "*" else "127.0.0.1"}\"")
            appendLine("external-controller: \"127.0.0.1:$CONTROLLER_PORT\"")
            if (secret.isNotBlank()) {
                appendLine("secret: \"$secret\"")
            }
            appendLine()
        }

        return header + cleaned.joinToString("\n").trim() + "\n"
    }
}
