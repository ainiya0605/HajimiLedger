package com.hajimiledger.app.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.ManualTransactionRequest
import com.hajimiledger.app.data.db.AccountWithBalanceRow
import com.hajimiledger.app.ui.theme.HajimiIcons
import com.hajimiledger.app.ui.theme.tabularNums
import com.hajimiledger.core.model.AccountType
import com.hajimiledger.core.model.CategoryKind
import com.hajimiledger.core.model.CurrencyConverter
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.MerchantNormalizer
import com.hajimiledger.core.parser.classify.CategoryDescriptor
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Rebuilt v0.2 manual bookkeeping dialog (items 5–9):
 * Amount (36sp auto-focused tabular + compact currency picker) -> Type -> 4-col Icon Category Grid
 * -> Recent-first Account picker (with fade hint & full list modal) -> Date & Time (今天/昨天/前天)
 * -> Merchant -> Note. Full type-reactive layout including TRANSFER From -> To + optional fee.
 */
@Composable
fun ManualTransactionDialog(
    repository: LedgerRepository,
    initialType: TransactionType = TransactionType.EXPENSE,
    onDismiss: () -> Unit,
    onBooked: (txId: Long, formattedAmount: String) -> Unit
) {
    val context = LocalContext.current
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
    var showCurrencyMenu by remember { mutableStateOf(false) }
    var amountInput by remember { mutableStateOf("") }
    var confirmedCnyInput by remember { mutableStateOf("") }
    var targetTransferAmountInput by remember { mutableStateOf("") }
    var transferFeeInput by remember { mutableStateOf("") }
    var selectedAccountId by remember { mutableStateOf<Long?>(null) }
    var selectedTargetAccountId by remember { mutableStateOf<Long?>(null) }
    var selectedCategoryId by remember { mutableStateOf<Long?>(null) }
    var showAllCategories by remember { mutableStateOf(false) }
    var showAccountPickerForTarget by remember { mutableStateOf<Boolean?>(null) }
    var selectedTimestampMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var merchantInput by remember { mutableStateOf("") }
    var noteInput by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    val amountFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        repository.ensureSeeded()
        val rawAccounts = repository.getActiveAccountBalances()
        val recentIds = repository.getRecentAccountIds(limit = 12)
        val recentRank = recentIds.withIndex().associate { (idx, id) -> id to idx }
        accounts = rawAccounts.sortedWith(
            compareBy<AccountWithBalanceRow> { recentRank[it.id] ?: Int.MAX_VALUE }
                .thenByDescending { it.isDefault }
                .thenBy { it.sortOrder }
        )
        categories = repository.getAllCategoryDescriptors()
        selectedAccountId = accounts.firstOrNull()?.id
        selectedTargetAccountId = accounts.firstOrNull { it.id != selectedAccountId }?.id
        selectedCategoryId = categories.firstOrNull { it.kind == CategoryKind.EXPENSE }?.id
        loaded = true
        delay(80L)
        runCatching { amountFocusRequester.requestFocus() }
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
        showAllCategories = false
        if (matchingKind == null) {
            selectedCategoryId = null
        } else if (visibleCategories.none { it.id == selectedCategoryId }) {
            selectedCategoryId = visibleCategories.firstOrNull()?.id
        }
    }

    val fromAccount = accounts.firstOrNull { it.id == selectedAccountId }
    val targetAccount = accounts.firstOrNull { it.id == selectedTargetAccountId }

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
    val isSaveEnabled = loaded &&
        !isSaving &&
        selectedAccountId != null &&
        parsedAmountMinor != null &&
        parsedAmountMinor > 0L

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

    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header (pinned)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "手动记一笔",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    TextButton(
                        enabled = !isSaving,
                        onClick = onDismiss,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("取消")
                    }
                }

                // Scrollable middle form
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {

                // 1. HUGE AMOUNT INPUT AT VERY TOP + COMPACT CURRENCY BUTTON
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clickable(enabled = selectedType != TransactionType.TRANSFER) {
                                        showCurrencyMenu = true
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = selectedCurrency.symbol + if (selectedType != TransactionType.TRANSFER) " ▾" else "",
                                        style = MaterialTheme.typography.titleMedium.tabularNums(),
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = showCurrencyMenu,
                                onDismissRequest = { showCurrencyMenu = false }
                            ) {
                                for (curr in CurrencySpec.entries) {
                                    DropdownMenuItem(
                                        text = {
                                            Text("${curr.symbol}  ${curr.displayName} (${curr.code})")
                                        },
                                        onClick = {
                                            selectedCurrency = curr
                                            showCurrencyMenu = false
                                            errorMessage = null
                                        }
                                    )
                                }
                            }
                        }

                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (amountInput.isEmpty()) {
                                Text(
                                    text = "0.00",
                                    style = MaterialTheme.typography.headlineMedium.tabularNums().copy(
                                        fontSize = 36.sp,
                                        lineHeight = 42.sp,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                )
                            }
                            BasicTextField(
                                value = amountInput,
                                onValueChange = { raw ->
                                    if (raw.matches(Regex("^\\d{0,10}(\\.\\d{0,2})?$"))) {
                                        amountInput = raw
                                        errorMessage = null
                                    }
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                textStyle = MaterialTheme.typography.headlineMedium.tabularNums().copy(
                                    fontSize = 36.sp,
                                    lineHeight = 42.sp,
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif,
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(amountFocusRequester)
                            )
                        }
                    }
                }

                // Foreign currency CNY conversion hint & optional bank-confirmed override
                if (selectedCurrency != CurrencySpec.CNY) {
                    val estHint = previewEstimatedCnyMinor?.let {
                        "估算 ≈ ${CurrencySpec.CNY.formatMinor(it)}（可填账单实付）"
                    } ?: "未设置 ${selectedCurrency.code} 汇率，请填写实付人民币"
                    Text(
                        text = estHint,
                        style = MaterialTheme.typography.bodySmall.tabularNums(),
                        color = MaterialTheme.colorScheme.primary
                    )
                    OutlinedTextField(
                        value = confirmedCnyInput,
                        onValueChange = { confirmedCnyInput = it },
                        label = { Text("实付人民币（选填，元）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // 2. TRANSACTION TYPE SELECTOR
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for ((type, label) in typeOptions) {
                        val selected = selectedType == type
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clickable {
                                    selectedType = type
                                    errorMessage = null
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            }
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 10.dp)) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }
                    }
                }

                // 3. CATEGORY 4-COLUMN ICON GRID (hidden on TRANSFER)
                if (selectedType != TransactionType.TRANSFER && visibleCategories.isNotEmpty()) {
                    Text(
                        text = when (selectedType) {
                            TransactionType.INCOME -> "收入分类"
                            TransactionType.REFUND -> "退款分类（可在明细页关联/核对原单）"
                            else -> "分类"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val displayCats = if (showAllCategories || visibleCategories.size <= 8) {
                        visibleCategories
                    } else {
                        visibleCategories.take(7)
                    }
                    val needsMoreTile = !showAllCategories && visibleCategories.size > 8
                    val gridItems: List<CategoryDescriptor?> = buildList {
                        addAll(displayCats)
                        if (needsMoreTile) add(null)
                    }
                    val rows = gridItems.chunked(4)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (rowItems in rows) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                for (cat in rowItems) {
                                    if (cat == null) {
                                        CategoryGridTile(
                                            label = "更多",
                                            glyph = "⋯",
                                            selected = false,
                                            onClick = { showAllCategories = true },
                                            modifier = Modifier.weight(1f)
                                        )
                                    } else {
                                        CategoryGridTile(
                                            label = cat.name,
                                            glyph = HajimiIcons.categoryGlyph(cat.name),
                                            selected = selectedCategoryId == cat.id,
                                            onClick = { selectedCategoryId = cat.id },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                repeat(4 - rowItems.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                // 4. ACCOUNT SECTION (type-reactive)
                if (selectedType == TransactionType.TRANSFER) {
                    Text(
                        text = "转账账户",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AccountSelectorBox(
                            caption = "转出",
                            account = fromAccount,
                            onClick = { showAccountPickerForTarget = false },
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = HajimiIcons.Swap,
                            contentDescription = "转到",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        AccountSelectorBox(
                            caption = "转入",
                            account = targetAccount,
                            onClick = { showAccountPickerForTarget = true },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (isCrossCurrencyTransfer && targetAccount != null) {
                        val targetCurr = CurrencySpec.of(targetAccount.currencyCode)
                        OutlinedTextField(
                            value = targetTransferAmountInput,
                            onValueChange = { targetTransferAmountInput = it },
                            label = { Text("实际到账（${targetCurr.code}）") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(
                        value = transferFeeInput,
                        onValueChange = { transferFeeInput = it },
                        label = { Text("手续费（选填，${selectedCurrency.code}）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    val accountLabel = when (selectedType) {
                        TransactionType.INCOME -> "收款账户"
                        TransactionType.REFUND -> "退回账户"
                        else -> "付款账户"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = accountLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "全部 ›",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable { showAccountPickerForTarget = false }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(end = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (acc in accounts) {
                                val selected = selectedAccountId == acc.id
                                FilterChip(
                                    selected = selected,
                                    onClick = { selectedAccountId = acc.id },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    label = { Text(acc.name, maxLines = 1) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                        // Right-edge fade hint signaling horizontal scrollability
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .width(28.dp)
                                .height(48.dp)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(Color.Transparent, MaterialTheme.colorScheme.surface)
                                    )
                                )
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // 5. DATE & TIME PICKER + QUICK CHIPS (今天 / 昨天 / 前天)
                val localDateTime = remember(selectedTimestampMs) {
                    Instant.ofEpochMilli(selectedTimestampMs)
                        .atZone(ZoneId.systemDefault())
                        .toLocalDateTime()
                }
                val dateLabel = remember(localDateTime) {
                    val today = LocalDate.now()
                    val timePart = localDateTime.format(DateTimeFormatter.ofPattern("HH:mm"))
                    when (localDateTime.toLocalDate()) {
                        today -> "今天 $timePart"
                        today.minusDays(1) -> "昨天 $timePart"
                        today.minusDays(2) -> "前天 $timePart"
                        else -> localDateTime.format(DateTimeFormatter.ofPattern("M月d日 HH:mm"))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clickable {
                                val current = localDateTime
                                DatePickerDialog(
                                    context,
                                    { _, year, month, dayOfMonth ->
                                        TimePickerDialog(
                                            context,
                                            { _, hour, minute ->
                                                selectedTimestampMs = LocalDateTime.of(
                                                    year, month + 1, dayOfMonth, hour, minute
                                                ).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                                            },
                                            current.hour,
                                            current.minute,
                                            true
                                        ).show()
                                    },
                                    current.year,
                                    current.monthValue - 1,
                                    current.dayOfMonth
                                ).show()
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = HajimiIcons.Calendar,
                                contentDescription = "选择日期",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = dateLabel,
                                style = MaterialTheme.typography.bodySmall.tabularNums(),
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("今天" to 0L, "昨天" to 1L, "前天" to 2L).forEach { (label, daysAgo) ->
                            val isSelected = localDateTime.toLocalDate() == LocalDate.now().minusDays(daysAgo)
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .heightIn(min = 36.dp)
                                    .clickable {
                                        val time = localDateTime.toLocalTime()
                                        val targetDate = LocalDate.now().minusDays(daysAgo)
                                        selectedTimestampMs = LocalDateTime.of(targetDate, LocalTime.of(time.hour, time.minute))
                                            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                // 6. MERCHANT & NOTE
                OutlinedTextField(
                    value = merchantInput,
                    onValueChange = { merchantInput = it },
                    label = { Text("商户 / 对象（选填）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = noteInput,
                    onValueChange = { noteInput = it },
                    label = { Text("备注（选填）") },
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

                } // end scrollable form

                // 7. PINNED SAVE BUTTON (always visible even with keyboard open; disabled when empty or zero)
                Button(
                    enabled = isSaveEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp),
                    shape = RoundedCornerShape(14.dp),
                    onClick = {
                        val origMinor = parsedAmountMinor ?: return@Button
                        val userConfirmedBaseMinor = if (selectedCurrency != CurrencySpec.CNY && confirmedCnyInput.isNotBlank()) {
                            val parsed = parseAmountInputToMinor(confirmedCnyInput, CurrencySpec.CNY)
                            if (parsed == null) {
                                errorMessage = "请输入有效的人民币折合金额"
                                return@Button
                            }
                            parsed
                        } else {
                            null
                        }
                        if (selectedType == TransactionType.TRANSFER &&
                            (selectedTargetAccountId == null || selectedTargetAccountId == selectedAccountId)
                        ) {
                            errorMessage = "请选择不同的转出与转入账户"
                            return@Button
                        }
                        val targetMinor = if (isCrossCurrencyTransfer) {
                            val targetCurr = CurrencySpec.of(targetAccount!!.currencyCode)
                            val parsed = parseAmountInputToMinor(targetTransferAmountInput, targetCurr)
                            if (parsed == null) {
                                errorMessage = "请输入有效的实际到账金额（${targetCurr.code}）"
                                return@Button
                            }
                            parsed
                        } else {
                            null
                        }
                        val feeMinor = if (selectedType == TransactionType.TRANSFER && transferFeeInput.isNotBlank()) {
                            val parsed = parseAmountInputToMinor(transferFeeInput, selectedCurrency)
                            if (parsed == null) {
                                errorMessage = "请输入有效的手续费金额"
                                return@Button
                            }
                            parsed
                        } else {
                            0L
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
                                val txId = repository.recordManualTransaction(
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
                                        occurredAtEpochMs = selectedTimestampMs,
                                        learnCategoryRule = merchantNormalized.isNotEmpty() && selectedType != TransactionType.TRANSFER
                                    )
                                )
                                // Optional transfer fee booked cleanly as a separate expense on source account
                                if (feeMinor > 0L) {
                                    val fallbackExpenseCat = categories.firstOrNull {
                                        it.kind == CategoryKind.EXPENSE && it.name == "其他支出"
                                    }?.id
                                    repository.recordManualTransaction(
                                        ManualTransactionRequest(
                                            type = TransactionType.EXPENSE,
                                            originalAmountMinor = feeMinor,
                                            originalCurrency = effectiveCurrency,
                                            accountId = selectedAccountId!!,
                                            categoryId = fallbackExpenseCat,
                                            merchantRaw = "转账手续费",
                                            merchantNormalized = "转账手续费",
                                            note = "转账 #$txId 手续费",
                                            occurredAtEpochMs = selectedTimestampMs
                                        )
                                    )
                                }
                                txId to effectiveCurrency.formatMinor(origMinor)
                            }.onSuccess { (txId, formatted) ->
                                isSaving = false
                                onBooked(txId, formatted)
                                onDismiss()
                            }.onFailure { err ->
                                isSaving = false
                                errorMessage = err.message ?: "保存失败，请检查币种汇率或账户设置"
                            }
                        }
                    }
                ) {
                    Text(
                        text = if (isSaving) "保存中…" else "保存记账",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    // Full account list modal picker (zero truncated chips!)
    showAccountPickerForTarget?.let { isTarget ->
        val candidates = if (isTarget) {
            accounts.filter { it.id != selectedAccountId }
        } else {
            accounts
        }
        AlertDialog(
            onDismissRequest = { showAccountPickerForTarget = null },
            title = { Text(if (isTarget) "选择转入账户" else "选择账户") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (acc in candidates) {
                        val accType = AccountType.valueOf(acc.type)
                        val curr = CurrencySpec.of(acc.currencyCode)
                        val selected = if (isTarget) selectedTargetAccountId == acc.id else selectedAccountId == acc.id
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (isTarget) {
                                        if (selectedTargetAccountId != acc.id) {
                                            selectedTargetAccountId = acc.id
                                            targetTransferAmountInput = ""
                                        }
                                    } else {
                                        val changed = selectedAccountId != acc.id
                                        selectedAccountId = acc.id
                                        if (selectedType == TransactionType.TRANSFER && changed) {
                                            selectedCurrency = CurrencySpec.of(acc.currencyCode)
                                            amountInput = ""
                                            confirmedCnyInput = ""
                                            targetTransferAmountInput = ""
                                            transferFeeInput = ""
                                            if (selectedTargetAccountId == acc.id) {
                                                selectedTargetAccountId = accounts.firstOrNull { it.id != acc.id }?.id
                                            }
                                        }
                                    }
                                    showAccountPickerForTarget = null
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(HajimiIcons.accountBrandColor(accType, acc.name)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = HajimiIcons.accountBadgeGlyph(accType, acc.name),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Text(acc.name, style = MaterialTheme.typography.bodyMedium)
                                }
                                Text(
                                    text = curr.formatMinor(acc.currentBalanceMinor),
                                    style = MaterialTheme.typography.labelMedium.tabularNums(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showAccountPickerForTarget = null }) { Text("关闭") }
            }
        )
    }
}

@Composable
private fun CategoryGridTile(
    label: String,
    glyph: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .heightIn(min = 58.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = glyph,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun AccountSelectorBox(
    caption: String,
    account: AccountWithBalanceRow?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .heightIn(min = 52.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = caption,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = account?.name ?: "请选择",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
