package com.unchunks.echomark.worker

import com.unchunks.echomark.domain.subscription.InboxItem
import com.unchunks.echomark.domain.subscription.SubscriptionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 購読の新着の通知の文(届いた時刻・関連度・購読ごとのまとめ方)。 */
class NewItemsNotifierTest {

    private fun item(id: Long, subscription: String, fetchedAt: Long = 100, low: Boolean = false, title: String? = "記事 $id") = InboxItem(
        id = id, subscriptionId = subscription.hashCode().toLong(), subscriptionTitle = subscription, subscriptionType = SubscriptionType.RSS,
        source = null, url = "https://example.com/$id", title = title, summary = null, publishedAt = null, fetchedAt = fetchedAt,
        lowRelevance = low
    )

    @Test
    fun 今回届いたもののうち関連度が低いもの以外を数える() {
        val content = NewItemsNotifier.content(
            listOf(item(1, "A"), item(2, "A"), item(3, "B"), item(4, "B", low = true), item(5, "A", fetchedAt = 50)),
            since = 100
        )!!

        assertEquals(3, content.count)
        assertEquals("新着が 3 件届きました", content.title)
        assertEquals("A 2 件、B 1 件", content.text)
    }

    @Test
    fun 一件だけならその記事の題名を出す() {
        val content = NewItemsNotifier.content(listOf(item(1, "A", title = "新しい論文")), since = 100)!!

        assertEquals("新着: 新しい論文", content.title)
    }

    @Test
    fun 知らせるものが無ければnull() {
        assertNull(NewItemsNotifier.content(listOf(item(1, "A", low = true), item(2, "B", fetchedAt = 1)), since = 100))
    }

    @Test
    fun 購読が多ければ残りをまとめる() {
        val items = ('A'..'F').mapIndexed { index, c -> item(index.toLong(), c.toString()) }

        val content = NewItemsNotifier.content(items, since = 100)!!

        assertEquals(4, content.text.split("、").size - 1)
        assertEquals(true, content.text.endsWith("ほか 2 件の購読"))
    }
}
