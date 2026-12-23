package com.unchunks.echomark.ui.subscription

import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.unchunks.echomark.domain.subscription.CheckInterval
import com.unchunks.echomark.domain.subscription.Subscription
import com.unchunks.echomark.domain.subscription.SubscriptionType
import com.unchunks.echomark.ui.theme.EchoMarkTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 「確認の頻度と通知」: 行のどこを押しても選べて、保存で伝わる。 */
@RunWith(AndroidJUnit4::class)
class ScheduleDialogTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun 新着を通知するは_文字を押しても切り替わる() {
        val saved = mutableListOf<Pair<CheckInterval, Boolean>>()
        composeRule.setContent {
            EchoMarkTheme {
                ScheduleDialog(SUBSCRIPTION, onSave = { interval, notify -> saved += interval to notify }, onDismiss = {})
            }
        }

        composeRule.onNodeWithText("新着を通知する").assertIsOff().performClick().assertIsOn()
        composeRule.onNodeWithText("1時間ごと").performClick()
        composeRule.onNodeWithText("保存").performClick()

        assertEquals(listOf(CheckInterval.HOURLY to true), saved)
    }

    private companion object {
        val SUBSCRIPTION = Subscription(
            id = 1, type = SubscriptionType.RSS, feedUrl = "https://example.com/feed", title = "ブログ", siteUrl = null,
            createdAt = 0, enabled = true, lastCheckedAt = null, failureCount = 0, lastError = null
        )
    }
}
