package com.relayx.app.tools

import org.drinkless.tdlib.TdApi

/** Only notification IDs and counts enter the reducer. Never cache message or sender data. */
internal class AlertLedger {
    sealed interface Action {
        data class Show(val group: Int, val count: Int) : Action
        data class Remove(val group: Int) : Action
    }
    private val latest = mutableMapOf<Int, Int>()
    private val visible = mutableSetOf<Int>()

    fun apply(event: TdApi.Object): List<Action> = when (event) {
        is TdApi.UpdateActiveNotifications -> {
            val old = visible.toList()
            latest.clear()
            visible.clear()
            for (g in event.groups.orEmpty()) {
                latest[g.id] = g.notifications.orEmpty().maxOfOrNull { it.id } ?: 0
            }
            old.map { Action.Remove(it) } // Do not re-alert for historical notifications.
        }
        is TdApi.UpdateNotificationGroup -> {
            val id = event.notificationGroupId
            val added = event.addedNotifications.orEmpty()
            val previous = latest[id] ?: 0
            if (added.isNotEmpty()) latest[id] = maxOf(previous, added.maxOf { it.id })
            if (event.totalCount <= 0 || event.type !is TdApi.NotificationGroupTypeMessages &&
                event.type !is TdApi.NotificationGroupTypeMentions) {
                latest.remove(id)
                if (visible.remove(id)) listOf(Action.Remove(id)) else emptyList()
            } else if (event.notificationSoundId != 0L && added.any { it.id > previous && !it.isSilent }) {
                visible.add(id)
                listOf(Action.Show(id, event.totalCount))
            } else if (id in visible && event.removedNotificationIds.orEmptyInts().isNotEmpty()) {
                listOf(Action.Show(id, event.totalCount))
            } else emptyList()
        }
        else -> emptyList()
    }

    private fun IntArray?.orEmptyInts() = this ?: intArrayOf()
}
