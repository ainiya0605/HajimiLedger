package com.hajimiledger.app.ui

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hajimiledger.app.data.KeywordJsonCodec
import com.hajimiledger.app.data.LedgerAnalytics
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.db.AccountWithBalanceRow
import com.hajimiledger.app.ui.theme.LocalHajimiColors
import com.hajimiledger.core.model.AccountType
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.MoneyConstants
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.coroutines.launch

@Composable
fun AccountsScreen(
    repository: LedgerRepository,
    onStartTransfer: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val hajimiColors = LocalHajimiColors.current
    val accounts by repository.observeActiveAccountBalances().collectAsState(initial = emptyList())
    val exchangeRates by repository.observeExchangeRates().collectAsState(initial = emptyList())

    val netWorth = remember(accounts, exchangeRates) {
        LedgerAnalytics.computeNetWorthSnapshot(accounts, exchangeRates)
    }

    var showCreateDialog by remember { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<AccountWithBalanceRow?>(null) }
    var calibratingAccount by remember { mutableStateOf<AccountWithBalanceRow?>(null) }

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
        item {
            Text(
                text = "账户与资产",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }

        // Net Worth Hero Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.95f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "本地净资产总览 · CNY",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                    )
                    Text(
                        text = CurrencySpec.CNY.formatMinor(netWorth.netWorthCnyMinor),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "总资产 ${CurrencySpec.CNY.formatMinor(netWorth.totalAssetsCnyMinor)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f)
                        )
                        Text(
                            text = "负债/待还 ${CurrencySpec.CNY.formatMinor(netWorth.totalLiabilitiesCnyMinor)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f)
                        )
                    }
                    if (netWorth.missingRateCurrencies.isNotEmpty()) {
                        Text(
                            text = "提示：${netWorth.missingRateCurrencies.joinToString("/")} 缺少本地汇率，暂未计入折合净资产",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f)
                        )
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { showCreateDialog = true }) {
                        Text("+ 新增账户")
                    }
                    OutlinedButton(
                        onClick = onStartTransfer,
                        enabled = accounts.size >= 2
                    ) {
                        Text("发起内部转账")
                    }
                }
                Text(
                    text = "提示：收到带银行名和 4 位卡尾号的付款提醒时，会自动为你建卡归类；也可手动提前添加。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        items(accounts, key = { it.id }) { acc ->
            val curr = CurrencySpec.of(acc.currencyCode)
            val accType = AccountType.valueOf(acc.type)
            val keywords = remember(acc.matchKeywords) { KeywordJsonCodec.decode(acc.matchKeywords) }

            Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = acc.name + if (acc.isDefault) "（默认）" else "",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${LedgerAnalytics.accountTypeDisplayName(accType)} · ${curr.displayName} (${curr.code})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = curr.formatMinor(acc.currentBalanceMinor),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (acc.currentBalanceMinor < 0L) hajimiColors.expenseText else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (keywords.isNotEmpty()) {
                        Text(
                            text = "自动匹配关键词：${keywords.joinToString(" / ")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = { calibratingAccount = acc }) {
                            Text("校准余额")
                        }
                        TextButton(onClick = { editingAccount = acc }) {
                            Text("编辑")
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(96.dp)) }
    }

    if (showCreateDialog) {
        CreateAccountDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name, type, currency, initialMinor, keywords, isDefault ->
                scope.launch {
                    runCatching {
                        repository.createAccount(
                            name = name,
                            type = type,
                            currency = currency,
                            initialBalanceMinor = initialMinor,
                            matchKeywords = keywords,
                            isDefault = isDefault
                        )
                    }.onSuccess {
                        showCreateDialog = false
                        onShowMessage("已创建账户「$name」")
                    }.onFailure {
                        onShowMessage(it.message ?: "创建账户失败")
                    }
                }
            }
        )
    }

    editingAccount?.let { target ->
        EditAccountDialog(
            account = target,
            onDismiss = { editingAccount = null },
            onSave = { name, keywords, isDefault ->
                scope.launch {
                    runCatching {
                        repository.updateAccountDetails(target.id, name, keywords, isDefault)
                    }.onSuccess {
                        editingAccount = null
                        onShowMessage("已更新账户「$name」")
                    }.onFailure {
                        onShowMessage(it.message ?: "更新失败")
                    }
                }
            }
        )
    }

    calibratingAccount?.let { target ->
        CalibrateBalanceDialog(
            account = target,
            onDismiss = { calibratingAccount = null },
            onConfirm = { newBalanceMinor ->
                scope.launch {
                    runCatching {
                        repository.calibrateAccountBalance(target.id, newBalanceMinor)
                    }.onSuccess {
                        calibratingAccount = null
                        onShowMessage("已校准「${target.name}」当前余额")
                    }.onFailure {
                        onShowMessage(it.message ?: "校准失败")
                    }
                }
            }
        )
    }
}

