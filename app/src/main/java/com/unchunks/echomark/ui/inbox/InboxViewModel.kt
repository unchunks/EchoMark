package com.unchunks.echomark.ui.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.unchunks.echomark.domain.repository.SubscriptionRepository
import com.unchunks.echomark.domain.subscription.InboxItem
import com.unchunks.echomark.ui.subscription.SubscriptionViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/** 受信箱で絞り込む購読(届いた新着のある購読だけを並べる) */
data class InboxSubscriptionChip(val id: Long, val title: String, val count: Int)

/**
 * 「新着」タブの状態。
 * @property loaded 一覧を読み込んだか(読み込む前に「新着はありません」を出さない)
 * @property hasSubscriptions 購読が1つでもあるか(無ければ購読の追加へ案内する)
 * @property selectedSubscriptionId 絞り込んでいる購読。null ならすべて
 */
data class InboxUiState(
    val loaded: Boolean = false,
    val items: List<InboxItem> = emptyList(),
    val hasSubscriptions: Boolean = false,
    val chips: List<InboxSubscriptionChip> = emptyList(),
    val selectedSubscriptionId: Long? = null,
    val checking: Boolean = false
)

/** 一度だけ出す知らせ(スナックバー)。[undoIds] があれば「元に戻す」を出す */
data class InboxMessage(val text: String, val undoIds: List<Long> = emptyList())

/** 「新着」タブ。購読で届いた新着を残す(ブックマークにする)・捨てる、いま確認する。 */
@HiltViewModel
class InboxViewModel @Inject constructor(
    private val repository: SubscriptionRepository
) : ViewModel() {

    private val selected = MutableStateFlow<Long?>(null)
    private val checking = MutableStateFlow(false)
    private val _messages = MutableSharedFlow<InboxMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<InboxMessage> = _messages

    val uiState: StateFlow<InboxUiState> =
        combine(repository.observeInbox(), repository.observeAll(), selected, checking) { items, subscriptions, selectedId, isChecking ->
            val chips = items.groupBy { it.subscriptionId }
                .map { (id, list) -> InboxSubscriptionChip(id, list.first().subscriptionTitle, list.size) }
                .sortedByDescending { it.count }
            // 絞り込んでいた購読の新着が無くなったら、すべてに戻す
            val selection = selectedId?.takeIf { id -> chips.any { it.id == id } }
            InboxUiState(
                loaded = true,
                items = if (selection == null) items else items.filter { it.subscriptionId == selection },
                hasSubscriptions = subscriptions.isNotEmpty(),
                chips = chips,
                selectedSubscriptionId = selection,
                checking = isChecking
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InboxUiState())

    fun select(subscriptionId: Long?) {
        selected.value = subscriptionId
    }

    /** 残す(ブックマークとして保存し、要約などのいつもの処理に回す) */
    fun keep(id: Long) = launchSafely("保存できませんでした。もう一度お試しください") {
        val added = repository.keep(listOf(id))
        _messages.tryEmit(InboxMessage(if (added > 0) "ブックマークに保存しました" else "すでに保存しているブックマークです"))
    }

    /** 捨てる(「元に戻す」で戻せる) */
    fun dismiss(id: Long) = launchSafely("捨てられませんでした") {
        repository.dismiss(listOf(id))
        _messages.tryEmit(InboxMessage("捨てました", undoIds = listOf(id)))
    }

    /** 表示中の新着をすべて捨てる(「元に戻す」で戻せる) */
    fun dismissAllShown() = launchSafely("捨てられませんでした") {
        val ids = uiState.value.items.map { it.id }
        if (ids.isEmpty()) return@launchSafely
        repository.dismiss(ids)
        _messages.tryEmit(InboxMessage("${ids.size} 件を捨てました", undoIds = ids))
    }

    fun undo(ids: List<Long>) = launchSafely("元に戻せませんでした") { repository.restore(ids) }

    /** 有効なすべての購読をいま確認する(夜間の確認とは別に、利用者が引っ張ったとき) */
    fun checkNow() {
        if (checking.value) return
        checking.value = true
        launchSafely("確認できませんでした。もう一度お試しください") {
            try {
                _messages.tryEmit(InboxMessage(SubscriptionViewModel.checkedMessage(repository.checkNow())))
            } finally {
                checking.value = false
            }
        }
    }

    private fun launchSafely(failure: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "新着の操作に失敗")
                _messages.tryEmit(InboxMessage(failure))
            }
        }
    }
}
