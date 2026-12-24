package com.unchunks.echomark.data.subscription

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.unchunks.components.feed.FeedFetcher
import com.unchunks.components.testing.TestDispatcherProvider
import com.unchunks.echomark.data.feed.FeedChecker
import com.unchunks.echomark.data.feed.InboxRelevanceScorer
import com.unchunks.echomark.data.feed.echoMarkFeedFetcher
import com.unchunks.echomark.data.local.AppDatabase
import com.unchunks.echomark.data.local.dao.SubscriptionDao
import com.unchunks.echomark.data.local.entity.SubscriptionEntity
import com.unchunks.echomark.data.local.entity.SubscriptionItemEntity
import com.unchunks.echomark.domain.importer.ImportResult
import com.unchunks.components.bookmarkfile.ImportedLink
import com.unchunks.echomark.domain.repository.BookmarkRepository
import com.unchunks.echomark.domain.subscription.MAX_SUBSCRIPTIONS
import com.unchunks.echomark.domain.subscription.CheckInterval
import com.unchunks.echomark.domain.subscription.QueryKind
import com.unchunks.echomark.domain.subscription.RelevanceLevel
import com.unchunks.echomark.domain.subscription.SearchSource
import com.unchunks.echomark.domain.subscription.SubscribeOutcome
import com.unchunks.echomark.domain.subscription.SubscriptionType
import androidx.work.WorkManager
import com.unchunks.echomark.testing.FakeAppSettingsRepository
import com.unchunks.echomark.testing.FakeBookmarkRepository
import com.unchunks.echomark.testing.initTestWorkManager
import com.unchunks.echomark.testing.tearDownTestWorkManager
import com.unchunks.echomark.worker.FeedCheckFrequentWorker
import com.unchunks.echomark.worker.FrequentFeedCheckSync
import com.unchunks.echomark.testing.FakeEmbeddingProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.Executors

