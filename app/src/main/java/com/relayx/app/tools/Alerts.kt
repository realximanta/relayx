package com.relayx.app.tools

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.relayx.app.auth.AccountSessionPort
import kotlinx.coroutines.flow.MutableStateFlow
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.UUID

/** Marker is underneath the existing vault directory; deleting the account deletes its preference. */
internal object AlertConsent {
    val changes = MutableStateFlow(0L)
    private fun marker(context: Context, id: String): File {
        require(UUID.fromString(id).toString() == id)
        return File(File(File(context.noBackupFilesDir, "telegram-accounts"), id), "local-alerts.enabled")
    }
    fun enabled(context: Context, id: String): Boolean = marker(context, id).isFile
    fun set(context: Context, id: String, on: Boolean): Boolean = try {
        val flag = marker(context, id)
        if (on) check(flag.isFile || flag.createNewFile()) else check(!flag.exists() || flag.delete())
        changes.value++
        true
    } catch (_: java.io.IOException) { false } catch (_: IllegalStateException) { false }
}

private const val CHANNEL = "relayx.private.activity.v1"
private fun permitted(context: Context): Boolean = Build.VERSION.SDK_INT < 33 ||
    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

internal fun systemAllowsAlerts(context: Context): Boolean {
    val manager = context.getSystemService(NotificationManager::class.java)
    return permitted(context) && manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
}

@Composable
internal fun ActiveTelegramAlerts(port: AccountSessionPort) {
    val context = LocalContext.current.applicationContext
    val revision by AlertConsent.changes.collectAsState()
    DisposableEffect(port, revision) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val tag = "relayx-local-alert:" + port.accountId
        fun clear() {
            manager.activeNotifications.filter { it.tag == tag }.forEach { manager.cancel(tag, it.id) }
        }
        clear()
        val on = AlertConsent.enabled(context, port.accountId)
        val ledger = AlertLedger()
        val subscription = if (!on) null else {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Private activity", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Silent activity notices without chat or message previews"
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            })
            port.observe { event ->
                for (action in ledger.apply(event)) when (action) {
                    is AlertLedger.Action.Remove -> manager.cancel(tag, action.group)
                    is AlertLedger.Action.Show -> if (systemAllowsAlerts(context)) {
                        val builder = Notification.Builder(context, CHANNEL)
                            .setSmallIcon(android.R.drawable.stat_notify_chat)
                            .setContentTitle("RelayX")
                            .setContentText(if (action.count == 1) "New activity" else "${action.count} new notifications")
                            .setVisibility(Notification.VISIBILITY_SECRET)
                            .setOnlyAlertOnce(true).setAutoCancel(true)
                        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { intent ->
                            builder.setContentIntent(PendingIntent.getActivity(context, 0, intent,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                        }
                        // A user can revoke permission between our check and notification delivery.
                        try { manager.notify(tag, action.group, builder.build()) } catch (_: SecurityException) { }
                    }
                }
            }
        }
        port.send(TdApi.SetOption("notification_group_count_max", TdApi.OptionValueInteger(if (on) 16L else 0L))) {}
        onDispose { subscription?.close(); clear() }
    }
}
