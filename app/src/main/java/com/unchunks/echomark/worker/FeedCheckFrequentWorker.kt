package com.unchunks.echomark.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.unchunks.components.web.NetworkGate
import com.unchunks.echomark.data.feed.FeedChecker
import com.unchunks.echomark.data.feed.InboxRelevanceScorer
import com.unchunks.echomark.data.local.dao.SubscriptionDao
import com.unchunks.echomark.domain.repository.AppSettingsRepository
import com.unchunks.echomark.domain.repository.ProcessingSettings
import com.unchunks.echomark.domain.subscription.CheckInterval
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import timber.log.Timber
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * 毎晩より頻繁に確認する購読([CheckInterval])を、1時間ごとに確かめる定期の仕事。期限が来たものだけ確認し([FeedChecker.checkDue])、
 * 関連度を付け、通知する購読の新着を知らせる。頻繁に確認する購読が無くなったら [FrequentFeedCheckSync] が取り消す。
 */
@HiltWorker
class FeedCheckFrequentWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val checker: FeedChecker,
    private val scorer: InboxRelevanceScorer,
    private val notifier: NewItemsNotifier,
    private val gate: NetworkGate
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (gate.isOffline()) return Result.success()
        val now = System.currentTimeMillis()
        val summary = checker.checkDue(now)
        if (summary.checked == 0) return Result.success()
        Timber.i("頻繁に確認する購読を確認: %d 件を確認、%d 件が届いた", summary.checked, summary.added)
        if (summary.added > 0) {
            scorer.scorePending()
            notifier.notifyNew(since = now)
        }
        // 失敗しても次の回(1時間後)にまた確かめるので、やり直しはしない
        return Result.success()
    }

    companion object {
        const val WORK_NAME = "feed_check_frequent"

        /**
         * 実行の条件。Wi-Fi など従量課金でない接続のときだけ(unmeteredOnly)は守る。
         * 充電中だけ(chargingOnly)は見ない(充電中しか動かないと、頻度を上げた意味が無くなるため。1回の確認は軽い)
         */
        internal fun requestFor(settings: ProcessingSettings): PeriodicWorkRequest =
            PeriodicWorkRequestBuilder<FeedCheckFrequentWorker>(1, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (settings.unmeteredOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .build()
                )
                .build()
    }
}

/**
 * 1時間ごとの定期の仕事([FeedCheckFrequentWorker])を、要るときだけ登録する。毎晩より頻繁に確認する有効な購読があれば登録し、
 * 無ければ取り消す。購読の頻度・オンオフ・削除を変えたときと、毎晩の夜間の仕事で呼ぶ(登録が消えていても直る)。
 */
class FrequentFeedCheckSync @Inject constructor(
    private val workManager: WorkManager,
    private val subscriptionDao: SubscriptionDao,
    private val appSettings: AppSettingsRepository
) {
    suspend fun sync() {
        val needed = subscriptionDao.getEnabled().any { CheckInterval.of(it.checkInterval) != CheckInterval.NIGHTLY }
        if (needed) {
            // 通信の設定が変わっていれば条件も変える(UPDATE。次に動く時刻はそのまま)
            val request = FeedCheckFrequentWorker.requestFor(appSettings.processingSettings.first())
            workManager.enqueueUniquePeriodicWork(FeedCheckFrequentWorker.WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        } else {
            workManager.cancelUniqueWork(FeedCheckFrequentWorker.WORK_NAME)
        }
    }
}
