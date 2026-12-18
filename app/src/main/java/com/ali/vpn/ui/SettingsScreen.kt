package com.ali.vpn.ui

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

enum class IpStackMode {
    IPV4_ONLY,
    DUAL_STACK,
    IPV6_PREFER
}

enum class DnsProtocolMode {
    SYSTEM,
    DOH,
    DOT
}

enum class SplitTunnelMode {
    DISABLED,
    BYPASS_SELECTED,
    ONLY_SELECTED
}

data class AccentSwatchUi(
    val key: String,
    val labelFa: String,
    val labelEn: String,
    val color: Color
)

data class InstalledAppUi(
    val packageName: String,
    val appName: String,
    val isSystemApp: Boolean
)

data class VpnSettingsUiState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val selectedAccentKey: String = "BLUE",
    val languageCode: String = "fa",
    val ipStackMode: IpStackMode = IpStackMode.IPV4_ONLY,
    val allowLan: Boolean = false,
    val dnsMode: DnsProtocolMode = DnsProtocolMode.DOH,
    val primaryDns: String = "https://1.1.1.1/dns-query",
    val fallbackDns: String = "8.8.8.8",
    val fakeIpEnabled: Boolean = true,
    val splitTunnelMode: SplitTunnelMode = SplitTunnelMode.DISABLED,
    val splitTunnelPackages: Set<String> = emptySet(),
    val isVpnConnected: Boolean = false,
    val appVersion: String = "1.0.0"
)

fun defaultAccentSwatches(): List<AccentSwatchUi> = listOf(
    AccentSwatchUi("BLUE", "آبی", "Blue", Color(0xFF3B82F6)),
    AccentSwatchUi("EMERALD", "زمردی", "Emerald", Color(0xFF10B981)),
    AccentSwatchUi("VIOLET", "بنفش", "Violet", Color(0xFF8B5CF6)),
    AccentSwatchUi("CYAN", "فیروزه‌ای", "Cyan", Color(0xFF06B6D4)),
    AccentSwatchUi("AMBER", "کهربایی", "Amber", Color(0xFFF59E0B)),
    AccentSwatchUi("ROSE", "سرخ", "Rose", Color(0xFFF43F5E))
)

private data class DnsPreset(
    val name: String,
    val dohUrl: String,
    val dotUrl: String,
    val bootstrapIp: String
)

private val BuiltInDnsPresets = listOf(
    DnsPreset(
        name = "Cloudflare",
        dohUrl = "https://1.1.1.1/dns-query",
        dotUrl = "tls://1.1.1.1:853",
        bootstrapIp = "1.1.1.1"
    ),
    DnsPreset(
        name = "Google",
        dohUrl = "https://dns.google/dns-query",
        dotUrl = "tls://dns.google:853",
        bootstrapIp = "8.8.8.8"
    ),
    DnsPreset(
        name = "Quad9",
        dohUrl = "https://dns.quad9.net/dns-query",
        dotUrl = "tls://dns.quad9.net:853",
        bootstrapIp = "9.9.9.9"
    ),
    DnsPreset(
        name = "AdGuard",
        dohUrl = "https://dns.adguard-dns.com/dns-query",
        dotUrl = "tls://dns.adguard-dns.com:853",
        bootstrapIp = "94.140.14.14"
    )
)

private val SettingsGreen = Color(0xFF10B981)
private val SettingsAmber = Color(0xFFF59E0B)
private val SettingsRed = Color(0xFFEF4444)

