package com.hajimiledger.core.parser

/**
 * Cleans raw merchant strings and normalizes well-known overseas / AI subscription descriptors
 * into consistent, human-readable merchant names for deduplication and category learning.
 */
object MerchantNormalizer {

    val GENERIC_MERCHANTS: Set<String> = setOf(
        "财付通",
        "支付宝",
        "微信支付",
        "云闪付",
        "境外消费",
        "境外交易",
        "银联",
        "网联",
        "快捷支付",
        "淘宝",
        "天猫",
        "闲鱼",
        "京东",
        "拼多多",
        "美团",
        "饿了么",
        "抖音",
        "大众点评",
        "得物",
        "小红书",
        "唯品会",
        "电商消费"
    )

    private val OVERSEAS_ALIAS_RULES: List<Pair<Regex, String>> = listOf(
        Regex("OPENAI|CHATGPT", RegexOption.IGNORE_CASE) to "OpenAI ChatGPT",
        Regex("ANTHROPIC|CLAUDE\\.AI|\\bCLAUDE\\b", RegexOption.IGNORE_CASE) to "Anthropic Claude",
        Regex("\\bCURSOR\\b|ANYSPEHERE|ANYSPHERE", RegexOption.IGNORE_CASE) to "Cursor",
        Regex("GOOGLE\\s*\\*?(GEMINI|ONE|CLOUD|AI|STORAGE)", RegexOption.IGNORE_CASE) to "Google AI / Cloud",
        Regex("AMAZON\\s+WEB\\s+SERVICES|\\bAWS\\b", RegexOption.IGNORE_CASE) to "AWS",
        Regex("\\bGITHUB\\b", RegexOption.IGNORE_CASE) to "GitHub",
        Regex("\\bCLOUDFLARE\\b", RegexOption.IGNORE_CASE) to "Cloudflare",
        Regex("APPLE\\.COM/BILL|APPLE\\s+SERVICES|ITUNES\\.COM", RegexOption.IGNORE_CASE) to "Apple Services",
        Regex("STEAM\\s*GAMES?|STEAMPOWERED|\\bSTEAM\\b", RegexOption.IGNORE_CASE) to "Steam",
        Regex("MIDJOURNEY", RegexOption.IGNORE_CASE) to "Midjourney",
        Regex("PERPLEXITY", RegexOption.IGNORE_CASE) to "Perplexity",
        Regex("DEEPSEEK", RegexOption.IGNORE_CASE) to "DeepSeek",
        Regex("\\bVERCEL\\b", RegexOption.IGNORE_CASE) to "Vercel",
        Regex("NETFLIX", RegexOption.IGNORE_CASE) to "Netflix",
        Regex("SPOTIFY", RegexOption.IGNORE_CASE) to "Spotify",
        Regex("NOTION", RegexOption.IGNORE_CASE) to "Notion"
    )

    private val PREFIX_CLEAN_REGEX = Regex(
        "^(收款方|商户名称|商户|对方|付款给|向|在|消费-|POS消费-|网上支付-|快捷支付-|财付通-|支付宝-)[:：\\s-]*"
    )
    private val TRAILING_NOISE_REGEX = Regex("[。，,;；!！?？]+$")
    private val MULTI_SPACE_REGEX = Regex("\\s+")

    fun normalize(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""

        for ((pattern, canonical) in OVERSEAS_ALIAS_RULES) {
            if (pattern.containsMatchIn(trimmed)) {
                return canonical
            }
        }

        val cleaned = trimmed
            .replace(PREFIX_CLEAN_REGEX, "")
            .replace(TRAILING_NOISE_REGEX, "")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
            .trim('"', '\'', '「', '」', '【', '】', '《', '》')

        return cleaned
    }

    fun isGeneric(merchantNormalized: String): Boolean {
        val trimmed = merchantNormalized.trim()
        return trimmed.isEmpty() || trimmed in GENERIC_MERCHANTS
    }

    fun extractCardLast4(text: String): String? {
        val patterns = listOf(
            Regex("尾号(?:为)?\\s*(\\d{4})(?!\\d)"),
            Regex("(?:储蓄卡|信用卡|借记卡|银行卡|账户|账号|卡号)\\s*[（(]?\\*?(\\d{4})[)）]?"),
            Regex("\\*{2,4}(\\d{4})(?!\\d)"),
            Regex("ending\\s+in\\s+(\\d{4})(?!\\d)", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val m = p.find(text)
            if (m != null) return m.groupValues[1]
        }
        return null
    }
}
