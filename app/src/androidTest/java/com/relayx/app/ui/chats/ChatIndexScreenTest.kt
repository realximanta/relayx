package com.relayx.app.ui.chats

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.relayx.app.chats.data.ChatRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Synthetic state only. These cases exercise touch + edit semantics without Telegram credentials. */
class ChatIndexScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun searchReachesAllFoldersAndClearingRestoresSelectedTab() {
        val state = mutableStateOf(ChatIndexState(accountId = "account-A", tab = ChatTab.BOTS))
        compose.setContent {
            MaterialTheme {
                ChatIndexContent(
                    state.value, { state.value = state.value.copy(tab = it) },
                    { state.value = state.value.copy(query = it) }, {}, {}, {}, {}, {},
                )
            }
        }
        compose.onNodeWithText("Channels").performClick().assertIsSelected()
        compose.onNodeWithTag("chat:query").performTextInput("@sample")
        compose.onNodeWithText("Search results across folders, including groups.").assertExists()
        compose.onNodeWithText("Channels").assertDoesNotExist()
        compose.onNodeWithText("Clear").performClick()
        compose.onNodeWithText("Channels").assertIsSelected()
        compose.onNodeWithText("Bots").assertIsNotSelected()
    }

    @Test fun emptyFilteredPageStillHasAnAccessibleLoadMoreAction() {
        val state = mutableStateOf(ChatIndexState(accountId = "account-A", canLoadMore = true))
        var requests = 0
        compose.setContent {
            MaterialTheme {
                ChatIndexContent(
                    state.value, {}, {}, { state.value = state.value.copy(archived = it) },
                    { state.value = state.value.copy(unreadOnly = it) }, { requests++ }, {}, {},
                )
            }
        }
        compose.onNodeWithText("Archived").performClick()
        compose.onNodeWithText("Unread").performClick()
        compose.onNodeWithTag("chat:index").performScrollToNode(hasTestTag("chat:more"))
        compose.onNodeWithTag("chat:more").assertHasClickAction().performClick()
        compose.runOnIdle {
            assertEquals(true, state.value.archived && state.value.unreadOnly)
            assertEquals(1, requests)
        }
    }

    @Test fun offlineErrorCanRetryAndAccountRemovalHidesPrivateState() {
        val state = mutableStateOf(ChatIndexState(
            accountId = "account-A", offline = true, error = "Temporary connection problem",
        ))
        var retries = 0
        compose.setContent {
            MaterialTheme { ChatIndexContent(state.value, {}, {}, {}, {}, {}, { retries++ }, {}) }
        }
        compose.onNodeWithTag("chat:index").performScrollToNode(hasText("Try again"))
        compose.onNodeWithText("Try again").performClick()
        compose.runOnIdle {
            assertEquals(1, retries)
            state.value = state.value.copy(accountId = null)
        }
        compose.onNodeWithText("Choose a signed-in account to see its chats.").assertExists()
        compose.onNodeWithText("Temporary connection problem").assertDoesNotExist()
        compose.onNodeWithTag("chat:query").assertDoesNotExist()
    }

    @Test fun cachedRowShowsRealMetadataAndOpensTheCorrectConversation() {
        val row = ChatRow(
            id = -4200L, title = "Synthetic channel", username = "synthetic", preview = "Sample post",
            unread = 3, archivePinned = true, muted = true,
        )
        val state = ChatIndexState(
            accountId = "account-A", tab = ChatTab.CHANNELS, archived = true, rows = listOf(row), offline = true,
        )
        var selected: Long? = null
        compose.setContent {
            MaterialTheme { ChatIndexContent(state, {}, {}, {}, {}, {}, {}, { selected = it }) }
        }
        compose.onNodeWithTag("chat:index").performScrollToNode(hasText("Synthetic channel"))
        compose.onNodeWithText("@synthetic").assertExists()
        compose.onNodeWithText("Pinned · 3 unread messages · Muted").assertExists()
        compose.onNodeWithText("Synthetic channel").assertHasClickAction().performClick()
        compose.runOnIdle { assertEquals(row.id, selected) }
    }
}
