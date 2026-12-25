package com.example.glassplayer

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {

    private var queue by mutableStateOf<List<PlayItem>?>(null)
    private var startIndex by mutableIntStateOf(0)
    private var inPip by mutableStateOf(false)
    // the player was rebuilt from what was saved: it waits paused instead of starting by itself
    private var restored by mutableStateOf(false)

    /** Remembers the open player, so closing the app in the background does not lose the screen. */
    private fun saveOpenPlayer(items: List<PlayItem>, index: Int) {
        val arr = JSONArray()
        items.forEach { arr.put(JSONObject().put("u", it.uri.toString()).put("n", it.name)) }
        getSharedPreferences("open_player", MODE_PRIVATE).edit()
            .putString("queue", arr.toString()).putInt("index", index).apply()
    }

    private fun clearOpenPlayer() = getSharedPreferences("open_player", MODE_PRIVATE).edit().clear().apply()

    private fun restoreOpenPlayer() {
        val prefs = getSharedPreferences("open_player", MODE_PRIVATE)
        runCatching {
            val arr = JSONArray(prefs.getString("queue", null) ?: return)
            val list = List(arr.length()) {
                PlayItem(Uri.parse(arr.getJSONObject(it).getString("u")), arr.getJSONObject(it).getString("n"))
            }
            val index = prefs.getInt("index", 0).coerceIn(0, list.lastIndex)
            val uri = list[index].uri
            // a deleted file, or one another app only lent us for a while, can't be opened again
            if (uri.scheme == "content" || uri.scheme == "file") contentResolver.openAssetFileDescriptor(uri, "r")!!.close()
            startIndex = index
            queue = list
            restored = true
        }
    }

    private fun playSingle(uri: Uri) {
        restored = false
        queue = listOf(PlayItem(uri, displayName(uri)))
        startIndex = 0
    }

    private fun handleIntent(intent: Intent) {
        intent.data?.let { playSingle(it) }   // "Open with…" from other apps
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // turn between upright and sideways at once, without the system's slow rotation animation
        window.attributes = window.attributes.apply {
            rotationAnimation = WindowManager.LayoutParams.ROTATION_ANIMATION_JUMPCUT
        }
        // window colour shown before the first frame / during rotation = theme background
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0xFF0F1B27.toInt()))
        if (Build.VERSION.SDK_INT >= 29) window.decorView.isForceDarkAllowed = false
        // when Android rebuilds the app (or it is reopened from recents) the intent is an old one
        val oldIntent = savedInstanceState != null ||
            (intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (!oldIntent) intent?.let { handleIntent(it) }
        if (queue == null) restoreOpenPlayer()
        // Android can bring the app back still holding the player's sideways setting (the process was
        // closed in the meantime): make the library upright before its first frame is drawn
        if (queue == null) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

        setContent {
            GlassTheme {
                val videoList = rememberLazyListState()
                // the library and link pages stay upright; only the player turns sideways
                LaunchedEffect(queue == null) {
                    if (queue == null) {
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        delay(400)   // let the turn back finish before the status bar returns
                        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
                    }
                }
                // Library <-> player: a very short cross-fade both ways.
                // black while turning into the player: a turning black picture can't be seen
                var cover by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                Box(Modifier.fillMaxSize()) {
                AnimatedContent(
                    targetState = queue,
                    transitionSpec = {
                        if (targetState != null)
                            fadeIn(enterSpec(120)) togetherWith fadeOut(exitSpec(120))
                        else
                            fadeIn(enterSpec(120)) togetherWith fadeOut(exitSpec(100))
                    },
                    label = "screen"
                ) { q ->
                    if (q == null) {
                        HomeScreen(videoList, onPlay = { list, index ->
                            if (!cover) {
                                cover = true
                                window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
                                scope.launch {
                                    delay(80)   // let the black frame reach the screen first
                                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                    restored = false; queue = list; startIndex = index
                                    delay(450)   // the turn is over
                                    cover = false
                                }
                            }
                        })
                    } else {
                        key(q, startIndex) {
                            PlayerScreen(
                                items = q,
                                startIndex = startIndex,
                                inPip = inPip,
                                onBack = { clearOpenPlayer(); queue = null },
                                onEnterPip = ::enterPip,
                                startPaused = restored,
                                onIndex = { saveOpenPlayer(q, it) }
                            )
                        }
                    }
                }
                if (cover) Box(Modifier.fillMaxSize().background(Color.Black))
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (queue != null) enterPip()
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
