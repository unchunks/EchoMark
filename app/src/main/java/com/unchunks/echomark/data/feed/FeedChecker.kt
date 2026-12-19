package com.unchunks.echomark.data.feed

import androidx.tracing.trace
import androidx.tracing.traceAsync
import com.unchunks.components.feed.FeedFetchException
import com.unchunks.components.feed.FeedFetcher
import com.unchunks.components.feed.FeedItem
import com.unchunks.components.feed.FeedParser
import com.unchunks.components.feed.FeedResponse
import com.unchunks.components.feed.ParsedFeed
import com.unchunks.components.web.isOfflineModeBlock
import com.unchunks.echomark.data.local.dao.SubscriptionDao
import com.unchunks.echomark.data.local.dao.SubscriptionItemDao
import com.unchunks.echomark.data.local.entity.SubscriptionEntity
import com.unchunks.echomark.data.local.entity.SubscriptionItemEntity
import com.unchunks.echomark.data.search.SearchFeeds
import com.unchunks.echomark.domain.subscription.CheckInterval
import com.unchunks.echomark.domain.subscription.FeedCheckSummary
import com.unchunks.echomark.domain.subscription.FeedFilter
import com.unchunks.echomark.domain.subscription.INITIAL_ITEMS_PER_FEED
import com.unchunks.echomark.domain.subscription.InboxState
import com.unchunks.echomark.domain.subscription.MAX_NEW_ITEMS_PER_FEED
import com.unchunks.echomark.domain.subscription.MAX_NEW_ITEMS_PER_RUN
import com.unchunks.echomark.domain.subscription.SearchSource
import com.unchunks.echomark.domain.subscription.SubscriptionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import timber.log.Timber
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

/**
 * 購読しているフィードを確認して、新しい記事・動画を「新着」の受信箱(subscription_items)に入れる(#78)。
 * ブックマークにするのは、利用者が受信箱で「残す」と決めたとき([com.unchunks.echomark.data.subscription.SubscriptionRepositoryImpl.keep])。
 *
 * - 新しいかどうかは「見た記事の目印」([SubscriptionEntity.seenKeys])で決める。削除した記事が、次の確認で戻ってこない
 * - 初めて確認するときは、最新の [INITIAL_ITEMS_PER_FEED] 件だけ受信箱に入れ、ほかは「見た」ことにする(昔の記事を一度に流し込まない)
 * - 1つのフィードから [MAX_NEW_ITEMS_PER_FEED] 件、全体で [MAX_NEW_ITEMS_PER_RUN] 件まで。超えた分は保存せず(「見た」ことにもせず)、次の確認に回る
 * - フィードの ID が変わって古い記事が新しく見えたときに流れ込まないよう、日付が分かる記事は、購読を始めた日・前回確認できた日より
 *   [GRACE_MILLIS] 以上前のものを保存せずに「見た」ことにする
 * - 受信箱に入れるだけなので、ページの取得と要約はしない(残したものだけ、ブックマークとしていつもの処理に回る)
 * - 続けて失敗しているフィードは、[BACKOFF_FAILURES] 回を超えたら [BACKOFF_MILLIS] ごとにしか確認しない(手動の確認は除く)
 * - サイトの検索の購読([SubscriptionType.PAPER]・[SubscriptionType.SEARCH])は、タイトル(キーワードなど)を取得した内容で書き換えない。
 *   タグはキーワードなどとサイトの名前。検索に出てくるのが遅れるので、新着とみなす日付の余裕を [SEARCH_GRACE_MILLIS] に広げる
 * - 絞り込み([SubscriptionEntity.includeWords]・[SubscriptionEntity.excludeWords])はタイトルと説明・要旨で決め、外れた記事は入れずに「見た」ことにする
 * - arXiv・GDELT は短い間に続けて問い合わせると断られるので、同じサイトへの問い合わせは [SearchSource.requestSpacingMillis] ずつ空ける
 */
