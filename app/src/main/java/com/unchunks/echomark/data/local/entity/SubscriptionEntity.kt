package com.unchunks.echomark.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 購読しているフィード(RSS・Atom・YouTube のチャンネル。#78)。夜間に新しい記事・動画を確かめて、ブックマークとして保存する。
 *
 * [feedUrl] は1つだけ(同じフィードを2回購読しない)。
 * バックアップに入れるのは [type]・[feedUrl]・[title]・[siteUrl]・[createdAt]・[enabled]・[includeWords]・[excludeWords] だけで、
 * 確認の状態([lastCheckedAt] 以降の列)は端末の中のものなので含めない(読み込んだ端末では、最初の確認から始める)。
 */
@Entity(
    tableName = "subscriptions",
    indices = [Index(value = ["feedUrl"], unique = true)]
)
data class SubscriptionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    /** フィードの種類([com.unchunks.echomark.domain.subscription.SubscriptionType] の名前) */
    val type: String,

    /** フィードの URL(http / https) */
    val feedUrl: String,

    /** フィードのタイトル(保存したブックマークに付けるタグの名前にもなる) */
    val title: String,

    /** フィードのサイトの URL。分からなければ null */
    val siteUrl: String? = null,

    val createdAt: Long,

    /** オフにすると確認しない(購読は残る) */
    @ColumnInfo(defaultValue = "1")
    val enabled: Boolean = true,

    // ---- 確認の状態(端末の中のもの。バックアップに含めない) ----

    /** 最後に確認した日時(結果によらず)。null ならまだ一度も確認していない */
    val lastCheckedAt: Long? = null,

    /** 最後に確認できた(取得して読めた)日時 */
    val lastSuccessAt: Long? = null,

    /** 条件付きの取得に使う ETag(変わっていなければ本文を取らない) */
    val etag: String? = null,

    /** 条件付きの取得に使う Last-Modified */
    val lastModified: String? = null,

    /** 続けて失敗した回数(成功したら 0) */
    @ColumnInfo(defaultValue = "0")
    val failureCount: Int = 0,

    /** 最後の失敗の理由(利用者に見せる文)。成功したら null */
    val lastError: String? = null,

    /** すでに見た記事の目印(記事の ID または URL を改行で区切ったもの。新しいものが後ろ。古いものは切り捨てる) */
    @ColumnInfo(defaultValue = "''")
    val seenKeys: String = "",

    // ---- 絞り込み(利用者が決めるもの。バックアップに含める) ----

    /** どれかをタイトルに含む記事だけ保存する語(改行で区切る)。空なら絞り込まない */
    @ColumnInfo(defaultValue = "''")
    val includeWords: String = "",

    /** どれかをタイトルに含む記事は保存しない語(改行で区切る) */
    @ColumnInfo(defaultValue = "''")
    val excludeWords: String = "",

    /**
     * AI の関連度で絞る強さ([com.unchunks.echomark.domain.subscription.RelevanceLevel] の名前)。
     * 既定は OFF(DB v35 より前の購読は絞らない。新しく追加する購読は [com.unchunks.echomark.domain.subscription.RelevanceLevel.STANDARD])
     */
    @ColumnInfo(defaultValue = "'OFF'")
    val relevanceLevel: String = "OFF",

    /** 確認の頻度([com.unchunks.echomark.domain.subscription.CheckInterval] の名前)。既定は毎晩 */
    @ColumnInfo(defaultValue = "'NIGHTLY'")
    val checkInterval: String = "NIGHTLY",

    /** 新着が届いたら通知するか。既定はしない */
    @ColumnInfo(defaultValue = "0")
    val notify: Boolean = false
)
