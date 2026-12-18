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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import java.util.Locale

enum class ServerSortMode {
    DEFAULT,
    PING_ASC,
    NAME_ASC
}

data class ServerItemUi(
    val id: String,
    val name: String,
    val protocol: String = "",
    val groupName: String = "",
    val countryCode: String = "",
    val address: String = "",
    val port: Int? = null,
    val pingMs: Int? = null,
    val isTestingPing: Boolean = false
)

data class ServersUiState(
    val servers: List<ServerItemUi> = emptyList(),
    val activeServerId: String = "",
    val isBatchTesting: Boolean = false,
    val batchTestedCount: Int = 0,
    val batchTotalCount: Int = 0,
    val isConnected: Boolean = false
)

private val PingGoodGreen = Color(0xFF10B981)
private val PingMediumAmber = Color(0xFFF59E0B)
private val PingBadRed = Color(0xFFEF4444)

@Composable
fun ServersScreen(
    state: ServersUiState,
    onSelectServer: (ServerItemUi) -> Unit,
    onTestSinglePing: (ServerItemUi) -> Unit,
    onTestAllPings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSubscriptions: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val haptic = LocalHapticFeedback.current

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortModeName by rememberSaveable { mutableStateOf(ServerSortMode.DEFAULT.name) }
    var selectedGroup by rememberSaveable { mutableStateOf("") }

    val sortMode = remember(sortModeName) {
        runCatching { ServerSortMode.valueOf(sortModeName) }.getOrDefault(ServerSortMode.DEFAULT)
    }

    val availableGroups = remember(state.servers) {
        state.servers
            .map { it.groupName.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    // اگر گروه انتخاب‌شده دیگر وجود نداشت، ریست شود
    val activeGroupFilter = if (selectedGroup in availableGroups) selectedGroup else ""

    val displayedServers = remember(
        state.servers,
        searchQuery,
        sortMode,
        activeGroupFilter
    ) {
        val query = searchQuery.trim().lowercase(Locale.ROOT)
        val filtered = state.servers.filter { server ->
            val matchesGroup = activeGroupFilter.isEmpty() ||
                server.groupName.trim() == activeGroupFilter
            val matchesQuery = query.isEmpty() ||
                server.name.lowercase(Locale.ROOT).contains(query) ||
                server.protocol.lowercase(Locale.ROOT).contains(query) ||
                server.groupName.lowercase(Locale.ROOT).contains(query) ||
                server.address.lowercase(Locale.ROOT).contains(query) ||
                server.countryCode.lowercase(Locale.ROOT).contains(query)
            matchesGroup && matchesQuery
        }

        when (sortMode) {
            ServerSortMode.DEFAULT -> filtered
            ServerSortMode.PING_ASC -> filtered.sortedWith(
                compareBy<ServerItemUi> { pingSortRank(it.pingMs) }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            )
            ServerSortMode.NAME_ASC -> filtered.sortedBy { it.name.lowercase(Locale.ROOT) }
        }
    }

    val reachableCount = remember(state.servers) {
        state.servers.count { (it.pingMs ?: 0) > 0 }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(contentPadding)
    ) {
        // هدر: عنوان، تعداد سرورها و دکمه تست پینگ دسته‌جمعی
        ServersHeaderBar(
            totalCount = state.servers.size,
            reachableCount = reachableCount,
            isBatchTesting = state.isBatchTesting,
            batchTestedCount = state.batchTestedCount,
            batchTotalCount = state.batchTotalCount,
            isRtl = isRtl,
            onTestAllPings = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onTestAllPings()
            }
        )

        // نوار پیشرفت هنگام تست پینگ دسته‌جمعی
        if (state.isBatchTesting) {
            Spacer(modifier = Modifier.height(8.dp))
            val total = state.batchTotalCount.coerceAtLeast(state.servers.size).coerceAtLeast(1)
            val progress = (state.batchTestedCount.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            if (state.batchTestedCount > 0) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // نوار جستجو
        ServerSearchField(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            isRtl = isRtl
        )

        Spacer(modifier = Modifier.height(10.dp))

        // ردیف مرتب‌سازی و فیلتر گروه‌ها
        SortAndFilterBar(
            sortMode = sortMode,
            onSortModeChange = { sortModeName = it.name },
            groups = availableGroups,
            selectedGroup = activeGroupFilter,
            onSelectGroup = { selectedGroup = it },
            isRtl = isRtl
        )

        Spacer(modifier = Modifier.height(10.dp))

        // لیست سرورها یا حالت خالی
        when {
            state.servers.isEmpty() -> {
                EmptyServersPlaceholder(
                    isSearchEmpty = false,
                    isRtl = isRtl,
                    onResetSearch = {},
                    onOpenSubscriptions = onOpenSubscriptions
                )
            }
            displayedServers.isEmpty() -> {
                EmptyServersPlaceholder(
                    isSearchEmpty = true,
                    isRtl = isRtl,
                    onResetSearch = {
                        searchQuery = ""
                        selectedGroup = ""
                    },
                    onOpenSubscriptions = null
                )
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(
                        items = displayedServers,
                        key = { it.id }
                    ) { server ->
                        val isActive = server.id == state.activeServerId
                        ServerItemCard(
                            server = server,
                            isActive = isActive,
                            isConnected = state.isConnected,
                            isRtl = isRtl,
                            onSelect = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectServer(server)
                            },
                            onTestPing = {
                                onTestSinglePing(server)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ServersHeaderBar(
    totalCount: Int,
    reachableCount: Int,
    isBatchTesting: Boolean,
    batchTestedCount: Int,
    batchTotalCount: Int,
    isRtl: Boolean,
    onTestAllPings: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = bi(isRtl, "سرورها", "Servers"),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            val subtitle = when {
                isBatchTesting && batchTotalCount > 0 -> bi(
                    isRtl,
                    "در حال تست پینگ (${forceLtr("$batchTestedCount/$batchTotalCount")})...",
                    "Testing latency ($batchTestedCount/$batchTotalCount)..."
                )
                isBatchTesting -> bi(isRtl, "در حال تست پینگ همه سرورها...", "Testing all servers...")
                totalCount == 0 -> bi(isRtl, "هنوز سروری اضافه نشده است", "No servers added yet")
                reachableCount > 0 -> bi(
                    isRtl,
                    "${forceLtr("$totalCount")} سرور · ${forceLtr("$reachableCount")} در دسترس",
                    "$totalCount servers · $reachableCount reachable"
                )
                else -> bi(isRtl, "${forceLtr("$totalCount")} سرور موجود", "$totalCount servers available")
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        // دکمه تست پینگ دسته‌جمعی
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (isBatchTesting) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
            } else {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
            },
            border = BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            ),
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .clickable(
                    enabled = totalCount > 0 && !isBatchTesting,
                    onClick = onTestAllPings
                )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                if (isBatchTesting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(15.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    BoltGlyph(
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = if (isBatchTesting) {
                        bi(isRtl, "در حال تست", "Testing")
                    } else {
                        bi(isRtl, "تست همه", "Ping All")
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun ServerSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    isRtl: Boolean
) {
    val focusManager = LocalFocusManager.current

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SearchGlyph(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )

            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = bi(
                            isRtl,
                            "جستجوی نام سرور، پروتکل یا کشور...",
                            "Search server, protocol, or country..."
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (query.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f))
                        .clickable { onQueryChange("") },
                    contentAlignment = Alignment.Center
                ) {
                    CloseGlyph(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SortAndFilterBar(
    sortMode: ServerSortMode,
    onSortModeChange: (ServerSortMode) -> Unit,
    groups: List<String>,
    selectedGroup: String,
    onSelectGroup: (String) -> Unit,
    isRtl: Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // ردیف انتخاب نوع مرتب‌سازی
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item {
                SelectableChip(
                    label = bi(isRtl, "پیش‌فرض", "Default"),
                    selected = sortMode == ServerSortMode.DEFAULT,
                    onClick = { onSortModeChange(ServerSortMode.DEFAULT) }
                )
            }
            item {
                SelectableChip(
                    label = bi(isRtl, "کمترین پینگ", "Fastest Ping"),
                    selected = sortMode == ServerSortMode.PING_ASC,
                    leadingDotColor = PingGoodGreen,
                    onClick = { onSortModeChange(ServerSortMode.PING_ASC) }
                )
            }
            item {
                SelectableChip(
                    label = bi(isRtl, "نام (الف-ی)", "Name (A-Z)"),
                    selected = sortMode == ServerSortMode.NAME_ASC,
                    onClick = { onSortModeChange(ServerSortMode.NAME_ASC) }
                )
            }
        }

        // فیلتر گروه/اشتراک (فقط در صورت وجود بیش از یک گروه)
        if (groups.size > 1) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item {
                    SelectableChip(
                        label = bi(isRtl, "همه گروه‌ها", "All Groups"),
                        selected = selectedGroup.isEmpty(),
                        onClick = { onSelectGroup("") }
                    )
                }
                items(groups) { group ->
                    SelectableChip(
                        label = group,
                        selected = selectedGroup == group,
                        onClick = {
                            onSelectGroup(if (selectedGroup == group) "" else group)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectableChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    leadingDotColor: Color? = null
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        },
        animationSpec = tween(180),
        label = "chipBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        },
        animationSpec = tween(180),
        label = "chipBorder"
    )

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (leadingDotColor != null) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(leadingDotColor)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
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

@Composable
private fun ServerItemCard(
    server: ServerItemUi,
    isActive: Boolean,
    isConnected: Boolean,
    isRtl: Boolean,
    onSelect: () -> Unit,
    onTestPing: () -> Unit
) {
    val activeAccent = if (isConnected) PingGoodGreen else MaterialTheme.colorScheme.primary

    val cardBg by animateColorAsState(
        targetValue = if (isActive) {
            activeAccent.copy(alpha = 0.11f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f)
        },
        animationSpec = tween(220),
        label = "serverCardBg"
    )
    val cardBorder by animateColorAsState(
        targetValue = if (isActive) {
            activeAccent.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        },
        animationSpec = tween(220),
        label = "serverCardBorder"
    )

    val flag = remember(server.countryCode) {
        countryCodeToFlag(server.countryCode)
    }

    val pingColor = pingQualityColor(server.pingMs, MaterialTheme.colorScheme.onSurfaceVariant)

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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            // نشانگر انتخاب / پرچم کشور
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(
                        if (isActive) {
                            activeAccent.copy(alpha = 0.18f)
                        } else {
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                when {
                    flag.isNotEmpty() -> {
                        Text(
                            text = flag,
                            fontSize = 21.sp
                        )
                    }
                    isActive -> {
                        CheckGlyph(
                            color = activeAccent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    else -> {
                        NodeGlyph(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // نام سرور، پروتکل و زیرعنوان
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isActive) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(activeAccent)
                        )
                    }
                    Text(
                        text = server.name.ifBlank { bi(isRtl, "سرور بدون نام", "Unnamed Server") },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (server.protocol.isNotBlank()) {
                        ProtocolBadge(protocol = server.protocol)
                    }

                    val meta = buildString {
                        if (server.groupName.isNotBlank()) {
                            append(server.groupName)
                        } else if (server.address.isNotBlank()) {
                            append(forceLtr(server.address))
                            if (server.port != null && server.port > 0) {
                                append(forceLtr(":${server.port}"))
                            }
                        }
                    }

                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // دکمه و نشانگر پینگ تکی
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (server.isTestingPing) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                } else {
                    pingColor.copy(alpha = 0.12f)
                },
                border = BorderStroke(
                    width = 1.dp,
                    color = if (server.isTestingPing) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                    } else {
                        pingColor.copy(alpha = 0.28f)
                    }
                ),
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = !server.isTestingPing, onClick = onTestPing)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (server.isTestingPing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "...",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        SignalBarsGlyph(
                            pingMs = server.pingMs,
                            activeColor = pingColor,
                            inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = formatServerPing(server.pingMs, isRtl),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            ),
                            color = pingColor,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProtocolBadge(protocol: String) {
    val normalized = protocol.trim().uppercase(Locale.US)
    val badgeColor = when {
        normalized.contains("VLESS") -> Color(0xFF8B5CF6)
        normalized.contains("VMESS") -> Color(0xFF3B82F6)
        normalized.contains("TROJAN") -> Color(0xFFEC4899)
        normalized.contains("HYSTERIA") || normalized.contains("TUIC") -> Color(0xFFF59E0B)
        normalized.contains("WIREGUARD") || normalized == "WG" -> Color(0xFF10B981)
        normalized.contains("SS") || normalized.contains("SHADOW") -> Color(0xFF06B6D4)
        else -> MaterialTheme.colorScheme.primary
    }

    Surface(
        shape = RoundedCornerShape(7.dp),
        color = badgeColor.copy(alpha = 0.14f)
    ) {
        Text(
            text = forceLtr(normalized),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp
            ),
            color = badgeColor,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            maxLines = 1
        )
    }
}

@Composable
private fun EmptyServersPlaceholder(
    isSearchEmpty: Boolean,
    isRtl: Boolean,
    onResetSearch: () -> Unit,
    onOpenSubscriptions: (() -> Unit)?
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
                if (isSearchEmpty) {
                    SearchGlyph(
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp)
                    )
                } else {
                    NodeGlyph(
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            Text(
                text = if (isSearchEmpty) {
                    bi(isRtl, "سروری با این فیلتر پیدا نشد", "No matching servers found")
                } else {
                    bi(isRtl, "لیست سرورها خالی است", "No servers available")
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = if (isSearchEmpty) {
                    bi(isRtl, "عبارت جستجو یا فیلتر گروه را پاک کنید.", "Try clearing your search or group filter.")
                } else {
                    bi(isRtl, "از بخش اشتراک‌ها لینک یا کانفیگ اضافه کنید.", "Add a subscription link or config from Subscriptions.")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (isSearchEmpty) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onResetSearch)
                ) {
                    Text(
                        text = bi(isRtl, "پاک کردن فیلترها", "Clear Filters"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
            } else if (onOpenSubscriptions != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenSubscriptions)
                ) {
                    Text(
                        text = bi(isRtl, "مدیریت اشتراک‌ها", "Open Subscriptions"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
            }
        }
    }
}

// --- آیکون‌های برداری سبک ---

@Composable
private fun SearchGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.12f
        val radius = size.minDimension * 0.30f
        val center = Offset(size.width * 0.43f, size.height * 0.43f)
        drawCircle(
            color = color,
            radius = radius,
            center = center,
            style = Stroke(width = strokeWidth)
        )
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
private fun CloseGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.16f
        val pad = size.minDimension * 0.18f
        drawLine(
            color = color,
            start = Offset(pad, pad),
            end = Offset(size.width - pad, size.height - pad),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(size.width - pad, pad),
            end = Offset(pad, size.height - pad),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun BoltGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.58f, size.height * 0.08f)
            lineTo(size.width * 0.22f, size.height * 0.54f)
            lineTo(size.width * 0.49f, size.height * 0.54f)
            lineTo(size.width * 0.40f, size.height * 0.92f)
            lineTo(size.width * 0.78f, size.height * 0.44f)
            lineTo(size.width * 0.52f, size.height * 0.44f)
            close()
        }
        drawPath(path = path, color = color)
    }
}

@Composable
private fun NodeGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = size.minDimension * 0.09f)
        val pad = size.width * 0.12f
        val boxW = size.width - pad * 2f
        val boxH = size.height * 0.32f
        val r = CornerRadius(size.minDimension * 0.14f)

        drawRoundRect(
            color = color,
            topLeft = Offset(pad, size.height * 0.14f),
            size = Size(boxW, boxH),
            cornerRadius = r,
            style = stroke
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(pad, size.height * 0.54f),
            size = Size(boxW, boxH),
            cornerRadius = r,
            style = stroke
        )
        drawCircle(
            color = color,
            radius = size.minDimension * 0.06f,
            center = Offset(size.width * 0.28f, size.height * 0.30f)
        )
        drawCircle(
            color = color,
            radius = size.minDimension * 0.06f,
            center = Offset(size.width * 0.28f, size.height * 0.70f)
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
private fun SignalBarsGlyph(
    pingMs: Int?,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier
) {
    val activeBars = when {
        pingMs == null || pingMs <= 0 -> 0
        pingMs < 150 -> 3
        pingMs < 350 -> 2
        else -> 1
    }

    Canvas(modifier = modifier) {
        val barWidth = size.width * 0.22f
        val radius = CornerRadius(barWidth * 0.5f)
        val heights = listOf(0.36f, 0.64f, 0.92f)
        val xs = listOf(0.08f, 0.39f, 0.70f)

        for (i in heights.indices) {
            val h = size.height * heights[i]
            drawRoundRect(
                color = if (i < activeBars) activeColor else inactiveColor,
                topLeft = Offset(size.width * xs[i], size.height - h),
                size = Size(barWidth, h),
                cornerRadius = radius
            )
        }
    }
}

// --- توابع کمکی ---

private fun bi(isRtl: Boolean, fa: String, en: String): String = if (isRtl) fa else en

private fun forceLtr(text: String): String = "\u2066$text\u2069"

private fun pingSortRank(pingMs: Int?): Int = when {
    pingMs == null -> Int.MAX_VALUE - 1
    pingMs <= 0 -> Int.MAX_VALUE
    else -> pingMs
}

private fun pingQualityColor(pingMs: Int?, neutral: Color): Color = when {
    pingMs == null -> neutral
    pingMs <= 0 -> PingBadRed
    pingMs < 150 -> PingGoodGreen
    pingMs < 350 -> PingMediumAmber
    else -> PingBadRed
}

private fun formatServerPing(pingMs: Int?, isRtl: Boolean): String = when {
    pingMs == null -> forceLtr("-- ms")
    pingMs <= 0 -> bi(isRtl, "خطا", "Err")
    else -> forceLtr("$pingMs ms")
}

private fun countryCodeToFlag(countryCode: String): String {
    val code = countryCode.trim().uppercase(Locale.US)
    if (code.length != 2 || !code[0].isLetter() || !code[1].isLetter()) return ""
    val first = Character.codePointAt(code, 0) - 0x41 + 0x1F1E6
    val second = Character.codePointAt(code, 1) - 0x41 + 0x1F1E6
    return String(Character.toChars(first)) + String(Character.toChars(second))
}
