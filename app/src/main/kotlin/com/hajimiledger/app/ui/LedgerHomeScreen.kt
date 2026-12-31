package com.hajimiledger.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hajimiledger.app.capture.PermissionHealthChecker
import com.hajimiledger.app.data.LedgerAnalytics
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.PendingManualPrompt
import com.hajimiledger.app.data.SourceChannelDisplay
import com.hajimiledger.app.data.db.MonthlySummaryRow
import com.hajimiledger.app.data.db.TransactionEntity
import com.hajimiledger.app.ui.theme.HajimiIcons
import com.hajimiledger.app.ui.theme.LocalHajimiColors
import com.hajimiledger.app.ui.theme.tabularNums
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.ReviewReason
import com.hajimiledger.core.model.ReviewState
import com.hajimiledger.core.model.SourceType
import com.hajimiledger.core.model.TransactionType
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

private enum class LedgerFilter(val label: String) {
    ALL("全部"),
    EXPENSE("支出"),
    INCOME("收入"),
    REFUND("退款"),
    TRANSFER("互转"),
    FOREIGN("外币")
}

@Composable
fun LedgerHomeScreen(
    repository: LedgerRepository,
    selectedMonth: YearMonth,
    onChangeMonth: (YearMonth) -> Unit,
    onEditTransaction: (Long) -> Unit,
    onOpenManualEntry: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenPrivacySettings: () -> Unit,
    showScreenshotHint: Boolean,
    onDismissScreenshotHint: () -> Unit,
    onShowMessage: (String) -> Unit,
    pendingManualPrompts: List<PendingManualPrompt> = emptyList(),
    onRecordPendingPrompt: (PendingManualPrompt) -> Unit = {},
    onDismissPendingPrompt: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val hajimiColors = LocalHajimiColors.current

    var isAutoCaptureReady by remember {
        mutableStateOf(PermissionHealthChecker.inspect(context).notificationListenerGranted)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isAutoCaptureReady = PermissionHealthChecker.inspect(context).notificationListenerGranted
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        repository.ensureSeeded()
    }

    val (startMs, endMs) = remember(selectedMonth) {
        LedgerAnalytics.monthBoundsEpochMs(selectedMonth)
    }
    val transactions by repository.observeTransactionsInRange(startMs, endMs)
        .collectAsState(initial = emptyList())
    val summary by repository.observeMonthlySummary(startMs, endMs)
        .collectAsState(initial = MonthlySummaryRow(0L, 0L, 0L))
    val needsReview by repository.observeNeedsReviewTransactions()
        .collectAsState(initial = emptyList())
    val accounts by repository.observeActiveAccountBalances()
        .collectAsState(initial = emptyList())
    val categories by repository.observeAllCategories()
        .collectAsState(initial = emptyList())

    val accountsById = remember(accounts) { accounts.associateBy { it.id } }
    val categoriesById = remember(categories) { categories.associateBy { it.id } }

    var activeFilter by remember { mutableStateOf(LedgerFilter.ALL) }
    var showPrivacyInfo by remember { mutableStateOf(false) }
    var showNetExpenseInfo by remember { mutableStateOf(false) }
    var pendingClearReviewIds by remember { mutableStateOf<List<Long>?>(null) }
    var mergePickerSource by remember { mutableStateOf<TransactionEntity?>(null) }
    var mergePickerCandidates by remember { mutableStateOf<List<TransactionEntity>>(emptyList()) }

    val filteredTxs = remember(transactions, activeFilter) {
        when (activeFilter) {
            LedgerFilter.ALL -> transactions
            LedgerFilter.EXPENSE -> transactions.filter { it.type == TransactionType.EXPENSE.name }
            LedgerFilter.INCOME -> transactions.filter { it.type == TransactionType.INCOME.name }
            LedgerFilter.REFUND -> transactions.filter { it.type == TransactionType.REFUND.name }
            LedgerFilter.TRANSFER -> transactions.filter { it.type == TransactionType.TRANSFER.name }
            LedgerFilter.FOREIGN -> transactions.filter { it.originalCurrency != CurrencySpec.CNY.code }
        }
    }
    val groupedByDay = remember(filteredTxs) {
        LedgerAnalytics.groupByLocalDate(filteredTxs)
    }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("MM月dd日") }

    val cardColors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface
    )

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Unified page header ("明细") + subtle brand label + clickable privacy badge
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "明细",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "基米记米",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { showPrivacyInfo = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = HajimiIcons.Shield,
                                contentDescription = "零网络权限说明",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "零网络权限",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }

                MonthSwitcherRow(
                    selectedMonth = selectedMonth,
                    onChangeMonth = onChangeMonth
                )
            }
        }

        // Monthly Summary Hero Card (intuitive Balance = Income - (Expense - Refund))
        item {
            val balanceMinor = summary.totalIncomeMinor - summary.netExpenseMinor
            val heroColor = when {
                balanceMinor == 0L -> hajimiColors.neutralAmountText
                balanceMinor > 0L -> hajimiColors.incomeText
                else -> hajimiColors.expenseText
            }
            val heroText = when {
                balanceMinor < 0L -> "-${CurrencySpec.CNY.formatMinor(-balanceMinor)}"
                else -> CurrencySpec.CNY.formatMinor(balanceMinor)
            }
            Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "本月结余",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            IconButton(
                                onClick = { showNetExpenseInfo = true },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = HajimiIcons.Info,
                                    contentDescription = "本月结余说明",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Text(
                            text = "人民币",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = heroText,
                        style = MaterialTheme.typography.headlineMedium.tabularNums(),
                        fontWeight = FontWeight.Bold,
                        color = heroColor
                    )
                    val foreignBalances = remember(transactions) {
                        LedgerAnalytics.computeForeignBalanceByCurrency(transactions)
                    }
                    if (foreignBalances.isNotEmpty()) {
                        val foreignText = foreignBalances.joinToString(" · ") { (curr, net) ->
                            LedgerAnalytics.formatSignedMinor(curr, net, showPlusForPositive = true)
                        }
                        Text(
                            text = "另有外币：$foreignText",
                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        SummaryStatColumn(
                            label = "支出",
                            value = CurrencySpec.CNY.formatMinor(summary.totalExpenseMinor),
                            valueColor = if (summary.totalExpenseMinor == 0L) {
                                hajimiColors.neutralAmountText
                            } else {
                                hajimiColors.expenseText
                            }
                        )
                        SummaryStatColumn(
                            label = "收入",
                            value = CurrencySpec.CNY.formatMinor(summary.totalIncomeMinor),
                            valueColor = if (summary.totalIncomeMinor == 0L) {
                                hajimiColors.neutralAmountText
                            } else {
                                hajimiColors.incomeText
                            }
                        )
                        SummaryStatColumn(
                            label = "退款",
                            value = CurrencySpec.CNY.formatMinor(summary.totalRefundMinor),
                            valueColor = if (summary.totalRefundMinor == 0L) {
                                hajimiColors.neutralAmountText
                            } else {
                                hajimiColors.incomeText
                            }
                        )
                    }
                }
            }
        }

        // Pending manual-entry reminders (WeChat red-packet/transfer & Alipay incoming transfer without amount)
        if (pendingManualPrompts.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.94f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "待补记（${pendingManualPrompts.size} 笔）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        for (prompt in pendingManualPrompts.take(3)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = prompt.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = prompt.detail,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    TextButton(
                                        onClick = { onDismissPendingPrompt(prompt.id) },
                                        modifier = Modifier.heightIn(min = 36.dp)
                                    ) {
                                        Text("忽略")
                                    }
                                    TextButton(
                                        onClick = { onRecordPendingPrompt(prompt) },
                                        modifier = Modifier.heightIn(min = 36.dp)
                                    ) {
                                        Text("去记")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Pending NEEDS_REVIEW resolution cards
        if (needsReview.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = hajimiColors.warningContainer.copy(alpha = 0.94f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "待核对账单（${needsReview.size} 笔）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = hajimiColors.onWarningContainer
                            )
                            if (needsReview.size > 1) {
                                TextButton(
                                    onClick = { pendingClearReviewIds = needsReview.map { it.id } },
                                    modifier = Modifier.heightIn(min = 36.dp)
                                ) {
                                    Text(
                                        text = "清空全部",
                                        color = hajimiColors.onWarningContainer
                                    )
                                }
                            }
                        }
                        for (itemTx in needsReview.take(3)) {
                            val origCurr = CurrencySpec.of(itemTx.originalCurrency)
                            val reasonText = when (itemTx.reviewReason) {
                                ReviewReason.POSSIBLE_DUPLICATE.name -> "疑似 60s 内同额重复"
                                ReviewReason.AMBIGUOUS_MERGE_CANDIDATE.name -> "多笔近时同额歧义"
                                ReviewReason.CROSS_CURRENCY_ACCOUNT_ESTIMATED.name -> "跨币种账户估算扣款"
                                else -> "请人工确认"
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "${itemTx.merchantNormalized.ifBlank { itemTx.type }} · ${origCurr.formatMinor(itemTx.originalAmountMinor)}（$reasonText）",
                                    style = MaterialTheme.typography.bodySmall.tabularNums(),
                                    color = hajimiColors.onWarningContainer
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(
                                        onClick = {
                                            scope.launch {
                                                runCatching { repository.keepReviewTransactionSeparate(itemTx.id) }
                                                    .onSuccess { onShowMessage("已确认保留账单 #${itemTx.id}") }
                                                    .onFailure { onShowMessage(it.message ?: "操作失败") }
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 44.dp)
                                    ) {
                                        Text("确认保留")
                                    }
                                    val candidateTargetId = itemTx.duplicateCandidateOfId
                                    if (candidateTargetId != null) {
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    runCatching {
                                                        repository.mergeReviewTransactionInto(itemTx.id, candidateTargetId)
                                                    }.onSuccess {
                                                        onShowMessage("已合并到原账单 #$candidateTargetId")
                                                    }.onFailure {
                                                        onShowMessage(it.message ?: "合并失败")
                                                    }
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 44.dp)
                                        ) {
                                            Text("合并原单")
                                        }
                                    } else if (itemTx.reviewReason == ReviewReason.AMBIGUOUS_MERGE_CANDIDATE.name &&
                                        itemTx.type != TransactionType.TRANSFER.name
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    val candidates = repository.findMergeCandidatesForReview(itemTx.id)
                                                    if (candidates.isEmpty()) {
                                                        onShowMessage("窗口内暂无可合并的活跃候选账单")
                                                    } else {
                                                        mergePickerCandidates = candidates
                                                        mergePickerSource = itemTx
                                                    }
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 44.dp)
                                        ) {
                                            Text("选择合并目标")
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                runCatching { repository.discardReviewTransaction(itemTx.id) }
                                                    .onSuccess { onShowMessage("已删除重复账单 #${itemTx.id}") }
                                                    .onFailure { onShowMessage(it.message ?: "删除失败") }
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 44.dp)
                                    ) {
                                        Text("删除")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // High-contrast filter bar (solid primary active state)
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (filter in LedgerFilter.entries) {
                    val selected = activeFilter == filter
                    FilterChip(
                        selected = selected,
                        onClick = { activeFilter = filter },
                        label = {
                            Text(
                                text = filter.label,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            containerColor = MaterialTheme.colorScheme.surface,
                            labelColor = MaterialTheme.colorScheme.onSurface
                        ),
                        border = if (selected) {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                        } else {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }

        // Smart empty state or day-grouped transactions
        if (groupedByDay.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isAutoCaptureReady) HajimiIcons.Sparkle else HajimiIcons.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Text(
                            text = if (activeFilter == LedgerFilter.ALL) {
                                "本月还没有账单记录"
                            } else {
                                "本月暂无符合筛选的账单"
                            },
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = if (isAutoCaptureReady) {
                                "自动记账已就绪，付款后会自动入账；现金或网页刷卡可点下方按钮手动补记。"
                            } else {
                                "开启通知使用权后，付款即可自动识别入账；所有数据仅留在手机本地。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (isAutoCaptureReady) {
                            OutlinedButton(
                                onClick = onOpenManualEntry,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("手动记一笔")
                            }
                        } else {
                            Button(
                                onClick = onOpenPermissions,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("去开启自动记账")
                            }
                        }
                    }
                }
            }
        } else {
            for ((date, dayList) in groupedByDay) {
                val dayExpense = dayList.filter { it.type == TransactionType.EXPENSE.name && it.originalCurrency == CurrencySpec.CNY.code }
                    .fold(0L) { acc, tx -> acc + tx.originalAmountMinor }
                val dayRefund = dayList.filter { it.type == TransactionType.REFUND.name && it.originalCurrency == CurrencySpec.CNY.code }
                    .fold(0L) { acc, tx -> acc + tx.originalAmountMinor }
                val dayIncome = dayList.filter { it.type == TransactionType.INCOME.name && it.originalCurrency == CurrencySpec.CNY.code }
                    .fold(0L) { acc, tx -> acc + tx.originalAmountMinor }
                val dayForeignBalances = LedgerAnalytics.computeForeignBalanceByCurrency(dayList)
                val daySummaryText = buildList {
                    if (dayIncome > 0L) add("收 ${CurrencySpec.CNY.formatMinor(dayIncome)}")
                    if (dayExpense > 0L) add("支 ${CurrencySpec.CNY.formatMinor(dayExpense)}")
                    if (dayRefund > 0L) add("退 ${CurrencySpec.CNY.formatMinor(dayRefund)}")
                    for ((curr, net) in dayForeignBalances) {
                        add(LedgerAnalytics.formatSignedMinor(curr, net, showPlusForPositive = true))
                    }
                }.joinToString(" · ")
                item(key = "day_header_$date") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, start = 4.dp, end = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = dateFormatter.format(date),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (daySummaryText.isNotEmpty()) {
                            Text(
                                text = daySummaryText,
                                style = MaterialTheme.typography.labelMedium.tabularNums(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                items(dayList, key = { it.id }) { tx ->
                    TransactionRowCard(
                        tx = tx,
                        accountName = accountsById[tx.accountId]?.name ?: "账户#${tx.accountId}",
                        targetAccountName = tx.targetAccountId?.let { accountsById[it]?.name },
                        categoryName = tx.categoryId?.let { categoriesById[it]?.name },
                        cardColors = cardColors,
                        onClick = { onEditTransaction(tx.id) }
                    )
                }
            }
        }

        // One-time discoverable hint for default-off screenshot protection
        if (showScreenshotHint) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "已默认开启防截屏保护；如需截图，可前往「设置 → 隐私与解锁 → 允许截图」随时开启。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                onClick = {
                                    onDismissScreenshotHint()
                                    onOpenPrivacySettings()
                                },
                                modifier = Modifier.heightIn(min = 40.dp)
                            ) {
                                Text("去设置")
                            }
                            TextButton(
                                onClick = onDismissScreenshotHint,
                                modifier = Modifier.heightIn(min = 40.dp)
                            ) {
                                Text("知道了")
                            }
                        }
                    }
                }
            }
        }

        // Bottom clearance so Extended FAB never covers the last item
        item {
            Spacer(modifier = Modifier.height(96.dp))
        }
    }

    if (showPrivacyInfo) {
        AlertDialog(
            onDismissRequest = { showPrivacyInfo = false },
            icon = {
                Icon(
                    imageVector = HajimiIcons.Shield,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text("纯本地离线 · 零网络权限") },
            text = {
                Text(
                    text = "基米记米没有申请任何网络访问权限（不含 INTERNET），也没有短信读取或相册常驻权限。所有账本、设置与备份都只保存在你的手机本地，绝不会离开设备。\n\n默认开启防截屏保护，如需截图可前往「设置 → 隐私与解锁 → 允许截图」随时开启。",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(onClick = { showPrivacyInfo = false }) { Text("知道了") }
            }
        )
    }

    pendingClearReviewIds?.let { snapshotIds ->
        AlertDialog(
            onDismissRequest = { pendingClearReviewIds = null },
            title = { Text("清空全部待核对账单？") },
            text = {
                Text(
                    text = "将一次性删除所选的 ${snapshotIds.size} 笔待核对账单（常见于重复识别记录），不会影响已确认的正式账单。",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    enabled = snapshotIds.isNotEmpty(),
                    onClick = {
                        pendingClearReviewIds = null
                        scope.launch {
                            runCatching { repository.softDeleteTransactions(snapshotIds) }
                                .onSuccess { deleted -> onShowMessage("已清空 $deleted 笔待核对账单") }
                                .onFailure { onShowMessage(it.message ?: "清空失败") }
                        }
                    }
                ) {
                    Text("确认清空")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingClearReviewIds = null }) { Text("取消") }
            }
        )
    }

    if (showNetExpenseInfo) {
        AlertDialog(
            onDismissRequest = { showNetExpenseInfo = false },
            title = { Text("本月结余怎么算？") },
            text = {
                Text(
                    text = "本月结余 = 收入 − (支出 − 退款)。内部转账（例如给花呗或信用卡还款）不会重复计入支出或收入。",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(onClick = { showNetExpenseInfo = false }) { Text("知道了") }
            }
        )
    }

    mergePickerSource?.let { sourceTx ->
        AlertDialog(
            onDismissRequest = { mergePickerSource = null },
            title = { Text("选择要合并到的原账单") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "将待核对账单 #${sourceTx.id} 合并补全至以下任一近时活跃账单（合并后本条将自动移除）：",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    for (cand in mergePickerCandidates) {
                        val candCurr = CurrencySpec.of(cand.originalCurrency)
                        val candAccName = accountsById[cand.accountId]?.name ?: "账户#${cand.accountId}"
                        OutlinedButton(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            onClick = {
                                scope.launch {
                                    runCatching {
                                        repository.mergeReviewTransactionInto(sourceTx.id, cand.id)
                                    }.onSuccess {
                                        mergePickerSource = null
                                        onShowMessage("已将 #${sourceTx.id} 合并到账单 #${cand.id}")
                                    }.onFailure {
                                        mergePickerSource = null
                                        onShowMessage(it.message ?: "合并失败（候选可能已被修改或删除）")
                                    }
                                }
                            }
                        ) {
                            Text(
                                text = "#${cand.id} ${cand.merchantNormalized.ifBlank { cand.type }} · ${candCurr.formatMinor(cand.originalAmountMinor)} · $candAccName",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { mergePickerSource = null }) { Text("取消") }
            }
        )
    }
}

/**
 * Shared month switcher used on both Ledger and Stats screens:
 * - Disables "下月 ›" when viewing the current month (or later)
 * - Clicking "YYYY年M月" opens a clean Year/Month picker dialog
 */
@Composable
internal fun MonthSwitcherRow(
    selectedMonth: YearMonth,
    onChangeMonth: (YearMonth) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentMonth = remember { YearMonth.now() }
    val canGoNext = selectedMonth < currentMonth
    var showPicker by remember { mutableStateOf(false) }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(
            onClick = { onChangeMonth(selectedMonth.minusMonths(1)) },
            modifier = Modifier.heightIn(min = 48.dp)
        ) {
            Text("‹ 上月")
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable { showPicker = true }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = HajimiIcons.Calendar,
                contentDescription = "选择年月",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "${selectedMonth.year}年${selectedMonth.monthValue}月",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        }
        TextButton(
            onClick = { if (canGoNext) onChangeMonth(selectedMonth.plusMonths(1)) },
            enabled = canGoNext,
            modifier = Modifier.heightIn(min = 48.dp)
        ) {
            Text("下月 ›")
        }
    }

    if (showPicker) {
        YearMonthPickerDialog(
            initialMonth = selectedMonth,
            maxMonth = currentMonth,
            onDismiss = { showPicker = false },
            onSelect = { picked ->
                onChangeMonth(picked)
                showPicker = false
            }
        )
    }
}

@Composable
private fun YearMonthPickerDialog(
    initialMonth: YearMonth,
    maxMonth: YearMonth,
    onDismiss: () -> Unit,
    onSelect: (YearMonth) -> Unit
) {
    var pickerYear by remember { mutableIntStateOf(initialMonth.year) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { pickerYear -= 1 }) { Text("‹") }
                Text("${pickerYear}年", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                TextButton(
                    onClick = { if (pickerYear < maxMonth.year) pickerYear += 1 },
                    enabled = pickerYear < maxMonth.year
                ) { Text("›") }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (rowIdx in 0 until 3) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (colIdx in 1..4) {
                            val monthVal = rowIdx * 4 + colIdx
                            val ym = YearMonth.of(pickerYear, monthVal)
                            val enabled = ym <= maxMonth
                            val selected = ym == initialMonth
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = enabled) { onSelect(ym) },
                                shape = RoundedCornerShape(10.dp),
                                color = when {
                                    selected -> MaterialTheme.colorScheme.primary
                                    enabled -> MaterialTheme.colorScheme.surfaceVariant
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "${monthVal}月",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = when {
                                            selected -> MaterialTheme.colorScheme.onPrimary
                                            enabled -> MaterialTheme.colorScheme.onSurface
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelect(maxMonth) }) { Text("回到本月") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun SummaryStatColumn(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.tabularNums(),
            fontWeight = FontWeight.SemiBold,
            color = valueColor
        )
    }
}

@Composable
internal fun TransactionRowCard(
    tx: TransactionEntity,
    accountName: String,
    targetAccountName: String?,
    categoryName: String?,
    cardColors: androidx.compose.material3.CardColors,
    onClick: () -> Unit
) {
    val hajimiColors = LocalHajimiColors.current
    val txType = TransactionType.valueOf(tx.type)
    val origCurr = CurrencySpec.of(tx.originalCurrency)
    val sign = when {
        tx.originalAmountMinor == 0L -> ""
        txType == TransactionType.EXPENSE -> "-"
        txType == TransactionType.INCOME || txType == TransactionType.REFUND -> "+"
        else -> ""
    }
    val amountColor = when {
        tx.originalAmountMinor == 0L -> hajimiColors.neutralAmountText
        txType == TransactionType.EXPENSE -> hajimiColors.expenseText
        txType == TransactionType.INCOME || txType == TransactionType.REFUND -> hajimiColors.incomeText
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val title = when (txType) {
        TransactionType.TRANSFER -> "$accountName → ${targetAccountName ?: "转入账户"}"
        else -> tx.merchantNormalized.ifBlank { tx.merchantRaw.ifBlank { categoryName ?: tx.type } }
    }
    val badgeChar = when (txType) {
        TransactionType.TRANSFER -> "转"
        TransactionType.REFUND -> "退"
        else -> SourceChannelDisplay.glyph(tx.sourceChannel)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = cardColors
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = badgeChar,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = if (txType == TransactionType.TRANSFER) {
                    buildString {
                        append(accountName)
                        if (tx.reviewState == ReviewState.NEEDS_REVIEW.name) {
                            append(" · 待核对")
                        }
                    }
                } else {
                    SourceChannelDisplay.formatSubtitle(
                        sourceChannel = tx.sourceChannel,
                        accountName = accountName,
                        isNeedsReview = tx.reviewState == ReviewState.NEEDS_REVIEW.name
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (tx.note.isNotBlank()) {
                    Text(
                        text = tx.note,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "$sign${origCurr.formatMinor(tx.originalAmountMinor)}",
                    style = MaterialTheme.typography.bodyMedium.tabularNums(),
                    fontWeight = FontWeight.Bold,
                    color = amountColor
                )
            }
        }
    }
}
