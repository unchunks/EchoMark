package com.unchunks.echomark.data.feed

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.unchunks.components.embedding.EmbeddingModelProfile
import com.unchunks.components.embedding.EmbeddingProvider
import com.unchunks.components.embedding.EmbeddingUnavailableException
import com.unchunks.echomark.data.feed.InboxRelevanceScorer.Companion.toBytes
import com.unchunks.echomark.data.feed.InboxRelevanceScorer.Companion.toVector
import com.unchunks.echomark.data.local.AppDatabase
import com.unchunks.echomark.data.local.dao.SubscriptionDao
import com.unchunks.echomark.data.local.dao.SubscriptionItemDao
import com.unchunks.echomark.data.local.entity.SubscriptionEntity
import com.unchunks.echomark.data.local.entity.SubscriptionItemEntity
import com.unchunks.echomark.domain.subscription.SubscriptionType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 「新着」の受信箱の新着に AI の関連度を付ける。本物の DB と、語を軸に置き換える埋め込みの Fake で確かめる。 */
@RunWith(AndroidJUnit4::class)
class InboxRelevanceScorerTest {

    /** 「robot」「cooking」「travel」をそれぞれ 1 本の軸にする埋め込み。どれも無ければ 4 本目の軸 */
    private class WordAxisEmbedding(var unavailable: Boolean = false) : EmbeddingProvider {
        val documents = mutableListOf<String>()
        val queries = mutableListOf<String>()
        override val profile: EmbeddingModelProfile = EmbeddingModelProfile.GEMMA_V1.copy(modelVersion = "word-axis-v1")
        override suspend fun embedDocument(text: String): FloatArray = vector(text).also { documents += text }
        override suspend fun embedQuery(text: String): FloatArray = vector(text).also { queries += text }
        private fun vector(text: String): FloatArray {
            if (unavailable) throw EmbeddingUnavailableException()
            val t = text.lowercase()
            val v = floatArrayOf(
                if ("robot" in t) 1f else 0f,
                if ("cooking" in t) 1f else 0f,
                if ("travel" in t) 1f else 0f,
                0f
            )
            if (v.all { it == 0f }) v[3] = 1f
            return v
        }
    }

