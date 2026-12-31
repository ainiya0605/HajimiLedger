package com.hajimiledger.app.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DataUtilitiesAndPreferencesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `LogSanitizer masks card numbers and Chinese mobile numbers without touching amounts or 4-digit tails`() {
        assertEquals(
            "尾号8848卡6225****6789手机139****4321支付28.50元",
            LogSanitizer.sanitize("尾号8848卡6225880123456789手机13987654321支付28.50元")
        )
        assertEquals("瑞幸咖啡 ¥28.50", LogSanitizer.sanitize("瑞幸咖啡 ¥28.50"))
        assertEquals(
            "收货地址为[已脱敏]。 | 收款方全称 | [已脱敏] | 更多",
            LogSanitizer.sanitize("收货地址为江苏省南京市雨花台区某小区3栋1101。 | 收款方全称 | *鑫(个人) | 更多")
        )
        assertEquals(
            "收款方全称\n[已脱敏]\n订单号",
            LogSanitizer.sanitize("收款方全称\n*鑫(个人)\n订单号")
        )
        assertEquals(
            "地址:[已脱敏]",
            LogSanitizer.sanitize("地址:上海市浦东新区XX路100号")
        )
    }

    @Test
    fun `KeywordJsonCodec round-trips keywords cleanly and tolerates invalid JSON`() {
        val encoded = KeywordJsonCodec.encode(listOf(" 招行 ", "8848", "招行", ""))
        assertEquals(listOf("招行", "8848"), KeywordJsonCodec.decode(encoded))
        assertEquals(emptyList<String>(), KeywordJsonCodec.decode("not-json"))
        assertEquals(emptyList<String>(), KeywordJsonCodec.decode(""))
    }

    @Test
    fun `AppPreferencesStore persists toggles and clamps floating countdown seconds`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(tempFolder.root, "test_prefs.preferences_pb") }
            )
            val store = AppPreferencesStore(dataStore)

            val initial = store.preferencesFlow.first()
            assertTrue(initial.autoCaptureEnabled)
            assertEquals(InteractionMode.SILENT_AUTO_BOOK, initial.interactionMode)
            assertEquals(8, initial.floatingCountdownSeconds)

            store.setAutoCaptureEnabled(false)
            store.setInteractionMode(InteractionMode.FLOATING_CONFIRM_POPUP)
            store.setFloatingCountdownSeconds(99)

            val updated = store.preferencesFlow.first()
            assertFalse(updated.autoCaptureEnabled)
            assertEquals(InteractionMode.FLOATING_CONFIRM_POPUP, updated.interactionMode)
            assertEquals(AppPreferences.MAX_FLOATING_COUNTDOWN_SECONDS, updated.floatingCountdownSeconds)

            store.setFloatingCountdownSeconds(1)
            assertEquals(
                AppPreferences.MIN_FLOATING_COUNTDOWN_SECONDS,
                store.preferencesFlow.first().floatingCountdownSeconds
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `SourceChannelDisplay avoids duplicate app names and PendingManualPromptStore persists dedup and expires`() {
        assertEquals("微信零钱", SourceChannelDisplay.formatSubtitle("WECHAT_PAY", "微信零钱", false))
        assertEquals("支付宝 · 工商银行储蓄卡(8601)", SourceChannelDisplay.formatSubtitle("ALIPAY", "工商银行储蓄卡(8601)", false))
        assertEquals("支付宝 · 工商银行储蓄卡(8601) · 待核对", SourceChannelDisplay.formatSubtitle("ALIPAY", "工商银行储蓄卡(8601)", true))
        assertEquals("微信零钱", SourceChannelDisplay.formatSubtitle("MANUAL", "微信零钱", false))

        var fakeNow = 1_700_000_000_000L
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val promptStore = PendingManualPromptStore(context, clockEpochMs = { fakeNow })
        promptStore.clearAll()

        val first = promptStore.addPrompt(
            title = "刚发了微信红包",
            detail = "没法直接看到金额，点这里补记一下",
            initialType = com.hajimiledger.core.model.TransactionType.EXPENSE,
            accountKeyword = "微信",
            noteHint = "微信红包"
        )
        // Duplicate within 20s returns same item
        val dup = promptStore.addPrompt(
            title = "刚发了微信红包",
            detail = "没法直接看到金额，点这里补记一下",
            initialType = com.hajimiledger.core.model.TransactionType.EXPENSE,
            accountKeyword = "微信",
            noteHint = "微信红包"
        )
        assertEquals(first.id, dup.id)
        assertEquals(1, promptStore.promptsFlow.value.size)

        // Dismiss removes it
        promptStore.dismiss(first.id)
        assertTrue(promptStore.promptsFlow.value.isEmpty())

        // Expiration after 24h
        promptStore.addPrompt(
            title = "收到一笔支付宝转账（江海）",
            detail = "没法直接看到金额，点这里补记一下",
            initialType = com.hajimiledger.core.model.TransactionType.INCOME,
            accountKeyword = "支付宝",
            merchantHint = "江海"
        )
        fakeNow += PendingManualPromptStore.TTL_MS + 1_000L
        assertTrue(promptStore.refresh().isEmpty())
    }
}
