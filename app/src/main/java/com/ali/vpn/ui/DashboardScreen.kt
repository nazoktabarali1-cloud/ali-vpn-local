package com.ali.vpn.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

enum class VpnConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    DISCONNECTING
}

data class DashboardUiState(
    val connectionState: VpnConnectionState = VpnConnectionState.DISCONNECTED,
    val connectedDurationSec: Long = 0L,
    val activeServerName: String = "",
    val activeServerGroup: String = "",
    val activePingMs: Int? = null,
    val isTestingPing: Boolean = false,
    val publicIp: String = "",
    val countryName: String = "",
    val countryCode: String = "",
    val city: String = "",
    val isp: String = "",
    val isLoadingIp: Boolean = false,
    val ipError: String? = null,
    val downloadSpeedBytes: Long = 0L,
    val uploadSpeedBytes: Long = 0L,
    val totalDownloadBytes: Long = 0L,
    val totalUploadBytes: Long = 0L,
    val downloadHistory: List<Long> = emptyList(),
    val uploadHistory: List<Long> = emptyList(),
    val coreLabel: String = "Mihomo · TUN"
)

private val ConnectedGreen = Color(0xFF10B981)
private val ConnectingAmber = Color(0xFFF59E0B)
private val DownloadAccent = Color(0xFF10B981)
private val UploadAccent = Color(0xFF3B82F6)

