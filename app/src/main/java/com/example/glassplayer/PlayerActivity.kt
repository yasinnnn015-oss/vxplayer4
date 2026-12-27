package com.example.glassplayer

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** What the library hands to the player (kept in memory: a long list is too big for an Intent). */
object PlayerArgs {
    var queue: List<PlayItem> = emptyList()
    var startIndex = 0
    var watchTick by mutableIntStateOf(0)
}

/** The player has its own landscape screen, so the upright library never has to rotate. */
class PlayerActivity : ComponentActivity() {

    private var queue by mutableStateOf<List<PlayItem>>(emptyList())
    private var startIndex by mutableIntStateOf(0)
    private var inPip by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.attributes = window.attributes.apply {
            rotationAnimation = WindowManager.LayoutParams.ROTATION_ANIMATION_JUMPCUT
        }
        load(intent)
        // rebuilt after the process was closed: nothing left to play
        if (queue.isEmpty()) {
            finish()
            return
        }
        setContent {
            GlassTheme {
                key(queue, startIndex) {
                    PlayerScreen(
                        items = queue,
                        startIndex = startIndex,
                        inPip = inPip,
                        onBack = ::finish,
                        onEnterPip = ::enterPip,
                        startPaused = false,
                        onIndex = {}
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        load(intent)
    }

    private fun load(intent: Intent) {
        val uri = intent.data   // "Open with…" from other apps
        if (uri != null) {
            queue = listOf(PlayItem(uri, displayName(uri)))
            startIndex = 0
        } else {
            queue = PlayerArgs.queue
            startIndex = PlayerArgs.startIndex
        }
    }

    private fun displayName(uri: Uri): String {
        if (uri.scheme == "content") {
            runCatching {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0)?.let { return it }
                }
            }
        }
        return Uri.decode(uri.lastPathSegment ?: "Video").substringAfterLast('/')
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        enterPip()
    }

    private fun enterPip() {
        enterPictureInPictureMode(
            PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()
        )
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }
}
