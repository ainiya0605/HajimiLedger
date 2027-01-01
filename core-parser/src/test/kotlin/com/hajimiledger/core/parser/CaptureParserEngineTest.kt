package com.hajimiledger.core.parser

import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.SourceChannel
import com.hajimiledger.core.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Comprehensive real-world sample test suite (40+ real payment, foreign AI, refund, and negative filter samples)
 * strictly verifying SPEC.md §4.1 - §4.3 & §7 Phase 3 acceptance criteria.
 */
class CaptureParserEngineTest {

    private val engine = CaptureParserEngine()
    private val baseTime = 1_767_050_000_000L

    private fun notif(pkg: String, title: String, text: String, key: String = "notif:1"): RawCaptureEvent =
        RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = pkg,
            title = title,
            text = text,
            occurredAtEpochMs = baseTime,
            sourceInstanceKey = key
        )

    private fun acc(pkg: String, title: String, text: String, session: String = "acc:1"): RawCaptureEvent =
        RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = pkg,
            title = title,
            text = text,
            occurredAtEpochMs = baseTime,
            sourceInstanceKey = session
        )

    private fun assertMatched(event: RawCaptureEvent): ParsedTransactionCandidate {
        val outcome = engine.parse(event)
        assertTrue("Expected Matched but got $outcome for: ${event.title} | ${event.text}", outcome is ParseOutcome.Matched)
        return (outcome as ParseOutcome.Matched).candidate
    }

    // ==================== 1. WeChat Pay (Accessibility + Notification) ====================

    @Test
    fun `01 WeChat accessibility scan-to-pay receipt`() {
        val c = assertMatched(
            acc(
                SupportedPackages.WECHAT,
                "微信支付",
                "支付成功\n瑞幸咖啡(国贸店)\n¥18.90\n支付方式：招商银行储蓄卡(8848)\n完成"
            )
        )
        assertEquals(TransactionType.EXPENSE, c.type)
        assertEquals(1890L, c.originalAmountMinor)
        assertEquals(CurrencySpec.CNY, c.originalCurrency)
        assertEquals("瑞幸咖啡(国贸店)", c.merchantNormalized)
        assertEquals("招商银行储蓄卡(8848)", c.accountHint)
        assertEquals(SourceChannel.WECHAT_PAY, c.sourceChannel)
    }

    @Test
    fun `02 WeChat notification voucher with trade number`() {
        val c = assertMatched(
            notif(
                SupportedPackages.WECHAT,
                "微信支付",
                "微信支付凭证：已支付¥32.50，收款方：麦当劳，支付方式：零钱，交易单号：42000019992026123001"
            )
        )
        assertEquals(TransactionType.EXPENSE, c.type)
        assertEquals(3250L, c.originalAmountMinor)
        assertEquals("麦当劳", c.merchantNormalized)
        assertEquals("WECHAT_PAY", c.externalTradeNamespace)
        assertEquals("42000019992026123001", c.externalTradeNo)
    }

    @Test
    fun `03 WeChat notification receipt with coupon prioritizes actual paid amount`() {
        val c = assertMatched(
            notif(
                SupportedPackages.WECHAT,
                "微信支付",
                "支付成功！已使用立减金5.00元，实付¥19.90，收款方：霸王茶姬"
            )
        )
        assertEquals(1990L, c.originalAmountMinor)
        assertEquals("霸王茶姬", c.merchantNormalized)
    }

    @Test
    fun `04 WeChat notification income QR receipt`() {
        val c = assertMatched(
            notif(
                SupportedPackages.WECHAT,
                "微信收款助手",
                "二维码收款到账¥88.00元"
            )
        )
        assertEquals(TransactionType.INCOME, c.type)
        assertEquals(8800L, c.originalAmountMinor)
    }

    @Test
    fun `05 WeChat notification refund`() {
        val c = assertMatched(
            notif(
                SupportedPackages.WECHAT,
                "微信支付",
                "退款成功：¥45.00已原路退回至零钱，商户：美团外卖"
            )
        )
        assertEquals(TransactionType.REFUND, c.type)
        assertEquals(4500L, c.originalAmountMinor)
        assertEquals("美团外卖", c.merchantNormalized)
    }

    @Test
    fun `06 WeChat ordinary friend chat mentioning yuan is NOT parsed`() {
        val outcome = engine.parse(
            notif(SupportedPackages.WECHAT, "小明", "明天记得带50元买奶茶")
        )
        assertTrue("Friend chat must be Unmatched, got $outcome", outcome is ParseOutcome.Unmatched)
    }

    // ==================== 2. Alipay (Accessibility + Notification) ====================

    @Test
    fun `07 Alipay accessibility payment success with Huabei`() {
        val c = assertMatched(
            acc(
                SupportedPackages.ALIPAY,
                "支付成功",
                "支付成功\n星巴克中国\n¥36.00\n付款方式：花呗\n完成"
            )
        )
        assertEquals(TransactionType.EXPENSE, c.type)
        assertEquals(3600L, c.originalAmountMinor)
        assertEquals("星巴克中国", c.merchantNormalized)
        assertEquals("花呗", c.accountHint)
        assertEquals(SourceChannel.ALIPAY, c.sourceChannel)
    }

    @Test
    fun `08 Alipay notification payment to merchant`() {
        val c = assertMatched(
            notif(
                SupportedPackages.ALIPAY,
                "支付宝通知",
                "你已成功向全家便利店付款12.80元，付款方式：余额宝"
            )
        )
        assertEquals(TransactionType.EXPENSE, c.type)
        assertEquals(1280L, c.originalAmountMinor)
        assertEquals("全家便利店", c.merchantNormalized)
        assertEquals("余额宝", c.accountHint)
    }

    @Test
    fun `09 Alipay notification transfer income`() {
        val c = assertMatched(
            notif(
                SupportedPackages.ALIPAY,
                "支付宝通知",
                "张三向你转账500.00元，已到账"
            )
        )
        assertEquals(TransactionType.INCOME, c.type)
        assertEquals(50_000L, c.originalAmountMinor)
    }

    @Test
    fun `10 Alipay notification refund`() {
        val c = assertMatched(
            notif(
                SupportedPackages.ALIPAY,
                "支付宝通知",
                "退款通知：淘宝商品退款129.00元已退回花呗"
            )
        )
        assertEquals(TransactionType.REFUND, c.type)
        assertEquals(12_900L, c.originalAmountMinor)
    }

    // ==================== 3. UnionPay & Ecommerce (Meituan / JD / PDD / Douyin) ====================

    @Test
    fun `11 UnionPay consumption notification`() {
        val c = assertMatched(
            notif(
                SupportedPackages.UNIONPAY,
                "云闪付",
                "您尾号6612银行卡在沃尔玛超市消费156.80元"
            )
        )
        assertEquals(TransactionType.EXPENSE, c.type)
        assertEquals(15_680L, c.originalAmountMinor)
        assertEquals("沃尔玛超市", c.merchantNormalized)
        assertEquals("6612", c.accountHint)
        assertEquals(SourceChannel.UNIONPAY, c.sourceChannel)
    }

    @Test
    fun `12 Meituan takeout order payment with coupon and order no`() {
        val c = assertMatched(
            notif(
                "com.sankuai.meituan.takeoutnew",
                "美团外卖",
                "订单支付成功！【塔斯汀中国汉堡】优惠8.00元，实付24.50元，订单号：MT202612300099"
            )
        )
        assertEquals(TransactionType.EXPENSE, c.type)
        assertEquals(2450L, c.originalAmountMinor)
        assertEquals("塔斯汀中国汉堡", c.merchantNormalized)
        assertEquals(SourceChannel.MEITUAN, c.sourceChannel)
        assertEquals("MEITUAN", c.externalTradeNamespace)
        assertEquals("MT202612300099", c.externalTradeNo)
    }

    @Test
    fun `13 JD payment notification`() {
        val c = assertMatched(
            notif(
                SupportedPackages.JD,
                "京东",
                "支付成功，实付¥299.00，商品：机械键盘键帽套装，订单号：JD202612308877"
            )
        )
        assertEquals(29_900L, c.originalAmountMinor)
        assertEquals(SourceChannel.JD, c.sourceChannel)
        assertEquals("JD202612308877", c.externalTradeNo)
    }

    @Test
    fun `14 PDD payment and refund notifications`() {
        val pay = assertMatched(
            notif(SupportedPackages.PDD, "拼多多", "支付成功！实付¥39.90，商品：数据线快充套装")
        )
        assertEquals(TransactionType.EXPENSE, pay.type)
        assertEquals(3990L, pay.originalAmountMinor)
        assertEquals(SourceChannel.PDD, pay.sourceChannel)

        val refund = assertMatched(
            notif(SupportedPackages.PDD, "拼多多", "退款成功，39.90元已原路退回您的付款账户")
        )
        assertEquals(TransactionType.REFUND, refund.type)
        assertEquals(3990L, refund.originalAmountMinor)
    }

    @Test
    fun `15 Douyin payment notification`() {
        val c = assertMatched(
            notif("com.ss.android.ugc.aweme", "抖音支付", "付款成功，实付¥68.00，商户：抖音商城自营店")
        )
        assertEquals(TransactionType.EXPENSE, c.type)
        assertEquals(6800L, c.originalAmountMinor)
        assertEquals(SourceChannel.DOUYIN, c.sourceChannel)
    }

    // ==================== 4. AI & Foreign Currency Payments (USD / EUR / JPY / HKD / GBP / SGD) ====================

    @Test
    fun `16 OpenAI USD charge via CMB SMS with dual confirmed CNY amount`() {
        val c = assertMatched(
            notif(
                "com.oplus.mms",
                "95555",
                "【招商银行】您尾号1234信用卡在OPENAI *CHATGPT SUBSCR消费USD20.00，折合人民币145.60元。"
            )
        )
        assertEquals(TransactionType.EXPENSE, c.type)
        assertEquals(2000L, c.originalAmountMinor)
        assertEquals(CurrencySpec.USD, c.originalCurrency)
        assertEquals(14_560L, c.bankConfirmedBaseMinor)
        assertEquals("OpenAI ChatGPT", c.merchantNormalized)
        assertEquals("招商银行(1234)", c.accountHint)
        assertEquals(SourceChannel.FOREIGN_CARD, c.sourceChannel)
    }

    @Test
    fun `17 Anthropic Claude USD charge without CNY confirmation`() {
        val c = assertMatched(
            notif(
                "com.android.mms",
                "95566",
                "【中国银行】您尾号4321卡在ANTHROPIC CLAUDE.AI消费美元20.00，当前余额充足。"
            )
        )
        assertEquals(2000L, c.originalAmountMinor)
        assertEquals(CurrencySpec.USD, c.originalCurrency)
        assertNull(c.bankConfirmedBaseMinor)
        assertEquals("Anthropic Claude", c.merchantNormalized)
        assertEquals("中国银行(4321)", c.accountHint)
    }

    @Test
    fun `18 Cursor IDE USD charge in English SMS`() {
        val c = assertMatched(
            notif(
                "com.android.mms",
                "Bank Alert",
                "Your card ending in 9012 was charged $20.00 at CURSOR AI PRO."
            )
        )
        assertEquals(TransactionType.EXPENSE, c.type)
        assertEquals(2000L, c.originalAmountMinor)
        assertEquals(CurrencySpec.USD, c.originalCurrency)
        assertEquals("Cursor", c.merchantNormalized)
        assertEquals("9012", c.accountHint)
    }

    @Test
    fun `19 AWS cloud USD charge via Bank App`() {
        val c = assertMatched(
            notif(
                "cmb.pb",
                "招商银行",
                "您尾号1234信用卡境外消费US$5.38，商户：AMAZON WEB SERVICES，入账人民币39.12元"
            )
        )
        assertEquals(538L, c.originalAmountMinor)
        assertEquals(CurrencySpec.USD, c.originalCurrency)
        assertEquals(3912L, c.bankConfirmedBaseMinor)
        assertEquals("AWS", c.merchantNormalized)
    }

    @Test
    fun `20 Google AI Cloud and GitHub Copilot foreign charges`() {
        val google = assertMatched(
            notif("com.oplus.mms", "95588", "【工商银行】尾号3344信用卡消费USD 19.99，商户：GOOGLE *GOOGLE ONE")
        )
        assertEquals("Google AI / Cloud", google.merchantNormalized)
        assertEquals(1999L, google.originalAmountMinor)

        val gh = assertMatched(
            notif("com.oplus.mms", "95588", "【工商银行】尾号3344信用卡消费$10.00，商户：GITHUB INC")
        )
        assertEquals("GitHub", gh.merchantNormalized)
        assertEquals(1000L, gh.originalAmountMinor)
    }

    @Test
    fun `21 JPY zero-decimal foreign charge`() {
        val c = assertMatched(
            notif(
                "com.android.mms",
                "95566",
                "【中国银行】您尾号5678全币种卡消费JPY 1,500，折合人民币73.00元，商户：TOKYO RAIL"
            )
        )
        assertEquals(1500L, c.originalAmountMinor)
        assertEquals(CurrencySpec.JPY, c.originalCurrency)
        assertEquals(7300L, c.bankConfirmedBaseMinor)
    }

    @Test
    fun `22 EUR, GBP, SGD, and tri-currency USD on HKD card`() {
        val eur = assertMatched(
            notif("com.android.mms", "95555", "【招商银行】尾号1234消费EUR 18.50，商户：CLOUDFLARE")
        )
        assertEquals(CurrencySpec.EUR, eur.originalCurrency)
        assertEquals(1850L, eur.originalAmountMinor)
        assertEquals("Cloudflare", eur.merchantNormalized)

        val gbp = assertMatched(
            notif("com.android.mms", "95555", "【招商银行】尾号1234消费£12.99，商户：STEAM GAMES")
        )
        assertEquals(CurrencySpec.GBP, gbp.originalCurrency)
        assertEquals(1299L, gbp.originalAmountMinor)
        assertEquals("Steam", gbp.merchantNormalized)

        val sgd = assertMatched(
            notif("com.android.mms", "95555", "【招商银行】尾号1234消费SGD 15.00，商户：APPLE.COM/BILL")
        )
        assertEquals(CurrencySpec.SGD, sgd.originalCurrency)
        assertEquals("Apple Services", sgd.merchantNormalized)

        val triHkd = assertMatched(
            notif(
                "com.android.mms",
                "95555",
                "【招商银行】尾号8899港币卡在OPENAI消费USD 20.00，折合人民币145.60元，入账HKD 156.20"
            )
        )
        assertEquals(CurrencySpec.USD, triHkd.originalCurrency)
        assertEquals(2000L, triHkd.originalAmountMinor)
        assertEquals(14_560L, triHkd.bankConfirmedBaseMinor)
        assertEquals(15_620L, triHkd.accountCurrencyConfirmedMinor)
        assertEquals("HKD", triHkd.accountCurrencyCode)
    }

    @Test
    fun `23 Foreign currency refund`() {
        val c = assertMatched(
            notif(
                "com.android.mms",
                "95555",
                "【招商银行】您尾号1234信用卡在OPENAI退款USD20.00，折合人民币145.60元"
            )
        )
        assertEquals(TransactionType.REFUND, c.type)
        assertEquals(2000L, c.originalAmountMinor)
        assertEquals(CurrencySpec.USD, c.originalCurrency)
        assertEquals(14_560L, c.bankConfirmedBaseMinor)
    }

    // ==================== 5. Domestic Chinese Bank SMS & App Notifications ====================

    @Test
    fun `24 CMB debit SMS expense ignores trailing account balance`() {
        val c = assertMatched(
            notif(
                "com.oplus.mms",
                "95555",
                "【招商银行】您账户8848于12月30日快捷支付支出人民币28.50元，商户：财付通，余额12,345.67元。"
            )
        )
        assertEquals(TransactionType.EXPENSE, c.type)
        assertEquals(2850L, c.originalAmountMinor)
        assertEquals(CurrencySpec.CNY, c.originalCurrency)
        assertEquals("财付通", c.merchantNormalized)
        assertEquals("招商银行(8848)", c.accountHint)
        assertEquals(SourceChannel.BANK_SMS, c.sourceChannel)
    }

    @Test
    fun `25 Credit card expense with 入账 phrasing is still classified as EXPENSE not INCOME`() {
        val c = assertMatched(
            notif(
                "cmb.pb",
                "招商银行",
                "您尾号1234信用卡消费人民币145.60元，已入账，摘要：境外消费"
            )
        )
        assertEquals(TransactionType.EXPENSE, c.type)
        assertEquals(14_560L, c.originalAmountMinor)
        assertEquals(SourceChannel.BANK_APP, c.sourceChannel)
    }

    @Test
    fun `26 ICBC salary income SMS`() {
        val c = assertMatched(
            notif(
                "com.android.mms",
                "95588",
                "【工商银行】您尾号7788卡12月30日代发工资收入15,000.00元，可用余额35,200.00元。"
            )
        )
        assertEquals(TransactionType.INCOME, c.type)
        assertEquals(1_500_000L, c.originalAmountMinor)
        assertEquals("工商银行(7788)", c.accountHint)
    }

    @Test
    fun `27 CCB and ABC expense and refund bank SMS`() {
        val ccb = assertMatched(
            notif("com.android.mms", "95533", "【建设银行】您尾号2233储蓄卡支取消费66.50元，对方：支付宝，余额800.00元")
        )
        assertEquals(TransactionType.EXPENSE, ccb.type)
        assertEquals(6650L, ccb.originalAmountMinor)
        assertEquals("支付宝", ccb.merchantNormalized)

        val abcRefund = assertMatched(
            notif("com.android.mms", "95599", "【农业银行】您尾号4455借记卡收到退货退款120.00元，当前余额1920.00元")
        )
        assertEquals(TransactionType.REFUND, abcRefund.type)
        assertEquals(12_000L, abcRefund.originalAmountMinor)
    }

    // ==================== 6. Negative Filters, Whitelist, and False-Positive Guards ====================

    @Test
    fun `28 Verification codes, OTPs, failed payments, and reminders are strictly blocked`() {
        val blockedSamples = listOf(
            notif("com.android.mms", "95555", "【招商银行】验证码884920，您正在支付¥299.00，切勿泄露给他人。"),
            notif("com.android.mms", "Bank", "Your OTP 654321 for USD 20.00 payment at OpenAI."),
            notif("com.android.mms", "95588", "【工商银行】动态密码123456用于快捷支付50.00元。"),
            notif(SupportedPackages.WECHAT, "微信支付", "支付失败：余额不足，未能完成¥28.50付款。"),
            notif(SupportedPackages.ALIPAY, "支付宝", "交易关闭：订单金额¥199.00待支付已超时关闭。"),
            notif("com.android.mms", "95555", "【招商银行】还款提醒：您本期账单已出，应还金额¥3,520.00，请按时还款。"),
            notif(SupportedPackages.MEITUAN_PACKAGES.first(), "美团", "领券啦！满30减15优惠券限量抢，限时特惠！"),
            notif(SupportedPackages.PDD, "拼多多", "您有10元红包待领取，快邀请好友拼单中！"),
            notif("com.android.mms", "95555", "【招商银行】异地登录提醒：您的手机银行已登录。"),
            notif(SupportedPackages.ALIPAY, "支付宝", "您有一笔¥89.00订单待付款，点击去支付。")
        )
        for (sample in blockedSamples) {
            val outcome = engine.parse(sample)
            assertTrue("Expected IgnoredByFilter for '${sample.text}', got $outcome", outcome is ParseOutcome.IgnoredByFilter)
        }
    }

    @Test
    fun `29 Word containing otp substring like laptop is NOT falsely blocked`() {
        val c = assertMatched(
            notif("com.android.mms", "Bank", "Your card ending in 1234 was charged $999.00 at LAPTOP STORE.")
        )
        assertEquals(99_900L, c.originalAmountMinor)
    }

    @Test
    fun `29b English declined, failed, insufficient funds, and cancelled payment alerts are strictly blocked`() {
        val englishBlocked = listOf(
            notif("com.android.mms", "Bank Alert", "Your card ending in 1234 purchase of $20.00 at OPENAI was declined."),
            notif("com.android.mms", "Bank Alert", "Payment failed for $20.00 charge at ANTHROPIC CLAUDE."),
            notif("com.android.mms", "Bank Alert", "Insufficient funds for USD 15.00 purchase at CURSOR."),
            notif("com.android.mms", "Bank Alert", "Your $10.00 charge at GITHUB was rejected by issuer."),
            notif("com.android.mms", "Bank Alert", "Transaction cancelled: USD 20.00 at OPENAI.")
        )
        for (sample in englishBlocked) {
            val outcome = engine.parse(sample)
            assertTrue("Expected IgnoredByFilter for '${sample.text}', got $outcome", outcome is ParseOutcome.IgnoredByFilter)
        }
    }

    @Test
    fun `30 Whitelist blocks unknown apps and non-WeChat-Alipay accessibility events`() {
        val unknownNotif = engine.parse(notif("com.example.random", "支付成功", "已支付¥100.00"))
        assertTrue(unknownNotif is ParseOutcome.IgnoredByFilter)

        // Accessibility MUST reject bank/SMS packages per SPEC.md §4.1 & §6.2
        val smsAcc = engine.parse(acc("com.android.mms", "招行", "支付成功¥100.00"))
        assertTrue(smsAcc is ParseOutcome.IgnoredByFilter)

        val bankAcc = engine.parse(acc("cmb.pb", "招行", "支付成功¥100.00"))
        assertTrue(bankAcc is ParseOutcome.IgnoredByFilter)

        // Non-bank carrier SMS with yuan amount is unmatched
        val carrierSms = engine.parse(notif("com.android.mms", "10086", "【中国移动】您本月话费消费58.00元"))
        assertTrue(carrierSms is ParseOutcome.Unmatched)
    }

    @Test
    fun `31 Multi-brand OEM SMS packages and credit-card apps parse cleanly`() {
        val multiBrandSmsPackages = listOf(
            "com.samsung.android.messaging",
            "com.hihonor.mms",
            "com.huawei.message",
            "com.miui.mms",
            "com.vivo.mms",
            "com.meizu.mms",
            "com.sonyericsson.conversations"
        )
        for (pkg in multiBrandSmsPackages) {
            val c = assertMatched(
                notif(pkg, "95555", "【招商银行】您尾号8848储蓄卡快捷支付支出25.00元，商户：美团，余额1000.00元。")
            )
            assertEquals(2_500L, c.originalAmountMinor)
            assertEquals(SourceChannel.BANK_SMS, c.sourceChannel)
        }

        // Credit card app push (e.g. PC web credit card payment with SMS disabled)
        val creditApp = assertMatched(
            notif("com.spdbccc.app", "浦大喜奔", "您尾号6677信用卡在OPENAI *CHATGPT消费USD20.00，折合人民币145.60元。")
        )
        assertEquals(CurrencySpec.USD, creditApp.originalCurrency)
        assertEquals(2_000L, creditApp.originalAmountMinor)
        assertEquals(14_560L, creditApp.bankConfirmedBaseMinor)
        assertEquals(SourceChannel.FOREIGN_CARD, creditApp.sourceChannel)
    }

    @Test
    fun `32 WeChat free bank official account alerts parse while private and group chats are rejected`() {
        // Domestic CNY alert via WeChat Bank Official Account (zero bank SMS required)
        val cnyAlert = assertMatched(
            notif(
                SupportedPackages.WECHAT,
                "招商银行",
                "交易提醒：您尾号8848储蓄卡消费支出68.00元，商户：山姆会员商店"
            )
        )
        assertEquals(6_800L, cnyAlert.originalAmountMinor)
        assertEquals(SourceChannel.BANK_APP, cnyAlert.sourceChannel)
        assertEquals("招商银行(8848)", cnyAlert.accountHint)

        // Foreign USD PC-web credit card alert via WeChat Credit Card Official Account
        val usdAlert = assertMatched(
            notif(
                SupportedPackages.WECHAT,
                "招商银行信用卡",
                "您尾号1234信用卡在OPENAI *CHATGPT消费USD20.00，折合人民币145.60元"
            )
        )
        assertEquals(CurrencySpec.USD, usdAlert.originalCurrency)
        assertEquals(2_000L, usdAlert.originalAmountMinor)
        assertEquals(14_560L, usdAlert.bankConfirmedBaseMinor)
        assertEquals(SourceChannel.FOREIGN_CARD, usdAlert.sourceChannel)

        // Ordinary friend chat mentioning bank & card tail MUST NOT match
        val friendChat = engine.parse(
            notif(SupportedPackages.WECHAT, "张三", "我招行尾号8848刚消费28.50元")
        )
        assertTrue("Private chat mentioning bank name must stay Unmatched, got $friendChat", friendChat is ParseOutcome.Unmatched)

        // Group chat with bank name in title MUST NOT match (with or without member count suffix)
        val groupChatWithCount = engine.parse(
            notif(SupportedPackages.WECHAT, "招行羊毛交流群(18)", "张三: 刚消费28.50元")
        )
        assertTrue("Group chat with bank name must stay Unmatched, got $groupChatWithCount", groupChatWithCount is ParseOutcome.Unmatched)

        val groupChatNoCount = engine.parse(
            notif(SupportedPackages.WECHAT, "招行卡友群", "尾号8848刚才消费28.50元")
        )
        assertTrue("Group chat without count suffix must stay Unmatched, got $groupChatNoCount", groupChatNoCount is ParseOutcome.Unmatched)

        // Private contact named with bank keyword MUST NOT match
        val bankManagerChat = engine.parse(
            notif(SupportedPackages.WECHAT, "招商银行客户经理小王", "您尾号8848信用卡消费28.50元")
        )
        assertTrue("Personal contact with bank name must stay Unmatched, got $bankManagerChat", bankManagerChat is ParseOutcome.Unmatched)

        // Official-looking title sending conversational text without card-tail or alert template markers MUST NOT match
        val casualChat = engine.parse(
            notif(SupportedPackages.WECHAT, "招商银行", "李四: 今天请大家喝咖啡花了28.50元")
        )
        assertTrue("Conversational message without alert template must stay Unmatched, got $casualChat", casualChat is ParseOutcome.Unmatched)

        // Exact official bank title mentioning generic "信用卡" + amount without card tail or alert header MUST NOT match
        val genericCreditCardChat = engine.parse(
            notif(SupportedPackages.WECHAT, "招商银行", "我用信用卡今天消费了28.50元")
        )
        assertTrue(
            "Casual chat mentioning '信用卡' without card-tail/alert template must stay Unmatched, got $genericCreditCardChat",
            genericCreditCardChat is ParseOutcome.Unmatched
        )
    }

    @Test
    fun `33 Zero-yuan voucher redemption receipts are filtered instead of falling back to coupon face value`() {
        val zeroSamples = listOf(
            acc(SupportedPackages.ALIPAY, "支付成功", "支付成功\n代金券抵扣¥4.50\n实付¥0.00"),
            acc(SupportedPackages.ALIPAY, "支付成功", "支付成功 ¥0.00\n原价 ¥4.50\n付款方式：工行储蓄卡(8601)"),
            acc(SupportedPackages.ALIPAY, "支付成功", "支付成功\n某某饮品店\n¥0.00\n券面值 ¥4.50"),
            notif(SupportedPackages.WECHAT, "微信支付", "微信支付凭证：已支付¥0.00，已使用立减金4.50元"),
            acc(SupportedPackages.ALIPAY, "支付成功", "支付成功 $0.00\n原价 ¥4.50"),
            notif("com.android.mms", "Bank Alert", "Your card ending in 1234 was charged $0.00 at CURSOR AI.")
        )
        for (sample in zeroSamples) {
            val outcome = engine.parse(sample)
            assertTrue("Expected IgnoredByFilter(ZERO_AMOUNT_PAYMENT) for '${sample.text}', got $outcome", outcome is ParseOutcome.IgnoredByFilter)
            assertEquals("ZERO_AMOUNT_PAYMENT", (outcome as ParseOutcome.IgnoredByFilter).reason)
        }

        // Negative guard: positive payment with zero discount or zero trailing balance MUST still match!
        val positiveWithZeroDiscount = assertMatched(
            acc(SupportedPackages.ALIPAY, "支付成功", "支付成功\n瑞幸咖啡\n¥18.90\n已优惠¥0.00")
        )
        assertEquals(1_890L, positiveWithZeroDiscount.originalAmountMinor)

        val bankWithZeroBalance = assertMatched(
            notif("com.oplus.mms", "95555", "【招商银行】您尾号8848储蓄卡快捷支付支出28.50元，余额0.00元。")
        )
        assertEquals(2_850L, bankWithZeroBalance.originalAmountMinor)
    }

    @Test
    fun `34 Alipay mini-program receipt filters UI noise merchants and skips order list tabs`() {
        val noisy = assertMatched(
            acc(
                SupportedPackages.ALIPAY,
                "支付成功",
                "开启\n南京\n支付成功 ¥4.50\n付款方式：工行储蓄卡(8601)\n去使用\n¥2.00\n¥21.11"
            )
        )
        assertEquals(450L, noisy.originalAmountMinor)
        assertEquals("支付宝", noisy.merchantNormalized)
        assertEquals("工行储蓄卡(8601)", noisy.accountHint)

        val realMerchant = assertMatched(
            acc(
                SupportedPackages.ALIPAY,
                "支付成功",
                "支付成功 ¥4.50\n霸王茶姬\n付款方式：工行储蓄卡(8601)\n立即评价"
            )
        )
        assertEquals(450L, realMerchant.originalAmountMinor)
        assertEquals("霸王茶姬", realMerchant.merchantNormalized)

        val orderListTab = engine.parse(
            acc(SupportedPackages.ALIPAY, "我的订单", "我的订单\n已付款\n¥21.11\n待收货")
        )
        assertTrue("Order list tab without strong completion header must stay Unmatched, got $orderListTab", orderListTab is ParseOutcome.Unmatched)
    }

    @Test
    fun `35 Shopping platforms Taobao, Tmall, Xianyu, Eleme, Dewu, Vipshop parse cleanly`() {
        val tb = assertMatched(
            notif(SupportedPackages.TAOBAO, "淘宝", "买家已付款：实付¥129.00，商品：机械键盘，订单号：TB202612310001")
        )
        assertEquals(TransactionType.EXPENSE, tb.type)
        assertEquals(12_900L, tb.originalAmountMinor)
        assertEquals(SourceChannel.TAOBAO, tb.sourceChannel)

        val xianyu = assertMatched(
            notif(SupportedPackages.XIANYU, "闲鱼", "交易成功，付款¥88.50，商品：二手耳机")
        )
        assertEquals(8_850L, xianyu.originalAmountMinor)
        assertEquals(SourceChannel.TAOBAO, xianyu.sourceChannel)

        val eleme = assertMatched(
            notif(SupportedPackages.ELEME, "饿了么", "订单已支付，实付¥23.80，商户：麻辣烫")
        )
        assertEquals(2_380L, eleme.originalAmountMinor)
        assertEquals(SourceChannel.ECOMMERCE, eleme.sourceChannel)

        val dewu = assertMatched(
            notif(SupportedPackages.DEWU, "得物", "已付款¥599.00，商品：运动鞋")
        )
        assertEquals(59_900L, dewu.originalAmountMinor)
        assertEquals(SourceChannel.ECOMMERCE, dewu.sourceChannel)

        val vip = assertMatched(
            notif(SupportedPackages.VIPSHOP, "唯品会", "订单消费¥199.00")
        )
        assertEquals(19_900L, vip.originalAmountMinor)
        assertEquals(SourceChannel.ECOMMERCE, vip.sourceChannel)

        val tmall = assertMatched(
            notif(SupportedPackages.TMALL, "天猫", "付款成功，实付¥329.00，商品：蓝牙耳机")
        )
        assertEquals(32_900L, tmall.originalAmountMinor)
        assertEquals(SourceChannel.TAOBAO, tmall.sourceChannel)

        val dianping = assertMatched(
            notif(SupportedPackages.DIANPING, "大众点评", "支付成功，实付¥88.00，商户：火锅店")
        )
        assertEquals(8_800L, dianping.originalAmountMinor)
        assertEquals(SourceChannel.ECOMMERCE, dianping.sourceChannel)

        val xhs = assertMatched(
            notif(SupportedPackages.XIAOHONGSHU, "小红书", "订单已支付，实付¥69.90，商品：收纳盒")
        )
        assertEquals(6_990L, xhs.originalAmountMinor)
        assertEquals(SourceChannel.ECOMMERCE, xhs.sourceChannel)
    }

    @Test
    fun `36 Outgoing transfers on WeChat, Alipay, and Bank parse as EXPENSE while incoming and friend chats stay safe`() {
        val wxAcc = assertMatched(
            acc(SupportedPackages.WECHAT, "微信转账", "已发起转账\n你已向张三转账\n¥50.00\n等待朋友确认收款\n完成")
        )
        assertEquals(TransactionType.EXPENSE, wxAcc.type)
        assertEquals(5_000L, wxAcc.originalAmountMinor)
        assertEquals("张三", wxAcc.merchantNormalized)

        val wxNotif = assertMatched(
            notif(SupportedPackages.WECHAT, "微信支付", "微信转账凭证：已发起转账¥66.00，收款人：李四")
        )
        assertEquals(TransactionType.EXPENSE, wxNotif.type)
        assertEquals(6_600L, wxNotif.originalAmountMinor)
        assertEquals("李四", wxNotif.merchantNormalized)

        // Casual friend chat mentioning transfer MUST remain Unmatched!
        val chatTransfer = engine.parse(
            notif(SupportedPackages.WECHAT, "小明", "昨天我给你转账50元收到了吗")
        )
        assertTrue("Casual friend chat mentioning transfer must remain Unmatched, got $chatTransfer", chatTransfer is ParseOutcome.Unmatched)

        val aliAcc = assertMatched(
            acc(SupportedPackages.ALIPAY, "转账成功", "转账成功\n已转给王五\n¥200.00\n付款方式：余额宝")
        )
        assertEquals(TransactionType.EXPENSE, aliAcc.type)
        assertEquals(20_000L, aliAcc.originalAmountMinor)
        assertEquals("王五", aliAcc.merchantNormalized)

        val aliNotifOut = assertMatched(
            notif(SupportedPackages.ALIPAY, "支付宝通知", "你已成功向赵六转账120.00元，付款方式：花呗")
        )
        assertEquals(TransactionType.EXPENSE, aliNotifOut.type)
        assertEquals(12_000L, aliNotifOut.originalAmountMinor)
        assertEquals("赵六", aliNotifOut.merchantNormalized)

        val aliNotifIn = assertMatched(
            notif(SupportedPackages.ALIPAY, "支付宝通知", "张三向你转账500.00元，已到账")
        )
        assertEquals(TransactionType.INCOME, aliNotifIn.type)
        assertEquals(50_000L, aliNotifIn.originalAmountMinor)

        val bankOut = assertMatched(
            notif("com.oplus.mms", "95555", "【招商银行】您尾号8848账户向李四转账300.00元，余额1200.00元。")
        )
        assertEquals(TransactionType.EXPENSE, bankOut.type)
        assertEquals(30_000L, bankOut.originalAmountMinor)

        val bankIn = assertMatched(
            notif("com.oplus.mms", "95555", "【招商银行】您尾号8848账户收到张三转账500.00元，余额1700.00元。")
        )
        assertEquals(TransactionType.INCOME, bankIn.type)
        assertEquals(50_000L, bankIn.originalAmountMinor)

        val pendingBankTransfers = listOf(
            notif("com.oplus.mms", "95555", "【招商银行】您尾号8848账户转账300.00元处理中，请稍候。"),
            notif("com.oplus.mms", "95555", "【招商银行】您尾号8848账户转账待确认，金额300.00元。"),
            notif("com.oplus.mms", "95555", "【工商银行】您尾号8601账户汇款待审核，金额500.00元。")
        )
        for (sample in pendingBankTransfers) {
            val outcome = engine.parse(sample)
            assertTrue(
                "Pending bank transfer must NOT be booked prematurely, got $outcome for ${sample.text}",
                outcome is ParseOutcome.IgnoredByFilter || outcome is ParseOutcome.Unmatched
            )
        }
    }

    @Test
    fun `37 WeChat red packet and transfer wording variants parse while casual red-packet chat stays unmatched`() {
        val redPacketAcc = assertMatched(
            acc(SupportedPackages.WECHAT, "微信红包", "红包已发出\n¥8.88\n零钱")
        )
        assertEquals(TransactionType.EXPENSE, redPacketAcc.type)
        assertEquals(888L, redPacketAcc.originalAmountMinor)
        assertEquals("微信红包", redPacketAcc.merchantNormalized)

        val redPacketNotif = assertMatched(
            notif(SupportedPackages.WECHAT, "微信支付", "微信红包凭证：已扣款¥6.66")
        )
        assertEquals(TransactionType.EXPENSE, redPacketNotif.type)
        assertEquals(666L, redPacketNotif.originalAmountMinor)

        val transferInitiate = assertMatched(
            acc(SupportedPackages.WECHAT, "微信转账", "转账已发起\n你已向张三发起转账\n待对方确认收款\n¥88.00")
        )
        assertEquals(TransactionType.EXPENSE, transferInitiate.type)
        assertEquals(8_800L, transferInitiate.originalAmountMinor)
        assertEquals("张三", transferInitiate.merchantNormalized)

        // Casual chat mentioning red packet MUST stay Unmatched!
        val casualRedPacketChat = engine.parse(
            notif(SupportedPackages.WECHAT, "小明", "[微信红包] 恭喜发财，大吉大利，记得发20元")
        )
        assertTrue("Casual red-packet chat must remain Unmatched, got $casualRedPacketChat", casualRedPacketChat is ParseOutcome.Unmatched)
    }

    @Test
    fun `38 Dual-channel Accessibility rules parse UnionPay and shopping screens while blocking product pages, banks, and SMS`() {
        val tbAcc = assertMatched(
            acc(
                SupportedPackages.TAOBAO,
                "下单成功",
                "下单成功\n买家已付款\n【机械键盘旗舰店】\n¥129.00\n订单号：TB202612310099"
            )
        )
        assertEquals(TransactionType.EXPENSE, tbAcc.type)
        assertEquals(12_900L, tbAcc.originalAmountMinor)
        assertEquals(SourceChannel.TAOBAO, tbAcc.sourceChannel)
        assertEquals(CaptureChannel.ACCESSIBILITY, tbAcc.captureChannel)

        val jdRefundAcc = assertMatched(
            acc(
                SupportedPackages.JD,
                "退款已到账",
                "退款已到账\n京东自营数码\n¥59.90\n已原路退回"
            )
        )
        assertEquals(TransactionType.REFUND, jdRefundAcc.type)
        assertEquals(5_990L, jdRefundAcc.originalAmountMinor)
        assertEquals(SourceChannel.JD, jdRefundAcc.sourceChannel)

        val pddAcc = assertMatched(
            acc(
                SupportedPackages.PDD,
                "拼多多",
                "支付成功\n商户：水果严选店\n¥18.50"
            )
        )
        assertEquals(TransactionType.EXPENSE, pddAcc.type)
        assertEquals(1_850L, pddAcc.originalAmountMinor)
        assertEquals(SourceChannel.PDD, pddAcc.sourceChannel)

        val mtAcc = assertMatched(
            acc(
                SupportedPackages.MEITUAN_PACKAGES.first(),
                "美团",
                "付款成功\n商户：瑞幸咖啡\n¥19.90"
            )
        )
        assertEquals(TransactionType.EXPENSE, mtAcc.type)
        assertEquals(1_990L, mtAcc.originalAmountMinor)
        assertEquals(SourceChannel.MEITUAN, mtAcc.sourceChannel)

        val upAcc = assertMatched(
            acc(
                SupportedPackages.UNIONPAY,
                "云闪付",
                "支付成功\n商户：星巴克\n¥36.00\n付款方式：招商银行信用卡(8848)"
            )
        )
        assertEquals(TransactionType.EXPENSE, upAcc.type)
        assertEquals(3_600L, upAcc.originalAmountMinor)
        assertEquals(SourceChannel.UNIONPAY, upAcc.sourceChannel)
        assertEquals("星巴克", upAcc.merchantNormalized)

        val upRefundAcc = assertMatched(
            acc(
                SupportedPackages.UNIONPAY,
                "云闪付",
                "已原路退回\n商户：星巴克\n¥36.00"
            )
        )
        assertEquals(TransactionType.REFUND, upRefundAcc.type)
        assertEquals(3_600L, upRefundAcc.originalAmountMinor)

        // Product / order-list screens without strong completion headers MUST NOT match on Accessibility
        val productPage = engine.parse(
            acc(SupportedPackages.TAOBAO, "商品详情", "机械键盘 实付¥129.00 已付款1000+人 立即购买")
        )
        assertTrue("Product page must stay Unmatched on Accessibility, got $productPage", productPage is ParseOutcome.Unmatched)

        val orderList = engine.parse(
            acc(SupportedPackages.JD, "我的订单", "全部订单\n已支付 ¥59.90\n待收货")
        )
        assertTrue("Order list tab must stay Unmatched on Accessibility, got $orderList", orderList is ParseOutcome.Unmatched)

        val upLoose = engine.parse(
            acc(SupportedPackages.UNIONPAY, "云闪付", "账单详情\n消费 ¥36.00")
        )
        assertTrue("UnionPay bill page without strong header must stay Unmatched, got $upLoose", upLoose is ParseOutcome.Unmatched)

        // Bank apps, SMS apps, and random packages MUST remain strictly excluded from Accessibility
        assertTrue(!SupportedPackages.ACCESSIBILITY_WHITELIST.contains("cmb.pb"))
        assertTrue(!SupportedPackages.ACCESSIBILITY_WHITELIST.contains("com.oplus.mms"))
        assertTrue(!SupportedPackages.ACCESSIBILITY_WHITELIST.contains("com.example.random"))

        val bankAcc = engine.parse(acc("cmb.pb", "招商银行", "支付成功 ¥88.00"))
        assertTrue("Bank app must stay ignored on Accessibility, got $bankAcc", bankAcc is ParseOutcome.IgnoredByFilter)

        val smsAcc = engine.parse(acc("com.oplus.mms", "95555", "【招商银行】消费88.00元"))
        assertTrue("SMS app must stay ignored on Accessibility, got $smsAcc", smsAcc is ParseOutcome.IgnoredByFilter)

        // Partial refund displaying original order "实付" MUST extract refund amount, never original order price
        val partialRefund = assertMatched(
            acc(
                SupportedPackages.TAOBAO,
                "退款成功",
                "退款成功\n原订单实付 ¥100.00\n退款金额 ¥20.00\n已原路退回"
            )
        )
        assertEquals(TransactionType.REFUND, partialRefund.type)
        assertEquals(2_000L, partialRefund.originalAmountMinor)

        val unionPayPartialRefund = assertMatched(
            acc(
                SupportedPackages.UNIONPAY,
                "云闪付",
                "退款成功\n实付 ¥88.00\n退款金额 ¥28.00\n商户：星巴克"
            )
        )
        assertEquals(TransactionType.REFUND, unionPayPartialRefund.type)
        assertEquals(2_800L, unionPayPartialRefund.originalAmountMinor)

        // Refund page with ONLY original "实付" and no explicit refund amount MUST stay Unmatched
        val ambiguousRefund = engine.parse(
            acc(
                SupportedPackages.JD,
                "退款完成",
                "退款完成\n实付 ¥100.00\n商品：无线鼠标"
            )
        )
        assertTrue("Refund page without explicit refund amount must stay Unmatched, got $ambiguousRefund", ambiguousRefund is ParseOutcome.Unmatched)

        // Zero-yuan shopping completion page with coupon face value MUST be blocked
        val zeroOrder = engine.parse(
            acc(
                SupportedPackages.TAOBAO,
                "下单成功",
                "下单成功\n优惠券抵扣 ¥15.00\n实付 ¥0.00"
            )
        )
        assertTrue("Zero-yuan shopping receipt must not book coupon face value, got $zeroOrder", zeroOrder !is ParseOutcome.Matched)

        // Foreign partial refund & zero refund boundary checks for UnionPay
        val foreignPartialRefund = assertMatched(
            acc(
                SupportedPackages.UNIONPAY,
                "云闪付",
                "退款成功\n实付 USD 50.00\n退款金额 USD 12.50\n商户：OPENAI"
            )
        )
        assertEquals(TransactionType.REFUND, foreignPartialRefund.type)
        assertEquals(CurrencySpec.USD, foreignPartialRefund.originalCurrency)
        assertEquals(1_250L, foreignPartialRefund.originalAmountMinor)

        val zeroRefund = engine.parse(
            acc(
                SupportedPackages.TAOBAO,
                "退款成功",
                "退款成功\n实付 ¥100.00\n退款金额 ¥0.00"
            )
        )
        assertTrue("Zero-yuan refund must not book original payment, got $zeroRefund", zeroRefund !is ParseOutcome.Matched)

        // PDD message center ("交易通知" + "拍照搜索" + SKU "白色" + historical refund) MUST NOT trigger on Accessibility
        val pddMsgList = engine.parse(
            acc(
                SupportedPackages.PDD,
                "交易通知",
                "拍照搜索\n交易通知\n退款成功\n白色\n¥3.60\n微信零钱"
            )
        )
        assertTrue("PDD message center must stay Unmatched on Accessibility, got $pddMsgList", pddMsgList is ParseOutcome.Unmatched)

        // Repeated identical completion headers on a history/feed screen MUST be rejected
        val pddMultiHistory = engine.parse(
            acc(
                SupportedPackages.PDD,
                "拼多多",
                "退款成功\n¥3.60\n退款成功\n¥1.00"
            )
        )
        assertTrue("Multi-card refund history must stay Unmatched on Accessibility, got $pddMultiHistory", pddMultiHistory is ParseOutcome.Unmatched)

        // Order-list tab bar screen MUST be rejected even with a strong completion line
        val orderTabs = engine.parse(
            acc(
                SupportedPackages.PDD,
                "拼多多",
                "待付款\n待发货\n待收货\n退款成功\n¥19.90"
            )
        )
        assertTrue("Order-list tab screen must not match on Accessibility, got $orderTabs", orderTabs !is ParseOutcome.Matched)

        // Genuine live PDD refund notification with "交易通知" title MUST still match
        val pddNotif = assertMatched(
            notif(
                SupportedPackages.PDD,
                "交易通知",
                "退款成功：退款金额¥3.60，已原路退回微信零钱"
            )
        )
        assertEquals(TransactionType.REFUND, pddNotif.type)
        assertEquals(360L, pddNotif.originalAmountMinor)

        // Mixed-title multi-card refund history MUST also be rejected
        val mixedHistory = engine.parse(
            acc(
                SupportedPackages.PDD,
                "拼多多",
                "退款成功\n¥3.60\n退款已到账\n¥1.00"
            )
        )
        assertTrue("Mixed-title refund history must stay Unmatched, got $mixedHistory", mixedHistory is ParseOutcome.Unmatched)

        // Genuine completion page with CTA buttons like "查看我的订单" / "申请退款/售后" still matches;
        // without an explicit merchant label, ecommerce Accessibility safely defaults to platform name.
        val liveWithCta = assertMatched(
            acc(
                SupportedPackages.TAOBAO,
                "下单成功",
                "下单成功\n小白色彩旗舰店\n¥45.00\n查看我的订单\n申请退款/售后"
            )
        )
        assertEquals(TransactionType.EXPENSE, liveWithCta.type)
        assertEquals(4_500L, liveWithCta.originalAmountMinor)
        assertEquals("淘宝", liveWithCta.merchantNormalized)

        val labeledColorMerchant = assertMatched(
            acc(
                SupportedPackages.TAOBAO,
                "下单成功",
                "下单成功\n商户：小白色彩旗舰店\n¥45.00"
            )
        )
        assertEquals("小白色彩旗舰店", labeledColorMerchant.merchantNormalized)

        // Exact PDD "聊天" tab real-world screenshot (with AND without promo banner) MUST NEVER match!
        val pddChatFull = engine.parse(
            acc(
                SupportedPackages.PDD,
                "拼多多",
                "聊天\n限时秒杀 1元专区\n仅限1件\n开心收下\n物流助手 官方\n09:41\n您的商品已存放至菜鸟驿站代收点\n交易通知 官方\n02:58\n尊敬的用户，您的3.60元退款已退款成功。\nGent的网店34\n02:14\n退款成功通知\n多多支付 官方\n02:14\n退款到账通知\n已折叠3天前的消息\n展开\n大促价¥3.52\n¥20.72\n首页\n多多视频\n领大额券\n聊天\n个人中心"
            )
        )
        assertTrue("Full PDD 聊天 tab must stay Unmatched, got $pddChatFull", pddChatFull is ParseOutcome.Unmatched)

        // Even WITHOUT "聊天" / "交易通知" / bottom tabs, inline refund text + promo banner MUST NOT grab 1元 or 3.60元
        val inlinePromoTrap = engine.parse(
            acc(
                SupportedPackages.PDD,
                "拼多多",
                "限时秒杀 1元专区\n尊敬的用户，您的3.60元退款已退款成功。"
            )
        )
        assertTrue("Inline refund + promo banner must not fall back to blind scan, got $inlinePromoTrap", inlinePromoTrap is ParseOutcome.Unmatched)

        // Even if logistics noise sits above a real explicit refund receipt, merchant MUST default to 拼多多 (never 菜鸟驿站)
        val noBlindMerchant = assertMatched(
            acc(
                SupportedPackages.PDD,
                "拼多多",
                "您的商品已存放至菜鸟驿站代收点\n退款成功\n退款金额 ¥3.60"
            )
        )
        assertEquals(TransactionType.REFUND, noBlindMerchant.type)
        assertEquals(360L, noBlindMerchant.originalAmountMinor)
        assertEquals("拼多多", noBlindMerchant.merchantNormalized)

        // Genuine completion page with a customer-service "聊天" button and a "首页" button (only 2 nav words) MUST still match
        val receiptWithChatButton = assertMatched(
            acc(
                SupportedPackages.PDD,
                "拼多多",
                "退款成功\n退款金额 ¥18.00\n聊天\n首页"
            )
        )
        assertEquals(TransactionType.REFUND, receiptWithChatButton.type)
        assertEquals(1_800L, receiptWithChatButton.originalAmountMinor)

        // Exact Alipay tap-to-pay frame 1 & frame 2 ("回首页" MUST be skipped so merchant is "超市")
        val tapFrame1 = assertMatched(
            acc(
                SupportedPackages.ALIPAY,
                "android.widget.RelativeLayout",
                "支付成功\n回首页\n超市\n￥3.00\n完成"
            )
        )
        assertEquals(TransactionType.EXPENSE, tapFrame1.type)
        assertEquals(300L, tapFrame1.originalAmountMinor)
        assertEquals("超市", tapFrame1.merchantNormalized)

        val tapFrame2 = assertMatched(
            acc(
                SupportedPackages.ALIPAY,
                "android.widget.ScrollView",
                "支付成功\n回首页\n￥3.00\n超市\n￥3.00\n付款方式\n工商银行储蓄卡(8601)\n完成"
            )
        )
        assertEquals("超市", tapFrame2.merchantNormalized)
        assertEquals("工商银行储蓄卡(8601)", tapFrame2.accountHint)

        // Own-wallet payment methods: 多多支付 / 抖音月付 / 美团月付
        val pddWallet = assertMatched(
            notif(SupportedPackages.PDD, "交易通知", "退款成功：退款金额¥3.60，已原路退回多多支付")
        )
        assertEquals("多多支付", pddWallet.accountHint)
        val douyinCredit = assertMatched(
            notif(SupportedPackages.DOUYIN_PACKAGES.first(), "抖音支付", "付款成功，实付¥29.90，付款方式：抖音月付")
        )
        assertEquals("抖音月付", douyinCredit.accountHint)
        val meituanCredit = assertMatched(
            notif(SupportedPackages.MEITUAN_PACKAGES.first(), "美团", "支付成功，实付¥18.80，美团月付")
        )
        assertEquals("美团月付", meituanCredit.accountHint)

        // Single receipt where parent & child nodes both expose "退款成功" (only 1 amount) MUST still match
        val dupNodeSingleReceipt = assertMatched(
            acc(
                SupportedPackages.PDD,
                "拼多多",
                "退款成功\n小白色彩旗舰店\n¥9.90\n退款成功"
            )
        )
        assertEquals(TransactionType.REFUND, dupNodeSingleReceipt.type)
        assertEquals(990L, dupNodeSingleReceipt.originalAmountMinor)

        // Non-terminal refund status notifications MUST be blocked so受理/到账 don't double-book
        val pendingRefunds = listOf(
            notif(SupportedPackages.PDD, "交易通知", "退款受理中，金额¥19.90，请等待商家处理"),
            notif(SupportedPackages.TAOBAO, "淘宝", "您已申请退款，退款金额¥29.00"),
            notif(SupportedPackages.JD, "京东", "退款处理中，预计1-3个工作日退回¥59.00"),
            notif(SupportedPackages.PDD, "交易通知", "退款申请已提交，金额¥12.50")
        )
        for (sample in pendingRefunds) {
            val outcome = engine.parse(sample)
            assertTrue(
                "Non-terminal refund must be blocked by CaptureFilter, got $outcome for ${sample.text}",
                outcome is ParseOutcome.IgnoredByFilter
            )
        }

        // Terminal refund mentioning prior application MUST still match
        val completedAfterApply = assertMatched(
            notif(SupportedPackages.PDD, "交易通知", "您已申请退款，现已退款成功，退款金额¥19.90")
        )
        assertEquals(TransactionType.REFUND, completedAfterApply.type)
        assertEquals(1_990L, completedAfterApply.originalAmountMinor)
    }

    @Test
    fun `v0_4_5 Alipay incoming transfer notice, bill detail signed income, and next-line recipient`() {
        // 1. Amount-less Alipay incoming transfer notification extracts sender cleanly
        val noticeSender = com.hajimiledger.core.parser.rules.AlipayIncomingTransferNotice.extractSenderIfNoAmount(
            notif(SupportedPackages.ALIPAY, "你收到1笔转账", "江海 已成功向你转了1笔钱，立即查看>>")
        )
        assertEquals("江海", noticeSender)

        // 2. Notification WITH an amount MUST return null so normal auto-booking handles it
        val noticeWithAmt = com.hajimiledger.core.parser.rules.AlipayIncomingTransferNotice.extractSenderIfNoAmount(
            notif(SupportedPackages.ALIPAY, "你收到1笔转账", "江海 已成功向你转了¥32.40")
        )
        assertNull(noticeWithAmt)

        // 3. Alipay bill-detail signed +32.40 INCOME parses with deterministic timestamp key
        val billIncome = assertMatched(
            RawCaptureEvent(
                channel = CaptureChannel.ACCESSIBILITY,
                packageName = SupportedPackages.ALIPAY,
                title = "android.widget.FrameLayout",
                text = "江海\n+32.40\n交易成功\n创建时间\n2026-12-31 23:04:22\n收款方式\n账户余额\n转账备注\n转账\n对方账户\n江海 qia***@126.com\n更多\n账单管理\n账单分类\n转账红包",
                occurredAtEpochMs = 1_767_193_462_000L,
                sourceInstanceKey = "acc:view#1"
            )
        )
        assertEquals(TransactionType.INCOME, billIncome.type)
        assertEquals(3_240L, billIncome.originalAmountMinor)
        assertEquals("江海", billIncome.merchantNormalized)
        assertTrue(billIncome.sourceInstanceKey!!.startsWith("ali_bill_in:"))

        // Repeated opening with a different window session key produces the SAME dedup key
        val billIncomeAgain = assertMatched(
            RawCaptureEvent(
                channel = CaptureChannel.ACCESSIBILITY,
                packageName = SupportedPackages.ALIPAY,
                title = "android.widget.FrameLayout",
                text = "江海\n+32.40\n交易成功\n创建时间\n2026-12-31 23:04:22\n收款方式\n账户余额\n对方账户\n江海 qia***@126.com\n账单分类\n转账红包",
                occurredAtEpochMs = 1_767_193_500_000L,
                sourceInstanceKey = "acc:view#99"
            )
        )
        assertEquals(billIncome.sourceInstanceKey, billIncomeAgain.sourceInstanceKey)

        // 4. Alipay bill-detail signed -3.00 EXPENSE remains unparsed as requested (#5 skipped)
        val billExpense = engine.parse(
            acc(
                SupportedPackages.ALIPAY,
                "android.widget.FrameLayout",
                "超市\n-3.00\n交易成功\n支付时间\n2026-12-31 15:06:47\n付款方式\n工商银行储蓄卡(8601)\n账单分类\n日用百货"
            )
        )
        assertTrue(billExpense is ParseOutcome.Unmatched)

        // 5. Alipay transfer completion page extracts next-line recipient on frame #1
        val transferOut = assertMatched(
            acc(
                SupportedPackages.ALIPAY,
                "android.widget.FrameLayout",
                "转账成功￥33.40\n转账成功\n33.40\n收款方\n小小张(**婷)\n付款方式\n工商银行储蓄卡(8601)\n完成\n回首页"
            )
        )
        assertEquals(TransactionType.EXPENSE, transferOut.type)
        assertEquals(3_340L, transferOut.originalAmountMinor)
        assertEquals("小小张(**婷)", transferOut.merchantNormalized)
        assertEquals("工商银行储蓄卡(8601)", transferOut.accountHint)

        // 6. Alipay personal chat screen with historical transfer bubble MUST be ignored
        val chatByClass = engine.parse(
            RawCaptureEvent(
                channel = CaptureChannel.ACCESSIBILITY,
                packageName = SupportedPackages.ALIPAY,
                title = "com.alipay.mobile.chatapp.ui.PersonalChatMsgActivity_",
                text = "返回\n小军\n02:15\n¥106.72\n转账给**军\n转账成功，马上通知TA",
                occurredAtEpochMs = 1_767_293_836_000L,
                windowHint = "com.alipay.mobile.chatapp.ui.PersonalChatMsgActivity_"
            )
        )
        assertTrue(chatByClass is ParseOutcome.Unmatched)

        // Even when FrameLayout is reported as title/windowHint, chat markers MUST block it
        val chatByMarkers = engine.parse(
            RawCaptureEvent(
                channel = CaptureChannel.ACCESSIBILITY,
                packageName = SupportedPackages.ALIPAY,
                title = "android.widget.FrameLayout",
                text = "返回\n小军\n资金往来记录\n聊天设置\n加为好友，转账、聊天更方便\n02:15\n¥106.72\n转账给**军\n转账",
                occurredAtEpochMs = 1_767_293_836_000L,
                windowHint = "android.widget.FrameLayout"
            )
        )
        assertTrue(chatByMarkers is ParseOutcome.Unmatched)
    }
}
