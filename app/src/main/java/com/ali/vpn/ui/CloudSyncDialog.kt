package com.ali.vpn.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ali.vpn.sync.CloudSyncConfig
import com.ali.vpn.sync.CloudSyncPrefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SyncGreen = Color(0xFF10B981)
private val SyncRed = Color(0xFFEF4444)

@Composable
fun CloudSyncDialog(
    initialConfig: CloudSyncConfig,
    isSyncing: Boolean,
    statusMessage: String?,
    isError: Boolean,
    onDismiss: () -> Unit,
    onSaveConfig: (CloudSyncConfig) -> Unit,
    onPush: (CloudSyncConfig) -> Unit,
    onPull: (CloudSyncConfig) -> Unit
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    var serverUrl by remember(initialConfig.serverUrl) { mutableStateOf(initialConfig.serverUrl) }
    var userId by remember(initialConfig.userId) { mutableStateOf(initialConfig.userId) }
    var apiKey by remember(initialConfig.apiKey) { mutableStateOf(initialConfig.apiKey) }
    var showApiKey by remember { mutableStateOf(false) }

    val currentConfig = CloudSyncConfig(
        serverUrl = CloudSyncPrefs.normalizeBaseUrl(serverUrl),
        userId = userId.trim().ifBlank { CloudSyncPrefs.DEFAULT_USER_ID },
        apiKey = apiKey.trim(),
        lastSyncAt = initialConfig.lastSyncAt
    )

    val lastSyncLabel = remember(initialConfig.lastSyncAt, isRtl) {
        if (initialConfig.lastSyncAt <= 0L) {
            bi(isRtl, "هنوز انجام نشده", "Never synced")
        } else {
            val fmt = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US)
            forceLtr(fmt.format(Date(initialConfig.lastSyncAt)))
        }
    }

    Dialog(
        onDismissRequest = { if (!isSyncing) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
            border = BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            ),
            tonalElevation = 0.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // هدر
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        CloudGlyph(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = forceLtr("Cloud Sync"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = bi(
                                isRtl,
                                "همگام‌سازی اشتراک‌ها و تنظیمات Ali VPN",
                                "Sync subscriptions & settings across devices"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // زمان آخرین همگام‌سازی
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.38f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = bi(isRtl, "آخرین همگام‌سازی:", "Last Sync:"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = lastSyncLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                // فیلد Base URL
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    singleLine = true,
                    enabled = !isSyncing,
                    label = { Text(forceLtr("Server URL")) },
                    placeholder = { Text(forceLtr(CloudSyncPrefs.DEFAULT_SERVER_URL), fontSize = 12.sp) },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                // فیلد User ID
                OutlinedTextField(
                    value = userId,
                    onValueChange = { userId = it },
                    singleLine = true,
                    enabled = !isSyncing,
                    label = { Text(forceLtr("User ID")) },
                    placeholder = { Text(forceLtr(CloudSyncPrefs.DEFAULT_USER_ID), fontSize = 12.sp) },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                // فیلد API Key اختیاری
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    singleLine = true,
                    enabled = !isSyncing,
                    label = { Text(bi(isRtl, "API Key (اختیاری)", "API Key (Optional)")) },
                    visualTransformation = if (showApiKey) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        Text(
                            text = if (showApiKey) {
                                bi(isRtl, "مخفی", "Hide")
                            } else {
                                bi(isRtl, "نمایش", "Show")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showApiKey = !showApiKey }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                // بنر وضعیت / خطا
                if (!statusMessage.isNullOrBlank()) {
                    val bannerColor = if (isError) SyncRed else SyncGreen
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = bannerColor.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, bannerColor.copy(alpha = 0.35f))
                    ) {
                        Text(
                            text = statusMessage,
                            style = MaterialTheme.typography.labelMedium,
                            color = bannerColor,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                // دکمه‌های شیشه‌ای Push و Pull
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GlassSyncActionButton(
                        label = bi(isRtl, "آپلود (Push)", "Push"),
                        accentColor = MaterialTheme.colorScheme.primary,
                        isLoading = isSyncing,
                        enabled = !isSyncing,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onSaveConfig(currentConfig)
                            onPush(currentConfig)
                        }
                    ) { color ->
                        ArrowGlyph(isUp = true, color = color, modifier = Modifier.size(15.dp))
                    }

                    GlassSyncActionButton(
                        label = bi(isRtl, "دریافت (Pull)", "Pull"),
                        accentColor = SyncGreen,
                        isLoading = isSyncing,
                        enabled = !isSyncing,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onSaveConfig(currentConfig)
                            onPull(currentConfig)
                        }
                    ) { color ->
                        ArrowGlyph(isUp = false, color = color, modifier = Modifier.size(15.dp))
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                // دکمه‌های ذخیره و بستن
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        enabled = !isSyncing,
                        onClick = { onSaveConfig(currentConfig) }
                    ) {
                        Text(bi(isRtl, "ذخیره تنظیمات", "Save Config"))
                    }

                    TextButton(
                        enabled = !isSyncing,
                        onClick = onDismiss
                    ) {
                        Text(bi(isRtl, "بستن", "Close"))
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassSyncActionButton(
    label: String,
    accentColor: Color,
    isLoading: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (Color) -> Unit
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = accentColor.copy(alpha = if (enabled) 0.14f else 0.06f),
        border = BorderStroke(
            width = 1.dp,
            color = accentColor.copy(alpha = if (enabled) 0.42f else 0.18f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 11.dp, horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = accentColor
                )
            } else {
                icon(accentColor)
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) accentColor else accentColor.copy(alpha = 0.5f),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun CloudGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(
            width = size.minDimension * 0.10f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
        val path = Path().apply {
            moveTo(size.width * 0.28f, size.height * 0.72f)
            lineTo(size.width * 0.74f, size.height * 0.72f)
            cubicTo(
                size.width * 0.90f, size.height * 0.72f,
                size.width * 0.92f, size.height * 0.46f,
                size.width * 0.74f, size.height * 0.44f
            )
            cubicTo(
                size.width * 0.72f, size.height * 0.24f,
                size.width * 0.44f, size.height * 0.18f,
                size.width * 0.34f, size.height * 0.38f
            )
            cubicTo(
                size.width * 0.14f, size.height * 0.36f,
                size.width * 0.10f, size.height * 0.72f,
                size.width * 0.28f, size.height * 0.72f
            )
            close()
        }
        drawPath(path = path, color = color, style = stroke)
    }
}

@Composable
private fun ArrowGlyph(isUp: Boolean, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val sw = size.minDimension * 0.15f
        val cx = size.width * 0.5f
        val topY = size.height * 0.16f
        val botY = size.height * 0.84f
        drawLine(
            color = color,
            start = Offset(cx, topY),
            end = Offset(cx, botY),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
        val head = Path().apply {
            if (isUp) {
                moveTo(size.width * 0.22f, size.height * 0.44f)
                lineTo(cx, topY)
                lineTo(size.width * 0.78f, size.height * 0.44f)
            } else {
                moveTo(size.width * 0.22f, size.height * 0.56f)
                lineTo(cx, botY)
                lineTo(size.width * 0.78f, size.height * 0.56f)
            }
        }
        drawPath(
            path = head,
            color = color,
            style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

private fun bi(isRtl: Boolean, fa: String, en: String): String = if (isRtl) fa else en

private fun forceLtr(text: String): String = "\u2066$text\u2069"
