package com.hajimiledger.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hajimiledger.app.R
import com.hajimiledger.app.HajimiLedgerApp
import com.hajimiledger.app.capture.AndroidOemProfile
import com.hajimiledger.app.capture.PermissionHealthChecker
import com.hajimiledger.app.data.AppPreferences
import com.hajimiledger.app.data.AppPreferencesStore
import com.hajimiledger.app.data.InteractionMode
import com.hajimiledger.core.parser.SupportedPackages
import kotlinx.coroutines.launch

@Composable
fun PermissionHealthScreen(
    preferencesStore: AppPreferencesStore,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val prefs by preferencesStore.preferencesFlow.collectAsState(initial = AppPreferences())
    var health by remember { mutableStateOf(PermissionHealthChecker.inspect(context)) }
    val detectedProfile = remember { AndroidOemProfile.detectCurrentDevice() }
    var selectedProfile by remember { mutableStateOf(detectedProfile) }

    val postNotifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        health = PermissionHealthChecker.inspect(context)
    }

    // Refresh live permission snapshot whenever user returns from Android system settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                health = PermissionHealthChecker.inspect(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineSmall
        )
        Text(
            text = stringResource(R.string.bootstrap_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Privacy guarantee card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = stringResource(R.string.bootstrap_privacy_title),
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = stringResource(R.string.bootstrap_privacy_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Multi-brand Android OEM guide card (auto-detects current phone + supports switching any brand)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "各品牌手机权限与后台运行指引（当前识别：${detectedProfile.shortLabel}）",
                    style = MaterialTheme.typography.titleSmall
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (profile in AndroidOemProfile.entries) {
                        FilterChip(
                            selected = selectedProfile == profile,
                            onClick = { selectedProfile = profile },
                            label = { Text(profile.shortLabel) }
                        )
                    }
                }
                Text(
                    text = "【${selectedProfile.title}】",
                    style = MaterialTheme.typography.labelMedium
                )
                Text(
                    text = "受限设置解锁：${selectedProfile.restrictedSettingsGuide}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "后台运行建议：${selectedProfile.keepAliveGuide}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "无银行短信也能自动记：在银行 App 开启免费「动账消息推送」，或在微信关注银行官方公众号并开启「微信通知显示消息详情」；电脑网页刷卡若未收到推送，可随时点右下角「+ 记一笔」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                OutlinedButton(
                    onClick = {
                        PermissionHealthChecker.launchSafely(
                            context,
                            PermissionHealthChecker.appDetailsIntent(context)
                        )
                    }
                ) {
                    Text("打开本应用详情（开启权限 / 允许后台运行）")
                }
            }
        }

        // Auto-capture master toggle + interaction mode selector
        Card(modifier = Modifier.fillMaxWidth()) {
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
                        Text("自动记账总开关", style = MaterialTheme.typography.titleSmall)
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

                Text("入账交互模式", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = prefs.interactionMode == InteractionMode.SILENT_AUTO_BOOK,
                        onClick = {
                            scope.launch { preferencesStore.setInteractionMode(InteractionMode.SILENT_AUTO_BOOK) }
                        },
                        label = { Text("静默入账+通知（默认）") }
                    )
                    FilterChip(
                        selected = prefs.interactionMode == InteractionMode.FLOATING_CONFIRM_POPUP,
                        onClick = {
                            scope.launch { preferencesStore.setInteractionMode(InteractionMode.FLOATING_CONFIRM_POPUP) }
                        },
                        label = { Text("悬浮确认窗(${prefs.floatingCountdownSeconds}s)") }
                    )
                }
            }
        }

        // Live 5-item Permission Health Checklist
        PermissionItemCard(
            title = "1. 通知使用权（必选核心）",
            description = "捕获微信/支付宝/云闪付/银行 App/微信银行公众号/购物平台/各品牌短信与外币扣款通知（零短信权限）。",
            granted = health.notificationListenerGranted,
            connectedWarning = health.notificationListenerGranted && !health.notificationListenerConnected,
            actionLabel = "前往开启",
            onAction = {
                PermissionHealthChecker.launchSafely(
                    context,
                    PermissionHealthChecker.notificationListenerSettingsIntent()
                )
            }
        )

        PermissionItemCard(
            title = "2. 无障碍服务（推荐，可单独开关）",
            description = if (detectedProfile == AndroidOemProfile.COLOROS) {
                "默认仅开启微信/支付宝/云闪付完成页监听（不含银行 App，避免触发风控）。购物/外卖平台默认只走通知监听，如需无障碍补漏可在下方按 App 单独开启。ColorOS 退出后若自动关闭，请先开启「耗电管理 → 允许完全后台行为」。"
            } else {
                "默认仅开启微信/支付宝/云闪付完成页监听（不含银行 App，避免触发风控），严格跳过密码框。购物/外卖平台如需无障碍补漏可在下方按 App 开启。"
            },
            granted = health.accessibilityServiceEnabled,
            connectedWarning = health.accessibilityServiceEnabled && !health.accessibilityServiceConnected,
            actionLabel = "前往开启",
            onAction = {
                PermissionHealthChecker.launchSafely(
                    context,
                    PermissionHealthChecker.accessibilitySettingsIntent()
                )
            }
        )

        OptionalEcommerceAccessibilityCard(
            enabledPackages = prefs.enabledOptionalAccessibilityPackages,
            onToggleGroup = { packages, checked ->
                scope.launch {
                    preferencesStore.setOptionalAccessibilityPackagesEnabled(packages, checked)
                }
            }
        )

        PermissionItemCard(
            title = "3. 通知发送权限（Android 13+）",
            description = "用于发送「已自动记账」快捷提示（支持一键修改分类或撤回）。",
            granted = health.postNotificationsGranted,
            actionLabel = "授予权限",
            onAction = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    postNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    health = PermissionHealthChecker.inspect(context)
                }
            }
        )

        PermissionItemCard(
            title = "4. 悬浮窗权限（仅悬浮确认窗模式需要）",
            description = "未开启时将自动优雅降级为静默入账通知，不会丢账。",
            granted = health.overlayPermissionGranted,
            actionLabel = "前往授权",
            onAction = {
                PermissionHealthChecker.launchSafely(
                    context,
                    PermissionHealthChecker.overlaySettingsIntent(context)
                )
            }
        )

        PermissionItemCard(
            title = "5. 忽略电池优化（防止后台被关闭）",
            description = "防止息屏后系统回收监听服务；建议按上方对应品牌指引同时开启自启动并锁定后台。",
            granted = health.batteryOptimizationIgnored,
            actionLabel = "加入白名单",
            onAction = {
                PermissionHealthChecker.launchSafely(
                    context,
                    PermissionHealthChecker.ignoreBatteryOptimizationIntent(context)
                )
            }
        )

        // Honest self-check card: Android does not let apps query another app's notification switch.
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "支付工具通知自查（Android 系统限制无法代查）",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = "安卓系统不允许第三方 App 查看其他软件的通知开关。为减少漏记，建议手动确认以下提醒已开启：",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "• 微信：打开「微信支付」公众号通知，且系统允许微信显示通知详情（微信 8.0.81+ 已限制无障碍节点读取，主要依赖通知通道）。\n" +
                        "• 银行卡/信用卡：在银行 App 开启免费「动账推送」（可设为静默通知防打扰），或在微信关注银行官方公众号提醒。\n" +
                        "• 购物/外卖平台：默认仅走通知栏监听（静默通知可用），最干净防误记；如需无障碍补漏请在上方按 App 手动勾选。",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        val diagLogger = remember(context) {
            (context.applicationContext as? HajimiLedgerApp)?.container?.diagnosticLogger
        }
        if (diagLogger != null) {
            DiagnosticLogExportCard(
                diagnosticLogger = diagLogger,
                onShowMessage = { msg ->
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                }
            )
        }
    }
}

