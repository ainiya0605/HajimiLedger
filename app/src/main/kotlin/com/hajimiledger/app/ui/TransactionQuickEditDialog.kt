package com.hajimiledger.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.UpdateTransactionRequest
import com.hajimiledger.app.data.db.TransactionEntity
import com.hajimiledger.app.interaction.BookingNotificationManager
import com.hajimiledger.core.model.CategoryKind
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.MoneyConstants
import com.hajimiledger.core.model.ReviewState
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.classify.AccountDescriptor
import com.hajimiledger.core.parser.classify.CategoryDescriptor
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.coroutines.launch

/**
 * Closed-loop quick editor opened from the booking notification "修改" action
 * (both cold start & onNewIntent) or from any booked/merged row in CaptureLogTestbenchScreen.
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
    var loaded by remember(transactionId) { mutableStateOf(false) }
    var transaction by remember(transactionId) { mutableStateOf<TransactionEntity?>(null) }
    var accounts by remember(transactionId) { mutableStateOf<List<AccountDescriptor>>(emptyList()) }
    var categories by remember(transactionId) { mutableStateOf<List<CategoryDescriptor>>(emptyList()) }

    var selectedAccountId by remember(transactionId) { mutableStateOf<Long?>(null) }
    var selectedCategoryId by remember(transactionId) { mutableStateOf<Long?>(null) }
    var merchantInput by remember(transactionId) { mutableStateOf("") }
    var noteInput by remember(transactionId) { mutableStateOf("") }
    var bookedCnyInput by remember(transactionId) { mutableStateOf("") }
    var errorMessage by remember(transactionId) { mutableStateOf<String?>(null) }
    var isSaving by remember(transactionId) { mutableStateOf(false) }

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
            bookedCnyInput = formatMinorPlainDecimal(tx.bookedAmountMinor, CurrencySpec.CNY)
        }
        loaded = true
    }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text("修改自动记账 #$transactionId") },
        text = {
            if (!loaded) {
                Text("正在加载账单详情…")
            } else {
                val tx = transaction
                if (tx == null || tx.isDeleted) {
                    Text("该笔账单不存在或已被撤回删除。")
                } else {
                    val txType = TransactionType.valueOf(tx.type)
                    val origCurrency = CurrencySpec.of(tx.originalCurrency)
                    val origFormatted = origCurrency.formatMinor(tx.originalAmountMinor)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "类型：${tx.type} · 原币金额：$origFormatted (${origCurrency.code})",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (tx.reviewState == ReviewState.NEEDS_REVIEW.name) {
                            Text(
                                text = "当前状态：待核对（${tx.reviewReason ?: "请确认"}），保存后将标记为已确认。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        if (origCurrency != CurrencySpec.CNY) {
                            OutlinedTextField(
                                value = bookedCnyInput,
                                onValueChange = { bookedCnyInput = it },
                                label = { Text("折合人民币（元，银行实付可改）") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        OutlinedTextField(
                            value = merchantInput,
                            onValueChange = { merchantInput = it },
                            label = { Text("商户名称") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (categories.isNotEmpty()) {
                            Text("分类（保存后自动记住该商户习惯）", style = MaterialTheme.typography.labelMedium)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                for (cat in categories) {
                                    FilterChip(
                                        selected = selectedCategoryId == cat.id,
                                        onClick = { selectedCategoryId = cat.id },
                                        label = { Text(cat.name) }
                                    )
                                }
                            }
                        }

                        if (accounts.isNotEmpty()) {
                            Text("扣款/入账账户", style = MaterialTheme.typography.labelMedium)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                for (acc in accounts) {
                                    FilterChip(
                                        selected = selectedAccountId == acc.id,
                                        onClick = { selectedAccountId = acc.id },
                                        label = { Text(acc.name) }
                                    )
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
        },
        confirmButton = {
            val tx = transaction
            if (loaded && tx != null && !tx.isDeleted) {
                Button(
                    enabled = !isSaving && selectedAccountId != null,
                    onClick = {
                        val origCurrency = CurrencySpec.of(tx.originalCurrency)
                        val confirmedBaseMinor = if (origCurrency != CurrencySpec.CNY) {
                            parseAmountInputToMinor(bookedCnyInput, CurrencySpec.CNY)
                        } else {
                            null
                        }
                        if (origCurrency != CurrencySpec.CNY && (confirmedBaseMinor == null || confirmedBaseMinor <= 0L)) {
                            errorMessage = "请输入有效的人民币折合金额（如 145.60）"
                            return@Button
                        }
                        isSaving = true
                        errorMessage = null
                        scope.launch {
                            runCatching {
                                val normalizedMerchant = merchantInput.trim().ifBlank { tx.merchantNormalized }
                                repository.updateTransaction(
                                    UpdateTransactionRequest(
                                        transactionId = tx.id,
                                        type = TransactionType.valueOf(tx.type),
                                        originalAmountMinor = tx.originalAmountMinor,
                                        originalCurrency = origCurrency,
                                        accountId = selectedAccountId ?: tx.accountId,
                                        categoryId = selectedCategoryId,
                                        targetAccountId = tx.targetAccountId,
                                        targetAmountMinor = tx.targetAmountMinor,
                                        userConfirmedBaseMinor = confirmedBaseMinor,
                                        merchantRaw = tx.merchantRaw.ifBlank { normalizedMerchant },
                                        merchantNormalized = normalizedMerchant,
                                        note = noteInput.trim(),
                                        occurredAtEpochMs = tx.occurredAtEpochMs
                                    )
                                )
                                notificationManager.cancelNotification(
                                    BookingNotificationManager.notificationIdFor(tx.id)
                                )
                            }.onSuccess {
                                isSaving = false
                                onSaved("已更新账单 #${tx.id}")
                                onDismiss()
                            }.onFailure { err ->
                                isSaving = false
                                errorMessage = err.message ?: "保存失败，请检查输入"
                            }
                        }
                    }
                ) {
                    Text("保存修改")
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val tx = transaction
                if (loaded && tx != null && !tx.isDeleted) {
                    OutlinedButton(
                        enabled = !isSaving,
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
                                    onSaved("已撤回账单 #${tx.id}")
                                    onDismiss()
                                }.onFailure { err ->
                                    isSaving = false
                                    errorMessage = err.message ?: "撤回失败"
                                }
                            }
                        }
                    ) {
                        Text("撤回删除")
                    }
                }
                TextButton(enabled = !isSaving, onClick = onDismiss) {
                    Text("关闭")
                }
            }
        }
    )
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
