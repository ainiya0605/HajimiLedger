package com.hajimiledger.app.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.hajimiledger.app.data.InteractionMode
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.interaction.BookingNotificationManager
import com.hajimiledger.app.security.AppLockManager
import com.hajimiledger.app.ui.theme.HajimiIcons
import com.hajimiledger.app.ui.theme.LocalHajimiColors
import com.hajimiledger.app.ui.theme.tabularNums
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.MoneyConstants
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.CaptureParserEngine
import java.io.File
import java.math.BigDecimal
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
    val deviceLockAvailable = remember(context) { AppLockManager.isDeviceLockAvailable(context) }

    var pendingRestoreJson by remember { mutableStateOf<String?>(null) }

    val cardColors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface
    )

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
            Text(
                text = "设置",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        // 2×2 Theme Swatch Preview Cards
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

        // Privacy & System Screen-Unlock App Lock (independent screenshot & recents switches)
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("隐私与解锁", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("允许截图", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                text = if (prefs.allowScreenshot) {
                                    "已允许在账本页面内截屏（系统解锁弹窗仍由系统保护）"
                                } else {
                                    "默认关闭，防止账本内容被截屏"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.allowScreenshot,
                            onCheckedChange = { allow ->
                                scope.launch { preferencesStore.setAllowScreenshot(allow) }
                            }
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("多任务界面隐藏内容", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                text = if (prefs.allowScreenshot) {
                                    "独立生效：切到后台时覆盖隐私画面，不影响页内截图"
                                } else {
                                    "已随防截屏保护自动隐藏；开启「允许截图」后可独立控制"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.hideInRecents,
                            onCheckedChange = { hide ->
                                scope.launch { preferencesStore.setHideInRecents(hide) }
                            }
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("应用锁", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                text = if (deviceLockAvailable) {
                                    "跟随手机系统解锁方式（指纹 / 面容 / 锁屏密码）"
                                } else {
                                    "请先在手机系统设置中开启锁屏密码或指纹/面容"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.appLockEnabled && deviceLockAvailable,
                            enabled = deviceLockAvailable || prefs.appLockEnabled,
                            onCheckedChange = { wantEnable ->
                                scope.launch { preferencesStore.setAppLockEnabled(wantEnable) }
                            }
                        )
                    }

                    if (prefs.appLockEnabled && deviceLockAvailable) {
                        Text("自动锁定时间", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(0 to "每次打开", 1 to "1 分钟", 5 to "5 分钟", 15 to "15 分钟").forEach { (mins, label) ->
                                FilterChip(
                                    selected = prefs.appLockTimeoutMinutes == mins,
                                    onClick = { scope.launch { preferencesStore.setAppLockTimeoutMinutes(mins) } },
                                    label = { Text(label, maxLines = 1, softWrap = false) }
                                )
                            }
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
                    val vName = pkgInfo.versionName ?: "0.2.6"
                    "基米记米 v$vName"
                }.getOrDefault("基米记米 v0.2.6")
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
        containerColor = MaterialTheme.colorScheme.surface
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
        containerColor = MaterialTheme.colorScheme.surface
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
