package com.hajimiledger.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.UpdateTransactionRequest
import com.hajimiledger.app.data.db.TransactionEntity
import com.hajimiledger.app.interaction.BookingNotificationManager
import com.hajimiledger.app.ui.theme.LocalHajimiColors
import com.hajimiledger.app.ui.theme.tabularNums
import com.hajimiledger.core.model.CategoryKind
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.MoneyConstants
import com.hajimiledger.core.model.ReviewReason
import com.hajimiledger.core.model.ReviewState
import com.hajimiledger.core.model.SourceType
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.classify.AccountDescriptor
import com.hajimiledger.core.parser.classify.CategoryDescriptor
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.coroutines.launch

/**
 * Clean quick-edit dialog opened from any ledger row or booking notification "修改" action.
 * Features pinned header & single-row footer, localized Chinese labels, high-contrast chips,
 * and mandatory secondary confirmation before deleting a transaction.
 */
@Composable
fun TransactionQuickEditDialog(
    transactionId: Long,
    repository: LedgerRepository,
    notificationManager: BookingNotificationManager,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val hajimiColors = LocalHajimiColors.current

    var loaded by remember(transactionId) { mutableStateOf(false) }
    var transaction by remember(transactionId) { mutableStateOf<TransactionEntity?>(null) }
    var accounts by remember(transactionId) { mutableStateOf<List<AccountDescriptor>>(emptyList()) }
    var categories by remember(transactionId) { mutableStateOf<List<CategoryDescriptor>>(emptyList()) }

    var selectedAccountId by remember(transactionId) { mutableStateOf<Long?>(null) }
    var selectedCategoryId by remember(transactionId) { mutableStateOf<Long?>(null) }
    var merchantInput by remember(transactionId) { mutableStateOf("") }
    var noteInput by remember(transactionId) { mutableStateOf("") }
    var errorMessage by remember(transactionId) { mutableStateOf<String?>(null) }
    var isSaving by remember(transactionId) { mutableStateOf(false) }
    var showDeleteConfirm by remember(transactionId) { mutableStateOf(false) }

    LaunchedEffect(transactionId) {
        repository.ensureSeeded()
        val tx = repository.getTransactionById(transactionId)
        transaction = tx
        accounts = repository.getActiveAccountDescriptors()
        if (tx != null) {
            val txType = TransactionType.valueOf(tx.type)
            val kind = when (txType) {
                TransactionType.INCOME -> CategoryKind.INCOME
                TransactionType.EXPENSE, TransactionType.REFUND -> CategoryKind.EXPENSE
                TransactionType.TRANSFER -> null
            }
            categories = if (kind != null) {
                repository.getAllCategoryDescriptors().filter { it.kind == kind }
            } else {
                emptyList()
            }
            selectedAccountId = tx.accountId
            selectedCategoryId = tx.categoryId
            merchantInput = tx.merchantNormalized.ifBlank { tx.merchantRaw }
            noteInput = tx.note
        }
        loaded = true
    }

    Dialog(
        onDismissRequest = { if (!isSaving && !showDeleteConfirm) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Pinned header
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "编辑账单",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val tx = transaction
                    if (loaded && tx != null && !tx.isDeleted) {
                        val txType = TransactionType.valueOf(tx.type)
                        val origCurrency = CurrencySpec.of(tx.originalCurrency)
                        val typeLabel = localizedTypeLabel(txType)
                        val sourceLabel = localizedSourceLabel(tx.sourceType)
                        val amountColor = when (txType) {
                            TransactionType.EXPENSE -> hajimiColors.expenseText
                            TransactionType.INCOME, TransactionType.REFUND -> hajimiColors.incomeText
                            TransactionType.TRANSFER -> MaterialTheme.colorScheme.onSurface
                        }
                        val signPrefix = when (txType) {
                            TransactionType.EXPENSE -> "-"
                            TransactionType.INCOME, TransactionType.REFUND -> "+"
                            TransactionType.TRANSFER -> ""
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Text(
                                        text = typeLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                                Text(
                                    text = sourceLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = "$signPrefix${origCurrency.formatMinor(tx.originalAmountMinor)}",
                                style = MaterialTheme.typography.headlineSmall.tabularNums(),
                                fontWeight = FontWeight.Bold,
                                color = amountColor
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Scrollable body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (!loaded) {
                        Text(
                            text = "正在加载账单详情…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        val tx = transaction
                        if (tx == null || tx.isDeleted) {
                            Text(
                                text = "这笔账单不存在或已被删除。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            if (tx.reviewState == ReviewState.NEEDS_REVIEW.name) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = hajimiColors.warningContainer
                                ) {
                                    Text(
                                        text = "待核对：${localizedReviewReason(tx.reviewReason)}，保存后将标记为已确认。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = hajimiColors.onWarningContainer,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = merchantInput,
                                onValueChange = { merchantInput = it },
                                label = { Text("商户 / 对象") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            val chipColors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                containerColor = MaterialTheme.colorScheme.surface,
                                labelColor = MaterialTheme.colorScheme.onSurface
                            )

                            if (categories.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "分类（保存后会记住该商户习惯）",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        for (cat in categories) {
                                            val selected = selectedCategoryId == cat.id
                                            FilterChip(
                                                selected = selected,
                                                onClick = { selectedCategoryId = cat.id },
                                                label = {
                                                    Text(
                                                        text = cat.name,
                                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                                    )
                                                },
                                                colors = chipColors,
                                                border = if (selected) {
                                                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                                } else {
                                                    BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            if (accounts.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = if (TransactionType.valueOf(tx.type) == TransactionType.INCOME) {
                                            "入账账户"
                                        } else {
                                            "付款账户"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        for (acc in accounts) {
                                            val selected = selectedAccountId == acc.id
                                            FilterChip(
                                                selected = selected,
                                                onClick = { selectedAccountId = acc.id },
                                                label = {
                                                    Text(
                                                        text = acc.name,
                                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                                    )
                                                },
                                                colors = chipColors,
                                                border = if (selected) {
                                                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                                } else {
                                                    BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = noteInput,
                                onValueChange = { noteInput = it },
                                label = { Text("备注") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            errorMessage?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Pinned single-row footer: Delete on left, Cancel + Save on right
                val editableTx = transaction?.takeIf { loaded && !it.isDeleted }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (editableTx != null) {
                        TextButton(
                            enabled = !isSaving,
                            onClick = { showDeleteConfirm = true },
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            Text(
                                text = "删除",
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(
                        enabled = !isSaving,
                        onClick = onDismiss,
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Text(if (editableTx != null) "取消" else "关闭")
                    }
                    if (editableTx != null) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Button(
                            enabled = !isSaving && selectedAccountId != null,
                            modifier = Modifier.heightIn(min = 44.dp),
                            onClick = {
                                val origCurrency = CurrencySpec.of(editableTx.originalCurrency)
                                isSaving = true
                                errorMessage = null
                                scope.launch {
                                    runCatching {
                                        val normalizedMerchant = merchantInput.trim().ifBlank { editableTx.merchantNormalized }
                                        repository.updateTransaction(
                                            UpdateTransactionRequest(
                                                transactionId = editableTx.id,
                                                type = TransactionType.valueOf(editableTx.type),
                                                originalAmountMinor = editableTx.originalAmountMinor,
                                                originalCurrency = origCurrency,
                                                accountId = selectedAccountId ?: editableTx.accountId,
                                                categoryId = selectedCategoryId,
                                                targetAccountId = editableTx.targetAccountId,
                                                targetAmountMinor = editableTx.targetAmountMinor,
                                                userConfirmedBaseMinor = null,
                                                merchantRaw = editableTx.merchantRaw.ifBlank { normalizedMerchant },
                                                merchantNormalized = normalizedMerchant,
                                                note = noteInput.trim(),
                                                occurredAtEpochMs = editableTx.occurredAtEpochMs
                                            )
                                        )
                                        notificationManager.cancelNotification(
                                            BookingNotificationManager.notificationIdFor(editableTx.id)
                                        )
                                    }.onSuccess {
                                        isSaving = false
                                        onSaved("已保存修改")
                                        onDismiss()
                                    }.onFailure { err ->
                                        isSaving = false
                                        errorMessage = err.message ?: "保存失败，请检查输入"
                                    }
                                }
                            }
                        ) {
                            Text("保存")
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        val tx = transaction
        if (tx != null && !tx.isDeleted) {
            val origCurrency = CurrencySpec.of(tx.originalCurrency)
            val labelMerchant = tx.merchantNormalized.ifBlank { tx.merchantRaw }.ifBlank {
                localizedTypeLabel(TransactionType.valueOf(tx.type))
            }
            val labelAmount = origCurrency.formatMinor(tx.originalAmountMinor)
            AlertDialog(
                onDismissRequest = { if (!isSaving) showDeleteConfirm = false },
                title = { Text("删除这笔账单？") },
                text = {
                    Text(
                        text = "确认删除「$labelMerchant · $labelAmount」？删除后会从账本和统计中移除。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                confirmButton = {
                    Button(
                        enabled = !isSaving,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        onClick = {
                            isSaving = true
                            scope.launch {
                                runCatching {
                                    repository.softDeleteTransaction(tx.id)
                                    notificationManager.cancelNotification(
                                        BookingNotificationManager.notificationIdFor(tx.id)
                                    )
                                }.onSuccess {
                                    isSaving = false
                                    showDeleteConfirm = false
                                    onSaved("已删除账单")
                                    onDismiss()
                                }.onFailure { err ->
                                    isSaving = false
                                    showDeleteConfirm = false
                                    errorMessage = err.message ?: "删除失败"
                                }
                            }
                        }
                    ) {
                        Text("确认删除")
                    }
                },
                dismissButton = {
                    TextButton(
                        enabled = !isSaving,
                        onClick = { showDeleteConfirm = false }
                    ) {
                        Text("取消")
                    }
                }
            )
        }
    }
}

private fun localizedTypeLabel(type: TransactionType): String = when (type) {
    TransactionType.EXPENSE -> "支出"
    TransactionType.INCOME -> "收入"
    TransactionType.REFUND -> "退款"
    TransactionType.TRANSFER -> "转账"
}

private fun localizedSourceLabel(sourceType: String): String = when (sourceType) {
    SourceType.MANUAL.name -> "手动记账"
    SourceType.NOTIFICATION.name -> "通知自动记账"
    SourceType.ACCESSIBILITY.name -> "无障碍自动记账"
    SourceType.MERGED.name -> "多渠道合并"
    else -> "记账记录"
}

private fun localizedReviewReason(reason: String?): String = when (reason) {
    ReviewReason.POSSIBLE_DUPLICATE.name -> "疑似 60 秒内同额重复"
    ReviewReason.AMBIGUOUS_MERGE_CANDIDATE.name -> "多笔近时账单待确认"
    ReviewReason.CROSS_CURRENCY_ACCOUNT_ESTIMATED.name -> "跨币种扣款待核对"
    else -> "请确认账单信息"
}

internal fun parseAmountInputToMinor(raw: String, currency: CurrencySpec): Long? {
    val cleaned = raw.trim().replace(",", "")
    if (cleaned.isEmpty()) return null
    val decimal = try {
        BigDecimal(cleaned)
    } catch (_: NumberFormatException) {
        return null
    }
    if (decimal <= BigDecimal.ZERO) return null
    val scaled = decimal.movePointRight(currency.fractionDigits)
        .setScale(0, RoundingMode.HALF_UP)
    return try {
        val minor = scaled.longValueExact()
        if (minor in 1L..MoneyConstants.MAX_AMOUNT_MINOR) minor else null
    } catch (_: ArithmeticException) {
        null
    }
}

internal fun parseRateInputToMicros(raw: String): Long? {
    val cleaned = raw.trim().replace(",", "")
    if (cleaned.isEmpty()) return null
    val decimal = try {
        BigDecimal(cleaned)
    } catch (_: NumberFormatException) {
        return null
    }
    if (decimal <= BigDecimal.ZERO) return null
    val micros = decimal.multiply(BigDecimal.valueOf(MoneyConstants.RATE_SCALE_MICROS))
        .setScale(0, RoundingMode.HALF_UP)
    return try {
        val value = micros.longValueExact()
        if (value > 0L) value else null
    } catch (_: ArithmeticException) {
        null
    }
}

internal fun formatMinorPlainDecimal(minor: Long, currency: CurrencySpec): String {
    return BigDecimal.valueOf(minor)
        .movePointLeft(currency.fractionDigits)
        .toPlainString()
}
