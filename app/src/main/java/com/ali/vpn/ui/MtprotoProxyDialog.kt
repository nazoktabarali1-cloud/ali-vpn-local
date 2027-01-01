package com.ali.vpn.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ali.vpn.core.MtprotoProxyItem
import com.ali.vpn.core.MtprotoProxyManager
import com.ali.vpn.core.MtprotoProxyStore
import kotlinx.coroutines.launch

private val MtCyan = Color(0xFF00E5FF)
private val MtGreen = Color(0xFF10B981)
private val MtAmber = Color(0xFFF59E0B)
private val MtRed = Color(0xFFEF4444)

@Composable
fun MtprotoProxyDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var proxies by remember { mutableStateOf(MtprotoProxyStore.loadAll(context)) }
    var inputLink by remember { mutableStateOf("") }
    var inputLabel by remember { mutableStateOf("") }
    var isTestingAll by remember { mutableStateOf(false) }
    var testingIds by remember { mutableStateOf(setOf<String>()) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    fun showStatus(msg: String, isErr: Boolean = false) {
        statusText = msg
        statusIsError = isErr
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.86f),
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF05080D),
            border = BorderStroke(1.dp, MtCyan.copy(alpha = 0.35f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // هدر
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "پروکسی MTProto تلگرام",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "اتصال مستقیم فقط برای تلگرام · ${proxies.size} پروکسی ذخیره‌شده",
                            style = MaterialTheme.typography.labelSmall,
                            color = MtCyan
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text("بستن", color = Color.LightGray)
                    }
                }

                // پیام وضعیت
                statusText?.let { msg ->
                    val c = if (statusIsError) MtRed else MtGreen
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = c.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, c.copy(alpha = 0.35f))
                    ) {
                        Text(
                            text = msg,
                            color = c,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                // محتوای اسکرول‌شونده
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // کارت افزودن پروکسی
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFF0A111A),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.1f))
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = inputLink,
                                onValueChange = { inputLink = it },
                                minLines = 2,
                                maxLines = 4,
                                label = { Text("لینک tg://proxy یا https://t.me/proxy (تکی یا چندتایی)") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = inputLabel,
                                onValueChange = { inputLabel = it },
                                singleLine = true,
                                label = { Text("نام دلخواه (اختیاری)") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val clip = MtprotoProxyManager.readClipboardText(context)
                                        val parsed = MtprotoProxyManager.parseBatch(clip, inputLabel)
                                        if (parsed.isNotEmpty()) {
                                            val (updated, added) = MtprotoProxyStore.addUnique(context, parsed)
                                            proxies = updated
                                            showStatus("$added پروکسی جدید از کلیپ‌بورد اضافه شد.")
                                        } else {
                                            showStatus("لینک معتبر MTProto در کلیپ‌بورد پیدا نشد.", true)
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("از کلیپ‌بورد")
                                }
                                Button(
                                    onClick = {
                                        val parsed = MtprotoProxyManager.parseBatch(inputLink, inputLabel)
                                        if (parsed.isNotEmpty()) {
                                            val (updated, added) = MtprotoProxyStore.addUnique(context, parsed)
                                            proxies = updated
                                            inputLink = ""
                                            inputLabel = ""
                                            showStatus("$added پروکسی جدید ذخیره شد.")
                                        } else {
                                            showStatus("فرمت لینک MTProto معتبر نیست.", true)
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MtCyan,
                                        contentColor = Color.Black
                                    )
                                ) {
                                    Text("افزودن", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    // نوار اکشن گروهی
                    if (proxies.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                enabled = !isTestingAll,
                                onClick = {
                                    scope.launch {
                                        isTestingAll = true
                                        testingIds = proxies.map { it.id }.toSet()
                                        val sorted = MtprotoProxyManager.testAllAndSort(
                                            context = context,
                                            items = proxies,
                                            onItemTested = { item ->
                                                proxies = proxies.map { if (it.id == item.id) item else it }
                                                testingIds = testingIds - item.id
                                            }
                                        )
                                        proxies = sorted
                                        isTestingAll = false
                                        testingIds = emptySet()
                                        val okCount = sorted.count { (it.pingMs ?: -1) > 0 }
                                        showStatus("تست انجام شد ($okCount پروکسی سالم از ${sorted.size}).")
                                    }
                                },
                                modifier = Modifier.weight(1.4f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MtGreen,
                                    contentColor = Color.Black
                                )
                            ) {
                                if (isTestingAll) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.Black
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("در حال تست...")
                                } else {
                                    Text("تست همه و مرتب‌سازی", fontWeight = FontWeight.Bold)
                                }
                            }

                            val fastest = proxies.firstOrNull { (it.pingMs ?: -1) > 0 } ?: proxies.first()
                            Button(
                                onClick = {
                                    val ok = MtprotoProxyManager.activateInTelegram(context, fastest)
                                    if (!ok) showStatus("تلگرام روی گوشی پیدا نشد.", true)
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MtCyan,
                                    contentColor = Color.Black
                                )
                            ) {
                                Text("اتصال سریعترین", fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                        }
                    }

                    // لیست پروکسی‌ها
                    if (proxies.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = Color(0xFF0A111A)
                        ) {
                            Text(
                                text = "هنوز پروکسی MTProto اضافه نشده است. یک لینک tg://proxy یا https://t.me/proxy وارد یا از کلیپ‌بورد اضافه کن.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.Gray,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    } else {
                        proxies.forEach { item ->
                            val isTesting = item.id in testingIds
                            val pingColor = when {
                                item.pingMs == null -> Color.Gray
                                item.pingMs > 0 && item.pingMs <= 220 -> MtGreen
                                item.pingMs > 220 -> MtAmber
                                else -> MtRed
                            }
                            val pingLabel = when {
                                isTesting -> "..."
                                item.pingMs == null -> "-- ms"
                                item.pingMs > 0 -> "${item.pingMs} ms"
                                else -> "Timeout"
                            }

                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0xFF0A111A),
                                border = BorderStroke(1.dp, pingColor.copy(alpha = 0.28f))
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.displayTitle,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "\u2066${item.server}:${item.port}\u2069 · ${item.secretTag}",
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                color = Color.LightGray
                                            )
                                        }
                                        Text(
                                            text = pingLabel,
                                            color = pingColor,
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold
                                            )
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Button(
                                            onClick = {
                                                val ok = MtprotoProxyManager.activateInTelegram(context, item)
                                                if (!ok) showStatus("تلگرام روی گوشی پیدا نشد.", true)
                                            },
                                            modifier = Modifier.weight(1.2f),
                                            shape = RoundedCornerShape(10.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MtCyan,
                                                contentColor = Color.Black
                                            )
                                        ) {
                                            Text("فعال در تلگرام", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            enabled = !isTesting && !isTestingAll,
                                            onClick = {
                                                scope.launch {
                                                    testingIds = testingIds + item.id
                                                    val ms = MtprotoProxyManager.testSinglePing(context, item)
                                                    val updatedList = proxies.map {
                                                        if (it.id == item.id) {
                                                            it.copy(pingMs = ms, lastTestedAtMs = System.currentTimeMillis())
                                                        } else it
                                                    }
                                                    proxies = updatedList
                                                    MtprotoProxyStore.saveAll(context, updatedList)
                                                    testingIds = testingIds - item.id
                                                }
                                            },
                                            modifier = Modifier.weight(0.75f),
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Text("پینگ", style = MaterialTheme.typography.labelSmall)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                MtprotoProxyManager.copyToClipboard(context, item)
                                                showStatus("لینک پروکسی کپی شد.")
                                            },
                                            modifier = Modifier.weight(0.75f),
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Text("کپی", style = MaterialTheme.typography.labelSmall)
                                        }
                                        TextButton(
                                            onClick = {
                                                proxies = MtprotoProxyStore.deleteById(context, item.id)
                                            }
                                        ) {
                                            Text("حذف", color = MtRed, style = MaterialTheme.typography.labelSmall)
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
}