@Composable
fun SettingsScreen(
    state: VpnSettingsUiState,
    onThemeModeChange: (ThemeMode) -> Unit,
    onAccentChange: (String) -> Unit,
    onLanguageChange: (String) -> Unit,
    onIpStackChange: (IpStackMode) -> Unit,
    onAllowLanChange: (Boolean) -> Unit,
    onDnsChange: (mode: DnsProtocolMode, primary: String, fallback: String, fakeIp: Boolean) -> Unit,
    onSplitTunnelChange: (mode: SplitTunnelMode, selectedPackages: Set<String>) -> Unit,
    onResetDefaults: () -> Unit,
    modifier: Modifier = Modifier,
    accentOptions: List<AccentSwatchUi> = remember { defaultAccentSwatches() },
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val haptic = LocalHapticFeedback.current
    val scrollState = rememberScrollState()

    var showAppPicker by rememberSaveable { mutableStateOf(false) }
    var showResetDialog by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // هدر صفحه تنظیمات
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = bi(isRtl, "تنظیمات", "Settings"),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = bi(
                    isRtl,
                    "شخصی‌سازی ظاهر، پروتکل شبکه، DNS امن و تونل‌زنی اپلیکیشن‌ها",
                    "Customize appearance, IP stack, secure DNS, and per-app routing"
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // هشدار اعمال تغییرات هنگام اتصال فعال
        if (state.isVpnConnected) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = SettingsAmber.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, SettingsAmber.copy(alpha = 0.30f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    InfoGlyph(
                        color = SettingsAmber,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = bi(
                            isRtl,
                            "تغییرات شبکه، DNS و Split Tunneling در اتصال بعدی تونل اعمال می‌شوند.",
                            "Network, DNS, and Split Tunneling changes take effect on next reconnect."
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = SettingsAmber
                    )
                }
            }
        }

        // ۱. بخش ظاهر و زبان
        SettingsSectionCard(
            title = bi(isRtl, "ظاهر و زبان", "Appearance & Language"),
            subtitle = bi(isRtl, "تم، رنگ تاکیدی و زبان رابط کاربری", "Theme, accent color, and app language"),
            icon = {
                PaletteGlyph(
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(19.dp)
                )
            }
        ) {
            // انتخاب تم
            FieldLabel(bi(isRtl, "حالت تم", "Theme Mode"))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val themeItems = listOf(
                    ThemeMode.SYSTEM to bi(isRtl, "سیستم", "System"),
                    ThemeMode.LIGHT to bi(isRtl, "روشن", "Light"),
                    ThemeMode.DARK to bi(isRtl, "تیره", "Dark"),
                    ThemeMode.AMOLED to "AMOLED"
                )
                themeItems.forEach { (mode, label) ->
                    OptionChip(
                        label = label,
                        selected = state.themeMode == mode,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onThemeModeChange(mode)
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            SectionDivider()

            // انتخاب ۶ رنگ Accent
            FieldLabel(bi(isRtl, "رنگ اصلی (Accent)", "Accent Color"))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                accentOptions.take(6).forEach { swatch ->
                    val isSelected = swatch.key.equals(state.selectedAccentKey, ignoreCase = true)
                    AccentColorCircle(
                        swatch = swatch,
                        selected = isSelected,
                        isRtl = isRtl,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onAccentChange(swatch.key)
                        }
                    )
                }
            }

            SectionDivider()

            // انتخاب زبان
            FieldLabel(bi(isRtl, "زبان اپلیکیشن", "Language"))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val isFaSelected = state.languageCode.lowercase(Locale.US).startsWith("fa")
                OptionChip(
                    label = "فارسی (RTL)",
                    selected = isFaSelected,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onLanguageChange("fa")
                    },
                    modifier = Modifier.weight(1f)
                )
                OptionChip(
                    label = "English (LTR)",
                    selected = !isFaSelected,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onLanguageChange("en")
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // ۲. بخش شبکه (IPv4 / IPv6)
        SettingsSectionCard(
            title = bi(isRtl, "شبکه و پروتکل IP", "Network & IP Stack"),
            subtitle = bi(isRtl, "پیکربندی مسیریابی IPv4/IPv6 در Mihomo و تونل", "Configure IPv4/IPv6 routing for Mihomo & TUN"),
            icon = {
                NetworkGlyph(
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(19.dp)
                )
            }
        ) {
            FieldLabel(bi(isRtl, "نسخه پروتکل اینترنت", "IP Version Mode"))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OptionChip(
                    label = forceLtr("IPv4"),
                    selected = state.ipStackMode == IpStackMode.IPV4_ONLY,
                    onClick = { onIpStackChange(IpStackMode.IPV4_ONLY) },
                    modifier = Modifier.weight(1f)
                )
                OptionChip(
                    label = forceLtr("IPv4 + IPv6"),
                    selected = state.ipStackMode == IpStackMode.DUAL_STACK,
                    onClick = { onIpStackChange(IpStackMode.DUAL_STACK) },
                    modifier = Modifier.weight(1f)
                )
                OptionChip(
                    label = bi(isRtl, "اولویت IPv6", "Prefer IPv6"),
                    selected = state.ipStackMode == IpStackMode.IPV6_PREFER,
                    onClick = { onIpStackChange(IpStackMode.IPV6_PREFER) },
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = when (state.ipStackMode) {
                    IpStackMode.IPV4_ONLY -> bi(
                        isRtl,
                        "پایدارترین حالت روی اینترنت ایران؛ ترافیک IPv6 غیرفعال می‌شود تا نشت آدرس رخ ندهد.",
                        "Most stable mode; disables IPv6 in TUN & Mihomo to prevent leaks."
                    )
                    IpStackMode.DUAL_STACK -> bi(
                        isRtl,
                        "هر دو آدرس IPv4 و IPv6 از طریق تونل hev-socks5-tunnel مسیریابی می‌شوند.",
                        "Routes both IPv4 and IPv6 traffic through hev-socks5-tunnel."
                    )
                    IpStackMode.IPV6_PREFER -> bi(
                        isRtl,
                        "در صورت پشتیبانی سرور و اپراتور، اولویت اتصال با IPv6 خواهد بود.",
                        "Prefers IPv6 endpoints when supported by both ISP and proxy server."
                    )
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            SectionDivider()

            SwitchRow(
                title = bi(isRtl, "اشتراک‌گذاری در شبکه محلی (Allow LAN)", "Allow LAN Connections"),
                subtitle = bi(
                    isRtl,
                    "دسترسی دستگاه‌های هم‌شبکه به پروکسی پورت ${forceLtr("7890")}",
                    "Allow other devices on Wi-Fi to use local proxy port 7890"
                ),
                checked = state.allowLan,
                onCheckedChange = onAllowLanChange
            )
        }

        // ۳. بخش DNS امن (DoH / DoT)
        SecureDnsSection(
            state = state,
            isRtl = isRtl,
            onDnsChange = onDnsChange
        )

        // ۴. بخش Split Tunneling دوحالته
        SplitTunnelSection(
            mode = state.splitTunnelMode,
            selectedCount = state.splitTunnelPackages.size,
            isRtl = isRtl,
            onModeChange = { newMode ->
                onSplitTunnelChange(newMode, state.splitTunnelPackages)
            },
            onOpenAppPicker = { showAppPicker = true }
        )

        // ۵. فوتر اطلاعات هسته و بازنشانی تنظیمات
        SettingsSectionCard(
            title = bi(isRtl, "درباره و بازنشانی", "About & Reset"),
            subtitle = bi(
                isRtl,
                "Ali VPN ${forceLtr("v${state.appVersion}")} · هسته Mihomo + hev-socks5-tunnel",
                "Ali VPN v${state.appVersion} · Mihomo + hev-socks5-tunnel"
            ),
            icon = {
                ShieldGlyph(
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(19.dp)
                )
            }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = bi(isRtl, "بازگشت به تنظیمات پیش‌فرض", "Reset to Defaults"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = bi(
                            isRtl,
                            "تنظیمات شبکه، DNS و Split Tunneling را ریست می‌کند (اشتراک‌ها حذف نمی‌شوند).",
                            "Resets network, DNS, and Split Tunneling (keeps subscriptions)."
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SettingsRed.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, SettingsRed.copy(alpha = 0.30f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { showResetDialog = true }
                ) {
                    Text(
                        text = bi(isRtl, "بازنشانی", "Reset"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = SettingsRed,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
    }

    // دیالوگ انتخاب اپلیکیشن‌ها برای Split Tunneling
    if (showAppPicker) {
        AppPickerDialog(
            mode = state.splitTunnelMode,
            initialSelected = state.splitTunnelPackages,
            isRtl = isRtl,
            onDismiss = { showAppPicker = false },
            onConfirm = { updatedSet ->
                showAppPicker = false
                val effectiveMode = if (state.splitTunnelMode == SplitTunnelMode.DISABLED && updatedSet.isNotEmpty()) {
                    SplitTunnelMode.BYPASS_SELECTED
                } else {
                    state.splitTunnelMode
                }
                onSplitTunnelChange(effectiveMode, updatedSet)
            }
        )
    }

    // دیالوگ تایید بازنشانی
    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = bi(isRtl, "بازنشانی تنظیمات", "Reset Settings"),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = bi(
                        isRtl,
                        "تمام تنظیمات ظاهر، شبکه، DNS امن و Split Tunneling به حالت پیش‌فرض برمی‌گردند.",
                        "All appearance, network, secure DNS, and Split Tunneling settings will revert to defaults."
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetDialog = false
                        onResetDefaults()
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SettingsRed,
                        contentColor = Color.White
                    )
                ) {
                    Text(bi(isRtl, "بازنشانی", "Reset"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text(bi(isRtl, "انصراف", "Cancel"))
                }
            }
        )
    }
}

@Composable
private fun SecureDnsSection(
    state: VpnSettingsUiState,
    isRtl: Boolean,
    onDnsChange: (mode: DnsProtocolMode, primary: String, fallback: String, fakeIp: Boolean) -> Unit
) {
    var primaryInput by remember(state.primaryDns) { mutableStateOf(state.primaryDns) }
    var fallbackInput by remember(state.fallbackDns) { mutableStateOf(state.fallbackDns) }

    SettingsSectionCard(
        title = bi(isRtl, "DNS امن (DoH / DoT)", "Secure DNS (DoH / DoT)"),
        subtitle = bi(isRtl, "رمزنگاری درخواست‌های DNS برای جلوگیری از فیلترینگ و نشت", "Encrypt DNS queries to prevent hijacking and leaks"),
        icon = {
            LockGlyph(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(19.dp)
            )
        }
    ) {
        FieldLabel(bi(isRtl, "پروتکل DNS", "DNS Protocol"))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OptionChip(
                label = bi(isRtl, "پیش‌فرض", "System"),
                selected = state.dnsMode == DnsProtocolMode.SYSTEM,
                onClick = {
                    onDnsChange(
                        DnsProtocolMode.SYSTEM,
                        primaryInput.trim(),
                        fallbackInput.trim(),
                        state.fakeIpEnabled
                    )
                },
                modifier = Modifier.weight(1f)
            )
            OptionChip(
                label = forceLtr("DoH (HTTPS)"),
                selected = state.dnsMode == DnsProtocolMode.DOH,
                onClick = {
                    val matchedPreset = BuiltInDnsPresets.firstOrNull {
                        it.dotUrl.equals(primaryInput.trim(), ignoreCase = true) ||
                            it.dohUrl.equals(primaryInput.trim(), ignoreCase = true)
                    }
                    val nextUrl = when {
                        matchedPreset != null -> matchedPreset.dohUrl
                        primaryInput.trim().startsWith("https://", ignoreCase = true) -> primaryInput.trim()
                        else -> BuiltInDnsPresets.first().dohUrl
                    }
                    primaryInput = nextUrl
                    onDnsChange(
                        DnsProtocolMode.DOH,
                        nextUrl,
                        fallbackInput.trim(),
                        state.fakeIpEnabled
                    )
                },
                modifier = Modifier.weight(1f)
            )
            OptionChip(
                label = forceLtr("DoT (TLS)"),
                selected = state.dnsMode == DnsProtocolMode.DOT,
                onClick = {
                    val matchedPreset = BuiltInDnsPresets.firstOrNull {
                        it.dohUrl.equals(primaryInput.trim(), ignoreCase = true) ||
                            it.dotUrl.equals(primaryInput.trim(), ignoreCase = true)
                    }
                    val nextUrl = when {
                        matchedPreset != null -> matchedPreset.dotUrl
                        primaryInput.trim().startsWith("tls://", ignoreCase = true) -> primaryInput.trim()
                        else -> BuiltInDnsPresets.first().dotUrl
                    }
                    primaryInput = nextUrl
                    onDnsChange(
                        DnsProtocolMode.DOT,
                        nextUrl,
                        fallbackInput.trim(),
                        state.fakeIpEnabled
                    )
                },
                modifier = Modifier.weight(1f)
            )
        }

        if (state.dnsMode != DnsProtocolMode.SYSTEM) {
            FieldLabel(bi(isRtl, "سرویس‌دهنده آماده", "Quick Presets"))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(BuiltInDnsPresets) { preset ->
                    val targetUrl = if (state.dnsMode == DnsProtocolMode.DOH) preset.dohUrl else preset.dotUrl
                    val isSelected = primaryInput.trim().equals(targetUrl, ignoreCase = true)
                    OptionChip(
                        label = preset.name,
                        selected = isSelected,
                        onClick = {
                            primaryInput = targetUrl
                            fallbackInput = preset.bootstrapIp
                            onDnsChange(
                                state.dnsMode,
                                targetUrl,
                                preset.bootstrapIp,
                                state.fakeIpEnabled
                            )
                        }
                    )
                }
            }

            OutlinedTextField(
                value = primaryInput,
                onValueChange = { value ->
                    primaryInput = value
                    onDnsChange(
                        state.dnsMode,
                        value.trim(),
                        fallbackInput.trim(),
                        state.fakeIpEnabled
                    )
                },
                singleLine = true,
                label = {
                    Text(
                        if (state.dnsMode == DnsProtocolMode.DOH) {
                            bi(isRtl, "آدرس DoH", "DoH Endpoint")
                        } else {
                            bi(isRtl, "آدرس DoT", "DoT Endpoint")
                        }
                    )
                },
                placeholder = {
                    Text(
                        text = if (state.dnsMode == DnsProtocolMode.DOH) {
                            forceLtr("https://1.1.1.1/dns-query")
                        } else {
                            forceLtr("tls://1.1.1.1:853")
                        },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = fallbackInput,
                onValueChange = { value ->
                    fallbackInput = value
                    onDnsChange(
                        state.dnsMode,
                        primaryInput.trim(),
                        value.trim(),
                        state.fakeIpEnabled
                    )
                },
                singleLine = true,
                label = { Text(bi(isRtl, "DNS پشتیبان / Bootstrap", "Fallback / Bootstrap DNS")) },
                placeholder = {
                    Text(
                        text = forceLtr("8.8.8.8"),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }

        SectionDivider()

        SwitchRow(
            title = bi(isRtl, "حالت Fake-IP در Mihomo", "Mihomo Fake-IP Mode"),
            subtitle = bi(
                isRtl,
                "کاهش تاخیر DNS و افزایش سرعت باز شدن صفحات وب",
                "Reduces DNS latency and speeds up domain resolution"
            ),
            checked = state.fakeIpEnabled,
            onCheckedChange = { enabled ->
                onDnsChange(
                    state.dnsMode,
                    primaryInput.trim(),
                    fallbackInput.trim(),
                    enabled
                )
            }
        )
    }
}

@Composable
private fun SplitTunnelSection(
    mode: SplitTunnelMode,
    selectedCount: Int,
    isRtl: Boolean,
    onModeChange: (SplitTunnelMode) -> Unit,
    onOpenAppPicker: () -> Unit
) {
    SettingsSectionCard(
        title = bi(isRtl, "تونل‌زنی هوشمند (Split Tunneling)", "Split Tunneling"),
        subtitle = bi(
            isRtl,
            "تعیین کنید کدام اپلیکیشن‌ها از VPN عبور کنند یا مستقیم متصل شوند",
            "Choose which apps use the VPN or bypass it directly"
        ),
        icon = {
            SplitGlyph(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(19.dp)
            )
        }
    ) {
        // ۳ حالت: غیرفعال، حالت استثنا (Bypass)، حالت انحصاری (Only Selected)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SplitModeTile(
                title = bi(isRtl, "غیرفعال (همه برنامه‌ها با VPN)", "Disabled (All Apps via VPN)"),
                subtitle = bi(isRtl, "ترافیک تمام اپلیکیشن‌ها از تونل عبور می‌کند.", "All device apps route through VPN."),
                selected = mode == SplitTunnelMode.DISABLED,
                onClick = { onModeChange(SplitTunnelMode.DISABLED) }
            )
            SplitModeTile(
                title = bi(isRtl, "حالت استثنا (Bypass)", "Bypass Selected Apps"),
                subtitle = bi(
                    isRtl,
                    "برنامه‌های انتخاب‌شده مستقیم بدون VPN (مناسب همراه بانک و اپلیکیشن‌های داخلی).",
                    "Selected apps bypass VPN directly; everything else uses VPN."
                ),
                selected = mode == SplitTunnelMode.BYPASS_SELECTED,
                onClick = { onModeChange(SplitTunnelMode.BYPASS_SELECTED) }
            )
            SplitModeTile(
                title = bi(isRtl, "حالت انحصاری (فقط انتخاب‌شده‌ها)", "Proxy Only Selected Apps"),
                subtitle = bi(
                    isRtl,
                    "فقط برنامه‌های انتخاب‌شده از VPN استفاده می‌کنند و بقیه مستقیم هستند.",
                    "Only selected apps route through VPN; all others connect directly."
                ),
                selected = mode == SplitTunnelMode.ONLY_SELECTED,
                onClick = { onModeChange(SplitTunnelMode.ONLY_SELECTED) }
            )
        }

        if (mode != SplitTunnelMode.DISABLED) {
            SectionDivider()

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenAppPicker),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = bi(isRtl, "انتخاب اپلیکیشن‌ها", "Select Applications"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        val countLabel = if (selectedCount == 0) {
                            bi(isRtl, "هنوز برنامه‌ای انتخاب نشده است", "No apps selected yet")
                        } else {
                            bi(
                                isRtl,
                                "${forceLtr("$selectedCount")} برنامه انتخاب شده",
                                "$selectedCount apps selected"
                            )
                        }
                        Text(
                            text = countLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    ChevronGlyph(
                        isRtl = isRtl,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SplitModeTile(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = 0.50f)
        },
        animationSpec = tween(180),
        label = "splitModeBg"
    )
    val border by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.38f)
        },
        animationSpec = tween(180),
        label = "splitModeBorder"
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = BorderStroke(if (selected) 1.4.dp else 1.dp, border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .border(
                        width = if (selected) 5.dp else 1.5.dp,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        },
                        shape = CircleShape
                    )
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

// --- دیالوگ انتخاب اپلیکیشن‌ها برای Split Tunneling ---

@Composable
private fun AppPickerDialog(
    mode: SplitTunnelMode,
    initialSelected: Set<String>,
    isRtl: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    var allApps by remember { mutableStateOf<List<InstalledAppUi>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var selectedPackages by remember(initialSelected) { mutableStateOf(initialSelected) }
    var searchQuery by remember { mutableStateOf("") }
    var showSystemApps by remember { mutableStateOf(false) }
    var showSelectedOnly by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        isLoading = true
        allApps = loadInstalledApps(context)
        isLoading = false
    }

    val filteredApps = remember(allApps, searchQuery, showSystemApps, showSelectedOnly, selectedPackages) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        allApps
            .filter { app ->
                val matchesSystem = showSystemApps || !app.isSystemApp || app.packageName in selectedPackages
                val matchesSelectedOnly = !showSelectedOnly || app.packageName in selectedPackages
                val matchesQuery = q.isEmpty() ||
                    app.appName.lowercase(Locale.ROOT).contains(q) ||
                    app.packageName.lowercase(Locale.ROOT).contains(q)
                matchesSystem && matchesSelectedOnly && matchesQuery
            }
            .sortedWith(
                compareByDescending<InstalledAppUi> { it.packageName in selectedPackages }
                    .thenBy { it.appName.lowercase(Locale.ROOT) }
            )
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
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                // عنوان دیالوگ
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when (mode) {
                                SplitTunnelMode.BYPASS_SELECTED -> bi(
                                    isRtl,
                                    "برنامه‌های بدون VPN (استثنا)",
                                    "Apps Bypassing VPN"
                                )
                                SplitTunnelMode.ONLY_SELECTED -> bi(
                                    isRtl,
                                    "برنامه‌های مجاز به VPN",
                                    "Apps Using VPN Only"
                                )
                                SplitTunnelMode.DISABLED -> bi(
                                    isRtl,
                                    "انتخاب اپلیکیشن‌ها",
                                    "Select Applications"
                                )
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = bi(
                                isRtl,
                                "${forceLtr("${selectedPackages.size}")} برنامه انتخاب شده",
                                "${selectedPackages.size} selected"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    if (selectedPackages.isNotEmpty()) {
                        TextButton(onClick = { selectedPackages = emptySet() }) {
                            Text(
                                text = bi(isRtl, "پاک کردن همه", "Clear All"),
                                color = SettingsRed
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // کادر جستجو
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SearchGlyph(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp)
                        )
                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = bi(isRtl, "جستجوی نام یا پکیج برنامه...", "Search app name or package..."),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f))
                                    .clickable { searchQuery = "" },
                                contentAlignment = Alignment.Center
                            ) {
                                CloseGlyph(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(11.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // چیپ‌های فیلتر سیستمی و انتخاب‌شده‌ها
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OptionChip(
                        label = bi(isRtl, "برنامه‌های سیستمی", "System Apps"),
                        selected = showSystemApps,
                        onClick = { showSystemApps = !showSystemApps },
                        modifier = Modifier.weight(1f)
                    )
                    OptionChip(
                        label = bi(isRtl, "فقط انتخاب‌شده‌ها", "Selected Only"),
                        selected = showSelectedOnly,
                        onClick = { showSelectedOnly = !showSelectedOnly },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // لیست اپلیکیشن‌ها
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when {
                        isLoading -> {
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(30.dp))
                                Text(
                                    text = bi(isRtl, "در حال بارگذاری برنامه‌ها...", "Loading installed apps..."),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        filteredApps.isEmpty() -> {
                            Text(
                                text = bi(isRtl, "برنامه‌ای پیدا نشد.", "No matching apps found."),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                        else -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(
                                    items = filteredApps,
                                    key = { it.packageName }
                                ) { app ->
                                    val isChecked = app.packageName in selectedPackages
                                    AppPickerRow(
                                        app = app,
                                        checked = isChecked,
                                        isRtl = isRtl,
                                        onToggle = {
                                            selectedPackages = if (isChecked) {
                                                selectedPackages - app.packageName
                                            } else {
                                                selectedPackages + app.packageName
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // دکمه‌های تایید و انصراف
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(bi(isRtl, "انصراف", "Cancel"))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = { onConfirm(selectedPackages) },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = bi(
                                isRtl,
                                "ذخیره (${forceLtr("${selectedPackages.size}")})",
                                "Save (${selectedPackages.size})"
                            ),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppPickerRow(
    app: InstalledAppUi,
    checked: Boolean,
    isRtl: Boolean,
    onToggle: () -> Unit
) {
    val badgeColor = remember(app.packageName) {
        monogramColorFor(app.packageName)
    }
    val initial = remember(app.appName) {
        app.appName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "A"
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onToggle),
        shape = RoundedCornerShape(14.dp),
        color = if (checked) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f)
        },
        border = BorderStroke(
            1.dp,
            if (checked) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            } else {
                Color.Transparent
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(badgeColor.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = initial,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = badgeColor
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = app.appName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (app.isSystemApp) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        ) {
                            Text(
                                text = bi(isRtl, "سیستم", "SYS"),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Text(
                    text = forceLtr(app.packageName),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Checkbox(
                checked = checked,
                onCheckedChange = { onToggle() }
            )
        }
    }
}

// --- کامپوننت‌های مشترک بخش تنظیمات ---

@Composable
private fun SettingsSectionCard(
    title: String,
    subtitle: String,
    icon: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f)
        ),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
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
                    icon()
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            content()
        }
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun SectionDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.38f))
    )
}

@Composable
private fun OptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)
        },
        animationSpec = tween(180),
        label = "optChipBg"
    )
    val border by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.68f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)
        },
        animationSpec = tween(180),
        label = "optChipBorder"
    )

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(if (selected) 1.3.dp else 1.dp, border)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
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
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AccentColorCircle(
    swatch: AccentSwatchUi,
    selected: Boolean,
    isRtl: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(swatch.color)
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        swatch.color.copy(alpha = 0.4f)
                    },
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                CheckGlyph(
                    color = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Text(
            text = if (isRtl) swatch.labelFa else swatch.labelEn,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = if (selected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

// --- آیکون‌های برداری سبک ---

@Composable
private fun PaletteGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = size.minDimension * 0.10f)
        drawCircle(
            color = color,
            radius = size.minDimension * 0.42f,
            center = Offset(size.width / 2f, size.height / 2f),
            style = stroke
        )
        drawCircle(color = color, radius = size.minDimension * 0.08f, center = Offset(size.width * 0.36f, size.height * 0.36f))
        drawCircle(color = color, radius = size.minDimension * 0.08f, center = Offset(size.width * 0.64f, size.height * 0.36f))
        drawCircle(color = color, radius = size.minDimension * 0.08f, center = Offset(size.width * 0.38f, size.height * 0.64f))
    }
}

@Composable
private fun NetworkGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.09f
        val stroke = Stroke(width = strokeWidth)
        val pad = strokeWidth * 1.2f
        val d = size.minDimension - pad * 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(color = color, radius = d / 2f, center = center, style = stroke)
        drawOval(
            color = color,
            topLeft = Offset(center.x - d * 0.24f, pad),
            size = Size(d * 0.48f, d),
            style = stroke
        )
        drawLine(color = color, start = Offset(pad, center.y), end = Offset(size.width - pad, center.y), strokeWidth = strokeWidth)
    }
}

@Composable
private fun LockGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.10f
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width * 0.18f, size.height * 0.44f),
            size = Size(size.width * 0.64f, size.height * 0.44f),
            cornerRadius = CornerRadius(size.minDimension * 0.12f),
            style = stroke
        )
        drawArc(
            color = color,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(size.width * 0.28f, size.height * 0.14f),
            size = Size(size.width * 0.44f, size.height * 0.44f),
            style = stroke
        )
    }
}

@Composable
private fun SplitGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.11f
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path().apply {
            moveTo(size.width * 0.50f, size.height * 0.86f)
            lineTo(size.width * 0.50f, size.height * 0.48f)
            lineTo(size.width * 0.22f, size.height * 0.20f)
            moveTo(size.width * 0.50f, size.height * 0.48f)
            lineTo(size.width * 0.78f, size.height * 0.20f)
        }
        drawPath(path = path, color = color, style = stroke)
    }
}

@Composable
private fun ShieldGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = size.minDimension * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path().apply {
            moveTo(size.width * 0.50f, size.height * 0.10f)
            lineTo(size.width * 0.84f, size.height * 0.24f)
            lineTo(size.width * 0.84f, size.height * 0.52f)
            quadraticTo(size.width * 0.82f, size.height * 0.78f, size.width * 0.50f, size.height * 0.90f)
            quadraticTo(size.width * 0.18f, size.height * 0.78f, size.width * 0.16f, size.height * 0.52f)
            lineTo(size.width * 0.16f, size.height * 0.24f)
            close()
        }
        drawPath(path = path, color = color, style = stroke)
    }
}