    private lateinit var db: AppDatabase
    private lateinit var dao: SubscriptionDao
    private lateinit var itemDao: SubscriptionItemDao
    private val embedding = WordAxisEmbedding()
    private lateinit var scorer: InboxRelevanceScorer

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        dao = db.subscriptionDao()
        itemDao = db.subscriptionItemDao()
        scorer = InboxRelevanceScorer(dao, itemDao) { embedding }
    }

    @After
    fun tearDown() = db.close()

    private suspend fun subscription(
        title: String,
        type: SubscriptionType = SubscriptionType.SEARCH,
        level: String = "STANDARD",
        include: String = ""
    ): Long = dao.insertIgnore(
        SubscriptionEntity(
            type = type.name, feedUrl = "https://example.com/$title", title = title, createdAt = 0L,
            includeWords = include, relevanceLevel = level
        )
    )

    private suspend fun item(subscriptionId: Long, key: String, title: String, state: String = "NEW", embedding: FloatArray? = null) =
        itemDao.insertIgnore(
            listOf(
                SubscriptionItemEntity(
                    subscriptionId = subscriptionId, itemKey = key, url = "https://example.com/$key", title = title,
                    fetchedAt = 1L, state = state, stateChangedAt = if (state == "NEW") null else 2L,
                    embedding = embedding?.toBytes(), embeddingVersion = embedding?.let { "word-axis-v1" }
                )
            )
        ).single()

    private suspend fun relevanceOf(id: Long) = itemDao.getById(id)!!.relevance

    @Test
    fun キーワードの購読はテーマに近い新着ほど関連度が高い() = runBlocking {
        val id = subscription("robot")
        val near = item(id, "a", "New robot arm")
        val far = item(id, "b", "Easy cooking recipes")

        assertEquals(2, scorer.scorePending())

        assertEquals(1.0, relevanceOf(near)!!, 1e-6)
        assertEquals(0.0, relevanceOf(far)!!, 1e-6)
        assertEquals("word-axis-v1", itemDao.getById(near)!!.embeddingVersion)
        assertEquals(listOf("robot"), embedding.queries)
        // 2回目は判定済みなので何もしない
        assertEquals(0, scorer.scorePending())
    }

    @Test
    fun 関連度の絞り込みがオフの購読は埋め込みを作らない() = runBlocking {
        val id = subscription("robot", level = "OFF")
        val itemId = item(id, "a", "New robot arm")

        assertEquals(0, scorer.scorePending())

        assertNull(itemDao.getById(itemId)!!.embeddingVersion)
        assertTrue(embedding.documents.isEmpty())
    }

    @Test
    fun フィードは含む語が無く残した記事も無ければ判定しないが_埋め込みは作って傾向に使う() = runBlocking {
        val id = subscription("開発ブログ", type = SubscriptionType.RSS)
        val first = item(id, "a", "Travel diary")

        scorer.scorePending()
        assertNull(relevanceOf(first))
        assertEquals("word-axis-v1", itemDao.getById(first)!!.embeddingVersion)

        // 旅行の記事を残したら、次の旅行の記事は関連度が高い
        itemDao.setState(listOf(first), "KEPT", 3L)
        val next = item(id, "b", "Another travel story")
        val other = item(id, "c", "Robot news")
        scorer.scorePending()
        assertEquals(1.0, relevanceOf(next)!!, 1e-6)
        assertEquals(0.0, relevanceOf(other)!!, 1e-6)
    }

    @Test
    fun 含む語はテーマになり_捨てた記事に似たものは下げる() = runBlocking {
        val id = subscription("ブログ", type = SubscriptionType.RSS, include = "robot")
        item(id, "d", "Cooking robot ad", state = "DISMISSED", embedding = floatArrayOf(1f, 1f, 0f, 0f))
        val plain = item(id, "a", "Robot")
        val likeDismissed = item(id, "b", "Cooking robot sale")

        scorer.scorePending()

        assertEquals(1.0, relevanceOf(plain)!!, 1e-6)
        // テーマ(robot)には 0.707、捨てたもの(cooking robot)には 1.0 → 差の分だけ下がる
        assertTrue(relevanceOf(likeDismissed)!! < 0.5)
        assertEquals(listOf("robot"), embedding.queries)
    }

    @Test
    fun 新しい記事が届いたら_並んでいる新着も最新の傾向で付け直す() = runBlocking {
        val id = subscription("旅のブログ", type = SubscriptionType.RSS)
        val kept = item(id, "a", "Travel diary")
        val waiting = item(id, "b", "Another travel story")
        val other = item(id, "c", "Robot news")
        scorer.scorePending()
        assertNull(relevanceOf(waiting))

        itemDao.setState(listOf(kept), "KEPT", 3L)
        // 新しい記事が無ければ、残しただけでは変わらない
        assertEquals(0, scorer.scorePending())
        assertNull(relevanceOf(waiting))

        item(id, "d", "Cooking")
        embedding.documents.clear()
        assertEquals(1, scorer.scorePending())

        assertEquals(1.0, relevanceOf(waiting)!!, 1e-6)
        assertEquals(0.0, relevanceOf(other)!!, 1e-6)
        // 判定済みのものは埋め込みを作り直さない(クラウドの埋め込みなら費用がかかるため)
        assertEquals(listOf("Cooking"), embedding.documents)
    }

    @Test
    fun 埋め込みを作れなければ何もせずに終える() = runBlocking {
        val id = subscription("robot")
        val itemId = item(id, "a", "Robot")
        embedding.unavailable = true

        assertEquals(0, scorer.scorePending())

        assertNull(itemDao.getById(itemId)!!.embeddingVersion)
    }

    @Test
    fun 指定した購読だけ判定できる() = runBlocking {
        val a = subscription("robot")
        val b = subscription("cooking")
        item(a, "a", "Robot")
        val other = item(b, "b", "Cooking")

        assertEquals(1, scorer.scorePending(a))

        assertNull(itemDao.getById(other)!!.relevance)
    }

    @Test
    fun ベクトルはバイト列に入れて戻せる() {
        val v = floatArrayOf(0.25f, -1.5f, 3f)
        assertArrayEquals(v, v.toBytes().toVector(), 0f)
    }
}
