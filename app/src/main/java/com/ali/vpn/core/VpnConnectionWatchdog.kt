package com.ali.vpn.core

import com.ali.vpn.VpnState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

object VpnConnectionWatchdog {
    private const val DEFAULT_INTERVAL_MS = 20_000L
    private const val DEFAULT_MAX_FAILURES = 3

    private var watchJob: Job? = null
    private var consecutiveFailures = 0

    fun start(
        scope: CoroutineScope,
        intervalMs: Long = DEFAULT_INTERVAL_MS,
        maxFailures: Int = DEFAULT_MAX_FAILURES,
        onUnhealthy: (failureCount: Int) -> Unit
    ) {
        stop()
        consecutiveFailures = 0
        watchJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(intervalMs)
                if (!VpnState.isConnected) {
                    consecutiveFailures = 0
                    continue
                }

                val (code, _) = VpnState.mihomoApi("GET", "/version", null, 3000)
                if (code in 200..299) {
                    consecutiveFailures = 0
                } else {
                    consecutiveFailures++
                    VpnState.addLog("[Watchdog] Health check failed ($consecutiveFailures/$maxFailures)")
                    if (consecutiveFailures >= maxFailures) {
                        consecutiveFailures = 0
                        onUnhealthy(maxFailures)
                    }
                }
            }
        }
    }

    fun stop() {
        watchJob?.cancel()
        watchJob = null
        consecutiveFailures = 0
    }
}
