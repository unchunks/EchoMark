package com.unchunks.echomark.ui.subscription

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.unchunks.echomark.ui.design.designSegmentColors
import com.unchunks.echomark.ui.design.designSegmentShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.RssFeed
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.unchunks.echomark.domain.subscription.CheckInterval
import com.unchunks.echomark.domain.subscription.FeedFilter
import com.unchunks.echomark.domain.subscription.MAX_NEW_ITEMS_PER_FEED
import com.unchunks.echomark.domain.subscription.QueryKind
import com.unchunks.echomark.domain.subscription.RelevanceLevel
import com.unchunks.echomark.domain.subscription.SearchGroup
import com.unchunks.echomark.domain.subscription.SearchSource
import com.unchunks.echomark.domain.subscription.Subscription
import com.unchunks.echomark.domain.subscription.SubscriptionType
import com.unchunks.echomark.ui.common.extractDomain
import com.unchunks.components.composeui.formatRelativeTime
import com.unchunks.echomark.ui.design.EchoMarkButton
import com.unchunks.echomark.ui.design.EchoMarkFilterChip
import com.unchunks.echomark.ui.design.EchoMarkOutlinedButton
import com.unchunks.echomark.ui.design.EchoMarkSwitch
import com.unchunks.echomark.ui.design.EchoMarkTopAppBar

