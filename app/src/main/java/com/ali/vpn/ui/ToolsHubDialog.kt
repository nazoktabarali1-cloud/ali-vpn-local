package com.ali.vpn.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ali.vpn.VpnState
import com.ali.vpn.core.AdvancedVpnPrefs
import com.ali.vpn.core.BackupRestoreManager
import com.ali.vpn.core.ConnectionStatsTracker
import com.ali.vpn.core.CustomRoutingRule
import com.ali.vpn.core.DataQuotaGuard
import com.ali.vpn.core.RoutingRulesManager
import com.ali.vpn.core.RuleAction
import com.ali.vpn.core.RuleMatchType
import com.ali.vpn.net.DiagnosticStepResult
import com.ali.vpn.net.NetworkDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

private val HubGreen = Color(0xFF10B981)
private val HubRed = Color(0xFFEF4444)

@Composable
fun ToolsHubDialog(
    onDismiss: () -> Unit,
    onBackupRestored: () -> Unit = {}
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    var selectedTab by remember { mutableStateOf(0) } // 0: Stats/Mode, 1: Rules, 2: Diag/Backup, 3: Advanced
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    var rules by remember { mutableStateOf(RoutingRulesManager.load(context)) }
    var rulePattern by remember { mutableStateOf("") }
    var ruleType by remember { mutableStateOf(RuleMatchType.DOMAIN_SUFFIX) }
    var ruleAction by remember { mutableStateOf(RuleAction.DIRECT) }

    var diagResults by remember { mutableStateOf<List<DiagnosticStepResult>>(emptyList()) }
    var isRunningDiag by remember { mutableStateOf(false) }

    var quotaCfg by remember { mutableStateOf(DataQuotaGuard.load(context)) }
    var quotaLimitText by remember { mutableStateOf(quotaCfg.dailyLimitMb.toString()) }

    var advPrefs by remember { mutableStateOf(AdvancedVpnPrefs.load(context)) }
    var mtuText by remember { mutableStateOf(advPrefs.mtu.toString()) }

    val history = remember(selectedTab) { ConnectionStatsTracker.getHistory(context).take(7) }
    val todayStats = remember(selectedTab) { ConnectionStatsTracker.getToday(context) }

    fun setStatus(msg: String, isError: Boolean = false) {
        statusBanner = msg
        statusIsError = isError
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
                        text = if (isRtl) "ابزارها و امکانات پیشرفته" else "Tools & Advanced",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = onDismiss) {
                        Text(if (isRtl) "بستن" else "Close")
                    }
                }

                // تب‌های بالا
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HubTabChip(if (isRtl) "مصرف و مود" else "Stats", selectedTab == 0) { selectedTab = 0 }
                    HubTabChip(if (isRtl) "قوانین" else "Rules", selectedTab == 1) { selectedTab = 1 }
                    HubTabChip(if (isRtl) "عیب‌یابی و بکاپ" else "Diag", selectedTab == 2) { selectedTab = 2 }
                    HubTabChip(if (isRtl) "پیشرفته" else "Core", selectedTab == 3) { selectedTab = 3 }
                }

                if (!statusBanner.isNullOrBlank()) {
                    val color = if (statusIsError) HubRed else HubGreen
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
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (selectedTab) {
                        0 -> {
                            // سوییچر Rule / Global / Direct
                            HubCard(if (isRtl) "حالت مسیریابی هسته" else "Routing Mode") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    listOf("rule", "global", "direct").forEach { mode ->
                                        HubActionChip(
                                            label = mode.uppercase(Locale.US),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            if (!VpnState.isConnected) {
                                                setStatus(
                                                    if (isRtl) "ابتدا VPN را متصل کنید." else "Connect VPN first.",
                                                    isError = true
                                                )
                                            } else {
                                                scope.launch {
                                                    val (code, _) = withContext(Dispatchers.IO) {
                                                        VpnState.mihomoApi(
                                                            "PATCH",
                                                            "/configs",
                                                            JSONObject().put("mode", mode).toString(),
                                                            4000
                                                        )
                                                    }
                                                    if (code in 200..299) {
                                                        setStatus(
                                                            if (isRtl) "مود روی ${mode.uppercase(Locale.US)} تنظیم شد."
                                                            else "Mode set to ${mode.uppercase(Locale.US)}."
                                                        )
                                                    } else {
                                                        setStatus(
                                                            if (isRtl) "خطا در تغییر مود ($code)"
                                                            else "Mode switch failed ($code)",
                                                            isError = true
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // آمار مصرف روزانه و نمودار ۷ روزه
                            HubCard(if (isRtl) "آمار مصرف (۷ روز اخیر)" else "Traffic (Last 7 Days)") {
                                Text(
                                    text = (if (isRtl) "امروز: " else "Today: ") +
                                        "\u2066${formatMb(todayStats.totalBytes)}\u2069",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                val peak = (history.maxOfOrNull { it.totalBytes } ?: 1L).coerceAtLeast(1L)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(84.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.Bottom
                                ) {
                                    history.reversed().forEach { rec ->
                                        val ratio = (rec.totalBytes.toFloat() / peak.toFloat()).coerceIn(0.08f, 1f)
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Bottom
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height((60 * ratio).dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.72f))
                                            )
                                            Spacer(modifier = Modifier.height(3.dp))
                                            Text(
                                                text = rec.date.takeLast(2),
                                                fontSize = 10.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }

                            // سقف مصرف روزانه
                            HubCard(if (isRtl) "سقف مصرف روزانه (Quota Guard)" else "Daily Data Quota") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        if (isRtl) "فعال‌سازی سقف مصرف" else "Enable daily limit",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Switch(
                                        checked = quotaCfg.enabled,
                                        onCheckedChange = {
                                            val updated = quotaCfg.copy(enabled = it)
                                            quotaCfg = updated
                                            DataQuotaGuard.save(context, updated)
                                        }
                                    )
                                }
                                OutlinedTextField(
                                    value = quotaLimitText,
                                    onValueChange = { quotaLimitText = it.filter { ch -> ch.isDigit() } },
                                    singleLine = true,
                                    label = { Text(if (isRtl) "حد مجاز روزانه (MB)" else "Daily limit (MB)") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = {
                                        val mb = quotaLimitText.toLongOrNull()?.coerceAtLeast(50L) ?: 2048L
                                        val updated = quotaCfg.copy(dailyLimitMb = mb)
                                        quotaCfg = updated
                                        DataQuotaGuard.save(context, updated)
                                        setStatus(if (isRtl) "سقف مصرف ذخیره شد." else "Quota saved.")
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(if (isRtl) "ذخیره سقف مصرف" else "Save Quota")
                                }
                            }
                        }

                        1 -> {
                            // افزودن قانون سفارشی
                            HubCard(if (isRtl) "افزودن قانون مسیریابی" else "Add Routing Rule") {
                                OutlinedTextField(
                                    value = rulePattern,
                                    onValueChange = { rulePattern = it },
                                    singleLine = true,
                                    label = { Text(if (isRtl) "دامنه یا IP (مثلاً ir یا 192.168.1.0/24)" else "Domain or IP-CIDR") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(RuleAction.DIRECT, RuleAction.PROXY, RuleAction.REJECT).forEach { act ->
                                        HubTabChip(act.name, ruleAction == act) { ruleAction = act }
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    RuleMatchType.entries.forEach { t ->
                                        HubTabChip(t.clashKey, ruleType == t) { ruleType = t }
                                    }
                                }
                                Button(
                                    onClick = {
                                        val clean = rulePattern.trim()
                                        if (clean.isEmpty()) {
                                            setStatus(if (isRtl) "مقدار دامنه یا IP را وارد کنید." else "Enter a pattern.", true)
                                            return@Button
                                        }
                                        rules = RoutingRulesManager.addRule(
                                            context,
                                            CustomRoutingRule(
                                                matchType = ruleType,
                                                pattern = clean,
                                                action = ruleAction
                                            )
                                        )
                                        rulePattern = ""
                                        setStatus(if (isRtl) "قانون اضافه شد (در اتصال بعدی اعمال می‌شود)." else "Rule added.")
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(if (isRtl) "افزودن قانون" else "Add Rule")
                                }
                            }

                            rules.forEach { r ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "\u2066${r.toClashRuleLine()}\u2069",
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        TextButton(
                                            onClick = { rules = RoutingRulesManager.removeRule(context, r.id) }
                                        ) {
                                            Text(if (isRtl) "حذف" else "Delete", color = HubRed)
                                        }
                                    }
                                }
                            }
                        }

                        2 -> {
                            // عیب‌یابی شبکه
                            HubCard(if (isRtl) "تست عیب‌یابی شبکه" else "Network Diagnostics") {
                                Button(
                                    enabled = !isRunningDiag,
                                    onClick = {
                                        scope.launch {
                                            isRunningDiag = true
                                            diagResults = NetworkDiagnostics.runFullCheck(
                                                proxyPort = VpnState.MIXED_PORT,
                                                controllerPort = VpnState.CONTROLLER_PORT
                                            )
                                            isRunningDiag = false
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    if (isRunningDiag) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(8.dp))
                                    }
                                    Text(if (isRtl) "اجرای تست کامل" else "Run Full Check")
                                }

                                diagResults.forEach { step ->
                                    val c = if (step.ok) HubGreen else HubRed
                                    Text(
                                        text = "${if (step.ok) "✓" else "✕"} ${step.name}: ${step.detail}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = c
                                    )
                                }
                            }

                            // پشتیبان‌گیری و بازیابی محلی
                            HubCard(if (isRtl) "پشتیبان‌گیری محلی (JSON)" else "Local Backup (JSON)") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            val json = BackupRestoreManager.exportJson(context)
                                            clipboard.setText(AnnotatedString(json))
                                            setStatus(if (isRtl) "بکاپ JSON در کلیپ‌بورد کپی شد." else "Backup copied to clipboard.")
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text(if (isRtl) "کپی بکاپ" else "Export")
                                    }
                                    Button(
                                        onClick = {
                                            val clip = clipboard.getText()?.text.orEmpty()
                                            val res = BackupRestoreManager.importJson(context, clip)
                                            res.onSuccess { count ->
                                                onBackupRestored()
                                                setStatus(if (isRtl) "بازیابی انجام شد ($count اشتراک)." else "Restored $count profiles.")
                                            }.onFailure { err ->
                                                setStatus(err.message ?: "Invalid JSON", true)
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = HubGreen, contentColor = Color.Black)
                                    ) {
                                        Text(if (isRtl) "بازیابی از کلیپ‌بورد" else "Import")
                                    }
                                }
                            }
                        }

                        3 -> {
                            HubCard(if (isRtl) "تنظیمات پیشرفته هسته و سیستم" else "Core & System") {
                                OutlinedTextField(
                                    value = mtuText,
                                    onValueChange = { mtuText = it.filter { ch -> ch.isDigit() } },
                                    singleLine = true,
                                    label = { Text("MTU (1280 - 9000)") },
                                    modifier = Modifier.fillMaxWidth()
                                )

                                HubSwitchRow(
                                    title = if (isRtl) "اتصال خودکار پس از روشن شدن گوشی" else "Auto-connect on Boot",
                                    checked = advPrefs.autoConnectOnBoot
                                ) {
                                    advPrefs = advPrefs.copy(autoConnectOnBoot = it)
                                    AdvancedVpnPrefs.save(context, advPrefs)
                                }

                                HubSwitchRow(
                                    title = if (isRtl) "تغییر خودکار سرور هنگام قطع (Smart Failover)" else "Smart Failover",
                                    checked = advPrefs.smartFailoverEnabled
                                ) {
                                    advPrefs = advPrefs.copy(smartFailoverEnabled = it)
                                    AdvancedVpnPrefs.save(context, advPrefs)
                                }

                                HubSwitchRow(
                                    title = if (isRtl) "حالت تست بدون TUN (فقط پروکسی)" else "Proxy-Only Test Mode",
                                    checked = advPrefs.proxyOnly
                                ) {
                                    advPrefs = advPrefs.copy(proxyOnly = it)
                                    AdvancedVpnPrefs.save(context, advPrefs)
                                }

                                Button(
                                    onClick = {
                                        val mtu = mtuText.toIntOrNull()?.coerceIn(1280, 9000) ?: 1500
                                        advPrefs = advPrefs.copy(mtu = mtu)
                                        AdvancedVpnPrefs.save(context, advPrefs)
                                        setStatus(if (isRtl) "MTU و تنظیمات پیشرفته ذخیره شد." else "Saved.")
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(if (isRtl) "ذخیره تنظیمات" else "Save")
                                }

                                Button(
                                    onClick = { AdvancedVpnPrefs.openSystemVpnSettings(context) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                        contentColor = MaterialTheme.colorScheme.onSurface
                                    )
                                ) {
                                    Text(if (isRtl) "تنظیمات Kill Switch / Always-On اندروید" else "Open Kill Switch Settings")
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
private fun HubCard(title: String, content: @Composable () -> Unit) {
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
private fun HubTabChip(label: String, selected: Boolean, onClick: () -> Unit) {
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

@Composable
private fun HubActionChip(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
    ) {
        Box(modifier = Modifier.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun HubSwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private fun formatMb(bytes: Long): String {
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return if (mb >= 1024.0) String.format(Locale.US, "%.2f GB", mb / 1024.0)
    else String.format(Locale.US, "%.1f MB", mb)
}
