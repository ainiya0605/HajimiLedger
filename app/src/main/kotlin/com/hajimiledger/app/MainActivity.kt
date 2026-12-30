package com.hajimiledger.app

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hajimiledger.app.data.AppPreferences
import com.hajimiledger.app.interaction.BookingNotificationManager
import com.hajimiledger.app.security.AppLockManager
import com.hajimiledger.app.ui.AccountsScreen
import com.hajimiledger.app.ui.AppLockScreen
import com.hajimiledger.app.ui.LedgerHomeScreen
import com.hajimiledger.app.ui.ManualTransactionDialog
import com.hajimiledger.app.ui.SettingsScreen
import com.hajimiledger.app.ui.SettingsSubPage
import com.hajimiledger.app.ui.StatsScreen
import com.hajimiledger.app.ui.TransactionQuickEditDialog
import com.hajimiledger.app.ui.theme.HajimiIcons
import com.hajimiledger.app.ui.theme.HajimiLedgerTheme
import com.hajimiledger.core.model.TransactionType
import java.time.YearMonth
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    internal var selectedTab by mutableIntStateOf(0)
        private set
    internal var settingsSubPage by mutableStateOf(SettingsSubPage.OVERVIEW)
        private set
    internal var selectedAccountDetailId by mutableStateOf<Long?>(null)
        private set
    internal var editingTransactionId by mutableStateOf<Long?>(null)
        private set
    internal var manualEntryInitialType by mutableStateOf<TransactionType?>(null)
        private set

    private var lastStoppedAtMs: Long = 0L
    private var initialLockEvaluated: Boolean = false
    private var showScreenshotPrompt by mutableStateOf(false)
    private var currentAllowScreenshot: Boolean = false

    private val screenCaptureCallback: Any? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Activity.ScreenCaptureCallback {
                if (!currentAllowScreenshot) {
                    showScreenshotPrompt = true
                }
            }
        } else {
            null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyIntentNavigation(intent)

        val container = (application as HajimiLedgerApp).container

        setContent {
            val prefs by container.preferencesStore.preferencesFlow.collectAsState(initial = AppPreferences())
            val snackbarHostState = remember { SnackbarHostState() }
            val scope = rememberCoroutineScope()
            val lifecycleOwner = LocalLifecycleOwner.current
            var selectedMonth by remember { mutableStateOf(YearMonth.now()) }
            var isLocked by remember { mutableStateOf(false) }

            val lockActive = prefs.appLockEnabled && remember(this@MainActivity) {
                AppLockManager.isBiometricAvailable(this@MainActivity)
            }

            // Initial cold-start lock check once preferences emit an enabled lock
            LaunchedEffect(lockActive) {
                if (lockActive && !initialLockEvaluated) {
                    initialLockEvaluated = true
                    isLocked = true
                } else if (!lockActive) {
                    initialLockEvaluated = false
                    isLocked = false
                }
            }

            // Default disallow screenshots & protect recents preview until user opts in via Settings
            LaunchedEffect(prefs.allowScreenshot) {
                currentAllowScreenshot = prefs.allowScreenshot
                if (prefs.allowScreenshot) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            // Background timeout lock tracking
            DisposableEffect(lifecycleOwner, lockActive, prefs.appLockTimeoutMinutes) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_STOP -> {
                            lastStoppedAtMs = System.currentTimeMillis()
                        }
                        Lifecycle.Event.ON_START -> {
                            if (lockActive && lastStoppedAtMs > 0L) {
                                val elapsedMs = System.currentTimeMillis() - lastStoppedAtMs
                                val timeoutMs = prefs.appLockTimeoutMinutes * 60_000L
                                if (elapsedMs >= timeoutMs) {
                                    isLocked = true
                                }
                            }
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            val showToast: (String) -> Unit = { msg ->
                scope.launch {
                    snackbarHostState.showSnackbar(message = msg, duration = SnackbarDuration.Short)
                }
            }

            BackHandler(enabled = !isLocked && selectedTab == 3 && settingsSubPage != SettingsSubPage.OVERVIEW) {
                settingsSubPage = SettingsSubPage.OVERVIEW
            }
            BackHandler(enabled = !isLocked && selectedTab == 2 && selectedAccountDetailId != null) {
                selectedAccountDetailId = null
            }

            HajimiLedgerTheme(
                themeStyle = prefs.themeStyle,
                useDynamicColor = prefs.useDynamicColor
            ) {
                if (lockActive && isLocked) {
                    AppLockScreen(
                        onUnlocked = { isLocked = false }
                    )
                } else {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        containerColor = MaterialTheme.colorScheme.background,
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        floatingActionButton = {
                            if (selectedTab != 3) {
                                ExtendedFloatingActionButton(
                                    onClick = { manualEntryInitialType = TransactionType.EXPENSE },
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ) {
                                    Icon(
                                        imageVector = HajimiIcons.Plus,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("记一笔")
                                }
                            }
                        },
                        bottomBar = {
                            val navColors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surface,
                                tonalElevation = 0.dp
                            ) {
                                    NavigationBarItem(
                                        selected = selectedTab == 0,
                                        onClick = { selectedTab = 0 },
                                        icon = {
                                            Icon(
                                                imageVector = if (selectedTab == 0) HajimiIcons.ReceiptFilled else HajimiIcons.ReceiptOutline,
                                                contentDescription = "明细",
                                                modifier = Modifier.size(24.dp)
                                            )
                                        },
                                        label = { Text("明细") },
                                        colors = navColors
                                    )
                                    NavigationBarItem(
                                        selected = selectedTab == 1,
                                        onClick = { selectedTab = 1 },
                                        icon = {
                                            Icon(
                                                imageVector = if (selectedTab == 1) HajimiIcons.ChartFilled else HajimiIcons.ChartOutline,
                                                contentDescription = "统计",
                                                modifier = Modifier.size(24.dp)
                                            )
                                        },
                                        label = { Text("统计") },
                                        colors = navColors
                                    )
                                    NavigationBarItem(
                                        selected = selectedTab == 2,
                                        onClick = {
                                            selectedTab = 2
                                            selectedAccountDetailId = null
                                        },
                                        icon = {
                                            Icon(
                                                imageVector = if (selectedTab == 2) HajimiIcons.WalletFilled else HajimiIcons.WalletOutline,
                                                contentDescription = "账户",
                                                modifier = Modifier.size(24.dp)
                                            )
                                        },
                                        label = { Text("账户") },
                                        colors = navColors
                                    )
                                    NavigationBarItem(
                                        selected = selectedTab == 3,
                                        onClick = {
                                            selectedTab = 3
                                            settingsSubPage = SettingsSubPage.OVERVIEW
                                        },
                                        icon = {
                                            Icon(
                                                imageVector = if (selectedTab == 3) HajimiIcons.SettingsFilled else HajimiIcons.SettingsOutline,
                                                contentDescription = "设置",
                                                modifier = Modifier.size(24.dp)
                                            )
                                        },
                                        label = { Text("设置") },
                                        colors = navColors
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
                                    onOpenPermissions = {
                                        selectedTab = 3
                                        settingsSubPage = SettingsSubPage.PERMISSIONS
                                    },
                                    onOpenPrivacySettings = {
                                        selectedTab = 3
                                        settingsSubPage = SettingsSubPage.OVERVIEW
                                    },
                                    showScreenshotHint = !prefs.allowScreenshot && !prefs.screenshotTipDismissed,
                                    onDismissScreenshotHint = {
                                        scope.launch { container.preferencesStore.setScreenshotTipDismissed(true) }
                                    },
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
                                    preferencesStore = container.preferencesStore,
                                    selectedAccountId = selectedAccountDetailId,
                                    onSelectAccount = { selectedAccountDetailId = it },
                                    onEditTransaction = { txId -> editingTransactionId = txId },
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
                                    onBooked = { txIds, formattedAmount ->
                                        selectedMonth = YearMonth.now()
                                        scope.launch {
                                            val result = snackbarHostState.showSnackbar(
                                                message = "已记一笔 $formattedAmount",
                                                actionLabel = "撤销",
                                                duration = SnackbarDuration.Short
                                            )
                                            if (result == SnackbarResult.ActionPerformed) {
                                                runCatching {
                                                    container.repository.softDeleteTransactions(txIds)
                                                }.onSuccess {
                                                    snackbarHostState.showSnackbar(
                                                        message = "已撤销刚才的记账",
                                                        duration = SnackbarDuration.Short
                                                    )
                                                }.onFailure {
                                                    snackbarHostState.showSnackbar(
                                                        message = it.message ?: "撤销失败",
                                                        duration = SnackbarDuration.Short
                                                    )
                                                }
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

                            if (showScreenshotPrompt) {
                                AlertDialog(
                                    onDismissRequest = { showScreenshotPrompt = false },
                                    title = { Text("当前默认不允许截图") },
                                    text = {
                                        Text(
                                            text = "为保护账本隐私，默认关闭截图功能。是否前往设置开启「允许截图」？",
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    },
                                    confirmButton = {
                                        Button(
                                            onClick = {
                                                showScreenshotPrompt = false
                                                selectedTab = 3
                                                settingsSubPage = SettingsSubPage.OVERVIEW
                                            }
                                        ) {
                                            Text("去设置")
                                        }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { showScreenshotPrompt = false }) {
                                            Text("暂不")
                                        }
                                    }
                                )
                            }
                        }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val cb = screenCaptureCallback as? Activity.ScreenCaptureCallback
            if (cb != null) {
                runCatching { registerScreenCaptureCallback(mainExecutor, cb) }
            }
        }
    }

    override fun onStop() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val cb = screenCaptureCallback as? Activity.ScreenCaptureCallback
            if (cb != null) {
                runCatching { unregisterScreenCaptureCallback(cb) }
            }
        }
        super.onStop()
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
