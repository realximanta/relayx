package com.relayx.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.relayx.app.auth.AccountSessionPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi

@Composable
internal fun SponsoredCard(port: AccountSessionPort, chatId: Long, ad: TdApi.SponsoredMessage, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var note by remember(ad.messageId) { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf(false) }
    var reportOptions by remember { mutableStateOf<TdApi.ReportSponsoredResultOptionRequired?>(null) }
    fun report(option: ByteArray) {
        if (pending) return
        pending = true
        scope.launch {
            try {
                when (val response = port.answer(TdApi.ReportChatSponsoredMessage(chatId, ad.messageId, option))) {
                    is TdApi.ReportSponsoredResultOptionRequired -> reportOptions = response
                    is TdApi.ReportSponsoredResultOk -> { reportOptions = null; note = "Reported to Telegram." }
                    is TdApi.ReportSponsoredResultAdsHidden -> { reportOptions = null; onChanged() }
                    is TdApi.ReportSponsoredResultPremiumRequired -> { reportOptions = null; note = "Telegram requires Premium for that action." }
                    else -> { reportOptions = null; note = "Telegram could not complete the report." }
                }
            } finally { pending = false }
        }
    }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (ad.isRecommended) "Recommended" else "Sponsored", style = MaterialTheme.typography.labelMedium)
            Text(ad.title, style = MaterialTheme.typography.titleMedium)
            Text((ad.content as TdApi.MessageText).text.text)
            if (ad.sponsor.info.isNotBlank()) Text(ad.sponsor.info, style = MaterialTheme.typography.bodySmall)
            if (ad.additionalInfo.isNotBlank()) Text(ad.additionalInfo, style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = !pending, onClick = {
                val uri = ad.sponsor.url.takeIf(::isAllowedSponsorLink)?.let(Uri::parse)
                if (uri != null) {
                    pending = true
                    scope.launch {
                        try {
                            // Only report a click if Android actually accepted the user's navigation.
                            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
                            if (port.answer(TdApi.ClickChatSponsoredMessage(chatId, ad.messageId, false, false)) !is TdApi.Ok)
                                note = "Telegram could not record the link opening."
                        } catch (e: CancellationException) { throw e }
                          catch (_: Exception) { note = "No app could open this link." }
                        finally { pending = false }
                    }
                }
            }) { Text(ad.buttonText.ifBlank { "Open sponsor" }) }
            if (ad.canBeReported) TextButton(enabled = !pending, onClick = { report(byteArrayOf()) }) { Text("Report sponsored message") }
            note?.let { Text(it) }
        }
    }
    reportOptions?.let { current ->
        AlertDialog(onDismissRequest = { if (!pending) reportOptions = null }, title = { Text(current.title) },
            text = { Column { current.options.forEach { option ->
                TextButton(enabled = !pending, onClick = { report(option.id) }) { Text(option.text) }
            } } }, confirmButton = { TextButton(onClick = { reportOptions = null }) { Text("Close") } })
    }
}
