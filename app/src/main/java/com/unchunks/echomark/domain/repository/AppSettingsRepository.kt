package com.unchunks.echomark.domain.repository

import com.unchunks.components.llm.ApiProvider
import com.unchunks.components.speechtext.ReadingEntry
import com.unchunks.echomark.domain.backup.AutoBackupSettings
import com.unchunks.echomark.domain.bookmark.duplicates.DuplicatePair
import com.unchunks.echomark.domain.bookmark.duplicates.DuplicateSensitivity
import com.unchunks.echomark.domain.bookmark.model.BookmarkListDisplay
import com.unchunks.echomark.domain.bookmark.model.BookmarkSortOrder
import com.unchunks.echomark.domain.bookmark.model.ReadingStyle
import com.unchunks.echomark.domain.lock.AppLockSettings
import com.unchunks.echomark.domain.model.ChatTemplate
import com.unchunks.echomark.domain.model.SummaryStyle
import com.unchunks.echomark.domain.video.VideoDownloadSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.DayOfWeek

/** AI の実行場所。 */
enum class LlmBackend { LOCAL, API }

/** AI を使う用途。用途ごとに実行場所・提供元・モデルを選べる。 */
enum class AiTask(val label: String) {
    TAGGING("タグ付け"),
    SUMMARY("要約"),
    CHAT("チャット")
}

/** 要約に Claude を使うときの既定モデル。要約は件数が多く待ち時間が目立つため、速さを優先する */
const val SUMMARY_DEFAULT_CLAUDE_MODEL = "claude-haiku-5-5"

/**
 * この用途で [provider] を選んだときの既定モデル。モデルを選んでいない(または空白に戻した)ときに使う。
 * 要約で Claude を使うときだけ [SUMMARY_DEFAULT_CLAUDE_MODEL]、それ以外は提供元の既定([ApiProvider.defaultModel])。
 */
fun AiTask.defaultApiModel(provider: ApiProvider): String =
    if (this == AiTask.SUMMARY && provider == ApiProvider.CLAUDE) SUMMARY_DEFAULT_CLAUDE_MODEL else provider.defaultModel

/**
 * クラウド API の経路を使うか。true の間は、用途ごとに端末内 AI とクラウド API(Claude・Gemini・OpenAI)を選べる。
 * false にすると、保存された設定に関係なく全用途を端末内 AI で動かし、設定や初回設定からクラウドの選択肢を消す
 * (配布の都合でクラウドを止めたいときのための切り替え。既定の実行場所はどちらでも端末内)。
 */
const val CLOUD_AI_ENABLED = true

/**
 * 1つの用途の AI の設定。
 * @property apiModels 提供元ごとのモデル ID(提供元を切り替えても、提供元ごとの選択を覚えておく)
 * @property localModelId 端末内で動かすときのモデル(取り込んだモデルの id)。null なら既定のモデル。
 *   選んだモデルを削除したときも既定のモデルを使う
 */
data class AiTaskSetting(
    val backend: LlmBackend = LlmBackend.LOCAL,
    val apiProvider: ApiProvider = ApiProvider.CLAUDE,
    val apiModels: Map<ApiProvider, String> = emptyMap(),
    val localModelId: String? = null
) {
    /** 選択中の提供元で使うモデル ID */
    val apiModel: String get() = apiModels[apiProvider]?.takeIf { it.isNotBlank() } ?: apiProvider.defaultModel

    /**
     * 同じ AI(実行場所が同じで、クラウドなら提供元とモデル、端末内なら選んだモデルも同じ)で動くか。同じなら1回の推論にまとめられる。
     * 端末内のモデルは選んだ id で比べる(片方が「既定」で、もう片方がたまたま既定と同じモデルを選んでいるときは、別々に推論する)
     */
    fun sameEngineAs(other: AiTaskSetting): Boolean =
        backend == other.backend &&
            when (backend) {
                LlmBackend.LOCAL -> localModelId == other.localModelId
                LlmBackend.API -> apiProvider == other.apiProvider && apiModel == other.apiModel
            }
}

/** 埋め込み(検索用のベクトル)の API がある提供元。設定に出す順。Claude には埋め込みの API が無い */
val EMBEDDING_API_PROVIDERS: List<ApiProvider> = listOf(ApiProvider.GEMINI, ApiProvider.OPENAI)

/**
 * 検索用の埋め込み(ベクトル)を作る場所。意味での検索・関連・重複の検出・チャットの資料探しに使う。
 * 端末内なら取り込んだ埋め込みモデル、クラウド API なら [apiProvider] の埋め込み API で作る。
 * 作る場所を変えるとベクトルの版が変わるため、全ブックマークの埋め込みを作り直す。
 * @property apiProvider クラウド API で作るときの提供元([EMBEDDING_API_PROVIDERS] のどれか)
 */
