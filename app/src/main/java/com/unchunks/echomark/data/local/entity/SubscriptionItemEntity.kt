package com.unchunks.echomark.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 購読で届いた新着(「新着」タブの受信箱)。購読の確認で見つけた記事・動画・論文を、ブックマークにする前にここへ入れる。
 * 利用者が「残す」とブックマークとして保存し([state] = KEPT)、「捨てる」と一覧から消える([state] = DISMISSED)。
 *
 * 同じ購読の同じ記事([subscriptionId] と [itemKey])は1行だけ。購読を削除すると連鎖して消える。
 * 端末の中の一時的な受け皿なのでバックアップには含めない(残したものはブックマークとして入る)。
 * 古い行は確認のたびに消す([com.unchunks.echomark.data.feed.FeedChecker])。
 */
@Entity(
    tableName = "subscription_items",
    foreignKeys = [
        ForeignKey(
            entity = SubscriptionEntity::class,
            parentColumns = ["id"],
            childColumns = ["subscriptionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["subscriptionId", "itemKey"], unique = true),
        Index(value = ["state", "fetchedAt"])
    ]
)
data class SubscriptionItemEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val subscriptionId: Long,

    /** 同じ記事を見分ける目印(フィードの記事の ID か URL) */
    val itemKey: String,

    /** 記事のページの URL */
    val url: String,

    val title: String?,

    /** 記事の説明・論文の要旨(フィードにあれば) */
    val summary: String? = null,

    /** 記事の公開日時(分かれば) */
    val publishedAt: Long? = null,

    /** 届いた(確認で見つけた)日時 */
    val fetchedAt: Long,

    /** 状態([com.unchunks.echomark.domain.subscription.InboxState] の名前) */
    val state: String,

    /** 状態を変えた日時(残した・捨てた日時。古い行を消す目安) */
    val stateChangedAt: Long? = null,

    // ---- AI の関連度(購読の関連度の絞り込みがオンのときだけ作る) ----

    /** 記事(タイトルと説明)の埋め込み。関連度と、残した・捨てた傾向の学習に使う。作っていなければ null */
    val embedding: ByteArray? = null,

    /** [embedding] を作ったモデルの版。今のモデルと違えば、関連度は無いものとして扱い、作り直す */
    val embeddingVersion: String? = null,

    /** 購読のテーマ(と残した記事)への関連度。大きいほど近い。判定していなければ null */
    val relevance: Double? = null
) {
    // 配列(ByteArray)は data class の比較で中身を見ないので、埋め込み以外の目印になる列で比べる
    override fun equals(other: Any?): Boolean = other is SubscriptionItemEntity && other.id == id && other.itemKey == itemKey &&
        other.state == state && other.relevance == relevance && other.embeddingVersion == embeddingVersion
    override fun hashCode(): Int = id.hashCode() * 31 + itemKey.hashCode()
}
