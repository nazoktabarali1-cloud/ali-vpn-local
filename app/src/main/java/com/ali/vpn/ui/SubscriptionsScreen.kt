package com.ali.vpn.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

enum class SubscriptionSourceType {
    URL,
    DIRECT_CONFIG
}

data class SubscriptionItemUi(
    val id: String,
    val name: String,
    val url: String = "",
    val sourceType: SubscriptionSourceType = SubscriptionSourceType.URL,
    val serverCount: Int = 0,
    val usedBytes: Long? = null,
    val totalBytes: Long? = null,
    val expireTimestampSec: Long? = null,
    val lastUpdatedMillis: Long? = null,
    val autoUpdateEnabled: Boolean = true,
    val isUpdating: Boolean = false,
    val errorMessage: String? = null
)

data class SubscriptionsUiState(
    val subscriptions: List<SubscriptionItemUi> = emptyList(),
    val activeSubscriptionId: String = "",
    val isUpdatingAll: Boolean = false,
    val statusMessage: String? = null
)

private val SubGreen = Color(0xFF10B981)
private val SubAmber = Color(0xFFF59E0B)
private val SubRed = Color(0xFFEF4444)

@Composable
fun SubscriptionsScreen(
    state: SubscriptionsUiState,
    onSelectSubscription: (SubscriptionItemUi) -> Unit,
    onAddSubscriptionUrl: (name: String, url: String, autoUpdate: Boolean) -> Unit,
    onImportDirectConfig: (name: String, rawConfig: String) -> Unit,
    onUpdateSubscription: (SubscriptionItemUi) -> Unit,
    onUpdateAllSubscriptions: () -> Unit,
    onEditSubscription: (id: String, newName: String, newUrl: String, autoUpdate: Boolean) -> Unit,
    onDeleteSubscription: (SubscriptionItemUi) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val haptic = LocalHapticFeedback.current

    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var editingTarget by remember { mutableStateOf<SubscriptionItemUi?>(null) }
    var deletingTarget by remember { mutableStateOf<SubscriptionItemUi?>(null) }

    val hasUpdatableSub = remember(state.subscriptions) {
        state.subscriptions.any { it.sourceType == SubscriptionSourceType.URL }
    }
    val totalServers = remember(state.subscriptions) {
        state.subscriptions.sumOf { it.serverCount }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(contentPadding)
    ) {
        // هدر: عنوان، آمار و دکمه‌های بروزرسانی همه و افزودن
        SubscriptionsHeaderBar(
            subscriptionCount = state.subscriptions.size,
            totalServers = totalServers,
            hasUpdatableSub = hasUpdatableSub,
            isUpdatingAll = state.isUpdatingAll,
            isRtl = isRtl,
            onUpdateAll = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onUpdateAllSubscriptions()
            },
            onOpenAdd = { showAddDialog = true }
        )

        if (state.isUpdatingAll) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        }

        if (!state.statusMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
            ) {
                Text(
                    text = state.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (state.subscriptions.isEmpty()) {
            EmptySubscriptionsPlaceholder(
                isRtl = isRtl,
                onOpenAdd = { showAddDialog = true }
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 18.dp)
            ) {
                items(
                    items = state.subscriptions,
                    key = { it.id }
                ) { item ->
                    SubscriptionItemCard(
                        item = item,
                        isActive = item.id == state.activeSubscriptionId,
                        isRtl = isRtl,
                        onSelect = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectSubscription(item)
                        },
                        onUpdate = { onUpdateSubscription(item) },
                        onEdit = { editingTarget = item },
                        onDelete = { deletingTarget = item }
                    )
                }
            }
        }
    }

    // دیالوگ افزودن اشتراک یا کانفیگ مستقیم
    if (showAddDialog) {
        AddSubscriptionDialog(
            isRtl = isRtl,
            onDismiss = { showAddDialog = false },
            onAddUrl = { name, url, autoUpdate ->
                showAddDialog = false
                onAddSubscriptionUrl(name, url, autoUpdate)
            },
            onImportDirect = { name, raw ->
                showAddDialog = false
                onImportDirectConfig(name, raw)
            }
        )
    }

    // دیالوگ ویرایش اشتراک
    editingTarget?.let { target ->
        EditSubscriptionDialog(
            item = target,
            isRtl = isRtl,
            onDismiss = { editingTarget = null },
            onSave = { newName, newUrl, autoUpdate ->
                editingTarget = null
                onEditSubscription(target.id, newName, newUrl, autoUpdate)
            }
        )
    }

    // دیالوگ تایید حذف اشتراک
    deletingTarget?.let { target ->
        DeleteSubscriptionDialog(
            item = target,
            isRtl = isRtl,
            onDismiss = { deletingTarget = null },
            onConfirmDelete = {
                deletingTarget = null
                onDeleteSubscription(target)
            }
        )
    }
}

