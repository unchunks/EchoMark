package com.unchunks.echomark.data.feed

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.unchunks.components.feed.FeedItem
import com.unchunks.components.testing.TestDispatcherProvider
import com.unchunks.echomark.data.local.AppDatabase
import com.unchunks.echomark.data.local.dao.SubscriptionDao
import com.unchunks.echomark.data.local.dao.SubscriptionItemDao
import com.unchunks.echomark.data.local.entity.SubscriptionEntity
import com.unchunks.echomark.data.local.entity.SubscriptionItemEntity
import com.unchunks.echomark.di.NetworkModule
import com.unchunks.echomark.domain.subscription.INITIAL_ITEMS_PER_FEED
import com.unchunks.echomark.domain.subscription.MAX_NEW_ITEMS_PER_FEED
import com.unchunks.echomark.domain.subscription.SubscriptionType
import com.unchunks.echomark.testing.FakeNetworkGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/** 購読しているフィードの確認(新着の判定・上限・失敗の扱い)。本物の DB とローカルのサーバーで確かめる。 */
@RunWith(AndroidJUnit4::class)
class FeedCheckerTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: SubscriptionDao
    private lateinit var server: MockWebServer
    private lateinit var itemDao: SubscriptionItemDao

    /** これより後に受信箱へ入ったものを「今回届いたもの」として見る */
    private var savedAfterId = 0L
    private lateinit var checker: FeedChecker

    private val hour = TimeUnit.HOURS.toMillis(1)
    private val day = TimeUnit.DAYS.toMillis(1)

    /** 購読を始めた日時。確認の日時はこれより後にする */
    private val base = 1_700_000_000_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        dao = db.subscriptionDao()
        server = MockWebServer()
        server.start()
        itemDao = db.subscriptionItemDao()
        val fetcher = echoMarkFeedFetcher(OkHttpClient(), TestDispatcherProvider(Dispatchers.Unconfined)) { true }
        checker = FeedChecker(dao, fetcher, itemDao)
    }

    @After
    fun tearDown() {
        server.close()
        db.close()
    }

    /** [items] は (記事の ID, 公開日時)。新しいものが先 */
    private fun rss(title: String = "開発ブログ", items: List<Pair<String, Long?>>): String {
        val body = items.joinToString("") { (id, time) ->
            val date = time?.let { "<pubDate>${DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC))}</pubDate>" }.orEmpty()
            "<item><title>記事 $id</title><link>https://example.com/posts/$id</link><guid isPermaLink=\"false\">$id</guid>$date</item>"
        }
        return "<?xml version=\"1.0\"?><rss version=\"2.0\"><channel><title>$title</title><link>https://example.com/</link>$body</channel></rss>"
    }

    private fun enqueueFeed(xml: String, code: Int = 200) {
        server.enqueue(MockResponse.Builder().code(code).addHeader("Content-Type", "application/rss+xml").body(xml).build())
    }

    private suspend fun subscribe(path: String = "/feed.xml", type: SubscriptionType = SubscriptionType.RSS, enabled: Boolean = true): Long =
        dao.insertIgnore(
            SubscriptionEntity(
                type = type.name, feedUrl = server.url(path).toString(), title = "登録時のタイトル", createdAt = base, enabled = enabled
            )
        )

    /** 受信箱に届いた記事(前回の [clearSaved] より後。入った順) */
    private suspend fun savedItems() = itemDao.getAll().filter { it.id > savedAfterId }

    private suspend fun savedUrls() = savedItems().map { it.url }

    private suspend fun clearSaved() {
        savedAfterId = itemDao.getAll().maxOfOrNull { it.id } ?: 0L
    }

    @Test
    fun 初めての確認では最新の数件だけ受信箱に入れ_ほかは見たことにする() = runBlocking {
        val id = subscribe()
        val total = INITIAL_ITEMS_PER_FEED + 5
        enqueueFeed(rss(items = (1..total).map { "p$it" to base + it * hour }))

        val summary = checker.checkAll(now = base + day)

        assertEquals(INITIAL_ITEMS_PER_FEED, summary.added)
        // 新しい順(日付の大きい順)
        assertEquals((total downTo 6).map { "https://example.com/posts/p$it" }, savedUrls())
        assertTrue(savedItems().all { it.state == "NEW" && it.fetchedAt == base + day && it.subscriptionId == id })
        val row = dao.getById(id)!!
        assertEquals(total, row.seenKeys.split('\n').size)
        assertEquals(base + day, row.lastSuccessAt)
        assertEquals("開発ブログ", row.title)
        assertEquals("https://example.com/", row.siteUrl)
        assertNull(row.lastError)
    }

    @Test
    fun オフラインモードで断られたらフィードの失敗に数えずにやめる() = runBlocking {
        val id = subscribe()
        subscribe(path = "/other.xml")
        val offlineClient = NetworkModule.baseOkHttpClient(FakeNetworkGate(offline = true))
        val offlineChecker = FeedChecker(dao, echoMarkFeedFetcher(offlineClient, TestDispatcherProvider(Dispatchers.Unconfined)) { true }, itemDao)

        val summary = offlineChecker.checkAll(now = base + day)

        assertEquals(0, summary.checked)
        assertEquals(0, summary.failed)
        assertNull(dao.getById(id)!!.lastError)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun 二回目からは見ていない新着だけ保存する() = runBlocking {
        subscribe()
        enqueueFeed(rss(items = (1..5).map { "p$it" to base + it * hour }))
        checker.checkAll(now = base + day)
        clearSaved()

        enqueueFeed(rss(items = listOf("p7" to base + day + 2 * hour, "p6" to base + day + hour) + (1..5).map { "p$it" to base + it * hour }))
        val summary = checker.checkAll(now = base + 2 * day)

        assertEquals(2, summary.added)
        assertEquals(listOf("p7", "p6").map { "https://example.com/posts/$it" }, savedUrls())
    }

    @Test
    fun 捨てた記事は次の確認で戻らない() = runBlocking {
        subscribe()
        val items = (1..5).map { "p$it" to base + it * hour }
        enqueueFeed(rss(items = items))
        checker.checkAll(now = base + day)
        // 届いたものをすべて捨てた状態にする
        itemDao.setState(itemDao.getAll().map { it.id }, "DISMISSED", base + day)
        clearSaved()

        enqueueFeed(rss(items = items))
        val summary = checker.checkAll(now = base + 2 * day)

        assertEquals(0, summary.added)
        assertTrue(savedItems().isEmpty())
    }

    @Test
    fun 記事の説明も受信箱に入れる() = runBlocking {
        subscribe()
        enqueueFeed(
            "<rss version=\"2.0\"><channel><title>t</title><item><title>記事</title><link>https://example.com/a</link>" +
                "<description>&lt;p&gt;記事の説明&lt;/p&gt;</description></item></channel></rss>"
        )

        checker.checkAll(now = base + day)

        val item = savedItems().single()
        assertEquals("記事", item.title)
        assertEquals("記事の説明", item.summary)
    }

    @Test
    fun 古い受信箱の行は確認のたびに片付ける() = runBlocking {
        val id = subscribe()
        val now = base + 100 * day
        itemDao.insertIgnore(
            listOf(
                item(id, "old-kept", fetchedAt = now - 40 * day, state = "KEPT", changedAt = now - 31 * day),
                item(id, "recent-dismissed", fetchedAt = now - 40 * day, state = "DISMISSED", changedAt = now - day),
                item(id, "old-new", fetchedAt = now - 61 * day, state = "NEW"),
                item(id, "recent-new", fetchedAt = now - 59 * day, state = "NEW")
            )
        )
        server.enqueue(MockResponse.Builder().code(304).build())

        checker.checkAll(now = now, manual = true)

        assertEquals(listOf("recent-dismissed", "recent-new"), itemDao.getAll().map { it.itemKey })
    }

    private fun item(subscriptionId: Long, key: String, fetchedAt: Long, state: String, changedAt: Long? = null) = SubscriptionItemEntity(
        subscriptionId = subscriptionId, itemKey = key, url = "https://example.com/$key", title = key,
        fetchedAt = fetchedAt, state = state, stateChangedAt = changedAt
    )

    @Test
    fun 古い日付の見ていない記事は保存せず見たことにする() = runBlocking {
        val id = subscribe()
        enqueueFeed(rss(items = listOf("p1" to base + hour)))
        checker.checkAll(now = base + day)
        clearSaved()

        // フィードの ID が振り直されて、購読を始める前の古い記事が「新しい ID」で並んだ
        enqueueFeed(rss(items = listOf("new" to base + day + hour, "old1" to base - 30 * day, "old2" to base - 60 * day, "p1" to base + hour)))
        val summary = checker.checkAll(now = base + 2 * day)

        assertEquals(1, summary.added)
        assertEquals(listOf("https://example.com/posts/new"), savedUrls())
        val seen = dao.getById(id)!!.seenKeys.split('\n').toSet()
        assertTrue(seen.containsAll(listOf("old1", "old2", "new", "p1")))
    }

    @Test
    fun 日付の無い記事も新着として扱い_目印で二重に保存しない() = runBlocking {
        subscribe()
        enqueueFeed(rss(items = listOf("a" to null)))
        checker.checkAll(now = base + day)
        clearSaved()

        enqueueFeed(rss(items = listOf("b" to null, "a" to null)))
        val first = checker.checkAll(now = base + 2 * day)
        enqueueFeed(rss(items = listOf("b" to null, "a" to null)))
        val second = checker.checkAll(now = base + 3 * day)

        assertEquals(1, first.added)
        assertEquals(0, second.added)
        assertEquals(listOf("https://example.com/posts/b"), savedUrls())
    }

    @Test
    fun 一つのフィードから一回に入れる数に上限がある_残りは次の確認に回る() = runBlocking {
        val id = subscribe()
        enqueueFeed(rss(items = listOf("seed" to base)))
        checker.checkAll(now = base + day)
        clearSaved()
        val count = MAX_NEW_ITEMS_PER_FEED * 2 + 5
        val burst = (1..count).map { "n$it" to base + day + it * 60_000L }.reversed()

        enqueueFeed(rss(items = burst + ("seed" to base)))
        assertEquals(MAX_NEW_ITEMS_PER_FEED, checker.checkAll(now = base + 2 * day).added)
        enqueueFeed(rss(items = burst + ("seed" to base)))
        assertEquals(MAX_NEW_ITEMS_PER_FEED, checker.checkAll(now = base + 3 * day).added)
        enqueueFeed(rss(items = burst + ("seed" to base)))
        assertEquals(5, checker.checkAll(now = base + 4 * day).added)

        assertEquals(count, savedUrls().toSet().size)
        assertNotNull(dao.getById(id))
    }

    @Test
    fun 全体で一回に入れる数に上限がある_確認しなかったフィードは次に先に確認する() = runBlocking {
        // 4 つのフィードに、それぞれ新着が 10 件ずつ。全体の上限を 25 件にして確かめる
        val ids = (1..4).map { subscribe("/feed$it.xml") }
        // 前回確認した日時を変えて、確認の順番を決める(古いものが先)
        ids.forEachIndexed { index, id -> dao.recordSuccess(id, "f$index", null, base + index * hour, null, null, "seed$index") }
        repeat(3) { index ->
            enqueueFeed(rss("f$index", (1..10).map { "f$index-$it" to base + day + it * hour }))
        }

        val summary = checker.checkAll(maxNew = 25, now = base + 2 * day)

        assertEquals(25, summary.added)
        assertEquals(3, summary.checked)
        // 4 つ目のフィードは上限に達したので確認しなかった(取得もしていない)
        assertEquals(3, server.requestCount)
        assertEquals(base + 3 * hour, dao.getById(ids[3])!!.lastCheckedAt)
    }

    @Test
    fun 残すときのタグは購読の名前とYouTubeとサイトの名前() {
        fun entity(type: SubscriptionType, title: String, feedUrl: String = "https://example.com/feed") =
            SubscriptionEntity(type = type.name, feedUrl = feedUrl, title = title, createdAt = 0L)

        assertEquals(listOf("ブログ A"), FeedChecker.tagsFor(entity(SubscriptionType.RSS, " ブログ A ")))
        assertEquals(listOf("チャンネル B", "YouTube"), FeedChecker.tagsFor(entity(SubscriptionType.YOUTUBE, "チャンネル B")))
        assertEquals(
            listOf("diffusion", "arXiv"),
            FeedChecker.tagsFor(entity(SubscriptionType.PAPER, "diffusion", "https://export.arxiv.org/api/query?search_query=all%3Adiffusion"))
        )
    }

    @Test
    fun 変わっていなければ確認の記録だけ更新する() = runBlocking {
        val id = subscribe()
        dao.recordSuccess(id, "t", null, base, "\"v1\"", "Mon, 01 Jan 2024 00:00:00 GMT", "x")
        server.enqueue(MockResponse.Builder().code(304).build())

        val summary = checker.checkAll(now = base + day)

        assertEquals(0, summary.added)
        assertEquals(0, summary.failed)
        val row = dao.getById(id)!!
        assertEquals(base + day, row.lastCheckedAt)
        assertEquals("x", row.seenKeys)
        assertEquals("\"v1\"", server.takeRequest().headers["If-None-Match"])
    }

    @Test
    fun 取得に失敗したら理由と回数を記録して他のフィードを続ける() = runBlocking {
        val bad = subscribe("/bad.xml")
        val good = subscribe("/good.xml")
        server.enqueue(MockResponse.Builder().code(500).build())
        enqueueFeed(rss("良いフィード", listOf("g1" to base + hour)))

        val summary = checker.checkAll(now = base + day)

        assertEquals(1, summary.failed)
        assertEquals(1, summary.added)
        val failedRow = dao.getById(bad)!!
        assertEquals(1, failedRow.failureCount)
        assertTrue(failedRow.lastError!!.contains("500"))
        assertNull(dao.getById(good)!!.lastError)
    }

    @Test
    fun フィードでないページは失敗として記録する() = runBlocking {
        val id = subscribe()
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/html").body("<html><body>ページです</body></html>").build())

        val summary = checker.checkAll(now = base + day)

        assertEquals(1, summary.failed)
        assertTrue(dao.getById(id)!!.lastError!!.contains("フィード"))
    }

    @Test
    fun 成功したら失敗の記録を消す() = runBlocking {
        val id = subscribe()
        dao.recordFailure(id, base, "前の失敗")
        enqueueFeed(rss(items = listOf("p1" to base + hour)))

        checker.checkAll(now = base + day, manual = true)

        val row = dao.getById(id)!!
        assertEquals(0, row.failureCount)
        assertNull(row.lastError)
    }

    @Test
    fun 続けて失敗しているフィードは夜間の確認では間引き_手動なら確認する() = runBlocking {
        val id = subscribe()
        repeat(FeedChecker.BACKOFF_FAILURES) { dao.recordFailure(id, base, "失敗") }
        enqueueFeed(rss(items = listOf("p1" to base + hour)))

        val night = checker.checkAll(now = base + day)
        assertEquals(0, night.checked)
        assertEquals(0, server.requestCount)

        // 間引きの間隔を過ぎたら確認する
        val later = checker.checkAll(now = base + FeedChecker.BACKOFF_MILLIS + day)
        assertEquals(1, later.checked)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun 手動の確認は間引きを無視する() = runBlocking {
        val id = subscribe()
        repeat(FeedChecker.BACKOFF_FAILURES) { dao.recordFailure(id, base, "失敗") }
        enqueueFeed(rss(items = listOf("p1" to base + hour)))

        val summary = checker.checkOne(id, now = base + day)

        assertEquals(1, summary.checked)
    }

    @Test
    fun オフにした購読は確認しない() = runBlocking {
        val id = subscribe(enabled = false)

        val all = checker.checkAll(now = base + day)
        val one = checker.checkOne(id, now = base + day)

        assertEquals(0, all.checked)
        assertEquals(0, one.checked)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun 見た記事の目印は上限の数までしか覚えない() {
        val seen = (1..FeedChecker.MAX_SEEN_KEYS + 100).joinToString("\n") { "old$it" }
        val subscription = SubscriptionEntity(type = "RSS", feedUrl = "https://example.com/f", title = "t", createdAt = 0L, seenKeys = seen, lastSuccessAt = 1L)
        val item = FeedItem("fresh", "https://example.com/fresh", "新しい", publishedAt = null)

        val plan = FeedChecker.planNewItems(subscription, listOf(item), now = 10L, limit = 10)

        val keys = plan.seenKeys.split('\n')
        assertEquals(FeedChecker.MAX_SEEN_KEYS, keys.size)
        assertEquals("fresh", keys.last())
        assertFalse("old1" in keys)
    }

    // ---- 論文のキーワード検索 ----

    private suspend fun subscribePaper(path: String = "/api/query", keywords: String = "diffusion robot"): Long =
        dao.insertIgnore(
            SubscriptionEntity(
                type = SubscriptionType.PAPER.name, feedUrl = server.url(path).toString(), title = keywords,
                siteUrl = "https://arxiv.org/search/?query=diffusion+robot", createdAt = base
            )
        )

    /** arXiv の API の形の Atom。[papers] は (arXiv の番号と版, 投稿日時)。新しいものが先 */
    private fun arxivAtom(papers: List<Pair<String, Long>>): String {
        val entries = papers.joinToString("") { (id, time) ->
            val date = DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(time))
            "<entry><id>http://arxiv.org/abs/$id</id><title>Paper\n  $id</title><updated>$date</updated>" +
                "<link href=\"https://arxiv.org/abs/$id\" rel=\"alternate\" type=\"text/html\"/>" +
                "<link href=\"https://arxiv.org/pdf/$id\" rel=\"related\" type=\"application/pdf\" title=\"pdf\"/>" +
                "<published>$date</published></entry>"
        }
        return "<?xml version='1.0' encoding='UTF-8'?><feed xmlns=\"http://www.w3.org/2005/Atom\">" +
            "<title>arXiv Query: search_query=all:diffusion</title>" +
            "<link href=\"https://arxiv.org/api/query?search_query=all:diffusion\" type=\"application/atom+xml\"/>$entries</feed>"
    }

    @Test
    fun 論文の検索はキーワードをタイトルのまま持ち_版を除いたURLで受信箱に入れる() = runBlocking {
        val id = subscribePaper()
        enqueueFeed(arxivAtom((1..5).map { "2611.0000${it}v1" to base + it * hour }))

        val summary = checker.checkAll(now = base + day)

        assertEquals(5, summary.added)
        assertEquals((5 downTo 1).map { "https://arxiv.org/abs/2611.0000$it" }, savedUrls())
        assertEquals("Paper 2611.00005v1", savedItems().first().title)
        val row = dao.getById(id)!!
        assertEquals("diffusion robot", row.title)
        assertEquals("https://arxiv.org/search/?query=diffusion+robot", row.siteUrl)
        assertNull(row.lastError)
    }

    @Test
    fun 論文の新しい版は新着として保存しない() = runBlocking {
        subscribePaper()
        enqueueFeed(arxivAtom(listOf("2611.00001v1" to base + hour)))
        checker.checkAll(now = base + day)
        clearSaved()

        // 同じ論文の v2 と、新しい論文
        enqueueFeed(arxivAtom(listOf("2611.00002v1" to base + day + hour, "2611.00001v2" to base + hour)))
        val summary = checker.checkAll(now = base + 2 * day)

        assertEquals(1, summary.added)
        assertEquals(listOf("https://arxiv.org/abs/2611.00002"), savedUrls())
    }

    @Test
    fun 論文は検索に遅れて出てきても数日前の投稿なら保存する() = runBlocking {
        subscribePaper()
        enqueueFeed(arxivAtom(listOf("2611.00001v1" to base + hour)))
        checker.checkAll(now = base + 10 * day)
        clearSaved()

        // 前回の確認(10日目)より5日前に投稿され、いま検索に出てきた論文。ふつうのフィードなら古いものとして見送る
        enqueueFeed(arxivAtom(listOf("2611.00009v1" to base + 5 * day, "2611.00001v1" to base + hour)))
        val summary = checker.checkAll(now = base + 11 * day)

        assertEquals(1, summary.added)
        assertEquals(listOf("https://arxiv.org/abs/2611.00009"), savedUrls())
    }

    @Test
    fun EuropePMCの検索の結果から論文を保存する() = runBlocking {
        val id = subscribePaper(path = "/europepmc/webservices/rest/search", keywords = "CRISPR")
        val json = """{"resultList":{"result":[
            {"id":"PPR2","source":"PPR","doi":"10.1101/2026.11.20.000002","title":"新しいプレプリント","firstPublicationDate":"2026-11-20"},
            {"id":"PPR1","source":"PPR","doi":"10.1101/2026.11.19.000001","title":"前のプレプリント","firstPublicationDate":"2026-11-19"}
        ]}}"""
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json").body(json).build())

        val summary = checker.checkAll(now = base + day)

        assertEquals(2, summary.added)
        assertEquals(listOf("https://doi.org/10.1101/2026.11.20.000002", "https://doi.org/10.1101/2026.11.19.000001"), savedUrls())
        assertEquals("CRISPR", dao.getById(id)!!.title)
    }

    @Test
    fun 検索の結果として読めなければ失敗を記録する() = runBlocking {
        val id = subscribePaper()
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/html").body("<html><body>maintenance</body></html>").build())

        val summary = checker.checkAll(now = base + day)

        assertEquals(1, summary.failed)
        assertEquals("検索の結果として読めませんでした", dao.getById(id)!!.lastError)
    }

    @Test
    fun 混み合って断られたときはそう伝える() = runBlocking {
        val id = subscribePaper()
        enqueueFeed("", code = 429)

        checker.checkAll(now = base + day)

        assertEquals("サイトが混み合っていて断られました。あとでもう一度確認します", dao.getById(id)!!.lastError)
    }

    @Test
    fun キーワード検索の購読もタイトルを書き換えない() = runBlocking {
        val id = dao.insertIgnore(
            SubscriptionEntity(
                type = SubscriptionType.SEARCH.name, feedUrl = server.url("/q/x").toString(), title = "生成AI", createdAt = base
            )
        )
        val hatena = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\" " +
            "xmlns=\"http://purl.org/rss/1.0/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><channel><title>検索結果</title>" +
            "<link>https://b.hatena.ne.jp/q/x</link></channel>" +
            "<item rdf:about=\"https://blog.example.jp/entry/1\"><title>記事</title><link>https://blog.example.jp/entry/1</link>" +
            "<dc:date>2026-11-23T02:12:25Z</dc:date></item></rdf:RDF>"
        enqueueFeed(hatena)

        val summary = checker.checkAll(now = base + day)

        assertEquals(1, summary.added)
        assertEquals(listOf("https://blog.example.jp/entry/1"), savedUrls())
        val row = dao.getById(id)!!
        assertEquals("生成AI", row.title)
        assertNull(row.siteUrl)
    }

    // ---- 絞り込み ----

    private suspend fun subscribeFiltered(include: List<String> = emptyList(), exclude: List<String> = emptyList()): Long =
        dao.insertIgnore(
            SubscriptionEntity(
                type = SubscriptionType.RSS.name, feedUrl = server.url("/feed.xml").toString(), title = "開発ブログ", createdAt = base,
                includeWords = include.joinToString("\n"), excludeWords = exclude.joinToString("\n")
            )
        )

    /** [items] は (記事の ID, タイトル)。新しいものが先(1時間ずつ古くなる) */
    private fun rssWithTitles(items: List<Pair<String, String>>, newest: Long): String {
        val body = items.withIndex().joinToString("") { (index, item) ->
            val date = DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.ofEpochMilli(newest - index * hour).atOffset(ZoneOffset.UTC))
            "<item><title>${item.second}</title><link>https://example.com/posts/${item.first}</link>" +
                "<guid isPermaLink=\"false\">${item.first}</guid><pubDate>$date</pubDate></item>"
        }
        return "<?xml version=\"1.0\"?><rss version=\"2.0\"><channel><title>開発ブログ</title>$body</channel></rss>"
    }

    @Test
    fun 初めての確認でも絞り込みに当てはまるものだけ保存し_ほかは見たことにする() = runBlocking {
        val id = subscribeFiltered(include = listOf("Kotlin"), exclude = listOf("PR"))
        enqueueFeed(
            rssWithTitles(
                listOf("a" to "天気", "b" to "kotlin 2.5", "c" to "【PR】Kotlin 講座", "d" to "Kotlin と Compose", "e" to "料理"),
                newest = base + 10 * hour
            )
        )

        val summary = checker.checkAll(now = base + day)

        assertEquals(2, summary.added)
        assertEquals(listOf("b", "d").map { "https://example.com/posts/$it" }, savedUrls())
        assertEquals(5, dao.getById(id)!!.seenKeys.split('\n').size)
    }

    @Test
    fun 二回目からも絞り込みで外れた新着は保存せず次の確認でも出さない() = runBlocking {
        val id = subscribeFiltered(exclude = listOf("広告"))
        enqueueFeed(rssWithTitles(listOf("a" to "記事"), newest = base + hour))
        checker.checkAll(now = base + day)
        clearSaved()

        val second = rssWithTitles(listOf("c" to "広告のお知らせ", "b" to "新しい記事", "a" to "記事"), newest = base + day + 2 * hour)
        enqueueFeed(second)
        val summary = checker.checkAll(now = base + 2 * day)

        assertEquals(1, summary.added)
        assertEquals(listOf("https://example.com/posts/b"), savedUrls())
        assertTrue("c" in dao.getById(id)!!.seenKeys.split('\n'))

        // 絞り込みを外しても、外れたものはさかのぼって保存しない
        dao.setFilter(id, "", "")
        clearSaved()
        enqueueFeed(second)
        assertEquals(0, checker.checkAll(now = base + 3 * day).added)
    }

    // ---- 確認の頻度 ----

    @Test
    fun 頻繁に確認する購読は期限が来たものだけ確認し_毎晩の購読は確認しない() = runBlocking {
        val nightly = subscribe("/nightly.xml")
        val hourly = subscribe("/hourly.xml")
        val sixHours = subscribe("/six.xml")
        dao.setSchedule(hourly, "HOURLY", false)
        dao.setSchedule(sixHours, "EVERY_6_HOURS", false)
        val now = base + 10 * day
        // 1時間ごと: 55分前に確認(余裕の10分の内なので期限)。6時間ごと: 2時間前に確認(まだ)
        dao.recordNotModified(hourly, now - 55 * 60_000L)
        dao.recordNotModified(sixHours, now - 2 * hour)
        enqueueFeed(rss(items = listOf("h1" to now - hour)))

        val summary = checker.checkDue(now)

        assertEquals(1, summary.checked)
        assertEquals(1, server.requestCount)
        assertEquals(now, dao.getById(hourly)!!.lastCheckedAt)
        assertEquals(now - 2 * hour, dao.getById(sixHours)!!.lastCheckedAt)
        assertNull(dao.getById(nightly)!!.lastCheckedAt)
    }
}