@Composable
private fun InfoGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.11f
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(color = color, radius = size.minDimension * 0.42f, center = center, style = Stroke(width = strokeWidth))
        drawCircle(color = color, radius = size.minDimension * 0.06f, center = Offset(center.x, size.height * 0.30f))
        drawLine(
            color = color,
            start = Offset(center.x, size.height * 0.46f),
            end = Offset(center.x, size.height * 0.72f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun CheckGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.18f, size.height * 0.53f)
            lineTo(size.width * 0.41f, size.height * 0.76f)
            lineTo(size.width * 0.84f, size.height * 0.28f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = size.minDimension * 0.14f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun ChevronGlyph(isRtl: Boolean, color: Color, modifier: Modifier = Modifier) {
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
            style = Stroke(width = size.minDimension * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun SearchGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.12f
        val radius = size.minDimension * 0.30f
        val center = Offset(size.width * 0.43f, size.height * 0.43f)
        drawCircle(color = color, radius = radius, center = center, style = Stroke(width = strokeWidth))
        drawLine(
            color = color,
            start = Offset(center.x + radius * 0.72f, center.y + radius * 0.72f),
            end = Offset(size.width * 0.86f, size.height * 0.86f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun CloseGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.16f
        val pad = size.minDimension * 0.18f
        drawLine(color = color, start = Offset(pad, pad), end = Offset(size.width - pad, size.height - pad), strokeWidth = strokeWidth, cap = StrokeCap.Round)
        drawLine(color = color, start = Offset(size.width - pad, pad), end = Offset(pad, size.height - pad), strokeWidth = strokeWidth, cap = StrokeCap.Round)
    }
}

// --- بارگذاری اپلیکیشن‌های نصب‌شده و توابع کمکی ---

private suspend fun loadInstalledApps(context: Context): List<InstalledAppUi> =
    withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val apps = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
        }.getOrDefault(emptyList())

        apps.asSequence()
            .filter { it.packageName != selfPkg }
            .map { info ->
                val label = runCatching { pm.getApplicationLabel(info).toString() }
                    .getOrDefault(info.packageName)
                    .ifBlank { info.packageName }
                val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                InstalledAppUi(
                    packageName = info.packageName,
                    appName = label,
                    isSystemApp = isSystem
                )
            }
            .sortedBy { it.appName.lowercase(Locale.ROOT) }
            .toList()
    }

private fun monogramColorFor(key: String): Color {
    val palette = listOf(
        Color(0xFF3B82F6),
        Color(0xFF10B981),
        Color(0xFF8B5CF6),
        Color(0xFFF59E0B),
        Color(0xFFEC4899),
        Color(0xFF06B6D4)
    )
    val index = abs(key.hashCode()) % palette.size
    return palette[index]
}

private fun bi(isRtl: Boolean, fa: String, en: String): String = if (isRtl) fa else en

private fun forceLtr(text: String): String = "\u2066$text\u2069"
