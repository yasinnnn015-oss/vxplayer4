package com.example.glassplayer

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.lazy.rememberLazyListState

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // window colour shown before the first frame / during rotation = theme background
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0xFF0F1B27.toInt()))
        if (Build.VERSION.SDK_INT >= 29) window.decorView.isForceDarkAllowed = false
        setContent {
            GlassTheme {
                val videoList = rememberLazyListState()
                HomeScreen(videoList, onPlay = { list, index ->
                    PlayerArgs.queue = list
                    PlayerArgs.startIndex = index
                    startActivity(Intent(this, PlayerActivity::class.java))
                    @Suppress("DEPRECATION")
                    overridePendingTransition(0, 0)
                })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // watch positions may have changed in the player: redraw the rows and the bubble
        PlayerArgs.watchTick++
    }
}
