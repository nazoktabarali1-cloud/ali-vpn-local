package com.ali.vpn.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ali.vpn.VpnState
import com.ali.vpn.core.BatteryOptimizationHelper
import com.ali.vpn.core.ConfigShareHelper
import com.ali.vpn.core.CoreHealthReport
import com.ali.vpn.core.CoreHealthTelemetry
import com.ali.vpn.core.KeepAliveHelper
import com.ali.vpn.core.NetworkTypeDetector
import com.ali.vpn.core.PingStatsAnalyzer
import com.ali.vpn.core.ResiliencePrefs
import com.ali.vpn.core.SmartNodeSelector
import kotlinx.coroutines.launch

private val SmartGreen = Color(0xFF10B981)
private val SmartAmber = Color(0xFFF59E0B)
private val SmartRed = Color(0xFFEF4444)
private val SmartCyan = Color(0xFF00E5FF)

@Composable
fun SmartUpdateDialog(
    activeProfileName: String,
    activeProfileUrl: String,
    onDismiss: () -> Unit,
    onServerSwitched: (String) -> Unit = {},
    onOpenDisruptionCenter: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isSelecting by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var health by remember { mutableStateOf<CoreHealthReport?>(null) }

    val netInfo = remember { NetworkTypeDetector.getCurrent(context) }
    val keepAlive = remember { KeepAliveHelper.check(context) }
    val activeResProfile = remember { ResiliencePrefs.getProfile(context) }

    LaunchedEffect(Unit) {
        health = CoreHealthTelemetry.collect()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "هوشمندساز Ali VPN",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = onDismiss) {
                        Text("بستن")
                    }
                }

                // ورود مستقیم به مرکز کامل ضد اختلال
                Button(
                    onClick = {
                        onDismiss()
                        onOpenDisruptionCenter()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SmartCyan.copy(alpha = 0.18f),
                        contentColor = SmartCyan
                    ),
                    border = BorderStroke(1.dp, SmartCyan.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "مرکز ضد اختلال (${activeResProfile.titleFa})",
                        fontWeight = FontWeight.Bold
                    )
                }

                // کارت وضعیت شبکه و هسته
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SmartRow("شبکه فعلی", netInfo.labelFa, if (netInfo.hasInternet) SmartGreen else SmartRed)
                        health?.let { h ->
                            SmartRow(
                                "کنترلر Mihomo",
                                if (h.coreReachable) "آنلاین (${h.coreLatencyMs} ms)" else "آفلاین",
                                if (h.coreReachable) SmartGreen else SmartRed
                            )
                            SmartRow("مصرف حافظه", "${h.usedMemoryMb} / ${h.maxMemoryMb} MB", MaterialTheme.colorScheme.primary)
                            SmartRow("مدت اتصال", PingStatsAnalyzer.formatUptime(h.uptimeSec), MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }

                // وضعیت پایداری پس‌زمینه
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("سلامت پس‌زمینه و باتری", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        SmartRow(
                            "معافیت بهینه‌سازی باتری",
                            if (keepAlive.isBatteryExempt) "فعال ✓" else "غیرفعال ⚠",
                            if (keepAlive.isBatteryExempt) SmartGreen else SmartAmber
                        )
                        SmartRow(
                            "Battery Saver",
                            if (keepAlive.isBatterySaverOn) "روشن ⚠" else "خاموش",
                            if (keepAlive.isBatterySaverOn) SmartAmber else SmartGreen
                        )
                        SmartRow(
                            "Data Saver",
                            if (keepAlive.isDataSaverOn) "روشن ⚠" else "خاموش",
                            if (keepAlive.isDataSaverOn) SmartAmber else SmartGreen
                        )
                        if (!keepAlive.isBatteryExempt) {
                            Button(
                                onClick = { BatteryOptimizationHelper.requestIgnore(context) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("معاف کردن برنامه از محدودیت باتری")
                            }
                        }
                    }
                }

                if (!statusText.isNullOrBlank()) {
                    val c = if (statusError) SmartRed else SmartGreen
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = c.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, c.copy(alpha = 0.35f))
                    ) {
                        Text(
                            text = statusText!!,
                            style = MaterialTheme.typography.labelMedium,
                            color = c,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                // انتخاب خودکار سریع‌ترین سرور
                Button(
                    enabled = !isSelecting,
                    onClick = {
                        scope.launch {
                            isSelecting = true
                            statusText = "در حال تست موازی سرورها..."
                            statusError = false
                            val res = SmartNodeSelector.pickAndSwitchBest()
                            isSelecting = false
                            statusText = res.message
                            statusError = !res.ok
                            if (res.ok) {
                                onServerSwitched(res.selectedName)
                            }
                            health = CoreHealthTelemetry.collect()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SmartGreen,
                        contentColor = Color.Black
                    )
                ) {
                    if (isSelecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.Black
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text("پیدا کردن و سوییچ به سریع‌ترین سرور", fontWeight = FontWeight.Bold)
                }

                // اشتراک‌گذاری سریع پروفایل فعال
                Button(
                    enabled = activeProfileUrl.isNotBlank(),
                    onClick = {
                        val deepLink = ConfigShareHelper.buildDeepLink(
                            name = activeProfileName.ifBlank { "Ali VPN" },
                            url = activeProfileUrl
                        )
                        ConfigShareHelper.shareText(
                            context = context,
                            title = "Ali VPN Profile",
                            content = "پروفایل Ali VPN ($activeProfileName):\n$activeProfileUrl\n\nلینک ایمپورت مستقیم:\n$deepLink"
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("اشتراک‌گذاری سریع پروفایل فعال")
                }

                // دکمه بروزرسانی وضعیت
                Button(
                    onClick = {
                        scope.launch {
                            health = CoreHealthTelemetry.collect()
                            statusText = if (VpnState.isConnected) "وضعیت هسته بروزرسانی شد." else "VPN آفلاین است."
                            statusError = !VpnState.isConnected
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                ) {
                    Text("بروزرسانی گزارش سلامت")
                }
            }
        }
    }
}

@Composable
private fun SmartRow(label: String, value: String, valueColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold
            ),
            color = valueColor
        )
    }
}
