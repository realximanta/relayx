package com.relayx.app.transport

import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi

/** Credential-free, synchronous TDLib diagnostics. Never opens a client database. */
internal fun interface TelegramTransport {
    fun libraryInfo(): LibraryInfo
}

internal data class LibraryInfo(val version: String, val revision: String) {
    init {
        require(version.isNotBlank())
        require(revision.matches(Regex("[0-9a-f]{40}")))
    }
}

internal object TdLibTransport : TelegramTransport {
    override fun libraryInfo() = LibraryInfo(stringOption("version"), stringOption("commit_hash"))

    private fun stringOption(name: String): String {
        val result = Client.execute(TdApi.GetOption(name))
        check(result is TdApi.OptionValueString) { "Unexpected TDLib option type" }
        return result.value
    }
}
