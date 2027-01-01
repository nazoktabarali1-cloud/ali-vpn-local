package com.ali.vpn.core

import android.content.Context
import com.ali.vpn.VpnState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * پایشگر پس‌زمینه خروج واقعی اینترنت از تونل Mihomo.
 * در صورت تشخیص قطع مداوم ترافیک، بازیابی پله‌ای EgressRecoveryEngine را اجرا می‌کند.
 */
object EgressWatchdog {

    private var watchdogJob: Job? = null
    private var consecutiveFailures = 0

    // فاصله بررسی (ثانیه) و آستانه شکست پیاپی قبل از شروع بازیابی
    private const val CHECK_INTERVAL_MS = 25_000L
    private const val INITIAL_DELAY_MS = 12_000L
    private const val RECOVERY_COOLDOWN_MS = 45_000L
    private const val FAILURE_THRESHOLD = 2

    fun start(
        context: Context,
        scope: CoroutineScope,
        onHotReloadRequested: () -> Unit
    ) {
        stop()
        val appCtx = context.applicationContext
        consecutiveFailures = 0

        watchdogJob = scope.launch(Dispatchers.IO) {
            delay(INITIAL_DELAY_MS)
            while (isActive && VpnState.isConnected) {
                val advCfg = AdvancedDisruptionPrefs.load(appCtx)
                if (!advCfg.autoRecoveryEnabled) {
                    delay(CHECK_INTERVAL_MS)
                    continue
                }

                val (alive, _) = EgressRecoveryEngine.checkRealEgress(
                    proxyPort = VpnState.MIXED_PORT,
                    timeoutMs = 4500
                )

                if (alive) {
                    consecutiveFailures = 0
                } else {
                    consecutiveFailures++
                    VpnState.addLog("[Watchdog] Egress check failed ($consecutiveFailures/$FAILURE_THRESHOLD)")
                    if (consecutiveFailures >= FAILURE_THRESHOLD) {
                        consecutiveFailures = 0
                        val report = EgressRecoveryEngine.runAutoRecovery(appCtx)
                        VpnState.addLog("[Watchdog] Recovery result: ${report.messageFa}")
                        if (report.needsHotReload && VpnState.isConnected) {
                            onHotReloadRequested()
                        }
                        delay(RECOVERY_COOLDOWN_MS)
                        continue
                    }
                }
                delay(CHECK_INTERVAL_MS)
            }
        }
    }

    fun stop() {
        watchdogJob?.cancel()
        watchdogJob = null
        consecutiveFailures = 0
    }
}
