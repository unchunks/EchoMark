package com.unchunks.echomark.data.feed

import com.unchunks.components.embedding.EmbeddingProvider
import com.unchunks.components.embedding.EmbeddingUnavailableException
import com.unchunks.echomark.data.local.dao.SubscriptionDao
import com.unchunks.echomark.data.local.dao.SubscriptionItemDao
import com.unchunks.echomark.data.local.entity.SubscriptionEntity
import com.unchunks.echomark.data.local.entity.SubscriptionItemEntity
import com.unchunks.echomark.domain.provider.EmbeddingModels
import com.unchunks.echomark.domain.subscription.FeedFilter
import com.unchunks.echomark.domain.subscription.InboxState
import com.unchunks.echomark.domain.subscription.Relevance
import com.unchunks.echomark.domain.subscription.RelevanceLevel
import com.unchunks.echomark.domain.subscription.SubscriptionType
import dagger.Lazy
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject

/**
 * 「新着」の受信箱の新着に、AI の関連度を付ける。購読の確認のあと([FeedChecker] の呼び出し元)と、関連度の絞り込みを
 * オンにしたときに呼ぶ。関連度の絞り込みがオフの購読は何もしない(クラウドの埋め込みなら費用がかかるため)。
 *
 * - テーマ: サイトの検索の購読はキーワード(タイトル)、ほかは含む語。どちらも無く、残した記事も無ければ判定しない
 * - 残した・捨てた記事の埋め込みは受信箱の行に残っている(30 日)ので、それを傾向として使う
 * - 新しい記事を判定するときに、まだ並んでいる判定済みの新着も、最新の残した・捨てた傾向で付け直す(埋め込みは使い回す)。
 *   残す・捨てるを押すたびには付け直さない(仕分けの途中でカードが別の欄へ動くと、押し間違えるため)
 * - 埋め込みを作れない(モデルが無い・キーが無い・オフライン)ときは、何もせずに終える(新着はそのまま並ぶ)
 */
class InboxRelevanceScorer @Inject constructor(
    private val subscriptionDao: SubscriptionDao,
    private val itemDao: SubscriptionItemDao,
    private val embeddingProvider: Lazy<EmbeddingProvider>
) {

    /** 判定していない新着に関連度を付ける。[subscriptionId] が null なら、絞り込みがオンのすべての購読。付けた件数を返す */
    suspend fun scorePending(subscriptionId: Long? = null): Int {
        val subscriptions = (if (subscriptionId == null) subscriptionDao.getAll() else listOfNotNull(subscriptionDao.getById(subscriptionId)))
            .filter { RelevanceLevel.of(it.relevanceLevel) != RelevanceLevel.OFF }
        if (subscriptions.isEmpty()) return 0
        val provider = embeddingProvider.get()
        var scored = 0
        try {
            for (subscription in subscriptions) scored += score(subscription, provider)
        } catch (e: CancellationException) {
            throw e
        } catch (e: EmbeddingUnavailableException) {
            Timber.i("埋め込みを作れないため、新着の関連度は付けない")
        } catch (e: Exception) {
            // 関連度は無くても新着は使えるので、失敗しても確認そのものは失敗にしない
            Timber.w(e, "新着の関連度を付けられない")
        }
        return scored
    }

    private suspend fun score(subscription: SubscriptionEntity, provider: EmbeddingProvider): Int {
        val version = provider.modelVersion
        val pending = itemDao.getUnscored(subscription.id, version, MAX_ITEMS_PER_RUN)
        if (pending.isEmpty()) return 0
        val judged = itemDao.getJudged(subscription.id, version, MAX_FEEDBACK)
        val kept = judged.filter { it.state == InboxState.KEPT.name }.mapNotNull { it.embedding?.toVector() }
        val dismissed = judged.filter { it.state == InboxState.DISMISSED.name }.mapNotNull { it.embedding?.toVector() }
        val topic = topicText(subscription)?.let { provider.embedQuery(it) }
        val documentOffset = EmbeddingModels.documentSimilarityOffset(provider.profile)
        fun relevanceOf(vector: FloatArray) = Relevance.score(vector, topic, kept, dismissed, documentOffset)
        for (item in itemDao.getScored(subscription.id, version)) {
            val relevance = relevanceOf(item.embedding?.toVector() ?: continue)
            if (relevance != item.relevance) itemDao.updateRelevance(item.id, relevance)
        }
        for (item in pending) {
            val vector = provider.embedDocument(textOf(item))
            itemDao.setRelevance(item.id, vector.toBytes(), version, relevanceOf(vector))
        }
        return pending.size
    }

    companion object {
        /** 1つの購読で、1回に関連度を付ける新着の上限(残りは次の確認で付ける) */
        const val MAX_ITEMS_PER_RUN = 100

        /** 傾向として使う、残した・捨てた記事の数 */
        const val MAX_FEEDBACK = 50

        /**
         * 購読のテーマの文。サイトの検索の購読はキーワード(タイトル)と含む語、ふつうのフィードは含む語だけ
         * (フィードのタイトルはサイトの名前でテーマにならない)。無ければ null
         */
        internal fun topicText(subscription: SubscriptionEntity): String? {
            val include = FeedFilter.decode(subscription.includeWords)
            val isSearch = subscription.type == SubscriptionType.PAPER.name || subscription.type == SubscriptionType.SEARCH.name
            val parts = (if (isSearch) listOf(subscription.title) else emptyList()) + include
            return parts.filter { it.isNotBlank() }.joinToString(" ").takeIf { it.isNotBlank() }
        }

        private fun textOf(item: SubscriptionItemEntity): String =
            listOfNotNull(item.title, item.summary).joinToString("\n").ifBlank { item.url }

        internal fun FloatArray.toBytes(): ByteArray {
            val buffer = ByteBuffer.allocate(size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            forEach { buffer.putFloat(it) }
            return buffer.array()
        }

        internal fun ByteArray.toVector(): FloatArray {
            val buffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(size / Float.SIZE_BYTES) { buffer.getFloat() }
        }
    }
}
