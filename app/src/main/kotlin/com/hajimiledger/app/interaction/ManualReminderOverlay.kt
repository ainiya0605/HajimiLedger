package com.hajimiledger.app.interaction

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.hajimiledger.app.MainActivity
import com.hajimiledger.app.data.PendingManualPrompt

/**
 * Compact non-focusable floating reminder card for unrecorded actions
 * (WeChat red packets/transfers & Alipay amount-less incoming transfers).
 * Never steals keyboard focus and never clears the Home "待补记" entry on auto-hide.
 */
class ManualReminderOverlay(
    private val context: Context,
    private val onDismissPrompt: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeView: View? = null
    private var autoHideRunnable: Runnable? = null

    fun show(prompt: PendingManualPrompt): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        mainHandler.post { renderOnMain(prompt) }
        return true
    }

    fun hide() {
        mainHandler.post { removeActiveViewOnMain() }
    }

    private fun renderOnMain(prompt: PendingManualPrompt) {
        if (!Settings.canDrawOverlays(context)) return
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        removeActiveViewOnMain()

        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FFFDF9"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#E8DDD0"))
            }
            elevation = dp(8).toFloat()
        }

        val titleView = TextView(context).apply {
            text = prompt.title
            setTextColor(Color.parseColor("#2E241C"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val detailView = TextView(context).apply {
            text = prompt.detail
            setTextColor(Color.parseColor("#6E5F52"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(4), 0, dp(10))
        }

        val buttonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val dismissBtn = Button(context).apply {
            text = "忽略"
            isAllCaps = false
            setTextColor(Color.parseColor("#6E5F52"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F3ECE2"))
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(14), dp(6), dp(14), dp(6))
            minHeight = dp(36)
            minimumHeight = dp(36)
            setOnClickListener {
                onDismissPrompt(prompt.id)
                removeActiveViewOnMain()
            }
        }
        val spacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(1))
        }
        val recordBtn = Button(context).apply {
            text = "记一笔"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#B86B3B"))
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(16), dp(6), dp(16), dp(6))
            minHeight = dp(36)
            minimumHeight = dp(36)
            setOnClickListener {
                removeActiveViewOnMain()
                val intent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra(BookingNotificationManager.EXTRA_OPEN_MANUAL_ENTRY, prompt.initialType.name)
                    putExtra(BookingNotificationManager.EXTRA_MANUAL_PROMPT_ID, prompt.id)
                    putExtra(BookingNotificationManager.EXTRA_MANUAL_ACCOUNT_KEYWORD, prompt.accountKeyword)
                    putExtra(BookingNotificationManager.EXTRA_MANUAL_MERCHANT_HINT, prompt.merchantHint)
                    putExtra(BookingNotificationManager.EXTRA_MANUAL_NOTE_HINT, prompt.noteHint)
                }
                runCatching { context.startActivity(intent) }
            }
        }
        buttonRow.addView(dismissBtn)
        buttonRow.addView(spacer)
        buttonRow.addView(recordBtn)

        root.addView(titleView)
        root.addView(detailView)
        root.addView(buttonRow)

        val params = WindowManager.LayoutParams(
            context.resources.displayMetrics.widthPixels - dp(28),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(48)
        }

        try {
            windowManager.addView(root, params)
            activeView = root
            val hideTask = Runnable { removeActiveViewOnMain() }
            autoHideRunnable = hideTask
            mainHandler.postDelayed(hideTask, AUTO_HIDE_MS)
        } catch (_: RuntimeException) {
            activeView = null
        }
    }

    private fun removeActiveViewOnMain() {
        autoHideRunnable?.let { mainHandler.removeCallbacks(it) }
        autoHideRunnable = null
        val view = activeView ?: return
        activeView = null
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        runCatching { windowManager.removeViewImmediate(view) }
    }

    companion object {
        private const val AUTO_HIDE_MS: Long = 20_000L
    }
}
