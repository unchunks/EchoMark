package com.unchunks.echomark.data.subscription

import com.unchunks.components.core.DispatcherProvider
import com.unchunks.components.feed.FeedBody
import com.unchunks.components.feed.FeedDiscovery
import com.unchunks.components.feed.FeedFetchException
import com.unchunks.components.feed.FeedFetcher
import com.unchunks.components.feed.FeedParser
import com.unchunks.components.feed.FeedResponse
import com.unchunks.components.feed.ParsedFeed
import com.unchunks.components.embedding.EmbeddingProvider
import com.unchunks.echomark.data.feed.FeedChecker
import com.unchunks.echomark.data.feed.InboxRelevanceScorer
import com.unchunks.echomark.data.local.dao.SubscriptionDao
import com.unchunks.echomark.data.local.dao.SubscriptionItemDao
import com.unchunks.echomark.data.local.entity.SubscriptionEntity
import com.unchunks.echomark.data.local.entity.SubscriptionItemEntity
import com.unchunks.echomark.data.search.SearchFeeds
import com.unchunks.components.bookmarkfile.ImportedLink
import com.unchunks.echomark.domain.repository.BookmarkRepository
import com.unchunks.echomark.domain.repository.SubscriptionRepository
import com.unchunks.echomark.domain.subscription.CheckInterval
import com.unchunks.echomark.domain.subscription.FeedCheckSummary
import com.unchunks.echomark.domain.subscription.FeedFilter
import com.unchunks.echomark.domain.subscription.InboxItem
import com.unchunks.echomark.domain.subscription.InboxState
import com.unchunks.echomark.domain.subscription.MAX_SUBSCRIPTIONS
import com.unchunks.echomark.domain.subscription.QueryKind
import com.unchunks.echomark.domain.subscription.Relevance
import com.unchunks.echomark.domain.subscription.RelevanceLevel
import com.unchunks.echomark.domain.subscription.SearchSource
import com.unchunks.echomark.domain.subscription.SubscribeOutcome
import com.unchunks.echomark.domain.subscription.Subscription
import com.unchunks.echomark.domain.subscription.SubscriptionType
import kotlinx.coroutines.CancellationException
import com.unchunks.echomark.worker.FrequentFeedCheckSync
import dagger.Lazy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.net.URI
import java.util.Locale
import javax.inject.Inject

