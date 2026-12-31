package com.hajimiledger.core.parser

import com.hajimiledger.core.model.CaptureChannel

object SupportedPackages {
    const val WECHAT: String = "com.tencent.mm"
    const val ALIPAY: String = "com.eg.android.AlipayGphone"
    const val UNIONPAY: String = "com.unionpay"

    /**
     * System SMS / Messaging packages across all major Android OEMs
     * (AOSP, OnePlus/OPPO/realme, Xiaomi/Redmi, Huawei, Honor, vivo/iQOO, Samsung, Google/Pixel/Moto/Sony/Meizu).
     */
    val SMS_PACKAGES: Set<String> = setOf(
        "com.android.mms",
        "com.oplus.mms",
        "com.coloros.mms",
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.hihonor.mms",
        "com.huawei.message",
        "com.miui.mms",
        "com.vivo.mms",
        "com.meizu.mms",
        "com.sonyericsson.conversations"
    )

    val MEITUAN_PACKAGES: Set<String> = setOf(
        "com.sankuai.meituan",
        "com.sankuai.meituan.takeoutnew"
    )
    const val JD: String = "com.jingdong.app.mall"
    const val PDD: String = "com.xunmeng.pinduoduo"
    const val TAOBAO: String = "com.taobao.taobao"
    const val TMALL: String = "com.tmall.wireless"
    const val XIANYU: String = "com.taobao.idlefish"
    const val ELEME: String = "me.ele"
    const val DIANPING: String = "com.dianping.v1"
    const val DEWU: String = "com.shizhuang.duapp"
    const val XIAOHONGSHU: String = "com.xingin.xhs"
    const val VIPSHOP: String = "com.achievo.vipshop"
    val TAOBAO_PACKAGES: Set<String> = setOf(TAOBAO, TMALL, XIANYU)
    val OTHER_ECOMMERCE_PACKAGES: Set<String> = setOf(ELEME, DIANPING, DEWU, XIAOHONGSHU, VIPSHOP)
    val DOUYIN_PACKAGES: Set<String> = setOf(
        "com.ss.android.ugc.aweme",
        "com.ss.android.ugc.aweme.lite"
    )

    /**
     * Major Chinese bank & credit-card apps (free App push notifications work even when paid bank SMS is disabled).
     */
    val BANK_APP_PACKAGES: Set<String> = setOf(
        // 招商银行 / 掌上生活
        "cmb.pb",
        "com.cmbchina.ccd.pluto.cmbActivity",
        // 工商银行 / 工银e生活
        "com.icbc",
        "com.icbc.elife",
        // 农业银行
        "com.android.bankabc",
        // 中国银行 / 缤纷生活
        "com.chinamworld.bocmbci",
        "com.boc.bocop.container",
        // 建设银行 / 建行生活
        "com.chinamworld.main",
        "com.ccb.longjiLife",
        // 交通银行 / 买单吧
        "com.bankcomm.Bankcomm",
        "com.bankcomm.maidanba",
        // 邮储银行
        "com.yitong.mbank.psbc",
        // 中信银行 / 动卡空间
        "com.ecitic.bank.mobile",
        "com.ecitic.bank.creditcard",
        // 浦发银行 / 浦大喜奔
        "cn.com.spdb.mobilebank.per",
        "com.spdbccc.app",
        // 广发银行 / 发现精彩
        "com.cgbchina.xpt",
        "com.cgbchina.fxc",
        // 平安口袋银行
        "com.pingan.paces.ccms",
        // 兴业银行 / 兴业生活
        "com.cib.cibmb",
        "com.cib.xyk",
        // 民生银行 / 全民生活
        "cn.com.cmbc.newmbank",
        "com.cmbc.cc.mbank",
        // 光大银行 / 阳光惠生活
        "com.cebbank.mobile.cemb",
        "com.cebbank.creditcard",
        // 华夏 / 北京 / 上海 / 宁波银行
        "com.hxb.mobile.client",
        "com.bankofbeijing.mobilebanking",
        "cn.com.shbank.mper",
        "com.nbbank"
    )

    /**
     * Core wallet/payment apps enabled by default for AccessibilityService.
     */
    val DEFAULT_ACCESSIBILITY_PACKAGES: Set<String> = setOf(
        WECHAT,
        ALIPAY,
        UNIONPAY
    )

    /**
     * Shopping and food-delivery packages supported by AccessibilityService on an opt-in basis.
     * Notifications remain enabled by default for all of them; Accessibility defaults to OFF
     * because feeds/chats/promotions inside shopping apps are noisy unless explicitly enabled.
     */
    val OPTIONAL_ECOMMERCE_ACCESSIBILITY_PACKAGES: Set<String> = buildSet {
        addAll(MEITUAN_PACKAGES)
        add(JD)
        add(PDD)
        addAll(DOUYIN_PACKAGES)
        addAll(TAOBAO_PACKAGES)
        addAll(OTHER_ECOMMERCE_PACKAGES)
    }

    /**
     * Payment, wallet, and shopping/food-delivery package whitelist for AccessibilityService.
     * Deliberately excludes all bank apps and system SMS apps to avoid triggering bank security
     * warnings and to preserve minimal-privilege isolation.
     */
    val ACCESSIBILITY_WHITELIST: Set<String> = buildSet {
        addAll(DEFAULT_ACCESSIBILITY_PACKAGES)
        addAll(OPTIONAL_ECOMMERCE_ACCESSIBILITY_PACKAGES)
    }

    val NOTIFICATION_WHITELIST: Set<String> = buildSet {
        addAll(ACCESSIBILITY_WHITELIST)
        addAll(SMS_PACKAGES)
        addAll(BANK_APP_PACKAGES)
    }

    fun isAllowed(channel: CaptureChannel, packageName: String): Boolean = when (channel) {
        CaptureChannel.NOTIFICATION -> packageName in NOTIFICATION_WHITELIST
        CaptureChannel.ACCESSIBILITY -> packageName in ACCESSIBILITY_WHITELIST
    }
}