data class EmbeddingSetting(
    val backend: LlmBackend = LlmBackend.LOCAL,
    val apiProvider: ApiProvider = EMBEDDING_API_PROVIDERS.first()
) {
    /** クラウド API で作るときの提供元。端末内で作るなら null */
    val cloudProvider: ApiProvider? get() = apiProvider.takeIf { backend == LlmBackend.API }
}

/** 画面の明暗。SYSTEM は端末の設定に合わせる。 */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * アプリ全体の見た目(配色・文字・角丸)。明暗([ThemeMode])やダイナミックカラーとは独立して選べる。
 * - YAMABIKO: 既定。声が山に当たって返る「やまびこ」。松の青緑と柿色の日(ダークは夜の山と月)で、上のバーに山並みを描く
 * - CLASSIC: これまでの Material 3 の標準的な見た目
 * - ECHO: Material 3 Expressive。大きな見出しと角丸で、再発見と AI 要約を目立たせる
 * - PAPER: 読書アプリ風。明朝体の見出しと紙色の背景で、色数を絞る
 * - CLEAR: iPhone 風(iOS の標準アプリのような見た目)。淡い灰色の地に白い角丸のカード、青のアクセント、太い見出しと、
 *   中身の上に浮かぶガラスのタブバー(リキッドグラス)
 * - SOFT: ニューモフィズム。地色と同じ面を光と影で浮かせ、やわらかな立体感を出す
 */
enum class DesignStyle {
    YAMABIKO, CLASSIC, ECHO, PAPER, CLEAR, SOFT;

    companion object {
        /** 選んでいない人に使うデザイン */
        val DEFAULT = YAMABIKO
    }
}

/** 再発見ダイジェスト通知の設定。 */
data class RediscoverSettings(
    val enabled: Boolean = false,
    val dayOfWeek: DayOfWeek = DayOfWeek.SUNDAY,
    val hour: Int = 20,
    val minute: Int = 0
)

/**
 * ブックマークの処理(本文の取得・中身の取り出し・AI 処理)をいつ・どれだけ動かすか。
 * 端末への負担(電池・通信量・発熱)と、クラウド API の使いすぎを抑えるための設定。
 */
data class ProcessingSettings(
    /** 充電中だけ、中身の取り出し(文字起こしなど)と AI 処理を動かす(#8) */
    val chargingOnly: Boolean = false,
    /** Wi-Fi など従量課金でない接続のときだけ、本文の取得とクラウド API の処理を動かす */
    val unmeteredOnly: Boolean = false,
    /** 保存したもの・まとめての再処理を、すぐに処理せず夜間にまとめて処理する(#9) */
    val nightlyBatch: Boolean = false,
    /** 夜間の処理を始める時刻(時) */
    val nightlyHour: Int = DEFAULT_NIGHTLY_HOUR,
    /** 同時に動かす、中身の取り出し・AI 処理の数(#70) */
    val maxConcurrent: Int = DEFAULT_MAX_CONCURRENT,
    /** 処理でクラウド API を呼ぶ回数の上限(1 分あたり)。0 なら制限しない(#70) */
    val apiRequestsPerMinute: Int = 0
) {
    companion object {
        const val DEFAULT_NIGHTLY_HOUR = 2
        const val DEFAULT_MAX_CONCURRENT = 2
        const val MAX_CONCURRENT_LIMIT = 4
        /** 設定画面で選べる、クラウド API の呼び出しの上限(1 分あたり、0 は制限なし) */
        val API_RATE_CHOICES = listOf(0, 5, 10, 20, 60)
    }
}

/** アプリ設定(DataStore)。 */
interface AppSettingsRepository {
    /** 処理をいつ・どれだけ動かすか */
    val processingSettings: Flow<ProcessingSettings>

    /** 処理の設定を書き換える(値は範囲に収めて保存する) */
    suspend fun updateProcessingSettings(transform: (ProcessingSettings) -> ProcessingSettings)

    /** 要約の言語と書き方(#12・#16)。既定は日本語の文章 */
    val summaryStyle: Flow<SummaryStyle>

    /** 要約の言語・書き方を書き換える */
    suspend fun updateSummaryStyle(transform: (SummaryStyle) -> SummaryStyle)

    /** 用途ごとの AI の設定(全用途がそろったマップ)。API キーは [ApiKeyRepository] 側で管理する。 */
    val aiTaskSettings: Flow<Map<AiTask, AiTaskSetting>>
    val rediscoverSettings: Flow<RediscoverSettings>

    /** テーマ(明暗)。既定は端末の設定に合わせる。 */
    val themeMode: Flow<ThemeMode>

