package com.hajimiledger.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.hajimiledger.app.data.AppPreferences
import com.hajimiledger.app.interaction.BookingNotificationManager
import com.hajimiledger.app.ui.AccountsScreen
import com.hajimiledger.app.ui.LedgerHomeScreen
import com.hajimiledger.app.ui.ManualTransactionDialog
import com.hajimiledger.app.ui.SettingsScreen
import com.hajimiledger.app.ui.SettingsSubPage
import com.hajimiledger.app.ui.StatsScreen
import com.hajimiledger.app.ui.TransactionQuickEditDialog
import com.hajimiledger.app.ui.theme.HajimiLedgerTheme
import com.hajimiledger.app.ui.theme.HajimiWallpaperBox
import com.hajimiledger.core.model.TransactionType
import java.time.YearMonth
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    internal var selectedTab by mutableIntStateOf(0)
        private set
    internal var settingsSubPage by mutableStateOf(SettingsSubPage.OVERVIEW)
        private set
    internal var editingTransactionId by mutableStateOf<Long?>(null)
        private set
    internal var manualEntryInitialType by mutableStateOf<TransactionType?>(null)
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyIntentNavigation(intent)

        val container = (application as HajimiLedgerApp).container

        setContent {
            val prefs by container.preferencesStore.preferencesFlow.collectAsState(initial = AppPreferences())
            val snackbarHostState = remember { SnackbarHostState() }
            val scope = rememberCoroutineScope()
            var selectedMonth by remember { mutableStateOf(YearMonth.now()) }

            val showToast: (String) -> Unit = { msg ->
                scope.launch {
                    snackbarHostState.showSnackbar(message = msg, duration = SnackbarDuration.Short)
                }
            }

            BackHandler(enabled = selectedTab == 3 && settingsSubPage != SettingsSubPage.OVERVIEW) {
                settingsSubPage = SettingsSubPage.OVERVIEW
            }

            HajimiLedgerTheme(
                themeStyle = prefs.themeStyle,
                useDynamicColor = prefs.useDynamicColor,
                hasCustomBackground = prefs.customBackgroundPath != null
            ) {
                HajimiWallpaperBox(
                    customBackgroundPath = prefs.customBackgroundPath,
                    overlayPercent = prefs.customBackgroundOverlayPercent
                ) {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        containerColor = Color.Transparent,
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        floatingActionButton = {
                            if (selectedTab != 3) {
                                ExtendedFloatingActionButton(
                                    onClick = { manualEntryInitialType = TransactionType.EXPENSE }
                                ) {
                                    Text("+ 记一笔")
                                }
                            }
                        },
                        bottomBar = {
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surface.copy(
                                    alpha = if (prefs.customBackgroundPath != null) 0.92f else 1f
                                )
                            ) {
                                NavigationBarItem(
                                    selected = selectedTab == 0,
                                    onClick = { selectedTab = 0 },
                                    icon = { Text("☰") },
                                    label = { Text("明细") }
                                )
                                NavigationBarItem(
                                    selected = selectedTab == 1,
                                    onClick = { selectedTab = 1 },
                                    icon = { Text("◔") },
                                    label = { Text("统计") }
                                )
                                NavigationBarItem(
                                    selected = selectedTab == 2,
                                    onClick = { selectedTab = 2 },
                                    icon = { Text("▤") },
                                    label = { Text("账户") }
                                )
                                NavigationBarItem(
                                    selected = selectedTab == 3,
                                    onClick = {
                                        selectedTab = 3
                                        settingsSubPage = SettingsSubPage.OVERVIEW
                                    },
                                    icon = { Text("⚙") },
                                    label = { Text("设置") }
                                )
                            }
                        }
                    ) { innerPadding ->
                        when (selectedTab) {
                            0 -> LedgerHomeScreen(
                                repository = container.repository,
                                selectedMonth = selectedMonth,
                                onChangeMonth = { selectedMonth = it },
                                onEditTransaction = { txId -> editingTransactionId = txId },
                                onOpenManualEntry = { manualEntryInitialType = TransactionType.EXPENSE },
                                onShowMessage = showToast,
                                modifier = Modifier.padding(innerPadding)
                            )
                            1 -> StatsScreen(
                                repository = container.repository,
                                selectedMonth = selectedMonth,
                                onChangeMonth = { selectedMonth = it },
                                onEditTransaction = { txId -> editingTransactionId = txId },
                                modifier = Modifier.padding(innerPadding)
                            )
                            2 -> AccountsScreen(
                                repository = container.repository,
                                onStartTransfer = { manualEntryInitialType = TransactionType.TRANSFER },
                                onShowMessage = showToast,
                                modifier = Modifier.padding(innerPadding)
                            )
                            else -> SettingsScreen(
                                repository = container.repository,
                                preferencesStore = container.preferencesStore,
                                parserEngine = container.parserEngine,
                                orchestrator = container.captureOrchestrator,
                                notificationManager = container.bookingNotificationManager,
                                subPage = settingsSubPage,
                                onChangeSubPage = { settingsSubPage = it },
                                onEditTransaction = { txId -> editingTransactionId = txId },
                                onShowMessage = showToast,
                                modifier = Modifier.padding(innerPadding)
                            )
                        }

                        manualEntryInitialType?.let { initType ->
                            ManualTransactionDialog(
                                repository = container.repository,
                                initialType = initType,
                                onDismiss = { manualEntryInitialType = null },
                                onBooked = { txId ->
                                    selectedMonth = YearMonth.now()
                                    scope.launch {
                                        val result = snackbarHostState.showSnackbar(
                                            message = "已手动记账 #$txId",
                                            actionLabel = "修改",
                                            duration = SnackbarDuration.Short
                                        )
                                        if (result == SnackbarResult.ActionPerformed) {
                                            editingTransactionId = txId
                                        }
                                    }
                                }
                            )
                        }

                        editingTransactionId?.let { txId ->
                            TransactionQuickEditDialog(
                                transactionId = txId,
                                repository = container.repository,
                                notificationManager = container.bookingNotificationManager,
                                onDismiss = { editingTransactionId = null },
                                onSaved = showToast
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntentNavigation(intent)
    }

    private fun applyIntentNavigation(intent: Intent?) {
        if (intent == null) return
        val editTxId = intent.getLongExtra(BookingNotificationManager.EXTRA_EDIT_TRANSACTION_ID, -1L)
        if (editTxId > 0L) {
            selectedTab = 0
            editingTransactionId = editTxId
            intent.removeExtra(BookingNotificationManager.EXTRA_EDIT_TRANSACTION_ID)
            return
        }
        if (intent.getStringExtra(BookingNotificationManager.EXTRA_OPEN_TAB) ==
            BookingNotificationManager.TAB_LOGS
        ) {
            selectedTab = 3
            settingsSubPage = SettingsSubPage.LOGS_TESTBENCH
            intent.removeExtra(BookingNotificationManager.EXTRA_OPEN_TAB)
        }
    }
}