/** 購読の追加(フィードの探し方)・オン/オフ・削除・いま確認する。本物の DB とローカルのサーバーで確かめる。 */
@RunWith(AndroidJUnit4::class)
class SubscriptionRepositoryImplTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: SubscriptionDao
    private lateinit var server: MockWebServer
    private lateinit var bookmarks: FakeBookmarkRepository
    private lateinit var repository: SubscriptionRepositoryImpl
    private lateinit var workManager: WorkManager
    private lateinit var frequentSync: FrequentFeedCheckSync

    private val dispatchers = TestDispatcherProvider(Dispatchers.Unconfined)

    /** 埋め込みの Fake(どの文も同じベクトル)。関連度は別のテストで確かめる */
    private val embedding = FakeEmbeddingProvider()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        dao = db.subscriptionDao()
        server = MockWebServer()
        server.start()
        bookmarks = FakeBookmarkRepository()
        workManager = initTestWorkManager(context)
        frequentSync = FrequentFeedCheckSync(workManager, dao, FakeAppSettingsRepository())
        repository = repositoryWith(echoMarkFeedFetcher(OkHttpClient(), dispatchers) { true })
    }

    private fun repositoryWith(fetcher: FeedFetcher) =
        SubscriptionRepositoryImpl(
            dao, fetcher, FeedChecker(dao, fetcher, db.subscriptionItemDao()), db.subscriptionItemDao(), { bookmarks },
            InboxRelevanceScorer(dao, db.subscriptionItemDao()) { embedding }, { embedding }, { frequentSync }, dispatchers
        )

    @After
    fun tearDown() {
        server.close()
        tearDownTestWorkManager(workManager)
        db.close()
    }

    private val rss = "<rss version=\"2.0\"><channel><title>開発ブログ</title><link>https://example.com/</link>" +
        "<item><title>記事</title><link>https://example.com/1</link><pubDate>Tue, 03 Jun 2008 11:05:30 GMT</pubDate></item></channel></rss>"

    private fun feedResponse(xml: String = rss) =
        MockResponse.Builder().addHeader("Content-Type", "application/rss+xml").body(xml).build()

    private fun pageResponse(html: String) =
        MockResponse.Builder().addHeader("Content-Type", "text/html; charset=utf-8").body(html).build()

    @Test
    fun フィードのURLを直接入れると購読できる() = runBlocking {
        server.enqueue(feedResponse())
        val url = server.url("/feed.xml").toString()

        val outcome = repository.subscribe(url)

        val added = outcome as SubscribeOutcome.Added
        assertEquals("開発ブログ", added.title)
        assertEquals(SubscriptionType.RSS, added.type)
        val row = dao.getById(added.id)!!
        assertEquals(url, row.feedUrl)
        assertEquals("https://example.com/", row.siteUrl)
        assertTrue(row.enabled)
        assertEquals(null, row.lastCheckedAt)
    }

    @Test
    fun サイトのURLからフィードを探して購読する() = runBlocking {
        server.enqueue(
            pageResponse(
                "<html><head><link rel=\"alternate\" type=\"application/rss+xml\" href=\"/rss.xml\"><title>サイト</title></head></html>"
            )
        )
        server.enqueue(feedResponse())

        val outcome = repository.subscribe(server.url("/blog/").toString())

        val added = outcome as SubscribeOutcome.Added
        // 保存するのは、ページではなく見つけたフィードの URL
        assertEquals(server.url("/rss.xml").toString(), dao.getById(added.id)!!.feedUrl)
    }

    @Test
    fun フィードが見つからないページは追加できない() = runBlocking {
        server.enqueue(pageResponse("<html><head><title>ただのページ</title></head><body>リンクなし</body></html>"))

        val outcome = repository.subscribe(server.url("/page").toString())

        assertTrue(outcome is SubscribeOutcome.Failed)
        assertTrue((outcome as SubscribeOutcome.Failed).message.contains("見つかりません"))
        assertEquals(0, dao.count())
    }

    @Test
    fun 見つけたリンク先がフィードでなければ追加できない() = runBlocking {
        server.enqueue(pageResponse("<link rel=\"alternate\" type=\"application/rss+xml\" href=\"/not-a-feed\">"))
        server.enqueue(pageResponse("<html>これもページ</html>"))

        val outcome = repository.subscribe(server.url("/page").toString())

        assertTrue(outcome is SubscribeOutcome.Failed)
        assertEquals(0, dao.count())
    }

    @Test
    fun 同じフィードを二重に購読しない_リダイレクト先が同じでも() = runBlocking {
        server.enqueue(feedResponse())
        val url = server.url("/feed.xml").toString()
        repository.subscribe(url)
        server.enqueue(MockResponse.Builder().code(301).addHeader("Location", "/feed.xml").build())
        server.enqueue(feedResponse())

        val outcome = repository.subscribe(server.url("/old-feed.xml").toString())

        assertEquals(SubscribeOutcome.Duplicate("開発ブログ"), outcome)
        assertEquals(1, dao.count())
    }

    @Test
    fun URLの形が正しくない入力は断る() = runBlocking {
        listOf("", "ただの文章", "ftp://example.com/feed", "javascript:alert(1)").forEach { input ->
            val outcome = repository.subscribe(input)
            assertTrue(input, outcome is SubscribeOutcome.Failed)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun 取得に失敗したら理由つきで断る() = runBlocking {
        server.enqueue(MockResponse.Builder().code(404).build())

        val outcome = repository.subscribe(server.url("/missing.xml").toString())

        assertTrue((outcome as SubscribeOutcome.Failed).message.contains("404"))
    }

    @Test
    fun 購読の数の上限を超えたら追加しない() = runBlocking {
        repeat(MAX_SUBSCRIPTIONS) { dao.insertIgnore(SubscriptionEntity(type = "RSS", feedUrl = "https://example.com/f$it", title = "f$it", createdAt = it.toLong())) }

        val outcome = repository.subscribe(server.url("/feed.xml").toString())

        assertTrue((outcome as SubscribeOutcome.Failed).message.contains("$MAX_SUBSCRIPTIONS"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun ローカルネットワークのフィードは購読できない() = runBlocking {
        // 制限を外していない本番の設定
        val production = repositoryWith(echoMarkFeedFetcher(OkHttpClient(), dispatchers))
        server.enqueue(feedResponse())

        val outcome = production.subscribe(server.url("/feed.xml").toString())

        assertTrue(outcome is SubscribeOutcome.Failed)
        assertEquals(0, dao.count())
    }

    @Test
    fun オンオフと削除と一覧() = runBlocking {
        server.enqueue(feedResponse())
        val id = (repository.subscribe(server.url("/feed.xml").toString()) as SubscribeOutcome.Added).id

        repository.setEnabled(id, false)
        assertFalse(repository.observeAll().first().single().enabled)

        repository.remove(id)
        assertTrue(repository.observeAll().first().isEmpty())
    }

    @Test
    fun いま確認すると新着が受信箱に届く_残すとブックマークになる() = runBlocking {
        server.enqueue(feedResponse())
        val id = (repository.subscribe(server.url("/feed.xml").toString()) as SubscribeOutcome.Added).id
        server.enqueue(feedResponse())

        val summary = repository.checkNow(id)

        assertEquals(1, summary.added)
        // 確認しただけではブックマークにしない
        assertTrue(bookmarks.importedLinks.isEmpty())
        val inbox = repository.observeInbox().first()
        assertEquals(listOf("https://example.com/1"), inbox.map { it.url })
        assertEquals("開発ブログ", inbox.single().subscriptionTitle)
        assertEquals(1, repository.observeInboxCount().first())

        assertEquals(1, repository.keep(listOf(inbox.single().id)))

        assertEquals(listOf("https://example.com/1"), bookmarks.importedLinks.map { it.url })
        assertEquals(listOf("開発ブログ"), bookmarks.importedLinks.single().tags)
        assertEquals(false, bookmarks.importedFolderAsTag)
        assertTrue(repository.observeInbox().first().isEmpty())
        // 2回押しても二重に保存しない
        assertEquals(0, repository.keep(listOf(inbox.single().id)))
        assertEquals(1, bookmarks.importedLinks.size)
    }

    @Test
    fun 捨てると受信箱から消え_元に戻せる() = runBlocking {
        server.enqueue(feedResponse())
        val id = (repository.subscribe(server.url("/feed.xml").toString()) as SubscribeOutcome.Added).id
        server.enqueue(feedResponse())
        repository.checkNow(id)
        val itemId = repository.observeInbox().first().single().id

        repository.dismiss(listOf(itemId))
        assertTrue(repository.observeInbox().first().isEmpty())
        assertEquals(0, repository.observeInboxCount().first())

        repository.restore(listOf(itemId))
        assertEquals(listOf(itemId), repository.observeInbox().first().map { it.id })
        assertTrue(bookmarks.importedLinks.isEmpty())
    }

    @Test
    fun 購読をやめると受信箱の新着も消える() = runBlocking {
        server.enqueue(feedResponse())
        val id = (repository.subscribe(server.url("/feed.xml").toString()) as SubscribeOutcome.Added).id
        server.enqueue(feedResponse())
        repository.checkNow(id)

        repository.remove(id)

        assertTrue(repository.observeInbox().first().isEmpty())
        assertTrue(db.subscriptionItemDao().getAll().isEmpty())
    }

    @Test
    fun すべてを確認すると無効な購読は確認しない() = runBlocking {
        server.enqueue(feedResponse())
        val on = (repository.subscribe(server.url("/on.xml").toString()) as SubscribeOutcome.Added).id
        server.enqueue(feedResponse("<rss version=\"2.0\"><channel><title>別</title></channel></rss>"))
        val off = (repository.subscribe(server.url("/off.xml").toString()) as SubscribeOutcome.Added).id
        repository.setEnabled(off, false)
        server.enqueue(feedResponse())

        val summary = repository.checkNow(null)

        assertEquals(1, summary.checked)
        assertEquals(1, summary.added)
        assertEquals(on, dao.getEnabled().single().id)
    }

    @Test
    fun 残すのは呼び出し元のスレッドではなく背景で動く() = runBlocking {
        server.enqueue(feedResponse())
        val id = (repository.subscribe(server.url("/feed.xml").toString()) as SubscribeOutcome.Added).id
        server.enqueue(feedResponse())
        repository.checkNow(id)
        val itemId = repository.observeInbox().first().single().id
        var importThread: String? = null
        // 残したときの保存がどのスレッドで動いたか
        val recording = object : BookmarkRepository by bookmarks {
            override suspend fun importLinks(
                links: List<ImportedLink>,
                folderAsTag: Boolean,
                onProgress: (done: Int, total: Int) -> Unit
            ): ImportResult {
                // コルーチンのデバッグでは名前の後ろに「 @coroutine#1」が付く
                importThread = Thread.currentThread().name.substringBefore(" @")
                return bookmarks.importLinks(links, folderAsTag, onProgress)
            }
        }
        val background = Executors.newSingleThreadExecutor { Thread(it, BACKGROUND_THREAD) }.asCoroutineDispatcher()
        try {
            val provider = TestDispatcherProvider(background)
            val fetcher = echoMarkFeedFetcher(OkHttpClient(), provider) { true }
            val itemDao = db.subscriptionItemDao()
            val onBackground = SubscriptionRepositoryImpl(
                dao, fetcher, FeedChecker(dao, fetcher, itemDao), itemDao, { recording },
                InboxRelevanceScorer(dao, itemDao) { embedding }, { embedding }, { frequentSync }, provider
            )

            // 画面からは viewModelScope(メインスレッド)で呼ばれる。ここでは呼び出し元のテストのスレッドがその代わり
            onBackground.keep(listOf(itemId))
        } finally {
            background.close()
        }

        assertEquals(BACKGROUND_THREAD, importThread)
    }

    @Test
    fun 論文のキーワードを購読すると通信せずに検索のURLで追加する() = runBlocking {
        val outcome = repository.subscribeSearch(SearchSource.ARXIV, QueryKind.KEYWORDS, " \"Diffusion Model\"  robot ")

        assertTrue(outcome is SubscribeOutcome.Added)
        assertEquals("arXiv: \"Diffusion Model\" robot", (outcome as SubscribeOutcome.Added).title)
        assertEquals(SubscriptionType.PAPER, outcome.type)
        assertEquals(0, server.requestCount)
        val saved = repository.observeAll().first().single()
        assertEquals(SubscriptionType.PAPER, saved.type)
        assertEquals("\"Diffusion Model\" robot", saved.title)
        assertEquals(SearchSource.ARXIV, saved.searchSource)
        assertEquals(QueryKind.KEYWORDS, saved.queryKind)
        assertTrue(saved.feedUrl.startsWith(SearchSource.ARXIV_API_URL))
        assertTrue(saved.siteUrl!!.startsWith("https://arxiv.org/search/"))
    }

    @Test
    fun 論文以外の検索はSEARCHの種類で追加する() = runBlocking {
        val outcome = repository.subscribeSearch(SearchSource.GITHUB_RELEASES, QueryKind.REPOSITORY, "JetBrains/kotlin")

        assertEquals(SubscriptionType.SEARCH, (outcome as SubscribeOutcome.Added).type)
        val saved = repository.observeAll().first().single()
        assertEquals(SubscriptionType.SEARCH, saved.type)
        assertEquals("JetBrains/kotlin", saved.title)
        assertEquals(SearchSource.GITHUB_RELEASES, saved.searchSource)
        assertEquals(QueryKind.REPOSITORY, saved.queryKind)
    }

    @Test
    fun 同じサイトの同じ検索は二重に購読しない_サイトが違えば別() = runBlocking {
        repository.subscribeSearch(SearchSource.PREPRINTS, QueryKind.KEYWORDS, "CRISPR")

        assertTrue(repository.subscribeSearch(SearchSource.PREPRINTS, QueryKind.KEYWORDS, "crispr") is SubscribeOutcome.Duplicate)
        assertTrue(repository.subscribeSearch(SearchSource.PUBMED, QueryKind.KEYWORDS, "CRISPR") is SubscribeOutcome.Added)
        assertTrue(repository.subscribeSearch(SearchSource.PUBMED, QueryKind.AUTHOR, "CRISPR") is SubscribeOutcome.Added)
        val saved = repository.observeAll().first().map { it.searchSource to it.queryKind }
        assertEquals(
            listOf(
                SearchSource.PREPRINTS to QueryKind.KEYWORDS,
                SearchSource.PUBMED to QueryKind.KEYWORDS,
                SearchSource.PUBMED to QueryKind.AUTHOR
            ),
            saved
        )
    }

    @Test
    fun 絞り込みは入力を語に分けて保存し_空にすると外れる() = runBlocking {
        val id = repository.subscribeSearch(SearchSource.QIITA, QueryKind.TAG, "kotlin").let { (it as SubscribeOutcome.Added).id }

        repository.setFilter(id, " Compose、\"large  language model\" ", "PR,広告")

        val filter = repository.observeAll().first().single().filter
        assertEquals(listOf("Compose", "large language model"), filter.include)
        assertEquals(listOf("PR", "広告"), filter.exclude)
        assertEquals("Compose\nlarge language model", dao.getById(id)!!.includeWords)

        repository.setFilter(id, "  ", "")
        assertTrue(repository.observeAll().first().single().filter.isEmpty)
    }

    @Test
    fun 新しく追加する購読は関連度でふつうに絞る() = runBlocking {
        repository.subscribeSearch(SearchSource.ARXIV, QueryKind.KEYWORDS, "robot")

        assertEquals(RelevanceLevel.STANDARD, repository.observeAll().first().single().relevanceLevel)
    }

    @Test
    fun 関連度が境目より低い新着は関連が低いとして分け_オフにすると分けない() = runBlocking {
        val id = dao.insertIgnore(
            SubscriptionEntity(type = "SEARCH", feedUrl = "https://example.com/q", title = "robot", createdAt = 0L, relevanceLevel = "STANDARD")
        )
        val version = embedding.modelVersion
        fun row(key: String, relevance: Double?, embeddingVersion: String?) = SubscriptionItemEntity(
            subscriptionId = id, itemKey = key, url = "https://example.com/$key", title = key, fetchedAt = 1L, state = "NEW",
            embedding = byteArrayOf(0), embeddingVersion = embeddingVersion, relevance = relevance
        )
        db.subscriptionItemDao().insertIgnore(
            listOf(row("low", -1.0, version), row("high", 1.0, version), row("old-model", -1.0, "other-model"), row("unscored", null, null))
        )

        val low = repository.observeInbox().first().filter { it.lowRelevance }.map { it.title }
        assertEquals(listOf("low"), low)

        repository.setRelevanceLevel(id, RelevanceLevel.OFF)
        assertTrue(repository.observeInbox().first().none { it.lowRelevance })
        assertEquals(RelevanceLevel.OFF, repository.observeAll().first().single().relevanceLevel)
    }

    @Test
    fun 確認の頻度と通知を変えると一覧に出て_頻繁なら1時間ごとの確認を登録する() = runBlocking {
        val id = (repository.subscribeSearch(SearchSource.ZENN, QueryKind.TAG, "kotlin") as SubscribeOutcome.Added).id
        fun frequent() = workManager.getWorkInfosForUniqueWork(FeedCheckFrequentWorker.WORK_NAME).get().filterNot { it.state.isFinished }

        repository.setSchedule(id, CheckInterval.HOURLY, notify = true)

        val saved = repository.observeAll().first().single()
        assertEquals(CheckInterval.HOURLY, saved.checkInterval)
        assertTrue(saved.notify)
        assertEquals(1, frequent().size)

        // 購読をやめたら取り消す
        repository.remove(id)
        assertTrue(frequent().isEmpty())
    }

    @Test
    fun 使えない入力なら理由を返して追加しない() = runBlocking {
        assertTrue(repository.subscribeSearch(SearchSource.ARXIV, QueryKind.KEYWORDS, "  \"\" ") is SubscribeOutcome.Failed)
        val failed = repository.subscribeSearch(SearchSource.GITHUB_RELEASES, QueryKind.REPOSITORY, "kotlin")
        assertTrue((failed as SubscribeOutcome.Failed).message.startsWith("owner/repo"))
        assertEquals(0, dao.count())
    }

    private companion object {
        const val BACKGROUND_THREAD = "feed-check-background"
    }
}
