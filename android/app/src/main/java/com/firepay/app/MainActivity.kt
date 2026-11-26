package com.firepay.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.firepay.app.ui.FirePayRoot
import com.firepay.app.ui.FirePayTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** A voucher code handed over by a firepay://voucher?c=... link, waiting for the Collect tab. */
    private val incomingCode = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) readVoucherLink(intent)
        setContent {
            FirePayTheme {
                FirePayRoot(incomingCode) { incomingCode.value = null }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readVoucherLink(intent)
    }

    private fun readVoucherLink(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "firepay" && data.host == "voucher") incomingCode.value = data.getQueryParameter("c")
    }
}
