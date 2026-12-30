package com.hajimiledger.app.ui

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hajimiledger.app.data.AppPreferences
import com.hajimiledger.app.data.AppPreferencesStore
import com.hajimiledger.app.data.KeywordJsonCodec
import com.hajimiledger.app.data.LedgerAnalytics
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.db.AccountWithBalanceRow
import com.hajimiledger.app.ui.theme.HajimiIcons
import com.hajimiledger.app.ui.theme.LocalHajimiColors
import com.hajimiledger.app.ui.theme.tabularNums
import com.hajimiledger.core.model.AccountType
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.MoneyConstants
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.coroutines.launch

@Composable
fun AccountsScreen(
    repository: LedgerRepository,
    preferencesStore: AppPreferencesStore,
    selectedAccountId: Long?,
    onSelectAccount: (Long?) -> Unit,
    onEditTransaction: (Long) -> Unit,
    onStartTransfer: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val hajimiColors = LocalHajimiColors.current
    val prefs by preferencesStore.preferencesFlow.collectAsState(initial = AppPreferences())
    val accounts by repository.observeActiveAccountBalances().collectAsState(initial = emptyList())
    val exchangeRates by repository.observeExchangeRates().collectAsState(initial = emptyList())

    val selectedAccount = remember(accounts, selectedAccountId) {
        selectedAccountId?.let { id -> accounts.firstOrNull { it.id == id } }
    }

    if (selectedAccount != null) {
        AccountDetailView(
            account = selectedAccount,
            allAccounts = accounts,
            repository = repository,
            onBack = { onSelectAccount(null) },
            onEditTransaction = onEditTransaction,
            onShowMessage = onShowMessage,
            modifier = modifier
        )
        return
    }

    val netWorth = remember(accounts, exchangeRates) {
        LedgerAnalytics.computeNetWorthSnapshot(accounts, exchangeRates)
    }
    val assetAccounts = remember(accounts) {
        accounts.filter { !AccountType.valueOf(it.type).isLiability }
    }
    val liabilityAccounts = remember(accounts) {
        accounts.filter { AccountType.valueOf(it.type).isLiability }
    }

    var showCreateDialog by remember { mutableStateOf(false) }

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
        // Unified page header ("账户")
        item {
            if (hajimiColors.hasCustomBackground) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = cardContainerAlpha),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "账户",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            } else {
                Text(
                    text = "账户",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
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
                        text = "净资产总览",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.88f)
                    )
                    Text(
                        text = CurrencySpec.CNY.formatMinor(netWorth.netWorthCnyMinor),
                        style = MaterialTheme.typography.headlineMedium.tabularNums(),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "总资产 ${CurrencySpec.CNY.formatMinor(netWorth.totalAssetsCnyMinor)}",
                            style = MaterialTheme.typography.bodySmall.tabularNums(),
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.92f)
                        )
                        Text(
                            text = "负债/待还 ${CurrencySpec.CNY.formatMinor(netWorth.totalLiabilitiesCnyMinor)}",
                            style = MaterialTheme.typography.bodySmall.tabularNums(),
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.92f)
                        )
                    }
                    if (netWorth.missingRateCurrencies.isNotEmpty()) {
                        Text(
                            text = "提示：${netWorth.missingRateCurrencies.joinToString("/")} 缺少本地汇率，暂未计入折合净资产",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { showCreateDialog = true },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("+ 新增账户")
                }
                OutlinedButton(
                    onClick = onStartTransfer,
                    enabled = accounts.size >= 2,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("内部转账 / 还款")
                }
            }
        }

        // First-time dismissible bank card auto-discovery tip
        if (!prefs.bankDiscoveryTipDismissed) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = cardContainerAlpha)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "收到带银行名和 4 位卡尾号的付款提醒时，会自动为你建卡归类；也可手动提前添加。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                scope.launch { preferencesStore.setBankDiscoveryTipDismissed(true) }
                            },
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            Text("知道了")
                        }
                    }
                }
            }
        }

        // Asset Accounts Group
        if (assetAccounts.isNotEmpty()) {
            item {
                Text(
                    text = "资产账户",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, start = 2.dp)
                )
            }
            items(assetAccounts, key = { it.id }) { acc ->
                SlimAccountCard(
                    account = acc,
                    cardColors = cardColors,
                    onClick = { onSelectAccount(acc.id) }
                )
            }
        }

        // Liability Accounts Group (花呗, 信用卡, 信用/负债)
        if (liabilityAccounts.isNotEmpty()) {
            item {
                Text(
                    text = "负债账户",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp, start = 2.dp)
                )
            }
            items(liabilityAccounts, key = { it.id }) { acc ->
                SlimAccountCard(
                    account = acc,
                    cardColors = cardColors,
                    onClick = { onSelectAccount(acc.id) }
                )
            }
        }

        // Bottom clearance for FAB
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
}

