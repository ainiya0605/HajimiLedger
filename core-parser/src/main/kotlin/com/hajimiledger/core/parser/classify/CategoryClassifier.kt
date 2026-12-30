package com.hajimiledger.core.parser.classify

import com.hajimiledger.core.model.CategoryKind
import com.hajimiledger.core.model.TransactionType

data class CategoryDescriptor(
    val id: Long,
    val name: String,
    val kind: CategoryKind
)

data class MerchantRuleKey(
    val merchantNormalized: String,
    val transactionType: TransactionType
)

/**
 * Pure JVM category classifier implementing SPEC.md §4.5:
 * 1) User learned merchant rule by composite key (merchantNormalized, transactionType)
 * 2) Built-in Chinese + English / AI keyword dictionary
 * 3) Fallback default category ("其他支出" / "其他收入" / "退款")
 */
object CategoryClassifier {

    private val EXPENSE_KEYWORD_GROUPS: List<Pair<String, List<String>>> = listOf(
        "AI与订阅" to listOf(
            "openai", "chatgpt", "anthropic", "claude", "cursor", "aws", "amazon web services",
            "github", "cloudflare", "deepseek", "midjourney", "perplexity", "vercel",
            "google ai", "google one", "google cloud", "gemini", "apple services", "apple.com/bill",
            "icloud", "notion", "api充值", "会员订阅", "自动续费"
        ),
        "餐饮" to listOf(
            "瑞幸", "星巴克", "霸王茶姬", "喜茶", "奈雪", "蜜雪冰城", "茶百道", "库迪",
            "麦当劳", "肯德基", "必胜客", "汉堡王", "塔斯汀", "海底捞", "美团外卖", "饿了么",
            "食堂", "餐饮", "饭店", "餐厅", "咖啡", "奶茶", "火锅", "烧烤", "早餐", "午餐", "晚餐",
            "全家", "罗森", "7-eleven", "711", "便利店", "面馆", "粉面", "快餐", "烘焙", "面包"
        ),
        "交通" to listOf(
            "滴滴", "高德打车", "曹操出行", "t3出行", "地铁", "公交", "乘车码", "12306",
            "铁路", "火车", "高铁", "航空", "机票", "加油", "中石化", "中石油", "停车",
            "etc", "高速", "哈啰", "青桔", "美团单车", "打车", "出租车"
        ),
        "娱乐" to listOf(
            "steam", "网易云音乐", "qq音乐", "bilibili", "哔哩哔哩", "爱奇艺", "腾讯视频", "优酷",
            "电影", "猫眼", "淘票票", "剧本杀", "ktv", "游戏", "米哈游", "鸣潮", "库洛",
            "腾讯游戏", "网易游戏", "netflix", "spotify", "playstation", "nintendo", "xbox"
        ),
        "医疗" to listOf(
            "医院", "药房", "大药房", "诊所", "体检", "牙科", "口腔", "挂号", "医保", "叮当快药"
        ),
        "住房" to listOf(
            "房租", "物业", "水费", "电费", "燃气", "宽带", "话费", "中国移动", "中国联通", "中国电信", "自如", "贝壳"
        ),
        "学习" to listOf(
            "书店", "当当", "课程", "培训", "考试", "报名费", "极客时间", "得到", "微信读书", "多邻国"
        ),
        "日用" to listOf(
            "盒马", "永辉", "沃尔玛", "山姆", "大润发", "屈臣氏", "名创优品", "超市",
            "百货", "菜市场", "叮咚买菜", "朴朴", "小象超市"
        ),
        "人情" to listOf(
            "红包", "礼金", "份子钱", "鲜花", "礼物"
        ),
        "购物" to listOf(
            "淘宝", "天猫", "京东", "拼多多", "唯品会", "得物", "抖音电商", "抖音商城",
            "优衣库", "迪卡侬", "宜家", "小米商城", "华为商城", "美团", "抖音"
        )
    )

    private val INCOME_KEYWORD_GROUPS: List<Pair<String, List<String>>> = listOf(
        "工资" to listOf("工资", "薪资", "发薪", "代发", "奖金", "年终奖"),
        "理财" to listOf("理财", "基金", "利息", "结息", "分红", "收益", "余额宝"),
        "兼职" to listOf("兼职", "稿费", "外包", "劳务"),
        "收款" to listOf("收款", "转账", "红包")
    )

    fun classify(
        merchantNormalized: String,
        merchantRaw: String,
        transactionType: TransactionType,
        userLearnedRules: Map<MerchantRuleKey, Long>,
        availableCategories: List<CategoryDescriptor>
    ): Long? {
        if (transactionType == TransactionType.TRANSFER) return null

        val targetKind = when (transactionType) {
            TransactionType.EXPENSE -> CategoryKind.EXPENSE
            TransactionType.INCOME -> CategoryKind.INCOME
            TransactionType.REFUND -> CategoryKind.REFUND
            TransactionType.TRANSFER -> return null
        }
        val kindCategories = availableCategories.filter { it.kind == targetKind }
        if (kindCategories.isEmpty()) return null
        val byId = kindCategories.associateBy { it.id }
        val byName = kindCategories.associateBy { it.name }

        // 1. User learned rule takes absolute priority
        val learnedId = userLearnedRules[MerchantRuleKey(merchantNormalized.trim(), transactionType)]
        if (learnedId != null && learnedId in byId) {
            return learnedId
        }

        // 2. Built-in keyword dictionary
        val haystack = "${merchantNormalized.trim()} ${merchantRaw.trim()}".lowercase()
        val groups = when (transactionType) {
            TransactionType.EXPENSE -> EXPENSE_KEYWORD_GROUPS
            TransactionType.INCOME -> INCOME_KEYWORD_GROUPS
            TransactionType.REFUND -> emptyList()
            TransactionType.TRANSFER -> emptyList()
        }
        for ((categoryName, keywords) in groups) {
            if (keywords.any { haystack.contains(it) }) {
                byName[categoryName]?.let { return it.id }
            }
        }

        // 3. Fallback default category for the kind (returns null if standard fallback is absent; never picks arbitrary first item)
        val fallbackName = when (transactionType) {
            TransactionType.EXPENSE -> "其他支出"
            TransactionType.INCOME -> "其他收入"
            TransactionType.REFUND -> "退款"
            TransactionType.TRANSFER -> return null
        }
        return byName[fallbackName]?.id
    }
}
