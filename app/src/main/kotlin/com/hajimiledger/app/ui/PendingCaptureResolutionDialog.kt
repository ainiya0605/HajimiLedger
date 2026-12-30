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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.ManualTransactionRequest
import com.hajimiledger.app.data.db.CaptureLogEntity
import com.hajimiledger.app.interaction.BookingNotificationManager
import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.CategoryKind
import com.hajimiledger.core.model.CurrencyConverter
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.CaptureParserEngine
import com.hajimiledger.core.parser.ParseOutcome
import com.hajimiledger.core.parser.RawCaptureEvent
import com.hajimiledger.core.parser.classify.AccountDescriptor
import com.hajimiledger.core.parser.classify.AccountMatcher
import com.hajimiledger.core.parser.classify.CategoryClassifier
import com.hajimiledger.core.parser.classify.CategoryDescriptor
import kotlinx.coroutines.launch

/**
 * Closed-loop completion dialog for PENDING_USER_INPUT capture logs (SPEC.md §3.2 & §5.1):
 * Lets the user enter an exchange rate or bank-confirmed CNY amount for foreign-currency captures,
 * optionally saves the rate locally, books the transaction atomically, and updates the log to BOOKED.
 */
@Composable
fun PendingCaptureResolutionDialog(
    log: CaptureLogEntity,
    repository: LedgerRepository,
    parserEngine: CaptureParserEngine,
    notificationManager: BookingNotificationManager,
    onDismiss: () -> Unit,
    onResolved: (Long) -> Unit
) {
    val scope = rememberCoroutineScope()
    var loaded by remember(log.id) { mutableStateOf(false) }
    var accounts by remember(log.id) { mutableStateOf<List<AccountDescriptor>>(emptyList()) }
    var categories by remember(log.id) { mutableStateOf<List<CategoryDescriptor>>(emptyList()) }

    var selectedType by remember(log.id) { mutableStateOf(TransactionType.EXPENSE) }
    var selectedCurrency by remember(log.id) { mutableStateOf(CurrencySpec.USD) }
    var amountInput by remember(log.id) { mutableStateOf("") }
    var rateInput by remember(log.id) { mutableStateOf("") }
    var confirmedCnyInput by remember(log.id) { mutableStateOf("") }
    var saveRateLocally by remember(log.id) { mutableStateOf(true) }
    var merchantInput by remember(log.id) { mutableStateOf("") }
    var noteInput by remember(log.id) { mutableStateOf("") }
    var selectedAccountId by remember(log.id) { mutableStateOf<Long?>(null) }
    var selectedCategoryId by remember(log.id) { mutableStateOf<Long?>(null) }
    var errorMessage by remember(log.id) { mutableStateOf<String?>(null) }
    var isSaving by remember(log.id) { mutableStateOf(false) }

    LaunchedEffect(log.id) {
        repository.ensureSeeded()
        accounts = repository.getActiveAccountDescriptors()
        categories = repository.getAllCategoryDescriptors()
        val learnedRules = repository.getLearnedCategoryRuleMap()

        val channel = CaptureChannel.entries.firstOrNull { it.name == log.channel }
            ?: CaptureChannel.NOTIFICATION
        val parsed = parserEngine.parse(
            RawCaptureEvent(
                channel = channel,
                packageName = log.packageName,
                title = log.title,
                text = log.content,
                occurredAtEpochMs = log.capturedAtEpochMs
            )
        )
        if (parsed is ParseOutcome.Matched) {
            val c = parsed.candidate
            selectedType = if (c.type == TransactionType.TRANSFER) TransactionType.EXPENSE else c.type
            selectedCurrency = c.originalCurrency
            amountInput = formatMinorPlainDecimal(c.originalAmountMinor, c.originalCurrency)
            merchantInput = c.merchantNormalized.ifBlank { c.merchantRaw }
            if (c.bankConfirmedBaseMinor != null) {
                confirmedCnyInput = formatMinorPlainDecimal(c.bankConfirmedBaseMinor!!, CurrencySpec.CNY)
            }
            val accountMatch = AccountMatcher.match(c.accountHint, c.sourceChannel, accounts)
            selectedAccountId = accountMatch?.accountId ?: accounts.firstOrNull()?.id
            selectedCategoryId = CategoryClassifier.classify(
                merchantNormalized = c.merchantNormalized,
                merchantRaw = c.merchantRaw,
                transactionType = selectedType,
                userLearnedRules = learnedRules,
                availableCategories = categories
            )
        } else {
            merchantInput = log.title.ifBlank { "待补录交易" }
            selectedAccountId = accounts.firstOrNull { it.isDefault }?.id ?: accounts.firstOrNull()?.id
            selectedCategoryId = categories.firstOrNull { it.kind == CategoryKind.EXPENSE }?.id
        }
        loaded = true
    }

    val matchingKind = if (selectedType == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
    val visibleCategories = remember(categories, matchingKind) {
        categories.filter { it.kind == matchingKind }
    }

    val parsedOrigMinor = remember(amountInput, selectedCurrency) {
        parseAmountInputToMinor(amountInput, selectedCurrency)
    }
    val parsedRateMicros = remember(rateInput) { parseRateInputToMicros(rateInput) }
    val previewCnyMinor = remember(parsedOrigMinor, selectedCurrency, parsedRateMicros) {
        if (parsedOrigMinor == null) {
            null
        } else if (selectedCurrency == CurrencySpec.CNY) {
            parsedOrigMinor
        } else if (parsedRateMicros != null) {
            runCatching {
                CurrencyConverter.convertToBaseMinor(parsedOrigMinor, selectedCurrency, parsedRateMicros)
            }.getOrNull()
        } else {
            null
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text("补齐信息并正式入账") },
        text = {
            if (!loaded) {
                Text("正在解析待补录记录…")
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "原文摘要：${log.content.take(120)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        for (curr in CurrencySpec.entries) {
                            FilterChip(
                                selected = selectedCurrency == curr,
                                onClick = { selectedCurrency = curr },
                                label = { Text("${curr.code} (${curr.symbol})") }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = amountInput,
                        onValueChange = { amountInput = it },
                        label = { Text("原币金额 (${selectedCurrency.code})") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (selectedCurrency != CurrencySpec.CNY) {
                        OutlinedTextField(
                            value = confirmedCnyInput,
                            onValueChange = { confirmedCnyInput = it },
                            label = { Text("银行实付人民币（元，优先使用，可留空改填汇率）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = rateInput,
                            onValueChange = { rateInput = it },
                            label = { Text("或填写汇率：1 ${selectedCurrency.code} = ? CNY") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        previewCnyMinor?.let { est ->
                            Text(
                                text = "按此汇率精确折合：${CurrencySpec.CNY.formatMinor(est)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = saveRateLocally,
                                onCheckedChange = { saveRateLocally = it }
                            )
                            Text(
                                text = "同时保存该汇率到本地参考汇率表",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }

                    OutlinedTextField(
                        value = merchantInput,
                        onValueChange = { merchantInput = it },
                        label = { Text("商户名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (visibleCategories.isNotEmpty()) {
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

                    if (accounts.isNotEmpty()) {
                        Text("账户", style = MaterialTheme.typography.labelMedium)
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
                        label = { Text("备注（可选）") },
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
                        errorMessage = "请输入有效的正数原币金额"
                        return@Button
                    }
                    val confirmedBaseMinor = if (selectedCurrency != CurrencySpec.CNY && confirmedCnyInput.isNotBlank()) {
                        parseAmountInputToMinor(confirmedCnyInput, CurrencySpec.CNY)
                    } else {
                        null
                    }
                    if (selectedCurrency != CurrencySpec.CNY && confirmedCnyInput.isNotBlank() && confirmedBaseMinor == null) {
                        errorMessage = "请输入有效的人民币金额（如 145.60）"
                        return@Button
                    }
                    val rateMicros = if (selectedCurrency != CurrencySpec.CNY && rateInput.isNotBlank()) {
                        parseRateInputToMicros(rateInput)
                    } else {
                        null
                    }
                    if (selectedCurrency != CurrencySpec.CNY && rateInput.isNotBlank() && rateMicros == null) {
                        errorMessage = "请输入有效的正数汇率（如 7.28）"
                        return@Button
                    }
                    val effectiveBaseMinor = when {
                        selectedCurrency == CurrencySpec.CNY -> null
                        confirmedBaseMinor != null -> confirmedBaseMinor
                        rateMicros != null -> runCatching {
                            CurrencyConverter.convertToBaseMinor(origMinor, selectedCurrency, rateMicros)
                        }.getOrNull()
                        else -> null
                    }
                    if (selectedCurrency != CurrencySpec.CNY && effectiveBaseMinor == null) {
                        errorMessage = "外币账单请填写银行实付人民币金额或参考汇率"
                        return@Button
                    }

                    val rateToSave = if (selectedCurrency != CurrencySpec.CNY && saveRateLocally && rateMicros != null) {
                        rateMicros
                    } else {
                        null
                    }

                    isSaving = true
                    errorMessage = null
                    scope.launch {
                        runCatching {
                            val merchant = merchantInput.trim().ifBlank { log.title.ifBlank { "未知商户" } }
                            val txId = repository.resolvePendingCaptureLog(
                                logId = log.id,
                                request = ManualTransactionRequest(
                                    type = selectedType,
                                    originalAmountMinor = origMinor,
                                    originalCurrency = selectedCurrency,
                                    accountId = selectedAccountId!!,
                                    categoryId = selectedCategoryId,
                                    userConfirmedBaseMinor = effectiveBaseMinor,
                                    merchantRaw = merchant,
                                    merchantNormalized = merchant,
                                    note = noteInput.trim(),
                                    occurredAtEpochMs = log.capturedAtEpochMs
                                ),
                                saveRateToCnyMicros = rateToSave
                            )
                            notificationManager.cancelNotification(
                                BookingNotificationManager.PENDING_INPUT_NOTIF_ID
                            )
                            txId
                        }.onSuccess { txId ->
                            isSaving = false
                            onResolved(txId)
                            onDismiss()
                        }.onFailure { err ->
                            isSaving = false
                            errorMessage = err.message ?: "补录失败，请检查账户币种与汇率"
                        }
                    }
                }
            ) {
                Text("确认入账")
            }
        },
        dismissButton = {
            TextButton(enabled = !isSaving, onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
