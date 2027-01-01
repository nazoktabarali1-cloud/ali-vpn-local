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
 * - اگر کلید اصلی ضد اختلال خاموش باشد، بدون تغییر تنظیمات کاری انجام نمی‌دهد.
 * - سلامت و تاخیر واقعی را برای یادگیری آنلاین به AdaptiveStrategyEngine گزارش می‌دهد.
 */
object EgressWatchdog {

    private var watchdogJob: Job? = null
    private var consecutiveFailures = 0
    private var lastContextKey: String = ""

    private const val CHECK_INTERVAL_MS = 25_000L
    private const val INITIAL_DELAY_MS = 12_000L
    private const val RECOVERY_COOLDOWN_MS = 50_000L
    private const val FAILURE_THRESHOLD = 2

    fun start(
        context: Context,
        scope: CoroutineScope,
        onHotReloadRequested: () -> Unit
    ) {
        stop()
        val appCtx = context.applicationContext
        if (!DisruptionMasterControl.isEnabled(appCtx)) {
            VpnState.addLog("[Watchdog] Skipped start because Anti-Disruption master switch is OFF.")
            return
        }

        consecutiveFailures = 0
        lastContextKey = AdaptiveStrategyEngine.detectNetworkContext(appCtx).carrierKey

        watchdogJob = scope.launch(Dispatchers.IO) {
            delay(INITIAL_DELAY_MS)
            while (isActive && VpnState.isConnected) {
                if (!DisruptionMasterControl.isEnabled(appCtx)) {
                    delay(CHECK_INTERVAL_MS)
                    continue
                }

                val advCfg = AdvancedDisruptionPrefs.load(appCtx)
                if (!advCfg.autoRecoveryEnabled) {
                    delay(CHECK_INTERVAL_MS)
                    continue
                }

                // تشخیص تغییر ناگهانی شبکه (مثلاً جابه‌جایی بین وای‌فای و دیتای همراه)
                val curNetCtx = AdaptiveStrategyEngine.detectNetworkContext(appCtx)
                if (lastContextKey.isNotBlank() && curNetCtx.carrierKey != lastContextKey &&
                    curNetCtx.networkType != DetectedNetworkType.OFFLINE
                ) {
                    VpnState.addLog("[Watchdog] Network changed ($lastContextKey -> ${curNetCtx.carrierKey}); re-evaluating strategy...")
                    lastContextKey = curNetCtx.carrierKey
                    val decision = runCatching {
                        AdaptiveStrategyEngine.analyzeAndSelectBest(
                            context = appCtx,
                            applyAutomatically = true,
                            scanCleanIpsIfNeeded = false,
                            respectHysteresis = false
                        )
                    }.getOrNull()
                    if (decision != null && decision.needsHotReload && VpnState.isConnected &&
                        DisruptionMasterControl.isEnabled(appCtx)
                    ) {
                        onHotReloadRequested()
                        delay(RECOVERY_COOLDOWN_MS)
                        continue
                    }
                }

                val (alive, rttMs) = EgressRecoveryEngine.checkRealEgress(
                    proxyPort = VpnState.MIXED_PORT,
                    timeoutMs = 4500
                )

                // ارسال بازخورد پیوسته به حافظه یادگیرنده بیزی
                AdaptiveStrategyEngine.notifyRuntimeHealthFeedback(
                    context = appCtx,
                    healthy = alive,
                    rttMs = rttMs
                )

                if (alive) {
                    consecutiveFailures = 0
                } else {
                    consecutiveFailures++
                    VpnState.addLog("[Watchdog] Egress check failed ($consecutiveFailures/$FAILURE_THRESHOLD)")
                    if (consecutiveFailures >= FAILURE_THRESHOLD && DisruptionMasterControl.isEnabled(appCtx)) {
                        consecutiveFailures = 0
                        VpnState.addLog("[Watchdog] Starting Adaptive Closed-Loop Optimization...")

                        val loopReport = runCatching {
                            AdaptiveStrategyEngine.runClosedLoopOptimization(
                                context = appCtx,
                                maxAttempts = 3,
                                settleDelayMs = 2600L,
                                minAcceptableQuality = 55,
                                onStage = { stage -> VpnState.addLog("[Watchdog-AI] $stage") },
                                onApplyAndHotReload = {
                                    if (VpnState.isConnected && DisruptionMasterControl.isEnabled(appCtx)) {
                                        onHotReloadRequested()
                                    }
                                }
                            )
                        }.getOrNull()

                        if (loopReport != null) {
                            VpnState.addLog("[Watchdog] Closed-Loop result: ${loopReport.messageFa}")
                        } else if (DisruptionMasterControl.isEnabled(appCtx)) {
                            val report = EgressRecoveryEngine.runAutoRecovery(appCtx)
                            VpnState.addLog("[Watchdog] Fallback recovery: ${report.messageFa}")
                            if (report.needsHotReload && VpnState.isConnected) {
                                onHotReloadRequested()
                            }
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
