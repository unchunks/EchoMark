package com.unchunks.echomark.screenshot

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.unchunks.components.llm.ApiProvider
import com.unchunks.echomark.domain.bookmark.model.Bookmark
import com.unchunks.echomark.domain.bookmark.model.BookmarkType
import com.unchunks.echomark.domain.model.Tag
import com.unchunks.echomark.domain.repository.DesignStyle
import com.unchunks.echomark.domain.bookmark.model.RecommendationReason
import com.unchunks.echomark.domain.bookmark.model.Recommendation
import com.unchunks.echomark.domain.repository.LlmBackend
import com.unchunks.echomark.domain.repository.RediscoverSettings
import com.unchunks.echomark.domain.subscription.InboxItem
import com.unchunks.echomark.domain.subscription.SubscriptionType
import com.unchunks.echomark.testing.aiTasks
import com.unchunks.echomark.ui.bookmark.BookmarkListCallbacks
import com.unchunks.echomark.ui.bookmark.BookmarkListContent
import com.unchunks.echomark.ui.bookmark.BookmarkListUiState
import com.unchunks.echomark.ui.bookmark.DesignIntroBanner
import com.unchunks.echomark.ui.components.PreviewSamples
import com.unchunks.echomark.ui.inbox.InboxActions
import com.unchunks.echomark.ui.inbox.InboxContent
import com.unchunks.echomark.ui.inbox.InboxUiState
import com.unchunks.echomark.ui.navigation.EchoMarkAppScaffold
import com.unchunks.echomark.ui.navigation.currentAdaptiveLayout
import com.unchunks.echomark.ui.settings.AiSummary
import com.unchunks.echomark.ui.settings.DesignStyleDialog
import com.unchunks.echomark.ui.settings.SettingsActions
import com.unchunks.echomark.ui.settings.SettingsContent
import com.unchunks.echomark.ui.settings.SettingsUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 設定の「デザイン」で選べる見た目(エコー・ペーパー)。クラシックは各画面のスクリーンショットテストが撮っている。
 * 一覧(再発見の帯・カード・ナビゲーションバー)と設定画面、デザインを選ぶダイアログを撮る。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h860dp-xhdpi")
class DesignStyleScreenshotTest {

    @get:Rule
    val screenshot = ScreenshotRule()

    private val now = PreviewSamples.NOW
    private val day = 24 * 60 * 60 * 1000L

    private val listState = BookmarkListUiState(
        bookmarks = PreviewSamples.all,
        allTags = listOf(Tag(1, "Android"), Tag(2, "Compose"), Tag(3, "読書")),
        rediscover = listOf(
            Bookmark(
                id = 20, type = BookmarkType.URL, contentUri = "https://zenn.dev/articles/kotlin-flow",
                title = "Kotlin Flow の cold / hot を図で理解する", siteName = "Zenn",
                createdAt = now - 90 * day, lastAccessedAt = now - 60 * day
            ),
            Bookmark(
                id = 21, type = BookmarkType.TEXT, title = "来年やりたいことリスト",
                createdAt = now - 45 * day, lastAccessedAt = now - 45 * day
            )
        ),
        totalCount = PreviewSamples.all.size
    )

    private val settingsState = SettingsUiState(
        isLoaded = true,
        ai = AiSummary(
            tasks = aiTasks(LlmBackend.API, ApiProvider.CLAUDE),
            configuredProviders = setOf(ApiProvider.CLAUDE)
        ),
        rediscover = RediscoverSettings(enabled = true),
        versionLabel = "1.0 (1)"
    )

    @Composable
    private fun LibraryFrame(state: BookmarkListUiState = listState, topNotice: (@Composable () -> Unit)? = null) {
        val layout = currentAdaptiveLayout()
        EchoMarkAppScaffold(
            showNavigation = true,
            selectedRoute = "bookmarks",
            onNavigate = {},
            navigation = layout.navigation
        ) { modifier ->
            BookmarkListContent(
                uiState = state,
                snackbarHostState = SnackbarHostState(),
                callbacks = BookmarkListCallbacks(),
                nowMillis = now,
                modifier = modifier,
                topNotice = topNotice
            )
        }
    }

    @Composable
    private fun SettingsFrame(style: DesignStyle) {
        SettingsContent(
            uiState = settingsState.copy(designStyle = style),
            actions = SettingsActions(onOpenOnboarding = {})
        )
    }

    /** クラシックのまま一覧を開いた人に、一度だけ新しいデザインを案内する */
    @Test
    fun libraryDesignIntro() = screenshot.captureScreenLightDark("design_intro_library", heightDp = 860) {
        LibraryFrame(topNotice = { DesignIntroBanner(onChoose = {}, onDismiss = {}) })
    }

    @Test
    fun libraryEcho() = screenshot.captureScreenLightDark(
        "design_echo_library", heightDp = 860, designStyle = DesignStyle.ECHO
    ) { LibraryFrame() }

    @Test
    fun libraryPaper() = screenshot.captureScreenLightDark(
        "design_paper_library", heightDp = 860, designStyle = DesignStyle.PAPER
    ) { LibraryFrame() }

