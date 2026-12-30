package com.hajimiledger.app.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hajimiledger.app.capture.CaptureOrchestrator
import com.hajimiledger.app.data.AppPreferences
import com.hajimiledger.app.data.AppPreferencesStore
import com.hajimiledger.app.data.AppThemeStyle
import com.hajimiledger.app.data.BackgroundScaleMode
import com.hajimiledger.app.data.InteractionMode
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.interaction.BookingNotificationManager
import com.hajimiledger.app.security.AppLockManager
import com.hajimiledger.app.ui.theme.CustomBackgroundStorage
import com.hajimiledger.app.ui.theme.HajimiIcons
import com.hajimiledger.app.ui.theme.LocalHajimiColors
import com.hajimiledger.app.ui.theme.tabularNums
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.MoneyConstants
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.CaptureParserEngine
import java.io.File
import java.math.BigDecimal
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SettingsSubPage {
    OVERVIEW,
    PERMISSIONS,
    LOGS_TESTBENCH,
    EXCHANGE_RATES,
    MERCHANT_RULES
}

@Composable
fun SettingsScreen(
    repository: LedgerRepository,
    preferencesStore: AppPreferencesStore,
    parserEngine: CaptureParserEngine,
    orchestrator: CaptureOrchestrator,
    notificationManager: BookingNotificationManager,
    subPage: SettingsSubPage,
    onChangeSubPage: (SettingsSubPage) -> Unit,
    onEditTransaction: (Long) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    when (subPage) {
        SettingsSubPage.PERMISSIONS -> {
            Column(modifier = modifier.fillMaxSize()) {
                SubPageBackBar(title = "自动记账诊断", onBack = { onChangeSubPage(SettingsSubPage.OVERVIEW) })
                PermissionHealthScreen(
                    preferencesStore = preferencesStore,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        SettingsSubPage.LOGS_TESTBENCH -> {
            Column(modifier = modifier.fillMaxSize()) {
                SubPageBackBar(title = "待核对账单与记账规则", onBack = { onChangeSubPage(SettingsSubPage.OVERVIEW) })
                CaptureLogTestbenchScreen(
                    repository = repository,
                    parserEngine = parserEngine,
                    orchestrator = orchestrator,
                    notificationManager = notificationManager,
                    onEditTransaction = onEditTransaction,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        SettingsSubPage.EXCHANGE_RATES -> {
            ExchangeRatesSubScreen(
                repository = repository,
                onBack = { onChangeSubPage(SettingsSubPage.OVERVIEW) },
                onShowMessage = onShowMessage,
                modifier = modifier
            )
        }
        SettingsSubPage.MERCHANT_RULES -> {
            MerchantRulesSubScreen(
                repository = repository,
                onBack = { onChangeSubPage(SettingsSubPage.OVERVIEW) },
                onShowMessage = onShowMessage,
                modifier = modifier
            )
        }
        SettingsSubPage.OVERVIEW -> {
            SettingsOverviewContent(
                repository = repository,
                preferencesStore = preferencesStore,
                onNavigate = onChangeSubPage,
                onShowMessage = onShowMessage,
                modifier = modifier
            )
        }
    }
}

@Composable
private fun SubPageBackBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("‹ 返回设置") }
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SettingsOverviewContent(
    repository: LedgerRepository,
    preferencesStore: AppPreferencesStore,
    onNavigate: (SettingsSubPage) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hajimiColors = LocalHajimiColors.current
    val prefs by preferencesStore.preferencesFlow.collectAsState(initial = AppPreferences())
    val biometricAvailable = remember(context) { AppLockManager.isBiometricHardwarePresent(context) }

    var pendingRestoreJson by remember { mutableStateOf<String?>(null) }
    var showSetPinDialog by remember { mutableStateOf(false) }
    var enableLockAfterPinSet by remember { mutableStateOf(false) }

    val cardContainerAlpha = hajimiColors.cardOpacity
    val cardColors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = cardContainerAlpha)
    )

    // Local image picker (zero storage permissions needed via Android SAF GetContent)
    val pickWallpaperLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = CustomBackgroundStorage.importFromUriDetailed(
                context = context,
                sourceUri = uri,
                previousPath = prefs.customBackgroundPath
            )
            result.onSuccess { savedPath ->
                preferencesStore.setCustomBackgroundPath(savedPath)
                onShowMessage("已应用本地自定义背景图（仅保存在本机）")
            }.onFailure { err ->
                onShowMessage(err.message ?: "读取图片失败，请选择常见 JPG/PNG/WebP 图片")
            }
        }
    }

    // Offline SAF JSON backup export
    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val json = repository.exportAllActiveDataAsJson()
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("无法打开目标文件")
                }
            }.onSuccess {
                onShowMessage("已离线导出 JSON 备份文件")
            }.onFailure {
                onShowMessage(it.message ?: "导出失败")
            }
        }
    }

    // Offline SAF JSON restore (validates + prompts confirmation + auto safety backup before overwriting)
    val restoreJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: error("无法读取备份文件")
                }
            }.onSuccess { content ->
                pendingRestoreJson = content
            }.onFailure {
                onShowMessage(it.message ?: "读取备份文件失败")
            }
        }
    }

    // Offline SAF CSV export
    val exportCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val csv = repository.exportAllActiveTransactionsAsCsv()
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(csv.toByteArray(Charsets.UTF_8))
                    } ?: error("无法打开目标文件")
                }
            }.onSuccess {
                onShowMessage("已离线导出 CSV 账单表格")
            }.onFailure {
                onShowMessage(it.message ?: "导出失败")
            }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Unified page header ("设置")
        item {
            if (hajimiColors.hasCustomBackground) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = cardContainerAlpha),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "设置",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            } else {
                Text(
                    text = "设置",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
        }

        // 2×2 Theme Swatch Preview Cards + Local Custom Background Image
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("界面风格", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    val styles = AppThemeStyle.entries
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (rowIndex in 0 until styles.size step 2) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                for (colOffset in 0..1) {
                                    val style = styles.getOrNull(rowIndex + colOffset)
                                    if (style != null) {
                                        ThemeSwatchCard(
                                            style = style,
                                            selected = prefs.themeStyle == style,
                                            onClick = { scope.launch { preferencesStore.setThemeStyle(style) } },
                                            modifier = Modifier.weight(1f)
                                        )
                                    } else {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                    Text(
                        text = "当前：${prefs.themeStyle.displayName} · ${prefs.themeStyle.subtitle}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (prefs.themeStyle == AppThemeStyle.MATERIAL_YOU && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("跟随系统壁纸动态取色", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Android 12+ 原生莫奈配色",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = prefs.useDynamicColor,
                                onCheckedChange = { checked ->
                                    scope.launch { preferencesStore.setUseDynamicColor(checked) }
                                }
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text("自定义背景图片", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "仅保存在本机，无需相册常驻权限",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { pickWallpaperLauncher.launch("image/*") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(if (prefs.customBackgroundPath == null) "选择本地图片" else "更换背景图")
                        }
                        if (prefs.customBackgroundPath != null) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        CustomBackgroundStorage.clearCustomBackground(context, prefs.customBackgroundPath)
                                        preferencesStore.setCustomBackgroundPath(null)
                                        onShowMessage("已恢复默认纯色背景")
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("恢复默认")
                            }
                        }
                    }

                    if (prefs.customBackgroundPath != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (mode in BackgroundScaleMode.entries) {
                                FilterChip(
                                    selected = prefs.customBackgroundScaleMode == mode,
                                    onClick = { scope.launch { preferencesStore.setCustomBackgroundScaleMode(mode) } },
                                    label = { Text(mode.displayName) }
                                )
                            }
                        }

                        var overlaySlider by remember(prefs.customBackgroundOverlayPercent) {
                            mutableFloatStateOf(prefs.customBackgroundOverlayPercent.toFloat())
                        }
                        Column {
                            Text(
                                text = "背景遮罩浓度：${overlaySlider.roundToInt()}%（越低图片越清晰）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Slider(
                                value = overlaySlider,
                                onValueChange = { value -> overlaySlider = value },
                                onValueChangeFinished = {
                                    scope.launch {
                                        preferencesStore.setCustomBackgroundOverlayPercent(overlaySlider.roundToInt())
                                    }
                                },
                                valueRange = AppPreferences.MIN_BG_OVERLAY_PERCENT.toFloat()..AppPreferences.MAX_BG_OVERLAY_PERCENT.toFloat()
                            )
                        }

                        var cardOpacitySlider by remember(prefs.customBackgroundCardOpacityPercent) {
                            mutableFloatStateOf(prefs.customBackgroundCardOpacityPercent.toFloat())
                        }
                        Column {
                            Text(
                                text = "卡片不透明度：${cardOpacitySlider.roundToInt()}%（越低越能透出图片）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Slider(
                                value = cardOpacitySlider,
                                onValueChange = { value -> cardOpacitySlider = value },
                                onValueChangeFinished = {
                                    scope.launch {
                                        preferencesStore.setCustomBackgroundCardOpacityPercent(cardOpacitySlider.roundToInt())
                                    }
                                },
                                valueRange = AppPreferences.MIN_CARD_OPACITY_PERCENT.toFloat()..AppPreferences.MAX_CARD_OPACITY_PERCENT.toFloat()
                            )
                        }
                    }
                }
            }
        }

        // Auto-Capture Mode (Radio Buttons with descriptions)
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("自动记账", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (prefs.autoCaptureEnabled) "已开启自动识别监听" else "已暂停自动入账",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.autoCaptureEnabled,
                            onCheckedChange = { checked ->
                                scope.launch { preferencesStore.setAutoCaptureEnabled(checked) }
                            }
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    RadioOptionRow(
                        selected = prefs.interactionMode == InteractionMode.SILENT_AUTO_BOOK,
                        title = "静默入账",
                        subtitle = "自动记账，只发送通知",
                        onClick = { scope.launch { preferencesStore.setInteractionMode(InteractionMode.SILENT_AUTO_BOOK) } }
                    )
                    RadioOptionRow(
                        selected = prefs.interactionMode == InteractionMode.FLOATING_CONFIRM_POPUP,
                        title = "弹窗确认",
                        subtitle = "每笔账单弹出悬浮窗，确认后才入账",
                        onClick = { scope.launch { preferencesStore.setInteractionMode(InteractionMode.FLOATING_CONFIRM_POPUP) } }
                    )

                    if (prefs.interactionMode == InteractionMode.FLOATING_CONFIRM_POPUP) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, top = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "自动保存倒计时：${prefs.floatingCountdownSeconds} 秒",
                                style = MaterialTheme.typography.bodySmall.tabularNums()
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            preferencesStore.setFloatingCountdownSeconds(prefs.floatingCountdownSeconds - 1)
                                        }
                                    },
                                    enabled = prefs.floatingCountdownSeconds > AppPreferences.MIN_FLOATING_COUNTDOWN_SECONDS,
                                    modifier = Modifier.heightIn(min = 44.dp)
                                ) { Text("−") }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            preferencesStore.setFloatingCountdownSeconds(prefs.floatingCountdownSeconds + 1)
                                        }
                                    },
                                    enabled = prefs.floatingCountdownSeconds < AppPreferences.MAX_FLOATING_COUNTDOWN_SECONDS,
                                    modifier = Modifier.heightIn(min = 44.dp)
                                ) { Text("+") }
                            }
                        }
                    }
                }
            }
        }

        // Clean list rows for tools (icon + title + chevron, zero developer jargon)
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                Column(modifier = Modifier.padding(vertical = 6.dp)) {
                    Text(
                        text = "工具与规则",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                    SettingsListRow(
                        icon = HajimiIcons.Shield,
                        title = "自动记账诊断",
                        onClick = { onNavigate(SettingsSubPage.PERMISSIONS) }
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                    SettingsListRow(
                        icon = HajimiIcons.ListCheck,
                        title = "待核对账单与记账规则",
                        onClick = { onNavigate(SettingsSubPage.LOGS_TESTBENCH) }
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                    SettingsListRow(
                        icon = HajimiIcons.Currency,
                        title = "外币参考汇率",
                        onClick = { onNavigate(SettingsSubPage.EXCHANGE_RATES) }
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                    SettingsListRow(
                        icon = HajimiIcons.Sparkle,
                        title = "商户分类记忆",
                        onClick = { onNavigate(SettingsSubPage.MERCHANT_RULES) }
                    )
                }
            }
        }

        // App Lock section (item 11)
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("应用锁", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "打开账本时使用本地密码或指纹/面容验证",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.appLockEnabled,
                            onCheckedChange = { wantEnable ->
                                if (wantEnable && prefs.appLockPinHash == null) {
                                    enableLockAfterPinSet = true
                                    showSetPinDialog = true
                                } else {
                                    scope.launch { preferencesStore.setAppLockEnabled(wantEnable) }
                                }
                            }
                        )
                    }

                    if (prefs.appLockEnabled) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("本地数字密码", style = MaterialTheme.typography.bodyMedium)
                            TextButton(
                                onClick = {
                                    enableLockAfterPinSet = false
                                    showSetPinDialog = true
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("修改密码")
                            }
                        }

                        if (biometricAvailable) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("指纹 / 面容解锁", style = MaterialTheme.typography.bodyMedium)
                                Switch(
                                    checked = prefs.appLockUseBiometric,
                                    onCheckedChange = { checked ->
                                        scope.launch { preferencesStore.setAppLockUseBiometric(checked) }
                                    }
                                )
                            }
                        }

                        Text("自动锁定时间", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(0 to "每次打开", 1 to "1 分钟", 5 to "5 分钟", 15 to "15 分钟").forEach { (mins, label) ->
                                FilterChip(
                                    selected = prefs.appLockTimeoutMinutes == mins,
                                    onClick = { scope.launch { preferencesStore.setAppLockTimeoutMinutes(mins) } },
                                    label = { Text(label) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("最近任务隐私遮罩", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "切换多任务界面时隐藏账本画面",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = prefs.appLockSecureRecents,
                                onCheckedChange = { checked ->
                                    scope.launch { preferencesStore.setAppLockSecureRecents(checked) }
                                }
                            )
                        }
                    }
                }
            }
        }

        // Offline Data Export & JSON Snapshot Restore (item 10)
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("离线数据", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "所有数据留存本机。恢复快照前会自动保存一份当前备份到应用私有目录。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { exportJsonLauncher.launch("基米记米_账本快照.json") },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text("导出 JSON")
                        }
                        OutlinedButton(
                            onClick = { restoreJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text("从 JSON 恢复")
                        }
                    }
                    OutlinedButton(
                        onClick = { exportCsvLauncher.launch("基米记米_账单明细.csv") },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Icon(
                            imageVector = HajimiIcons.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("导出 CSV 账单表格")
                    }
                }
            }
        }

        item {
            val versionInfoText = remember(context) {
                runCatching {
                    val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        context.packageManager.getPackageInfo(
                            context.packageName,
                            PackageManager.PackageInfoFlags.of(0L)
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        context.packageManager.getPackageInfo(context.packageName, 0)
                    }
                    val vName = pkgInfo.versionName ?: "0.2.2"
                    val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        pkgInfo.longVersionCode
                    } else {
                        @Suppress("DEPRECATION")
                        pkgInfo.versionCode.toLong()
                    }
                    "v$vName ($vCode)"
                }.getOrDefault("v0.2.2")
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 64.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = versionInfoText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "作者：不安分的小黑山羊",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    pendingRestoreJson?.let { rawJson ->
        AlertDialog(
            onDismissRequest = { pendingRestoreJson = null },
            title = { Text("确认从快照恢复？") },
            text = {
                Text(
                    text = "恢复操作将覆盖当前账本中的账户、分类、汇率与流水。为防止误操作，系统会先自动备份一份当前数据到本机。",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingRestoreJson = null
                        scope.launch {
                            runCatching {
                                repository.restoreFromJsonSnapshot(
                                    jsonText = rawJson,
                                    backupCurrentData = { currentSnapshot ->
                                        withContext(Dispatchers.IO) {
                                            File(context.filesDir, "auto_backup_before_restore.json")
                                                .writeText(currentSnapshot, Charsets.UTF_8)
                                        }
                                    }
                                )
                            }.onSuccess { restoredCount ->
                                onShowMessage("已恢复 $restoredCount 笔账单（已自动保存恢复前备份）")
                            }.onFailure { err ->
                                onShowMessage(err.message ?: "恢复失败，原数据未修改")
                            }
                        }
                    }
                ) {
                    Text("确认覆盖恢复")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestoreJson = null }) { Text("取消") }
            }
        )
    }

    if (showSetPinDialog) {
        SetPinDialog(
            onDismiss = { showSetPinDialog = false },
            onSavePin = { newPin ->
                scope.launch {
                    val hash = AppLockManager.hashPin(newPin)
                    preferencesStore.setAppLockPinHash(hash)
                    if (enableLockAfterPinSet) {
                        preferencesStore.setAppLockEnabled(true)
                    }
                    showSetPinDialog = false
                    onShowMessage("已保存本地数字密码")
                }
            }
        )
    }
}

