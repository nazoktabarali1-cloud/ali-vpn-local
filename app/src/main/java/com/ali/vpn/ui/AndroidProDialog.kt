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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ali.vpn.VpnState
import com.ali.vpn.core.ActiveConnectionUi
import com.ali.vpn.core.AppPinLockManager
import com.ali.vpn.core.AutoDisconnectTimer
import com.ali.vpn.core.BackupRestoreManager
import com.ali.vpn.core.BatteryOptimizationHelper
import com.ali.vpn.core.GeoDataUpdater
import com.ali.vpn.core.LanShareInfo
import com.ali.vpn.core.LogAnalyzer
import com.ali.vpn.core.ModePresets
import com.ali.vpn.core.SecurityVault
import com.ali.vpn.core.SpeedTestRunner
import com.ali.vpn.core.TrafficMonitor
import kotlinx.coroutines.launch

private val ProGreen = Color(0xFF10B981)
private val ProRed = Color(0xFFEF4444)
private val ProAmber = Color(0xFFF59E0B)

@Composable
fun AndroidProDialog(
    onDismiss: () -> Unit,
    onSettingsUpdated: () -> Unit = {}
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    var tab by remember { mutableStateOf(0) } // 0: Tools, 1: Conns, 2: Presets, 3: Security/PIN
    var busy by remember { mutableStateOf(false) }
    var banner by remember { mutableStateOf<String?>(null) }
    var bannerError by remember { mutableStateOf(false) }

    var connections by remember { mutableStateOf<List<ActiveConnectionUi>>(emptyList()) }
    var vaultPassword by remember { mutableStateOf("") }
    var pinInput by remember { mutableStateOf("") }
    var pinEnabled by remember { mutableStateOf(AppPinLockManager.isEnabled(context)) }
    val batteryIgnored = remember(tab) { BatteryOptimizationHelper.isIgnoringOptimizations(context) }

    fun msg(text: String, isError: Boolean = false) {
        banner = text
        bannerError = isError
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.86f),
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
                    Text(
                        text = if (isRtl) "امکانات حرفه‌ای (Pro)" else "Pro Features",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = onDismiss) { Text(if (isRtl) "بستن" else "Close") }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ProChip(if (isRtl) "ابزارها" else "Tools", tab == 0) { tab = 0 }
                    ProChip(if (isRtl) "اتصالات زنده" else "Connections", tab == 1) { tab = 1 }
                    ProChip(if (isRtl) "حالت‌های آماده" else "Presets", tab == 2) { tab = 2 }
                    ProChip(if (isRtl) "امنیت و باتری" else "Security", tab == 3) { tab = 3 }
                }

                if (!banner.isNullOrBlank()) {
                    val c = if (bannerError) ProRed else ProGreen
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = c.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, c.copy(alpha = 0.35f))
                    ) {
                        Text(
                            text = banner!!,
                            style = MaterialTheme.typography.labelMedium,
                            color = c,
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
                        0 -> {
                            ProCard(if (isRtl) "تست سرعت و تحلیل" else "Speed & Diagnostics") {
                                Button(
                                    enabled = !busy,
                                    onClick = {
                                        if (!VpnState.isConnected) {
                                            msg("ابتدا VPN را متصل کنید.", true); return@Button
                                        }
                                        scope.launch {
                                            busy = true
                                            val res = SpeedTestRunner.runDownloadTest()
                                            busy = false
                                            if (res.ok) msg("سرعت دانلود: ${res.mbps} Mbps (${res.durationMs} ms)")
                                            else msg("خطا در تست سرعت: ${res.error}", true)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    if (busy) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(8.dp))
                                    }
                                    Text(if (isRtl) "تست سرعت دانلود (Mbps)" else "Run Speed Test")
                                }

                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            val audit = SecurityVault.runAudit(context)
                                            val warns = audit.checks.count { it.level == "warn" }
                                            msg("امتیاز امنیت: ${audit.score}/100 ($warns هشدار)", warns > 0)
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp)
                                    ) { Text(if (isRtl) "ممیزی امنیت" else "Audit") }

                                    Button(
                                        onClick = {
                                            val findings = LogAnalyzer.analyze(VpnState.getLogsText())
                                            if (findings.isEmpty()) msg("خطای خاصی در لاگ فعلی دیده نشد.")
                                            else msg(findings.joinToString("\n") { "• ${it.hintFa} (${it.count}x)" }, true)
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp)
                                    ) { Text(if (isRtl) "تحلیل لاگ" else "Log Check") }
                                }

                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        enabled = !busy,
                                        onClick = {
                                            scope.launch {
                                                busy = true
                                                val list = GeoDataUpdater.updateAll(context)
                                                busy = false
                                                val okCount = list.count { it.ok }
                                                msg("آپدیت GeoData: $okCount از ${list.size} موفق", okCount == 0)
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp)
                                    ) { Text("Update Geo") }

                                    Button(
                                        onClick = {
                                            val eps = LanShareInfo.getLocalEndpoints()
                                            if (eps.isEmpty()) msg("آدرس LAN پیدا نشد.", true)
                                            else msg("آدرس پروکسی LAN:\n" + eps.joinToString("\n"))
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp)
                                    ) { Text("LAN IP") }
                                }
                            }

                            ProCard(if (isRtl) "تایمر قطع خودکار (Sleep Timer)" else "Sleep Timer") {
                                val rem = AutoDisconnectTimer.remainingSeconds()
                                if (rem > 0) {
                                    Text("زمان باقی‌مانده: $rem ثانیه", color = ProAmber, style = MaterialTheme.typography.labelMedium)
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = {
                                        AutoDisconnectTimer.start(context, scope, 30)
                                        msg("تایمر قطع برای ۳۰ دقیقه فعال شد.")
                                    }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("30 min") }

                                    Button(onClick = {
                                        AutoDisconnectTimer.start(context, scope, 60)
                                        msg("تایمر قطع برای ۶۰ دقیقه فعال شد.")
                                    }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("60 min") }

                                    Button(
                                        onClick = {
                                            AutoDisconnectTimer.cancel()
                                            msg("تایمر لغو شد.")
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = ProRed.copy(alpha = 0.16f), contentColor = ProRed)
                                    ) { Text(if (isRtl) "لغو" else "Cancel") }
                                }
                            }
                        }

                        1 -> {
                            ProCard(if (isRtl) "اتصالات باز Mihomo" else "Active Connections") {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = {
                                        scope.launch {
                                            val snap = TrafficMonitor.fetchSnapshot()
                                            if (snap.ok) {
                                                connections = snap.connections
                                                msg("${snap.activeCount} اتصال فعال پیدا شد.")
                                            } else {
                                                msg(snap.error, true)
                                            }
                                        }
                                    }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text(if (isRtl) "بروزرسانی" else "Refresh") }

                                    Button(
                                        onClick = {
                                            scope.launch {
                                                TrafficMonitor.closeAll()
                                                connections = emptyList()
                                                msg("تمام اتصالات باز بسته شدند.")
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = ProRed.copy(alpha = 0.16f), contentColor = ProRed)
                                    ) { Text(if (isRtl) "بستن همه" else "Close All") }
                                }
                            }

                            connections.forEach { c ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "\u2066${c.host}:${c.port}\u2069",
                                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${c.network.uppercase()} · ${c.rule}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        TextButton(onClick = {
                                            scope.launch {
                                                TrafficMonitor.closeConnection(c.id)
                                                connections = connections.filterNot { it.id == c.id }
                                            }
                                        }) { Text("بستن", color = ProRed) }
                                    }
                                }
                            }
                        }

                        2 -> {
                            ProCard(if (isRtl) "حالت‌های آماده (Mode Presets)" else "Configuration Presets") {
                                ModePresets.all.forEach { preset ->
                                    Button(
                                        onClick = {
                                            ModePresets.apply(context, preset)
                                            onSettingsUpdated()
                                            msg("حالت «${preset.titleFa}» اعمال شد (در اتصال بعدی فعال می‌شود).")
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text(preset.titleFa)
                                    }
                                }
                            }
                        }

                        3 -> {
                            ProCard(if (isRtl) "پایداری پس‌زمینه (باتری / شیائومی)" else "Battery Optimization") {
                                Text(
                                    text = if (batteryIgnored) "وضعیت: معاف از بهینه‌سازی باتری (پیشنهادی)"
                                    else "وضعیت: بهینه‌سازی باتری فعال است (ممکن است سرویس قطع شود)",
                                    color = if (batteryIgnored) ProGreen else ProAmber,
                                    style = MaterialTheme.typography.labelMedium
                                )
                                Button(
                                    onClick = { BatteryOptimizationHelper.requestIgnore(context) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) { Text(if (isRtl) "درخواست معافیت باتری" else "Exempt Battery Optimization") }
                            }

                            ProCard(if (isRtl) "بکاپ رمزنگاری‌شده (AES-256-GCM)" else "Encrypted Backup Vault") {
                                OutlinedTextField(
                                    value = vaultPassword,
                                    onValueChange = { vaultPassword = it },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    label = { Text(if (isRtl) "رمز عبور بکاپ (حداقل ۴ کاراکتر)" else "Vault Password") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            runCatching {
                                                val raw = BackupRestoreManager.exportJson(context)
                                                val enc = SecurityVault.encryptBackup(raw, vaultPassword)
                                                clipboard.setText(AnnotatedString(enc))
                                            }.onSuccess {
                                                msg("بکاپ رمزنگاری‌شده در کلیپ‌بورد کپی شد.")
                                            }.onFailure { msg(it.message ?: "Error", true) }
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp)
                                    ) { Text(if (isRtl) "رمزنگاری و کپی" else "Encrypt") }

                                    Button(
                                        onClick = {
                                            runCatching {
                                                val clip = clipboard.getText()?.text.orEmpty()
                                                val plain = SecurityVault.decryptBackup(clip, vaultPassword)
                                                BackupRestoreManager.importJson(context, plain).getOrThrow()
                                            }.onSuccess { count ->
                                                onSettingsUpdated()
                                                msg("بازیابی امن انجام شد ($count اشتراک).")
                                            }.onFailure { msg(it.message ?: "Invalid vault/password", true) }
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = ProGreen, contentColor = Color.Black)
                                    ) { Text(if (isRtl) "بازگشایی بکاپ" else "Decrypt") }
                                }
                            }

                            ProCard(if (isRtl) "قفل PIN برنامه" else "App PIN Lock") {
                                OutlinedTextField(
                                    value = pinInput,
                                    onValueChange = { pinInput = it.filter { ch -> ch.isDigit() }.take(8) },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    label = { Text(if (isRtl) "PIN عددی (۴ تا ۸ رقم)" else "4-8 digit PIN") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            runCatching { AppPinLockManager.setPin(context, pinInput) }
                                                .onSuccess {
                                                    pinEnabled = true
                                                    pinInput = ""
                                                    msg("قفل PIN فعال شد.")
                                                }.onFailure { msg(it.message ?: "Error", true) }
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp)
                                    ) { Text(if (isRtl) "ذخیره PIN" else "Set PIN") }

                                    if (pinEnabled) {
                                        Button(
                                            onClick = {
                                                AppPinLockManager.disable(context)
                                                pinEnabled = false
                                                msg("قفل PIN غیرفعال شد.")
                                            },
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = ProRed.copy(alpha = 0.16f), contentColor = ProRed)
                                        ) { Text(if (isRtl) "حذف قفل" else "Disable") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProCard(title: String, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun ProChip(label: String, selected: Boolean, onClick: () -> Unit) {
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
