package com.unchunks.echomark.ui.inbox

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RssFeed
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.unchunks.components.composeui.formatRelativeTime
import com.unchunks.echomark.domain.subscription.InboxItem
import com.unchunks.echomark.domain.subscription.SearchGroup
import com.unchunks.echomark.domain.subscription.SearchSource
import com.unchunks.echomark.domain.subscription.SubscriptionType
import com.unchunks.echomark.ui.common.extractDomain
import com.unchunks.echomark.ui.common.openUrl
import com.unchunks.echomark.ui.components.EmptyState
import com.unchunks.echomark.ui.design.DesignCard
import com.unchunks.echomark.ui.design.EchoMarkFilterChip
import com.unchunks.echomark.ui.design.EchoMarkOutlinedButton
import com.unchunks.echomark.ui.design.EchoMarkTonalButton
import com.unchunks.echomark.ui.design.EchoMarkTopAppBar
import com.unchunks.echomark.ui.navigation.LocalBottomBarOverlap
import com.unchunks.echomark.ui.navigation.bottomBarAwareContentInsets
import com.unchunks.echomark.ui.navigation.centeredMaxWidth
import com.unchunks.echomark.ui.navigation.withoutBottomBarOverlap

/**
 * 「新着」タブ(アプリを開いて最初の画面)。購読で届いた記事・動画・論文を並べ、残す(ブックマークにする)か捨てるかを決める。
 * 購読の追加・管理は右上のボタンから開く。
 */
@Composable
fun InboxScreen(onOpenSubscriptions: () -> Unit, viewModel: InboxViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val result = snackbarHostState.showSnackbar(
                message = message.text,
                actionLabel = if (message.undoIds.isEmpty()) null else "元に戻す",
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) viewModel.undo(message.undoIds)
        }
    }
    InboxContent(
        state = state,
        actions = InboxActions(
            onOpen = { openUrl(context, it.url) },
            onKeep = { viewModel.keep(it.id) },
            onDismiss = { viewModel.dismiss(it.id) },
            onDismissAllShown = viewModel::dismissAllShown,
            onSelect = viewModel::select,
            onCheckNow = viewModel::checkNow,
            onOpenSubscriptions = onOpenSubscriptions
        ),
        snackbarHost = { SnackbarHost(snackbarHostState) }
    )
}

/** 「新着」タブの操作。既定は何もしない(プレビュー・スクリーンショット用) */
class InboxActions(
    val onOpen: (InboxItem) -> Unit = {},
    val onKeep: (InboxItem) -> Unit = {},
    val onDismiss: (InboxItem) -> Unit = {},
    val onDismissAllShown: () -> Unit = {},
    val onSelect: (Long?) -> Unit = {},
    val onCheckNow: () -> Unit = {},
    val onOpenSubscriptions: () -> Unit = {}
)

