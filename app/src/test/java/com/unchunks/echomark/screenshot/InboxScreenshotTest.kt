package com.unchunks.echomark.screenshot

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.unchunks.echomark.domain.subscription.InboxItem
import com.unchunks.echomark.domain.subscription.SearchSource
import com.unchunks.echomark.domain.subscription.SubscriptionType
import com.unchunks.echomark.ui.inbox.InboxActions
import com.unchunks.echomark.ui.inbox.InboxContent
import com.unchunks.echomark.ui.inbox.InboxSubscriptionChip
import com.unchunks.echomark.ui.inbox.InboxUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** 「新着」タブ(購読で届いたものを残す・捨てる)の見た目。 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InboxScreenshotTest {

    @get:Rule
    val screenshot = ScreenshotRule()

    private val now = 1_793_415_845_000L
    private val hour = 3_600_000L

    private val items = listOf(
        InboxItem(
            1, 1, "\"diffusion model\" robot", SubscriptionType.PAPER, SearchSource.ARXIV,
            "https://arxiv.org/abs/2611.26389", "ViDecide: Teaching Video Diffusion Models to Reason and Plan Step by Step",
            "Current leading video generation models can synthesize highly realistic videos, while still frequently violating " +
                "physical and logical constraints in multi-step reasoning and planning.",
            publishedAt = now - 5 * hour, fetchedAt = now - hour
        ),
        InboxItem(
            2, 2, "開発ブログ", SubscriptionType.RSS, null,
            "https://blog.example.com/entry/compose", "Compose のリストを速くするために見直したこと", "一覧のスクロールが重い原因を調べて、安定した型と key を見直しました。",
            publishedAt = now - 26 * hour, fetchedAt = now - hour
        ),
        InboxItem(
            3, 3, "あるチャンネル", SubscriptionType.YOUTUBE, null,
            "https://www.youtube.com/watch?v=abcdefghijk", "週末の作業配信", null,
            publishedAt = null, fetchedAt = now - 3 * hour
        )
    )

    private val chips = listOf(
        InboxSubscriptionChip(1, "\"diffusion model\" robot", 1),
        InboxSubscriptionChip(2, "開発ブログ", 1),
        InboxSubscriptionChip(3, "あるチャンネル", 1)
    )

    @Test
    fun inbox() = screenshot.captureScreenLightDark("inbox") {
        InboxContent(
            state = InboxUiState(loaded = true, items = items, hasSubscriptions = true, chips = chips),
            actions = InboxActions(),
            nowMillis = now
        )
    }

    @Test
    fun noSubscriptions() = screenshot.captureScreenLightDark("inbox_no_subscriptions") {
        InboxContent(state = InboxUiState(loaded = true), actions = InboxActions(), nowMillis = now)
    }

    @Test
    fun empty() = screenshot.captureScreenLightDark("inbox_empty") {
        InboxContent(state = InboxUiState(loaded = true, hasSubscriptions = true), actions = InboxActions(), nowMillis = now)
    }

    /** 関連度が低いものは、下の折りたたんだ欄に分ける */
    @Test
    fun withLowRelevance() = screenshot.captureScreenLightDark("inbox_low_relevance") {
        val withLow = items.take(1) + items.drop(1).map { it.copy(relevance = 0.1, lowRelevance = true) }
        InboxContent(
            state = InboxUiState(loaded = true, items = withLow, hasSubscriptions = true, chips = chips),
            actions = InboxActions(),
            nowMillis = now
        )
    }
}
