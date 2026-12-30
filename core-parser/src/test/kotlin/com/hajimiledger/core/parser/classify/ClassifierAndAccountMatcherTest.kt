package com.hajimiledger.core.parser.classify

import com.hajimiledger.core.model.AccountType
import com.hajimiledger.core.model.CategoryKind
import com.hajimiledger.core.model.SourceChannel
import com.hajimiledger.core.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassifierAndAccountMatcherTest {

    private val categories = listOf(
        CategoryDescriptor(1L, "餐饮", CategoryKind.EXPENSE),
        CategoryDescriptor(2L, "交通", CategoryKind.EXPENSE),
        CategoryDescriptor(3L, "购物", CategoryKind.EXPENSE),
        CategoryDescriptor(4L, "日用", CategoryKind.EXPENSE),
        CategoryDescriptor(5L, "娱乐", CategoryKind.EXPENSE),
        CategoryDescriptor(6L, "AI与订阅", CategoryKind.EXPENSE),
        CategoryDescriptor(7L, "医疗", CategoryKind.EXPENSE),
        CategoryDescriptor(8L, "其他支出", CategoryKind.EXPENSE),
        CategoryDescriptor(10L, "工资", CategoryKind.INCOME),
        CategoryDescriptor(11L, "收款", CategoryKind.INCOME),
        CategoryDescriptor(12L, "其他收入", CategoryKind.INCOME),
        CategoryDescriptor(20L, "退款", CategoryKind.REFUND),
        CategoryDescriptor(21L, "订阅退款", CategoryKind.REFUND)
    )

    private val accounts = listOf(
        AccountDescriptor(1L, "微信零钱", AccountType.WECHAT, listOf("微信", "零钱"), isDefault = true),
        AccountDescriptor(2L, "支付宝", AccountType.ALIPAY, listOf("支付宝", "余额宝", "花呗"), isDefault = false),
        AccountDescriptor(3L, "招商银行储蓄卡", AccountType.DEBIT_CARD, listOf("招行", "招商银行", "8848"), isDefault = false),
        AccountDescriptor(4L, "招商银行全币种卡", AccountType.CREDIT_CARD, listOf("招行", "全币种", "1234"), isDefault = false)
    )

    @Test
    fun `CategoryClassifier maps AI, dining, transit, gaming, income, refund, and fallback accurately`() {
        assertEquals(6L, CategoryClassifier.classify("OpenAI ChatGPT", "OPENAI", TransactionType.EXPENSE, emptyMap(), categories))
        assertEquals(6L, CategoryClassifier.classify("Anthropic Claude", "CLAUDE", TransactionType.EXPENSE, emptyMap(), categories))
        assertEquals(6L, CategoryClassifier.classify("Cursor", "CURSOR", TransactionType.EXPENSE, emptyMap(), categories))
        assertEquals(6L, CategoryClassifier.classify("AWS", "AMAZON WEB SERVICES", TransactionType.EXPENSE, emptyMap(), categories))
        assertEquals(1L, CategoryClassifier.classify("瑞幸咖啡", "瑞幸咖啡(国贸店)", TransactionType.EXPENSE, emptyMap(), categories))
        assertEquals(2L, CategoryClassifier.classify("滴滴出行", "滴滴打车", TransactionType.EXPENSE, emptyMap(), categories))
        assertEquals(5L, CategoryClassifier.classify("Steam", "STEAM GAMES", TransactionType.EXPENSE, emptyMap(), categories))
        assertEquals(8L, CategoryClassifier.classify("未知小店XYZ", "未知小店XYZ", TransactionType.EXPENSE, emptyMap(), categories))
        assertEquals(10L, CategoryClassifier.classify("某科技公司", "代发工资", TransactionType.INCOME, emptyMap(), categories))
        assertEquals(20L, CategoryClassifier.classify("OpenAI ChatGPT", "OPENAI", TransactionType.REFUND, emptyMap(), categories))
        assertNull(CategoryClassifier.classify("转账", "转账", TransactionType.TRANSFER, emptyMap(), categories))
    }

    @Test
    fun `CategoryClassifier prioritizes user learned rule independently per TransactionType`() {
        val rules = mapOf(
            MerchantRuleKey("OpenAI ChatGPT", TransactionType.EXPENSE) to 5L, // User prefers 娱乐 for OpenAI expense
            MerchantRuleKey("OpenAI ChatGPT", TransactionType.REFUND) to 21L  // Independent REFUND rule
        )
        assertEquals(5L, CategoryClassifier.classify("OpenAI ChatGPT", "OPENAI", TransactionType.EXPENSE, rules, categories))
        assertEquals(21L, CategoryClassifier.classify("OpenAI ChatGPT", "OPENAI", TransactionType.REFUND, rules, categories))
    }

    @Test
    fun `AccountMatcher follows SPEC priority card tail over keyword over channel default over global default`() {
        // P1: Card tail 1234 selects 全币种卡 (id 4) even though both cards share "招行" keyword
        val cardTail = AccountMatcher.match("招商银行(1234)", SourceChannel.FOREIGN_CARD, accounts)!!
        assertEquals(4L, cardTail.accountId)
        assertEquals(AccountMatchConfidence.CARD_TAIL, cardTail.confidence)

        val debitTail = AccountMatcher.match("招商银行储蓄卡(8848)", SourceChannel.WECHAT_PAY, accounts)!!
        assertEquals(3L, debitTail.accountId)
        assertEquals(AccountMatchConfidence.CARD_TAIL, debitTail.confidence)

        // P2: Payment method keyword ("花呗" -> Alipay id 2)
        val huabei = AccountMatcher.match("花呗", SourceChannel.ALIPAY, accounts)!!
        assertEquals(2L, huabei.accountId)
        assertEquals(AccountMatchConfidence.PAYMENT_METHOD_KEYWORD, huabei.confidence)

        // P3: Channel default when hint has no match
        val alipayChannel = AccountMatcher.match("未知方式", SourceChannel.ALIPAY, accounts)!!
        assertEquals(2L, alipayChannel.accountId)
        assertEquals(AccountMatchConfidence.CHANNEL_DEFAULT, alipayChannel.confidence)

        // P4: Global default fallback
        val fallback = AccountMatcher.match(null, SourceChannel.UNIONPAY, accounts)!!
        assertEquals(1L, fallback.accountId)
        assertEquals(AccountMatchConfidence.FALLBACK_DEFAULT, fallback.confidence)
        assertFalse(fallback.isAmbiguous)
    }

    @Test
    fun `AccountMatcher flags ties deterministically without silent list-order guessing`() {
        // Keyword length tie: both accounts id=3 and id=4 match "招行" (length 2) when no card tail is provided
        val reversedOrder = accounts.reversed()
        val kwTieA = AccountMatcher.match("招行消费", SourceChannel.BANK_SMS, accounts)!!
        val kwTieB = AccountMatcher.match("招行消费", SourceChannel.BANK_SMS, reversedOrder)!!
        assertTrue(kwTieA.isAmbiguous)
        assertEquals(AccountMatchConfidence.FALLBACK_DEFAULT, kwTieA.confidence)
        assertEquals(listOf(3L, 4L), kwTieA.ambiguousCandidateIds)
        assertEquals(kwTieA, kwTieB)

        // Duplicate card-tail tie: two accounts both configured with "8848"
        val dupTailAccounts = listOf(
            AccountDescriptor(10L, "储蓄卡A", AccountType.DEBIT_CARD, listOf("8848"), isDefault = false),
            AccountDescriptor(20L, "信用卡B", AccountType.CREDIT_CARD, listOf("8848"), isDefault = true)
        )
        val tailTie = AccountMatcher.match("尾号8848", SourceChannel.BANK_SMS, dupTailAccounts)!!
        assertTrue(tailTie.isAmbiguous)
        assertEquals(AccountMatchConfidence.FALLBACK_DEFAULT, tailTie.confidence)
        assertEquals(20L, tailTie.accountId) // prefers isDefault among tied candidates
        assertEquals(listOf(10L, 20L), tailTie.ambiguousCandidateIds)

        // Multiple accounts of the same channel type (e.g. two WeChat accounts) -> ambiguous & downgraded to FALLBACK_DEFAULT
        val dupChannelAccounts = listOf(
            AccountDescriptor(30L, "微信小号", AccountType.WECHAT, emptyList(), isDefault = false),
            AccountDescriptor(31L, "微信大号", AccountType.WECHAT, emptyList(), isDefault = true)
        )
        val channelTie = AccountMatcher.match(null, SourceChannel.WECHAT_PAY, dupChannelAccounts)!!
        assertTrue(channelTie.isAmbiguous)
        assertEquals(AccountMatchConfidence.FALLBACK_DEFAULT, channelTie.confidence)
        assertEquals(31L, channelTie.accountId)
        assertEquals(listOf(30L, 31L), channelTie.ambiguousCandidateIds)
    }

    @Test
    fun `CategoryClassifier returns null instead of picking arbitrary first category when standard fallback is missing`() {
        val noFallbackCategories = listOf(
            CategoryDescriptor(1L, "餐饮", CategoryKind.EXPENSE),
            CategoryDescriptor(2L, "交通", CategoryKind.EXPENSE)
        )
        assertNull(
            CategoryClassifier.classify(
                merchantNormalized = "未知杂项店",
                merchantRaw = "未知杂项店",
                transactionType = TransactionType.EXPENSE,
                userLearnedRules = emptyMap(),
                availableCategories = noFallbackCategories
            )
        )
    }

    @Test
    fun `BankCardAutoDiscovery detects debit and credit cards only when both bank name and 4-digit tail exist`() {
        val debit = BankCardAutoDiscovery.extractCardSpec(
            accountHint = "招商银行储蓄卡(8848)",
            rawTitle = "微信支付",
            rawContent = "支付方式：招商银行储蓄卡(8848)",
            sourceChannel = SourceChannel.WECHAT_PAY
        )
        assertNotNull(debit)
        assertEquals(AccountType.DEBIT_CARD, debit!!.accountType)
        assertEquals("8848", debit.cardLast4)
        assertEquals("招行储蓄卡(8848)", debit.accountName)
        assertTrue(debit.matchKeywords.containsAll(listOf("8848", "招行", "招商银行")))

        val credit = BankCardAutoDiscovery.extractCardSpec(
            accountHint = "掌上生活(1234)",
            rawTitle = "掌上生活",
            rawContent = "您尾号1234信用卡在OPENAI消费USD20.00",
            sourceChannel = SourceChannel.FOREIGN_CARD
        )
        assertNotNull(credit)
        assertEquals(AccountType.CREDIT_CARD, credit!!.accountType)
        assertEquals("1234", credit.cardLast4)
        assertEquals("招行信用卡(1234)", credit.accountName)

        // Missing card tail MUST return null (never create vague bank-only accounts)
        assertNull(
            BankCardAutoDiscovery.extractCardSpec(
                accountHint = "招商银行",
                rawTitle = "招商银行",
                rawContent = "交易提醒：支出25.00元",
                sourceChannel = SourceChannel.BANK_APP
            )
        )
        // Missing bank name MUST return null
        assertNull(
            BankCardAutoDiscovery.extractCardSpec(
                accountHint = "9999",
                rawTitle = "支付通知",
                rawContent = "尾号9999卡支出25.00元",
                sourceChannel = SourceChannel.BANK_SMS
            )
        )
    }
}
