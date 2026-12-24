package com.unchunks.echomark.data.ai.model

import android.content.Context
import com.unchunks.components.core.DispatcherProvider
import com.unchunks.components.web.NetworkGate
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.security.DigestInputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** おすすめのモデルのダウンロードの状態。 */
sealed interface CatalogDownloadState {
    data object Idle : CatalogDownloadState

    data class Downloading(
        val entry: ModelCatalogEntry,
        val downloadedBytes: Long,
        /** Wi-Fi の接続を待っているか */
        val waitingForNetwork: Boolean
    ) : CatalogDownloadState

    /** ダウンロードが終わり、確かめて取り込んでいる */
    data class Installing(val entry: ModelCatalogEntry) : CatalogDownloadState

    data class Failed(val entry: ModelCatalogEntry, val message: String) : CatalogDownloadState
}

/** ダウンロードしたファイルを確かめて、端末内 AI のモデル([ModelManager])か埋め込みモデル([EmbeddingModelManager])として取り込む。 */
fun interface DownloadedModelInstaller {
    /** @return ファイルの大きさと SHA-256 が合わず、加えなかったら false */
    suspend fun install(file: File, entry: ModelCatalogEntry): Boolean
}

/** モデルの種類に合った枠へ取り込む */
class CatalogModelInstaller @Inject constructor(
    private val modelManager: ModelManager,
    private val embeddingModelManager: EmbeddingModelManager
) : DownloadedModelInstaller {
    override suspend fun install(file: File, entry: ModelCatalogEntry): Boolean =
        (if (entry == ModelCatalog.embedding) embeddingModelManager else modelManager).install(file, entry)
}

/** [file] を [part] へコピーし、公開ページの大きさと SHA-256 に合うかを返す。合わなければ [part] は残さない */
internal fun copyVerified(file: File, part: File, entry: ModelCatalogEntry): Boolean {
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(file.inputStream(), digest).use { input ->
            part.outputStream().use { output -> input.copyTo(output, COPY_BUFFER_BYTES) }
        }
        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        if (part.length() == entry.sizeBytes && sha256 == entry.sha256) return true
        Timber.w("ダウンロードしたモデルが公開の値と合わない: %s (%d bytes)", entry.name, part.length())
        part.delete()
        return false
    } catch (e: Exception) {
        part.delete()
        throw e
    }
}

private const val COPY_BUFFER_BYTES = 1024 * 1024

/**
 * おすすめのモデルをダウンロードして取り込む。ダウンロードは端末(DownloadManager)に任せ、アプリを閉じても続く。
 * 進み具合はダウンロードの id を保存しておいて、AI の設定画面を開いている間に読む([refresh])。
 * 終わったダウンロードは次に画面を開いたときに取り込む(ダウンロード中に閉じても、取り込み直さずに済む)。同時に行うのは1つだけ。
 * 外部ストレージの一時的な場所から `filesDir/models/` へコピーするため、ファイルの2倍の空きが要る。
 */
