package com.unchunks.echomark.ui.inbox

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.unchunks.echomark.domain.subscription.InboxItem
import com.unchunks.echomark.domain.subscription.SubscriptionType
import com.unchunks.echomark.ui.theme.EchoMarkTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 「新着」の一覧の位置: カードが増えたとき、どこが見えるか。 */
@RunWith(AndroidJUnit4::class)
class InboxContentTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val old = (1L..20L).map(::item)
    private var items by mutableStateOf(old)

    private fun item(id: Long) = InboxItem(
        id = id, subscriptionId = 1, subscriptionTitle = "ロボット", subscriptionType = SubscriptionType.SEARCH, source = null,
        url = "https://example.com/$id", title = "記事$id", summary = null, publishedAt = null, fetchedAt = 0
    )

    private fun setContent() = composeRule.setContent {
        EchoMarkTheme {
            InboxContent(InboxUiState(loaded = true, items = items, hasSubscriptions = true), InboxActions(), nowMillis = 0)
        }
    }

    private fun update(value: List<InboxItem>) {
        composeRule.runOnIdle { items = value }
        composeRule.waitForIdle()
    }

    @Test
    fun 一番上を見ているときに届いた新着は_そのまま見える() {
        setContent()

        update(listOf(item(101), item(102)) + old)

        composeRule.onNodeWithText("記事101").assertIsDisplayed()
    }

    @Test
    fun 一番上のカードの関連度が低いと分かっても_一番上のまま() {
        setContent()

        update(listOf(old.first().copy(lowRelevance = true)) + old.drop(1))

        composeRule.onNodeWithText("記事2").assertIsDisplayed()
    }

    @Test
    fun 途中まで読んでいるときに届いても_読んでいる所はずれない() {
        setContent()
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(10)
        composeRule.onNodeWithText("記事11").assertIsDisplayed()

        update((101L..110L).map(::item) + old)

        composeRule.onNodeWithText("記事11").assertIsDisplayed()
        composeRule.onNodeWithText("記事101").assertDoesNotExist()
    }

    @Test
    fun 捨てたカードを元に戻すと_見える所に戻る() {
        setContent()
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(10)

        update(old.filter { it.id != 11L })
        update(old)

        composeRule.onNodeWithText("記事11").assertIsDisplayed()
    }
}
