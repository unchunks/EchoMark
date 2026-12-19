package com.unchunks.echomark.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import com.unchunks.echomark.ui.bookmark.BookmarkListScreen
import com.unchunks.echomark.ui.bookmark.BookmarkViewModel
import com.unchunks.echomark.ui.bookmark.DesignIntroViewModel
import com.unchunks.echomark.ui.bookmark.ListLaunchAction
import com.unchunks.echomark.ui.review.ReadLaterViewModel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * 一覧(開始画面)へ、ほかの画面やアプリショートカットから渡す依頼。
 *
 * 一覧の [NavBackStackEntry.savedStateHandle] に入れて届ける。この SavedStateHandle は
 * hiltViewModel() で作る [BookmarkViewModel] の SavedStateHandle とは別物なので、ViewModel が直接は読めない。
 * そのため一覧の画面([BookmarkListDestination])がエントリ側を購読し、ViewModel の関数を呼んで渡す。
 */
internal object BookmarkListRequests {
    /** タグ管理画面から「このタグで絞り込む」 */
    const val KEY_SELECT_TAG_ID = "selectTagId"

    /** 起動直後の操作([ListLaunchAction] の name) */
    const val KEY_LAUNCH_ACTION = "launchAction"

    /** 検索語を入れて検索モードにする(使い方の AI から) */
    const val KEY_SEARCH_QUERY = "searchQuery"
}

/** ブックマーク一覧のタブのルート(開始画面は「新着」タブ。一覧はその上に積むタブ) */
internal const val BOOKMARKS_ROUTE = "bookmarks"

/**
 * ブックマーク一覧のタブを開き(積み重ねにあればそこまで戻り、無ければタブを切り替える)、一覧のエントリを返す。
 * 開始画面が「新着」になったので、一覧が積み重ねにあるとは限らない
 */
private fun NavController.openBookmarkListEntry(): NavBackStackEntry? {
    navigateToTopLevel(BOOKMARKS_ROUTE)
    return runCatching { getBackStackEntry(BOOKMARKS_ROUTE) }.getOrNull()
}

/** そのタグで絞り込んだ一覧へ戻る(タグ管理画面から) */
internal fun NavController.returnToBookmarkListWithTag(tagId: Long) {
    val entry = openBookmarkListEntry() ?: return
    entry.savedStateHandle[BookmarkListRequests.KEY_SELECT_TAG_ID] = tagId
}

/** 一覧を開き、追加シート・検索モードを開くよう伝える(ショートカット・ウィジェットから) */
internal fun NavController.openBookmarkListWith(action: ListLaunchAction) {
    val entry = openBookmarkListEntry() ?: return
    entry.savedStateHandle[BookmarkListRequests.KEY_LAUNCH_ACTION] = action.name
}

/** 一覧を開き、[query] で検索する(使い方の AI から) */
internal fun NavController.openBookmarkListWithSearch(query: String) {
    val entry = openBookmarkListEntry() ?: return
    entry.savedStateHandle[BookmarkListRequests.KEY_SEARCH_QUERY] = query
}

/**
 * [handle](一覧のエントリの SavedStateHandle)に届いた依頼を1回ずつ取り出して渡す。
 * 取り出したら消すので、画面に戻ったときや作り直したときに同じ依頼を繰り返さない。
 */
@Composable
internal fun BookmarkListRequestsEffect(
    handle: SavedStateHandle,
    onSelectTag: (Long) -> Unit,
    onLaunchAction: (ListLaunchAction) -> Unit,
    onSearch: (String) -> Unit
) {
    val currentOnSelectTag by rememberUpdatedState(onSelectTag)
    val currentOnLaunchAction by rememberUpdatedState(onLaunchAction)
    val currentOnSearch by rememberUpdatedState(onSearch)
    LaunchedEffect(handle) {
        launch {
            handle.getStateFlow<Long?>(BookmarkListRequests.KEY_SELECT_TAG_ID, null).filterNotNull().collect { tagId ->
                handle[BookmarkListRequests.KEY_SELECT_TAG_ID] = null
                currentOnSelectTag(tagId)
            }
        }
        launch {
            handle.getStateFlow<String?>(BookmarkListRequests.KEY_LAUNCH_ACTION, null).filterNotNull().collect { name ->
                handle[BookmarkListRequests.KEY_LAUNCH_ACTION] = null
                ListLaunchAction.entries.firstOrNull { it.name == name }?.let { currentOnLaunchAction(it) }
            }
        }
        launch {
            handle.getStateFlow<String?>(BookmarkListRequests.KEY_SEARCH_QUERY, null).filterNotNull().collect { query ->
                handle[BookmarkListRequests.KEY_SEARCH_QUERY] = null
                currentOnSearch(query)
            }
        }
    }
}

/**
 * 一覧の画面。エントリに届いた依頼を ViewModel に渡してから、[BookmarkListScreen] を表示する。
 * [selectedBookmarkId]・[onBookmarkRemoved] は 2 画面表示用([BookmarkListDetailDestination])。
 */
@Composable
internal fun BookmarkListDestination(
    entry: NavBackStackEntry,
    onOpenBookmark: (Long) -> Unit,
    onOpenTagManagement: () -> Unit,
    selectedBookmarkId: Long? = null,
    onBookmarkRemoved: (Long) -> Unit = {},
    onOpenDiscover: () -> Unit = {},
    onOpenDuplicates: () -> Unit = {},
    onOpenInsights: () -> Unit = {},
    onOpenReview: () -> Unit = {},
    onOpenCollections: () -> Unit = {},
    onOpenBrokenLinks: () -> Unit = {},
    onOpenPodcasts: () -> Unit = {},
    onMakePodcast: (List<Long>) -> Unit = {},
    viewModel: BookmarkViewModel = hiltViewModel(),
    readLaterViewModel: ReadLaterViewModel? = null,
    designIntroViewModel: DesignIntroViewModel? = null
) {
    BookmarkListRequestsEffect(
        handle = entry.savedStateHandle,
        onSelectTag = viewModel::showTag,
        onLaunchAction = viewModel::handleLaunchAction,
        onSearch = viewModel::onSearchQueryChange
    )
    BookmarkListScreen(
        onOpenBookmark = onOpenBookmark,
        onOpenTagManagement = onOpenTagManagement,
        onOpenDiscover = onOpenDiscover,
        onOpenDuplicates = onOpenDuplicates,
        onOpenInsights = onOpenInsights,
        onOpenReview = onOpenReview,
        onOpenCollections = onOpenCollections,
        onOpenBrokenLinks = onOpenBrokenLinks,
        onOpenPodcasts = onOpenPodcasts,
        onMakePodcast = onMakePodcast,
        selectedBookmarkId = selectedBookmarkId,
        onBookmarkRemoved = onBookmarkRemoved,
        viewModel = viewModel,
        readLaterViewModel = readLaterViewModel,
        designIntroViewModel = designIntroViewModel
    )
}