@Composable
private fun OptionalEcommerceAccessibilityCard(
    enabledPackages: Set<String>,
    onToggleGroup: (Set<String>, Boolean) -> Unit
) {
    val groups = remember {
        listOf(
            "拼多多" to setOf(SupportedPackages.PDD),
            "淘宝 / 天猫 / 闲鱼" to SupportedPackages.TAOBAO_PACKAGES,
            "京东" to setOf(SupportedPackages.JD),
            "美团 / 美团外卖" to SupportedPackages.MEITUAN_PACKAGES,
            "饿了么" to setOf(SupportedPackages.ELEME),
            "大众点评" to setOf(SupportedPackages.DIANPING),
            "抖音 / 极速版" to SupportedPackages.DOUYIN_PACKAGES,
            "得物" to setOf(SupportedPackages.DEWU),
            "小红书" to setOf(SupportedPackages.XIAOHONGSHU),
            "唯品会" to setOf(SupportedPackages.VIPSHOP)
        )
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "购物 / 外卖无障碍补漏（默认关闭）",
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = "微信、支付宝、云闪付已默认开启无障碍监听。若你常用拼多多「多多支付 / 先用后付」、美团月付、抖音月付等 App 自带支付（不走微信支付宝），请在这里手动勾选对应软件；这些开关默认关闭是为防聊天/促销页误记，切换立即生效。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((label, pkgs) in groups) {
                    val checked = pkgs.all { it in enabledPackages }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = checked,
                            onCheckedChange = { onToggleGroup(pkgs, it) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionItemCard(
    title: String,
    description: String,
    granted: Boolean,
    connectedWarning: Boolean = false,
    actionLabel: String,
    onAction: () -> Unit
) {
    val statusText = when {
        connectedWarning -> "状态：系统显示已开启，但服务未连接（覆盖安装后请关开一次）"
        granted -> "状态：已就绪"
        else -> "状态：未开启"
    }
    val statusColor = when {
        connectedWarning -> MaterialTheme.colorScheme.error
        granted -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.error
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = statusColor
                )
            }
            if (granted) {
                OutlinedButton(onClick = onAction) { Text(if (connectedWarning) "去重开" else "检查") }
            } else {
                Button(onClick = onAction) { Text(actionLabel) }
            }
        }
    }
}
