package com.hajimiledger.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hajimiledger.app.R
import com.hajimiledger.app.data.LedgerAnalytics
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.db.MonthlySummaryRow
import com.hajimiledger.app.data.db.TransactionEntity
import com.hajimiledger.app.ui.theme.LocalHajimiColors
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
    TRANSFER("转账"),
    FOREIGN("外币")
}

@Composable
fun LedgerHomeScreen(
    repository: LedgerRepository,
    selectedMonth: YearMonth,
    onChangeMonth: (YearMonth) -> Unit,
    onEditTransaction: (Long) -> Unit,
    onOpenManualEntry: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val hajimiColors = LocalHajimiColors.current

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

    val cardContainerAlpha = if (hajimiColors.hasCustomBackground) 0.90f else 1f
    val cardColors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = cardContainerAlpha)
    )

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Brand & Privacy Header + Month Switcher
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.bootstrap_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
                    ) {
                        Text(
                            text = stringResource(R.string.bootstrap_privacy_title),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { onChangeMonth(selectedMonth.minusMonths(1)) }) {
                        Text("‹ 上月")
                    }
                    Text(
                        text = "${selectedMonth.year}年${selectedMonth.monthValue}月",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(onClick = { onChangeMonth(selectedMonth.plusMonths(1)) }) {
                        Text("下月 ›")
                    }
                }
            }
        }

        // Monthly Summary Hero Card
        item {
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
                        Text(
                            text = "本月净支出（支出 − 退款）",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "CNY 本位币",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        text = CurrencySpec.CNY.formatMinor(summary.netExpenseMinor),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = hajimiColors.expenseText
                    )
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        SummaryStatColumn(
                            label = "总支出",
                            value = CurrencySpec.CNY.formatMinor(summary.totalExpenseMinor)
                        )
                        SummaryStatColumn(
                            label = "本月收入",
                            value = CurrencySpec.CNY.formatMinor(summary.totalIncomeMinor),
                            valueColor = hajimiColors.incomeText
                        )
                        SummaryStatColumn(
                            label = "已抵扣退款",
                            value = CurrencySpec.CNY.formatMinor(summary.totalRefundMinor),
                            valueColor = hajimiColors.incomeText
                        )
                    }
                }
            }
        }

        // Pending NEEDS_REVIEW resolution cards (SPEC.md §4.4.3)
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
                        Text(
                            text = "待核对账单（${needsReview.size} 笔）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = hajimiColors.onWarningContainer
                        )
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
                                    style = MaterialTheme.typography.bodySmall,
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
                                        }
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
                                            }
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
                                            }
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
                                        }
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

        // Quick filter bar
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (filter in LedgerFilter.entries) {
                    FilterChip(
                        selected = activeFilter == filter,
                        onClick = { activeFilter = filter },
                        label = { Text(filter.label) }
                    )
                }
            }
        }

        // Empty state or day-grouped transactions
        if (groupedByDay.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "本月暂无符合条件的账单",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "开启通知/无障碍权限后付款即可自动记账；电脑网页刷卡或现金消费可随时点击「+ 记一笔」。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(onClick = onOpenManualEntry) {
                            Text("现在手动记一笔")
                        }
                    }
                }
            }
        } else {
            for ((date, dayList) in groupedByDay) {
                val dayNetExpense = LedgerAnalytics.computeDayNetExpenseMinor(dayList)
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
                        Text(
                            text = "日净支出 ${CurrencySpec.CNY.formatMinor(dayNetExpense)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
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

        // Bottom spacer so FAB doesn't obscure the last item
        item {
            androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(96.dp))
        }
    }

    mergePickerSource?.let { sourceTx ->
        AlertDialog(
            onDismissRequest = { mergePickerSource = null },
            title = { Text("选择要合并到的原账单") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "将待核对账单 #${sourceTx.id} 合并补全至以下任一近时活跃账单（合并后本条将自动软删除）：",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    for (cand in mergePickerCandidates) {
                        val candCurr = CurrencySpec.of(cand.originalCurrency)
                        val candAccName = accountsById[cand.accountId]?.name ?: "账户#${cand.accountId}"
                        OutlinedButton(
                            modifier = Modifier.fillMaxWidth(),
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

@Composable
private fun SummaryStatColumn(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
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
    val sign = when (txType) {
        TransactionType.EXPENSE -> "-"
        TransactionType.INCOME, TransactionType.REFUND -> "+"
        TransactionType.TRANSFER -> ""
    }
    val amountColor = when (txType) {
        TransactionType.EXPENSE -> hajimiColors.expenseText
        TransactionType.INCOME, TransactionType.REFUND -> hajimiColors.incomeText
        TransactionType.TRANSFER -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val title = when (txType) {
        TransactionType.TRANSFER -> "$accountName → ${targetAccountName ?: "转入账户"}"
        else -> tx.merchantNormalized.ifBlank { tx.merchantRaw.ifBlank { categoryName ?: tx.type } }
    }
    val sourceLabel = when (tx.sourceType) {
        SourceType.MANUAL.name -> "手动"
        SourceType.MERGED.name -> "双通道补全"
        SourceType.NOTIFICATION.name -> "通知自动"
        SourceType.ACCESSIBILITY.name -> "无障碍自动"
        else -> tx.sourceType
    }
    val badgeChar = when (txType) {
        TransactionType.TRANSFER -> "转"
        TransactionType.REFUND -> "退"
        else -> (categoryName ?: tx.type).take(1)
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
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(
                    text = badgeChar,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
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
                val subtitle = buildString {
                    if (txType != TransactionType.TRANSFER && categoryName != null) {
                        append(categoryName)
                        append(" · ")
                    }
                    append(accountName)
                    append(" · ")
                    append(sourceLabel)
                    if (tx.reviewState == ReviewState.NEEDS_REVIEW.name) {
                        append(" · 待核对")
                    }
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
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = amountColor
                )
                if (origCurr != CurrencySpec.CNY) {
                    Text(
                        text = "≈${CurrencySpec.CNY.formatMinor(tx.bookedAmountMinor)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
