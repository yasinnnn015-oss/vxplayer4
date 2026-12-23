package com.example.glassplayer

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Rational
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {

    private var queue by mutableStateOf<List<PlayItem>?>(null)
    private var startIndex by mutableIntStateOf(0)
    // counts notification taps, so each one starts a fresh player even for the same list and index
    private var openCount by mutableIntStateOf(0)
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
        if (intent.action == ACTION_PLAY_QUEUE) {
            // buttons of the "last video" notification
            val list = loadSavedQueue(this) ?: return
            var index = intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(0, list.lastIndex)
            if (intent.getBooleanExtra(EXTRA_PREVIOUS, false)) {
                // same as the player's button: past 3 seconds back to the start, otherwise the previous video
                val resume = getSharedPreferences("resume", MODE_PRIVATE)
                val key = list[index].uri.toString()
                if (resume.getLong(key, 0L) > 3000L) resume.edit().putLong(key, 0L).apply()
                else index = (index - 1).coerceAtLeast(0)
            }
            restored = false
            startIndex = index
            queue = list
            openCount++
        } else {
            intent.data?.let { playSingle(it) }   // "Open with…" from other apps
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // window colour shown before the first frame / during rotation = theme background
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0xFF0F1B27.toInt()))
        if (Build.VERSION.SDK_INT >= 29) window.decorView.isForceDarkAllowed = false
        if (Build.VERSION.SDK_INT >= 33 && savedInstanceState == null) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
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
                    if (queue == null) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
                // Library <-> player: the library softly shrinks away while the player fades in over it.
                // The player is only faded (never scaled) because its video surface cannot be transformed.
                AnimatedContent(
                    targetState = queue,
                    transitionSpec = {
                        if (targetState != null)
                            fadeIn(enterSpec(300)) togetherWith
                                (fadeOut(exitSpec(260)) + scaleOut(exitSpec(300), targetScale = 0.94f))
                        else
                            (fadeIn(enterSpec(320)) + scaleIn(enterSpec(420), initialScale = 1.05f)) togetherWith
                                fadeOut(exitSpec(220))
                    },
                    label = "screen"
                ) { q ->
                    if (q == null) {
                        HomeScreen(videoList, onPlay = { list, index -> restored = false; queue = list; startIndex = index })
                    } else {
                        key(q, startIndex, openCount) {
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
