package com.hajimiledger.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.hajimiledger.core.model.AccountType

/**
 * Zero-dependency, lightweight Material-Rounded-style vector icon pack (24dp viewport).
 * Keeps APK compact while providing uniform outline/filled navigation, account, category, and tool icons.
 */
object HajimiIcons {

    private fun roundedIcon(
        name: String,
        stroke: Boolean = true,
        block: ImageVector.Builder.() -> Unit
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        block()
    }.build()

    // --- Bottom Navigation Icons (Outline + Filled) ---

    val ReceiptOutline: ImageVector by lazy {
        roundedIcon("ReceiptOutline") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6f, 3f); horizontalLineTo(18f); lineTo(18f, 21f)
                lineTo(15.5f, 19.2f); lineTo(12f, 21f); lineTo(8.5f, 19.2f); lineTo(6f, 21f); close()
                moveTo(9f, 8f); horizontalLineTo(15f)
                moveTo(9f, 12f); horizontalLineTo(15f)
                moveTo(9f, 16f); horizontalLineTo(12.5f)
            }
        }
    }

    val ReceiptFilled: ImageVector by lazy {
        roundedIcon("ReceiptFilled", stroke = false) {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6f, 3f); horizontalLineTo(18f); verticalLineTo(21f)
                lineTo(15f, 19f); lineTo(12f, 21f); lineTo(9f, 19f); lineTo(6f, 21f); close()
            }
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(9f, 8f); horizontalLineTo(15f)
                moveTo(9f, 12f); horizontalLineTo(15f)
            }
        }
    }

    val ChartOutline: ImageVector by lazy {
        roundedIcon("ChartOutline") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f); arcTo(9f, 9f, 0f, true, false, 21f, 12f)
                lineTo(12f, 12f); close()
                moveTo(15f, 3.6f); arcTo(8.5f, 8.5f, 0f, false, true, 20.4f, 9f)
                lineTo(15f, 9f); close()
            }
        }
    }

    val ChartFilled: ImageVector by lazy {
        roundedIcon("ChartFilled", stroke = false) {
            path(fill = SolidColor(Color.Black)) {
                moveTo(11f, 3f); arcTo(9f, 9f, 0f, true, false, 21f, 13f)
                lineTo(11f, 13f); close()
                moveTo(13.5f, 2.5f); arcTo(9f, 9f, 0f, false, true, 21.5f, 10.5f)
                lineTo(13.5f, 10.5f); close()
            }
        }
    }

    val WalletOutline: ImageVector by lazy {
        roundedIcon("WalletOutline") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 7f); horizontalLineTo(20f); verticalLineTo(18f); horizontalLineTo(4f); close()
                moveTo(4f, 7f); lineTo(6f, 5f); horizontalLineTo(18f)
                moveTo(15.5f, 12.5f); horizontalLineTo(18.5f)
            }
        }
    }

    val WalletFilled: ImageVector by lazy {
        roundedIcon("WalletFilled", stroke = false) {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3.5f, 6f); horizontalLineTo(20.5f); verticalLineTo(19f); horizontalLineTo(3.5f); close()
            }
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(15.5f, 12.5f); horizontalLineTo(18.5f)
            }
        }
    }

    val SettingsOutline: ImageVector by lazy {
        roundedIcon("SettingsOutline") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 8.5f); arcTo(3.5f, 3.5f, 0f, true, false, 12f, 15.5f)
                arcTo(3.5f, 3.5f, 0f, true, false, 12f, 8.5f); close()
                moveTo(12f, 3f); verticalLineTo(5.5f)
                moveTo(12f, 18.5f); verticalLineTo(21f)
                moveTo(3f, 12f); horizontalLineTo(5.5f)
                moveTo(18.5f, 12f); horizontalLineTo(21f)
                moveTo(5.6f, 5.6f); lineTo(7.4f, 7.4f)
                moveTo(16.6f, 16.6f); lineTo(18.4f, 18.4f)
                moveTo(18.4f, 5.6f); lineTo(16.6f, 7.4f)
                moveTo(7.4f, 16.6f); lineTo(5.6f, 18.4f)
            }
        }
    }

    val SettingsFilled: ImageVector by lazy {
        roundedIcon("SettingsFilled", stroke = false) {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 3f); lineTo(14.5f, 6f); lineTo(18.5f, 5.5f); lineTo(18.5f, 9.5f)
                lineTo(21f, 12f); lineTo(18.5f, 14.5f); lineTo(18.5f, 18.5f); lineTo(14.5f, 18f)
                lineTo(12f, 21f); lineTo(9.5f, 18f); lineTo(5.5f, 18.5f); lineTo(5.5f, 14.5f)
                lineTo(3f, 12f); lineTo(5.5f, 9.5f); lineTo(5.5f, 5.5f); lineTo(9.5f, 6f); close()
            }
            path(fill = SolidColor(Color.White)) {
                moveTo(12f, 8.8f); arcTo(3.2f, 3.2f, 0f, true, false, 12f, 15.2f)
                arcTo(3.2f, 3.2f, 0f, true, false, 12f, 8.8f); close()
            }
        }
    }

    // --- Common Utility Icons ---

    val Shield: ImageVector by lazy {
        roundedIcon("Shield") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f); lineTo(19f, 6f); verticalLineTo(11.5f)
                curveTo(19f, 16f, 15.8f, 19.3f, 12f, 21f)
                curveTo(8.2f, 19.3f, 5f, 16f, 5f, 11.5f)
                verticalLineTo(6f); close()
                moveTo(9f, 12f); lineTo(11f, 14f); lineTo(15f, 10f)
            }
        }
    }

    val Plus: ImageVector by lazy {
        roundedIcon("Plus") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.2f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(12f, 5f); verticalLineTo(19f)
                moveTo(5f, 12f); horizontalLineTo(19f)
            }
        }
    }

    val Lock: ImageVector by lazy {
        roundedIcon("Lock") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6f, 11f); horizontalLineTo(18f); verticalLineTo(20f); horizontalLineTo(6f); close()
                moveTo(8f, 11f); verticalLineTo(8f)
                arcTo(4f, 4f, 0f, false, true, 16f, 8f); verticalLineTo(11f)
            }
        }
    }

    val Info: ImageVector by lazy {
        roundedIcon("Info") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(12f, 3.5f); arcTo(8.5f, 8.5f, 0f, true, false, 12f, 20.5f)
                arcTo(8.5f, 8.5f, 0f, true, false, 12f, 3.5f); close()
                moveTo(12f, 11f); verticalLineTo(16f)
                moveTo(12f, 8f); verticalLineTo(8.2f)
            }
        }
    }

    val Check: ImageVector by lazy {
        roundedIcon("Check") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5f, 12.5f); lineTo(9.5f, 17f); lineTo(19f, 7.5f)
            }
        }
    }

    val ChevronRight: ImageVector by lazy {
        roundedIcon("ChevronRight") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9f, 6f); lineTo(15f, 12f); lineTo(9f, 18f)
            }
        }
    }

    val Swap: ImageVector by lazy {
        roundedIcon("Swap") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(7f, 7f); horizontalLineTo(18f); lineTo(14.5f, 3.5f)
                moveTo(17f, 17f); horizontalLineTo(6f); lineTo(9.5f, 20.5f)
            }
        }
    }

    val Calendar: ImageVector by lazy {
        roundedIcon("Calendar") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 6f); horizontalLineTo(20f); verticalLineTo(20f); horizontalLineTo(4f); close()
                moveTo(4f, 10f); horizontalLineTo(20f)
                moveTo(8f, 3.5f); verticalLineTo(6.5f)
                moveTo(16f, 3.5f); verticalLineTo(6.5f)
            }
        }
    }

    val Currency: ImageVector by lazy {
        roundedIcon("Currency") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(7f, 5f); lineTo(12f, 12f); lineTo(17f, 5f)
                moveTo(7.5f, 12f); horizontalLineTo(16.5f)
                moveTo(7.5f, 15.5f); horizontalLineTo(16.5f)
                moveTo(12f, 12f); verticalLineTo(20f)
            }
        }
    }

    val Sparkle: ImageVector by lazy {
        roundedIcon("Sparkle") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f); lineTo(14f, 10f); lineTo(21f, 12f); lineTo(14f, 14f)
                lineTo(12f, 21f); lineTo(10f, 14f); lineTo(3f, 12f); lineTo(10f, 10f); close()
            }
        }
    }

    val ListCheck: ImageVector by lazy {
        roundedIcon("ListCheck") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9f, 7f); horizontalLineTo(20f)
                moveTo(9f, 12f); horizontalLineTo(20f)
                moveTo(9f, 17f); horizontalLineTo(20f)
                moveTo(4f, 7f); lineTo(5f, 8f); lineTo(6.8f, 6f)
                moveTo(4f, 12f); lineTo(5f, 13f); lineTo(6.8f, 11f)
                moveTo(4f, 17f); lineTo(5f, 18f); lineTo(6.8f, 16f)
            }
        }
    }

    val Download: ImageVector by lazy {
        roundedIcon("Download") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 4f); verticalLineTo(15f)
                moveTo(7.5f, 10.5f); lineTo(12f, 15f); lineTo(16.5f, 10.5f)
                moveTo(4f, 19.5f); horizontalLineTo(20f)
            }
        }
    }

    val Card: ImageVector by lazy {
        roundedIcon("Card") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3f, 6f); horizontalLineTo(21f); verticalLineTo(18f); horizontalLineTo(3f); close()
                moveTo(3f, 10f); horizontalLineTo(21f)
                moveTo(6.5f, 14.5f); horizontalLineTo(10.5f)
            }
        }
    }

    val MoreGrid: ImageVector by lazy {
        roundedIcon("MoreGrid") {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 4f); horizontalLineTo(10f); verticalLineTo(10f); horizontalLineTo(4f); close()
                moveTo(14f, 4f); horizontalLineTo(20f); verticalLineTo(10f); horizontalLineTo(14f); close()
                moveTo(4f, 14f); horizontalLineTo(10f); verticalLineTo(20f); horizontalLineTo(4f); close()
                moveTo(14f, 14f); horizontalLineTo(20f); verticalLineTo(20f); horizontalLineTo(14f); close()
            }
        }
    }

    // --- Semantic Helpers for Accounts & Categories ---

    fun accountBrandColor(type: AccountType, name: String): Color = when {
        name.contains("花呗") -> Color(0xFF1677FF)
        type == AccountType.WECHAT -> Color(0xFF07C160)
        type == AccountType.ALIPAY -> Color(0xFF1677FF)
        type == AccountType.CREDIT_CARD -> Color(0xFFD9534F)
        type == AccountType.LIABILITY -> Color(0xFFE07A5F)
        type == AccountType.DEBIT_CARD -> Color(0xFF3A7D8C)
        type == AccountType.CASH -> Color(0xFFD9902B)
        else -> Color(0xFF6B7280)
    }

    fun accountBadgeGlyph(type: AccountType, name: String): String = when {
        name.contains("花呗") -> "呗"
        type == AccountType.WECHAT -> "微"
        type == AccountType.ALIPAY -> "支"
        type == AccountType.CREDIT_CARD -> "信"
        type == AccountType.LIABILITY -> "债"
        type == AccountType.DEBIT_CARD -> "卡"
        type == AccountType.CASH -> "现"
        else -> "账"
    }

    fun categoryGlyph(name: String): String = when (name) {
        "餐饮" -> "餐"
        "交通" -> "行"
        "购物" -> "购"
        "日用" -> "日"
        "娱乐" -> "乐"
        "AI与订阅" -> "AI"
        "医疗" -> "医"
        "学习" -> "学"
        "住房" -> "住"
        "人情" -> "礼"
        "工资" -> "薪"
        "红包" -> "红"
        "理财" -> "理"
        "兼职" -> "兼"
        "收款" -> "收"
        "退款" -> "退"
        else -> name.take(1).ifEmpty { "·" }
    }
}
