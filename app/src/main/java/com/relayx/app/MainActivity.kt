package com.relayx.app

import android.os.Bundle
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
        setContent { RelayTheme { RelayApp(TdLibTransport) } }
    }
}