@Singleton
class ModelCatalogDownloader internal constructor(
    private val client: ModelDownloadClient,
    private val installer: DownloadedModelInstaller,
    private val activeFile: File,
    private val usableBytes: () -> Long,
    private val dispatcherProvider: DispatcherProvider,
    /** オフラインモードがオンか([NetworkGate])。オンの間はダウンロードを始めない */
    private val isOffline: () -> Boolean = { false }
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        client: ModelDownloadClient,
        installer: DownloadedModelInstaller,
        dispatcherProvider: DispatcherProvider,
        gate: NetworkGate
    ) : this(
        client,
        installer,
        File(File(context.filesDir, "models"), ACTIVE_FILE_NAME),
        { context.filesDir.usableSpace },
        dispatcherProvider,
        gate::isOffline
    )

    private val _state = MutableStateFlow<CatalogDownloadState>(CatalogDownloadState.Idle)
    val state: StateFlow<CatalogDownloadState> = _state.asStateFlow()

    /** 始める・進み具合を読む・取り込むのを重ねない */
    private val mutex = Mutex()

    /** [entry] のダウンロードを始める。ほかのモデルをダウンロード中なら何もしない。 */
    suspend fun start(entry: ModelCatalogEntry): Unit = withContext(dispatcherProvider.io) {
        mutex.withLock {
            if (readActive() != null) return@withLock
            if (isOffline()) {
                _state.value = CatalogDownloadState.Failed(entry, OFFLINE_MESSAGE)
                return@withLock
            }
            val required = entry.sizeBytes * 2 + ModelImportValidator.STORAGE_MARGIN_BYTES
            val usable = usableBytes()
            if (usable < required) {
                _state.value = CatalogDownloadState.Failed(entry, ModelImportError.InsufficientStorage(required, usable).userMessage)
                return@withLock
            }
            // 前に残ったファイルがあると、別の名前で保存されて見つけられない
            client.fileOf(entry.fileName)?.delete()
            val id = client.enqueue(entry.downloadUrl, entry.name, entry.fileName)
            writeActive(id, entry)
            _state.value = CatalogDownloadState.Downloading(entry, downloadedBytes = 0, waitingForNetwork = false)
        }
    }

    /** ダウンロード中なら、やめて途中のファイルを消す。 */
    suspend fun cancel(): Unit = withContext(dispatcherProvider.io) {
        mutex.withLock {
            readActive()?.let { (id, _) ->
                client.remove(id)
                clearActive()
            }
            _state.value = CatalogDownloadState.Idle
        }
    }

    /**
     * オフラインモードにしたので、ダウンロード中ならやめる(途中のファイルも消す)。DownloadManager は端末の側で通信を
     * 続けるため、アプリの通信を止めるだけでは止まらない。やめたことは失敗として画面に出す。
     */
    suspend fun cancelForOfflineMode(): Unit = withContext(dispatcherProvider.io) {
        mutex.withLock {
            val (id, entry) = readActive() ?: return@withLock
            client.remove(id)
            clearActive()
            _state.value = CatalogDownloadState.Failed(entry, OFFLINE_MESSAGE)
        }
    }

    /** 失敗の表示を消す。 */
    fun clearFailure() {
        if (_state.value is CatalogDownloadState.Failed) _state.value = CatalogDownloadState.Idle
    }

    /** 進み具合を読み直し、終わっていれば確かめて取り込む。 */
    suspend fun refresh(): Unit = withContext(dispatcherProvider.io) {
        mutex.withLock {
            val (id, entry) = readActive() ?: return@withLock
            val progress = client.query(id)
            when (progress?.status) {
                null -> {
                    // 通知などから取り消された
                    clearActive()
                    _state.value = CatalogDownloadState.Idle
                }
                ModelDownloadProgress.Status.RUNNING, ModelDownloadProgress.Status.WAITING_FOR_NETWORK ->
                    _state.value = CatalogDownloadState.Downloading(
                        entry,
                        progress.downloadedBytes,
                        waitingForNetwork = progress.status == ModelDownloadProgress.Status.WAITING_FOR_NETWORK
                    )
                ModelDownloadProgress.Status.FAILED -> finish(id, entry, "ダウンロードできませんでした。通信を確かめて、やり直してください")
                ModelDownloadProgress.Status.SUCCESSFUL -> install(id, entry)
            }
        }
    }

    private suspend fun install(id: Long, entry: ModelCatalogEntry) {
        _state.value = CatalogDownloadState.Installing(entry)
        val file = client.fileOf(entry.fileName)
        val installed = try {
            file != null && installer.install(file, entry)
        } catch (e: CancellationException) {
            // 画面を閉じて止められたら、次に開いたときにやり直す
            throw e
        } catch (e: Exception) {
            Timber.w(e, "ダウンロードしたモデルを取り込めなかった: %s", entry.name)
            false
        }
        finish(id, entry, if (installed) null else "ダウンロードしたファイルを確かめられませんでした。やり直してください")
    }

    private fun finish(id: Long, entry: ModelCatalogEntry, failure: String?) {
        client.remove(id)
        clearActive()
        _state.value = if (failure == null) CatalogDownloadState.Idle else CatalogDownloadState.Failed(entry, failure)
    }

    /** 保存してあるダウンロードの id と、おすすめのモデル。カタログから消えたモデルのものは無いものとする */
    private fun readActive(): Pair<Long, ModelCatalogEntry>? = try {
        if (!activeFile.isFile) {
            null
        } else {
            val json = JSONObject(activeFile.readText())
            val entryId = json.getString(ENTRY_ID)
            ModelCatalog.find(entryId)?.let { json.getLong(DOWNLOAD_ID) to it }
        }
    } catch (e: Exception) {
        Timber.w(e, "ダウンロードの記録を読めない")
        null
    }

    private fun writeActive(id: Long, entry: ModelCatalogEntry) {
        activeFile.parentFile?.mkdirs()
        activeFile.writeText(JSONObject().put(DOWNLOAD_ID, id).put(ENTRY_ID, entry.id).toString())
    }

    private fun clearActive() {
        activeFile.delete()
    }

    private companion object {
        const val ACTIVE_FILE_NAME = "catalog_download.json"
        const val DOWNLOAD_ID = "downloadId"
        const val ENTRY_ID = "entryId"
        const val OFFLINE_MESSAGE = "オフラインモードの間はダウンロードできません。設定の「オフラインモード」をオフにしてから、もう一度ダウンロードしてください"
    }
}
