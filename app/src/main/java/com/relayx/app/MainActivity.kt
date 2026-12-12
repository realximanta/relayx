package com.relayx.app

import android.os.Bundle
import android.view.WindowManager
import com.relayx.app.auth.TelegramAccounts
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.relayx.app.transport.TdLibTransport
import com.relayx.app.ui.RelayApp
import com.relayx.app.ui.RelayTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (BuildConfig.TELEGRAM_API_ID > 0 && BuildConfig.TELEGRAM_API_HASH.isNotBlank()) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        val accounts = TelegramAccounts.get(this)
        setContent { RelayTheme { RelayApp(TdLibTransport, accounts) } }
    }
}