class SubscriptionRepositoryImpl @Inject constructor(
    private val dao: SubscriptionDao,
    private val fetcher: FeedFetcher,
    private val checker: FeedChecker,
    private val itemDao: SubscriptionItemDao,
    private val bookmarkRepository: Lazy<BookmarkRepository>,
    private val scorer: InboxRelevanceScorer,
    private val embeddingProvider: Lazy<EmbeddingProvider>,
    private val frequentSync: Lazy<FrequentFeedCheckSync>,
    private val dispatcherProvider: DispatcherProvider
) : SubscriptionRepository {

    override fun observeAll(): Flow<List<Subscription>> =
        dao.observeAll().map { list -> list.map { it.toDomain() } }.flowOn(dispatcherProvider.io)

    override suspend fun subscribe(input: String): SubscribeOutcome = withContext(dispatcherProvider.io) {
        if (dao.count() >= MAX_SUBSCRIPTIONS) {
            return@withContext SubscribeOutcome.Failed("購読できるのは${MAX_SUBSCRIPTIONS}件までです")
        }
        val url = FeedDiscovery.normalizeInput(input)
            ?: return@withContext SubscribeOutcome.Failed("URL の形式が正しくありません(サイトの URL、フィードの URL、YouTube のチャンネルの URL を入れてください)")
        val found = try {
            resolveFeed(FeedDiscovery.youtubeFeedUrl(url) ?: url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FeedFetchException) {
            return@withContext SubscribeOutcome.Failed(e.message ?: "取得できませんでした")
        } catch (e: Exception) {
            Timber.w(e, "購読の追加でフィードを読めなかった")
            return@withContext SubscribeOutcome.Failed("フィードを読めませんでした")
        } ?: return@withContext SubscribeOutcome.Failed("フィード(RSS・Atom)が見つかりませんでした。フィードの URL を直接入れてみてください")

        val (feedUrl, feed) = found
        val type = if (feed.isYouTube) SubscriptionType.YOUTUBE else SubscriptionType.RSS
        val id = dao.insertIgnore(
            SubscriptionEntity(
                type = type.name,
                feedUrl = feedUrl,
                title = feed.title,
                siteUrl = feed.siteUrl,
                createdAt = System.currentTimeMillis(),
                // 新しく追加する購読は、AI の関連度で絞る(残した・捨てた傾向も学ぶ)
                relevanceLevel = RelevanceLevel.STANDARD.name
            )
        )
        if (id == -1L) SubscribeOutcome.Duplicate(feed.title) else SubscribeOutcome.Added(id, feed.title, type)
    }

    override suspend fun subscribeSearch(source: SearchSource, kind: QueryKind, query: String): SubscribeOutcome =
        withContext(dispatcherProvider.io) {
            if (dao.count() >= MAX_SUBSCRIPTIONS) {
                return@withContext SubscribeOutcome.Failed("購読できるのは${MAX_SUBSCRIPTIONS}件までです")
            }
            val valid = when (val built = SearchFeeds.build(source, kind, query)) {
                is SearchFeeds.Query.Invalid -> return@withContext SubscribeOutcome.Failed(built.message)
                is SearchFeeds.Query.Valid -> built
            }
            val title = "${source.label}: ${valid.title}"
            // 同じサイトで同じ検索(大文字小文字の違いを除く)は同じ URL になり、二重に購読しない
            val id = dao.insertIgnore(
                SubscriptionEntity(
                    type = source.subscriptionType.name,
                    feedUrl = valid.feedUrl,
                    title = valid.title,
                    siteUrl = valid.siteUrl,
                    createdAt = System.currentTimeMillis(),
                    relevanceLevel = RelevanceLevel.STANDARD.name
                )
            )
            if (id == -1L) SubscribeOutcome.Duplicate(title) else SubscribeOutcome.Added(id, title, source.subscriptionType)
        }

    /**
     * [url] がフィードならそれを、HTML のページならそこから探したフィードを取得して読む。(フィードの URL, 読んだ内容)。見つからなければ null。
     * フィードの URL はリダイレクトを追った後のもの(同じフィードを別の URL で二重に購読しないため)。
     */
    private suspend fun resolveFeed(url: String): Pair<String, ParsedFeed>? {
        val first = fetchBody(url)
        parse(first)?.let { return first.finalUrl to it }

        // フィードではなかった。ページなら、ページの中からフィードを探す
        val html = first.text()
        val discovered = FeedDiscovery.feedUrlFromHtml(html, first.finalUrl)
            ?: FeedDiscovery.youtubeFeedUrlFromHtml(html).takeIf { isYouTube(first.finalUrl) }
            ?: return null
        val second = fetchBody(discovered)
        return parse(second)?.let { second.finalUrl to it }
    }

    private suspend fun fetchBody(url: String): FeedBody = when (val response = fetcher.fetch(url)) {
        is FeedResponse.Body -> response.body
        // 条件を付けずに取得したので来ない
        FeedResponse.NotModified -> throw FeedFetchException("取得できませんでした")
    }

    private fun parse(body: FeedBody): ParsedFeed? = FeedParser.parse(body.bytes, body.charsetName, body.finalUrl)

    private fun isYouTube(url: String): Boolean {
        val host = try {
            URI(url).host?.lowercase(Locale.ROOT)
        } catch (e: Exception) {
            null
        } ?: return false
        return host == "youtube.com" || host.endsWith(".youtube.com")
    }

    override suspend fun setEnabled(id: Long, enabled: Boolean) = withContext(dispatcherProvider.io) {
        dao.setEnabled(id, enabled)
        frequentSync.get().sync()
    }

    override suspend fun setSchedule(id: Long, interval: CheckInterval, notify: Boolean) = withContext(dispatcherProvider.io) {
        dao.setSchedule(id, interval.name, notify)
        frequentSync.get().sync()
    }

    override suspend fun setFilter(id: Long, include: String, exclude: String) = withContext(dispatcherProvider.io) {
        dao.setFilter(id, FeedFilter.encode(FeedFilter.parse(include)), FeedFilter.encode(FeedFilter.parse(exclude)))
    }

    override suspend fun setRelevanceLevel(id: Long, level: RelevanceLevel) = withContext(dispatcherProvider.io) {
        dao.setRelevanceLevel(id, level.name)
        scorer.scorePending(id)
        Unit
    }

    override suspend fun remove(id: Long) = withContext(dispatcherProvider.io) {
        dao.delete(id)
        frequentSync.get().sync()
    }

    /**
     * 画面(viewModelScope = メインスレッド)から呼ばれるので、確認はまるごと背景で行う。
     * フィードの XML を読むのは重く(1件で数 MB・最大 100 件)、メインスレッドで読むと画面が止まる
     */
    override suspend fun checkNow(id: Long?): FeedCheckSummary = withContext(dispatcherProvider.io) {
        val summary = if (id == null) checker.checkAll(manual = true) else checker.checkOne(id)
        scorer.scorePending(id)
        summary
    }

    override fun observeInbox(): Flow<List<InboxItem>> =
        combine(itemDao.observeNew(), dao.observeAll()) { items, subscriptions ->
            val byId = subscriptions.associateBy { it.id }
            // 関連が低いかは、今の埋め込みモデルの版と基準で決める(モデルを替えたら、作り直すまで判定しない)
            val profile = embeddingProvider.get().profile
            items.mapNotNull { item -> byId[item.subscriptionId]?.let { item.toDomain(it, profile.modelVersion, profile.minRagSimilarity) } }
        }.flowOn(dispatcherProvider.io)

    override fun observeInboxCount(): Flow<Int> = itemDao.observeNewCount().flowOn(dispatcherProvider.io)

    override suspend fun keep(ids: List<Long>): Int = withContext(dispatcherProvider.io) {
        val items = ids.mapNotNull { itemDao.getById(it) }.filter { it.state == InboxState.NEW.name }
        if (items.isEmpty()) return@withContext 0
        val subscriptions = items.map { it.subscriptionId }.distinct().mapNotNull { dao.getById(it) }.associateBy { it.id }
        val links = items.mapNotNull { item ->
            val subscription = subscriptions[item.subscriptionId] ?: return@mapNotNull null
            ImportedLink(url = item.url, title = item.title, tags = FeedChecker.tagsFor(subscription))
        }
        // 保存してから状態を変える(保存に失敗したら受信箱に残り、もう一度押せる)
        val added = bookmarkRepository.get().importLinks(links, folderAsTag = false).added
        itemDao.setState(items.map { it.id }, InboxState.KEPT.name, System.currentTimeMillis())
        added
    }

    override suspend fun dismiss(ids: List<Long>) = withContext(dispatcherProvider.io) {
        itemDao.setState(ids, InboxState.DISMISSED.name, System.currentTimeMillis())
    }

    override suspend fun restore(ids: List<Long>) = withContext(dispatcherProvider.io) {
        itemDao.setState(ids, InboxState.NEW.name, System.currentTimeMillis())
    }
}

internal fun SubscriptionEntity.toDomain(): Subscription = Subscription(
    id = id,
    // 読めない種類(将来の版で増えたもの)は RSS として扱う
    type = SubscriptionType.entries.firstOrNull { it.name == type } ?: SubscriptionType.RSS,
    feedUrl = feedUrl,
    title = title,
    siteUrl = siteUrl,
    createdAt = createdAt,
    enabled = enabled,
    lastCheckedAt = lastCheckedAt,
    failureCount = failureCount,
    lastError = lastError,
    filter = FeedFilter(FeedFilter.decode(includeWords), FeedFilter.decode(excludeWords)),
    relevanceLevel = RelevanceLevel.of(relevanceLevel),
    checkInterval = CheckInterval.of(checkInterval),
    notify = notify
)

internal fun SubscriptionItemEntity.toDomain(subscription: SubscriptionEntity, modelVersion: String, baseline: Double): InboxItem {
    val type = SubscriptionType.entries.firstOrNull { it.name == subscription.type } ?: SubscriptionType.RSS
    val level = RelevanceLevel.of(subscription.relevanceLevel)
    val current = relevance?.takeIf { embeddingVersion == modelVersion }
    return InboxItem(
        id = id,
        subscriptionId = subscriptionId,
        subscriptionTitle = subscription.title,
        subscriptionType = type,
        source = if (type.isSearch) SearchSource.ofFeedUrl(subscription.feedUrl) else null,
        url = url,
        title = title,
        summary = summary,
        publishedAt = publishedAt,
        fetchedAt = fetchedAt,
        relevance = current,
        lowRelevance = level != RelevanceLevel.OFF && current != null && current < Relevance.threshold(baseline, level)
    )
}
