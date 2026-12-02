package com.socialdl.src

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.socialdl.src.core.ui.theme.SocialDLTheme
import com.socialdl.src.feature.home.quickload.QuickLoadOverlay
import dagger.hilt.android.AndroidEntryPoint

/**
 * Translucent share target ("Quick Load") that renders the format/batch sheet
 * directly over the calling app without opening [MainActivity].
 */
@AndroidEntryPoint
class QuickLoadActivity : ComponentActivity() {

    private var activeRequest by mutableStateOf<Pair<Long, String?>>(0L to null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disableTransition(isOpen = true)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        activeRequest = if (savedInstanceState == null) {
            System.nanoTime() to ShareIntentParser.extractSharedUrl(intent, this)
        } else {
            savedInstanceState.getLong(KEY_REQUEST_ID, 0L) to savedInstanceState.getString(KEY_SHARED_URL)
        }

        setContent {
            SocialDLTheme {
                QuickLoadOverlay(
                    requestId = activeRequest.first,
                    sharedUrl = activeRequest.second,
                    onClose = ::finishSilently,
                    onOpenInFullApp = ::openInFullApp,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        activeRequest = System.nanoTime() to ShareIntentParser.extractSharedUrl(intent, this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(KEY_REQUEST_ID, activeRequest.first)
        outState.putString(KEY_SHARED_URL, activeRequest.second)
    }

    private fun openInFullApp(url: String) {
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, url)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        )
        finishSilently()
    }

    private fun finishSilently() {
        finish()
        disableTransition(isOpen = false)
    }

    private fun disableTransition(isOpen: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(if (isOpen) OVERRIDE_TRANSITION_OPEN else OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private companion object {
        const val KEY_REQUEST_ID = "quick_load_request_id"
        const val KEY_SHARED_URL = "quick_load_shared_url"
    }
}
