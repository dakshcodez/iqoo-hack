package com.gharparakh

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import com.gharparakh.ui.navigation.AppNavHost
import com.gharparakh.ui.theme.GharParakhTheme
import kotlinx.coroutines.flow.MutableStateFlow

/** A FragmentActivity because BiometricPrompt needs one; it is still a ComponentActivity for Compose. */
class MainActivity : FragmentActivity() {

    /** A report file opened or shared into the app, waiting to be shown in the Verifier. */
    private val incomingReport = MutableStateFlow<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) incomingReport.value = reportUri(intent)
        setContent {
            GharParakhTheme {
                AppNavHost(incomingReport)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        reportUri(intent)?.let { incomingReport.value = it }
    }

    private fun reportUri(intent: Intent?): Uri? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        else -> null
    }
}
