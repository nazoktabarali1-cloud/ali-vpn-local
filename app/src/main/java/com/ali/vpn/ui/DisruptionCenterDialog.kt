package com.ali.vpn.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ali.vpn.VpnState
import com.ali.vpn.core.AdaptiveDecisionReport
import com.ali.vpn.core.AdaptiveMemoryStore
import com.ali.vpn.core.AdaptiveStrategyEngine
import com.ali.vpn.core.AdvancedDisruptionPrefs
import com.ali.vpn.core.AetherOptimizer
import com.ali.vpn.core.AetherPrefs
import com.ali.vpn.core.AetherProfile
import com.ali.vpn.core.AetherUriParser
import com.ali.vpn.core.BenchmarkConfig
import com.ali.vpn.core.BenchmarkProgress
import com.ali.vpn.core.BenchmarkReport
import com.ali.vpn.core.CleanIpScanProgress
import com.ali.vpn.core.CleanIpScanResult
import com.ali.vpn.core.CleanIpScanner
import com.ali.vpn.core.ClosedLoopReport
import com.ali.vpn.core.DisruptionBenchmark
import com.ali.vpn.core.DisruptionMasterControl
import com.ali.vpn.core.EgressRecoveryEngine
import com.ali.vpn.core.FragmentPreset
import com.ali.vpn.core.ModernTransportPrefs
import com.ali.vpn.core.NodeHealthGrade
import com.ali.vpn.core.ResiliencePrefs
import com.ali.vpn.core.ResilienceProfile
import com.ali.vpn.core.SlipNetOptimizer
import com.ali.vpn.core.SlipNetPrefs
import com.ali.vpn.core.SlipNetProfile
import com.ali.vpn.core.TransportStrategy
import com.ali.vpn.core.XrayFragmentEngine
import com.ali.vpn.core.XrayFragmentPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val DGreen = Color(0xFF10B981)
private val DAmber = Color(0xFFF59E0B)
private val DRed = Color(0xFFEF4444)
private val DCyan = Color(0xFF00E5FF)

