package com.unchunks.echomark.domain.subscription

/** 「新着」の受信箱の1件の状態 */
enum class InboxState {
    /** 届いたまま、まだ決めていない */
    NEW,

    /** 残した(ブックマークとして保存した) */
    KEPT,

    /** 捨てた */
    DISMISSED
}

/**
 * 「新着」の受信箱の1件。購読の確認で届いた記事・動画・論文。
 * @property subscriptionTitle 届いた購読の名前(キーワード・フィードのタイトル)
 * @property source サイトの検索の購読なら、そのサイト。ふつうのフィードなら null
 * @property summary 記事の説明・論文の要旨(フィードにあれば)
 * @property fetchedAt 届いた日時
 * @property relevance AI の関連度(判定していなければ null)
 * @property lowRelevance 関連度が購読の境目より低い(「関連が低い」の欄に分ける)
 */
data class InboxItem(
    val id: Long,
    val subscriptionId: Long,
    val subscriptionTitle: String,
    val subscriptionType: SubscriptionType,
    val source: SearchSource?,
    val url: String,
    val title: String?,
    val summary: String?,
    val publishedAt: Long?,
    val fetchedAt: Long,
    val relevance: Double? = null,
    val lowRelevance: Boolean = false
)