@Composable
private fun CreateAccountDialog(
    onDismiss: () -> Unit,
    onCreate: (String, AccountType, CurrencySpec, Long, List<String>, Boolean) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf(AccountType.DEBIT_CARD) }
    var selectedCurrency by remember { mutableStateOf(CurrencySpec.CNY) }
    var initialBalanceText by remember { mutableStateOf("0") }
    var keywordsText by remember { mutableStateOf("") }
    var isDefault by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新增账户") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("账户名称（如 招行储蓄卡 8848）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (type in AccountType.entries) {
                        FilterChip(
                            selected = selectedType == type,
                            onClick = { selectedType = type },
                            label = { Text(LedgerAnalytics.accountTypeDisplayName(type)) }
                        )
                    }
                }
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
                            label = { Text(curr.code) }
                        )
                    }
                }
                OutlinedTextField(
                    value = initialBalanceText,
                    onValueChange = { initialBalanceText = it },
                    label = { Text("当前初始余额（${selectedCurrency.code}，信用卡负债可填负数）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = keywordsText,
                    onValueChange = { keywordsText = it },
                    label = { Text("自动匹配关键词（逗号分隔，如 招行,8848）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = isDefault, onCheckedChange = { isDefault = it })
                    Text("设为默认兜底账户", style = MaterialTheme.typography.bodySmall)
                }
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = name.trim()
                    if (trimmed.isEmpty()) {
                        error = "请输入账户名称"
                        return@Button
                    }
                    val initMinor = parseSignedAmountInputToMinor(initialBalanceText, selectedCurrency)
                    if (initMinor == null) {
                        error = "请输入合法余额数字（如 0 或 5000.00 或 -1200.50）"
                        return@Button
                    }
                    val keywords = splitKeywords(keywordsText)
                    onCreate(trimmed, selectedType, selectedCurrency, initMinor, keywords, isDefault)
                }
            ) {
                Text("创建")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun EditAccountDialog(
    account: AccountWithBalanceRow,
    onDismiss: () -> Unit,
    onSave: (String, List<String>, Boolean) -> Unit
) {
    var name by remember(account.id) { mutableStateOf(account.name) }
    var keywordsText by remember(account.id) {
        mutableStateOf(KeywordJsonCodec.decode(account.matchKeywords).joinToString(", "))
    }
    var isDefault by remember(account.id) { mutableStateOf(account.isDefault) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑账户") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("账户名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = keywordsText,
                    onValueChange = { keywordsText = it },
                    label = { Text("自动匹配关键词（逗号分隔，填卡尾号4位优先级最高）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = isDefault, onCheckedChange = { isDefault = it })
                    Text("设为默认兜底账户", style = MaterialTheme.typography.bodySmall)
                }
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = name.trim()
                    if (trimmed.isEmpty()) {
                        error = "账户名称不能为空"
                        return@Button
                    }
                    onSave(trimmed, splitKeywords(keywordsText), isDefault)
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun CalibrateBalanceDialog(
    account: AccountWithBalanceRow,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit
) {
    val curr = CurrencySpec.of(account.currencyCode)
    var targetInput by remember(account.id) {
        mutableStateOf(formatMinorPlainDecimal(account.currentBalanceMinor, curr))
    }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("校准「${account.name}」余额") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "校准仅调整该账户的期初基准值，不会篡改或删除你的历史流水。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = targetInput,
                    onValueChange = { targetInput = it },
                    label = { Text("实际当前余额（${curr.code}，信用卡负债填负数）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val minor = parseSignedAmountInputToMinor(targetInput, curr)
                    if (minor == null) {
                        error = "请输入有效数字"
                        return@Button
                    }
                    onConfirm(minor)
                }
            ) {
                Text("确认校准")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

internal fun parseSignedAmountInputToMinor(raw: String, currency: CurrencySpec): Long? {
    val cleaned = raw.trim().replace(",", "")
    if (cleaned.isEmpty()) return null
    val decimal = try {
        BigDecimal(cleaned)
    } catch (_: NumberFormatException) {
        return null
    }
    val scaled = decimal.movePointRight(currency.fractionDigits)
        .setScale(0, RoundingMode.HALF_UP)
    return try {
        val minor = scaled.longValueExact()
        if (minor in -MoneyConstants.MAX_AMOUNT_MINOR..MoneyConstants.MAX_AMOUNT_MINOR) minor else null
    } catch (_: ArithmeticException) {
        null
    }
}

private fun splitKeywords(raw: String): List<String> =
    raw.split(",", "，", "/", "、", " ")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