@Composable
fun DashboardScreen(
    state: DashboardUiState,
    onToggleConnection: () -> Unit,
    onRefreshIp: () -> Unit,
    onOpenServers: () -> Unit,
    onTestPing: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // بخش اصلی: وضعیت اتصال، دکمه انیمیشنی و تایمر
        ConnectionHeroSection(
            state = state,
            isRtl = isRtl,
            onToggleConnection = onToggleConnection
        )

        // میانبر انتخاب سرور و تست سریع پینگ
        ServerAndPingRow(
            serverName = state.activeServerName,
            serverGroup = state.activeServerGroup,
            pingMs = state.activePingMs,
            isTestingPing = state.isTestingPing,
            isRtl = isRtl,
            onOpenServers = onOpenServers,
            onTestPing = onTestPing
        )

        // کارت IP عمومی، کشور و پرچم با دکمه بروزرسانی و کپی
        PublicIpCard(
            state = state,
            isRtl = isRtl,
            onRefreshIp = onRefreshIp
        )

        // کارت سرعت لحظه‌ای و حجم کل دانلود و آپلود
        TrafficStatsCard(
            downloadSpeedBytes = state.downloadSpeedBytes,
            uploadSpeedBytes = state.uploadSpeedBytes,
            totalDownloadBytes = state.totalDownloadBytes,
            totalUploadBytes = state.totalUploadBytes,
            isRtl = isRtl
        )

        // نمودار زنده سرعت دانلود و آپلود
        LiveSpeedChartCard(
            downloadHistory = state.downloadHistory,
            uploadHistory = state.uploadHistory,
            isRtl = isRtl
        )

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun ConnectionHeroSection(
    state: DashboardUiState,
    isRtl: Boolean,
    onToggleConnection: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val isConnected = state.connectionState == VpnConnectionState.CONNECTED
    val isBusy = state.connectionState == VpnConnectionState.CONNECTING ||
        state.connectionState == VpnConnectionState.DISCONNECTING

    val targetAccent = when (state.connectionState) {
        VpnConnectionState.CONNECTED -> ConnectedGreen
        VpnConnectionState.CONNECTING, VpnConnectionState.DISCONNECTING -> ConnectingAmber
        VpnConnectionState.DISCONNECTED -> MaterialTheme.colorScheme.primary
    }
    val accentColor by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = tween(durationMillis = 360),
        label = "heroAccentColor"
    )

    val orbContainerTarget = when (state.connectionState) {
        VpnConnectionState.CONNECTED -> ConnectedGreen
        VpnConnectionState.CONNECTING, VpnConnectionState.DISCONNECTING -> ConnectingAmber.copy(alpha = 0.18f)
        VpnConnectionState.DISCONNECTED -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
    }
    val orbContainerColor by animateColorAsState(
        targetValue = orbContainerTarget,
        animationSpec = tween(durationMillis = 360),
        label = "orbBgColor"
    )

    val powerIconTarget = when (state.connectionState) {
        VpnConnectionState.CONNECTED -> Color.White
        VpnConnectionState.CONNECTING, VpnConnectionState.DISCONNECTING -> ConnectingAmber
        VpnConnectionState.DISCONNECTED -> MaterialTheme.colorScheme.primary
    }
    val powerIconColor by animateColorAsState(
        targetValue = powerIconTarget,
        animationSpec = tween(durationMillis = 300),
        label = "powerIconColor"
    )

    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.93f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "pressScale"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "heroInfinite")
    val pulseProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulseProgress"
    )
    val secondaryPulse by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 2100,
                delayMillis = 700,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "secondaryPulse"
    )
    val spinAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "spinAngle"
    )

    val statusText = when (state.connectionState) {
        VpnConnectionState.CONNECTED -> bi(isRtl, "متصل و ایمن", "Connected & Protected")
        VpnConnectionState.CONNECTING -> bi(isRtl, "در حال برقراری اتصال...", "Connecting...")
        VpnConnectionState.DISCONNECTING -> bi(isRtl, "در حال قطع اتصال...", "Disconnecting...")
        VpnConnectionState.DISCONNECTED -> bi(isRtl, "قطع شده", "Disconnected")
    }

    val buttonHint = when (state.connectionState) {
        VpnConnectionState.CONNECTED -> bi(isRtl, "برای قطع اتصال لمس کنید", "Tap to disconnect")
        VpnConnectionState.CONNECTING -> bi(isRtl, "لطفاً صبر کنید", "Please wait")
        VpnConnectionState.DISCONNECTING -> bi(isRtl, "در حال بستن تونل", "Closing tunnel")
        VpnConnectionState.DISCONNECTED -> bi(isRtl, "برای اتصال لمس کنید", "Tap to connect")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // چیپ وضعیت + نشانگر هسته
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = accentColor.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.28f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
                AnimatedContent(
                    targetState = statusText,
                    transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(200)) },
                    label = "statusLabelAnim"
                ) { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor
                    )
                }
                if (state.coreLabel.isNotBlank()) {
                    Text(
                        text = "•",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                    Text(
                        text = forceLtr(state.coreLabel),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // دکمه بزرگ انیمیشنی اتصال / قطع
        Box(
            modifier = Modifier.size(196.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val baseRadius = size.minDimension * 0.34f
                val maxRadius = size.minDimension * 0.49f

                if (isConnected) {
                    val r1 = baseRadius + (maxRadius - baseRadius) * pulseProgress
                    val a1 = (1f - pulseProgress) * 0.38f
                    drawCircle(
                        color = accentColor.copy(alpha = a1),
                        radius = r1,
                        center = center,
                        style = Stroke(width = 2.5.dp.toPx())
                    )

                    val r2 = baseRadius + (maxRadius - baseRadius) * secondaryPulse
                    val a2 = (1f - secondaryPulse) * 0.28f
                    drawCircle(
                        color = accentColor.copy(alpha = a2),
                        radius = r2,
                        center = center,
                        style = Stroke(width = 2.dp.toPx())
                    )

                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                accentColor.copy(alpha = 0.26f),
                                Color.Transparent
                            ),
                            center = center,
                            radius = maxRadius
                        ),
                        radius = maxRadius,
                        center = center
                    )
                } else if (isBusy) {
                    val ringRadius = baseRadius + 14.dp.toPx()
                    drawCircle(
                        color = accentColor.copy(alpha = 0.16f),
                        radius = ringRadius,
                        center = center,
                        style = Stroke(width = 3.dp.toPx())
                    )
                    drawArc(
                        color = accentColor,
                        startAngle = spinAngle,
                        sweepAngle = 110f,
                        useCenter = false,
                        topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                        size = Size(ringRadius * 2f, ringRadius * 2f),
                        style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round)
                    )
                } else {
                    drawCircle(
                        color = accentColor.copy(alpha = 0.14f),
                        radius = baseRadius + 12.dp.toPx(),
                        center = center,
                        style = Stroke(width = 1.5.dp.toPx())
                    )
                }
            }

            // هسته اصلی دکمه
            Box(
                modifier = Modifier
                    .size(134.dp)
                    .scale(pressScale)
                    .clip(CircleShape)
                    .background(orbContainerColor)
                    .border(
                        width = if (isConnected) 0.dp else 2.dp,
                        color = if (isConnected) Color.Transparent else accentColor.copy(alpha = 0.55f),
                        shape = CircleShape
                    )
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onToggleConnection()
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    PowerGlyph(
                        color = powerIconColor,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = when (state.connectionState) {
                            VpnConnectionState.CONNECTED -> bi(isRtl, "قطع", "STOP")
                            VpnConnectionState.CONNECTING -> bi(isRtl, "اتصال...", "...")
                            VpnConnectionState.DISCONNECTING -> bi(isRtl, "توقف...", "...")
                            VpnConnectionState.DISCONNECTED -> bi(isRtl, "اتصال", "START")
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = powerIconColor
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // تایمر مدت اتصال
        Text(
            text = if (isConnected) {
                forceLtr(formatDuration(state.connectedDurationSec))
            } else {
                forceLtr("00:00:00")
            },
            style = MaterialTheme.typography.headlineSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp
            ),
            color = if (isConnected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            }
        )

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = buttonHint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ServerAndPingRow(
    serverName: String,
    serverGroup: String,
    pingMs: Int?,
    isTestingPing: Boolean,
    isRtl: Boolean,
    onOpenServers: () -> Unit,
    onTestPing: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // میانبر انتخاب سرور
        DashboardCard(
            modifier = Modifier
                .weight(1.65f)
                .clip(RoundedCornerShape(18.dp))
                .clickable(onClick = onOpenServers)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    ServerGlyph(
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = bi(isRtl, "سرور فعال", "Active Server"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = serverName.ifBlank {
                            bi(isRtl, "انتخاب سرور...", "Select server...")
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (serverGroup.isNotBlank()) {
                        Text(
                            text = serverGroup,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                        )
                    }
                }

                ChevronGlyph(
                    isRtl = isRtl,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // میانبر تست پینگ
        val pingColor = when {
            pingMs == null || pingMs <= 0 -> MaterialTheme.colorScheme.onSurfaceVariant
            pingMs < 150 -> ConnectedGreen
            pingMs < 350 -> ConnectingAmber
            else -> MaterialTheme.colorScheme.error
        }

        DashboardCard(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(18.dp))
                .clickable(enabled = !isTestingPing, onClick = onTestPing)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 13.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isTestingPing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        PingGlyph(
                            color = pingColor,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = bi(isRtl, "تست پینگ", "Ping Test"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }

                Spacer(modifier = Modifier.height(5.dp))

                Text(
                    text = when {
                        isTestingPing -> bi(isRtl, "سنجش...", "Testing...")
                        pingMs != null && pingMs > 0 -> forceLtr("$pingMs ms")
                        pingMs != null && pingMs < 0 -> bi(isRtl, "خطا", "Timeout")
                        else -> forceLtr("-- ms")
                    },
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    ),
                    color = if (isTestingPing) MaterialTheme.colorScheme.primary else pingColor,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun PublicIpCard(
    state: DashboardUiState,
    isRtl: Boolean,
    onRefreshIp: () -> Unit
) {
    val clipboardManager = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800L)
            copied = false
        }
    }

    val flagEmoji = remember(state.countryCode) {
        countryCodeToFlag(state.countryCode)
    }

    val locationLine = remember(state.countryName, state.city, state.isp, isRtl) {
        buildList {
            if (state.countryName.isNotBlank()) add(state.countryName)
            if (state.city.isNotBlank() && state.city != state.countryName) add(state.city)
        }.joinToString(" · ").ifBlank {
            if (state.connectionState == VpnConnectionState.CONNECTED) {
                bi(isRtl, "برای دریافت موقعیت بروزرسانی کنید", "Tap refresh to check location")
            } else {
                bi(isRtl, "پس از اتصال IP جدید نمایش داده می‌شود", "Connect to check exit IP")
            }
        }
    }

    DashboardCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // پرچم کشور یا آیکون کره
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                if (flagEmoji.isNotEmpty()) {
                    Text(
                        text = flagEmoji,
                        fontSize = 23.sp
                    )
                } else {
                    GlobeGlyph(
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            // اطلاعات IP و کشور
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = bi(isRtl, "آی‌پی عمومی (از مسیر پروکسی)", "Public IP (via Proxy)"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(2.dp))

                when {
                    state.isLoadingIp -> {
                        Text(
                            text = bi(isRtl, "در حال استعلام...", "Fetching IP..."),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    state.publicIp.isNotBlank() -> {
                        Text(
                            text = forceLtr(state.publicIp),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    !state.ipError.isNullOrBlank() -> {
                        Text(
                            text = state.ipError,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    else -> {
                        Text(
                            text = forceLtr("---.---.---.---"),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = locationLine,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (state.isp.isNotBlank()) {
                    Text(
                        text = state.isp,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                    )
                }
            }

            // دکمه‌های کپی و بروزرسانی
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallActionIconButton(
                    enabled = state.publicIp.isNotBlank(),
                    containerColor = if (copied) {
                        ConnectedGreen.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                    },
                    onClick = {
                        if (state.publicIp.isNotBlank()) {
                            clipboardManager.setText(AnnotatedString(state.publicIp))
                            copied = true
                        }
                    }
                ) {
                    if (copied) {
                        CheckGlyph(
                            color = ConnectedGreen,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        CopyGlyph(
                            color = if (state.publicIp.isNotBlank()) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                SmallActionIconButton(
                    enabled = !state.isLoadingIp,
                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    onClick = onRefreshIp
                ) {
                    if (state.isLoadingIp) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(17.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        RefreshGlyph(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrafficStatsCard(
    downloadSpeedBytes: Long,
    uploadSpeedBytes: Long,
    totalDownloadBytes: Long,
    totalUploadBytes: Long,
    isRtl: Boolean
) {
    DashboardCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TrafficColumn(
                title = bi(isRtl, "دانلود", "Download"),
                speedText = forceLtr(formatSpeed(downloadSpeedBytes)),
                totalText = bi(isRtl, "کل: ", "Total: ") + forceLtr(formatBytes(totalDownloadBytes)),
                accentColor = DownloadAccent,
                isDownload = true,
                modifier = Modifier.weight(1f)
            )

            Box(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .width(1.dp)
                    .height(50.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
            )

            TrafficColumn(
                title = bi(isRtl, "آپلود", "Upload"),
                speedText = forceLtr(formatSpeed(uploadSpeedBytes)),
                totalText = bi(isRtl, "کل: ", "Total: ") + forceLtr(formatBytes(totalUploadBytes)),
                accentColor = UploadAccent,
                isDownload = false,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun TrafficColumn(
    title: String,
    speedText: String,
    totalText: String,
    accentColor: Color,
    isDownload: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                DirectionArrowGlyph(
                    isDown = isDownload,
                    color = accentColor,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Text(
            text = speedText,
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            ),
            maxLines = 1,
            color = MaterialTheme.colorScheme.onSurface
        )

        Text(
            text = totalText,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun LiveSpeedChartCard(
    downloadHistory: List<Long>,
    uploadHistory: List<Long>,
    isRtl: Boolean
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    val sampleCount = maxOf(downloadHistory.size, uploadHistory.size, 24)

    val paddedDownload = remember(downloadHistory, sampleCount) {
        padSamples(downloadHistory, sampleCount)
    }
    val paddedUpload = remember(uploadHistory, sampleCount) {
        padSamples(uploadHistory, sampleCount)
    }
    val peakSpeed = remember(paddedDownload, paddedUpload) {
        maxOf(
            paddedDownload.maxOrNull() ?: 0L,
            paddedUpload.maxOrNull() ?: 0L,
            64L * 1024L
        )
    }

    DashboardCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = bi(isRtl, "نمودار زنده سرعت", "Live Traffic Graph"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Text(
                    text = bi(isRtl, "سقف: ", "Peak: ") + forceLtr(formatSpeed(peakSpeed)),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp)
            ) {
                val width = size.width
                val height = size.height
                val topPad = 6.dp.toPx()
                val usableHeight = (height - topPad).coerceAtLeast(1f)

                // خطوط راهنمای افقی
                val gridLines = 3
                for (i in 0..gridLines) {
                    val y = topPad + (usableHeight / gridLines) * i
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(width, y),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                // رسم منحنی آپلود (لایه زیرین)
                drawSmoothSeries(
                    samples = paddedUpload,
                    peak = peakSpeed,
                    width = width,
                    topPad = topPad,
                    usableHeight = usableHeight,
                    bottomY = height,
                    lineColor = UploadAccent,
                    fillAlpha = 0.16f
                )

                // رسم منحنی دانلود (لایه رویی)
                drawSmoothSeries(
                    samples = paddedDownload,
                    peak = peakSpeed,
                    width = width,
                    topPad = topPad,
                    usableHeight = usableHeight,
                    bottomY = height,
                    lineColor = DownloadAccent,
                    fillAlpha = 0.24f
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ChartLegendItem(
                    color = DownloadAccent,
                    label = bi(isRtl, "دانلود", "Download")
                )
                ChartLegendItem(
                    color = UploadAccent,
                    label = bi(isRtl, "آپلود", "Upload")
                )
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSmoothSeries(
    samples: List<Long>,
    peak: Long,
    width: Float,
    topPad: Float,
    usableHeight: Float,
    bottomY: Float,
    lineColor: Color,
    fillAlpha: Float
) {
    if (samples.size < 2 || peak <= 0L) return

    val stepX = width / (samples.size - 1).toFloat()
    val points = samples.mapIndexed { index, value ->
        val ratio = (value.toFloat() / peak.toFloat()).coerceIn(0f, 1f)
        Offset(
            x = index * stepX,
            y = topPad + usableHeight * (1f - ratio)
        )
    }

    val strokePath = Path().apply {
        moveTo(points.first().x, points.first().y)
        for (i in 0 until points.lastIndex) {
            val p0 = points[i]
            val p1 = points[i + 1]
            val midX = (p0.x + p1.x) * 0.5f
            cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
        }
    }

    val fillPath = Path().apply {
        addPath(strokePath)
        lineTo(points.last().x, bottomY)
        lineTo(points.first().x, bottomY)
        close()
    }

    drawPath(
        path = fillPath,
        brush = Brush.verticalGradient(
            colors = listOf(
                lineColor.copy(alpha = fillAlpha),
                Color.Transparent
            ),
            startY = topPad,
            endY = bottomY
        )
    )

    drawPath(
        path = strokePath,
        color = lineColor,
        style = Stroke(
            width = 2.2.dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    )
}

@Composable
private fun ChartLegendItem(
    color: Color,
    label: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(width = 12.dp, height = 4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun DashboardCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
        ),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        content()
    }
}

@Composable
private fun SmallActionIconButton(
    enabled: Boolean,
    containerColor: Color,
    onClick: () -> Unit,
    size: Dp = 38.dp,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp))
            .background(containerColor)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

// --- آیکون‌های برداری سبک بدون نیاز به وابستگی material-icons-extended ---

@Composable
private fun PowerGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.11f
        val inset = strokeWidth * 1.15f
        val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)

        drawArc(
            color = color,
            startAngle = -55f,
            sweepAngle = 290f,
            useCenter = false,
            topLeft = Offset(inset, inset + size.height * 0.04f),
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        )

        drawLine(
            color = color,
            start = Offset(size.width * 0.5f, size.height * 0.10f),
            end = Offset(size.width * 0.5f, size.height * 0.47f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun ServerGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = size.minDimension * 0.09f)
        val pad = size.width * 0.10f
        val boxWidth = size.width - pad * 2f
        val boxHeight = size.height * 0.34f
        val radius = CornerRadius(size.minDimension * 0.14f)

        drawRoundRect(
            color = color,
            topLeft = Offset(pad, size.height * 0.12f),
            size = Size(boxWidth, boxHeight),
            cornerRadius = radius,
            style = stroke
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(pad, size.height * 0.54f),
            size = Size(boxWidth, boxHeight),
            cornerRadius = radius,
            style = stroke
        )
        drawCircle(
            color = color,
            radius = size.minDimension * 0.06f,
            center = Offset(size.width * 0.27f, size.height * 0.29f)
        )
        drawCircle(
            color = color,
            radius = size.minDimension * 0.06f,
            center = Offset(size.width * 0.27f, size.height * 0.71f)
        )
    }
}

@Composable
private fun PingGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val barWidth = size.width * 0.19f
        val radius = CornerRadius(barWidth * 0.5f)
        val heights = listOf(0.38f, 0.64f, 0.90f)
        val xs = listOf(0.14f, 0.41f, 0.68f)

        for (i in heights.indices) {
            val h = size.height * heights[i]
            drawRoundRect(
                color = color,
                topLeft = Offset(size.width * xs[i], size.height - h),
                size = Size(barWidth, h),
                cornerRadius = radius
            )
        }
    }
}

@Composable
private fun GlobeGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.09f
        val stroke = Stroke(width = strokeWidth)
        val pad = strokeWidth
        val diameter = size.minDimension - pad * 2f
        val center = Offset(size.width / 2f, size.height / 2f)

        drawCircle(
            color = color,
            radius = diameter / 2f,
            center = center,
            style = stroke
        )
        drawOval(
            color = color,
            topLeft = Offset(center.x - diameter * 0.24f, pad),
            size = Size(diameter * 0.48f, diameter),
            style = stroke
        )
        drawLine(
            color = color,
            start = Offset(pad, center.y),
            end = Offset(size.width - pad, center.y),
            strokeWidth = strokeWidth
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

        // سر فلش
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
private fun DirectionArrowGlyph(
    isDown: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.16f
        val cx = size.width * 0.5f
        val topY = size.height * 0.16f
        val bottomY = size.height * 0.84f

        drawLine(
            color = color,
            start = Offset(cx, topY),
            end = Offset(cx, bottomY),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )

        val head = Path().apply {
            if (isDown) {
                moveTo(size.width * 0.22f, size.height * 0.56f)
                lineTo(cx, bottomY)
                lineTo(size.width * 0.78f, size.height * 0.56f)
            } else {
                moveTo(size.width * 0.22f, size.height * 0.44f)
                lineTo(cx, topY)
                lineTo(size.width * 0.78f, size.height * 0.44f)
            }
        }
        drawPath(
            path = head,
            color = color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun ChevronGlyph(
    isRtl: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val path = Path().apply {
            if (isRtl) {
                moveTo(size.width * 0.62f, size.height * 0.22f)
                lineTo(size.width * 0.34f, size.height * 0.50f)
                lineTo(size.width * 0.62f, size.height * 0.78f)
            } else {
                moveTo(size.width * 0.38f, size.height * 0.22f)
                lineTo(size.width * 0.66f, size.height * 0.50f)
                lineTo(size.width * 0.38f, size.height * 0.78f)
            }
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(
                width = size.minDimension * 0.12f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}

// --- توابع کمکی فرمت‌دهی و RTL/LTR ---

private fun bi(isRtl: Boolean, fa: String, en: String): String = if (isRtl) fa else en

private fun forceLtr(text: String): String = "\u2066$text\u2069"

private fun padSamples(samples: List<Long>, targetSize: Int): List<Long> {
    if (samples.size >= targetSize) return samples.takeLast(targetSize)
    return List(targetSize - samples.size) { 0L } + samples
}

private fun formatDuration(totalSeconds: Long): String {
    val safe = totalSeconds.coerceAtLeast(0L)
    val hours = safe / 3600L
    val minutes = (safe % 3600L) / 60L
    val seconds = safe % 60L
    return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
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

private fun formatSpeed(bytesPerSec: Long): String = "${formatBytes(bytesPerSec)}/s"

private fun countryCodeToFlag(countryCode: String): String {
    val code = countryCode.trim().uppercase(Locale.US)
    if (code.length != 2 || !code[0].isLetter() || !code[1].isLetter()) return ""
    val first = Character.codePointAt(code, 0) - 0x41 + 0x1F1E6
    val second = Character.codePointAt(code, 1) - 0x41 + 0x1F1E6
    return String(Character.toChars(first)) + String(Character.toChars(second))
}