/** 購読の追加と管理の画面。「新着」タブの右上と、設定の「購読」から開く。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionsScreen(onBack: () -> Unit, viewModel: SubscriptionViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    Scaffold(
        topBar = {
            EchoMarkTopAppBar(
                title = { Text("購読の追加と管理") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "戻る")
                    }
                }
            )
        }
    ) { innerPadding ->
        SubscriptionsContent(
            // 入力欄にキーボードが重ならないよう、スクロールする範囲をキーボードの上までにする(入力中の欄はその中へ寄せられる)
            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding).imePadding(),
            state = state,
            onAdd = viewModel::add,
            onAddSearch = viewModel::addSearch,
            onCheckNow = viewModel::checkNow,
            onSetEnabled = viewModel::setEnabled,
            onRemove = viewModel::remove,
            onSetFilter = viewModel::setFilter,
            onSetRelevanceLevel = viewModel::setRelevanceLevel,
            onSetSchedule = { id, interval, notify ->
                viewModel.setSchedule(id, interval, notify)
                // 通知をオンにしたとき、許可が無ければ求める(断られても設定は残し、許可されてから届く)
                if (notify && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            onDismissMessage = viewModel::dismissMessage
        )
    }
}

/** 購読の管理の中身(状態を受け取って描くだけなので、スクリーンショットテストで単体描画できる) */
@Composable
fun SubscriptionsContent(
    state: SubscriptionsUiState,
    onAdd: (input: String, onAdded: () -> Unit) -> Unit,
    onCheckNow: () -> Unit,
    onSetEnabled: (id: Long, enabled: Boolean) -> Unit,
    onRemove: (id: Long) -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier,
    onAddSearch: (source: SearchSource, kind: QueryKind, query: String, onAdded: () -> Unit) -> Unit = { _, _, _, _ -> },
    nowMillis: Long = System.currentTimeMillis(),
    initialMode: SubscribeMode = SubscribeMode.Site,
    initialSource: SearchSource = SearchSource.ARXIV,
    onSetFilter: (id: Long, include: String, exclude: String) -> Unit = { _, _, _ -> },
    onSetRelevanceLevel: (id: Long, level: RelevanceLevel) -> Unit = { _, _ -> },
    onSetSchedule: (id: Long, interval: CheckInterval, notify: Boolean) -> Unit = { _, _, _ -> }
) {
    var filterTarget by rememberSaveable { mutableStateOf<Long?>(null) }
    var relevanceTarget by rememberSaveable { mutableStateOf<Long?>(null) }
    var scheduleTarget by rememberSaveable { mutableStateOf<Long?>(null) }
    var mode by rememberSaveable { mutableStateOf(initialMode) }
    var input by rememberSaveable { mutableStateOf("") }
    var searchSource by rememberSaveable { mutableStateOf(initialSource) }
    var queryKind by rememberSaveable { mutableStateOf(initialSource.kinds.first()) }
    var query by rememberSaveable { mutableStateOf("") }
    var removeTarget by rememberSaveable { mutableStateOf<Long?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "ブログや YouTube のチャンネルの新着、キーワード・タグに当てはまる新しい論文・ニュース・技術記事、" +
                "GitHub のリリースが「新着」タブに届きます。残したものはブックマークになり、ページを取得して要約します。" +
                "新着は毎晩(設定の夜間の時刻に)確認し、「充電中だけ」「Wi-Fi など従量課金でない接続のときだけ」の設定を守ります。" +
                "購読の「⋮」の「確認の頻度と通知」で、6時間ごと・1時間ごとの確認と、新着の通知を選べます。" +
                "1回に届くのは1つの購読から最大 $MAX_NEW_ITEMS_PER_FEED 件までで、超えた分は次の確認で届きます。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SubscribeMode.entries.forEachIndexed { index, item ->
                SegmentedButton(
                    selected = mode == item,
                    onClick = { mode = item },
                    shape = designSegmentShape(index, SubscribeMode.entries.size),
                    colors = designSegmentColors(),
                    enabled = !state.isBusy
                ) { Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }

        when (mode) {
            SubscribeMode.Site -> OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("サイト・フィード・YouTube のチャンネルの URL") },
                placeholder = { Text("https://") },
                supportingText = { Text("サイトの URL を入れると、フィードを自動で探します") },
                singleLine = true,
                enabled = !state.isBusy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done)
            )
            SubscribeMode.Search -> SearchInput(
                source = searchSource,
                onSourceChange = {
                    searchSource = it
                    if (queryKind !in it.kinds) queryKind = it.kinds.first()
                },
                kind = queryKind,
                onKindChange = { queryKind = it },
                query = query,
                onQueryChange = { query = it },
                enabled = !state.isBusy
            )
        }
        val canAdd = when (mode) {
            SubscribeMode.Site -> input.isNotBlank()
            SubscribeMode.Search -> query.isNotBlank()
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            EchoMarkButton(
                onClick = {
                    when (mode) {
                        SubscribeMode.Site -> onAdd(input) { input = "" }
                        SubscribeMode.Search -> onAddSearch(searchSource, queryKind, query) { query = "" }
                    }
                },
                enabled = canAdd && !state.isBusy
            ) { Text("購読する") }
            EchoMarkOutlinedButton(onClick = onCheckNow, enabled = state.subscriptions.any { it.enabled } && !state.isBusy) {
                Text("いま確認する")
            }
            if (state.isBusy) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            }
        }
        if (state.isBusy) {
            Text(
                when {
                    state.operation != SubscriptionOperation.Adding -> "新着を確認しています…"
                    mode == SubscribeMode.Search -> "購読を追加しています…"
                    else -> "フィードを探しています…"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        state.message?.let { message ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismissMessage) { Text("閉じる") }
            }
        }

        HorizontalDivider()
        if (state.subscriptions.isEmpty()) {
            Text(
                "まだ購読していません。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            state.subscriptions.forEach { subscription ->
                SubscriptionRow(
                    subscription = subscription,
                    nowMillis = nowMillis,
                    onSetEnabled = { onSetEnabled(subscription.id, it) },
                    onEditFilter = { filterTarget = subscription.id },
                    onEditRelevance = { relevanceTarget = subscription.id },
                    onEditSchedule = { scheduleTarget = subscription.id },
                    onRemove = { removeTarget = subscription.id }
                )
            }
        }
    }

    filterTarget?.let { id ->
        state.subscriptions.firstOrNull { it.id == id }?.let { target ->
            FilterDialog(
                subscription = target,
                onSave = { include, exclude ->
                    filterTarget = null
                    onSetFilter(id, include, exclude)
                },
                onDismiss = { filterTarget = null }
            )
        }
    }

    relevanceTarget?.let { id ->
        state.subscriptions.firstOrNull { it.id == id }?.let { target ->
            RelevanceDialog(
                subscription = target,
                onSelect = { level ->
                    relevanceTarget = null
                    onSetRelevanceLevel(id, level)
                },
                onDismiss = { relevanceTarget = null }
            )
        }
    }

    scheduleTarget?.let { id ->
        state.subscriptions.firstOrNull { it.id == id }?.let { target ->
            ScheduleDialog(
                subscription = target,
                onSave = { interval, notify ->
                    scheduleTarget = null
                    onSetSchedule(id, interval, notify)
                },
                onDismiss = { scheduleTarget = null }
            )
        }
    }

    removeTarget?.let { id ->
        val target = state.subscriptions.firstOrNull { it.id == id }
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("購読をやめますか?") },
            text = { Text("「${target?.title.orEmpty()}」の新着を保存しなくなります。これまでに保存したブックマークは残ります。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        removeTarget = null
                        onRemove(id)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text("やめる") }
            },
            dismissButton = { TextButton(onClick = { removeTarget = null }) { Text("キャンセル") } }
        )
    }
}

