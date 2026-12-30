package com.hajimiledger.app.capture

import android.os.Build

enum class AndroidOemProfile(
    val shortLabel: String,
    val title: String,
    val restrictedSettingsGuide: String,
    val keepAliveGuide: String
) {
    COLOROS(
        shortLabel = "一加/OPPO",
        title = "一加 / OPPO / realme（ColorOS）",
        restrictedSettingsGuide = "若通知使用权或无障碍呈灰色：点下方「应用详情」→ 右上角「⋮」→「允许受限设置」，验证锁屏密码后再返回开启。",
        keepAliveGuide = "①（关键！防止退出应用后无障碍自动关闭）设置 → 应用 → 基米记米 → 耗电管理 → 开启「允许完全后台行为」与「允许自启动」；② 在最近任务卡片右上角「⋮」点「锁定」；③ 下方开启「忽略电池优化」。"
    ),
    HYPEROS(
        shortLabel = "小米/红米",
        title = "小米 / 红米（HyperOS / MIUI）",
        restrictedSettingsGuide = "若通知读取或无障碍被拦截：点下方「应用详情」→ 底部或右上角「允许受限设置」；部分系统需在「更多设置 → 隐私保护」放行。",
        keepAliveGuide = "应用详情 → 开启「自启动」，省电策略选「无限制」；在多任务界面长按本应用卡片点「小锁图标」锁后台。"
    ),
    ORIGINOS(
        shortLabel = "vivo/iQOO",
        title = "vivo / iQOO（OriginOS）",
        restrictedSettingsGuide = "若开关无法勾选：点下方「应用详情」→ 右上角「⋮」→「允许受限设置」后重新进入通知/无障碍页面开启。",
        keepAliveGuide = "应用详情 → 电池 → 选择「允许后台高耗电」；在 i 管家 → 应用管理 → 权限管理中开启「自启动」，多任务下拉加锁。"
    ),
    HARMONY_MAGIC(
        shortLabel = "华为/荣耀",
        title = "华为 / 荣耀（HarmonyOS 2–4 / MagicOS）",
        restrictedSettingsGuide = "若系统限制侧载应用开启无障碍或通知读取：点下方「应用详情」→ 右上角「⋮」→「允许受限设置」后再开启。",
        keepAliveGuide = "应用详情 → 应用启动管理 → 关闭「自动管理」，手动勾选「允许自启动 / 允许关联启动 / 允许后台活动」，多任务下拉加锁。"
    ),
    ONEUI(
        shortLabel = "三星",
        title = "三星（OneUI）",
        restrictedSettingsGuide = "若通知或无障碍选项变灰：点下方「应用详情」→ 右上角「⋮」→「允许受限设置」，解锁后即可启用。",
        keepAliveGuide = "应用详情 → 电池 → 选择「不受限制」；在「设备维护 → 电池 → 后台使用限制」中将本应用加入「永不休眠的应用程序」。"
    ),
    GENERIC_ANDROID(
        shortLabel = "通用安卓",
        title = "Pixel / 索尼 / 摩托罗拉 / 其他原生安卓",
        restrictedSettingsGuide = "Android 13+ 侧载应用若开关置灰：点下方「应用详情」→ 右上角「⋮」→「允许受限设置」后返回开启即可。",
        keepAliveGuide = "应用详情 → 应用电池用量 → 选择「不受限制（Unrestricted）」，确保系统不会在息屏后回收监听服务。"
    );

    companion object {
        fun detectCurrentDevice(): AndroidOemProfile =
            detect(Build.MANUFACTURER.orEmpty(), Build.BRAND.orEmpty())

        fun detect(manufacturer: String, brand: String): AndroidOemProfile {
            val combined = "${manufacturer.trim()} ${brand.trim()}".lowercase()
            return when {
                combined.contains("oneplus") || combined.contains("oppo") || combined.contains("realme") -> COLOROS
                combined.contains("xiaomi") || combined.contains("redmi") || combined.contains("poco") -> HYPEROS
                combined.contains("vivo") || combined.contains("iqoo") -> ORIGINOS
                combined.contains("huawei") || combined.contains("honor") -> HARMONY_MAGIC
                combined.contains("samsung") -> ONEUI
                else -> GENERIC_ANDROID
            }
        }
    }
}