@Composable
private fun ThemeSwatchCard(
    style: AppThemeStyle,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (bg, card, accent, ink) = when (style) {
        AppThemeStyle.WARM_CREAM -> QuadColors(Color(0xFFFBF7F0), Color(0xFFFFFDF9), Color(0xFFC26D3A), Color(0xFF332622))
        AppThemeStyle.MATERIAL_YOU -> QuadColors(Color(0xFFFAF8FF), Color(0xFFFFFFFF), Color(0xFF6750A4), Color(0xFF1D1B20))
        AppThemeStyle.MINIMAL_WHITE -> QuadColors(Color(0xFFF5F6F8), Color(0xFFFFFFFF), Color(0xFF18181B), Color(0xFF111827))
        AppThemeStyle.AMOLED_DARK -> QuadColors(Color(0xFF0B0F14), Color(0xFF151B23), Color(0xFF2DD4BF), Color(0xFFF3F4F6))
    }

    Surface(
        modifier = modifier
            .heightIn(min = 92.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Box(modifier = Modifier.padding(10.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Mini phone preview card
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = card,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.55f)
                                .height(6.dp)
                                .clip(CircleShape)
                                .background(accent)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.85f)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(ink.copy(alpha = 0.25f))
                        )
                    }
                }
                Text(
                    text = style.displayName,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = ink
                )
            }

            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = HajimiIcons.Check,
                        contentDescription = "已选中",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

