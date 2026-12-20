package com.ali.vpn.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL

data class DiagnosticStepResult(
    val name: String,
    val ok: Boolean,
    val detail: String,
    val latencyMs: Long = -1L
)

object NetworkDiagnostics {

    suspend fun runFullCheck(
        proxyPort: Int = 7890,
        controllerPort: Int = 9090,
        testDomain: String = "www.gstatic.com"
    ): List<DiagnosticStepResult> = withContext(Dispatchers.IO) {
        listOf(
            checkTcpPort("Local Proxy (127.0.0.1:$proxyPort)", "127.0.0.1", proxyPort),
            checkTcpPort("Mihomo Controller (127.0.0.1:$controllerPort)", "127.0.0.1", controllerPort),
            checkDns(testDomain),
            checkHttpViaProxy(proxyPort, "http://www.gstatic.com/generate_204")
        )
    }

    private fun checkTcpPort(label: String, host: String, port: Int): DiagnosticStepResult {
        val start = System.currentTimeMillis()
        return runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), 2500)
            }
            val elapsed = System.currentTimeMillis() - start
            DiagnosticStepResult(label, true, "OPEN ($elapsed ms)", elapsed)
        }.getOrElse { e ->
            DiagnosticStepResult(label, false, e.message ?: "CLOSED")
        }
    }

    private fun checkDns(domain: String): DiagnosticStepResult {
        val start = System.currentTimeMillis()
        return runCatching {
            val addr = InetAddress.getByName(domain)
            val elapsed = System.currentTimeMillis() - start
            DiagnosticStepResult(
                name = "DNS Lookup ($domain)",
                ok = true,
                detail = "${addr.hostAddress} ($elapsed ms)",
                latencyMs = elapsed
            )
        }.getOrElse { e ->
            DiagnosticStepResult("DNS Lookup ($domain)", false, e.message ?: "FAILED")
        }
    }

    private fun checkHttpViaProxy(proxyPort: Int, targetUrl: String): DiagnosticStepResult {
        val start = System.currentTimeMillis()
        var conn: HttpURLConnection? = null
        return try {
            val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort))
            conn = (URL(targetUrl).openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                instanceFollowRedirects = false
            }
            val code = conn.responseCode
            val elapsed = System.currentTimeMillis() - start
            val ok = code in 200..399
            DiagnosticStepResult("HTTP via Proxy", ok, "HTTP $code ($elapsed ms)", elapsed)
        } catch (e: Exception) {
            DiagnosticStepResult("HTTP via Proxy", false, e.message ?: "FAILED")
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }
}