@Composable
private fun SubscriptionsHeaderBar(
    subscriptionCount: Int,
    totalServers: Int,
    hasUpdatableSub: Boolean,
    isUpdatingAll: Boolean,
    isRtl: Boolean,
    onUpdateAll: () -> Unit,
    onOpenAdd: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = bi(isRtl, "اشتراک‌ها", "Subscriptions"),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            val subtitle = if (subscriptionCount == 0) {
                bi(isRtl, "لینک اشتراک یا کانفیگ اضافه کنید", "Add a subscription URL or config")
            } else {
                bi(
                    isRtl,
                    "${forceLtr("$subscriptionCount")} اشتراک · ${forceLtr("$totalServers")} سرور",
                    "$subscriptionCount profiles · $totalServers servers"
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (hasUpdatableSub) {
                Surface(
                    shape = RoundedCornerShape(13.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(13.dp))
                        .clickable(enabled = !isUpdatingAll, onClick = onUpdateAll)
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isUpdatingAll) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            RefreshGlyph(
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(13.dp),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(13.dp))
                    .clickable(onClick = onOpenAdd)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PlusGlyph(
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = bi(isRtl, "افزودن", "Add"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun SubscriptionItemCard(
    item: SubscriptionItemUi,
    isActive: Boolean,
    isRtl: Boolean,
    onSelect: () -> Unit,
    onUpdate: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val clipboardManager = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800L)
            copied = false
        }
    }

    val cardBg by animateColorAsState(
        targetValue = if (isActive) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f)
        },
        animationSpec = tween(220),
        label = "subCardBg"
    )
    val cardBorder by animateColorAsState(
        targetValue = if (isActive) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        },
        animationSpec = tween(220),
        label = "subCardBorder"
    )

    val isUrlType = item.sourceType == SubscriptionSourceType.URL

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onSelect),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = cardBg),
        border = BorderStroke(if (isActive) 1.5.dp else 1.dp, cardBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // ردیف بالا: آیکون نوع، نام، نشانگر فعال و تعداد سرور
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (isActive) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                            } else {
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isUrlType) {
                        LinkGlyph(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                    } else {
                        CodeGlyph(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isActive) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(SubGreen)
                            )
                        }
                        Text(
                            text = item.name.ifBlank {
                                bi(isRtl, "اشتراک بدون نام", "Untitled Profile")
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SmallTag(
                            text = if (isUrlType) {
                                bi(isRtl, "لینک", "SUB")
                            } else {
                                bi(isRtl, "مستقیم", "DIRECT")
                            },
                            color = if (isUrlType) MaterialTheme.colorScheme.primary else SubAmber
                        )

                        Text(
                            text = bi(
                                isRtl,
                                "${forceLtr("${item.serverCount}")} سرور",
                                "${item.serverCount} servers"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (item.lastUpdatedMillis != null && item.lastUpdatedMillis > 0L) {
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            )
                            Text(
                                text = forceLtr(formatShortDateTime(item.lastUpdatedMillis)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // پیش‌نمایش لینک یا منبع
            if (item.url.isNotBlank()) {
                Text(
                    text = forceLtr(item.url.trim()),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // بخش حجم مصرفی و تاریخ انقضا (در صورت وجود اطلاعات Subscription-Userinfo)
            val hasTrafficInfo = (item.usedBytes != null && item.usedBytes >= 0L) ||
                (item.totalBytes != null && item.totalBytes > 0L)
            val hasExpiryInfo = item.expireTimestampSec != null

            if (hasTrafficInfo || hasExpiryInfo) {
                Surface(
                    shape = RoundedCornerShape(13.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.48f),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f)
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 11.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (hasTrafficInfo) {
                            val used = (item.usedBytes ?: 0L).coerceAtLeast(0L)
                            val total = item.totalBytes ?: 0L
                            val hasLimit = total > 0L
                            val ratio = if (hasLimit) {
                                (used.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            val usageColor = when {
                                !hasLimit -> MaterialTheme.colorScheme.primary
                                ratio >= 0.90f -> SubRed
                                ratio >= 0.75f -> SubAmber
                                else -> SubGreen
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (hasLimit) {
                                        bi(isRtl, "مصرف: ", "Used: ") +
                                            forceLtr("${formatBytes(used)} / ${formatBytes(total)}")
                                    } else {
                                        bi(isRtl, "مصرف: ", "Used: ") +
                                            forceLtr(formatBytes(used)) +
                                            bi(isRtl, " (نامحدود)", " (Unlimited)")
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )

                                if (hasLimit) {
                                    Text(
                                        text = forceLtr("${(ratio * 100f).toInt()}%"),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = usageColor
                                    )
                                }
                            }

                            if (hasLimit) {
                                LinearProgressIndicator(
                                    progress = { ratio },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(999.dp)),
                                    color = usageColor,
                                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            }
                        }

                        if (hasExpiryInfo) {
                            val expiry = formatExpiryInfo(item.expireTimestampSec!!, isRtl)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    ClockGlyph(
                                        color = expiry.color,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = expiry.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        color = expiry.color
                                    )
                                }

                                if (expiry.dateText.isNotEmpty()) {
                                    Text(
                                        text = forceLtr(expiry.dateText),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = FontFamily.Monospace
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // نمایش خطای احتمالی آخرین بروزرسانی
            if (!item.errorMessage.isNullOrBlank()) {
                Text(
                    text = item.errorMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = SubRed,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // ردیف دکمه‌های عملیات: بروزرسانی، کپی لینک، ویرایش، حذف
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isUrlType) {
                    CardActionButton(
                        label = if (item.isUpdating) {
                            bi(isRtl, "بروزرسانی...", "Updating...")
                        } else {
                            bi(isRtl, "بروزرسانی", "Update")
                        },
                        tint = MaterialTheme.colorScheme.primary,
                        enabled = !item.isUpdating,
                        modifier = Modifier.weight(1.2f),
                        onClick = onUpdate
                    ) {
                        if (item.isUpdating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            RefreshGlyph(
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }

                CardActionButton(
                    label = if (copied) {
                        bi(isRtl, "کپی شد", "Copied")
                    } else {
                        bi(isRtl, "کپی", "Copy")
                    },
                    tint = if (copied) SubGreen else MaterialTheme.colorScheme.onSurface,
                    enabled = item.url.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (item.url.isNotBlank()) {
                            clipboardManager.setText(AnnotatedString(item.url))
                            copied = true
                        }
                    }
                ) {
                    if (copied) {
                        CheckGlyph(color = SubGreen, modifier = Modifier.size(15.dp))
                    } else {
                        CopyGlyph(
                            color = if (item.url.isNotBlank()) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            },
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                IconOnlyActionButton(
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                    onClick = onEdit
                ) {
                    EditGlyph(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }

                IconOnlyActionButton(
                    tint = SubRed,
                    containerColor = SubRed.copy(alpha = 0.12f),
                    onClick = onDelete
                ) {
                    TrashGlyph(
                        color = SubRed,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CardActionButton(
    label: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable () -> Unit
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(11.dp),
        color = tint.copy(alpha = if (enabled) 0.11f else 0.05f),
        border = BorderStroke(1.dp, tint.copy(alpha = if (enabled) 0.24f else 0.10f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            icon()
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) tint else tint.copy(alpha = 0.45f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun IconOnlyActionButton(
    tint: Color,
    containerColor: Color,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(11.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(11.dp),
        color = containerColor,
        border = BorderStroke(1.dp, tint.copy(alpha = 0.2f))
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

@Composable
private fun SmallTag(
    text: String,
    color: Color
) {
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = color.copy(alpha = 0.14f)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp
            ),
            color = color,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            maxLines = 1
        )
    }
}

@Composable
private fun EmptySubscriptionsPlaceholder(
    isRtl: Boolean,
    onOpenAdd: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                LinkGlyph(
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp)
                )
            }

            Text(
                text = bi(isRtl, "هنوز اشتراکی اضافه نشده است", "No subscriptions yet"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = bi(
                    isRtl,
                    "لینک اشتراک Mihomo/Clash یا کانفیگ مستقیم (VLESS, VMess, Trojan, SS...) را وارد کنید.",
                    "Import a Mihomo/Clash subscription URL or paste a direct proxy link or YAML config."
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(4.dp))

            Button(
                onClick = onOpenAdd,
                shape = RoundedCornerShape(13.dp)
            ) {
                PlusGlyph(
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = bi(isRtl, "افزودن اشتراک یا کانفیگ", "Add Subscription / Config"),
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

// --- دیالوگ‌ها ---

@Composable
private fun AddSubscriptionDialog(
    isRtl: Boolean,
    onDismiss: () -> Unit,
    onAddUrl: (name: String, url: String, autoUpdate: Boolean) -> Unit,
    onImportDirect: (name: String, rawConfig: String) -> Unit
) {
    val clipboardManager = LocalClipboardManager.current
    var mode by remember { mutableStateOf(SubscriptionSourceType.URL) }
    var name by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var autoUpdate by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                text = bi(isRtl, "افزودن اشتراک جدید", "Add New Profile"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // انتخاب نوع: لینک اشتراک یا کانفیگ مستقیم
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ModeToggleChip(
                        label = bi(isRtl, "لینک اشتراک", "Sub URL"),
                        selected = mode == SubscriptionSourceType.URL,
                        onClick = {
                            mode = SubscriptionSourceType.URL
                            errorText = null
                        },
                        modifier = Modifier.weight(1f)
                    )
                    ModeToggleChip(
                        label = bi(isRtl, "کانفیگ مستقیم", "Direct Config"),
                        selected = mode == SubscriptionSourceType.DIRECT_CONFIG,
                        onClick = {
                            mode = SubscriptionSourceType.DIRECT_CONFIG
                            errorText = null
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text(bi(isRtl, "نام (اختیاری)", "Name (Optional)")) },
                    placeholder = {
                        Text(
                            if (mode == SubscriptionSourceType.URL) {
                                bi(isRtl, "مثلاً اشتراک اصلی", "e.g. Main Subscription")
                            } else {
                                bi(isRtl, "مثلاً سرور شخصی", "e.g. Personal Node")
                            }
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (mode == SubscriptionSourceType.URL) {
                                bi(isRtl, "آدرس لینک اشتراک", "Subscription URL")
                            } else {
                                bi(isRtl, "متن کانفیگ یا لینک سرور", "Proxy URI or YAML")
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Surface(
                            shape = RoundedCornerShape(9.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .clickable {
                                    val clip = clipboardManager.getText()?.text?.trim().orEmpty()
                                    if (clip.isNotEmpty()) {
                                        content = clip
                                        errorText = null
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                PasteGlyph(
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = bi(isRtl, "جایگذاری", "Paste"),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = content,
                        onValueChange = {
                            content = it
                            errorText = null
                        },
                        singleLine = mode == SubscriptionSourceType.URL,
                        minLines = if (mode == SubscriptionSourceType.URL) 1 else 3,
                        maxLines = if (mode == SubscriptionSourceType.URL) 2 else 6,
                        placeholder = {
                            Text(
                                text = if (mode == SubscriptionSourceType.URL) {
                                    forceLtr("https://example.com/sub")
                                } else {
                                    forceLtr("vless://... / vmess://... / YAML")
                                },
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (mode == SubscriptionSourceType.URL) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = bi(isRtl, "بروزرسانی خودکار", "Auto-Update"),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = bi(
                                    isRtl,
                                    "دریافت خودکار تغییرات لینک اشتراک",
                                    "Refresh servers automatically"
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = autoUpdate,
                            onCheckedChange = { autoUpdate = it }
                        )
                    }
                }

                if (!errorText.isNullOrBlank()) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = SubRed
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = content.trim()
                    if (trimmed.isEmpty()) {
                        errorText = if (mode == SubscriptionSourceType.URL) {
                            bi(isRtl, "لطفاً لینک اشتراک را وارد کنید.", "Please enter a subscription URL.")
                        } else {
                            bi(isRtl, "لطفاً متن کانفیگ را وارد کنید.", "Please paste a config or proxy link.")
                        }
                        return@Button
                    }
                    if (mode == SubscriptionSourceType.URL &&
                        !trimmed.startsWith("http://", ignoreCase = true) &&
                        !trimmed.startsWith("https://", ignoreCase = true)
                    ) {
                        errorText = bi(
                            isRtl,
                            "لینک باید با http:// یا https:// شروع شود.",
                            "URL must start with http:// or https://"
                        )
                        return@Button
                    }

                    val finalName = name.trim().ifBlank {
                        if (mode == SubscriptionSourceType.URL) {
                            extractHostFallback(trimmed) ?: bi(isRtl, "اشتراک جدید", "New Subscription")
                        } else {
                            bi(isRtl, "کانفیگ مستقیم", "Direct Config")
                        }
                    }

                    if (mode == SubscriptionSourceType.URL) {
                        onAddUrl(finalName, trimmed, autoUpdate)
                    } else {
                        onImportDirect(finalName, trimmed)
                    }
                },
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(bi(isRtl, "ذخیره", "Save"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(bi(isRtl, "انصراف", "Cancel"))
            }
        }
    )
}

@Composable
private fun EditSubscriptionDialog(
    item: SubscriptionItemUi,
    isRtl: Boolean,
    onDismiss: () -> Unit,
    onSave: (newName: String, newUrl: String, autoUpdate: Boolean) -> Unit
) {
    var name by remember(item.id) { mutableStateOf(item.name) }
    var url by remember(item.id) { mutableStateOf(item.url) }
    var autoUpdate by remember(item.id) { mutableStateOf(item.autoUpdateEnabled) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val isUrlType = item.sourceType == SubscriptionSourceType.URL

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                text = bi(isRtl, "ویرایش اشتراک", "Edit Profile"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        errorText = null
                    },
                    singleLine = true,
                    label = { Text(bi(isRtl, "نام اشتراک", "Profile Name")) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        errorText = null
                    },
                    singleLine = isUrlType,
                    minLines = if (isUrlType) 1 else 3,
                    maxLines = if (isUrlType) 2 else 6,
                    label = {
                        Text(
                            if (isUrlType) {
                                bi(isRtl, "لینک اشتراک", "Subscription URL")
                            } else {
                                bi(isRtl, "محتوای کانفیگ", "Config Content")
                            }
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                if (isUrlType) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = bi(isRtl, "بروزرسانی خودکار", "Auto-Update"),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Switch(
                            checked = autoUpdate,
                            onCheckedChange = { autoUpdate = it }
                        )
                    }
                }

                if (!errorText.isNullOrBlank()) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = SubRed
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedName = name.trim()
                    val trimmedUrl = url.trim()
                    if (trimmedName.isEmpty()) {
                        errorText = bi(isRtl, "نام اشتراک نمی‌تواند خالی باشد.", "Name cannot be empty.")
                        return@Button
                    }
                    if (trimmedUrl.isEmpty()) {
                        errorText = bi(isRtl, "لینک یا محتوا نمی‌تواند خالی باشد.", "URL or config cannot be empty.")
                        return@Button
                    }
                    onSave(trimmedName, trimmedUrl, autoUpdate)
                },
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(bi(isRtl, "ذخیره تغییرات", "Save Changes"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(bi(isRtl, "انصراف", "Cancel"))
            }
        }
    )
}

@Composable
private fun DeleteSubscriptionDialog(
    item: SubscriptionItemUi,
    isRtl: Boolean,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                text = bi(isRtl, "حذف اشتراک", "Delete Profile"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = bi(
                    isRtl,
                    "آیا از حذف «${item.name}» و سرورهای مرتبط با آن مطمئن هستید؟",
                    "Are you sure you want to delete \"${item.name}\" and its servers?"
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirmDelete,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SubRed,
                    contentColor = Color.White
                )
            ) {
                Text(bi(isRtl, "حذف", "Delete"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(bi(isRtl, "انصراف", "Cancel"))
            }
        }
    )
}

@Composable
private fun ModeToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        },
        border = BorderStroke(
            1.dp,
            if (selected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            }
        )
    ) {
        Box(
            modifier = Modifier.padding(vertical = 9.dp, horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1
            )
        }
    }
}

// --- آیکون‌های برداری سبک ---

@Composable
private fun PlusGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val stroke = size.minDimension * 0.14f
        val pad = size.minDimension * 0.16f
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        drawLine(
            color = color,
            start = Offset(cx, pad),
            end = Offset(cx, size.height - pad),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(pad, cy),
            end = Offset(size.width - pad, cy),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun RefreshGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.11f
        val pad = strokeWidth * 1.4f
        val arcSize = Size(size.width - pad * 2f, size.height - pad * 2f)

        drawArc(
            color = color,
            startAngle = -35f,
            sweepAngle = 290f,
            useCenter = false,
            topLeft = Offset(pad, pad),
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        )

        val angleRad = Math.toRadians(-35.0)
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = arcSize.width / 2f
        val tipX = cx + (r * cos(angleRad)).toFloat()
        val tipY = cy + (r * sin(angleRad)).toFloat()

        val arrow = Path().apply {
            moveTo(tipX - size.width * 0.18f, tipY - size.height * 0.04f)
            lineTo(tipX + size.width * 0.04f, tipY + size.height * 0.05f)
            lineTo(tipX + size.width * 0.05f, tipY - size.height * 0.18f)
        }
        drawPath(
            path = arrow,
            color = color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun LinkGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(
            width = size.minDimension * 0.11f,
            cap = StrokeCap.Round
        )
        val radius = CornerRadius(size.minDimension * 0.25f)
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width * 0.08f, size.height * 0.30f),
            size = Size(size.width * 0.46f, size.height * 0.40f),
            cornerRadius = radius,
            style = stroke
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width * 0.46f, size.height * 0.30f),
            size = Size(size.width * 0.46f, size.height * 0.40f),
            cornerRadius = radius,
            style = stroke
        )
    }
}

@Composable
private fun CodeGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(
            width = size.minDimension * 0.11f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
        val left = Path().apply {
            moveTo(size.width * 0.36f, size.height * 0.26f)
            lineTo(size.width * 0.14f, size.height * 0.50f)
            lineTo(size.width * 0.36f, size.height * 0.74f)
        }
        val right = Path().apply {
            moveTo(size.width * 0.64f, size.height * 0.26f)
            lineTo(size.width * 0.86f, size.height * 0.50f)
            lineTo(size.width * 0.64f, size.height * 0.74f)
        }
        drawPath(path = left, color = color, style = stroke)
        drawPath(path = right, color = color, style = stroke)
        drawLine(
            color = color,
            start = Offset(size.width * 0.56f, size.height * 0.22f),
            end = Offset(size.width * 0.44f, size.height * 0.78f),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun CopyGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.10f
        val stroke = Stroke(width = strokeWidth)
        val radius = CornerRadius(size.minDimension * 0.14f)

        drawRoundRect(
            color = color,
            topLeft = Offset(size.width * 0.34f, size.height * 0.30f),
            size = Size(size.width * 0.52f, size.height * 0.58f),
            cornerRadius = radius,
            style = stroke
        )

        val backPath = Path().apply {
            moveTo(size.width * 0.64f, size.height * 0.22f)
            lineTo(size.width * 0.64f, size.height * 0.14f)
            lineTo(size.width * 0.16f, size.height * 0.14f)
            lineTo(size.width * 0.16f, size.height * 0.68f)
            lineTo(size.width * 0.26f, size.height * 0.68f)
        }
        drawPath(
            path = backPath,
            color = color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun PasteGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.11f
        val stroke = Stroke(width = strokeWidth)
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width * 0.18f, size.height * 0.22f),
            size = Size(size.width * 0.64f, size.height * 0.68f),
            cornerRadius = CornerRadius(size.minDimension * 0.14f),
            style = stroke
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width * 0.34f, size.height * 0.10f),
            size = Size(size.width * 0.32f, size.height * 0.18f),
            cornerRadius = CornerRadius(size.minDimension * 0.08f),
            style = stroke
        )
    }
}

@Composable
private fun CheckGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.18f, size.height * 0.53f)
            lineTo(size.width * 0.41f, size.height * 0.76f)
            lineTo(size.width * 0.84f, size.height * 0.28f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(
                width = size.minDimension * 0.13f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}

@Composable
private fun EditGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(
            width = size.minDimension * 0.11f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
        val path = Path().apply {
            moveTo(size.width * 0.18f, size.height * 0.82f)
            lineTo(size.width * 0.24f, size.height * 0.60f)
            lineTo(size.width * 0.68f, size.height * 0.16f)
            lineTo(size.width * 0.84f, size.height * 0.32f)
            lineTo(size.width * 0.40f, size.height * 0.76f)
            close()
        }
        drawPath(path = path, color = color, style = stroke)
    }
}

@Composable
private fun TrashGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.10f
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawLine(
            color = color,
            start = Offset(size.width * 0.16f, size.height * 0.26f),
            end = Offset(size.width * 0.84f, size.height * 0.26f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(size.width * 0.38f, size.height * 0.14f),
            end = Offset(size.width * 0.62f, size.height * 0.14f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        val body = Path().apply {
            moveTo(size.width * 0.24f, size.height * 0.26f)
            lineTo(size.width * 0.30f, size.height * 0.86f)
            lineTo(size.width * 0.70f, size.height * 0.86f)
            lineTo(size.width * 0.76f, size.height * 0.26f)
        }
        drawPath(path = body, color = color, style = stroke)
    }
}

@Composable
private fun ClockGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.12f
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(
            color = color,
            radius = size.minDimension * 0.42f,
            center = center,
            style = Stroke(width = strokeWidth)
        )
        drawLine(
            color = color,
            start = center,
            end = Offset(center.x, size.height * 0.26f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = center,
            end = Offset(size.width * 0.70f, center.y),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
    }
}

// --- توابع کمکی فرمت‌دهی ---

private data class ExpiryDisplay(
    val label: String,
    val dateText: String,
    val color: Color
)

private fun formatExpiryInfo(expireTimestampSec: Long, isRtl: Boolean): ExpiryDisplay {
    if (expireTimestampSec <= 0L) {
        return ExpiryDisplay(
            label = bi(isRtl, "انقضا: نامحدود", "Expires: Never"),
            dateText = "",
            color = SubGreen
        )
    }

    val nowSec = System.currentTimeMillis() / 1000L
    val diffSec = expireTimestampSec - nowSec
    val dateText = formatDateOnly(expireTimestampSec * 1000L)

    return when {
        diffSec <= 0L -> ExpiryDisplay(
            label = bi(isRtl, "منقضی شده", "Expired"),
            dateText = dateText,
            color = SubRed
        )
        diffSec < 86400L -> {
            val hours = (diffSec / 3600L).coerceAtLeast(1L)
            ExpiryDisplay(
                label = bi(
                    isRtl,
                    "${forceLtr("$hours")} ساعت باقی‌مانده",
                    "$hours hr remaining"
                ),
                dateText = dateText,
                color = SubAmber
            )
        }
        else -> {
            val days = diffSec / 86400L
            val color = if (days <= 3L) SubAmber else SubGreen
            ExpiryDisplay(
                label = bi(
                    isRtl,
                    "${forceLtr("$days")} روز باقی‌مانده",
                    "$days days remaining"
                ),
                dateText = dateText,
                color = color
            )
        }
    }
}

private fun extractHostFallback(url: String): String? {
    return runCatching {
        val cleaned = url.substringAfter("://").substringBefore("/").substringBefore("?").substringBefore(":")
        cleaned.takeIf { it.isNotBlank() }
    }.getOrNull()
}

private fun formatDateOnly(millis: Long): String {
    return runCatching {
        SimpleDateFormat("yyyy/MM/dd", Locale.US).format(Date(millis))
    }.getOrDefault("")
}

private fun formatShortDateTime(millis: Long): String {
    return runCatching {
        SimpleDateFormat("MM/dd HH:mm", Locale.US).format(Date(millis))
    }.getOrDefault("")
}

private fun formatBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L).toDouble()
    return when {
        safe < 1024.0 -> String.format(Locale.US, "%.0f B", safe)
        safe < 1024.0 * 1024.0 -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
        safe < 1024.0 * 1024.0 * 1024.0 -> String.format(Locale.US, "%.2f MB", safe / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
    }
}

private fun bi(isRtl: Boolean, fa: String, en: String): String = if (isRtl) fa else en

private fun forceLtr(text: String): String = "\u2066$text\u2069"
