package com.hajimiledger.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hajimiledger.app.data.CategoryBreakdownItem
import com.hajimiledger.app.data.DailySpendPoint
import com.hajimiledger.app.data.LedgerAnalytics
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.db.MonthlySummaryRow
import com.hajimiledger.app.ui.theme.HajimiIcons
import com.hajimiledger.app.ui.theme.LocalHajimiColors
import com.hajimiledger.app.ui.theme.tabularNums
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.TransactionType
import java.time.YearMonth

@Composable
fun StatsScreen(
    repository: LedgerRepository,
    selectedMonth: YearMonth,
    onChangeMonth: (YearMonth) -> Unit,
    onEditTransaction: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val hajimiColors = LocalHajimiColors.current
    val (startMs, endMs) = remember(selectedMonth) {
        LedgerAnalytics.monthBoundsEpochMs(selectedMonth)
    }

    val transactions by repository.observeTransactionsInRange(startMs, endMs)
        .collectAsState(initial = emptyList())
    val summary by repository.observeMonthlySummary(startMs, endMs)
        .collectAsState(initial = MonthlySummaryRow(0L, 0L, 0L))
    val categories by repository.observeAllCategories()
        .collectAsState(initial = emptyList())
    val accounts by repository.observeActiveAccountBalances()
        .collectAsState(initial = emptyList())

    val categoriesById = remember(categories) { categories.associateBy { it.id } }
    val accountsById = remember(accounts) { accounts.associateBy { it.id } }

    var forIncome by remember { mutableStateOf(false) }
    var selectedCategoryId by remember(selectedMonth, forIncome) { mutableStateOf<Long?>(null) }
    var filterUncategorized by remember(selectedMonth, forIncome) { mutableStateOf(false) }

    val breakdown = remember(transactions, categoriesById, forIncome) {
        LedgerAnalytics.computeCategoryBreakdown(transactions, categoriesById, forIncome = forIncome)
    }
    val dailyTrend = remember(selectedMonth, transactions) {
        LedgerAnalytics.computeDailyExpenseTrend(selectedMonth, transactions)
    }
    val hasDailySpend = remember(dailyTrend) { dailyTrend.any { it.netExpenseMinor > 0L } }
    val foreignSummary = remember(transactions) {
        LedgerAnalytics.computeForeignCurrencySummary(transactions)
    }

    val drillDownTransactions = remember(transactions, forIncome, selectedCategoryId, filterUncategorized) {
        if (selectedCategoryId == null && !filterUncategorized) {
            emptyList()
        } else {
            val targetType = if (forIncome) TransactionType.INCOME.name else TransactionType.EXPENSE.name
            transactions.filter { tx ->
                tx.type == targetType &&
                    if (filterUncategorized) tx.categoryId == null else tx.categoryId == selectedCategoryId
            }
        }
    }

    val cardContainerAlpha = hajimiColors.cardOpacity
    val cardColors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = cardContainerAlpha)
    )

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Unified page header ("统计") + separate month switcher row
        item {
            val headerContent: @Composable () -> Unit = {
                Column(
                    modifier = if (hajimiColors.hasCustomBackground) {
                        Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    } else {
                        Modifier
                    },
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "统计",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    MonthSwitcherRow(
                        selectedMonth = selectedMonth,
                        onChangeMonth = onChangeMonth
                    )
                }
            }
            if (hajimiColors.hasCustomBackground) {
                androidx.compose.material3.Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = cardContainerAlpha),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    headerContent()
                }
            } else {
                headerContent()
            }
        }

        // Expense / Income Toggle + Summary Strip
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(false to "支出分析", true to "收入分析").forEach { (isInc, label) ->
                            val selected = forIncome == isInc
                            FilterChip(
                                selected = selected,
                                onClick = { forIncome = isInc },
                                label = {
                                    Text(
                                        text = label,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("净支出", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                CurrencySpec.CNY.formatMinor(summary.netExpenseMinor),
                                style = MaterialTheme.typography.titleMedium.tabularNums(),
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    summary.netExpenseMinor == 0L -> hajimiColors.neutralAmountText
                                    summary.netExpenseMinor < 0L -> hajimiColors.incomeText
                                    else -> hajimiColors.expenseText
                                }
                            )
                        }
                        Column {
                            Text("总收入", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                CurrencySpec.CNY.formatMinor(summary.totalIncomeMinor),
                                style = MaterialTheme.typography.titleMedium.tabularNums(),
                                fontWeight = FontWeight.Bold,
                                color = if (summary.totalIncomeMinor == 0L) {
                                    hajimiColors.neutralAmountText
                                } else {
                                    hajimiColors.incomeText
                                }
                            )
                        }
                        Column {
                            Text("退款抵扣", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                CurrencySpec.CNY.formatMinor(summary.totalRefundMinor),
                                style = MaterialTheme.typography.titleMedium.tabularNums(),
                                fontWeight = FontWeight.SemiBold,
                                color = if (summary.totalRefundMinor == 0L) {
                                    hajimiColors.neutralAmountText
                                } else {
                                    hajimiColors.incomeText
                                }
                            )
                        }
                    }
                }
            }
        }

        // Category Donut Chart & Breakdown
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = if (forIncome) "收入分类占比" else "支出分类占比",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (breakdown.isEmpty()) {
                        EmptyChartIllustration(
                            message = "记几笔之后，这里就会出现图表啦",
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp)
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CategoryDonutChart(
                                items = breakdown,
                                totalLabel = if (forIncome) "总收入" else "总支出",
                                totalAmount = CurrencySpec.CNY.formatMinor(
                                    if (forIncome) summary.totalIncomeMinor else summary.totalExpenseMinor
                                ),
                                modifier = Modifier.size(132.dp)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                breakdown.take(5).forEachIndexed { idx, item ->
                                    val color = hajimiColors.chartPalette[idx % hajimiColors.chartPalette.size]
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .clip(CircleShape)
                                                    .background(color)
                                            )
                                            Text(item.categoryName, style = MaterialTheme.typography.bodySmall)
                                        }
                                        Text(
                                            "${item.sharePercent}%",
                                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }

                        breakdown.forEachIndexed { idx, item ->
                            val color = hajimiColors.chartPalette[idx % hajimiColors.chartPalette.size]
                            val isSelected = if (item.categoryId == null) {
                                filterUncategorized
                            } else {
                                selectedCategoryId == item.categoryId
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable {
                                        if (item.categoryId == null) {
                                            filterUncategorized = !filterUncategorized
                                            selectedCategoryId = null
                                        } else {
                                            filterUncategorized = false
                                            selectedCategoryId = if (selectedCategoryId == item.categoryId) null else item.categoryId
                                        }
                                    }
                                    .padding(vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${item.categoryName} · ${item.transactionCount} 笔",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = "${CurrencySpec.CNY.formatMinor(item.totalBookedMinor)} (${item.sharePercent}%)",
                                            style = MaterialTheme.typography.bodySmall.tabularNums(),
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Icon(
                                            imageVector = HajimiIcons.ChevronRight,
                                            contentDescription = "查看明细",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                LinearProgressIndicator(
                                    progress = { (item.sharePercent / 100f).coerceIn(0f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(CircleShape),
                                    color = color,
                                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // Category drill-down list
        if (drillDownTransactions.isNotEmpty()) {
            item {
                Text(
                    text = "该分类当月流水（${drillDownTransactions.size} 笔）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
            items(drillDownTransactions, key = { "drill_${it.id}" }) { tx ->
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

        // Daily Expense Trend Bar Chart
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val maxDay = dailyTrend.maxByOrNull { it.netExpenseMinor }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("本月每日净支出趋势", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        if (maxDay != null && maxDay.netExpenseMinor > 0L) {
                            Text(
                                text = "峰值 ${maxDay.dayOfMonth}日 ${CurrencySpec.CNY.formatMinor(maxDay.netExpenseMinor)}",
                                style = MaterialTheme.typography.labelSmall.tabularNums(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (!hasDailySpend) {
                        EmptyChartIllustration(
                            message = "记几笔之后，这里就会出现趋势图啦",
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                        )
                    } else {
                        DailyExpenseBarChart(
                            points = dailyTrend,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(110.dp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("1日", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("15日", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${selectedMonth.lengthOfMonth()}日", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        // Foreign currency card hidden completely when no foreign-currency spending occurred this month
        if (foreignSummary.isNotEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "外币与海外/AI 支出汇总",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        for (item in foreignSummary) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${item.currency.displayName} (${item.currency.code}) · ${item.transactionCount} 笔",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    text = "${item.currency.formatMinor(item.totalOriginalMinor)} (≈${CurrencySpec.CNY.formatMinor(item.totalBookedCnyMinor)})",
                                    style = MaterialTheme.typography.bodySmall.tabularNums(),
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(96.dp)) }
    }
}

@Composable
private fun EmptyChartIllustration(
    message: String,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val container = MaterialTheme.colorScheme.primaryContainer
    val track = MaterialTheme.colorScheme.surfaceVariant
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Canvas(modifier = Modifier.size(width = 112.dp, height = 64.dp)) {
            val baseY = size.height - 6.dp.toPx()
            drawRoundRect(
                color = track,
                topLeft = Offset(8.dp.toPx(), baseY),
                size = Size(size.width - 16.dp.toPx(), 4.dp.toPx()),
                cornerRadius = CornerRadius(4f, 4f)
            )
            val heights = listOf(22f, 38f, 28f, 46f, 32f)
            val barW = 12.dp.toPx()
            val gap = 7.dp.toPx()
            val startX = (size.width - (heights.size * barW + (heights.size - 1) * gap)) / 2f
            heights.forEachIndexed { idx, h ->
                val pxH = h.dp.toPx() * 0.85f
                drawRoundRect(
                    color = if (idx == 3) primary.copy(alpha = 0.65f) else container,
                    topLeft = Offset(startX + idx * (barW + gap), baseY - pxH - 3.dp.toPx()),
                    size = Size(barW, pxH),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                )
            }
        }
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun CategoryDonutChart(
    items: List<CategoryBreakdownItem>,
    totalLabel: String,
    totalAmount: String,
    modifier: Modifier = Modifier
) {
    val palette = LocalHajimiColors.current.chartPalette
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val totalMinor = items.fold(0L) { acc, item -> acc + item.totalBookedMinor }.coerceAtLeast(1L)

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 18.dp.toPx()
            val inset = strokeWidth / 2f
            val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
            val topLeft = Offset(inset, inset)

            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeWidth)
            )

            var startAngle = -90f
            items.forEachIndexed { idx, item ->
                val sweep = (item.totalBookedMinor.toDouble() / totalMinor.toDouble() * 360.0).toFloat()
                if (sweep > 0.5f) {
                    drawArc(
                        color = palette[idx % palette.size],
                        startAngle = startAngle,
                        sweepAngle = (sweep - 1.2f).coerceAtLeast(0.5f),
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
                    )
                    startAngle += sweep
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = totalLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = totalAmount,
                style = MaterialTheme.typography.labelMedium.tabularNums(),
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun DailyExpenseBarChart(
    points: List<DailySpendPoint>,
    modifier: Modifier = Modifier
) {
    val barColor = MaterialTheme.colorScheme.primary
    val idleBarColor = MaterialTheme.colorScheme.surfaceVariant
    val maxMinor = points.maxOfOrNull { it.netExpenseMinor }?.coerceAtLeast(1L) ?: 1L

    Canvas(modifier = modifier) {
        if (points.isEmpty()) return@Canvas
        val slotWidth = size.width / points.size.toFloat()
        val barWidth = (slotWidth * 0.62f).coerceAtLeast(2f)
        val radius = CornerRadius(4f, 4f)

        points.forEachIndexed { idx, point ->
            val ratio = (point.netExpenseMinor.toDouble() / maxMinor.toDouble()).toFloat().coerceIn(0f, 1f)
            val barHeight = if (point.netExpenseMinor > 0L) {
                (size.height * ratio).coerceAtLeast(6f)
            } else {
                3f
            }
            val x = idx * slotWidth + (slotWidth - barWidth) / 2f
            val y = size.height - barHeight
            drawRoundRect(
                color = if (point.netExpenseMinor > 0L) barColor else idleBarColor,
                topLeft = Offset(x, y),
                size = Size(barWidth, barHeight),
                cornerRadius = radius
            )
        }
    }
}