class FeedChecker @Inject constructor(
    private val subscriptionDao: SubscriptionDao,
    private val fetcher: FeedFetcher,
    private val itemDao: SubscriptionItemDao
) {

    /** 有効なすべてのフィードを確認する。[maxNew] は全体で新しく保存する記事の上限。[manual] は利用者が押した確認(失敗の間引きをしない) */
    suspend fun checkAll(maxNew: Int = MAX_NEW_ITEMS_PER_RUN, manual: Boolean = false, now: Long = System.currentTimeMillis()): FeedCheckSummary =
        check(subscriptionDao.getEnabled(), maxNew, manual, now)

    /**
     * 毎晩より頻繁に確認する購読([CheckInterval])のうち、前の確認から間隔が経ったものだけを確認する(1時間ごとの定期の仕事から)。
     * 毎晩の購読は夜間の確認に任せる
     */
    suspend fun checkDue(now: Long = System.currentTimeMillis()): FeedCheckSummary {
        val due = subscriptionDao.getEnabled().filter { subscription ->
            val interval = CheckInterval.of(subscription.checkInterval).intervalMillis ?: return@filter false
            val last = subscription.lastCheckedAt ?: return@filter true
            now - last >= interval - CheckInterval.TOLERANCE_MILLIS
        }
        if (due.isEmpty()) return FeedCheckSummary()
        return check(due, MAX_NEW_ITEMS_PER_RUN, manual = false, now = now)
    }

    /** 1つのフィードを確認する(購読を追加した直後・手動の確認)。無い・無効なら何もしない。 */
    suspend fun checkOne(id: Long, maxNew: Int = MAX_NEW_ITEMS_PER_RUN, now: Long = System.currentTimeMillis()): FeedCheckSummary {
        val subscription = subscriptionDao.getById(id)?.takeIf { it.enabled } ?: return FeedCheckSummary()
        return check(listOf(subscription), maxNew, manual = true, now = now)
    }

    private class Pending(
        val subscription: SubscriptionEntity,
        val title: String,
        val siteUrl: String?,
        val etag: String?,
        val lastModified: String?,
        val plan: Plan
    )

    private suspend fun check(subscriptions: List<SubscriptionEntity>, maxNew: Int, manual: Boolean, now: Long): FeedCheckSummary =
        // Perfetto で確認全体の長さを見られるように(端末で重さを調べるとき)
        traceAsync(TRACE_CHECK, nextTraceCookie()) { checkTraced(subscriptions, maxNew, manual, now) }

    private suspend fun checkTraced(subscriptions: List<SubscriptionEntity>, maxNew: Int, manual: Boolean, now: Long): FeedCheckSummary {
        // 長く確認していないものを先に(上限で打ち切っても、同じフィードばかり確認して残りが後回しにならない)
        val ordered = subscriptions.sortedWith(compareBy({ it.lastCheckedAt ?: Long.MIN_VALUE }, { it.id }))
        var remaining = maxNew
        var checked = 0
        var failed = 0
        val pending = mutableListOf<Pending>()
        val askedSources = mutableSetOf<SearchSource>()

        for (subscription in ordered) {
            if (remaining <= 0) break
            if (!manual && isBackedOff(subscription, now)) continue
            checked++
            try {
                val source = if (subscription.isSearch) SearchSource.ofFeedUrl(subscription.feedUrl) else null
                if (source != null && source.requestSpacingMillis > 0) {
                    if (!askedSources.add(source)) delay(source.requestSpacingMillis)
                }
                when (val response = fetcher.fetch(subscription.feedUrl, subscription.etag, subscription.lastModified)) {
                    FeedResponse.NotModified -> subscriptionDao.recordNotModified(subscription.id, now)
                    is FeedResponse.Body -> {
                        val parsed = trace(TRACE_PARSE) {
                            parse(subscription, response.body.bytes, response.body.charsetName, response.body.finalUrl)
                        }
                        if (parsed == null) {
                            failed++
                            val message = if (subscription.isSearch) NOT_A_SEARCH_RESULT_MESSAGE else NOT_A_FEED_MESSAGE
                            subscriptionDao.recordFailure(subscription.id, now, message)
                        } else {
                            val plan = planNewItems(subscription, parsed.items, now, minOf(MAX_NEW_ITEMS_PER_FEED, remaining))
                            remaining -= plan.toSave.size
                            // 論文の検索は、キーワード・検索画面の URL を持ち続ける(検索の結果のタイトル・リンクで書き換えない)
                            val isSearch = subscription.isSearch
                            pending += Pending(
                                subscription,
                                if (isSearch) subscription.title else parsed.title,
                                if (isSearch) null else parsed.siteUrl,
                                response.body.etag,
                                response.body.lastModified,
                                plan
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // オフラインモードにされた。フィードの失敗には数えず、残りも確かめずに終える(次の確認に回る)
                if (e.isOfflineModeBlock()) {
                    checked--
                    break
                }
                failed++
                if (e is FeedFetchException) {
                    subscriptionDao.recordFailure(subscription.id, now, failureMessage(e.message))
                } else {
                    Timber.w(e, "フィードの確認に失敗: %s", subscription.feedUrl)
                    subscriptionDao.recordFailure(subscription.id, now, "確認できませんでした")
                }
            }
        }

        // 新着は受信箱に入れる(ブックマークにするのは利用者が「残す」と決めたとき)。同じ購読の同じ記事は入れない
        val items = pending.flatMap { p ->
            p.plan.toSave.map { item ->
                SubscriptionItemEntity(
                    subscriptionId = p.subscription.id,
                    itemKey = item.key,
                    url = item.url,
                    title = item.title,
                    summary = item.summary,
                    publishedAt = item.publishedAt,
                    fetchedAt = now,
                    state = InboxState.NEW.name
                )
            }
        }
        val added = if (items.isEmpty()) 0 else itemDao.insertIgnore(items).count { it != -1L }
        for (p in pending) {
            subscriptionDao.recordSuccess(
                id = p.subscription.id,
                title = p.title.ifBlank { p.subscription.title },
                siteUrl = p.siteUrl,
                checkedAt = now,
                etag = p.etag,
                lastModified = p.lastModified,
                seenKeys = p.plan.seenKeys
            )
        }
        // 受信箱が古い行でふくらまないよう、確認のたびに片付ける
        itemDao.deleteOld(before = now - HANDLED_ITEM_RETENTION_MILLIS, newBefore = now - NEW_ITEM_RETENTION_MILLIS)
        return FeedCheckSummary(checked = checked, failed = failed, added = added)
    }

    /** 取得した内容を読む。論文の検索は、Atom(arXiv)でなければ Europe PMC の JSON として読む */
    private fun parse(subscription: SubscriptionEntity, bytes: ByteArray, charsetName: String?, finalUrl: String): ParsedFeed? {
        if (!subscription.isSearch) return FeedParser.parse(bytes, charsetName, finalUrl)
        val feed = FeedParser.parse(bytes, charsetName, finalUrl) ?: return SearchFeeds.parseEuropePmc(bytes)
        return feed.copy(items = SearchFeeds.normalizeArxivItems(feed.items))
    }

    private fun isBackedOff(subscription: SubscriptionEntity, now: Long): Boolean =
        subscription.failureCount >= BACKOFF_FAILURES &&
            now - (subscription.lastCheckedAt ?: 0L) < BACKOFF_MILLIS

    /** 新しく保存する記事 [toSave] と、確認後の見た記事の目印 [seenKeys] */
    class Plan(val toSave: List<FeedItem>, val seenKeys: String)

    companion object {
        /** 日付が分かる記事を新着とみなす境目の余裕(前回確認した日・購読を始めた日より、これ以上古いものは新着にしない) */
        val GRACE_MILLIS: Long = TimeUnit.DAYS.toMillis(2)

        /**
         * サイトの検索での余裕。論文の日付は投稿・公開の日で、検索に出てくるのは数日(週末をはさむ・索引に入るのを待つ)遅れる。
         * はてなブックマークも、決まった人数にブックマークされてから検索に出る。そのため、ふつうのフィードより長く取る。
         * 同じものは見た記事の目印で二重に保存しない
         */
        val SEARCH_GRACE_MILLIS: Long = TimeUnit.DAYS.toMillis(14)

        /** 残した・捨てた新着を受信箱の表から消すまでの日数(同じ記事が戻ってこないのは見た記事の目印による) */
        val HANDLED_ITEM_RETENTION_MILLIS: Long = TimeUnit.DAYS.toMillis(30)

        /** 手を付けていない新着を受信箱から消すまでの日数 */
        val NEW_ITEM_RETENTION_MILLIS: Long = TimeUnit.DAYS.toMillis(60)

        /**
         * 新着を残してブックマークにするときに付けるタグ。購読の名前(キーワード・フィードのタイトル)と、
         * YouTube なら「YouTube」、サイトの検索ならサイトの名前
         */
        internal fun tagsFor(subscription: SubscriptionEntity): List<String> = buildList {
            val feedTag = tagOf(subscription.title)
            if (feedTag.isNotEmpty()) add(feedTag)
            if (subscription.type == SubscriptionType.YOUTUBE.name) add("YouTube")
            if (subscription.isSearch) SearchSource.ofFeedUrl(subscription.feedUrl)?.let { add(it.tag) }
        }

        /** 続けて失敗したら間引きを始める回数 */
        const val BACKOFF_FAILURES = 5

        /** 間引いたあとの確認の間隔 */
        val BACKOFF_MILLIS: Long = TimeUnit.DAYS.toMillis(7)

        /** 見た記事の目印として覚える最大数(1つのフィードから読む最大数より十分多くする) */
        const val MAX_SEEN_KEYS = 500

        private const val TRACE_CHECK = "FeedChecker.check"
        private const val TRACE_PARSE = "FeedParser.parse"
        private val traceCookies = AtomicInteger()
        private fun nextTraceCookie(): Int = traceCookies.incrementAndGet()

        private const val NOT_A_FEED_MESSAGE = "フィードとして読めませんでした(RSS・Atom ではありません)"
        private const val NOT_A_SEARCH_RESULT_MESSAGE = "検索の結果として読めませんでした"
        private const val MAX_TAG_CHARS = 40

        /** 取得の失敗の理由を、利用者に見せる文にする(混み合って断られたときは、そう伝える) */
        internal fun failureMessage(message: String?): String = when {
            message == null -> "取得できませんでした"
            message.contains("HTTP 429") || message.contains("HTTP 503") -> "サイトが混み合っていて断られました。あとでもう一度確認します"
            else -> message
        }

        /** フィードのタイトルからタグの名前を作る(前後の空白を除き、長すぎるものは切る) */
        internal fun tagOf(title: String): String = title.trim().take(MAX_TAG_CHARS).trim()

        /** 絞り込みに使う文(タイトルと説明・要旨) */
        private fun textOf(item: FeedItem): String = listOfNotNull(item.title, item.summary).joinToString("\n")

        /**
         * 取得した [items] のうち、新しく保存するものと、確認後の見た記事の目印を決める。
         * [limit] はこのフィードで新しく保存する最大数。
         */
        internal fun planNewItems(subscription: SubscriptionEntity, items: List<FeedItem>, now: Long, limit: Int): Plan {
            val seen = subscription.seenKeys.split('\n').filter { it.isNotEmpty() }
            val seenSet = seen.toHashSet()
            // 新しい順(日付が分かるものは日付で。分からないものはフィードの並びのまま後ろに)
            val sorted = items.withIndex()
                .sortedWith(compareBy({ it.value.publishedAt == null }, { -(it.value.publishedAt ?: 0L) }, { it.index }))
                .map { it.value }

            val filter = FeedFilter(FeedFilter.decode(subscription.includeWords), FeedFilter.decode(subscription.excludeWords))
            val firstCheck = subscription.lastSuccessAt == null
            val toSave: List<FeedItem>
            val skipped: List<FeedItem>
            if (firstCheck) {
                toSave = sorted.filter { filter.accepts(textOf(it)) }.take(minOf(INITIAL_ITEMS_PER_FEED, limit))
                // 初めての確認では、保存しなかった分も含め、いま載っているものは全部「見た」ことにする
                skipped = sorted - toSave.toSet()
            } else {
                val grace = if (subscription.isSearch) SEARCH_GRACE_MILLIS else GRACE_MILLIS
                val watermark = maxOf(subscription.createdAt, subscription.lastSuccessAt ?: 0L) - grace
                val unseen = sorted.filter { it.key !in seenSet }
                val (accepted, rejected) = unseen.partition { filter.accepts(textOf(it)) }
                val fresh = accepted.filter { item -> item.publishedAt.let { it == null || it >= watermark } }
                toSave = fresh.take(limit)
                // 古い日付の記事・絞り込みで外れた記事は保存せず「見た」ことにする。上限で保存しなかった新着は、次の確認に回すので「見た」にしない
                skipped = rejected + accepted.filter { item -> item.publishedAt.let { it != null && it < watermark } }
            }
            val newSeen = (seen + toSave.map { it.key } + skipped.map { it.key }).distinct().takeLast(MAX_SEEN_KEYS)
            return Plan(toSave, newSeen.joinToString("\n"))
        }
    }
}

/** サイトの検索の購読(論文・キーワード・タグ)か */
internal val SubscriptionEntity.isSearch: Boolean
    get() = type == SubscriptionType.PAPER.name || type == SubscriptionType.SEARCH.name
