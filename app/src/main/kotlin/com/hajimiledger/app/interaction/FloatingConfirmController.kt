package com.hajimiledger.app.interaction

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.hajimiledger.app.R
import com.hajimiledger.app.capture.FloatingConfirmPresenter
import com.hajimiledger.app.data.FloatingUserConfirmation
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.PendingCaptureDraft
import com.hajimiledger.core.model.CategoryKind
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.ReviewReason
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.classify.AccountDescriptor
import com.hajimiledger.core.parser.classify.CategoryDescriptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lightweight WindowManager TYPE_APPLICATION_OVERLAY floating confirmation popup (SPEC.md §5.1).
 * - Holds drafts in memory before persistence (never writes `transactions` until confirmed or countdown finishes).
 * - Supports FIFO queuing, configurable countdown auto-save paused immediately upon user touch,
 *   and disables auto-countdown completely for NEEDS_REVIEW / ambiguous / missing-rate drafts.
 */
class FloatingConfirmController(
    private val context: Context,
    private val repository: LedgerRepository
) : FloatingConfirmPresenter {

    private data class QueuedDraft(
        val draft: PendingCaptureDraft,
        val countdownSeconds: Int,
        val onConfirm: (FloatingUserConfirmation) -> Unit,
        val onIgnore: () -> Unit
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = ArrayDeque<QueuedDraft>()

    private var activeView: View? = null
    private var activeCountdownRunnable: Runnable? = null
    private var isShowingOrLoading: Boolean = false

    override fun enqueue(
        draft: PendingCaptureDraft,
        countdownSeconds: Int,
        onConfirm: (FloatingUserConfirmation) -> Unit,
        onIgnore: () -> Unit
    ) {
        mainHandler.post {
            queue.addLast(QueuedDraft(draft, countdownSeconds, onConfirm, onIgnore))
            if (!isShowingOrLoading) {
                showNextOnMain()
            }
        }
    }

    fun dismissAll() {
        mainHandler.post {
            queue.clear()
            isShowingOrLoading = false
            removeActiveViewOnMain()
        }
    }

    private fun showNextOnMain() {
        val next = queue.removeFirstOrNull()
        if (next == null) {
            isShowingOrLoading = false
            return
        }
        isShowingOrLoading = true
        if (!Settings.canDrawOverlays(context)) {
            // Permission revoked before overlay could show: do not silently drop; confirm immediately so it books cleanly
            next.onConfirm(
                FloatingUserConfirmation(
                    accountId = next.draft.suggestedAccountId,
                    categoryId = next.draft.suggestedCategoryId,
                    note = "",
                    userModified = false
                )
            )
            showNextOnMain()
            return
        }

        ioScope.launch {
            val accounts = repository.getActiveAccountDescriptors()
            val allCategories = repository.getAllCategoryDescriptors()
            val targetKind = when (next.draft.candidate.type) {
                TransactionType.EXPENSE -> CategoryKind.EXPENSE
                TransactionType.INCOME -> CategoryKind.INCOME
                TransactionType.REFUND -> CategoryKind.REFUND
                TransactionType.TRANSFER -> null
            }
            val categories = if (targetKind != null) {
                allCategories.filter { it.kind == targetKind }
            } else {
                emptyList()
            }
            withContext(Dispatchers.Main) {
                if (!isShowingOrLoading) return@withContext
                renderOverlayOnMain(next, accounts, categories)
            }
        }
    }

    private fun renderOverlayOnMain(
        item: QueuedDraft,
        accounts: List<AccountDescriptor>,
        categories: List<CategoryDescriptor>
    ) {
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val draft = item.draft

        var selectedAccountId = draft.suggestedAccountId
        var selectedCategoryId = draft.suggestedCategoryId
        var userModified = false
        var finished = false
        var remainingSeconds = item.countdownSeconds.coerceAtLeast(3)

        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        lateinit var saveButton: Button

        fun cancelCountdown() {
            activeCountdownRunnable?.let { mainHandler.removeCallbacks(it) }
            activeCountdownRunnable = null
            if (!finished) {
                saveButton.text = if (draft.reviewState == com.hajimiledger.core.model.ReviewState.NEEDS_REVIEW) {
                    "保留为新账单"
                } else {
                    "立即保存"
                }
            }
        }

        val root = object : LinearLayout(context) {
            override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean {
                cancelCountdown()
                return super.onInterceptTouchEvent(ev)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#E0E0E0"))
            }
            elevation = dp(10).toFloat()
        }

        // Title & Amount row
        val origAmountText = draft.candidate.originalCurrency.formatMinor(draft.candidate.originalAmountMinor)
        val amountLine = if (draft.candidate.originalCurrency == CurrencySpec.CNY) {
            origAmountText
        } else {
            val est = draft.estimatedBaseMinor?.let { CurrencySpec.CNY.formatMinor(it) } ?: "需补全汇率"
            "$origAmountText (≈$est)"
        }
        val titleView = TextView(context).apply {
            val merchantLabel = draft.candidate.merchantNormalized.ifBlank { draft.candidate.merchantRaw }
            text = context.getString(R.string.floating_summary_format, merchantLabel, amountLine)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#1C1B1F"))
        }
        root.addView(titleView)

        if (draft.disableAutoCountdown) {
            val warnReason = when {
                draft.isMissingRequiredRate -> "缺少外币汇率，请先打开应用补全后再记账"
                draft.reviewReason == ReviewReason.POSSIBLE_DUPLICATE -> "疑似与前笔同额重复，请手动确认（已关闭自动保存）"
                draft.reviewReason == ReviewReason.AMBIGUOUS_MERGE_CANDIDATE -> "发现多笔近时同额账单，请手动确认（已关闭自动保存）"
                draft.reviewReason == ReviewReason.CROSS_CURRENCY_ACCOUNT_ESTIMATED -> "跨币种账户估算扣款，请核对实付金额（已关闭自动保存）"
                draft.accountMatch.isAmbiguous -> "多个账户并列匹配，请选择正确扣款账户（已关闭自动保存）"
                else -> "请手动确认该笔账单"
            }
            val warnView = TextView(context).apply {
                text = warnReason
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(Color.parseColor("#B3261E"))
                setPadding(0, dp(4), 0, dp(4))
            }
            root.addView(warnView)
        }

        // Category quick chips
        if (categories.isNotEmpty()) {
            val catScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, dp(8), 0, dp(4))
            }
            val catRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            val catButtons = mutableListOf<Pair<Long, Button>>()
            for (cat in categories) {
                val chip = Button(context).apply {
                    text = cat.name
                    isAllCaps = false
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setOnClickListener {
                        cancelCountdown()
                        selectedCategoryId = cat.id
                        userModified = true
                        refreshChipStyles(catButtons, selectedCategoryId, dp(8))
                    }
                }
                catButtons.add(cat.id to chip)
                catRow.addView(chip, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(34)
                ).apply { marginEnd = dp(6) })
            }
            refreshChipStyles(catButtons, selectedCategoryId, dp(8))
            catScroll.addView(catRow)
            root.addView(catScroll)
        }

        // Account quick chips
        if (accounts.isNotEmpty()) {
            val accScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, dp(4), 0, dp(6))
            }
            val accRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            val accButtons = mutableListOf<Pair<Long, Button>>()
            for (acc in accounts) {
                val chip = Button(context).apply {
                    text = acc.name
                    isAllCaps = false
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setOnClickListener {
                        cancelCountdown()
                        selectedAccountId = acc.id
                        userModified = true
                        refreshChipStyles(accButtons, selectedAccountId, dp(8))
                    }
                }
                accButtons.add(acc.id to chip)
                accRow.addView(chip, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(34)
                ).apply { marginEnd = dp(6) })
            }
            refreshChipStyles(accButtons, selectedAccountId, dp(8))
            accScroll.addView(accRow)
            root.addView(accScroll)
        }

        // Note input
        val noteInput = EditText(context).apply {
            hint = "添加备注（可选）"
            inputType = InputType.TYPE_CLASS_TEXT
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#1C1B1F"))
            setOnFocusChangeListener { _, hasFocus -> if (hasFocus) cancelCountdown() }
        }
        root.addView(noteInput)

        // Action bar
        val actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(8), 0, 0)
        }

        fun finishWith(block: () -> Unit) {
            if (finished) return
            finished = true
            cancelCountdown()
            removeActiveViewOnMain()
            block()
            showNextOnMain()
        }

        val ignoreButton = Button(context).apply {
            text = "取消忽略"
            isAllCaps = false
            setOnClickListener { finishWith { item.onIgnore() } }
        }
        actionsRow.addView(ignoreButton)

        if (draft.mergeCandidateTransactionId != null) {
            val mergeButton = Button(context).apply {
                text = "合并原账单"
                isAllCaps = false
                setOnClickListener {
                    finishWith {
                        item.onConfirm(
                            FloatingUserConfirmation(
                                accountId = selectedAccountId,
                                categoryId = selectedCategoryId,
                                note = noteInput.text?.toString().orEmpty(),
                                userModified = true,
                                mergeIntoTransactionId = draft.mergeCandidateTransactionId
                            )
                        )
                    }
                }
            }
            actionsRow.addView(mergeButton)
        }

        saveButton = Button(context).apply {
            text = if (draft.disableAutoCountdown) {
                if (draft.reviewState == com.hajimiledger.core.model.ReviewState.NEEDS_REVIEW) "保留为新账单" else "立即保存"
            } else {
                context.getString(R.string.floating_save_countdown, remainingSeconds)
            }
            isAllCaps = false
            isEnabled = !draft.isMissingRequiredRate
            setOnClickListener {
                finishWith {
                    item.onConfirm(
                        FloatingUserConfirmation(
                            accountId = selectedAccountId,
                            categoryId = selectedCategoryId,
                            note = noteInput.text?.toString().orEmpty(),
                            userModified = userModified || noteInput.text?.isNotBlank() == true
                        )
                    )
                }
            }
        }
        actionsRow.addView(saveButton)
        root.addView(actionsRow)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(48)
        }

        try {
            windowManager.addView(root, params)
            activeView = root
        } catch (_: Exception) {
            // If window attachment fails (e.g. OEM restricted overlay state), gracefully persist without dropping transaction
            finishWith {
                item.onConfirm(
                    FloatingUserConfirmation(
                        accountId = selectedAccountId,
                        categoryId = selectedCategoryId,
                        note = "",
                        userModified = false
                    )
                )
            }
            return
        }

        if (!draft.disableAutoCountdown) {
            val ticker = object : Runnable {
                override fun run() {
                    if (finished) return
                    remainingSeconds -= 1
                    if (remainingSeconds <= 0) {
                        finishWith {
                            item.onConfirm(
                                FloatingUserConfirmation(
                                    accountId = selectedAccountId,
                                    categoryId = selectedCategoryId,
                                    note = noteInput.text?.toString().orEmpty(),
                                    userModified = userModified || noteInput.text?.isNotBlank() == true
                                )
                            )
                        }
                    } else {
                        saveButton.text = context.getString(R.string.floating_save_countdown, remainingSeconds)
                        mainHandler.postDelayed(this, 1_000L)
                    }
                }
            }
            activeCountdownRunnable = ticker
            mainHandler.postDelayed(ticker, 1_000L)
        }
    }

    private fun refreshChipStyles(
        chips: List<Pair<Long, Button>>,
        selectedId: Long?,
        radiusPx: Int
    ) {
        for ((id, btn) in chips) {
            val selected = id == selectedId
            btn.background = GradientDrawable().apply {
                cornerRadius = radiusPx.toFloat()
                setColor(if (selected) Color.parseColor("#6750A4") else Color.parseColor("#F3EDF7"))
            }
            btn.setTextColor(if (selected) Color.WHITE else Color.parseColor("#1D192B"))
        }
    }

    private fun removeActiveViewOnMain() {
        activeCountdownRunnable?.let { mainHandler.removeCallbacks(it) }
        activeCountdownRunnable = null
        val view = activeView ?: return
        activeView = null
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        try {
            wm.removeViewImmediate(view)
        } catch (_: Exception) {
            // View already detached
        }
    }
}