    @Test
    fun settingsEcho() = screenshot.captureScreenLightDark(
        "design_echo_settings", heightDp = 860, designStyle = DesignStyle.ECHO
    ) { SettingsFrame(DesignStyle.ECHO) }

    @Test
    fun settingsPaper() = screenshot.captureScreenLightDark(
        "design_paper_settings", heightDp = 860, designStyle = DesignStyle.PAPER
    ) { SettingsFrame(DesignStyle.PAPER) }

    @Test
    fun libraryClear() = screenshot.captureScreenLightDark(
        "design_clear_library", heightDp = 860, designStyle = DesignStyle.CLEAR
    ) { LibraryFrame() }

    @Test
    fun librarySoft() = screenshot.captureScreenLightDark(
        "design_soft_library", heightDp = 860, designStyle = DesignStyle.SOFT
    ) { LibraryFrame() }

    private val inboxState = InboxUiState(
        loaded = true,
        hasSubscriptions = true,
        items = (1..6L).map { i ->
            InboxItem(
                id = i, subscriptionId = 1, subscriptionTitle = "開発ブログ", subscriptionType = SubscriptionType.RSS, source = null,
                url = "https://blog.example.com/entry/$i", title = "Compose のリストを速くするために見直したこと その $i",
                summary = "一覧のスクロールが重い原因を調べて、安定した型と key を見直しました。",
                publishedAt = now - i * 60 * 60 * 1000L, fetchedAt = now
            )
        }
    )

    /** やまびこのタブの最初の画面。上のバーに山並みを敷く */
    @Test
    fun inboxYamabiko() = screenshot.captureScreenLightDark(
        "design_yamabiko_inbox", heightDp = 860, designStyle = DesignStyle.YAMABIKO
    ) {
        EchoMarkAppScaffold(
            showNavigation = true,
            selectedRoute = "inbox",
            onNavigate = {},
            navigation = currentAdaptiveLayout().navigation
        ) { modifier ->
            InboxContent(state = inboxState, actions = InboxActions(), modifier = modifier, nowMillis = now)
        }
    }

    @Test
    fun libraryYamabiko() = screenshot.captureScreenLightDark(
        "design_yamabiko_library", heightDp = 860, designStyle = DesignStyle.YAMABIKO
    ) { LibraryFrame() }

    /** 「次に読む」のカードも、一覧のカードと同じ白(ダークは一段明るい面)にそろえる */
    @Test
    fun libraryYamabikoRecommendations() = screenshot.captureScreenLightDark(
        "design_yamabiko_library_recommendations", heightDp = 860, designStyle = DesignStyle.YAMABIKO
    ) {
        LibraryFrame(
            listState.copy(
                rediscover = emptyList(),
                recommendations = listOf(
                    Recommendation(listState.rediscover.first(), RecommendationReason.Recent)
                )
            )
        )
    }

    /** 文字を大きくしているときは、題名と重なる日・月を描かない */
    @Test
    fun libraryYamabikoLargeFont() = screenshot.captureScreenLightDark(
        "design_yamabiko_library_large_font", heightDp = 860, fontScale = 2f, designStyle = DesignStyle.YAMABIKO
    ) { LibraryFrame() }

    @Test
    fun settingsYamabiko() = screenshot.captureScreenLightDark(
        "design_yamabiko_settings", heightDp = 860, designStyle = DesignStyle.YAMABIKO
    ) { SettingsFrame(DesignStyle.YAMABIKO) }

    /** クリアでは、開始画面の「新着」の一覧もガラスのボトムバーの裏を通る(下のカードがバー越しに透けて見える) */
    @Test
    fun inboxClear() = screenshot.captureScreenLightDark(
        "design_clear_inbox", heightDp = 860, designStyle = DesignStyle.CLEAR
    ) {
        EchoMarkAppScaffold(
            showNavigation = true,
            selectedRoute = "inbox",
            onNavigate = {},
            navigation = currentAdaptiveLayout().navigation
        ) { modifier ->
            InboxContent(state = inboxState, actions = InboxActions(), modifier = modifier, nowMillis = now)
        }
    }

    @Test
    fun settingsClear() = screenshot.captureScreenLightDark(
        "design_clear_settings", heightDp = 860, designStyle = DesignStyle.CLEAR
    ) { SettingsFrame(DesignStyle.CLEAR) }

    @Test
    fun settingsSoft() = screenshot.captureScreenLightDark(
        "design_soft_settings", heightDp = 860, designStyle = DesignStyle.SOFT
    ) { SettingsFrame(DesignStyle.SOFT) }

    @Test
    fun designDialog() =screenshot.captureDialogLightDark("settings_dialog_design") {
        DesignStyleDialog(selected = DesignStyle.ECHO, dynamicColor = false, onSelect = {}, onDismiss = {})
    }

    /** ダイナミックカラーがオンなら、配色は壁紙に合わせることを先に伝える */
    @Test
    fun designDialogWithDynamicColor() = screenshot.captureDialogLightDark("settings_dialog_design_dynamic_color") {
        DesignStyleDialog(selected = DesignStyle.CLASSIC, dynamicColor = true, onSelect = {}, onDismiss = {})
    }
}