@Composable
private fun SlimAccountCard(
    account: AccountWithBalanceRow,
    cardColors: androidx.compose.material3.CardColors,
    onClick: () -> Unit
) {
    val hajimiColors = LocalHajimiColors.current
    val curr = CurrencySpec.of(account.currencyCode)
    val accType = AccountType.valueOf(account.type)
    val brandColor = HajimiIcons.accountBrandColor(accType, account.name)
    val glyph = HajimiIcons.accountBadgeGlyph(accType, account.name)
    val balanceColor = when {
        account.currentBalanceMinor == 0L -> hajimiColors.neutralAmountText
        account.currentBalanceMinor < 0L -> hajimiColors.expenseText
        else -> MaterialTheme.colorScheme.onSurface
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
                .heightIn(min = 64.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(brandColor),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = glyph,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = account.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (account.isDefault) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = "默认",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = "${LedgerAnalytics.accountTypeDisplayName(accType)} · ${curr.displayName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = curr.formatMinor(account.currentBalanceMinor),
                style = MaterialTheme.typography.titleMedium.tabularNums(),
                fontWeight = FontWeight.Bold,
                color = balanceColor
            )
            Icon(
                imageVector = HajimiIcons.ChevronRight,
                contentDescription = "查看账户详情",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun AccountDetailView(
    account: AccountWithBalanceRow,
    allAccounts: List<AccountWithBalanceRow>,
    repository: LedgerRepository,
    onBack: () -> Unit,
    onEditTransaction: (Long) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val hajimiColors = LocalHajimiColors.current
    val curr = CurrencySpec.of(account.currencyCode)
    val accType = AccountType.valueOf(account.type)
    val keywords = remember(account.matchKeywords) { KeywordJsonCodec.decode(account.matchKeywords) }
    val accountTxs by repository.observeTransactionsByAccount(account.id).collectAsState(initial = emptyList())
    val categories by repository.observeAllCategories().collectAsState(initial = emptyList())
    val accountsById = remember(allAccounts) { allAccounts.associateBy { it.id } }
    val categoriesById = remember(categories) { categories.associateBy { it.id } }

    var showEditDialog by remember { mutableStateOf(false) }
    var showCalibrateDialog by remember { mutableStateOf(false) }

    val cardContainerAlpha = hajimiColors.cardOpacity
    val cardColors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = cardContainerAlpha)
    )

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("‹ 返回账户")
            }
            Text(
                text = account.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(HajimiIcons.accountBrandColor(accType, account.name)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = HajimiIcons.accountBadgeGlyph(accType, account.name),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (accType.isLiability) "当前待还 / 余额" else "当前余额",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = curr.formatMinor(account.currentBalanceMinor),
                                    style = MaterialTheme.typography.headlineSmall.tabularNums(),
                                    fontWeight = FontWeight.Bold,
                                    color = when {
                                        account.currentBalanceMinor == 0L -> hajimiColors.neutralAmountText
                                        account.currentBalanceMinor < 0L -> hajimiColors.expenseText
                                        else -> MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }
                        Text(
                            text = "${LedgerAnalytics.accountTypeDisplayName(accType)} · ${curr.displayName}" +
                                if (account.isDefault) " · 默认账户" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (keywords.isNotEmpty()) {
                            Text(
                                text = "自动匹配关键词：${keywords.joinToString(" / ")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { showCalibrateDialog = true },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("校准余额")
                            }
                            OutlinedButton(
                                onClick = { showEditDialog = true },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("编辑名称/关键词")
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    text = "该账户流水（${accountTxs.size} 笔）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (accountTxs.isEmpty()) {
                item {
                    Card(modifier = Modifier.fillMaxWidth(), colors = cardColors) {
                        Text(
                            text = "该账户暂无关联流水记录。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(accountTxs, key = { "acc_tx_${it.id}" }) { tx ->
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

            item { Spacer(modifier = Modifier.height(96.dp)) }
        }
    }

    if (showEditDialog) {
        EditAccountDialog(
            account = account,
            onDismiss = { showEditDialog = false },
            onSave = { name, kws, isDefault ->
                scope.launch {
                    runCatching {
                        repository.updateAccountDetails(account.id, name, kws, isDefault)
                    }.onSuccess {
                        showEditDialog = false
                        onShowMessage("已更新账户「$name」")
                    }.onFailure {
                        onShowMessage(it.message ?: "更新失败")
                    }
                }
            }
        )
    }

    if (showCalibrateDialog) {
        CalibrateBalanceDialog(
            account = account,
            onDismiss = { showCalibrateDialog = false },
            onConfirm = { newBalanceMinor ->
                scope.launch {
                    runCatching {
                        repository.calibrateAccountBalance(account.id, newBalanceMinor)
                    }.onSuccess {
                        showCalibrateDialog = false
                        onShowMessage("已校准「${account.name}」当前余额")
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
                    label = { Text("当前初始余额（负债可填负数）") },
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
                    onCreate(trimmed, selectedType, selectedCurrency, initMinor, splitKeywords(keywordsText), isDefault)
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
                    label = { Text("实际当前余额（${curr.code}，负债填负数）") },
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
