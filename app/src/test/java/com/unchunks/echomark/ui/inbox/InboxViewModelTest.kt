package com.unchunks.echomark.ui.inbox

import com.unchunks.components.testing.MainDispatcherRule
import com.unchunks.echomark.domain.subscription.FeedCheckSummary
import com.unchunks.echomark.domain.subscription.InboxItem
import com.unchunks.echomark.domain.subscription.SubscriptionType
import com.unchunks.echomark.testing.FakeSubscriptionRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 「新着」タブの操作(残す・捨てる・元に戻す・購読で絞り込む・いま確認する)。 */
@OptIn(ExperimentalCoroutinesApi::class)
class InboxViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val repository = FakeSubscriptionRepository()

    private fun item(id: Long, subscriptionId: Long = 1, subscription: String = "ブログ") = InboxItem(
        id = id, subscriptionId = subscriptionId, subscriptionTitle = subscription, subscriptionType = SubscriptionType.RSS,
        source = null, url = "https://example.com/$id", title = "記事 $id", summary = null, publishedAt = null, fetchedAt = id
    )

    private fun runWith(block: suspend TestScope.(InboxViewModel, MutableList<InboxMessage>) -> Unit) = runTest {
        val viewModel = InboxViewModel(repository)
        viewModel.uiState.launchIn(backgroundScope)
        val messages = mutableListOf<InboxMessage>()
        backgroundScope.launch { viewModel.messages.collect { messages += it } }
        runCurrent()
        block(viewModel, messages)
    }

    @Test
    fun 購読が無ければ購読が無いことが分かる() = runWith { viewModel, _ ->
        val state = viewModel.uiState.value
        assertTrue(state.loaded)
        assertFalse(state.hasSubscriptions)
        assertTrue(state.items.isEmpty())
    }

    @Test
    fun 残すとブックマークになり受信箱から消える() = runWith { viewModel, messages ->
        repository.inbox.value = listOf(item(1), item(2))

        viewModel.keep(1)
        runCurrent()

        assertEquals(listOf(1L), repository.kept)
        assertEquals(listOf(2L), viewModel.uiState.value.items.map { it.id })
        assertEquals("ブックマークに保存しました", messages.last().text)
    }

    @Test
    fun 捨てたものは元に戻せる() = runWith { viewModel, messages ->
        repository.inbox.value = listOf(item(1), item(2))

        viewModel.dismiss(1)
        runCurrent()
        assertEquals(listOf(2L), viewModel.uiState.value.items.map { it.id })
        assertEquals(listOf(1L), messages.last().undoIds)

        viewModel.undo(messages.last().undoIds)
        runCurrent()
        assertEquals(setOf(1L, 2L), viewModel.uiState.value.items.map { it.id }.toSet())
    }

    @Test
    fun 購読で絞り込み_表示中だけをまとめて捨てる() = runWith { viewModel, messages ->
        repository.inbox.value = listOf(item(1, 1, "A"), item(2, 2, "B"), item(3, 2, "B"))
        runCurrent()
        assertEquals(listOf("B" to 2, "A" to 1), viewModel.uiState.value.chips.map { it.title to it.count })

        viewModel.select(2)
        runCurrent()
        assertEquals(listOf(2L, 3L), viewModel.uiState.value.items.map { it.id })

        viewModel.dismissAllShown()
        runCurrent()
        assertEquals(listOf(2L, 3L), repository.dismissed)
        assertEquals("2 件を捨てました", messages.last().text)
        // 絞り込んだ購読の新着が無くなったら、すべてに戻る
        assertNull(viewModel.uiState.value.selectedSubscriptionId)
        assertEquals(listOf(1L), viewModel.uiState.value.items.map { it.id })
    }

    @Test
    fun いま確認すると結果を知らせる() = runWith { viewModel, messages ->
        repository.checkSummary = FeedCheckSummary(checked = 2, added = 3)

        viewModel.checkNow()
        runCurrent()

        assertEquals(listOf<Long?>(null), repository.checked)
        assertEquals("3 件の新着が届きました", messages.last().text)
        assertFalse(viewModel.uiState.value.checking)
        assertEquals(0, repository.observeInboxCount().first())
    }
}
