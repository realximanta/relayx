package com.relayx.app.ui.chats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.relayx.app.R
import com.relayx.app.chats.data.ChatRow
import kotlinx.coroutines.launch

/** UI only. The account-scoped controller owns TDLib state; never keep messages or search text in saved state. */
@Composable
internal fun ChatIndexScreen(
    controller: ChatIndexController,
    onOpenChat: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by controller.state.collectAsState()
    ChatIndexContent(
        state, controller::selectTab, controller::setQuery, controller::setArchived,
        controller::setUnreadOnly, controller::loadMore, controller::retry, onOpenChat, modifier,
    )
}

@Composable
internal fun ChatIndexContent(
    state: ChatIndexState,
    onTab: (ChatTab) -> Unit,
    onQuery: (String) -> Unit,
    onArchived: (Boolean) -> Unit,
    onUnreadOnly: (Boolean) -> Unit,
    onMore: () -> Unit,
    onRetry: () -> Unit,
    onOpenChat: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    // A fresh account must never inherit scroll/focus or semantics from the previous one.
    key(state.accountId) {
        val list = rememberLazyListState()
        val searchFocus = remember { FocusRequester() }
        val scope = rememberCoroutineScope()
        val keyboardFocus = LocalFocusManager.current
        val searching = state.query.isNotBlank()
        val keyboardShortcut = Modifier.onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.F && state.accountId != null) {
                scope.launch {
                    list.scrollToItem(0)
                    withFrameNanos { }
                    searchFocus.requestFocus()
                }
                true
            } else false
        }
        LazyColumn(
            state = list,
            modifier = modifier.fillMaxSize().then(keyboardShortcut).testTag("chat:index"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(key = "controls") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.chat_index_title), style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (state.accountId != null) {
                        OutlinedTextField(
                            value = state.query, onValueChange = onQuery, singleLine = true,
                            modifier = Modifier.fillMaxWidth().focusRequester(searchFocus).testTag("chat:query"),
                            label = { Text(stringResource(R.string.chat_index_search)) },
                            placeholder = { Text(stringResource(R.string.chat_index_query_hint)) },
                            trailingIcon = if (state.query.isNotEmpty()) { {
                                TextButton(onClick = { onQuery("") }) { Text(stringResource(R.string.chat_index_clear)) }
                            } } else null,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { keyboardFocus.clearFocus() }),
                        )
                        if (!searching) {
                            FolderTabs(state.tab, onTab)
                            if (state.tab == ChatTab.CONTACTS) {
                                Text(
                                    stringResource(R.string.chat_index_private_scope),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        } else {
                            Text(stringResource(R.string.chat_index_search_scope), style = MaterialTheme.typography.bodySmall)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!searching) {
                                FilterChip(
                                    selected = state.archived, onClick = { onArchived(!state.archived) },
                                    label = { Text(stringResource(R.string.chat_index_archived)) },
                                )
                            }
                            FilterChip(
                                selected = state.unreadOnly, onClick = { onUnreadOnly(!state.unreadOnly) },
                                label = { Text(stringResource(R.string.chat_index_unread)) },
                            )
                        }
                    }
                }
            }
            if (state.accountId == null) {
                item { StatusLine(stringResource(R.string.chat_index_account_needed)) }
            } else {
                if (state.offline) {
                    item(key = "offline") { StatusLine(stringResource(R.string.chat_index_offline)) }
                }
                if (state.error != null) {
                    item(key = "error") {
                        Column(Modifier.fillMaxWidth()) {
                            StatusLine(state.error.ifBlank { stringResource(R.string.chat_index_unavailable) })
                            OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.chat_index_retry)) }
                        }
                    }
                }
                if (state.rows.isEmpty() && !state.loading && !state.searching && state.error == null) {
                    item(key = "empty") {
                        val label = when {
                            state.offline -> R.string.chat_index_empty_offline
                            state.canLoadMore -> R.string.chat_index_empty_page
                            searching -> R.string.chat_index_empty_search
                            state.unreadOnly -> R.string.chat_index_empty_unread
                            state.archived -> R.string.chat_index_empty_archive
                            state.tab == ChatTab.BOTS -> R.string.chat_index_empty_bot
                            state.tab == ChatTab.CHANNELS -> R.string.chat_index_empty_channel
                            else -> R.string.chat_index_empty_private
                        }
                        StatusLine(stringResource(label))
                    }
                }
                items(state.rows, key = { it.id }, contentType = { "chat" }) { row ->
                    val pinned = if (searching) row.mainPinned || row.archivePinned
                        else if (state.archived) row.archivePinned else row.mainPinned
                    ConversationRow(row, pinned, onClick = { onOpenChat(row.id) })
                }
                if (state.loading || state.searching) {
                    item(key = "loading") {
                        Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            StatusLine(stringResource(R.string.chat_index_wait))
                        }
                    }
                } else if (state.canLoadMore && state.error == null) {
                    // Explicit paging is also reachable with a keyboard or screen reader, even in
                    // sparse filtered folders where the first native page contains no visible rows.
                    item(key = "next") {
                        OutlinedButton(
                            onClick = onMore,
                            modifier = Modifier.fillMaxWidth().testTag("chat:more"),
                        ) { Text(stringResource(R.string.chat_index_next)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderTabs(tab: ChatTab, onTab: (ChatTab) -> Unit) {
    Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        listOf(
            ChatTab.BOTS to R.string.chat_index_tab_bots,
            ChatTab.CHANNELS to R.string.chat_index_tab_channels,
            ChatTab.CONTACTS to R.string.chat_index_tab_contacts,
        ).forEach { (value, label) ->
            Tab(selected = tab == value, onClick = { onTab(value) }, modifier = Modifier.weight(1f)) {
                Column(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
                    if (tab == value) {
                        Spacer(Modifier.height(2.dp))
                        HorizontalDivider(Modifier.width(28.dp), thickness = 2.dp, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationRow(row: ChatRow, pinned: Boolean, onClick: () -> Unit) {
    val title = row.title.ifBlank { stringResource(R.string.chat_index_row_untitled) }
    val onClickLabel = stringResource(R.string.chat_index_row_open)
    val flags = listOfNotNull(
        if (pinned) stringResource(R.string.chat_index_pinned) else null,
        if (row.unread > 0) pluralStringResource(R.plurals.chat_index_unread_count, row.unread, row.unread)
        else if (row.markedUnread) stringResource(R.string.chat_index_unread) else null,
        if (row.muted) stringResource(R.string.chat_index_muted) else null,
    )
    Column(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        row.username?.removePrefix("@")?.takeIf { it.isNotBlank() }?.let {
            Text(stringResource(R.string.chat_index_chat_handle, it), style = MaterialTheme.typography.bodySmall)
        }
        if (row.preview.isNotBlank()) {
            Text(
                row.preview, style = MaterialTheme.typography.bodyMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        if (flags.isNotEmpty()) {
            Text(flags.joinToString(" · "), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
        }
    }
    HorizontalDivider()
}

@Composable
private fun StatusLine(message: String) {
    Text(
        message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}