@Composable
private fun SubscriptionRow(
    subscription: Subscription,
    nowMillis: Long,
    onSetEnabled: (Boolean) -> Unit,
    onEditFilter: () -> Unit,
    onEditRelevance: () -> Unit,
    onEditSchedule: () -> Unit,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val source = subscription.searchSource
        Icon(
            when {
                subscription.type == SubscriptionType.YOUTUBE -> Icons.Outlined.PlayCircle
                source == null -> Icons.Outlined.RssFeed
                source == SearchSource.GITHUB_RELEASES -> Icons.Outlined.NewReleases
                source.group == SearchGroup.PAPER -> Icons.Outlined.Science
                source.group == SearchGroup.NEWS -> Icons.Outlined.Newspaper
                else -> Icons.Outlined.Code
            },
            contentDescription = source?.label ?: subscription.type.label,
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(subscription.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = source?.let { searchSubtitle(it, subscription.queryKind ?: it.kinds.first()) }
                    ?: extractDomain(subscription.siteUrl ?: subscription.feedUrl),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            listOfNotNull(
                filterLabel(subscription.filter),
                subscription.relevanceLevel.takeIf { it != RelevanceLevel.OFF }?.let { "AI の関連度: ${it.label}" },
                scheduleLabel(subscription)
            ).forEach { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = statusLabel(subscription, nowMillis),
                style = MaterialTheme.typography.labelSmall,
                color = if (subscription.lastError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        EchoMarkSwitch(
            checked = subscription.enabled,
            onCheckedChange = onSetEnabled,
            modifier = Modifier.semantics { contentDescription = "「${subscription.title}」を確認する" }
        )
        Box {
            var menuOpen by remember { mutableStateOf(false) }
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Outlined.MoreVert, contentDescription = "「${subscription.title}」のその他の操作")
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("絞り込み") },
                    leadingIcon = { Icon(Icons.Outlined.FilterList, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        onEditFilter()
                    }
                )
                DropdownMenuItem(
                    text = { Text("AI の関連度") },
                    leadingIcon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        onEditRelevance()
                    }
                )
                DropdownMenuItem(
                    text = { Text("確認の頻度と通知") },
                    leadingIcon = { Icon(Icons.Outlined.Schedule, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        onEditSchedule()
                    }
                )
                DropdownMenuItem(
                    text = { Text("購読をやめる") },
                    leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        onRemove()
                    }
                )
            }
        }
    }
}

/** 絞り込みの一行(「含む: AI・LLM / 除く: 広告」)。絞り込んでいなければ null */
internal fun filterLabel(filter: FeedFilter): String? {
    if (filter.isEmpty) return null
    val parts = buildList {
        if (filter.include.isNotEmpty()) add("含む: " + filter.include.joinToString("・"))
        if (filter.exclude.isNotEmpty()) add("除く: " + filter.exclude.joinToString("・"))
    }
    return parts.joinToString(" / ")
}

