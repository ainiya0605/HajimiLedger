package com.hajimiledger.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.hajimiledger.app.interaction.BookingNotificationManager
import com.hajimiledger.app.ui.SettingsSubPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityLaunchTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `launches MainActivity, navigates across all 4 tabs, and opens manual entry dialog`() {
        composeRule.onNodeWithText("基米记米").assertIsDisplayed()
        composeRule.onNodeWithText("零网络权限").assertIsDisplayed()
        composeRule.onAllNodesWithText("明细")[0].assertIsDisplayed()

        // Navigate across all 4 bottom tabs cleanly
        composeRule.onNodeWithText("统计").performClick()
        composeRule.onNodeWithText("支出分析").assertIsDisplayed()

        composeRule.onNodeWithText("账户").performClick()
        composeRule.onNodeWithText("净资产总览").assertIsDisplayed()

        composeRule.onNodeWithText("设置").performClick()
        composeRule.onNodeWithText("界面风格").assertIsDisplayed()

        // Navigate into a Settings sub-page and verify system Back returns to Settings OVERVIEW
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("外币参考汇率"))
        composeRule.onNodeWithText("外币参考汇率").performClick()
        composeRule.waitForIdle()
        assertEquals(SettingsSubPage.EXCHANGE_RATES, composeRule.activity.settingsSubPage)
        composeRule.onNodeWithText("‹ 返回设置").assertIsDisplayed()
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(SettingsSubPage.OVERVIEW, composeRule.activity.settingsSubPage)
        composeRule.onNodeWithText("界面风格").assertIsDisplayed()

        composeRule.onNodeWithText("明细").performClick()
        composeRule.onNodeWithText("记一笔").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("保存记账").assertIsDisplayed()
    }

    @Test
    fun `merged manifest declares zero network and zero storage permissions`() {
        val activity = composeRule.activity
        val pm = activity.packageManager
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                activity.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(activity.packageName, PackageManager.GET_PERMISSIONS)
        }
        val requested = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertFalse("INTERNET must not be declared", requested.contains(Manifest.permission.INTERNET))
        assertFalse(
            "ACCESS_NETWORK_STATE must not be declared",
            requested.contains(Manifest.permission.ACCESS_NETWORK_STATE)
        )
        assertFalse(
            "READ_MEDIA_IMAGES must not be needed for SAF/PhotoPicker wallpaper",
            requested.contains(Manifest.permission.READ_MEDIA_IMAGES)
        )
        assertFalse(
            "READ_EXTERNAL_STORAGE must not be needed",
            requested.contains(Manifest.permission.READ_EXTERNAL_STORAGE)
        )
    }

    @Test
    fun `MainActivity consumes EXTRA_EDIT_TRANSACTION_ID and EXTRA_OPEN_TAB on cold start and onNewIntent`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coldIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(BookingNotificationManager.EXTRA_EDIT_TRANSACTION_ID, 77L)
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, coldIntent).create()
        val activity = controller.get()
        assertEquals(77L, activity.editingTransactionId)

        val warmIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(BookingNotificationManager.EXTRA_EDIT_TRANSACTION_ID, 88L)
        }
        controller.newIntent(warmIntent)
        assertEquals(88L, activity.editingTransactionId)

        val logsIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(BookingNotificationManager.EXTRA_OPEN_TAB, BookingNotificationManager.TAB_LOGS)
        }
        controller.newIntent(logsIntent)
        assertEquals(3, activity.selectedTab)
        assertEquals(SettingsSubPage.LOGS_TESTBENCH, activity.settingsSubPage)
        controller.destroy()
    }
}