private data class QuadColors(
    val bg: Color,
    val card: Color,
    val accent: Color,
    val ink: Color
)

@Composable
private fun RadioOptionRow(
    selected: Boolean,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SettingsListRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = HajimiIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun SetPinDialog(
    onDismiss: () -> Unit,
    onSavePin: (String) -> Unit
) {
    var pin1 by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置数字密码") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "请设置 4–8 位纯数字密码，仅保存在本机。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = pin1,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) { pin1 = it; error = null } },
                    label = { Text("输入新密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pin2,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) { pin2 = it; error = null } },
                    label = { Text("再次输入确认") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when {
                        pin1.length < 4 -> error = "密码至少需要 4 位数字"
                        pin1 != pin2 -> error = "两次输入的密码不一致"
                        else -> onSavePin(pin1)
                    }
                }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun ExchangeRatesSubScreen(
    repository: LedgerRepository,
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val hajimiColors = LocalHajimiColors.current
    val rates by repository.observeExchangeRates().collectAsState(initial = emptyList())
    val rateMap = remember(rates) { rates.associateBy { it.currencyCode } }
    var editingCurrency by remember { mutableStateOf<CurrencySpec?>(null) }

    val cardColors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = hajimiColors.cardOpacity)
    )

    Column(modifier = modifier.fillMaxSize()) {
        SubPageBackBar(title = "外币参考汇率", onBack = onBack)
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text(
                    text = "修改参考汇率仅影响此后新记入的估算账单，不会改动历史账单金额。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            items(CurrencySpec.entries.filter { it != CurrencySpec.CNY }, key = { it.code }) { curr ->
                val rateRow = rateMap[curr.code]
                val rateText = rateRow?.let {
                    BigDecimal.valueOf(it.rateToCnyMicros)
                        .divide(BigDecimal.valueOf(MoneyConstants.RATE_SCALE_MICROS))
                        .stripTrailingZeros()
                        .toPlainString()
                } ?: "未设置"
                Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("${curr.displayName} (${curr.code} ${curr.symbol})", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "1 ${curr.code} = $rateText CNY",
                                style = MaterialTheme.typography.bodySmall.tabularNums(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = { editingCurrency = curr },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("修改")
                        }
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(32.dp)) }
        }
    }

    editingCurrency?.let { curr ->
        val existing = rateMap[curr.code]
        var rateInput by remember(curr) {
            mutableStateOf(
                existing?.let {
                    BigDecimal.valueOf(it.rateToCnyMicros)
                        .divide(BigDecimal.valueOf(MoneyConstants.RATE_SCALE_MICROS))
                        .stripTrailingZeros()
                        .toPlainString()
                }.orEmpty()
            )
        }
        var error by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { editingCurrency = null },
            title = { Text("修改 ${curr.displayName} (${curr.code}) 参考汇率") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = rateInput,
                        onValueChange = { rateInput = it },
                        label = { Text("1 ${curr.code} = ? CNY（如 7.25）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val micros = parseRateInputToMicros(rateInput)
                        if (micros == null) {
                            error = "请输入有效的正数汇率"
                            return@Button
                        }
                        scope.launch {
                            runCatching { repository.updateReferenceRate(curr, micros) }
                                .onSuccess {
                                    editingCurrency = null
                                    onShowMessage("已更新 ${curr.code} 参考汇率")
                                }
                                .onFailure { error = it.message ?: "更新失败" }
                        }
                    }
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editingCurrency = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun MerchantRulesSubScreen(
    repository: LedgerRepository,
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val hajimiColors = LocalHajimiColors.current
    val rules by repository.observeMerchantCategoryRules().collectAsState(initial = emptyList())
    val categories by repository.observeAllCategories().collectAsState(initial = emptyList())
    val categoriesById = remember(categories) { categories.associateBy { it.id } }

    val cardColors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = hajimiColors.cardOpacity)
    )

    Column(modifier = modifier.fillMaxSize()) {
        SubPageBackBar(title = "商户分类记忆", onBack = onBack)
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "已学习 ${rules.size} 条个人分类习惯",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        enabled = rules.isNotEmpty(),
                        onClick = {
                            scope.launch {
                                repository.clearMerchantCategoryRules()
                                onShowMessage("已清空所有商户分类记忆")
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("全部清空") }
                }
            }
            if (rules.isEmpty()) {
                item {
                    Text(
                        text = "当你在修改账单、手动记账或悬浮窗调整分类后，系统会自动记住你的习惯显示在这里。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(rules, key = { "${it.merchantNormalized}_${it.transactionType}" }) { rule ->
                    Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${rule.merchantNormalized} (${rule.transactionType})",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "归类为：${categoriesById[rule.categoryId]?.name ?: "#${rule.categoryId}"} · 命中 ${rule.hitCount} 次",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        repository.deleteMerchantCategoryRule(
                                            rule.merchantNormalized,
                                            TransactionType.valueOf(rule.transactionType)
                                        )
                                        onShowMessage("已移除「${rule.merchantNormalized}」分类记忆")
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("删除") }
                        }
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(32.dp)) }
        }
    }
}
