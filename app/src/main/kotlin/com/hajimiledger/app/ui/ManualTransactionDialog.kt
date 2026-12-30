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
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.ManualTransactionRequest
import com.hajimiledger.app.data.db.AccountWithBalanceRow
import com.hajimiledger.core.model.CategoryKind
import com.hajimiledger.core.model.CurrencyConverter
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.MerchantNormalizer
import com.hajimiledger.core.parser.classify.CategoryDescriptor
import kotlinx.coroutines.launch

/**
 * Full-featured local manual bookkeeping dialog (SPEC.md §5.2):
 * Covers PC web credit-card payments, cash purchases, refunds, and internal transfers,
 * with exact integer/BigDecimal multi-currency conversion and optional bank-confirmed CNY override.
 */
@Composable
fun ManualTransactionDialog(
    repository: LedgerRepository,
    initialType: TransactionType = TransactionType.EXPENSE,
    onDismiss: () -> Unit,
    onBooked: (Long) -> Unit
) {
    val scope = rememberCoroutineScope()
    val exchangeRates by repository.observeExchangeRates().collectAsState(initial = emptyList())
    val rateMap = remember(exchangeRates) {
        exchangeRates.associate { it.currencyCode to it.rateToCnyMicros }
    }

    var loaded by remember { mutableStateOf(false) }
    var accounts by remember { mutableStateOf<List<AccountWithBalanceRow>>(emptyList()) }
    var categories by remember { mutableStateOf<List<CategoryDescriptor>>(emptyList()) }

    var selectedType by remember(initialType) { mutableStateOf(initialType) }
    var selectedCurrency by remember { mutableStateOf(CurrencySpec.CNY) }
    var amountInput by remember { mutableStateOf("") }
    var confirmedCnyInput by remember { mutableStateOf("") }
    var targetTransferAmountInput by remember { mutableStateOf("") }
    var selectedAccountId by remember { mutableStateOf<Long?>(null) }
    var selectedTargetAccountId by remember { mutableStateOf<Long?>(null) }
    var selectedCategoryId by remember { mutableStateOf<Long?>(null) }
    var merchantInput by remember { mutableStateOf("") }
    var noteInput by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        repository.ensureSeeded()
        accounts = repository.getActiveAccountBalances()
        categories = repository.getAllCategoryDescriptors()
        selectedAccountId = accounts.firstOrNull { it.isDefault }?.id ?: accounts.firstOrNull()?.id
        selectedTargetAccountId = accounts.firstOrNull { it.id != selectedAccountId }?.id
        selectedCategoryId = categories.firstOrNull { it.kind == CategoryKind.EXPENSE }?.id
        loaded = true
    }

    val matchingKind = when (selectedType) {
        TransactionType.EXPENSE -> CategoryKind.EXPENSE
        TransactionType.INCOME -> CategoryKind.INCOME
        TransactionType.REFUND -> CategoryKind.REFUND
        TransactionType.TRANSFER -> null
    }
    val visibleCategories = remember(categories, matchingKind) {
        if (matchingKind == null) emptyList() else categories.filter { it.kind == matchingKind }
    }

    LaunchedEffect(selectedType, visibleCategories) {
        if (matchingKind == null) {
            selectedCategoryId = null
        } else if (visibleCategories.none { it.id == selectedCategoryId }) {
            selectedCategoryId = visibleCategories.firstOrNull()?.id
        }
    }

    val fromAccount = accounts.firstOrNull { it.id == selectedAccountId }
    val targetAccount = accounts.firstOrNull { it.id == selectedTargetAccountId }

    // In TRANSFER mode, source currency is strictly locked to the source account's currency (SPEC.md §3.1)
    LaunchedEffect(selectedType, selectedAccountId) {
        if (selectedType == TransactionType.TRANSFER && fromAccount != null) {
            val accCurrency = CurrencySpec.of(fromAccount.currencyCode)
            if (selectedCurrency != accCurrency) {
                selectedCurrency = accCurrency
            }
        }
    }

    val isCrossCurrencyTransfer = selectedType == TransactionType.TRANSFER &&
        fromAccount != null &&
        targetAccount != null &&
        fromAccount.currencyCode != targetAccount.currencyCode

    val parsedAmountMinor = remember(amountInput, selectedCurrency) {
        parseAmountInputToMinor(amountInput, selectedCurrency)
    }
    val previewEstimatedCnyMinor = remember(parsedAmountMinor, selectedCurrency, rateMap) {
        if (parsedAmountMinor == null || selectedCurrency == CurrencySpec.CNY) return@remember null
        val rateMicros = rateMap[selectedCurrency.code] ?: return@remember null
        runCatching {
            CurrencyConverter.convertToBaseMinor(parsedAmountMinor, selectedCurrency, rateMicros)
        }.getOrNull()
    }

    val typeOptions = remember {
        listOf(
            TransactionType.EXPENSE to "支出",
            TransactionType.INCOME to "收入",
            TransactionType.REFUND to "退款",
            TransactionType.TRANSFER to "转账"
        )
    }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text("手动记一笔") },
        text = {
            if (!loaded) {
                Text("正在加载账户与分类…")
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        for ((type, label) in typeOptions) {
                            FilterChip(
                                selected = selectedType == type,
                                onClick = {
                                    selectedType = type
                                    errorMessage = null
                                },
                                label = { Text(label) }
                            )
                        }
                    }

                    if (selectedType == TransactionType.TRANSFER) {
                        Text(
                            text = "转出币种：${selectedCurrency.displayName} (${selectedCurrency.code} ${selectedCurrency.symbol})（随转出账户自动锁定）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (curr in CurrencySpec.entries) {
                                FilterChip(
                                    selected = selectedCurrency == curr,
                                    onClick = {
                                        selectedCurrency = curr
                                        errorMessage = null
                                    },
                                    label = { Text("${curr.code} ${curr.symbol}") }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = amountInput,
                        onValueChange = { amountInput = it },
                        label = { Text("金额（${selectedCurrency.displayName} ${selectedCurrency.code}）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (selectedCurrency != CurrencySpec.CNY) {
                        val estHint = previewEstimatedCnyMinor?.let {
                            "按本地参考汇率估算：≈${CurrencySpec.CNY.formatMinor(it)}"
                        } ?: "当前未配置 ${selectedCurrency.code} 本地汇率，请填写实付人民币金额"
                        Text(
                            text = estHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        OutlinedTextField(
                            value = confirmedCnyInput,
                            onValueChange = { confirmedCnyInput = it },
                            label = { Text("折合人民币（元，选填；电脑刷卡可直接填银行账单实付）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (accounts.isNotEmpty()) {
                        Text(
                            text = if (selectedType == TransactionType.TRANSFER) "转出账户" else "账户",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (acc in accounts) {
                                FilterChip(
                                    selected = selectedAccountId == acc.id,
                                    onClick = {
                                        val changed = selectedAccountId != acc.id
                                        selectedAccountId = acc.id
                                        if (selectedType == TransactionType.TRANSFER && changed) {
                                            selectedCurrency = CurrencySpec.of(acc.currencyCode)
                                            amountInput = ""
                                            confirmedCnyInput = ""
                                            targetTransferAmountInput = ""
                                            errorMessage = null
                                            if (selectedTargetAccountId == acc.id) {
                                                selectedTargetAccountId = accounts.firstOrNull { it.id != acc.id }?.id
                                            }
                                        }
                                    },
                                    label = { Text("${acc.name} (${acc.currencyCode})") }
                                )
                            }
                        }
                    }

                    if (selectedType == TransactionType.TRANSFER) {
                        Text("转入账户", style = MaterialTheme.typography.labelMedium)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (acc in accounts.filter { it.id != selectedAccountId }) {
                                FilterChip(
                                    selected = selectedTargetAccountId == acc.id,
                                    onClick = {
                                        if (selectedTargetAccountId != acc.id) {
                                            selectedTargetAccountId = acc.id
                                            targetTransferAmountInput = ""
                                            errorMessage = null
                                        }
                                    },
                                    label = { Text("${acc.name} (${acc.currencyCode})") }
                                )
                            }
                        }
                        if (isCrossCurrencyTransfer) {
                            val targetCurr = CurrencySpec.of(targetAccount!!.currencyCode)
                            OutlinedTextField(
                                value = targetTransferAmountInput,
                                onValueChange = { targetTransferAmountInput = it },
                                label = { Text("实际到账金额（${targetCurr.code}，跨币种转账必填）") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    } else if (visibleCategories.isNotEmpty()) {
                        Text("分类", style = MaterialTheme.typography.labelMedium)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (cat in visibleCategories) {
                                FilterChip(
                                    selected = selectedCategoryId == cat.id,
                                    onClick = { selectedCategoryId = cat.id },
                                    label = { Text(cat.name) }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = merchantInput,
                        onValueChange = { merchantInput = it },
                        label = { Text("商户/对象（如 OpenAI、Steam、星巴克，选填）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = noteInput,
                        onValueChange = { noteInput = it },
                        label = { Text("备注（如 电脑网页信用卡支付，选填）") },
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
        },
        confirmButton = {
            Button(
                enabled = loaded && !isSaving && selectedAccountId != null,
                onClick = {
                    val origMinor = parseAmountInputToMinor(amountInput, selectedCurrency)
                    if (origMinor == null) {
                        errorMessage = "请输入有效的正数金额"
                        return@Button
                    }
                    val userConfirmedBaseMinor = if (selectedCurrency != CurrencySpec.CNY && confirmedCnyInput.isNotBlank()) {
                        val parsed = parseAmountInputToMinor(confirmedCnyInput, CurrencySpec.CNY)
                        if (parsed == null) {
                            errorMessage = "请输入有效的人民币折合金额（如 145.60）"
                            return@Button
                        }
                        parsed
                    } else {
                        null
                    }
                    if (selectedType == TransactionType.TRANSFER) {
                        if (selectedTargetAccountId == null || selectedTargetAccountId == selectedAccountId) {
                            errorMessage = "转账需要选择不同的转出与转入账户"
                            return@Button
                        }
                    }
                    val targetMinor = if (isCrossCurrencyTransfer) {
                        val targetCurr = CurrencySpec.of(targetAccount!!.currencyCode)
                        val parsed = parseAmountInputToMinor(targetTransferAmountInput, targetCurr)
                        if (parsed == null) {
                            errorMessage = "跨币种转账请输入有效的目标账户到账金额"
                            return@Button
                        }
                        parsed
                    } else {
                        null
                    }

                    isSaving = true
                    errorMessage = null
                    scope.launch {
                        runCatching {
                            val merchantRaw = merchantInput.trim()
                            val merchantNormalized = MerchantNormalizer.normalize(merchantRaw)
                            val effectiveCurrency = if (selectedType == TransactionType.TRANSFER && fromAccount != null) {
                                CurrencySpec.of(fromAccount.currencyCode)
                            } else {
                                selectedCurrency
                            }
                            repository.recordManualTransaction(
                                ManualTransactionRequest(
                                    type = selectedType,
                                    originalAmountMinor = origMinor,
                                    originalCurrency = effectiveCurrency,
                                    accountId = selectedAccountId!!,
                                    categoryId = if (selectedType == TransactionType.TRANSFER) null else selectedCategoryId,
                                    targetAccountId = if (selectedType == TransactionType.TRANSFER) selectedTargetAccountId else null,
                                    targetAmountMinor = targetMinor,
                                    userConfirmedBaseMinor = userConfirmedBaseMinor,
                                    merchantRaw = merchantRaw,
                                    merchantNormalized = merchantNormalized,
                                    note = noteInput.trim(),
                                    occurredAtEpochMs = System.currentTimeMillis(),
                                    learnCategoryRule = merchantNormalized.isNotEmpty() && selectedType != TransactionType.TRANSFER
                                )
                            )
                        }.onSuccess { txId ->
                            isSaving = false
                            onBooked(txId)
                            onDismiss()
                        }.onFailure { err ->
                            isSaving = false
                            errorMessage = err.message ?: "保存失败，请检查币种汇率或账户设置"
                        }
                    }
                }
            ) {
                Text("保存记账")
            }
        },
        dismissButton = {
            TextButton(enabled = !isSaving, onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
