package com.unchunks.echomark.worker

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.unchunks.echomark.EchoMarkApplication
import com.unchunks.echomark.MainActivity
import com.unchunks.echomark.R
import com.unchunks.echomark.domain.repository.SubscriptionRepository
import com.unchunks.echomark.domain.subscription.InboxItem
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import timber.log.Timber
import javax.inject.Inject

/**
 * 購読の確認で届いた新着を通知する。通知をオンにした購読([com.unchunks.echomark.domain.subscription.Subscription.notify])の
 * 新着のうち、AI の関連度が低いもの以外を数え、購読ごとの件数を1つの通知にまとめる。押すと「新着」タブ(開始画面)が開く。
 * 通知が許可されていなければ何もしない。
 */
class NewItemsNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: SubscriptionRepository
) {

    /** [since] 以降に届いた新着を知らせる。知らせた件数を返す */
    suspend fun notifyNew(since: Long): Int {
        val notifyIds = repository.observeAll().first().filter { it.notify && it.enabled }.map { it.id }.toSet()
        if (notifyIds.isEmpty()) return 0
        val items = repository.observeInbox().first().filter { it.subscriptionId in notifyIds }
        val content = content(items, since) ?: return 0
        val manager = NotificationManagerCompat.from(context)
        // API 33 以降は通知の許可が無いときも false になる
        if (!manager.areNotificationsEnabled()) {
            Timber.i("通知が無効のため、購読の新着を知らせない")
            return 0
        }
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val notification = NotificationCompat.Builder(context, EchoMarkApplication.SUBSCRIPTION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.text))
            .setContentIntent(PendingIntent.getActivity(context, REQUEST_CODE, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setNumber(content.count)
            .setAutoCancel(true)
            .build()
        return try {
            manager.notify(NOTIFICATION_ID, notification)
            content.count
        } catch (e: SecurityException) {
            // 許可が実行中に取り消された場合など
            Timber.w(e, "購読の新着の通知に失敗")
            0
        }
    }

    /** 通知の文 */
    internal data class Content(val title: String, val text: String, val count: Int)

    companion object {
        private const val NOTIFICATION_ID = 7_801
        private const val REQUEST_CODE = 7_801

        /** 通知の本文に並べる購読の数(残りは「ほか N 件の購読」) */
        private const val MAX_SUBSCRIPTIONS_IN_TEXT = 4

        /**
         * [items](通知をオンにした購読の受信箱)のうち、[since] 以降に届き、関連度が低くないものの通知の文。無ければ null
         */
        internal fun content(items: List<InboxItem>, since: Long): Content? {
            val fresh = items.filter { it.fetchedAt >= since && !it.lowRelevance }
            if (fresh.isEmpty()) return null
            val bySubscription = fresh.groupBy { it.subscriptionTitle }.entries.sortedByDescending { it.value.size }
            val shown = bySubscription.take(MAX_SUBSCRIPTIONS_IN_TEXT).joinToString("、") { "${it.key} ${it.value.size} 件" }
            val rest = bySubscription.size - MAX_SUBSCRIPTIONS_IN_TEXT
            val text = if (rest > 0) "$shown、ほか $rest 件の購読" else shown
            val title = if (fresh.size == 1) "新着: ${fresh.single().title ?: fresh.single().subscriptionTitle}" else "新着が ${fresh.size} 件届きました"
            return Content(title, text, fresh.size)
        }
    }
}
