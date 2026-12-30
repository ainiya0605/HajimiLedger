package com.hajimiledger.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hajimiledger.app.capture.CaptureOrchestrator
import com.hajimiledger.app.capture.CaptureProcessResult
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.db.CaptureLogEntity
import com.hajimiledger.app.interaction.BookingNotificationManager
import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.CaptureStatus
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.CaptureParserEngine
import com.hajimiledger.core.parser.ParseOutcome
import com.hajimiledger.core.parser.RawCaptureEvent
import com.hajimiledger.core.parser.SupportedPackages
import kotlinx.coroutines.launch

/**
 * Local Capture Logs & On-Device Rule Testbench (SPEC.md §5.2 & §7 Phase 4).
 * Lets the user inspect sanitized capture audit records, resolve PENDING_USER_INPUT drafts
 * (e.g. missing foreign-currency exchange rates), quick-edit booked transactions, and paste
 * any notification text to verify parsing or run an end-to-end simulated capture offline.
 */
@Composable
fun CaptureLogTestbenchScreen(
    repository: LedgerRepository,
    parserEngine: CaptureParserEngine,
    orchestrator: CaptureOrchestrator,
    notificationManager: BookingNotificationManager,
    onEditTransaction: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val logs by repository.observeCaptureLogs().collectAsState(initial = emptyList())
    val recentTransactions by repository.observeRecentActiveTransactions(limit = 10).collectAsState(initial = emptyList())

    var selectedPkg by remember { mutableStateOf(SupportedPackages.WECHAT) }
    var sampleTitle by remember { mutableStateOf("微信支付") }
    var sampleText by remember { mutableStateOf("") }
    var testResult by remember { mutableStateOf<String?>(null) }
    var pendingLogToResolve by remember { mutableStateOf<CaptureLogEntity?>(null) }

    val channelPresets = remember {
        listOf(
            "微信" to SupportedPackages.WECHAT,
            "支付宝" to SupportedPackages.ALIPAY,
            "短信" to "com.oplus.mms",
            "招行" to "cmb.pb",
            "美团" to "com.sankuai.meituan"
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("识别规则自测", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "粘贴任意支付通知或银行短信文本，在本地验证能否正确识别（不会联网）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((label, pkg) in channelPresets) {
                            FilterChip(
                                selected = selectedPkg == pkg,
                                onClick = {
                                    selectedPkg = pkg
                                    sampleTitle = label
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = sampleTitle,
                        onValueChange = { sampleTitle = it },
                        label = { Text("通知标题") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = sampleText,
                        onValueChange = { sampleText = it },
                        label = { Text("通知正文") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val event = RawCaptureEvent(
                                    channel = CaptureChannel.NOTIFICATION,
                                    packageName = selectedPkg,
                                    title = sampleTitle,
                                    text = sampleText,
                                    occurredAtEpochMs = System.currentTimeMillis(),
                                    sourceInstanceKey = "testbench:${System.currentTimeMillis()}"
                                )
                                testResult = when (val outcome = parserEngine.parse(event)) {
                                    is ParseOutcome.Matched -> {
                                        val c = outcome.candidate
                                        val amt = c.originalCurrency.formatMinor(c.originalAmountMinor)
                                        "解析命中 [${c.matchedRuleId}]\n类型=${c.type} 金额=$amt (${c.originalCurrency.code}) 商户=${c.merchantNormalized} 账户线索=${c.accountHint ?: "无"}"
                                    }
                                    is ParseOutcome.IgnoredByFilter -> "负向过滤拦截：${outcome.reason}"
                                    is ParseOutcome.Unmatched -> "未命中规则：${outcome.reason}"
                                }
                            },
                            enabled = sampleText.isNotBlank()
                        ) {
                            Text("仅测试解析")
                        }
                        OutlinedButton(
                            onClick = {
                                val now = System.currentTimeMillis()
                                val event = RawCaptureEvent(
                                    channel = CaptureChannel.NOTIFICATION,
                                    packageName = selectedPkg,
                                    title = sampleTitle,
                                    text = sampleText,
                                    occurredAtEpochMs = now,
                                    sourceInstanceKey = "sim:$now"
                                )
                                scope.launch {
                                    val res = orchestrator.process(event)
                                    testResult = when (res) {
                                        is CaptureProcessResult.Committed -> "已执行采集链路：${res.commitResult}"
                                        is CaptureProcessResult.ShownInFloatingPopup -> "已弹出悬浮确认窗：${res.draft.candidate.merchantNormalized}"
                                        is CaptureProcessResult.IgnoredByFilter -> "已过滤：${res.reason}"
                                        is CaptureProcessResult.Unmatched -> "未命中规则：${res.reason}"
                                        CaptureProcessResult.Debounced -> "L1 防抖跳过"
                                        CaptureProcessResult.Disabled -> "自动记账总开关已关闭"
                                    }
                                }
                            },
                            enabled = sampleText.isNotBlank()
                        ) {
                            Text("模拟完整入账")
                        }
                    }
                    testResult?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        if (recentTransactions.isNotEmpty()) {
            item {
                Text("最近入账记录（最新 ${recentTransactions.size} 笔）", style = MaterialTheme.typography.titleMedium)
            }
            items(recentTransactions, key = { "tx_${it.id}" }) { tx ->
                val origCurr = CurrencySpec.of(tx.originalCurrency)
                val txType = TransactionType.valueOf(tx.type)
                val sign = when (txType) {
                    TransactionType.EXPENSE -> "-"
                    TransactionType.INCOME, TransactionType.REFUND -> "+"
                    TransactionType.TRANSFER -> ""
                }
                val amountText = if (origCurr == CurrencySpec.CNY) {
                    "$sign${origCurr.formatMinor(tx.originalAmountMinor)}"
                } else {
                    "$sign${origCurr.formatMinor(tx.originalAmountMinor)} (≈${CurrencySpec.CNY.formatMinor(tx.bookedAmountMinor)})"
                }
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "${tx.merchantNormalized.ifBlank { tx.type }}  $amountText",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "来源=${tx.sourceType} · 状态=${tx.reviewState}" +
                                    if (tx.note.isNotBlank()) " · 备注=${tx.note}" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(onClick = { onEditTransaction(tx.id) }) {
                            Text("修改")
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("最近识别记录（${logs.size}/300）", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(
                    onClick = { scope.launch { repository.clearCaptureLogs() } },
                    enabled = logs.isNotEmpty()
                ) {
                    Text("清空日志")
                }
            }
        }

        if (logs.isEmpty()) {
            item {
                Text(
                    text = "暂无识别记录。开启通知/无障碍权限或在上方自测区模拟入账后，脱敏记录将显示在此处。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(logs, key = { it.id }) { log ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "[${log.status}] ${log.channel} · ${log.packageName}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (log.status == CaptureStatus.PENDING_USER_INPUT.name) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            }
                        )
                        if (log.title.isNotBlank()) {
                            Text(log.title, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (log.content.isNotBlank()) {
                            Text(
                                text = log.content,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "规则=${log.matchedRuleId ?: "-"} · 原因=${log.reason}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (log.status == CaptureStatus.PENDING_USER_INPUT.name) {
                            Button(onClick = { pendingLogToResolve = log }) {
                                Text("补齐汇率/金额并入账")
                            }
                        } else if (log.transactionId != null &&
                            log.status != CaptureStatus.IGNORED_DELETED_TRADE.name
                        ) {
                            OutlinedButton(onClick = { onEditTransaction(log.transactionId) }) {
                                Text("修改账单 #${log.transactionId}")
                            }
                        }
                    }
                }
            }
        }
    }

    pendingLogToResolve?.let { targetLog ->
        PendingCaptureResolutionDialog(
            log = targetLog,
            repository = repository,
            parserEngine = parserEngine,
            notificationManager = notificationManager,
            onDismiss = { pendingLogToResolve = null },
            onResolved = { txId ->
                testResult = "待补录记录 #${targetLog.id} 已正式入账为账单 #$txId"
            }
        )
    }
}