    /** 壁紙の色を使うダイナミックカラー(Android 12+)。既定はブランド配色(false)。 */
    val dynamicColor: Flow<Boolean>

    /** アプリ全体のデザイン。既定はこれまでの見た目(CLASSIC)。 */
    val designStyle: Flow<DesignStyle>

    /** 一覧の「新しいデザインを試す」のお知らせを、選ぶか閉じるかして見終えたか。 */
    val designIntroSeen: Flow<Boolean>

    /** 初回オンボーディングを終えた(スキップを含む)か。 */
    val onboardingCompleted: Flow<Boolean>

    /**
     * クラウド API 選択時に、保存したファイル(画像・PDF・音声・動画)そのものを提供元へ送って解析してよいか。
     * false なら端末内で取り出したテキスト(OCR・文字起こしなど)だけを送る。既定は true。
     */
    val sendFilesToCloud: Flow<Boolean>

    /**
     * 端末内 AI(LLM)を GPU で動かしてよいか(実験的)。速くなるが、端末・モデルによっては GPU のドライバの中で落ちて
     * アプリごと終了することがあるため、既定は false(CPU)。オンでも GPU で落ちたモデルは自動で CPU に戻す。
     */
    val localLlmUseGpu: Flow<Boolean>

    /**
     * 検索用の埋め込みを作る場所(端末内・クラウド API)。既定は端末内。
     * [CLOUD_AI_ENABLED] が false の間は、保存された値に関係なく端末内。
     */
    val embeddingSetting: Flow<EmbeddingSetting>

    /** ユーザーが保存したチャットのテンプレート(新しい順)。 */
    val chatTemplates: Flow<List<ChatTemplate>>

    /** ポッドキャストの読み上げに使う、利用者の読みの辞書(新しく入れた順)。 */
    val readingDictionary: Flow<List<ReadingEntry>>

    /** 検索の履歴(新しい順)。端末の中だけに残し、バックアップには含めない。 */
    val searchHistory: Flow<List<String>>

    /** 重複・関連の見つけ方の厳しさ(しきい値は [DuplicateSensitivity])。既定は標準。 */
    val duplicateSensitivity: Flow<DuplicateSensitivity>

    /**
     * 重複の候補で「両方残す」と答えた組。次から候補に出さない。端末の中だけに残し、バックアップには含めない
     * (復元でブックマークの ID が変わるので、持ち越しても意味が無い)。「全データを削除」では消す。
     */
    val dismissedDuplicates: Flow<Set<DuplicatePair>>

    /** 夜間にリンク切れを確認する(#94)。確認は処理の設定(充電中だけ・Wi-Fi のときだけ)に従う。既定はオン */
    val linkCheckEnabled: Flow<Boolean>

    /** 動画のファイルのオフライン保存の設定(Wi-Fi のときだけ・保存する合計の上限)。端末ごとの設定で、バックアップには入れない */
    val videoDownloadSettings: Flow<VideoDownloadSettings>

    suspend fun setVideoDownloadWifiOnly(enabled: Boolean)

    suspend fun setVideoDownloadMaxTotalBytes(bytes: Long)

    /** 場所の画面で「地図の背景」を出す(#85)。オンにすると、画面を開いている間だけ地図のタイルをネットワークから読む。既定はオフ */
    val placesMapBackground: Flow<Boolean>

    /** 一覧の並び順。アプリを開き直しても前回選んだ順で出す。既定は新しい順。 */
    val bookmarkSortOrder: Flow<BookmarkSortOrder>

    /** 一覧の見せ方(カード・コンパクト・グリッド)。アプリを開き直しても前回選んだものにする。既定はカード。 */
    val bookmarkListDisplay: Flow<BookmarkListDisplay>

    /** 読書モードの見た目(文字の大きさ・背景・書体)。 */
    val readingStyle: Flow<ReadingStyle>

    /**
     * オフラインモード。オンの間、アプリは一切ネットワークに接続しない(通信してよいかは
     * [com.unchunks.components.web.NetworkGate] の1か所で決める)。通信の要る処理(本文の取得など)は
     * 処理待ちのまま残し、オフにしたら積み直す。既定はオフ。
     * 「全データを削除」で設定を初期化しても、オンのままにする(初期化をきっかけに通信を始めないように)。
     */
    val offlineMode: Flow<Boolean>

    /**
     * アプリのロック(#100)。既定はオフ。「全データを削除」で設定を初期化しても、オンにしたロックは残す
     * (初期化をきっかけに守りを外さないように)
     */
    val appLock: Flow<AppLockSettings>

    /** 自動バックアップ(毎晩、選んだフォルダに書き出す)。既定はオフ */
    val autoBackup: Flow<AutoBackupSettings>

