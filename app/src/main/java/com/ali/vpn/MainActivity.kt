package com.ali.vpn

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.util.Base64
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.ali.vpn.core.AetherPrefs
import com.ali.vpn.core.AetherUriParser
import com.ali.vpn.core.AppShortcutHelper
import com.ali.vpn.core.ClipboardConfigDetector
import com.ali.vpn.core.DetectedConfigType
import com.ali.vpn.core.DisruptionPipeline
import com.ali.vpn.core.NodeFilterHelper
import com.ali.vpn.core.ProxyUriParser
import com.ali.vpn.core.RoutingRulesManager
import com.ali.vpn.core.SlipNetPrefs
import com.ali.vpn.core.SubscriptionAutoUpdater
import com.ali.vpn.core.VpnLatencyHistory
import com.ali.vpn.sync.CloudSyncConfig
import com.ali.vpn.sync.CloudSyncManager
import com.ali.vpn.sync.CloudSyncPrefs
import com.ali.vpn.ui.AccentPalette
import com.ali.vpn.ui.AccentSwatchUi
import com.ali.vpn.ui.AliVpnApp
import com.ali.vpn.ui.AliVpnTheme
import com.ali.vpn.ui.AndroidProDialog
import com.ali.vpn.ui.AppLanguage
import com.ali.vpn.ui.CloudSyncDialog
import com.ali.vpn.ui.DashboardUiState
import com.ali.vpn.ui.DisruptionCenterDialog
import com.ali.vpn.ui.IpInfoFetcher
import com.ali.vpn.ui.LogsDialog
import com.ali.vpn.ui.ServerItemUi
import com.ali.vpn.ui.ServersUiState
import com.ali.vpn.ui.SmartUpdateDialog
import com.ali.vpn.ui.SplitTunnelMode
import com.ali.vpn.ui.SubscriptionItemUi
import com.ali.vpn.ui.SubscriptionSourceType
import com.ali.vpn.ui.SubscriptionsUiState
import com.ali.vpn.ui.ToolsHubDialog
import com.ali.vpn.ui.UiPrefs
import com.ali.vpn.ui.UiSettings
import com.ali.vpn.ui.VpnConnectionState
import com.ali.vpn.ui.VpnCoreSettings
import com.ali.vpn.ui.VpnSettingsPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity() {

    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var timerJob: Job? = null
    private var ipJob: Job? = null
    private var batchPingJob: Job? = null

    private var pendingProfileId: String? = null
    private var pendingProfileName: String? = null
    private var lastKnownConnected = false
    private var lastOfferedClipboardHash: Int = 0

    private val snackbarHostState = SnackbarHostState()

    // وضعیت‌های Compose
    private var uiSettings by mutableStateOf(UiSettings())
    private var dashboardState by mutableStateOf(DashboardUiState())
    private var serversState by mutableStateOf(ServersUiState())
    private var subscriptionsState by mutableStateOf(SubscriptionsUiState())

    // وضعیت‌های دیالوگ‌ها
    private var showCloudSyncDialog by mutableStateOf(false)
    private var showLogsDialog by mutableStateOf(false)
    private var showToolsHub by mutableStateOf(false)
    private var showProDialog by mutableStateOf(false)
    private var showSmartDialog by mutableStateOf(false)
    private var showDisruptionDialog by mutableStateOf(false)
    private var cloudSyncConfig by mutableStateOf(CloudSyncConfig())
    private var isCloudSyncing by mutableStateOf(false)
    private var cloudSyncMessage by mutableStateOf<String?>(null)
    private var cloudSyncIsError by mutableStateOf(false)

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val pid = pendingProfileId
            val pname = pendingProfileName.orEmpty()
            if (!pid.isNullOrBlank()) {
                launchVpnService(pid, pname)
            }
        } else {
            showToast(bi("اجازه اتصال VPN داده نشد.", "VPN permission was denied."))
        }
        pendingProfileId = null
        pendingProfileName = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.installHandler(this)
        VpnState.attachContext(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    1001
                )
            }
        }

        uiSettings = UiPrefs.load(this)
        cloudSyncConfig = CloudSyncPrefs.load(this)
        AppShortcutHelper.registerDefaultShortcuts(this, uiSettings.language == AppLanguage.FA)
        syncLegacyPrefsFromCoreSettings(VpnSettingsPrefs.load(this))
        refreshSubscriptionsUi()
        syncVpnStateFromCore(appendChartSample = false)

        VpnState.uiListener = { event, _ ->
            if (event == "vpn_state") {
                mainScope.launch {
                    syncVpnStateFromCore(appendChartSample = true)
                }
            }
        }

        startDurationTicker()
        SubscriptionAutoUpdater.start(this, mainScope) { id, name, url ->
            mainScope.launch {
                fetchSubscriptionUrl(
                    customName = name,
                    urlStr = url,
                    existingId = id,
                    autoUpdate = true
                )
            }
        }

        handleIncomingIntent(intent)

        val appVersion = readAppVersionName()
        val accentSwatches = buildAccentSwatches()

        setContent {
            AliVpnTheme(settings = uiSettings) {
                LaunchedEffect(Unit) {
                    if (VpnState.isConnected) {
                        fetchProxiesFromCore()
                        refreshPublicIp(useProxy = true)
                    } else {
                        loadOfflineServerPreview()
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    AliVpnApp(
                        dashboardState = dashboardState,
                        serversState = serversState,
                        subscriptionsState = subscriptionsState,
                        themeMode = uiSettings.themeMode,
                        selectedAccentKey = uiSettings.accent.id,
                        languageCode = uiSettings.language.code,
                        onThemeModeChange = { mode ->
                            val updated = uiSettings.copy(themeMode = mode)
                            uiSettings = updated
                            UiPrefs.save(this@MainActivity, updated)
                            CloudSyncPrefs.markUiSettingsUpdated(this@MainActivity)
                        },
                        onAccentChange = { key ->
                            val updated = uiSettings.copy(accent = AccentPalette.fromId(key))
                            uiSettings = updated
                            UiPrefs.save(this@MainActivity, updated)
                            CloudSyncPrefs.markUiSettingsUpdated(this@MainActivity)
                        },
                        onLanguageChange = { code ->
                            val updated = uiSettings.copy(language = AppLanguage.fromCode(code))
                            uiSettings = updated
                            UiPrefs.save(this@MainActivity, updated)
                            AppShortcutHelper.registerDefaultShortcuts(
                                this@MainActivity,
                                updated.language == AppLanguage.FA
                            )
                            CloudSyncPrefs.markUiSettingsUpdated(this@MainActivity)
                        },
                        onToggleConnection = { toggleVpnConnection() },
                        onRefreshIp = { refreshPublicIp(useProxy = VpnState.isConnected) },
                        onTestActivePing = { testActiveServerPing() },
                        onSelectServer = { server -> selectServer(server) },
                        onTestSinglePing = { server -> testSingleServerPing(server) },
                        onTestAllPings = { testAllServersPing() },
                        onSelectSubscription = { sub -> selectSubscription(sub) },
                        onAddSubscriptionUrl = { name, url, autoUpdate ->
                            fetchSubscriptionUrl(
                                customName = name,
                                urlStr = url,
                                existingId = "",
                                autoUpdate = autoUpdate
                            )
                        },
                        onImportDirectConfig = { name, rawConfig ->
                            importDirectConfig(name, rawConfig)
                        },
                        onUpdateSubscription = { sub ->
                            fetchSubscriptionUrl(
                                customName = sub.name,
                                urlStr = sub.url,
                                existingId = sub.id,
                                autoUpdate = sub.autoUpdateEnabled
                            )
                        },
                        onUpdateAllSubscriptions = { updateAllSubscriptions() },
                        onEditSubscription = { id, newName, newUrl, autoUpdate ->
                            editSubscription(id, newName, newUrl, autoUpdate)
                        },
                        onDeleteSubscription = { sub -> deleteSubscription(sub) },
                        accentOptions = accentSwatches,
                        appVersion = appVersion,
                        snackbarHostState = snackbarHostState,
                        onResetUiSettings = {
                            val defaults = UiSettings()
                            uiSettings = defaults
                            UiPrefs.save(this@MainActivity, defaults)
                            CloudSyncPrefs.markUiSettingsUpdated(this@MainActivity)
                            showToast(bi("تنظیمات به حالت پیش‌فرض بازگشت.", "Settings reset to defaults."))
                        },
                        onCoreSettingsChanged = { core ->
                            syncLegacyPrefsFromCoreSettings(core)
                            CloudSyncPrefs.markCoreSettingsUpdated(this@MainActivity)
                        },
                        onOpenCloudSync = {
                            cloudSyncConfig = CloudSyncPrefs.load(this@MainActivity)
                            cloudSyncMessage = null
                            cloudSyncIsError = false
                            showCloudSyncDialog = true
                        },
                        onOpenLogs = { showLogsDialog = true },
                        onOpenTools = { showToolsHub = true },
                        onOpenPro = { showProDialog = true },
                        onOpenSmart = { showSmartDialog = true }
                    )

                    // دکمه دسترسی مستقیم به مرکز ضد اختلال (SlipNet / Aether / Clean IP / Fragment / Benchmark)
                    Surface(
                        onClick = { showDisruptionDialog = true },
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xE605080D),
                        border = BorderStroke(1.dp, Color(0x9900E5FF)),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 14.dp, bottom = 84.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "⚡ ",
                                fontSize = 13.sp
                            )
                            Text(
                                text = bi("مرکز ضد اختلال", "Anti-Disruption"),
                                color = Color(0xFF00E5FF),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                if (showCloudSyncDialog) {
                    CloudSyncDialog(
                        initialConfig = cloudSyncConfig,
                        isSyncing = isCloudSyncing,
                        statusMessage = cloudSyncMessage,
                        isError = cloudSyncIsError,
                        onDismiss = { showCloudSyncDialog = false },
                        onSaveConfig = { cfg ->
                            CloudSyncPrefs.save(this@MainActivity, cfg)
                            cloudSyncConfig = cfg
                            cloudSyncIsError = false
                            cloudSyncMessage = bi("تنظیمات همگام‌سازی ذخیره شد.", "Sync config saved.")
                        },
                        onPush = { cfg -> performCloudPush(cfg) },
                        onPull = { cfg -> performCloudPull(cfg) }
                    )
                }

                if (showLogsDialog) {
                    LogsDialog(onDismiss = { showLogsDialog = false })
                }

                if (showToolsHub) {
                    ToolsHubDialog(
                        onDismiss = { showToolsHub = false },
                        onBackupRestored = {
                            uiSettings = UiPrefs.load(this@MainActivity)
                            syncLegacyPrefsFromCoreSettings(VpnSettingsPrefs.load(this@MainActivity))
                            refreshSubscriptionsUi()
                            if (!VpnState.isConnected) {
                                loadOfflineServerPreview()
                            }
                        }
                    )
                }

                if (showProDialog) {
                    AndroidProDialog(
                        onDismiss = { showProDialog = false },
                        onSettingsUpdated = {
                            uiSettings = UiPrefs.load(this@MainActivity)
                            syncLegacyPrefsFromCoreSettings(VpnSettingsPrefs.load(this@MainActivity))
                            refreshSubscriptionsUi()
                            if (!VpnState.isConnected) {
                                loadOfflineServerPreview()
                            }
                        }
                    )
                }

                if (showSmartDialog) {
                    val activeId = prefs().getString("active_profile_id", "").orEmpty()
                    val activeProf = if (activeId.isNotBlank()) findProfileById(activeId) else null
                    SmartUpdateDialog(
                        activeProfileName = activeProf?.optString("name").orEmpty(),
                        activeProfileUrl = activeProf?.optString("url").orEmpty(),
                        onDismiss = { showSmartDialog = false },
                        onServerSwitched = {
                            fetchProxiesFromCore()
                            refreshPublicIp(useProxy = true)
                        },
                        onOpenDisruptionCenter = {
                            showDisruptionDialog = true
                        }
                    )
                }

                if (showDisruptionDialog) {
                    DisruptionCenterDialog(
                        onDismiss = { showDisruptionDialog = false },
                        onHotReloadCore = { hotReloadActiveProfile() },
                        onSelectNodeByName = { nodeName ->
                            val match = serversState.servers.firstOrNull { it.name == nodeName }
                                ?: ServerItemUi(
                                    id = "PROXY::$nodeName",
                                    name = nodeName,
                                    protocol = "",
                                    groupName = "PROXY"
                                )
                            selectServer(match)
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        syncVpnStateFromCore(appendChartSample = false)
        if (VpnState.isConnected && serversState.servers.isEmpty()) {
            fetchProxiesFromCore()
        }
        checkClipboardForConfig()
    }

    override fun onDestroy() {
        super.onDestroy()
        VpnState.uiListener = null
        SubscriptionAutoUpdater.stop()
        timerJob?.cancel()
        ipJob?.cancel()
        batchPingJob?.cancel()
        mainScope.cancel()
    }

    // -------------------------------------------------------------------------
    // بارگذاری مجدد فوری هسته با تنظیمات جدید ضد اختلال (Hot Reload)
    // -------------------------------------------------------------------------

    private fun hotReloadActiveProfile() {
        if (!VpnState.isConnected) return
        val activeId = prefs().getString("active_profile_id", "").orEmpty()
        if (activeId.isBlank()) return
        val profileName = findProfileById(activeId)?.optString("name", "Ali VPN").orEmpty()
        mainScope.launch {
            val ok = withContext(Dispatchers.IO) {
                DisruptionPipeline.startSidecarsIfNeeded(this@MainActivity)
                reloadMihomoFromProfileFile(activeId, profileName)
            }
            if (ok) {
                fetchProxiesFromCore()
                refreshPublicIp(useProxy = true)
                showToast(bi("هسته با تنظیمات جدید ضد اختلال بازنشانی شد.", "Core hot-reloaded with anti-disruption profile."))
            } else {
                showToast(bi("خطا در اعمال فوری تنظیمات روی هسته.", "Hot reload failed."))
            }
        }
    }

    // -------------------------------------------------------------------------
    // میانبرهای آیکون، دیپ‌لینک alivpn://import و تشخیص هوشمند کلیپ‌بورد
    // -------------------------------------------------------------------------

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            AppShortcutHelper.ACTION_QUICK_CONNECT -> {
                if (!VpnState.isConnected && !VpnState.isConnecting) {
                    toggleVpnConnection()
                }
                return
            }
            AppShortcutHelper.ACTION_QUICK_DISCONNECT -> {
                if (VpnState.isConnected || VpnState.isConnecting) {
                    toggleVpnConnection()
                }
                return
            }
        }

        // پشتیبانی از دیپ‌لینک alivpn://import?name=...&url=...
        val data = intent.data ?: return
        if (data.scheme.equals("alivpn", ignoreCase = true) &&
            data.host.equals("import", ignoreCase = true)
        ) {
            val name = data.getQueryParameter("name").orEmpty().trim()
            val url = data.getQueryParameter("url").orEmpty().trim()
            if (url.isNotBlank()) {
                when {
                    AetherUriParser.isAetherUri(url) -> {
                        val parsed = AetherUriParser.importAndOptimize(this, url)
                        if (parsed != null) {
                            val slip = SlipNetPrefs.load(this)
                            if (slip.enabled) SlipNetPrefs.save(this, slip.copy(enabled = false))
                            showToast(bi("کانفیگ Aether «${parsed.name}» اعمال شد.", "Applied Aether config \"${parsed.name}\"."))
                        }
                    }
                    url.startsWith("http://", true) || url.startsWith("https://", true) -> {
                        fetchSubscriptionUrl(name, url, existingId = "", autoUpdate = true)
                    }
                    else -> {
                        importDirectConfig(name.ifBlank { "Shared Config" }, url)
                    }
                }
            }
        }
    }

    private fun checkClipboardForConfig() {
        val detected = ClipboardConfigDetector.inspectClipboard(this)
        if (detected.type == DetectedConfigType.NONE) return
        val hash = detected.content.hashCode()
        if (hash == lastOfferedClipboardHash) return
        lastOfferedClipboardHash = hash

        mainScope.launch {
            val label = when (detected.type) {
                DetectedConfigType.SUBSCRIPTION_URL -> bi(
                    "لینک اشتراک در کلیپ‌بورد پیدا شد.",
                    "Subscription URL detected in clipboard."
                )
                DetectedConfigType.PROXY_URI -> bi(
                    "کانفیگ (${detected.suggestedName}) در کلیپ‌بورد پیدا شد.",
                    "Proxy config (${detected.suggestedName}) detected."
                )
                DetectedConfigType.CLASH_YAML -> bi(
                    "فایل Clash YAML در کلیپ‌بورد پیدا شد.",
                    "Clash YAML detected in clipboard."
                )
                DetectedConfigType.NONE -> return@launch
            }

            snackbarHostState.currentSnackbarData?.dismiss()
            val res = snackbarHostState.showSnackbar(
                message = label,
                actionLabel = bi("افزودن", "Import")
            )
            if (res == SnackbarResult.ActionPerformed) {
                when (detected.type) {
                    DetectedConfigType.SUBSCRIPTION_URL -> fetchSubscriptionUrl(
                        customName = detected.suggestedName,
                        urlStr = detected.content,
                        existingId = "",
                        autoUpdate = true
                    )
                    DetectedConfigType.PROXY_URI,
                    DetectedConfigType.CLASH_YAML -> importDirectConfig(
                        name = detected.suggestedName,
                        rawConfig = detected.content
                    )
                    DetectedConfigType.NONE -> Unit
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // همگام‌سازی ابری (Cloud Sync)
    // -------------------------------------------------------------------------

    private fun performCloudPush(cfg: CloudSyncConfig) {
        if (isCloudSyncing) return
        mainScope.launch {
            isCloudSyncing = true
            cloudSyncMessage = null
            cloudSyncIsError = false

            val res = CloudSyncManager.push(
                context = this@MainActivity,
                config = cfg,
                isRtl = uiSettings.language == AppLanguage.FA
            )
            cloudSyncConfig = CloudSyncPrefs.load(this@MainActivity)
            cloudSyncMessage = res.message
            cloudSyncIsError = !res.ok
            isCloudSyncing = false
        }
    }

    private fun performCloudPull(cfg: CloudSyncConfig) {
        if (isCloudSyncing) return
        mainScope.launch {
            isCloudSyncing = true
            cloudSyncMessage = null
            cloudSyncIsError = false

            val res = CloudSyncManager.pull(
                context = this@MainActivity,
                config = cfg,
                isRtl = uiSettings.language == AppLanguage.FA
            )
            cloudSyncConfig = CloudSyncPrefs.load(this@MainActivity)
            if (res.ok) {
                uiSettings = UiPrefs.load(this@MainActivity)
                syncLegacyPrefsFromCoreSettings(VpnSettingsPrefs.load(this@MainActivity))
                refreshSubscriptionsUi()
                if (!VpnState.isConnected) {
                    loadOfflineServerPreview()
                }
            }
            cloudSyncMessage = res.message
            cloudSyncIsError = !res.ok
            isCloudSyncing = false
        }
    }

    // -------------------------------------------------------------------------
    // مدیریت اتصال VPN و همگام‌سازی زنده با VpnState
    // -------------------------------------------------------------------------

    private fun toggleVpnConnection() {
        if (VpnState.isConnected || VpnState.isConnecting) {
            dashboardState = dashboardState.copy(
                connectionState = VpnConnectionState.DISCONNECTING
            )
            val intent = Intent(this, VpnCoreService::class.java).apply {
                action = VpnCoreService.ACTION_STOP
            }
            startService(intent)
            return
        }

        val activeId = prefs().getString("active_profile_id", "").orEmpty()
        val profile = if (activeId.isNotBlank()) findProfileById(activeId) else null
        if (profile == null) {
            showToast(
                bi(
                    "ابتدا در بخش اشتراک‌ها لینک اشتراک یا کانفیگ اضافه کنید.",
                    "Please add a subscription or config first."
                )
            )
            return
        }

        val profileName = profile.optString("name", "Ali VPN")
        val proxyOnly = prefs().getBoolean("proxy_only", false)
        if (proxyOnly) {
            launchVpnService(activeId, profileName)
            return
        }

        val prepIntent = VpnService.prepare(this)
        if (prepIntent != null) {
            pendingProfileId = activeId
            pendingProfileName = profileName
            vpnPermissionLauncher.launch(prepIntent)
        } else {
            launchVpnService(activeId, profileName)
        }
    }

    private fun launchVpnService(profileId: String, profileName: String) {
        dashboardState = dashboardState.copy(
            connectionState = VpnConnectionState.CONNECTING,
            ipError = null
        )
        val intent = Intent(this, VpnCoreService::class.java).apply {
            action = VpnCoreService.ACTION_START
            putExtra("profile_id", profileId)
            putExtra("profile_name", profileName)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun startDurationTicker() {
        timerJob?.cancel()
        timerJob = mainScope.launch {
            while (isActive) {
                if (VpnState.isConnected && VpnState.connectedSinceMs > 0L) {
                    val elapsedSec = ((System.currentTimeMillis() - VpnState.connectedSinceMs) / 1000L)
                        .coerceAtLeast(0L)
                    if (dashboardState.connectedDurationSec != elapsedSec) {
                        dashboardState = dashboardState.copy(connectedDurationSec = elapsedSec)
                    }
                } else if (dashboardState.connectedDurationSec != 0L) {
                    dashboardState = dashboardState.copy(connectedDurationSec = 0L)
                }
                delay(1000L)
            }
        }
    }

    private fun syncVpnStateFromCore(appendChartSample: Boolean) {
        val connected = VpnState.isConnected
        val connecting = VpnState.isConnecting
        val connState = when {
            connected -> VpnConnectionState.CONNECTED
            connecting -> VpnConnectionState.CONNECTING
            else -> VpnConnectionState.DISCONNECTED
        }

        val downSpeed = if (connected) VpnState.downSpeedBps else 0L
        val upSpeed = if (connected) VpnState.upSpeedBps else 0L

        val nextDownHistory = when {
            !connected -> emptyList()
            appendChartSample -> (dashboardState.downloadHistory + downSpeed).takeLast(30)
            else -> dashboardState.downloadHistory
        }
        val nextUpHistory = when {
            !connected -> emptyList()
            appendChartSample -> (dashboardState.uploadHistory + upSpeed).takeLast(30)
            else -> dashboardState.uploadHistory
        }

        val activeProfileName = VpnState.activeProfileName.ifBlank {
            val activeId = prefs().getString("active_profile_id", "").orEmpty()
            findProfileById(activeId)?.optString("name").orEmpty()
        }

        val elapsedSec = if (connected && VpnState.connectedSinceMs > 0L) {
            ((System.currentTimeMillis() - VpnState.connectedSinceMs) / 1000L).coerceAtLeast(0L)
        } else {
            0L
        }

        val coreLabel = if (prefs().getBoolean("proxy_only", false)) {
            "Mihomo · Proxy"
        } else {
            "Mihomo · TUN"
        }

        dashboardState = dashboardState.copy(
            connectionState = connState,
            connectedDurationSec = elapsedSec,
            activeServerName = dashboardState.activeServerName.ifBlank { activeProfileName },
            downloadSpeedBytes = downSpeed,
            uploadSpeedBytes = upSpeed,
            totalDownloadBytes = if (connected) VpnState.downTotalBytes else dashboardState.totalDownloadBytes,
            totalUploadBytes = if (connected) VpnState.upTotalBytes else dashboardState.totalUploadBytes,
            downloadHistory = nextDownHistory,
            uploadHistory = nextUpHistory,
            coreLabel = coreLabel
        )

        serversState = serversState.copy(isConnected = connected)

        if (!connected && !connecting && VpnState.lastError.isNotBlank()) {
            val err = VpnState.lastError
            VpnState.lastError = ""
            showToast(err)
        }

        if (connected && !lastKnownConnected) {
            fetchProxiesFromCore()
            refreshPublicIp(useProxy = true)
        } else if (!connected && lastKnownConnected) {
            dashboardState = dashboardState.copy(
                activePingMs = null,
                publicIp = "",
                countryName = "",
                countryCode = "",
                city = "",
                isp = "",
                ipError = null
            )
            loadOfflineServerPreview()
        }
        lastKnownConnected = connected
    }

    // -------------------------------------------------------------------------
    // استعلام IP عمومی از مسیر پروکسی 127.0.0.1:7890
    // -------------------------------------------------------------------------

    private fun refreshPublicIp(useProxy: Boolean) {
        ipJob?.cancel()
        ipJob = mainScope.launch {
            dashboardState = dashboardState.copy(
                isLoadingIp = true,
                ipError = null
            )
            val info = IpInfoFetcher.fetch(
                useLocalProxy = useProxy,
                proxyHost = "127.0.0.1",
                proxyPort = VpnState.MIXED_PORT
            )
            dashboardState = dashboardState.copy(
                isLoadingIp = false,
                publicIp = info.ip,
                countryName = info.country,
                countryCode = info.countryCode,
                city = info.city,
                isp = info.isp,
                ipError = info.error
            )
        }
    }

    // -------------------------------------------------------------------------
    // مدیریت سرورها و تست پینگ از طریق کنترلر Mihomo (پورت 9090)
    // -------------------------------------------------------------------------

    private fun fetchProxiesFromCore() {
        mainScope.launch {
            if (!VpnState.isConnected) {
                loadOfflineServerPreview()
                return@launch
            }
            val parsed = withContext(Dispatchers.IO) {
                val (code, body) = VpnState.mihomoApi("GET", "/proxies", null, 4000)
                if (code !in 200..299 || !body.startsWith("{")) return@withContext null
                parseMihomoProxiesJson(body)
            } ?: return@launch

            val existingPings = serversState.servers.associate { it.id to it.pingMs }
            val merged = parsed.servers.map { item ->
                if (item.pingMs == null && existingPings[item.id] != null) {
                    item.copy(pingMs = existingPings[item.id])
                } else {
                    item
                }
            }

            val activeItem = merged.firstOrNull { it.id == parsed.activeServerId }
                ?: merged.firstOrNull()

            serversState = serversState.copy(
                servers = merged,
                activeServerId = activeItem?.id.orEmpty(),
                isConnected = true
            )

            if (activeItem != null) {
                dashboardState = dashboardState.copy(
                    activeServerName = activeItem.name,
                    activeServerGroup = activeItem.groupName,
                    activePingMs = activeItem.pingMs
                )
            }
        }
    }

    private fun loadOfflineServerPreview() {
        mainScope.launch {
            val activeId = prefs().getString("active_profile_id", "").orEmpty()
            if (activeId.isBlank()) {
                serversState = serversState.copy(
                    servers = emptyList(),
                    activeServerId = "",
                    isConnected = false
                )
                dashboardState = dashboardState.copy(
                    activeServerName = "",
                    activeServerGroup = ""
                )
                return@launch
            }

            val profile = findProfileById(activeId)
            val profileName = profile?.optString("name").orEmpty()
            val preview = withContext(Dispatchers.IO) {
                val file = File(profilesDir(), "$activeId.yaml")
                if (!file.exists()) return@withContext emptyList<ServerItemUi>()
                parseOfflineYamlNodes(file.readText(Charsets.UTF_8), profileName)
            }

            serversState = serversState.copy(
                servers = preview,
                activeServerId = preview.firstOrNull()?.id.orEmpty(),
                isConnected = false
            )
            dashboardState = dashboardState.copy(
                activeServerName = profileName,
                activeServerGroup = ""
            )
        }
    }

    private fun selectServer(server: ServerItemUi) {
        if (!VpnState.isConnected) {
            showToast(bi("برای تغییر سرور ابتدا VPN را متصل کنید.", "Connect VPN first to switch server."))
            return
        }
        val group = server.groupName.ifBlank { "PROXY" }
        mainScope.launch {
            val (code, resp) = withContext(Dispatchers.IO) {
                val encGroup = encodeSegment(group)
                val payload = JSONObject().put("name", server.name).toString()
                VpnState.mihomoApi("PUT", "/proxies/$encGroup", payload, 4000)
            }
            if (code in 200..299) {
                serversState = serversState.copy(activeServerId = server.id)
                dashboardState = dashboardState.copy(
                    activeServerName = server.name,
                    activeServerGroup = group,
                    activePingMs = server.pingMs
                )
                showToast(bi("سرور روی «${server.name}» تنظیم شد.", "Switched to \"${server.name}\"."))
                refreshPublicIp(useProxy = true)
            } else {
                showToast(
                    bi(
                        "تغییر سرور ناموفق بود: ${resp.take(80)}",
                        "Failed to switch server: ${resp.take(80)}"
                    )
                )
            }
        }
    }

    private fun testActiveServerPing() {
        if (!VpnState.isConnected) {
            showToast(bi("برای تست پینگ ابتدا متصل شوید.", "Connect VPN first to test ping."))
            return
        }
        val activeServer = serversState.servers.firstOrNull { it.id == serversState.activeServerId }
            ?: serversState.servers.firstOrNull()
        if (activeServer != null) {
            testSingleServerPing(activeServer)
            return
        }

        mainScope.launch {
            dashboardState = dashboardState.copy(isTestingPing = true)
            fetchProxiesFromCore()
            val candidate = serversState.servers.firstOrNull { it.id == serversState.activeServerId }
                ?: serversState.servers.firstOrNull()
            if (candidate != null) {
                val ms = withContext(Dispatchers.IO) { queryNodeDelay(candidate.name) }
                val finalMs = if (ms > 0) ms else -1
                VpnLatencyHistory.record(candidate.name, finalMs)
                dashboardState = dashboardState.copy(isTestingPing = false, activePingMs = finalMs)
                updateServerPingInList(candidate.id, finalMs, testing = false)
            } else {
                dashboardState = dashboardState.copy(isTestingPing = false)
            }
        }
    }

    private fun testSingleServerPing(server: ServerItemUi) {
        if (!VpnState.isConnected) {
            showToast(bi("برای تست پینگ ابتدا VPN را متصل کنید.", "Connect VPN first to test latency."))
            return
        }
        mainScope.launch {
            updateServerPingInList(server.id, server.pingMs, testing = true)
            val isActiveNode = server.id == serversState.activeServerId
            if (isActiveNode) {
                dashboardState = dashboardState.copy(isTestingPing = true)
            }

            val delayMs = withContext(Dispatchers.IO) {
                queryNodeDelay(server.name)
            }
            val normalized = if (delayMs > 0) delayMs else -1
            VpnLatencyHistory.record(server.name, normalized)

            updateServerPingInList(server.id, normalized, testing = false)
            if (isActiveNode) {
                dashboardState = dashboardState.copy(
                    isTestingPing = false,
                    activePingMs = normalized
                )
            }
        }
    }

    private fun testAllServersPing() {
        if (!VpnState.isConnected) {
            showToast(bi("برای تست پینگ همه سرورها ابتدا متصل شوید.", "Connect VPN first to test all servers."))
            return
        }
        val targets = serversState.servers
        if (targets.isEmpty()) return

        batchPingJob?.cancel()
        batchPingJob = mainScope.launch {
            serversState = serversState.copy(
                isBatchTesting = true,
                batchTestedCount = 0,
                batchTotalCount = targets.size,
                servers = targets.map { it.copy(isTestingPing = true) }
            )

            val testedCounter = AtomicInteger(0)
            val uniqueNames = targets.map { it.name }.distinct()
            val delayByName = withContext(Dispatchers.IO) {
                val sem = Semaphore(6)
                uniqueNames.map { nodeName ->
                    async {
                        sem.withPermit {
                            val raw = queryNodeDelay(nodeName)
                            val normalized = if (raw > 0) raw else -1
                            VpnLatencyHistory.record(nodeName, normalized)
                            val done = testedCounter.incrementAndGet()
                            withContext(Dispatchers.Main.immediate) {
                                serversState = serversState.copy(
                                    batchTestedCount = done.coerceAtMost(targets.size),
                                    servers = serversState.servers.map { item ->
                                        if (item.name == nodeName) {
                                            item.copy(pingMs = normalized, isTestingPing = false)
                                        } else {
                                            item
                                        }
                                    }
                                )
                            }
                            nodeName to normalized
                        }
                    }
                }.awaitAll().toMap()
            }

            val updatedList = serversState.servers.map { item ->
                item.copy(
                    pingMs = delayByName[item.name] ?: item.pingMs,
                    isTestingPing = false
                )
            }
            val activeNode = updatedList.firstOrNull { it.id == serversState.activeServerId }

            serversState = serversState.copy(
                servers = updatedList,
                isBatchTesting = false,
                batchTestedCount = updatedList.size,
                batchTotalCount = updatedList.size
            )
            if (activeNode != null) {
                dashboardState = dashboardState.copy(activePingMs = activeNode.pingMs)
            }

            val healthy = updatedList.count { (it.pingMs ?: -1) > 0 }
            showToast(
                bi(
                    "تست پینگ انجام شد ($healthy سرور در دسترس).",
                    "Ping test completed ($healthy reachable)."
                )
            )
        }
    }

    private fun updateServerPingInList(serverId: String, pingMs: Int?, testing: Boolean) {
        serversState = serversState.copy(
            servers = serversState.servers.map { item ->
                if (item.id == serverId) {
                    item.copy(pingMs = pingMs, isTestingPing = testing)
                } else {
                    item
                }
            }
        )
    }

    private fun queryNodeDelay(proxyName: String): Int {
        val enc = encodeSegment(proxyName)
        val (code, body) = VpnState.mihomoApi(
            method = "GET",
            path = "/proxies/$enc/delay?timeout=4500&url=http://www.gstatic.com/generate_204",
            body = null,
            timeoutMs = 6000
        )
        return if (code in 200..299 && body.startsWith("{")) {
            JSONObject(body).optInt("delay", 0)
        } else {
            0
        }
    }

    // -------------------------------------------------------------------------
    // مدیریت اشتراک‌ها و کانفیگ مستقیم (همراه با ProxyUriParser و AetherUriParser)
    // -------------------------------------------------------------------------

    private fun refreshSubscriptionsUi(statusMessage: String? = null) {
        val activeId = prefs().getString("active_profile_id", "").orEmpty()
        val arr = loadProfilesArray()
        val existingUpdating = subscriptionsState.subscriptions.associate { it.id to it.isUpdating }
        val existingErrors = subscriptionsState.subscriptions.associate { it.id to it.errorMessage }

        val list = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                if (id.isBlank()) continue
                val sourceStr = obj.optString("source_type", SubscriptionSourceType.URL.name)
                val sourceType = runCatching { SubscriptionSourceType.valueOf(sourceStr) }
                    .getOrDefault(SubscriptionSourceType.URL)

                val upload = obj.optLong("upload", 0L)
                val download = obj.optLong("download", 0L)
                val total = obj.optLong("total", 0L)
                val expire = obj.optLong("expire", -1L)
                val hasTraffic = total > 0L || upload > 0L || download > 0L

                add(
                    SubscriptionItemUi(
                        id = id,
                        name = obj.optString("name", "Subscription"),
                        url = obj.optString("url", ""),
                        sourceType = sourceType,
                        serverCount = obj.optInt("node_count", 0),
                        usedBytes = if (hasTraffic) upload + download else null,
                        totalBytes = if (total > 0L) total else null,
                        expireTimestampSec = if (expire >= 0L && obj.has("expire")) expire else null,
                        lastUpdatedMillis = obj.optLong("updated_at", 0L).takeIf { it > 0L },
                        autoUpdateEnabled = obj.optBoolean("auto_update", true),
                        isUpdating = existingUpdating[id] ?: false,
                        errorMessage = existingErrors[id]
                    )
                )
            }
        }

        subscriptionsState = subscriptionsState.copy(
            subscriptions = list,
            activeSubscriptionId = activeId,
            statusMessage = statusMessage
        )
    }

    private fun selectSubscription(sub: SubscriptionItemUi) {
        prefs().edit().putString("active_profile_id", sub.id).apply()
        CloudSyncPrefs.markActiveProfileUpdated(this)
        subscriptionsState = subscriptionsState.copy(activeSubscriptionId = sub.id)

        if (VpnState.isConnected) {
            mainScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    reloadMihomoFromProfileFile(sub.id, sub.name)
                }
                if (ok) {
                    fetchProxiesFromCore()
                    showToast(bi("اشتراک «${sub.name}» فعال شد.", "Activated \"${sub.name}\"."))
                } else {
                    showToast(bi("خطا در بارگذاری اشتراک روی هسته.", "Failed to reload profile."))
                }
            }
        } else {
            loadOfflineServerPreview()
            showToast(bi("اشتراک فعال روی «${sub.name}» تنظیم شد.", "Selected \"${sub.name}\"."))
        }
    }

    private fun fetchSubscriptionUrl(
        customName: String,
        urlStr: String,
        existingId: String,
        autoUpdate: Boolean
    ) {
        val cleanUrl = urlStr.trim()
        if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
            !cleanUrl.startsWith("https://", ignoreCase = true)
        ) {
            showToast(bi("لینک اشتراک باید با http:// یا https:// شروع شود.", "URL must start with http:// or https://"))
            return
        }

        mainScope.launch {
            if (existingId.isNotBlank()) {
                setSubscriptionUpdating(existingId, updating = true, error = null)
            } else {
                subscriptionsState = subscriptionsState.copy(
                    isUpdatingAll = true,
                    statusMessage = bi("در حال دریافت اشتراک...", "Fetching subscription...")
                )
            }

            val result = withContext(Dispatchers.IO) {
                downloadAndStoreSubscription(customName, cleanUrl, existingId, autoUpdate)
            }

            result.onSuccess { entry ->
                val savedId = entry.optString("id")
                val savedName = entry.optString("name")
                if (VpnState.isConnected && prefs().getString("active_profile_id", "") == savedId) {
                    withContext(Dispatchers.IO) {
                        reloadMihomoFromProfileFile(savedId, savedName)
                    }
                    fetchProxiesFromCore()
                } else if (!VpnState.isConnected) {
                    loadOfflineServerPreview()
                }
                setSubscriptionUpdating(savedId, updating = false, error = null)
                subscriptionsState = subscriptionsState.copy(isUpdatingAll = false)
                refreshSubscriptionsUi(statusMessage = null)
                showToast(bi("اشتراک «$savedName» با موفقیت ذخیره شد.", "Saved \"$savedName\"."))
            }.onFailure { err ->
                val msg = (err.message ?: bi("خطا در دریافت اشتراک", "Failed to fetch subscription")).take(220)
                if (existingId.isNotBlank()) {
                    setSubscriptionUpdating(existingId, updating = false, error = msg)
                } else {
                    subscriptionsState = subscriptionsState.copy(
                        isUpdatingAll = false,
                        statusMessage = msg
                    )
                }
                showToast(msg)
            }
        }
    }

    private fun updateAllSubscriptions() {
        val urlSubs = subscriptionsState.subscriptions.filter {
            it.sourceType == SubscriptionSourceType.URL && it.url.isNotBlank()
        }
        if (urlSubs.isEmpty()) return

        mainScope.launch {
            subscriptionsState = subscriptionsState.copy(
                isUpdatingAll = true,
                statusMessage = bi("در حال بروزرسانی همه اشتراک‌ها...", "Updating all subscriptions...")
            )
            var okCount = 0
            for (sub in urlSubs) {
                setSubscriptionUpdating(sub.id, updating = true, error = null)
                val res = withContext(Dispatchers.IO) {
                    downloadAndStoreSubscription(sub.name, sub.url, sub.id, sub.autoUpdateEnabled)
                }
                res.onSuccess {
                    okCount++
                    setSubscriptionUpdating(sub.id, updating = false, error = null)
                }.onFailure { err ->
                    setSubscriptionUpdating(sub.id, updating = false, error = err.message?.take(140))
                }
            }
            subscriptionsState = subscriptionsState.copy(isUpdatingAll = false)
            refreshSubscriptionsUi(statusMessage = null)

            if (VpnState.isConnected) {
                val activeId = prefs().getString("active_profile_id", "").orEmpty()
                val activeProfile = findProfileById(activeId)
                if (activeProfile != null) {
                    withContext(Dispatchers.IO) {
                        reloadMihomoFromProfileFile(activeId, activeProfile.optString("name"))
                    }
                    fetchProxiesFromCore()
                }
            } else {
                loadOfflineServerPreview()
            }

            showToast(
                bi(
                    "$okCount از ${urlSubs.size} اشتراک بروزرسانی شد.",
                    "Updated $okCount of ${urlSubs.size} subscriptions."
                )
            )
        }
    }

    private fun importDirectConfig(name: String, rawConfig: String) {
        val trimmed = rawConfig.trim()
        if (trimmed.isEmpty()) return

        // تشخیص خودکار لینک aether:// و اعمال بهینه‌ساز آن
        if (AetherUriParser.isAetherUri(trimmed)) {
            val parsed = AetherUriParser.importAndOptimize(this, trimmed)
            if (parsed != null) {
                val slip = SlipNetPrefs.load(this)
                if (slip.enabled) SlipNetPrefs.save(this, slip.copy(enabled = false))
                val aetherCfg = AetherPrefs.load(this)
                val bridgeYaml = """
                    mode: rule
                    proxies:
                      - name: "${parsed.name}"
                        type: socks5
                        server: ${aetherCfg.bridgeHost}
                        port: ${aetherCfg.bridgePort}
                        udp: ${aetherCfg.bridgeUdpEnabled}
                    proxy-groups:
                      - name: PROXY
                        type: select
                        proxies:
                          - "${parsed.name}"
                          - DIRECT
                    rules:
                      - MATCH,PROXY
                """.trimIndent()
                val id = UUID.randomUUID().toString().substring(0, 8)
                File(profilesDir(), "$id.yaml").writeText(bridgeYaml, Charsets.UTF_8)
                val entry = JSONObject().apply {
                    put("id", id)
                    put("name", name.trim().ifBlank { parsed.name })
                    put("url", trimmed.take(512))
                    put("source_type", SubscriptionSourceType.DIRECT_CONFIG.name)
                    put("node_count", 1)
                    put("auto_update", false)
                    put("updated_at", System.currentTimeMillis())
                }
                val arr = loadProfilesArray()
                arr.put(entry)
                saveProfilesArray(arr)
                prefs().edit().putString("active_profile_id", id).apply()
                CloudSyncPrefs.markActiveProfileUpdated(this)
                refreshSubscriptionsUi(statusMessage = null)
                if (!VpnState.isConnected) loadOfflineServerPreview()
                showToast(bi("لینک Aether «${parsed.name}» تحلیل و ذخیره شد.", "Imported Aether \"${parsed.name}\"."))
                return
            }
        }

        mainScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val yaml = normalizeToClashYaml(trimmed)
                    val nodeCount = countYamlProxies(yaml)
                    if (nodeCount == 0 && !yaml.contains("proxies:", ignoreCase = true)) {
                        throw IllegalArgumentException(
                            bi(
                                "فرمت کانفیگ معتبر نیست (Clash YAML یا لینک VLESS/VMess/Trojan/SS/Hy2/TUIC/WG پشتیبانی می‌شود).",
                                "Invalid config format."
                            )
                        )
                    }

                    val id = UUID.randomUUID().toString().substring(0, 8)
                    val finalName = name.trim().ifBlank { bi("کانفیگ مستقیم", "Direct Config") }
                    File(profilesDir(), "$id.yaml").writeText(yaml, Charsets.UTF_8)

                    val entry = JSONObject().apply {
                        put("id", id)
                        put("name", finalName)
                        put("url", trimmed.take(512))
                        put("source_type", SubscriptionSourceType.DIRECT_CONFIG.name)
                        put("node_count", nodeCount)
                        put("auto_update", false)
                        put("updated_at", System.currentTimeMillis())
                    }

                    val arr = loadProfilesArray()
                    arr.put(entry)
                    saveProfilesArray(arr)
                    prefs().edit().putString("active_profile_id", id).apply()
                    CloudSyncPrefs.markActiveProfileUpdated(this@MainActivity)
                    entry
                }
            }

            result.onSuccess { entry ->
                val id = entry.optString("id")
                val finalName = entry.optString("name")
                refreshSubscriptionsUi(statusMessage = null)
                if (VpnState.isConnected) {
                    withContext(Dispatchers.IO) { reloadMihomoFromProfileFile(id, finalName) }
                    fetchProxiesFromCore()
                } else {
                    loadOfflineServerPreview()
                }
                showToast(bi("کانفیگ «$finalName» اضافه شد.", "Imported \"$finalName\"."))
            }.onFailure { err ->
                showToast(err.message ?: bi("خطا در وارد کردن کانفیگ", "Import failed"))
            }
        }
    }

    private fun editSubscription(id: String, newName: String, newUrl: String, autoUpdate: Boolean) {
        val arr = loadProfilesArray()
        val newArr = JSONArray()

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optString("id") == id) {
                val isDirect = obj.optString("source_type") == SubscriptionSourceType.DIRECT_CONFIG.name
                obj.put("name", newName)
                obj.put("url", newUrl)
                obj.put("auto_update", autoUpdate)
                obj.put("updated_at", System.currentTimeMillis())
                if (isDirect) {
                    val normalized = normalizeToClashYaml(newUrl)
                    if (normalized.contains("proxies:", ignoreCase = true)) {
                        File(profilesDir(), "$id.yaml").writeText(normalized, Charsets.UTF_8)
                        obj.put("node_count", countYamlProxies(normalized))
                    }
                }
            }
            newArr.put(obj)
        }

        saveProfilesArray(newArr)
        refreshSubscriptionsUi(statusMessage = null)
        showToast(bi("تغییرات اشتراک ذخیره شد.", "Profile updated."))
    }

    private fun deleteSubscription(sub: SubscriptionItemUi) {
        val arr = loadProfilesArray()
        val newArr = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optString("id") != sub.id) newArr.put(obj)
        }
        saveProfilesArray(newArr)
        File(profilesDir(), "${sub.id}.yaml").delete()

        if (prefs().getString("active_profile_id", "") == sub.id) {
            val nextId = if (newArr.length() > 0) newArr.getJSONObject(0).optString("id") else ""
            prefs().edit().putString("active_profile_id", nextId).apply()
            CloudSyncPrefs.markActiveProfileUpdated(this)
        }

        refreshSubscriptionsUi(statusMessage = null)
        if (!VpnState.isConnected) {
            loadOfflineServerPreview()
        }
        showToast(bi("اشتراک «${sub.name}» حذف شد.", "Deleted \"${sub.name}\"."))
    }

    private fun setSubscriptionUpdating(id: String, updating: Boolean, error: String?) {
        subscriptionsState = subscriptionsState.copy(
            subscriptions = subscriptionsState.subscriptions.map { item ->
                if (item.id == id) {
                    item.copy(isUpdating = updating, errorMessage = error)
                } else {
                    item
                }
            }
        )
    }

    private fun downloadAndStoreSubscription(
        customName: String,
        cleanUrl: String,
        existingId: String,
        autoUpdate: Boolean
    ): Result<JSONObject> = runCatching {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15000
                readTimeout = 20000
                setRequestProperty("User-Agent", "FlClash/0.8.0 clash.meta mihomo")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            val rawBody = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val body = normalizeToClashYaml(rawBody)
            if (!body.contains("proxies:", ignoreCase = true)) {
                throw IllegalArgumentException(
                    bi(
                        "پاسخ این لینک به فرمت Clash YAML یا لیست کانفیگ معتبر نیست.",
                        "Response is not a valid Clash YAML or proxy URI list."
                    )
                )
            }

            val userInfoHeader = conn.getHeaderField("Subscription-Userinfo")
                ?: conn.getHeaderField("subscription-userinfo")
                ?: ""
            val info = parseUserInfo(userInfoHeader)
            val detectedName = customName.trim().ifBlank {
                parseProfileTitle(conn, bi("پروفایل اشتراک", "Subscription"))
            }
            val nodeCount = countYamlProxies(body)
            val id = existingId.trim().ifBlank { UUID.randomUUID().toString().substring(0, 8) }

            File(profilesDir(), "$id.yaml").writeText(body, Charsets.UTF_8)

            val entry = JSONObject().apply {
                put("id", id)
                put("name", detectedName)
                put("url", cleanUrl)
                put("source_type", SubscriptionSourceType.URL.name)
                put("upload", info.optLong("upload", 0L))
                put("download", info.optLong("download", 0L))
                put("total", info.optLong("total", 0L))
                if (info.has("expire")) {
                    put("expire", info.optLong("expire", 0L))
                }
                put("node_count", nodeCount)
                put("auto_update", autoUpdate)
                put("updated_at", System.currentTimeMillis())
            }

            val arr = loadProfilesArray()
            val newArr = JSONArray()
            var replaced = false
            for (i in 0 until arr.length()) {
                val old = arr.optJSONObject(i) ?: continue
                if (old.optString("id") == id) {
                    newArr.put(entry)
                    replaced = true
                } else {
                    newArr.put(old)
                }
            }
            if (!replaced) newArr.put(entry)

            saveProfilesArray(newArr)
            prefs().edit().putString("active_profile_id", id).apply()
            CloudSyncPrefs.markActiveProfileUpdated(this@MainActivity)
            entry
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun reloadMihomoFromProfileFile(profileId: String, profileName: String): Boolean {
        val rawFile = File(profilesDir(), "$profileId.yaml")
        if (!rawFile.exists()) return false
        val coreSettings = VpnSettingsPrefs.load(this)
        val body = rawFile.readText(Charsets.UTF_8)
        val basePatched = VpnState.buildPatchedConfig(body, VpnState.controllerSecret, coreSettings.allowLan)
        val withSettings = VpnSettingsPrefs.patchMihomoConfig(basePatched, coreSettings)
        val withRules = RoutingRulesManager.injectIntoMihomoYaml(this, withSettings)
        val finalYaml = DisruptionPipeline.processMihomoConfig(this, withRules)

        val cfgFile = File(File(filesDir, "mihomo").apply { mkdirs() }, "config.yaml")
        cfgFile.writeText(finalYaml, Charsets.UTF_8)

        val reloadBody = JSONObject().put("path", cfgFile.absolutePath).toString()
        val (code, _) = VpnState.mihomoApi("PUT", "/configs?force=true", reloadBody, 5000)
        if (code in 200..299) {
            VpnState.activeProfileName = profileName
            VpnState.emitState()
            return true
        }
        return false
    }

    // -------------------------------------------------------------------------
    // پارسرهای کمکی Mihomo، YAML و هدرهای اشتراک
    // -------------------------------------------------------------------------

    private data class ParsedProxiesResult(
        val servers: List<ServerItemUi>,
        val activeServerId: String
    )

    private fun parseMihomoProxiesJson(jsonStr: String): ParsedProxiesResult {
        val root = JSONObject(jsonStr)
        val proxiesObj = root.optJSONObject("proxies") ?: return ParsedProxiesResult(emptyList(), "")
        val metaGroupTypes = setOf("selector", "urltest", "fallback", "loadbalance", "relay")
        val builtinNames = setOf("DIRECT", "REJECT", "PASS", "COMPATIBLE")

        val selectorGroups = mutableListOf<Pair<String, JSONObject>>()
        val keys = proxiesObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key.equals("GLOBAL", ignoreCase = true)) continue
            val obj = proxiesObj.optJSONObject(key) ?: continue
            val type = obj.optString("type").lowercase(Locale.US)
            if (type == "selector" && obj.optJSONArray("all") != null) {
                selectorGroups.add(key to obj)
            }
        }

        if (selectorGroups.isEmpty()) {
            proxiesObj.optJSONObject("GLOBAL")?.let { globalObj ->
                selectorGroups.add("GLOBAL" to globalObj)
            }
        }

        val items = mutableListOf<ServerItemUi>()
        var primaryActiveId = ""

        for ((groupName, groupObj) in selectorGroups) {
            val nowSelected = groupObj.optString("now", "")
            val allArr = groupObj.optJSONArray("all") ?: continue

            for (i in 0 until allArr.length()) {
                val nodeName = allArr.optString(i).trim()
                if (nodeName.isEmpty() || nodeName.uppercase(Locale.US) in builtinNames) continue
                if (NodeFilterHelper.isInfoNode(nodeName)) continue
                val nodeObj = proxiesObj.optJSONObject(nodeName)
                val nodeType = nodeObj?.optString("type").orEmpty()
                if (nodeType.lowercase(Locale.US) in metaGroupTypes) continue

                val history = nodeObj?.optJSONArray("history")
                val latestDelay = if (history != null && history.length() > 0) {
                    val d = history.optJSONObject(history.length() - 1)?.optInt("delay", 0) ?: 0
                    if (d > 0) d else null
                } else {
                    null
                }

                val itemId = "$groupName::$nodeName"
                if (primaryActiveId.isEmpty() && nodeName == nowSelected) {
                    primaryActiveId = itemId
                }

                items.add(
                    ServerItemUi(
                        id = itemId,
                        name = nodeName,
                        protocol = nodeType,
                        groupName = groupName,
                        countryCode = detectCountryCodeFromName(nodeName),
                        pingMs = latestDelay
                    )
                )
            }
        }

        return ParsedProxiesResult(
            servers = items,
            activeServerId = primaryActiveId.ifBlank { items.firstOrNull()?.id.orEmpty() }
        )
    }

    private fun parseOfflineYamlNodes(yaml: String, groupFallback: String): List<ServerItemUi> {
        val result = mutableListOf<ServerItemUi>()
        var inProxies = false
        val nameRegex = Regex("""name\s*:\s*["']?([^"',}\n]+)["']?""")
        val typeRegex = Regex("""type\s*:\s*["']?([^"',}\n]+)["']?""")
        val groupLabel = groupFallback.ifBlank { "Profile" }

        yaml.lineSequence().forEachIndexed { idx, line ->
            val isTop = line.isNotEmpty() && !line[0].isWhitespace() && !line.trimStart().startsWith("#")
            if (isTop) {
                inProxies = line.trim().lowercase(Locale.US).startsWith("proxies:")
            } else if (inProxies && line.trimStart().startsWith("-")) {
                val name = nameRegex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                if (name.isNotEmpty() && !NodeFilterHelper.isInfoNode(name)) {
                    val proto = typeRegex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                    result.add(
                        ServerItemUi(
                            id = "offline::$idx::$name",
                            name = name,
                            protocol = proto,
                            groupName = groupLabel,
                            countryCode = detectCountryCodeFromName(name)
                        )
                    )
                }
            }
        }
        return result
    }

    private fun normalizeToClashYaml(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.contains("proxies:", ignoreCase = true)) return trimmed
        ProxyUriParser.parseBatchToClashYaml(trimmed)?.let { return it }
        val decoded = runCatching {
            val clean = trimmed.replace("\n", "").replace("\r", "")
            String(Base64.decode(clean, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull()
        if (!decoded.isNullOrBlank()) {
            if (decoded.contains("proxies:", ignoreCase = true)) return decoded
            ProxyUriParser.parseBatchToClashYaml(decoded)?.let { return it }
        }
        return trimmed
    }

    private fun detectCountryCodeFromName(name: String): String {
        val codePoints = name.codePoints().toArray()
        for (i in 0 until codePoints.size - 1) {
            val a = codePoints[i]
            val b = codePoints[i + 1]
            if (a in 0x1F1E6..0x1F1FF && b in 0x1F1E6..0x1F1FF) {
                val c1 = ('A'.code + (a - 0x1F1E6)).toChar()
                val c2 = ('A'.code + (b - 0x1F1E6)).toChar()
                return "$c1$c2"
            }
        }
        return ""
    }

    private fun parseUserInfo(header: String): JSONObject {
        val out = JSONObject()
        Regex("""([a-zA-Z]+)\s*=\s*(\d+)""").findAll(header).forEach { m ->
            val k = m.groupValues[1].lowercase(Locale.US)
            val v = m.groupValues[2].toLongOrNull() ?: 0L
            out.put(k, v)
        }
        return out
    }

    private fun parseProfileTitle(conn: HttpURLConnection, fallback: String): String {
        val pt = conn.getHeaderField("profile-title") ?: conn.getHeaderField("Profile-Title")
        if (!pt.isNullOrBlank()) {
            return if (pt.startsWith("base64:", ignoreCase = true)) {
                try {
                    String(
                        Base64.decode(pt.substringAfter(":").trim(), Base64.DEFAULT),
                        Charsets.UTF_8
                    ).trim()
                } catch (_: Exception) {
                    fallback
                }
            } else {
                pt.trim()
            }
        }
        val cd = conn.getHeaderField("Content-Disposition") ?: ""
        val utf8 = Regex("""filename\*=UTF-8''([^;]+)""", RegexOption.IGNORE_CASE)
            .find(cd)?.groupValues?.getOrNull(1)
        if (!utf8.isNullOrBlank()) {
            return try {
                URLDecoder.decode(utf8, "UTF-8").removeSuffix(".yaml").removeSuffix(".yml")
            } catch (_: Exception) {
                utf8
            }
        }
        val plain = Regex("""filename="?([^";]+)"?""", RegexOption.IGNORE_CASE)
            .find(cd)?.groupValues?.getOrNull(1)
        if (!plain.isNullOrBlank()) return plain.trim().removeSuffix(".yaml").removeSuffix(".yml")
        return fallback
    }

    private fun countYamlProxies(yaml: String): Int {
        var inProxies = false
        var count = 0
        yaml.lineSequence().forEach { line ->
            val isTop = line.isNotEmpty() && !line[0].isWhitespace() && !line.trimStart().startsWith("#")
            if (isTop) {
                inProxies = line.trim().lowercase(Locale.US).startsWith("proxies:")
            } else if (inProxies && Regex("""^\s*-\s*\{?\s*name\s*:""").containsMatchIn(line)) {
                count++
            }
        }
        return count
    }

    // -------------------------------------------------------------------------
    // توابع کمکی Prefs، رنگ‌ها و Snackbar
    // -------------------------------------------------------------------------

    private fun syncLegacyPrefsFromCoreSettings(core: VpnCoreSettings) {
        val excluded = if (core.splitTunnelMode == SplitTunnelMode.BYPASS_SELECTED) {
            HashSet(core.splitTunnelPackages)
        } else {
            emptySet()
        }
        prefs().edit()
            .putStringSet("excluded_apps", excluded)
            .apply()
    }

    private fun buildAccentSwatches(): List<AccentSwatchUi> = listOf(
        AccentSwatchUi(AccentPalette.EMERALD.id, "زمردی", "Emerald", AccentPalette.EMERALD.previewColor),
        AccentSwatchUi(AccentPalette.OCEAN.id, "اقیانوسی", "Ocean", AccentPalette.OCEAN.previewColor),
        AccentSwatchUi(AccentPalette.PURPLE.id, "بنفش", "Purple", AccentPalette.PURPLE.previewColor),
        AccentSwatchUi(AccentPalette.AMBER.id, "طلایی", "Amber", AccentPalette.AMBER.previewColor),
        AccentSwatchUi(AccentPalette.CRIMSON.id, "قرمز", "Crimson", AccentPalette.CRIMSON.previewColor),
        AccentSwatchUi(AccentPalette.CYAN.id, "فیروزه‌ای", "Cyan", AccentPalette.CYAN.previewColor)
    )

    private fun readAppVersionName(): String = runCatching {
        val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
        }
        pi.versionName ?: "1.0.0"
    }.getOrDefault("1.0.0")

    private fun prefs() = getSharedPreferences("vpn_prefs", Context.MODE_PRIVATE)
    private fun profilesDir(): File = File(filesDir, "profiles").apply { mkdirs() }

    private fun loadProfilesArray(): JSONArray {
        val raw = prefs().getString("profiles_json", "[]") ?: "[]"
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    private fun saveProfilesArray(arr: JSONArray) {
        prefs().edit().putString("profiles_json", arr.toString()).apply()
    }

    private fun findProfileById(id: String): JSONObject? {
        val arr = loadProfilesArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optString("id") == id) return obj
        }
        return null
    }

    private fun encodeSegment(name: String): String =
        URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    private fun showToast(message: String) {
        if (message.isBlank()) return
        mainScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    private fun bi(fa: String, en: String): String =
        if (uiSettings.language == AppLanguage.FA) fa else en
}
