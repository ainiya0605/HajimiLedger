# 基米记米

纯本地离线运行的 Android 自动记账 App。付款后自动识别入账，数据 100% 留存本机，不申请任何网络权限。

- **当前版本**：`v0.1.1`（`versionCode = 2`）
- **支持系统**：Android 8.0 – Android 15（`minSdk 26` / `targetSdk 35`）

## 核心特性

### 隐私与离线保证
- **零网络权限**：`AndroidManifest.xml` 未声明 `INTERNET`、`ACCESS_NETWORK_STATE`。
- **零短信权限**：通过通知栏读取银行动账短信，不申请 `READ_SMS`。
- **零相册常驻权限**：自定义背景图与数据导出均走系统原生选择器（SAF）。
- **无障碍最小白名单**：仅监听微信与支付宝支付完成页，自动跳过密码输入框与不可见节点。
- **日志脱敏**：捕获日志自动掩码长卡号与手机号，滚动保留最近 300 条。

### 自动记账与财务引擎
- **多渠道自动捕获**：微信、支付宝、云闪付、美团/京东/拼多多/抖音、主流银行与信用卡 App 免费动账推送、微信银行官方公众号提醒、多品牌系统短信通知及常见海外/AI 订阅外币消费。
- **三层防抖与去重补全**：内存防抖（L1）+ 同源强证据判重与疑似重复待核对保留（L2）+ 120 秒跨通道合并补全（L3）。
- **高精度多币种账本**：全链路整数最小单位（`Long`）+ `BigDecimal` 精确汇率折算，杜绝浮点误差；支持 `CNY / USD / EUR / HKD / GBP / SGD / JPY / KRW`。
- **完整交易语义**：独立支持支出、收入、退款（净支出 = 支出 − 退款）、内部转账（不计入收支统计）。
- **双交互模式**：默认静默自动入账 + 可操作通知（修改 / 一键撤回），也可切换为悬浮确认窗（可调倒计时，触碰暂停，疑似重复/缺汇率禁用自动保存）。

### 界面与个性化
- **4 个主页面**：明细首页、月度统计（环形分类占比、每日趋势柱状图、外币专项汇总）、账户与资产（实时余额聚合、余额校准、关键词匹配）、设置与工具中心。
- **4 套主题自由切换**：温柔奶油猫猫、原生 Material You（支持 Android 12+ 动态取色）、极简纯净白、极客暗夜深色。
- **自定义本地背景图**：支持从本机相册选图并调节柔和遮罩浓度，自动降采样压缩存入应用私有目录。
- **全品牌安卓适配**：自动识别并指引一加/OPPO、小米/红米、vivo/iQOO、华为/荣耀（HarmonyOS 2–4 / MagicOS）、三星与原生安卓的受限设置解锁和后台保活步骤。
- **离线数据导出**：单事务一致性只读 JSON 快照与 UTF-8 CSV 账单明细（含跨币种转账完整列）。

## 模块结构

- `:core-model` — 纯 Kotlin JVM 领域模型、币种规范与精确汇率折算引擎
- `:core-parser` — 纯 Kotlin JVM 通知/无障碍解析规则、负向过滤、L1/L2/L3 去重与分类/账户匹配
- `:app` — Android 原生应用（Jetpack Compose + Material 3 + Room + DataStore + 采集服务）

## 本地构建与测试

环境要求：JDK 17、Android SDK（API 35 / Build-Tools 35.0.0）。

```bash
./gradlew :core-model:test :core-parser:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 版本规范

采用语义化版本号 `vMAJOR.MINOR.PATCH`（`app/build.gradle.kts` 中的 `versionName` 与递增 `versionCode`），每个发布版本对应更新 `CHANGELOG.md` 并打 Git Tag。

## 版权与致谢

- 代码部分归作者（不安分的小黑山羊）所有。
- 应用图标插画由 **[@hhxk233](https://x.com/hhxk233)** 创作，已获原作者授权用于本项目并标明出处（感谢画师喵～）。