    suspend fun updateAutoBackup(transform: (AutoBackupSettings) -> AutoBackupSettings)

    /**
     * バックアップに入れる端末の設定(名前 → 値)。どれを入れるかは BackupCoverage(API キー・この端末だけの設定・ロックは入らない)。
     * 値は保存してあるものだけ(既定のままのものは入らない)
     */
    suspend fun exportBackupSettings(): Map<String, Any>

    /**
     * バックアップの設定に置き換える(利用者が「設定も戻す」を選んだとき)。BackupCoverage で戻すと決めた設定だけを、
     * 決めた型のときだけ書く。戻す設定のうちバックアップに無いものは既定に戻す(書き出した端末で既定のままだったもの)。
     * 戻した数を返す
     */
    suspend fun restoreBackupSettings(values: Map<String, Any>): Int

    /** アプリのロックの設定を書き換える(オンにする前に、画面で本人を確かめること) */
    suspend fun updateAppLock(transform: (AppLockSettings) -> AppLockSettings)

    suspend fun setLlmBackend(task: AiTask, backend: LlmBackend)
    suspend fun setApiProvider(task: AiTask, provider: ApiProvider)

    /** [task] で [provider] を使うときのモデル ID を保存する。空白なら既定値に戻す。 */
    suspend fun setApiModel(task: AiTask, provider: ApiProvider, modelId: String)

    /** [task] を端末内で動かすときのモデル([AiTaskSetting.localModelId])を保存する。null なら既定のモデルに戻す。 */
    suspend fun setLocalModel(task: AiTask, modelId: String?)
    suspend fun setThemeMode(mode: ThemeMode)
    suspend fun setDynamicColor(enabled: Boolean)
    suspend fun setDesignStyle(style: DesignStyle)
    suspend fun setDesignIntroSeen()
    suspend fun setOnboardingCompleted(completed: Boolean)
    suspend fun setSendFilesToCloud(enabled: Boolean)
    suspend fun setLocalLlmUseGpu(enabled: Boolean)

    /** [setting] の提供元が [EMBEDDING_API_PROVIDERS] に無ければ、提供元は今のまま */
    suspend fun setEmbeddingSetting(setting: EmbeddingSetting)
    suspend fun setBookmarkSortOrder(sortOrder: BookmarkSortOrder)
    suspend fun setBookmarkListDisplay(display: BookmarkListDisplay)
    suspend fun setReadingStyle(style: ReadingStyle)

    suspend fun setDuplicateSensitivity(sensitivity: DuplicateSensitivity)

    suspend fun setLinkCheckEnabled(enabled: Boolean)
    suspend fun setPlacesMapBackground(enabled: Boolean)

    /**
     * オフラインモードを保存する。画面からは [com.unchunks.echomark.data.network.OfflineModeController] を通して切り替える
     * (待っている処理の積み直し・ダウンロードの取り消しも行う)。
     */
    suspend fun setOfflineMode(enabled: Boolean)

    /** [transform] で「両方残す」と答えた重複の組を書き換える */
    suspend fun updateDismissedDuplicates(transform: (Set<DuplicatePair>) -> Set<DuplicatePair>)

    /** [transform] で検索の履歴を書き換える */
    suspend fun updateSearchHistory(transform: (List<String>) -> List<String>)

    /** [transform] でチャットのテンプレートを書き換える */
    suspend fun updateChatTemplates(transform: (List<ChatTemplate>) -> List<ChatTemplate>)

    /** [transform] で読みの辞書を書き換える */
    suspend fun updateReadingDictionary(transform: (List<ReadingEntry>) -> List<ReadingEntry>)
    suspend fun setRediscoverEnabled(enabled: Boolean)
    suspend fun setRediscoverSchedule(dayOfWeek: DayOfWeek, hour: Int, minute: Int)

    /** 再発見通知に出したブックマークの bookmarkId -> 通知時刻(epoch millis)。 */
    suspend fun getRediscoverNotified(): Map<Long, Long>

    /** 通知したブックマークを記録する。クールダウンを過ぎた古い記録はここで掃除する。 */
    suspend fun recordRediscoverNotified(ids: List<Long>, notifiedAt: Long)

    /**
     * 設定を既定値に戻す(全データ削除で「設定も初期化」を選んだとき)。
     * オンボーディング済みの記録は残す(削除直後に案内が再表示されないように)。
     * オンにしたオフラインモード・アプリのロックも残す(初期化をきっかけに通信を始めない・守りを外さないように)。
     */
    suspend fun resetToDefaults()
}

/** 1つの用途の AI の設定。 */
fun AppSettingsRepository.aiTaskSetting(task: AiTask): Flow<AiTaskSetting> =
    aiTaskSettings.map { it[task] ?: AiTaskSetting() }
