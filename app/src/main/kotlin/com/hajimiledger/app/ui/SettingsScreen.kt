package com.hajimiledger.app.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hajimiledger.app.capture.CaptureOrchestrator
import com.hajimiledger.app.data.AppPreferences
import com.hajimiledger.app.data.AppPreferencesStore
import com.hajimiledger.app.data.AppThemeStyle
import com.hajimiledger.app.data.InteractionMode
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.interaction.BookingNotificationManager
import com.hajimiledger.app.ui.theme.CustomBackgroundStorage
import com.hajimiledger.app.ui.theme.LocalHajimiColors
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.MoneyConstants
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.CaptureParserEngine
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
                SubPageBackBar(title = "权限健康与多品牌保活", onBack = { onChangeSubPage(SettingsSubPage.OVERVIEW) })
                PermissionHealthScreen(
                    preferencesStore = preferencesStore,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        SettingsSubPage.LOGS_TESTBENCH -> {
            Column(modifier = modifier.fillMaxSize()) {
                SubPageBackBar(title = "捕获日志与规则测试台", onBack = { onChangeSubPage(SettingsSubPage.OVERVIEW) })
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
        TextButton(onClick = onBack) { Text("‹ 返回设置") }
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

    val cardContainerAlpha = if (hajimiColors.hasCustomBackground) 0.90f else 1f
    val cardColors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = cardContainerAlpha)
    )

    // Local image picker (zero storage permissions needed via Android SAF GetContent)
    val pickWallpaperLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val savedPath = runCatching {
                CustomBackgroundStorage.importFromUri(context, uri, prefs.customBackgroundPath)
            }.getOrNull()
            if (savedPath != null) {
                preferencesStore.setCustomBackgroundPath(savedPath)
                onShowMessage("已应用本地自定义背景图（仅保存在本机）")
            } else {
                onShowMessage("读取图片失败，请选择常见 JPG/PNG/WebP 图片")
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
        item {
            Text(
                text = "设置与个性化",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }

        // Theme Switcher (All 4 Styles) + Local Custom Background Image
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("界面风格切换（4 套主题任选）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (style in AppThemeStyle.entries) {
                            FilterChip(
                                selected = prefs.themeStyle == style,
                                onClick = { scope.launch { preferencesStore.setThemeStyle(style) } },
                                label = { Text("${style.displayName} · ${style.subtitle}") },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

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

                    Text("自定义背景图片（纯本地，无需相册常驻权限）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { pickWallpaperLauncher.launch("image/*") }) {
                            Text(if (prefs.customBackgroundPath == null) "从本地相册选择" else "更换背景图")
                        }
                        if (prefs.customBackgroundPath != null) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        CustomBackgroundStorage.clearCustomBackground(context, prefs.customBackgroundPath)
                                        preferencesStore.setCustomBackgroundPath(null)
                                        onShowMessage("已恢复默认纯色背景")
                                    }
                                }
                            ) {
                                Text("恢复默认")
                            }
                        }
                    }

                    if (prefs.customBackgroundPath != null) {
                        var overlaySlider by remember(prefs.customBackgroundOverlayPercent) {
                            mutableFloatStateOf(prefs.customBackgroundOverlayPercent.toFloat())
                        }
                        Column {
                            Text(
                                text = "背景柔和遮罩浓度：${overlaySlider.roundToInt()}%（越高文字越清晰）",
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
                    }
                }
            }
        }

        // Auto-Capture Mode & Floating Countdown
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
                            Text("自动记账总开关", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (prefs.autoCaptureEnabled) "已开启双通道监听" else "已暂停自动入账",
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

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = prefs.interactionMode == InteractionMode.SILENT_AUTO_BOOK,
                            onClick = { scope.launch { preferencesStore.setInteractionMode(InteractionMode.SILENT_AUTO_BOOK) } },
                            label = { Text("静默入账+通知") }
                        )
                        FilterChip(
                            selected = prefs.interactionMode == InteractionMode.FLOATING_CONFIRM_POPUP,
                            onClick = { scope.launch { preferencesStore.setInteractionMode(InteractionMode.FLOATING_CONFIRM_POPUP) } },
                            label = { Text("悬浮确认窗") }
                        )
                    }

                    if (prefs.interactionMode == InteractionMode.FLOATING_CONFIRM_POPUP) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "悬浮窗自动保存倒计时：${prefs.floatingCountdownSeconds} 秒",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            preferencesStore.setFloatingCountdownSeconds(prefs.floatingCountdownSeconds - 1)
                                        }
                                    },
                                    enabled = prefs.floatingCountdownSeconds > AppPreferences.MIN_FLOATING_COUNTDOWN_SECONDS
                                ) { Text("-") }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            preferencesStore.setFloatingCountdownSeconds(prefs.floatingCountdownSeconds + 1)
                                        }
                                    },
                                    enabled = prefs.floatingCountdownSeconds < AppPreferences.MAX_FLOATING_COUNTDOWN_SECONDS
                                ) { Text("+") }
                            }
                        }
                    }
                }
            }
        }

        // Core Sub-screen Entries
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("自动采集与本地数据工具", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    OutlinedButton(
                        onClick = { onNavigate(SettingsSubPage.PERMISSIONS) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("权限健康检查与全品牌安卓保活指引")
                    }
                    OutlinedButton(
                        onClick = { onNavigate(SettingsSubPage.LOGS_TESTBENCH) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("捕获日志（补录待核对）与本地规则测试台")
                    }
                    OutlinedButton(
                        onClick = { onNavigate(SettingsSubPage.EXCHANGE_RATES) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("外币参考汇率管理（USD / EUR / JPY / HKD 等）")
                    }
                    OutlinedButton(
                        onClick = { onNavigate(SettingsSubPage.MERCHANT_RULES) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("商户分类记忆规则查看与清理")
                    }
                }
            }
        }

        // Local Offline Export
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("离线数据导出（只读快照，不联网）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "所有数据 100% 留存本机；可导出只读 JSON 快照或含转账详情的 UTF-8 CSV 账单表格。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { exportJsonLauncher.launch("基米记米_账本快照.json") }) {
                            Text("导出 JSON 快照")
                        }
                        OutlinedButton(onClick = { exportCsvLauncher.launch("基米记米_账单明细.csv") }) {
                            Text("导出 CSV 账单")
                        }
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
                    val vName = pkgInfo.versionName ?: "0.1.0"
                    val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        pkgInfo.longVersionCode
                    } else {
                        @Suppress("DEPRECATION")
                        pkgInfo.versionCode.toLong()
                    }
                    "基米记米 v$vName ($vCode) · 纯本地离线版"
                }.getOrDefault("基米记米 · 纯本地离线版")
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
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Text(
                    text = "作者：不安分的小黑山羊 · 图标插画：@hhxk233（已获授权）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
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
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = if (hajimiColors.hasCustomBackground) 0.90f else 1f)
    )

    Column(modifier = modifier.fillMaxSize()) {
        SubPageBackBar(title = "本地外币参考汇率", onBack = onBack)
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text(
                    text = "修改参考汇率仅影响此后新记入的估算账单，绝不篡改历史账单的已入账金额快照。",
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
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(onClick = { editingCurrency = curr }) {
                            Text("修改")
                        }
                    }
                }
            }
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
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = if (hajimiColors.hasCustomBackground) 0.90f else 1f)
    )

    Column(modifier = modifier.fillMaxSize()) {
        SubPageBackBar(title = "商户分类记忆规则", onBack = onBack)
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
                        }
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
                                }
                            ) { Text("删除") }
                        }
                    }
                }
            }
        }
    }
}
