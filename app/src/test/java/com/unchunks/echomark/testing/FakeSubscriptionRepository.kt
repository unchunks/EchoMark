package com.unchunks.echomark.testing

import com.unchunks.echomark.domain.repository.SubscriptionRepository
import com.unchunks.echomark.domain.subscription.CheckInterval
import com.unchunks.echomark.domain.subscription.FeedCheckSummary
import com.unchunks.echomark.domain.subscription.FeedFilter
import com.unchunks.echomark.domain.subscription.InboxItem
import com.unchunks.echomark.domain.subscription.QueryKind
import com.unchunks.echomark.domain.subscription.RelevanceLevel
import com.unchunks.echomark.domain.subscription.SearchSource
import com.unchunks.echomark.domain.subscription.SubscribeOutcome
import com.unchunks.echomark.domain.subscription.Subscription
import com.unchunks.echomark.domain.subscription.SubscriptionType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** 購読の画面のテスト用の仮の実装。通信せず、渡された結果をそのまま返す。 */
class FakeSubscriptionRepository : SubscriptionRepository {
    val subscriptions = MutableStateFlow<List<Subscription>>(emptyList())

    /** subscribe が返す結果。null なら入力から追加する */
    var subscribeOutcome: SubscribeOutcome? = null
    var checkSummary = FeedCheckSummary()
    val subscribed = mutableListOf<String>()
    val subscribedSearches = mutableListOf<Triple<SearchSource, QueryKind, String>>()
    val checked = mutableListOf<Long?>()
    private var nextId = 1L

    override fun observeAll(): Flow<List<Subscription>> = subscriptions

    override suspend fun subscribe(input: String): SubscribeOutcome {
        subscribed += input
        subscribeOutcome?.let { return it }
        val id = nextId++
        subscriptions.value = subscriptions.value + Subscription(
            id, SubscriptionType.RSS, input, "購読 $id", null, createdAt = id, enabled = true, lastCheckedAt = null, failureCount = 0, lastError = null
        )
        return SubscribeOutcome.Added(id, "購読 $id", SubscriptionType.RSS)
    }

    override suspend fun subscribeSearch(source: SearchSource, kind: QueryKind, query: String): SubscribeOutcome {
        subscribedSearches += Triple(source, kind, query)
        subscribeOutcome?.let { return it }
        val id = nextId++
        subscriptions.value = subscriptions.value + Subscription(
            id, source.subscriptionType, "https://example.com/search/$id", query, null,
            createdAt = id, enabled = true, lastCheckedAt = null, failureCount = 0, lastError = null
        )
        return SubscribeOutcome.Added(id, "${source.label}: $query", source.subscriptionType)
    }

    override suspend fun setEnabled(id: Long, enabled: Boolean) {
        subscriptions.value = subscriptions.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
    }

    override suspend fun setFilter(id: Long, include: String, exclude: String) {
        val filter = FeedFilter(FeedFilter.parse(include), FeedFilter.parse(exclude))
        subscriptions.value = subscriptions.value.map { if (it.id == id) it.copy(filter = filter) else it }
    }

    override suspend fun setRelevanceLevel(id: Long, level: RelevanceLevel) {
        subscriptions.value = subscriptions.value.map { if (it.id == id) it.copy(relevanceLevel = level) else it }
    }

    override suspend fun setSchedule(id: Long, interval: CheckInterval, notify: Boolean) {
        subscriptions.value = subscriptions.value.map { if (it.id == id) it.copy(checkInterval = interval, notify = notify) else it }
    }

    override suspend fun remove(id: Long) {
        subscriptions.value = subscriptions.value.filterNot { it.id == id }
    }

    override suspend fun checkNow(id: Long?): FeedCheckSummary {
        checked += id
        return checkSummary
    }

    /** 受信箱の新着。keep・dismiss で消え、restore で戻る */
    val inbox = MutableStateFlow<List<InboxItem>>(emptyList())
    val kept = mutableListOf<Long>()
    val dismissed = mutableListOf<Long>()
    private val dismissedItems = mutableMapOf<Long, InboxItem>()

    override fun observeInbox(): Flow<List<InboxItem>> = inbox

    override fun observeInboxCount(): Flow<Int> = inbox.map { it.size }

    override suspend fun keep(ids: List<Long>): Int {
        kept += ids
        val before = inbox.value.size
        inbox.value = inbox.value.filterNot { it.id in ids }
        return before - inbox.value.size
    }

    override suspend fun dismiss(ids: List<Long>) {
        dismissed += ids
        inbox.value.filter { it.id in ids }.forEach { dismissedItems[it.id] = it }
        inbox.value = inbox.value.filterNot { it.id in ids }
    }

    override suspend fun restore(ids: List<Long>) {
        inbox.value = inbox.value + ids.mapNotNull { dismissedItems.remove(it) }
    }
}
