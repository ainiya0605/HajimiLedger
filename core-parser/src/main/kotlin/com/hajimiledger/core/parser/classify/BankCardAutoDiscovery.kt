package com.hajimiledger.core.parser.classify

import com.hajimiledger.core.model.AccountType
import com.hajimiledger.core.model.SourceChannel
import com.hajimiledger.core.parser.MerchantNormalizer

data class DiscoveredBankCard(
    val bankDisplayName: String,
    val accountType: AccountType,
    val cardLast4: String,
    val accountName: String,
    val matchKeywords: List<String>
)

/**
 * Pure JVM helper that extracts a concrete bank card descriptor from a payment notification
 * so the ledger can auto-discover and create a user's bank/credit card account on first use.
 *
 * Conservative guard: requires BOTH a recognized bank canonical name AND an explicit 4-digit
 * card tail (never auto-creates vague accounts without a tail).
 */
object BankCardAutoDiscovery {

    private data class BankProfile(
        val canonicalName: String,
        val shortName: String,
        val aliases: List<String>,
        val defaultCreditHint: Boolean = false
    )

    private val BANK_PROFILES: List<BankProfile> = listOf(
        BankProfile("招商银行", "招行", listOf("招商银行", "招行")),
        BankProfile("招商银行", "招行", listOf("掌上生活"), defaultCreditHint = true),
        BankProfile("工商银行", "工行", listOf("中国工商银行", "工商银行", "工行")),
        BankProfile("工商银行", "工行", listOf("工银e生活"), defaultCreditHint = true),
        BankProfile("农业银行", "农行", listOf("中国农业银行", "农业银行", "农行")),
        BankProfile("中国银行", "中行", listOf("中国银行", "中行")),
        BankProfile("中国银行", "中行", listOf("缤纷生活"), defaultCreditHint = true),
        BankProfile("建设银行", "建行", listOf("中国建设银行", "建设银行", "建行")),
        BankProfile("交通银行", "交行", listOf("交通银行", "交行")),
        BankProfile("交通银行", "交行", listOf("买单吧"), defaultCreditHint = true),
        BankProfile("邮储银行", "邮储", listOf("邮储银行", "邮政储蓄银行")),
        BankProfile("中信银行", "中信", listOf("中信银行", "动卡空间")),
        BankProfile("浦发银行", "浦发", listOf("浦发银行", "浦大喜奔")),
        BankProfile("广发银行", "广发", listOf("广发银行", "发现精彩")),
        BankProfile("平安银行", "平安", listOf("平安口袋银行", "平安银行")),
        BankProfile("兴业银行", "兴业", listOf("兴业银行", "兴业生活")),
        BankProfile("民生银行", "民生", listOf("民生银行", "全民生活")),
        BankProfile("光大银行", "光大", listOf("光大银行", "阳光惠生活")),
        BankProfile("华夏银行", "华夏", listOf("华夏银行")),
        BankProfile("北京银行", "北京银行", listOf("北京银行")),
        BankProfile("上海银行", "上海银行", listOf("上海银行")),
        BankProfile("宁波银行", "宁波银行", listOf("宁波银行")),
        BankProfile("南京银行", "南京银行", listOf("南京银行")),
        BankProfile("微众银行", "微众银行", listOf("微众银行")),
        BankProfile("网商银行", "网商银行", listOf("网商银行"))
    )

    private val TAIL_IN_PARENS_REGEX = Regex("[（(]\\s*(\\d{4})\\s*[)）]")
    private val CREDIT_CUE_REGEX = Regex("信用卡|全币种|双币卡|贷记卡|掌上生活|动卡空间|浦大喜奔|发现精彩|买单吧|缤纷生活|阳光惠生活|兴业生活|全民生活|工银e生活|credit\\s*card", RegexOption.IGNORE_CASE)

    fun extractCardSpec(
        accountHint: String?,
        rawTitle: String,
        rawContent: String,
        sourceChannel: SourceChannel
    ): DiscoveredBankCard? {
        val hint = accountHint?.trim().orEmpty()
        val combined = "$hint\n$rawTitle\n$rawContent"

        val profile = BANK_PROFILES.firstOrNull { p ->
            p.aliases.any { alias -> hint.contains(alias) }
        } ?: BANK_PROFILES.firstOrNull { p ->
            p.aliases.any { alias -> combined.contains(alias) }
        } ?: return null

        val tail = TAIL_IN_PARENS_REGEX.find(hint)?.groupValues?.get(1)
            ?: MerchantNormalizer.extractCardLast4(hint)
            ?: MerchantNormalizer.extractCardLast4(combined)
            ?: return null

        val isCreditCard = profile.defaultCreditHint ||
            sourceChannel == SourceChannel.FOREIGN_CARD ||
            CREDIT_CUE_REGEX.containsMatchIn(combined)
        val accountType = if (isCreditCard) AccountType.CREDIT_CARD else AccountType.DEBIT_CARD
        val typeSuffix = if (isCreditCard) "信用卡" else "储蓄卡"
        val accountName = "${profile.shortName}$typeSuffix($tail)"
        val keywords = buildList {
            add(tail)
            add(profile.shortName)
            if (profile.canonicalName != profile.shortName) {
                add(profile.canonicalName)
            }
        }

        return DiscoveredBankCard(
            bankDisplayName = profile.canonicalName,
            accountType = accountType,
            cardLast4 = tail,
            accountName = accountName,
            matchKeywords = keywords
        )
    }
}