/**
 * AI の関連度で絞る強さを選ぶダイアログ。選んだらすぐ閉じる。
 * 関連度が低い新着は消さずに「新着」タブの「関連が低い」の欄に分けるので、強くしても見落とさない
 */
@Composable
private fun RelevanceDialog(subscription: Subscription, onSelect: (RelevanceLevel) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("「${subscription.title}」の AI の関連度") },
        text = {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "届いた記事を AI(埋め込みのモデル)が購読のテーマや、これまでに残した・捨てた記事と比べ、" +
                        "関連が低いものを「新着」タブの「関連が低い」の欄に分けます(消しません)。" +
                        "テーマはキーワードと絞り込みの「含む語」です。ブログなどのフィードは、残した記事が増えるほど判定できるようになります。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                RelevanceLevel.entries.forEach { level ->
                    val selected = subscription.relevanceLevel == level
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(level) })
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(level.label, style = MaterialTheme.typography.bodyLarge)
                            Text(level.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("閉じる") } }
    )
}

/** 確認の頻度と通知の一行(「6時間ごと・通知あり」)。毎晩・通知なし(既定)なら null */
internal fun scheduleLabel(subscription: Subscription): String? {
    val parts = buildList {
        if (subscription.checkInterval != CheckInterval.NIGHTLY) add("確認: ${subscription.checkInterval.label}")
        if (subscription.notify) add("通知あり")
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString("・")
}

/** 確認の頻度と、新着を通知するかを選ぶダイアログ */
@Composable
internal fun ScheduleDialog(subscription: Subscription, onSave: (CheckInterval, Boolean) -> Unit, onDismiss: () -> Unit) {
    var interval by rememberSaveable { mutableStateOf(subscription.checkInterval) }
    var notify by rememberSaveable { mutableStateOf(subscription.notify) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("「${subscription.title}」の確認の頻度と通知") },
        text = {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "毎晩より頻繁にすると、1時間ごとに期限が来た購読だけを確認します(「Wi-Fi など従量課金でない接続のときだけ」の設定は守り、" +
                        "「充電中だけ」は見ません)。頻繁にすると、通信と電池を少し多く使います。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                CheckInterval.entries.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = interval == item, role = Role.RadioButton, onClick = { interval = item })
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = interval == item, onClick = null)
                        Text(item.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(value = notify, role = Role.Switch, onValueChange = { notify = it })
                        .padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("新着を通知する", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "AI の関連度が低いものは数えません",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    EchoMarkSwitch(checked = notify, onCheckedChange = null)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(interval, notify) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } }
    )
}

/** 新着の絞り込みを変えるダイアログ */
@Composable
private fun FilterDialog(subscription: Subscription, onSave: (include: String, exclude: String) -> Unit, onDismiss: () -> Unit) {
    var include by rememberSaveable { mutableStateOf(FeedFilter.format(subscription.filter.include)) }
    var exclude by rememberSaveable { mutableStateOf(FeedFilter.format(subscription.filter.exclude)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("「${subscription.title}」の絞り込み") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "タイトルで新着を絞り込みます。空白・読点で区切って複数入れられ、\"…\" で囲むと語句のまま探します。" +
                        "全角・半角・大文字・小文字の違いは見ません。絞り込みで外れたものは、あとで条件を変えても保存しません。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = include,
                    onValueChange = { include = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("含む語") },
                    placeholder = { Text("例: AI LLM") },
                    supportingText = { Text("どれかを含むものだけ保存します。空ならすべて") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = exclude,
                    onValueChange = { exclude = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("除く語") },
                    placeholder = { Text("例: PR 広告") },
                    supportingText = { Text("どれかを含むものは保存しません") },
                    singleLine = true
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(include, exclude) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } }
    )
}

/** 購読を追加する入力の種類 */
enum class SubscribeMode(val label: String) {
    /** サイト・フィード・YouTube のチャンネルの URL */
    Site("サイト・YouTube"),