/** 「新着」タブの中身(状態を受け取って描くだけなので、スクリーンショットテストで単体描画できる) */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxContent(
    state: InboxUiState,
    actions: InboxActions,
    modifier: Modifier = Modifier,
    snackbarHost: @Composable () -> Unit = {},
    nowMillis: Long = System.currentTimeMillis()
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = bottomBarAwareContentInsets(),
        snackbarHost = snackbarHost,
        topBar = {
            EchoMarkTopAppBar(
                title = { Text("新着", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                scrollBehavior = scrollBehavior,
                scenic = true,
                actions = {
                    if (state.checking) {
                        CircularProgressIndicator(modifier = Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                    } else if (state.hasSubscriptions) {
                        IconButton(onClick = actions.onCheckNow) { Icon(Icons.Outlined.Refresh, contentDescription = "いま確認する") }
                    }
                    if (state.items.isNotEmpty()) {
                        IconButton(onClick = actions.onDismissAllShown) {
                            Icon(Icons.Outlined.DoneAll, contentDescription = "表示中の新着をすべて捨てる")
                        }
                    }
                    IconButton(onClick = actions.onOpenSubscriptions) { Icon(Icons.Outlined.Tune, contentDescription = "購読の追加と管理") }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                // ガラスのボトムバーに覆われる分は、ここでは空けずに一覧の contentPadding で空ける(中身がバーの裏を通るように)
                .padding(innerPadding.withoutBottomBarOverlap())
                .consumeWindowInsets(innerPadding)
        ) {
            // 空の状態はバーに覆われない所に置く
            val emptyModifier = Modifier.padding(bottom = LocalBottomBarOverlap.current)
            when {
                !state.loaded -> Unit
                !state.hasSubscriptions -> EmptyState(
                    icon = Icons.Outlined.Inbox,
                    title = "まだ何も購読していません",
                    modifier = emptyModifier,
                    description = "ブログ・YouTube のチャンネル、論文・ニュース・技術記事のキーワード、GitHub のリリースを購読すると、" +
                        "新しいものがここに届きます。残したものはブックマークになり、AI が要約します。",
                    actionLabel = "購読を追加する",
                    onAction = actions.onOpenSubscriptions
                )
                state.items.isEmpty() -> EmptyState(
                    icon = Icons.Outlined.Inbox,
                    title = "新着はありません",
                    modifier = emptyModifier,
                    description = "購読の新着は、購読ごとに選んだ頻度(初めは毎晩)で確認します。右上の更新ボタンで、いますぐ確認することもできます。",
                    actionLabel = "いま確認する",
                    onAction = actions.onCheckNow,
                    actionEnabled = !state.checking
                )
                else -> InboxList(state, actions, nowMillis)
            }
        }
    }
}

@Composable
private fun InboxList(state: InboxUiState, actions: InboxActions, nowMillis: Long) {
    var showLow by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    // LazyColumn は見ているカードの位置を保つため、そのままだと、見ていたカードの上に入ったカードが画面の外に隠れる。
    // 一番上を見ているとき(届いた新着が見えるように)と、一度出したカードが戻ってきたとき(「元に戻す」)は、
    // 一覧の位置を「何番目か」で保つ。途中まで読んでいるときに届いたカードでは、読んでいる所をずらさない
    val everShown = remember { mutableSetOf<Long>() }
    val previous = remember { mutableSetOf<Long>() }
    SideEffect {
        val ids = state.items.map { it.id }
        // SideEffect はこの回の配置(measure)より前に走るので、ここで頼めば入った分がそのまま見える位置に入る
        if (!listState.canScrollBackward || ids.any { it in everShown && it !in previous }) {
            listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        }
        everShown += ids
        previous.clear()
        previous += ids
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().centeredMaxWidth(INBOX_MAX_WIDTH),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp + LocalBottomBarOverlap.current),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (state.chips.size > 1) {
            item(key = "chips") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        EchoMarkFilterChip(
                            selected = state.selectedSubscriptionId == null,
                            onClick = { actions.onSelect(null) },
                            label = { Text("すべて ${state.chips.sumOf { it.count }}") }
                        )
                    }
                    items(state.chips, key = { it.id }) { chip ->
                        EchoMarkFilterChip(
                            selected = state.selectedSubscriptionId == chip.id,
                            onClick = { actions.onSelect(chip.id) },
                            label = { Text("${chip.title} ${chip.count}", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
            }
        }
        // AI の関連度が低いものは、下の折りたたんだ欄に分ける(消さない)
        val (low, normal) = state.items.partition { it.lowRelevance }
        items(normal, key = { it.id }) { item ->
            InboxCard(item = item, nowMillis = nowMillis, actions = actions)
        }
        if (low.isNotEmpty()) {
            item(key = "low-header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClickLabel = if (showLow) "閉じる" else "開く") { showLow = !showLow }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "関連が低い ${low.size} 件",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f).semantics { heading() }
                    )
                    Icon(
                        if (showLow) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (showLow) {
                items(low, key = { it.id }) { item ->
                    InboxCard(item = item, nowMillis = nowMillis, actions = actions)
                }
            }
        }
    }
}

@Composable
private fun InboxCard(item: InboxItem, nowMillis: Long, actions: InboxActions) {
    DesignCard(modifier = Modifier.fillMaxWidth(), onClick = { actions.onOpen(item) }) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    sourceIcon(item),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = sourceLine(item, nowMillis),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = item.title ?: extractDomain(item.url),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            item.summary?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) {
                EchoMarkOutlinedButton(onClick = { actions.onDismiss(item) }) {
                    Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("捨てる")
                }
                EchoMarkTonalButton(onClick = { actions.onKeep(item) }) {
                    Icon(Icons.Outlined.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("残す")
                }
            }
        }
    }
}

/** カードの上の一行(届いた購読・サイト・日時) */
internal fun sourceLine(item: InboxItem, nowMillis: Long): String {
    val site = item.source?.label ?: extractDomain(item.url)
    val time = formatRelativeTime(item.publishedAt ?: item.fetchedAt, nowMillis)
    return "${item.subscriptionTitle} ・ $site ・ $time"
}

private fun sourceIcon(item: InboxItem): ImageVector {
    val source = item.source
    return when {
        item.subscriptionType == SubscriptionType.YOUTUBE -> Icons.Outlined.PlayCircle
        source == null -> Icons.Outlined.RssFeed
        source == SearchSource.GITHUB_RELEASES -> Icons.Outlined.NewReleases
        source.group == SearchGroup.PAPER -> Icons.Outlined.Science
        source.group == SearchGroup.NEWS -> Icons.Outlined.Newspaper
        else -> Icons.Outlined.Code
    }
}

/** 広い画面で読みやすい幅 */
private val INBOX_MAX_WIDTH = 720.dp