@Composable
fun DisruptionCenterDialog(
    onDismiss: () -> Unit,
    onHotReloadCore: () -> Unit,
    onSelectNodeByName: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // کلید اصلی فعال/غیرفعال‌سازی بدون پاک شدن تنظیمات
    var masterEnabled by remember { mutableStateOf(DisruptionMasterControl.isEnabled(context)) }

    // 0: Auto-Pilot (هوشمند), 1: Profiles, 2: Transports/Bridge, 3: Clean IP & Frag, 4: Benchmark & Recovery, 5: SlipNet, 6: Aether
    var tab by remember { mutableStateOf(0) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    // State Tab 0 — Adaptive Auto-Pilot
    var isAnalyzingAi by remember { mutableStateOf(false) }
    var isRunningClosedLoop by remember { mutableStateOf(false) }
    var aiStageText by remember { mutableStateOf("") }
    var aiReport by remember { mutableStateOf<AdaptiveDecisionReport?>(AdaptiveStrategyEngine.lastReport) }
    var closedLoopReport by remember { mutableStateOf<ClosedLoopReport?>(null) }

    // State Tab 1 — Resilience
    var activeProfile by remember { mutableStateOf(ResiliencePrefs.getProfile(context)) }
    var tcpConcurrent by remember { mutableStateOf(ResiliencePrefs.isTcpConcurrentEnabled(context)) }
    var snifferEnabled by remember { mutableStateOf(ResiliencePrefs.isSnifferEnabled(context)) }
    var hardenDns by remember { mutableStateOf(ResiliencePrefs.isHardenedDnsEnabled(context)) }
    var autoGroups by remember { mutableStateOf(ResiliencePrefs.isAutoGroupsEnabled(context)) }

    // State Tab 2 — Modern Transport & Advanced
    var transportCfg by remember { mutableStateOf(ModernTransportPrefs.load(context)) }
    var advCfg by remember { mutableStateOf(AdvancedDisruptionPrefs.load(context)) }
    var bridgeInput by remember { mutableStateOf(advCfg.customBridgeNodeName) }
    var hy2ObfsInput by remember { mutableStateOf(advCfg.hy2SalamanderPassword) }

    // State Tab 3 — Clean IP Scanner & Xray Fragment
    var xrayCfg by remember { mutableStateOf(XrayFragmentPrefs.load(context)) }
    val xrayBinaryOk = remember { XrayFragmentEngine.isBinaryAvailable(context) }
    var isScanningIps by remember { mutableStateOf(false) }
    var scanProgress by remember { mutableStateOf<CleanIpScanProgress?>(null) }
    var scannedIps by remember { mutableStateOf<List<CleanIpScanResult>>(emptyList()) }
    var manualIpsText by remember { mutableStateOf(transportCfg.cleanIps.joinToString("\n")) }

    // State Tab 4 — Benchmark & Egress Recovery
    var isBenchmarking by remember { mutableStateOf(false) }
    var benchProgress by remember { mutableStateOf<BenchmarkProgress?>(null) }
    var benchReport by remember { mutableStateOf<BenchmarkReport?>(null) }
    var isRecovering by remember { mutableStateOf(false) }

    // State Tab 5 — SlipNet
    var slipCfg by remember { mutableStateOf(SlipNetPrefs.load(context)) }
    var slipHostInput by remember { mutableStateOf(slipCfg.bridgeHost) }
    var slipPortInput by remember { mutableStateOf(slipCfg.bridgePort.toString()) }
    var slipResolversInput by remember { mutableStateOf(slipCfg.resolverBypassList.joinToString("\n")) }

    // State Tab 6 — Aether
    var aetherCfg by remember { mutableStateOf(AetherPrefs.load(context)) }
    var aetherUriInput by remember { mutableStateOf(aetherCfg.lastParsedUri) }
    var aetherHostInput by remember { mutableStateOf(aetherCfg.bridgeHost) }
    var aetherPortInput by remember { mutableStateOf(aetherCfg.bridgePort.toString()) }
    var aetherEndpointsInput by remember { mutableStateOf(aetherCfg.endpointBypassList.joinToString("\n")) }

    fun showMsg(text: String, isErr: Boolean = false) {
        statusBanner = text
        statusIsError = isErr
    }

    fun syncLocalStateFromPrefs() {
        activeProfile = ResiliencePrefs.getProfile(context)
        tcpConcurrent = ResiliencePrefs.isTcpConcurrentEnabled(context)
        snifferEnabled = ResiliencePrefs.isSnifferEnabled(context)
        hardenDns = ResiliencePrefs.isHardenedDnsEnabled(context)
        autoGroups = ResiliencePrefs.isAutoGroupsEnabled(context)
        transportCfg = ModernTransportPrefs.load(context)
        manualIpsText = transportCfg.cleanIps.joinToString("\n")
        advCfg = AdvancedDisruptionPrefs.load(context)
        xrayCfg = XrayFragmentPrefs.load(context)
        slipCfg = SlipNetPrefs.load(context)
        aetherCfg = AetherPrefs.load(context)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.89f),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "مرکز ضد اختلال (Anti-Disruption)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (masterEnabled) {
                                "پروفایل: ${activeProfile.titleFa} · MTU ${activeProfile.recommendedMtu}" +
                                    (if (aetherCfg.enabled) " · Aether ON" else if (slipCfg.enabled) " · SlipNet ON" else "")
                            } else {
                                "غیرفعال موقت (تنظیمات شما حفظ شده است)"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (masterEnabled) DCyan else DAmber
                        )
                    }
                    TextButton(onClick = onDismiss) { Text("بستن") }
                }

                // کلید اصلی فعال/غیرفعال‌سازی بدون حذف یا ریست تنظیمات
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = if (masterEnabled) DGreen.copy(alpha = 0.10f) else DAmber.copy(alpha = 0.12f),
                    border = BorderStroke(
                        1.dp,
                        if (masterEnabled) DGreen.copy(alpha = 0.45f) else DAmber.copy(alpha = 0.55f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (masterEnabled) "تنظیمات ضد اختلال فعال است" else "تنظیمات ضد اختلال غیرفعال است",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (masterEnabled) DGreen else DAmber
                            )
                            Text(
                                text = if (masterEnabled) {
                                    "با خاموش کردن این کلید، تنظیمات پاک نمی‌شوند و فقط متوقف می‌شوند."
                                } else {
                                    "همه تنظیمات قبلی ذخیره مانده‌اند؛ هر زمان خواستی دوباره روشن کن."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = masterEnabled,
                            onCheckedChange = { enabled ->
                                masterEnabled = enabled
                                DisruptionMasterControl.setEnabled(context, enabled)
                                if (VpnState.isConnected) {
                                    onHotReloadCore()
                                    showMsg(
                                        if (enabled) "تنظیمات ضد اختلال دوباره فعال و روی هسته اعمال شد."
                                        else "تنظیمات ضد اختلال بدون پاک شدن، غیرفعال شد.",
                                        !enabled
                                    )
                                } else {
                                    showMsg(
                                        if (enabled) "تنظیمات ضد اختلال فعال شد."
                                        else "تنظیمات ضد اختلال موقتاً غیرفعال شد (تمام مقادیر حفظ شدند).",
                                        !enabled
                                    )
                                }
                            }
                        )
                    }
                }

                // تب‌های بالا
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DisruptionTabChip("هوشمند (Auto-Pilot)", tab == 0) { tab = 0 }
                    DisruptionTabChip("حالت اختلال", tab == 1) { tab = 1 }
                    DisruptionTabChip("روش‌های نوین و پل", tab == 2) { tab = 2 }
                    DisruptionTabChip("IP تمیز و Fragment", tab == 3) { tab = 3 }
                    DisruptionTabChip("بنچمارک و بازیابی", tab == 4) { tab = 4 }
                    DisruptionTabChip("SlipNet", tab == 5) { tab = 5 }
                    DisruptionTabChip("Aether", tab == 6) { tab = 6 }
                }

                if (!statusBanner.isNullOrBlank()) {
                    val color = if (statusIsError) DRed else DGreen
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = color.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
                    ) {
                        Text(
                            text = statusBanner!!,
                            style = MaterialTheme.typography.labelMedium,
                            color = color,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (tab) {
                        // -------------------- تب ۰: موتور هوشمند (Adaptive Auto-Pilot) --------------------
                        0 -> {
                            DCard("موتور هوشمند جرم‌شناسی شبکه و یادگیری بیزی") {
                                Text(
                                    text = "این موتور نوع شبکه، اپراتور، مسمومیت DNS، تزریق RST توسط DPI، وضعیت UDP (53/443/High) و ترکیب پروتکل‌های پروفایل فعال را بررسی کرده و بهترین روش را با حافظه یادگیرنده انتخاب می‌کند.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                DSwitchRow("بازیابی خودکار پس‌زمینه (Watchdog AI)", advCfg.autoRecoveryEnabled) {
                                    val updated = advCfg.copy(autoRecoveryEnabled = it)
                                    advCfg = updated
                                    AdvancedDisruptionPrefs.save(context, updated)
                                }

                                Button(
                                    enabled = masterEnabled && !isAnalyzingAi && !isRunningClosedLoop,
                                    onClick = {
                                        scope.launch {
                                            isAnalyzingAi = true
                                            aiStageText = "شروع آنالیز..."
                                            val rep = AdaptiveStrategyEngine.analyzeAndSelectBest(
                                                context = context,
                                                applyAutomatically = true,
                                                scanCleanIpsIfNeeded = true,
                                                respectHysteresis = false,
                                                onStage = { st ->
                                                    scope.launch(Dispatchers.Main.immediate) { aiStageText = st }
                                                }
                                            )
                                            aiReport = rep
                                            isAnalyzingAi = false
                                            syncLocalStateFromPrefs()
                                            showMsg(rep.summaryFa, rep.snapshot.internetOffline || rep.snapshot.captivePortalDetected)
                                            if (rep.needsHotReload && !rep.snapshot.internetOffline && !rep.snapshot.captivePortalDetected) {
                                                onHotReloadCore()
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = DCyan, contentColor = Color.Black)
                                ) {
                                    if (isAnalyzingAi) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(aiStageText.ifBlank { "در حال تحلیل شبکه..." }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    } else {
                                        Text("آنالیز سریع و انتخاب هوشمند بهترین روش", fontWeight = FontWeight.Bold)
                                    }
                                }

                                Button(
                                    enabled = masterEnabled && !isAnalyzingAi && !isRunningClosedLoop,
                                    onClick = {
                                        scope.launch {
                                            isRunningClosedLoop = true
                                            closedLoopReport = null
                                            aiStageText = "شروع بهینه‌سازی چرخه بسته..."
                                            val loop = AdaptiveStrategyEngine.runClosedLoopOptimization(
                                                context = context,
                                                maxAttempts = 3,
                                                settleDelayMs = 2500L,
                                                minAcceptableQuality = 62,
                                                onStage = { st ->
                                                    scope.launch(Dispatchers.Main.immediate) { aiStageText = st }
                                                },
                                                onApplyAndHotReload = {
                                                    if (VpnState.isConnected && masterEnabled) onHotReloadCore()
                                                }
                                            )
                                            closedLoopReport = loop
                                            aiReport = loop.finalDecision
                                            isRunningClosedLoop = false
                                            syncLocalStateFromPrefs()
                                            showMsg(loop.messageFa, !loop.ok)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = DGreen, contentColor = Color.Black)
                                ) {
                                    if (isRunningClosedLoop) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(aiStageText.ifBlank { "در حال آزمایش روش‌ها..." }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    } else {
                                        Text("بهینه‌سازی کامل چرخه بسته (تست واقعی + Rollback)", fontWeight = FontWeight.Bold)
                                    }
                                }

                                OutlinedButton(
                                    enabled = !isAnalyzingAi && !isRunningClosedLoop,
                                    onClick = {
                                        AdaptiveMemoryStore.reset(context)
                                        showMsg("حافظه یادگیرنده اپراتورها و کش Clean IP پاکسازی شد.")
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("پاکسازی حافظه یادگیرنده بیزی")
                                }
                            }

                            closedLoopReport?.let { loop ->
                                DCard("نتیجه آخرین اجرای چرخه بسته") {
                                    Text(
                                        text = loop.messageFa,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (loop.ok) DGreen else DAmber,
                                        fontWeight = FontWeight.Bold
                                    )
                                    loop.attempts.forEach { att ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = att.stepLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                text = if (att.egressQuality.reachable) {
                                                    "Q=${att.egressQuality.qualityScore} · ${att.egressQuality.ttfbMs}ms · ${att.egressQuality.throughputKBps}KB/s"
                                                } else "Timeout",
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                color = if (att.egressQuality.qualityScore >= 60) DGreen else DRed
                                            )
                                        }
                                    }
                                }
                            }

                            aiReport?.let { rep ->
                                val s = rep.snapshot
                                val idxColor = when {
                                    s.disruptionIndex >= 65 -> DRed
                                    s.disruptionIndex >= 30 -> DAmber
                                    else -> DGreen
                                }

                                DCard("گزارش جرم‌شناسی شبکه") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = s.contextKey.displayFa,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "اختلال: ${s.disruptionIndex}/100",
                                            color = idxColor,
                                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    rep.decisionTraceFa.forEach { line ->
                                        Text(
                                            text = "• $line",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        text = "حافظه اپراتور: ${AdaptiveMemoryStore.buildLearnedSummaryFa(context, s.contextKey, s.primarySignatureClass)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = DCyan
                                    )
                                }

                                DCard("جدول امتیازدهی روش‌ها (Thompson + بیزی)") {
                                    rep.rankedCandidates.forEach { cand ->
                                        val isWinner = cand.archetype == rep.winner.archetype
                                        val badgeColor = when {
                                            isWinner -> DGreen
                                            cand.score >= 70 -> DCyan
                                            cand.score >= 45 -> DAmber
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                        Surface(
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (isWinner) DGreen.copy(alpha = 0.14f)
                                            else MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
                                            border = BorderStroke(
                                                1.dp,
                                                if (isWinner) DGreen.copy(alpha = 0.7f)
                                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                            )
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                                verticalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = (if (isWinner) "★ " else "") + cand.archetype.titleFa,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (isWinner) DGreen else MaterialTheme.colorScheme.onSurface,
                                                        modifier = Modifier.weight(1f),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = "${cand.score}/100",
                                                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                                        fontWeight = FontWeight.Bold,
                                                        color = badgeColor
                                                    )
                                                }
                                                Text(
                                                    text = "موفقیت بیزی: ${cand.bayesianMeanPct}% · اطمینان: ${cand.confidencePct}% | ${cand.reasonFa}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // -------------------- تب ۱: پروفایل‌های اختلال --------------------
                        1 -> {
                            DCard("انتخاب پروفایل پایداری شبکه") {
                                ResilienceProfile.entries.forEach { prof ->
                                    val selected = activeProfile == prof
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                activeProfile = prof
                                                ResiliencePrefs.setProfile(context, prof)
                                                showMsg("پروفایل روی «${prof.titleFa}» تنظیم شد.")
                                            },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (selected) DGreen.copy(alpha = 0.16f)
                                        else MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) DGreen else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = prof.titleFa,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (selected) DGreen else MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    text = "MTU ${prof.recommendedMtu} · KeepAlive ${prof.keepAliveIntervalSec}s · Timeout ${prof.hevConnectTimeoutMs / 1000}s",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (selected) {
                                                Text("فعال ✓", color = DGreen, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }

                            DCard("موتورهای پایه‌ای هسته Mihomo") {
                                DSwitchRow("اتصال همزمان TCP (TCP Concurrent)", tcpConcurrent) {
                                    tcpConcurrent = it
                                    ResiliencePrefs.setTcpConcurrentEnabled(context, it)
                                }
                                DSwitchRow("بازرسی SNI ضد اختلال DNS (Sniffer)", snifferEnabled) {
                                    snifferEnabled = it
                                    ResiliencePrefs.setSnifferEnabled(context, it)
                                }
                                DSwitchRow("DNS ضد مسمومیت (DoH/DoT + .ir مستقیم)", hardenDns) {
                                    hardenDns = it
                                    ResiliencePrefs.setHardenedDnsEnabled(context, it)
                                }
                                DSwitchRow("گروه‌های هوشمند AUTO-FAST/FALLBACK/BALANCE", autoGroups) {
                                    autoGroups = it
                                    ResiliencePrefs.setAutoGroupsEnabled(context, it)
                                }
                            }
                        }

                        // -------------------- تب ۲: روش‌های نوین، Smux و پل --------------------
                        2 -> {
                            DCard("استراتژی ترنسپورت مدرن") {
                                TransportStrategy.entries.forEach { st ->
                                    val selected = transportCfg.strategy == st
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                val updated = transportCfg.copy(strategy = st)
                                                transportCfg = updated
                                                ModernTransportPrefs.save(context, updated)
                                                showMsg("استراتژی روی «${st.titleFa}» قرار گرفت.")
                                            },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (selected) DCyan.copy(alpha = 0.14f)
                                        else MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) DCyan else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp)) {
                                            Text(
                                                text = st.titleFa,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = if (selected) DCyan else MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = st.descriptionFa,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }

                            DCard("مالتی‌پلکس Smux، شبکه همراه و QUIC") {
                                DSwitchRow("فعال‌سازی Smux + Padding (ضد DPI، حفظ Vision)", advCfg.smuxEnabled) {
                                    val updated = advCfg.copy(smuxEnabled = it)
                                    advCfg = updated
                                    AdvancedDisruptionPrefs.save(context, updated)
                                }
                                DSwitchRow("خاموش کردن TFO روی همراه (جلوگیری از قطع خاموش)", advCfg.disableTfoForCellular) {
                                    val updated = advCfg.copy(disableTfoForCellular = it)
                                    advCfg = updated
                                    AdvancedDisruptionPrefs.save(context, updated)
                                }
                                DSwitchRow("تیونینگ Hysteria2 / TUIC v5 (BBR + Reduce-RTT)", transportCfg.enableQuicTuning) {
                                    val updated = transportCfg.copy(enableQuicTuning = it)
                                    transportCfg = updated
                                    ModernTransportPrefs.save(context, updated)
                                }
                                DSwitchRow("ایزوله‌سازی DNS سرور پروکسی", transportCfg.enableProxyServerDnsPinning) {
                                    val updated = transportCfg.copy(enableProxyServerDnsPinning = it)
                                    transportCfg = updated
                                    ModernTransportPrefs.save(context, updated)
                                }
                            }

                            DCard("تانل دوپله (Bridge / Relay) و Hysteria2 Obfs") {
                                OutlinedTextField(
                                    value = bridgeInput,
                                    onValueChange = { bridgeInput = it },
                                    singleLine = true,
                                    label = { Text("نام نود واسط/ایران برای dialer-proxy (اختیاری)") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = hy2ObfsInput,
                                    onValueChange = { hy2ObfsInput = it },
                                    singleLine = true,
                                    label = { Text("رمز Salamander برای Hysteria2 (اختیاری)") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = {
                                        val updated = advCfg.copy(
                                            customBridgeNodeName = bridgeInput.trim(),
                                            hy2SalamanderPassword = hy2ObfsInput.trim()
                                        )
                                        advCfg = updated
                                        AdvancedDisruptionPrefs.save(context, updated)
                                        showMsg("تنظیمات پل (dialer-proxy) و Salamander ذخیره شد.")
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) { Text("ذخیره تنظیمات پل و مبهم‌سازی") }
                            }
                        }

                        // -------------------- تب ۳: اسکنر IP تمیز و Xray Fragment --------------------
                        3 -> {
                            DCard("اسکنر زنده IP تمیز (تست واقعی TLS + SNI + HTTP)") {
                                Button(
                                    enabled = !isScanningIps,
                                    onClick = {
                                        scope.launch {
                                            isScanningIps = true
                                            scannedIps = emptyList()
                                            scanProgress = null
                                            val found = CleanIpScanner.scan(
                                                candidates = CleanIpScanner.generateCandidateIps(48),
                                                verifyHttp = true,
                                                onProgress = { p ->
                                                    scope.launch(Dispatchers.Main.immediate) {
                                                        scanProgress = p
                                                    }
                                                }
                                            )
                                            isScanningIps = false
                                            scannedIps = found
                                            if (found.isNotEmpty()) {
                                                val topIps = found.map { it.ip }
                                                manualIpsText = topIps.joinToString("\n")
                                                val updated = transportCfg.copy(
                                                    cleanIps = topIps,
                                                    activeCleanIpIndex = 0,
                                                    strategy = TransportStrategy.CLEAN_IP_WS_0RTT
                                                )
                                                transportCfg = updated
                                                ModernTransportPrefs.save(context, updated)
                                                val httpCount = found.count { it.httpOk }
                                                showMsg("${found.size} عدد IP تمیز پیدا و ذخیره شد ($httpCount تایید HTTP · سریع‌ترین: ${found.first().ip} / ${found.first().rttMs}ms).")
                                            } else {
                                                showMsg("هیچ IP تمیزی در این دور پاسخ نداد؛ دوباره تست کنید.", true)
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = DGreen, contentColor = Color.Black)
                                ) {
                                    if (isScanningIps) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("در حال اسکن ${scanProgress?.scanned ?: 0}/${scanProgress?.total ?: 48} (پیداشده: ${scanProgress?.foundCount ?: 0})")
                                    } else {
                                        Text("شروع اسکن زنده IP تمیز Cloudflare", fontWeight = FontWeight.Bold)
                                    }
                                }

                                if (scannedIps.isNotEmpty()) {
                                    scannedIps.forEach { item ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "\u2066${item.ip}\u2069",
                                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
                                            )
                                            Text(
                                                text = "${item.rttMs} ms · ${if (item.httpOk) "HTTP+TLS ✓" else "TLS ✓"}",
                                                color = if (item.httpOk) DGreen else DAmber,
                                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
                                            )
                                        }
                                    }
                                }

                                OutlinedTextField(
                                    value = manualIpsText,
                                    onValueChange = { manualIpsText = it },
                                    minLines = 2,
                                    maxLines = 4,
                                    label = { Text("لیست IPهای تمیز (هر خط یک IPv4)") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = {
                                        val parsed = manualIpsText.lineSequence()
                                            .map { it.trim() }
                                            .filter { ModernTransportPrefs.isValidIpv4(it) }
                                            .distinct()
                                            .toList()
                                        val updated = transportCfg.copy(cleanIps = parsed, activeCleanIpIndex = 0)
                                        transportCfg = updated
                                        ModernTransportPrefs.save(context, updated)
                                        showMsg("${parsed.size} عدد IP تمیز ذخیره شد.")
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) { Text("ذخیره لیست IP تمیز") }
                            }

                            DCard("موتور کمکی Xray TLS Fragmentation + UDP Noise") {
                                Text(
                                    text = if (xrayBinaryOk) "وضعیت باینری libxray.so: آماده ✓"
                                    else "وضعیت باینری libxray.so: موجود نیست (برای فعال‌سازی، libxray.so را در jniLibs/arm64-v8a قرار دهید)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (xrayBinaryOk) DGreen else DAmber
                                )
                                DSwitchRow("اتصال خودکار Mihomo به پل Xray Fragment", advCfg.xrayFragmentBridgeEnabled) {
                                    val updated = advCfg.copy(xrayFragmentBridgeEnabled = it)
                                    advCfg = updated
                                    AdvancedDisruptionPrefs.save(context, updated)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    FragmentPreset.entries.forEach { preset ->
                                        DisruptionTabChip(preset.titleFa, xrayCfg.preset == preset) {
                                            xrayCfg = XrayFragmentPrefs.applyPreset(context, preset)
                                            showMsg(XrayFragmentEngine.buildSummary(xrayCfg))
                                        }
                                    }
                                }
                            }
                        }

                        // -------------------- تب ۴: بنچمارک دومرحله‌ای و بازیابی خودکار --------------------
                        4 -> {
                            DCard("بازیابی خودکار هنگام اختلال ناگهانی") {
                                Button(
                                    enabled = masterEnabled && !isRecovering,
                                    onClick = {
                                        scope.launch {
                                            isRecovering = true
                                            val rep = EgressRecoveryEngine.runAutoRecovery(context)
                                            isRecovering = false
                                            showMsg(rep.messageFa, !rep.ok)
                                            if (rep.needsHotReload) {
                                                syncLocalStateFromPrefs()
                                                onHotReloadCore()
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = DAmber, contentColor = Color.Black)
                                ) {
                                    if (isRecovering) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("در حال بررسی خروج واقعی و بازیابی...")
                                    } else {
                                        Text("تست خروج واقعی و بازیابی خودکار سه‌مرحله‌ای", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

                            DCard("بنچمارک دومرحله‌ای سرورها (پینگ، Jitter و Loss)") {
                                Button(
                                    enabled = !isBenchmarking,
                                    onClick = {
                                        scope.launch {
                                            isBenchmarking = true
                                            benchProgress = null
                                            val rep = DisruptionBenchmark.runForGroup(
                                                config = BenchmarkConfig(),
                                                onProgress = { p ->
                                                    scope.launch(Dispatchers.Main.immediate) {
                                                        benchProgress = p
                                                    }
                                                }
                                            )
                                            isBenchmarking = false
                                            benchReport = rep
                                            if (!rep.ok) {
                                                showMsg(rep.error, true)
                                            } else {
                                                showMsg("بنچمارک تمام شد: ${rep.healthyCount} سرور سالم از ${rep.totalCandidates}.")
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    if (isBenchmarking) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("${benchProgress?.stageTitleFa ?: "در حال تست..."} (${benchProgress?.completed ?: 0}/${benchProgress?.total ?: 0})")
                                    } else {
                                        Text("اجرای بنچمارک کامل اختلال")
                                    }
                                }

                                benchReport?.results?.take(10)?.forEach { r ->
                                    val gradeColor = when (r.grade) {
                                        NodeHealthGrade.EXCELLENT, NodeHealthGrade.GOOD -> DGreen
                                        NodeHealthGrade.FAIR -> DAmber
                                        else -> DRed
                                    }
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                onSelectNodeByName(r.name)
                                                showMsg("درخواست سوییچ روی «${r.name}» ارسال شد.")
                                            },
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                                        border = BorderStroke(1.dp, gradeColor.copy(alpha = 0.35f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = r.name,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "Ping: ${if (r.avgMs > 0) "${r.avgMs}ms" else "Timeout"} · Jitter: ${r.jitterMs}ms · Loss: ${r.lossPercent}%",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Text(
                                                text = "${r.score}/100",
                                                color = gradeColor,
                                                style = MaterialTheme.typography.labelLarge.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // -------------------- تب ۵: تنظیمات اختصاصی SlipNet --------------------
                        5 -> {
                            DCard("فعال‌سازی بهینه‌ساز SlipNet / DNS Tunnel") {
                                DSwitchRow("فعال‌سازی حالت SlipNet و پل SLIPNET-BRIDGE", slipCfg.enabled) { enabled ->
                                    val updated = slipCfg.copy(enabled = enabled)
                                    slipCfg = updated
                                    SlipNetPrefs.save(context, updated)
                                    if (enabled && aetherCfg.enabled) {
                                        val disabledAether = aetherCfg.copy(enabled = false)
                                        aetherCfg = disabledAether
                                        AetherPrefs.save(context, disabledAether)
                                        showMsg("SlipNet فعال شد و Aether به‌طور خودکار خاموش شد (جلوگیری از تداخل).")
                                    } else {
                                        showMsg(SlipNetOptimizer.buildSummary(updated))
                                    }
                                }
                                Text(
                                    text = SlipNetOptimizer.buildSummary(slipCfg),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (slipCfg.enabled) DGreen else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            DCard("انتخاب پروفایل پایداری SlipNet") {
                                SlipNetProfile.entries.forEach { prof ->
                                    val selected = slipCfg.profile == prof
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                val updated = slipCfg.copy(profile = prof)
                                                slipCfg = updated
                                                SlipNetPrefs.save(context, updated)
                                                showMsg("پروفایل SlipNet روی «${prof.titleFa}» تنظیم شد.")
                                            },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (selected) DCyan.copy(alpha = 0.14f)
                                        else MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) DCyan else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = prof.titleFa,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (selected) DCyan else MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    text = "MTU ${prof.tunnelMtu} · Timeout ${prof.hevConnectTimeoutMs / 1000}s · QUIC Block: ${if (prof.blockQuicUdp443) "ON" else "OFF"}",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (selected) {
                                                Text("فعال ✓", color = DCyan, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }

                            DCard("پل محلی SOCKS5 و مسیر Resolverها") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = slipHostInput,
                                        onValueChange = { slipHostInput = it },
                                        singleLine = true,
                                        label = { Text("Host پل") },
                                        modifier = Modifier.weight(1.4f)
                                    )
                                    OutlinedTextField(
                                        value = slipPortInput,
                                        onValueChange = { slipPortInput = it.filter { ch -> ch.isDigit() }.take(5) },
                                        singleLine = true,
                                        label = { Text("پورت SOCKS5") },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                DSwitchRow("عبور ترافیک UDP از پل SlipNet", slipCfg.bridgeUdpEnabled) {
                                    val updated = slipCfg.copy(bridgeUdpEnabled = it)
                                    slipCfg = updated
                                    SlipNetPrefs.save(context, updated)
                                }
                                DSwitchRow("عبور مستقیم دامنه‌های ایرانی (.ir)", slipCfg.bypassDomesticIr) {
                                    val updated = slipCfg.copy(bypassDomesticIr = it)
                                    slipCfg = updated
                                    SlipNetPrefs.save(context, updated)
                                }
                                OutlinedTextField(
                                    value = slipResolversInput,
                                    onValueChange = { slipResolversInput = it },
                                    minLines = 3,
                                    maxLines = 5,
                                    label = { Text("لیست Resolverهای Bypass (هر خط یک IPv4)") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = {
                                        val safeHost = slipHostInput.trim().ifBlank { "127.0.0.1" }
                                        val safePort = slipPortInput.toIntOrNull()?.coerceIn(1024, 65535) ?: 1080
                                        val resolvers = slipResolversInput.lineSequence()
                                            .map { it.trim() }
                                            .filter { ModernTransportPrefs.isValidIpv4(it) }
                                            .distinct()
                                            .toList()
                                            .ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
                                        slipHostInput = safeHost
                                        slipPortInput = safePort.toString()
                                        slipResolversInput = resolvers.joinToString("\n")
                                        val updated = slipCfg.copy(
                                            bridgeHost = safeHost,
                                            bridgePort = safePort,
                                            resolverBypassList = resolvers
                                        )
                                        slipCfg = updated
                                        SlipNetPrefs.save(context, updated)
                                        showMsg("تنظیمات SlipNet ذخیره شد (${updated.bridgeHost}:${updated.bridgePort} · ${resolvers.size} resolver).")
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = DGreen, contentColor = Color.Black)
                                ) {
                                    Text("ذخیره تنظیمات پل و Resolverهای SlipNet", fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        // -------------------- تب ۶: تنظیمات اختصاصی Aether --------------------
                        6 -> {
                            DCard("فعال‌سازی بهینه‌ساز Aether (MASQUE / H2 / Tor)") {
                                DSwitchRow("فعال‌سازی حالت Aether و پل AETHER-BRIDGE", aetherCfg.enabled) { enabled ->
                                    val updated = aetherCfg.copy(enabled = enabled)
                                    aetherCfg = updated
                                    AetherPrefs.save(context, updated)
                                    if (enabled && slipCfg.enabled) {
                                        val disabledSlip = slipCfg.copy(enabled = false)
                                        slipCfg = disabledSlip
                                        SlipNetPrefs.save(context, disabledSlip)
                                        showMsg("Aether فعال شد و SlipNet به‌طور خودکار خاموش شد (جلوگیری از تداخل).")
                                    } else {
                                        showMsg(AetherOptimizer.buildSummary(updated))
                                    }
                                }
                                Text(
                                    text = AetherOptimizer.buildSummary(aetherCfg),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (aetherCfg.enabled) DCyan else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            DCard("وارد کردن و بهینه‌سازی خودکار لینک aether://") {
                                OutlinedTextField(
                                    value = aetherUriInput,
                                    onValueChange = { aetherUriInput = it },
                                    minLines = 2,
                                    maxLines = 4,
                                    label = { Text("لینک aether://...") },
                                    placeholder = { Text("aether://162.159.198.207:443?protocol=masque&...") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = {
                                        val parsed = AetherUriParser.importAndOptimize(context, aetherUriInput)
                                        if (parsed != null) {
                                            aetherCfg = AetherPrefs.load(context)
                                            aetherHostInput = aetherCfg.bridgeHost
                                            aetherPortInput = aetherCfg.bridgePort.toString()
                                            aetherEndpointsInput = aetherCfg.endpointBypassList.joinToString("\n")
                                            if (slipCfg.enabled) {
                                                val disabledSlip = slipCfg.copy(enabled = false)
                                                slipCfg = disabledSlip
                                                SlipNetPrefs.save(context, disabledSlip)
                                            }
                                            showMsg(
                                                "لینک «${parsed.name}» تحلیل و اعمال خودکار شد (${parsed.protocol}/${parsed.transport}, tor=${parsed.torMode}). SlipNet غیرفعال شد."
                                            )
                                        } else {
                                            showMsg("لینک aether:// نامعتبر است.", true)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = DCyan, contentColor = Color.Black)
                                ) {
                                    Text("تحلیل و اعمال خودکار لینک Aether", fontWeight = FontWeight.Bold)
                                }
                            }

                            DCard("انتخاب پروفایل پایداری Aether") {
                                AetherProfile.entries.forEach { prof ->
                                    val selected = aetherCfg.profile == prof
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                val updated = aetherCfg.copy(profile = prof)
                                                aetherCfg = updated
                                                AetherPrefs.save(context, updated)
                                                showMsg("پروفایل Aether روی «${prof.titleFa}» تنظیم شد.")
                                            },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (selected) DCyan.copy(alpha = 0.14f)
                                        else MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) DCyan else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = prof.titleFa,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (selected) DCyan else MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    text = "MTU ${prof.tunnelMtu} · Timeout ${prof.hevConnectTimeoutMs / 1000}s · QUIC Block: ${if (prof.blockQuicUdp443) "ON" else "OFF"}",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (selected) {
                                                Text("فعال ✓", color = DCyan, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }

                            DCard("پل محلی SOCKS5 و Bypass اندپوینت‌ها") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = aetherHostInput,
                                        onValueChange = { aetherHostInput = it },
                                        singleLine = true,
                                        label = { Text("Host پل") },
                                        modifier = Modifier.weight(1.4f)
                                    )
                                    OutlinedTextField(
                                        value = aetherPortInput,
                                        onValueChange = { aetherPortInput = it.filter { ch -> ch.isDigit() }.take(5) },
                                        singleLine = true,
                                        label = { Text("پورت SOCKS5") },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                DSwitchRow("عبور ترافیک UDP از پل Aether", aetherCfg.bridgeUdpEnabled) {
                                    val updated = aetherCfg.copy(bridgeUdpEnabled = it)
                                    aetherCfg = updated
                                    AetherPrefs.save(context, updated)
                                }
                                DSwitchRow("عبور مستقیم دامنه‌های ایرانی (.ir)", aetherCfg.bypassDomesticIr) {
                                    val updated = aetherCfg.copy(bypassDomesticIr = it)
                                    aetherCfg = updated
                                    AetherPrefs.save(context, updated)
                                }
                                OutlinedTextField(
                                    value = aetherEndpointsInput,
                                    onValueChange = { aetherEndpointsInput = it },
                                    minLines = 2,
                                    maxLines = 4,
                                    label = { Text("لیست IP اندپوینت‌های Bypass (هر خط یک IPv4)") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = {
                                        val safeHost = aetherHostInput.trim().ifBlank { "127.0.0.1" }
                                        val safePort = aetherPortInput.toIntOrNull()?.coerceIn(1024, 65535) ?: 1081
                                        val endpoints = aetherEndpointsInput.lineSequence()
                                            .map { it.trim() }
                                            .filter { ModernTransportPrefs.isValidIpv4(it) }
                                            .distinct()
                                            .toList()
                                        aetherHostInput = safeHost
                                        aetherPortInput = safePort.toString()
                                        aetherEndpointsInput = endpoints.joinToString("\n")
                                        val updated = aetherCfg.copy(
                                            bridgeHost = safeHost,
                                            bridgePort = safePort,
                                            endpointBypassList = endpoints
                                        )
                                        aetherCfg = updated
                                        AetherPrefs.save(context, updated)
                                        showMsg("تنظیمات Aether ذخیره شد (${updated.bridgeHost}:${updated.bridgePort} · ${endpoints.size} IP bypass).")
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = DGreen, contentColor = Color.Black)
                                ) {
                                    Text("ذخیره تنظیمات پل و Bypass اندپوینت‌ها", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                // دکمه اعمال فوری روی هسته فعال
                Button(
                    enabled = masterEnabled,
                    onClick = {
                        if (VpnState.isConnected) {
                            onHotReloadCore()
                            showMsg("تنظیمات ضد اختلال با موفقیت روی هسته فعال اعمال شد.")
                        } else {
                            showMsg("تنظیمات ذخیره شد و در اتصال بعدی اعمال می‌شود.")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (VpnState.isConnected) DGreen else MaterialTheme.colorScheme.primary,
                        contentColor = if (VpnState.isConnected) Color.Black else MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Text(
                        text = if (VpnState.isConnected) "اعمال فوری روی هسته فعال (Hot Reload)" else "ذخیره تنظیمات ضد اختلال",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun DCard(title: String, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun DSwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun DisruptionTabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}
