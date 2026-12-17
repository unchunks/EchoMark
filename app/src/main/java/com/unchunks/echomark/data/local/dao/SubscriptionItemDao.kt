package com.unchunks.echomark.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.unchunks.echomark.data.local.entity.SubscriptionItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SubscriptionItemDao {

    /** 受信箱の新着(新しく届いた順。同じ日時なら公開日時の新しい順) */
    @Query("SELECT * FROM subscription_items WHERE state = 'NEW' ORDER BY fetchedAt DESC, publishedAt DESC, id DESC")
    fun observeNew(): Flow<List<SubscriptionItemEntity>>

    /** 受信箱の新着の数(タブのバッジ) */
    @Query("SELECT COUNT(*) FROM subscription_items WHERE state = 'NEW'")
    fun observeNewCount(): Flow<Int>

    /** すべての行(入れた順。テストと確かめ用) */
    @Query("SELECT * FROM subscription_items ORDER BY id")
    suspend fun getAll(): List<SubscriptionItemEntity>

    @Query("SELECT * FROM subscription_items WHERE id = :id")
    suspend fun getById(id: Long): SubscriptionItemEntity?

    /** 同じ購読の同じ記事が既にあれば入れない */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(items: List<SubscriptionItemEntity>): List<Long>

    @Query("UPDATE subscription_items SET state = :state, stateChangedAt = :at WHERE id IN (:ids)")
    suspend fun setState(ids: List<Long>, state: String, at: Long)

    /** [before] より前に残した・捨てたものと、[newBefore] より前に届いて手付かずの新着を消す */
    @Query(
        "DELETE FROM subscription_items WHERE (state != 'NEW' AND COALESCE(stateChangedAt, fetchedAt) < :before) " +
            "OR (state = 'NEW' AND fetchedAt < :newBefore)"
    )
    suspend fun deleteOld(before: Long, newBefore: Long)
}