    /** サイトのキーワード・タグなどの検索(論文・ニュース・技術記事・GitHub のリリース) */
    Search("キーワード・タグ")
}

/** 検索の購読の一覧での説明の一行(「arXiv の新着論文(著者)」など) */
internal fun searchSubtitle(source: SearchSource, kind: QueryKind): String {
    if (source == SearchSource.GITHUB_RELEASES) return "GitHub の新しいリリース"
    val noun = if (source.group == SearchGroup.PAPER) "論文" else "記事"
    val by = if (kind == QueryKind.KEYWORDS) "" else "(${kind.label})"
    return "${source.label} の新着$noun$by"
}

/** 検索の購読の入力(サイト・探し方・キーワードなど) */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchInput(
    source: SearchSource,
    onSourceChange: (SearchSource) -> Unit,
    kind: QueryKind,
    onKindChange: (QueryKind) -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    enabled: Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SearchSource.grouped.forEach { (group, sources) ->
            Text(group.label, style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                sources.forEach { item ->
                    EchoMarkFilterChip(
                        selected = source == item,
                        onClick = { onSourceChange(item) },
                        label = { Text(item.label) },
                        enabled = enabled
                    )
                }
            }
        }
        Text(
            source.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (source.kinds.size > 1) {
            Text("探し方", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                source.kinds.forEach { item ->
                    EchoMarkFilterChip(
                        selected = kind == item,
                        onClick = { onKindChange(item) },
                        label = { Text(item.label) },
                        enabled = enabled
                    )
                }
            }
        }
        val hint = queryHint(source, kind)
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(hint.label) },
            placeholder = { Text(hint.example) },
            supportingText = { Text(hint.help) },
            singleLine = true,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (kind == QueryKind.REPOSITORY) KeyboardType.Uri else KeyboardType.Text,
                imeAction = ImeAction.Done
            )
        )
    }
}

/** 入力欄の名前・例・説明 */
internal data class QueryHint(val label: String, val example: String, val help: String)

internal fun queryHint(source: SearchSource, kind: QueryKind): QueryHint = when (kind) {
    QueryKind.KEYWORDS -> QueryHint(
        label = "キーワード",
        example = when (source.group) {
            SearchGroup.PAPER -> "例: \"large language model\" agent"
            SearchGroup.NEWS -> "例: 生成AI 規制"
            SearchGroup.TECH -> "例: rust async"
        },
        help = "空白で区切った語をすべて含むものを探します。\"…\" で囲むと語句のまま探します" +
            if (source.group == SearchGroup.PAPER || source == SearchSource.HACKER_NEWS) "。英語の語のほうが多く見つかります" else ""
    )
    QueryKind.AUTHOR -> QueryHint("著者の名前", "例: Yann LeCun", "名前の語をすべて含む著者の新しい論文を探します")
    QueryKind.CATEGORY -> QueryHint(
        "arXiv の分野",
        "例: cs.AI",
        "分野の記号(cs.AI・cs.CL・stat.ML・quant-ph など)。その分野に新しく投稿された論文を保存します(1回に最大 $MAX_NEW_ITEMS_PER_FEED 件)"
    )
    QueryKind.TAG -> QueryHint(
        if (source == SearchSource.ZENN) "トピック" else "タグ",
        "例: kotlin",
        "タグを1つ入れます。そのタグの付いた新しい記事を保存します"
    )
    QueryKind.REPOSITORY -> QueryHint("リポジトリ", "例: JetBrains/kotlin", "owner/repo か、リポジトリの URL を入れます")
}

/** 購読の状態の一行(失敗していればその理由、まだ確認していなければその旨、そうでなければ最後に確認した時間) */
internal fun statusLabel(subscription: Subscription, nowMillis: Long): String = when {
    !subscription.enabled -> "オフ(確認しません)"
    subscription.lastError != null -> "確認できません: ${subscription.lastError}"
    subscription.lastCheckedAt == null -> "まだ確認していません(次の夜間に確認します)"
    else -> "最後の確認: ${formatRelativeTime(subscription.lastCheckedAt, nowMillis)}"
}
