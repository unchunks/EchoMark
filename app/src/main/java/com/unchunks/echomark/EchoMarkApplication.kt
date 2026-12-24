package com.unchunks.echomark

import android.app.Application
import android.os.StrictMode
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.unchunks.components.applock.AppLockManager
import com.unchunks.components.core.ComponentLog
import com.unchunks.components.core.LogSink
import com.unchunks.echomark.crash.CrashReporter
import com.unchunks.echomark.crash.CrashReporter.recordWorkerFailures
import com.unchunks.echomark.data.ai.local.LocalLlmProvider
import com.unchunks.echomark.data.attachment.UnusedAttachmentCleaner
import com.unchunks.echomark.ui.widget.RediscoverWidgetUpdater
import com.unchunks.echomark.worker.BulkProcessingNotifier
import com.unchunks.echomark.worker.ReembedAllWorker
import com.unchunks.echomark.worker.StalledAiProcessingRecovery
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import okhttp3.OkHttpClient
import timber.log.Timber
import javax.inject.Inject

@HiltAndroidApp
class EchoMarkApplication : Application(), Configuration.Provider, SingletonImageLoader.Factory {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var workManager: WorkManager
    // 画像を初めて読み込むまで生成しないよう Lazy で受け取る
    @Inject lateinit var okHttpClient: Lazy<OkHttpClient>
    @Inject lateinit var rediscoverWidgetUpdater: RediscoverWidgetUpdater
    @Inject lateinit var stalledAiProcessingRecovery: StalledAiProcessingRecovery
    @Inject lateinit var bulkProcessingNotifier: BulkProcessingNotifier
    @Inject lateinit var unusedAttachmentCleaner: UnusedAttachmentCleaner
    @Inject lateinit var appLockManager: AppLockManager

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            // ワーカーが例外で失敗したら端末内のクラッシュログに残す
            .recordWorkerFailures(this)
            .build()

    override fun onCreate() {
        super.onCreate()
        // debug ビルドでは、メインスレッドでのディスクの読み書き・通信を Logcat に出す(もたつきの原因を探すため。release では何もしない)
        if (BuildConfig.DEBUG) enableStrictMode()

        // 捕まえられない例外などを端末内のファイルに残す(外部サービスには送らない)。設定画面から見る・共有する・消す
        CrashReporter.install(this)
        Timber.plant(CrashReporter.errorTree(this))
        // ログは debug ビルドだけ Logcat に出す(release では本文や URL を残さない)
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
        // 部品(components)のうち Android に依存しないもののログも Timber に流す
        ComponentLog.sink = LogSink { level, tag, message, error -> Timber.tag(tag).log(level.priority, error, message) }

        // アプリのロック。最初の Activity が作られる前に、すべての Activity の出入りを見始める
        appLockManager.install(this)

        createNotificationChannels()
        // ブックマークの保存・削除・閲覧に合わせて、ホーム画面ウィジェットを描き直す
        rediscoverWidgetUpdater.start()
        // 処理待ち・処理中のままワークが失われたブックマークの AI 処理を積み直す
        stalledAiProcessingRecovery.start()
        // まとめての処理が動いている間、進み具合の通知を出す
        bulkProcessingNotifier.start()
        // 削除したブックマークの添付ファイルなど、使われなくなってしばらく経ったファイルを消す
        unusedAttachmentCleaner.start()

        workManager.enqueueUniqueWork(
            ReembedAllWorker.WORK_NAME,
            // 起動のたびに再実行・中断しないよう、実行中/待機中のものがあればそれを維持する
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ReembedAllWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
        )
    }

    /**
     * メモリが逼迫したら、使っていない端末内 LLM のエンジン(モデルのメモリ。数百MB〜数GB)を手放す。
     * 推論中は解放しない。次に使うときに読み込み直す。
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        LocalLlmProvider.trimMemory(level)
    }

    /** Coil の画像読み込み。通信は NetworkModule の共通 OkHttpClient を使う。 */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { okHttpClient.get() })) }
            .crossfade(true)
            .build()

    /** メインスレッドでのディスクの読み書き・通信を、止めずに Logcat(タグ StrictMode)へ出す */
    private fun enableStrictMode() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectNetwork()
                .penaltyLog()
                .build()
        )
    }

    /** 通知チャンネルを作成する(既存なら何もしない)。 */
    private fun createNotificationChannels() {
        val channel = NotificationChannelCompat.Builder(
            REDISCOVER_CHANNEL_ID,
            NotificationManagerCompat.IMPORTANCE_LOW
        )
            .setName(getString(R.string.notification_channel_rediscover))
            .setDescription(getString(R.string.notification_channel_rediscover_desc))
            .build()
        NotificationManagerCompat.from(this).createNotificationChannel(channel)
        // 自動バックアップを保存できなかったとき(保存先のフォルダを使えなくなったなど)の知らせ
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(AUTO_BACKUP_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(getString(R.string.notification_channel_auto_backup))
                .setDescription(getString(R.string.notification_channel_auto_backup_desc))
                .build()
        )
        // 購読の新着(通知をオンにした購読だけ)
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(SUBSCRIPTION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(getString(R.string.notification_channel_subscription))
                .setDescription(getString(R.string.notification_channel_subscription_desc))
                .build()
        )
    }

    companion object {
        const val REDISCOVER_CHANNEL_ID = "rediscover_digest"
        const val AUTO_BACKUP_CHANNEL_ID = "auto_backup"
        const val SUBSCRIPTION_CHANNEL_ID = "subscription_new_items"
    }
}
