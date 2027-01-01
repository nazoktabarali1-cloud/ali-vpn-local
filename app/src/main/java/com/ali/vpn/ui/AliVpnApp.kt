package com.ali.vpn.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ali.vpn.core.AetherPrefs
import com.ali.vpn.core.DisruptionPipeline
import com.ali.vpn.core.MtprotoProxyStore
import com.ali.vpn.core.ResiliencePrefs
import com.ali.vpn.core.SlipNetPrefs
import java.util.Locale

enum class AliVpnTab {
    DASHBOARD,
    SERVERS,
    SUBSCRIPTIONS,
    SETTINGS
}

private val ShellConnectedGreen = Color(0xFF10B981)
private val ShellConnectingAmber = Color(0xFFF59E0B)
private val ShellCyan = Color(0xFF00E5FF)
private val ShellTelegramBlue = Color(0xFF38BDF8)

@Composable
fun AliVpnApp(
    dashboardState: DashboardUiState,
    serversState: ServersUiState,
    subscriptionsState: SubscriptionsUiState,
    themeMode: ThemeMode,
    selectedAccentKey: String,
    languageCode: String,
    onThemeModeChange: (ThemeMode) -> Unit,
    onAccentChange: (String) -> Unit,
    onLanguageChange: (String) -> Unit,
    onToggleConnection: () -> Unit,
    onRefreshIp: () -> Unit,
    onTestActivePing: () -> Unit,
    onSelectServer: (ServerItemUi) -> Unit,
    onTestSinglePing: (ServerItemUi) -> Unit,
    onTestAllPings: () -> Unit,
    onSelectSubscription: (SubscriptionItemUi) -> Unit,
    onAddSubscriptionUrl: (name: String, url: String, autoUpdate: Boolean) -> Unit,
    onImportDirectConfig: (name: String, rawConfig: String) -> Unit,
    onUpdateSubscription: (SubscriptionItemUi) -> Unit,
    onUpdateAllSubscriptions: () -> Unit,
    onEditSubscription: (id: String, newName: String, newUrl: String, autoUpdate: Boolean) -> Unit,
    onDeleteSubscription: (SubscriptionItemUi) -> Unit,
    modifier: Modifier = Modifier,
    accentOptions: List<AccentSwatchUi> = remember { defaultAccentSwatches() },
    appVersion: String = "1.0.0",
    initialTab: AliVpnTab = AliVpnTab.DASHBOARD,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onResetUiSettings: () -> Unit = {},
    onCoreSettingsChanged: (VpnCoreSettings) -> Unit = {},
    onOpenCloudSync: () -> Unit = {},
    onOpenLogs: () -> Unit = {},
    onOpenTools: () -> Unit = {},
    onOpenPro: () -> Unit = {},
    onOpenSmart: () -> Unit = {},
    onOpenDisruption: () -> Unit = {},
    onOpenMtproto: () -> Unit = {}
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    var currentTabName by rememberSaveable { mutableStateOf(initialTab.name) }
    val currentTab = remember(currentTabName) {
        runCatching { AliVpnTab.valueOf(currentTabName) }.getOrDefault(AliVpnTab.DASHBOARD)
    }

    var coreSettings by remember(context) {
        mutableStateOf(VpnSettingsPrefs.load(context))
    }

    val isRtl = remember(languageCode) {
        languageCode.lowercase(Locale.US).startsWith("fa")
    }
    val isConnected = dashboardState.connectionState == VpnConnectionState.CONNECTED

    val settingsUiState = remember(
        themeMode,
        selectedAccentKey,
        languageCode,
        coreSettings,
        isConnected,
        appVersion
    ) {
        coreSettings.applyTo(
            VpnSettingsUiState(
                themeMode = themeMode,
                selectedAccentKey = selectedAccentKey,
                languageCode = languageCode,
                isVpnConnected = isConnected,
                appVersion = appVersion
            )
        )
    }

    val disruptionBadgeText = remember(context, currentTab, isRtl, isConnected) {
        val profile = ResiliencePrefs.getProfile(context)
        val mtu = DisruptionPipeline.recommendedMtu(context)
        val aetherOn = AetherPrefs.load(context).enabled
        val slipOn = SlipNetPrefs.load(context).enabled
        val modeSuffix = when {
            aetherOn -> " · Aether"
            slipOn -> " · SlipNet"
            else -> ""
        }
        if (isRtl) {
            "ضد اختلال: ${profile.titleFa} · MTU $mtu$modeSuffix"
        } else {
            "Anti-Disruption: ${profile.id.uppercase(Locale.US)} · MTU $mtu$modeSuffix"
        }
    }

    val mtprotoCount = remember(context, currentTab) {
        MtprotoProxyStore.loadAll(context).size
    }

    CompositionLocalProvider(
        LocalLayoutDirection provides if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                AliVpnTopHeader(
                    currentTab = currentTab,
                    connectionState = dashboardState.connectionState,
                    activeServerName = dashboardState.activeServerName,
                    themeMode = themeMode,
                    isRtl = isRtl,
                    onStatusClick = {
                        if (currentTab != AliVpnTab.DASHBOARD) {
                            currentTabName = AliVpnTab.DASHBOARD.name
                        }
                    },
                    onOpenSmart = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenSmart()
                    },
                    onOpenPro = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenPro()
                    },
                    onOpenTools = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenTools()
                    },
                    onOpenLogs = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenLogs()
                    },
                    onOpenCloudSync = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenCloudSync()
                    },
                    onCycleTheme = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onThemeModeChange(nextThemeMode(themeMode))
                    }
                )
            },
            bottomBar = {
                AliVpnBottomNavBar(
                    currentTab = currentTab,
                    isConnected = isConnected,
                    isRtl = isRtl,
                    onSelectTab = { tab ->
                        if (tab != currentTab) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            currentTabName = tab.name
                        }
                    }
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                Crossfade(
                    targetState = currentTab,
                    animationSpec = tween(durationMillis = 190),
                    label = "aliVpnTabTransition"
                ) { tab ->
                    when (tab) {
                        AliVpnTab.DASHBOARD -> {
                            Column(modifier = Modifier.fillMaxSize()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    DisruptionQuickBanner(
                                        text = disruptionBadgeText,
                                        isRtl = isRtl,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onOpenDisruption()
                                        }
                                    )
                                    MtprotoQuickChip(
                                        count = mtprotoCount,
                                        isRtl = isRtl,
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onOpenMtproto()
                                        }
                                    )
                                }
                                Box(modifier = Modifier.weight(1f)) {
                                    DashboardScreen(
                                        state = dashboardState,
                                        onToggleConnection = onToggleConnection,
                                        onRefreshIp = onRefreshIp,
                                        onOpenServers = { currentTabName = AliVpnTab.SERVERS.name },
                                        onTestPing = onTestActivePing,
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }

                        AliVpnTab.SERVERS -> {
                            ServersScreen(
                                state = serversState,
                                onSelectServer = onSelectServer,
                                onTestSinglePing = onTestSinglePing,
                                onTestAllPings = onTestAllPings,
                                onOpenSubscriptions = {
                                    currentTabName = AliVpnTab.SUBSCRIPTIONS.name
                                },
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
                            )
                        }

                        AliVpnTab.SUBSCRIPTIONS -> {
                            SubscriptionsScreen(
                                state = subscriptionsState,
                                onSelectSubscription = onSelectSubscription,
                                onAddSubscriptionUrl = onAddSubscriptionUrl,
                                onImportDirectConfig = onImportDirectConfig,
                                onUpdateSubscription = onUpdateSubscription,
                                onUpdateAllSubscriptions = onUpdateAllSubscriptions,
                                onEditSubscription = onEditSubscription,
                                onDeleteSubscription = onDeleteSubscription,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
                            )
                        }

                        AliVpnTab.SETTINGS -> {
                            Column(modifier = Modifier.fillMaxSize()) {
                                DisruptionSettingsCard(
                                    statusText = disruptionBadgeText,
                                    isRtl = isRtl,
                                    onOpenDisruption = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onOpenDisruption()
                                    }
                                )
                                MtprotoSettingsCard(
                                    count = mtprotoCount,
                                    isRtl = isRtl,
                                    onOpenMtproto = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onOpenMtproto()
                                    }
                                )
                                Box(modifier = Modifier.weight(1f)) {
                                    SettingsScreen(
                                        state = settingsUiState,
                                        onThemeModeChange = onThemeModeChange,
                                        onAccentChange = onAccentChange,
                                        onLanguageChange = onLanguageChange,
                                        onIpStackChange = { mode ->
                                            val updated = VpnSettingsPrefs.updateIpStack(context, mode)
                                            coreSettings = updated
                                            onCoreSettingsChanged(updated)
                                        },
                                        onAllowLanChange = { allowLan ->
                                            val updated = VpnSettingsPrefs.updateAllowLan(context, allowLan)
                                            coreSettings = updated
                                            onCoreSettingsChanged(updated)
                                        },
                                        onDnsChange = { mode, primary, fallback, fakeIp ->
                                            val updated = VpnSettingsPrefs.updateDns(
                                                context = context,
                                                mode = mode,
                                                primaryDns = primary,
                                                fallbackDns = fallback,
                                                fakeIpEnabled = fakeIp
                                            )
                                            coreSettings = updated
                                            onCoreSettingsChanged(updated)
                                        },
                                        onSplitTunnelChange = { mode, packages ->
                                            val updated = VpnSettingsPrefs.updateSplitTunnel(
                                                context = context,
                                                mode = mode,
                                                packages = packages
                                            )
                                            coreSettings = updated
                                            onCoreSettingsChanged(updated)
                                        },
                                        onResetDefaults = {
                                            val defaults = VpnSettingsPrefs.reset(context)
                                            coreSettings = defaults
                                            onCoreSettingsChanged(defaults)
                                            onResetUiSettings()
                                        },
                                        accentOptions = accentOptions,
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                                    )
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
private fun DisruptionQuickBanner(
    text: String,
    isRtl: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = ShellCyan.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, ShellCyan.copy(alpha = 0.35f)),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                TopBarSmartGlyph(
                    color = ShellCyan,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelSmall,
                    color = ShellCyan,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = bi(isRtl, "باز ‹", "Open ›"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun MtprotoQuickChip(
    count: Int,
    isRtl: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = ShellTelegramBlue.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, ShellTelegramBlue.copy(alpha = 0.45f)),
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = bi(isRtl, "MTProto", "MTProto"),
                style = MaterialTheme.typography.labelSmall,
                color = ShellTelegramBlue,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            if (count > 0) {
                Text(
                    text = "$count",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun DisruptionSettingsCard(
    statusText: String,
    isRtl: Boolean,
    onOpenDisruption: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF07111A),
        border = BorderStroke(1.dp, ShellCyan.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onOpenDisruption)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ShellCyan.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    TopBarSmartGlyph(
                        color = ShellCyan,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = bi(isRtl, "مرکز ضد اختلال (Auto-Pilot)", "Anti-Disruption Center"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = ShellCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = bi(
                            isRtl,
                            "هوشمند · Clean IP · Xray Fragment · SlipNet · Aether",
                            "Auto-Pilot · Clean IP · Xray Fragment · SlipNet · Aether"
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                text = bi(isRtl, "باز کردن", "Manage"),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = ShellCyan
            )
        }
    }
}

@Composable
private fun MtprotoSettingsCard(
    count: Int,
    isRtl: Boolean,
    onOpenMtproto: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF07111A),
        border = BorderStroke(1.dp, ShellTelegramBlue.copy(alpha = 0.42f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onOpenMtproto)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = bi(isRtl, "پروکسی MTProto تلگرام", "Telegram MTProto Proxy"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = bi(
                        isRtl,
                        "اتصال مستقیم فقط برای تلگرام بدون نیاز به کانفیگ VPN ($count ذخیره)",
                        "Direct Telegram-only proxy without VPN config ($count saved)"
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = ShellTelegramBlue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = bi(isRtl, "مدیریت", "Open"),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = ShellTelegramBlue
            )
        }
    }
}

@Composable
private fun AliVpnTopHeader(
    currentTab: AliVpnTab,
    connectionState: VpnConnectionState,
    activeServerName: String,
    themeMode: ThemeMode,
    isRtl: Boolean,
    onStatusClick: () -> Unit,
    onOpenSmart: () -> Unit,
    onOpenPro: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenCloudSync: () -> Unit,
    onCycleTheme: () -> Unit
) {
    val statusColor by animateColorAsState(
        targetValue = when (connectionState) {
            VpnConnectionState.CONNECTED -> ShellConnectedGreen
            VpnConnectionState.CONNECTING, VpnConnectionState.DISCONNECTING -> ShellConnectingAmber
            VpnConnectionState.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(250),
        label = "headerStatusColor"
    )

    val statusText = when (connectionState) {
        VpnConnectionState.CONNECTED -> bi(isRtl, "متصل", "Online")
        VpnConnectionState.CONNECTING -> bi(isRtl, "اتصال...", "Connecting")
        VpnConnectionState.DISCONNECTING -> bi(isRtl, "قطع...", "Stopping")
        VpnConnectionState.DISCONNECTED -> bi(isRtl, "آفلاین", "Offline")
    }

    val subtitleText = when {
        activeServerName.isNotBlank() && connectionState == VpnConnectionState.CONNECTED -> activeServerName
        currentTab == AliVpnTab.DASHBOARD -> bi(isRtl, "هسته Mihomo · TUN", "Mihomo Core · TUN")
        currentTab == AliVpnTab.SERVERS -> bi(isRtl, "انتخاب و تست سرور", "Nodes & Latency")
        currentTab == AliVpnTab.SUBSCRIPTIONS -> bi(isRtl, "مدیریت پروفایل‌ها", "Manage Profiles")
        else -> bi(isRtl, "پیکربندی برنامه", "App Configuration")
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    val shieldTint = if (connectionState == VpnConnectionState.CONNECTED) {
                        ShellConnectedGreen
                    } else {
                        MaterialTheme.colorScheme.primary
                    }

                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(shieldTint.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        BrandShieldGlyph(
                            color = shieldTint,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = forceLtr("Ali VPN"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                        Text(
                            text = subtitleText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(4.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = statusColor.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.28f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onStatusClick)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(statusColor)
                            )
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = statusColor,
                                maxLines = 1
                            )
                        }
                    }

                    TopHeaderIconButton(onClick = onOpenSmart) {
                        TopBarSmartGlyph(
                            color = ShellConnectedGreen,
                            modifier = Modifier.size(15.dp)
                        )
                    }

                    TopHeaderIconButton(onClick = onOpenPro) {
                        TopBarProGlyph(
                            color = ShellConnectingAmber,
                            modifier = Modifier.size(15.dp)
                        )
                    }

                    TopHeaderIconButton(onClick = onOpenTools) {
                        TopBarToolsGlyph(
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(14.dp)
                        )
                    }

                    TopHeaderIconButton(onClick = onOpenLogs) {
                        TopBarLogsGlyph(
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(14.dp)
                        )
                    }

                    TopHeaderIconButton(onClick = onOpenCloudSync) {
                        TopBarCloudGlyph(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                    }

                    TopHeaderIconButton(onClick = onCycleTheme) {
                        ThemeCycleGlyph(
                            themeMode = themeMode,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            )
        }
    }
}

@Composable
private fun TopHeaderIconButton(
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        ),
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

@Composable
private fun AliVpnBottomNavBar(
    currentTab: AliVpnTab,
    isConnected: Boolean,
    isRtl: Boolean,
    onSelectTab: (AliVpnTab) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.38f))
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                BottomNavItem(
                    label = bi(isRtl, "داشبورد", "Dashboard"),
                    selected = currentTab == AliVpnTab.DASHBOARD,
                    showConnectedDot = isConnected,
                    onClick = { onSelectTab(AliVpnTab.DASHBOARD) },
                    modifier = Modifier.weight(1f)
                ) { color ->
                    DashboardTabGlyph(color = color, modifier = Modifier.size(20.dp))
                }

                BottomNavItem(
                    label = bi(isRtl, "سرورها", "Servers"),
                    selected = currentTab == AliVpnTab.SERVERS,
                    showConnectedDot = false,
                    onClick = { onSelectTab(AliVpnTab.SERVERS) },
                    modifier = Modifier.weight(1f)
                ) { color ->
                    ServersTabGlyph(color = color, modifier = Modifier.size(20.dp))
                }

                BottomNavItem(
                    label = bi(isRtl, "اشتراک‌ها", "Profiles"),
                    selected = currentTab == AliVpnTab.SUBSCRIPTIONS,
                    showConnectedDot = false,
                    onClick = { onSelectTab(AliVpnTab.SUBSCRIPTIONS) },
                    modifier = Modifier.weight(1f)
                ) { color ->
                    SubscriptionsTabGlyph(color = color, modifier = Modifier.size(20.dp))
                }

                BottomNavItem(
                    label = bi(isRtl, "تنظیمات", "Settings"),
                    selected = currentTab == AliVpnTab.SETTINGS,
                    showConnectedDot = false,
                    onClick = { onSelectTab(AliVpnTab.SETTINGS) },
                    modifier = Modifier.weight(1f)
                ) { color ->
                    SettingsTabGlyph(color = color, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun BottomNavItem(
    label: String,
    selected: Boolean,
    showConnectedDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (Color) -> Unit
) {
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(180),
        label = "navItemColor"
    )
    val pillColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(180),
        label = "navPillColor"
    )

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(pillColor)
                .padding(horizontal = 16.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            icon(contentColor)

            if (showConnectedDot) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(ShellConnectedGreen)
                )
            }
        }

        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            ),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// --- آیکون‌های برداری سبک بدون نیاز به material-icons-extended ---

@Composable
private fun BrandShieldGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.10f
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val shield = Path().apply {
            moveTo(size.width * 0.50f, size.height * 0.08f)
            lineTo(size.width * 0.85f, size.height * 0.22f)
            lineTo(size.width * 0.85f, size.height * 0.50f)
            quadraticBezierTo(size.width * 0.82f, size.height * 0.78f, size.width * 0.50f, size.height * 0.92f)
            quadraticBezierTo(size.width * 0.18f, size.height * 0.78f, size.width * 0.15f, size.height * 0.50f)
            lineTo(size.width * 0.15f, size.height * 0.22f)
            close()
        }
        drawPath(path = shield, color = color, style = stroke)

        val check = Path().apply {
            moveTo(size.width * 0.34f, size.height * 0.50f)
            lineTo(size.width * 0.46f, size.height * 0.62f)
            lineTo(size.width * 0.68f, size.height * 0.38f)
        }
        drawPath(path = check, color = color, style = stroke)
    }
}

@Composable
private fun TopBarSmartGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val bolt = Path().apply {
            moveTo(size.width * 0.58f, size.height * 0.06f)
            lineTo(size.width * 0.22f, size.height * 0.54f)
            lineTo(size.width * 0.50f, size.height * 0.54f)
            lineTo(size.width * 0.42f, size.height * 0.94f)
            lineTo(size.width * 0.78f, size.height * 0.46f)
            lineTo(size.width * 0.50f, size.height * 0.46f)
            close()
        }
        drawPath(
            path = bolt,
            color = color,
            style = Stroke(width = size.minDimension * 0.10f, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun TopBarProGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val p = Path().apply {
            moveTo(size.width * 0.50f, size.height * 0.08f)
            lineTo(size.width * 0.62f, size.height * 0.36f)
            lineTo(size.width * 0.92f, size.height * 0.39f)
            lineTo(size.width * 0.69f, size.height * 0.58f)
            lineTo(size.width * 0.76f, size.height * 0.88f)
            lineTo(size.width * 0.50f, size.height * 0.72f)
            lineTo(size.width * 0.24f, size.height * 0.88f)
            lineTo(size.width * 0.31f, size.height * 0.58f)
            lineTo(size.width * 0.08f, size.height * 0.39f)
            lineTo(size.width * 0.38f, size.height * 0.36f)
            close()
        }
        drawPath(
            path = p,
            color = color,
            style = Stroke(width = size.minDimension * 0.10f, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun TopBarToolsGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val r = CornerRadius(size.minDimension * 0.12f)
        val stroke = Stroke(width = size.minDimension * 0.10f)
        val cell = size.minDimension * 0.34f
        val gap = size.minDimension * 0.12f
        val start = size.minDimension * 0.10f

        drawRoundRect(color = color, topLeft = Offset(start, start), size = Size(cell, cell), cornerRadius = r, style = stroke)
        drawRoundRect(color = color, topLeft = Offset(start + cell + gap, start), size = Size(cell, cell), cornerRadius = r, style = stroke)
        drawRoundRect(color = color, topLeft = Offset(start, start + cell + gap), size = Size(cell, cell), cornerRadius = r, style = stroke)
        drawRoundRect(color = color, topLeft = Offset(start + cell + gap, start + cell + gap), size = Size(cell, cell), cornerRadius = r, style = stroke)
    }
}

@Composable
private fun TopBarLogsGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val sw = size.minDimension * 0.12f
        val ys = listOf(0.24f, 0.50f, 0.76f)
        val ends = listOf(0.84f, 0.72f, 0.56f)
        for (i in ys.indices) {
            val y = size.height * ys[i]
            drawLine(
                color = color,
                start = Offset(size.width * 0.16f, y),
                end = Offset(size.width * ends[i], y),
                strokeWidth = sw,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun TopBarCloudGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(
            width = size.minDimension * 0.105f,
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
private fun ThemeCycleGlyph(
    themeMode: ThemeMode,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.11f
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = size.minDimension * 0.36f

        when (themeMode) {
            ThemeMode.LIGHT -> {
                drawCircle(
                    color = color,
                    radius = radius * 0.65f,
                    center = center,
                    style = Stroke(width = strokeWidth)
                )
                val inner = radius * 0.98f
                val outer = radius * 1.25f
                val offsets = listOf(
                    Offset(0f, -1f), Offset(0f, 1f),
                    Offset(-1f, 0f), Offset(1f, 0f),
                    Offset(0.7f, -0.7f), Offset(-0.7f, 0.7f),
                    Offset(-0.7f, -0.7f), Offset(0.7f, 0.7f)
                )
                offsets.forEach { dir ->
                    drawLine(
                        color = color,
                        start = Offset(center.x + dir.x * inner, center.y + dir.y * inner),
                        end = Offset(center.x + dir.x * outer, center.y + dir.y * outer),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                }
            }

            ThemeMode.DARK, ThemeMode.AMOLED -> {
                drawArc(
                    color = color,
                    startAngle = 40f,
                    sweepAngle = 250f,
                    useCenter = false,
                    topLeft = Offset(center.x - radius, center.y - radius),
                    size = Size(radius * 2f, radius * 2f),
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
                if (themeMode == ThemeMode.AMOLED) {
                    drawCircle(
                        color = color,
                        radius = size.minDimension * 0.10f,
                        center = Offset(size.width * 0.68f, size.height * 0.34f)
                    )
                }
            }

            ThemeMode.SYSTEM -> {
                drawCircle(
                    color = color,
                    radius = radius,
                    center = center,
                    style = Stroke(width = strokeWidth)
                )
                drawArc(
                    color = color,
                    startAngle = -90f,
                    sweepAngle = 180f,
                    useCenter = true,
                    topLeft = Offset(center.x - radius, center.y - radius),
                    size = Size(radius * 2f, radius * 2f)
                )
            }
        }
    }
}

@Composable
private fun DashboardTabGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.10f
        val pad = size.minDimension * 0.12f
        val arcSize = Size(size.width - pad * 2f, size.height - pad * 2f)
        drawArc(
            color = color,
            startAngle = 145f,
            sweepAngle = 250f,
            useCenter = false,
            topLeft = Offset(pad, pad),
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        )
        val center = Offset(size.width * 0.50f, size.height * 0.56f)
        drawLine(
            color = color,
            start = center,
            end = Offset(size.width * 0.70f, size.height * 0.34f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        drawCircle(
            color = color,
            radius = size.minDimension * 0.08f,
            center = center
        )
    }
}

@Composable
private fun ServersTabGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = size.minDimension * 0.095f)
        val pad = size.width * 0.10f
        val boxW = size.width - pad * 2f
        val boxH = size.height * 0.33f
        val r = CornerRadius(size.minDimension * 0.14f)

        drawRoundRect(
            color = color,
            topLeft = Offset(pad, size.height * 0.12f),
            size = Size(boxW, boxH),
            cornerRadius = r,
            style = stroke
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(pad, size.height * 0.55f),
            size = Size(boxW, boxH),
            cornerRadius = r,
            style = stroke
        )
        drawCircle(
            color = color,
            radius = size.minDimension * 0.06f,
            center = Offset(size.width * 0.27f, size.height * 0.285f)
        )
        drawCircle(
            color = color,
            radius = size.minDimension * 0.06f,
            center = Offset(size.width * 0.27f, size.height * 0.715f)
        )
    }
}

@Composable
private fun SubscriptionsTabGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = size.minDimension * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val top = Path().apply {
            moveTo(size.width * 0.50f, size.height * 0.14f)
            lineTo(size.width * 0.88f, size.height * 0.34f)
            lineTo(size.width * 0.50f, size.height * 0.54f)
            lineTo(size.width * 0.12f, size.height * 0.34f)
            close()
        }
        drawPath(path = top, color = color, style = stroke)

        val mid = Path().apply {
            moveTo(size.width * 0.14f, size.height * 0.54f)
            lineTo(size.width * 0.50f, size.height * 0.72f)
            lineTo(size.width * 0.86f, size.height * 0.54f)
        }
        drawPath(path = mid, color = color, style = stroke)

        val bot = Path().apply {
            moveTo(size.width * 0.14f, size.height * 0.72f)
            lineTo(size.width * 0.50f, size.height * 0.90f)
            lineTo(size.width * 0.86f, size.height * 0.72f)
        }
        drawPath(path = bot, color = color, style = stroke)
    }
}

@Composable
private fun SettingsTabGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.10f
        val left = size.width * 0.12f
        val right = size.width * 0.88f
        val ys = listOf(0.24f, 0.50f, 0.76f)
        val knobs = listOf(0.35f, 0.68f, 0.44f)
        val knobR = size.minDimension * 0.10f

        for (i in ys.indices) {
            val y = size.height * ys[i]
            val kx = size.width * knobs[i]
            drawLine(
                color = color,
                start = Offset(left, y),
                end = Offset((kx - knobR * 1.2f).coerceAtLeast(left), y),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round
            )
            drawLine(
                color = color,
                start = Offset((kx + knobR * 1.2f).coerceAtMost(right), y),
                end = Offset(right, y),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round
            )
            drawCircle(
                color = color,
                radius = knobR,
                center = Offset(kx, y),
                style = Stroke(width = strokeWidth)
            )
        }
    }
}

// --- توابع کمکی ---

private fun nextThemeMode(current: ThemeMode): ThemeMode = when (current) {
    ThemeMode.SYSTEM -> ThemeMode.LIGHT
    ThemeMode.LIGHT -> ThemeMode.DARK
    ThemeMode.DARK -> ThemeMode.AMOLED
    ThemeMode.AMOLED -> ThemeMode.SYSTEM
}

private fun bi(isRtl: Boolean, fa: String, en: String): String = if (isRtl) fa else en

private fun forceLtr(text: String): String = "\u2066$text\u2069"
