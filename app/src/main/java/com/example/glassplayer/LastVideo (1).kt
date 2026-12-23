package com.example.glassplayer

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Size
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

const val ACTION_PLAY_QUEUE = "com.example.glassplayer.PLAY_QUEUE"
const val EXTRA_INDEX = "index"
/** Set by the notification's previous button: EXTRA_INDEX is then the current video, not the target. */
const val EXTRA_PREVIOUS = "previous"

private const val CHANNEL = "last_video"
private const val NOTIFICATION_ID = 1

private fun thumbnail(ctx: Context, uri: Uri): Bitmap? {
    if (uri.scheme != "content" && uri.scheme != "file") return null
    if (Build.VERSION.SDK_INT >= 29 && uri.scheme == "content") {
        runCatching { ctx.contentResolver.loadThumbnail(uri, Size(640, 360), null) }.getOrNull()?.let { return it }
    }
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(ctx, uri)
        r.frameAtTime?.let { Bitmap.createScaledBitmap(it, 640, (640f * it.height / it.width).toInt(), true) }
    } catch (e: Exception) {
        null
    } finally {
        r.release()
    }
}

/** The playlist is kept so the notification buttons can start any item of it later. */
private fun saveQueue(ctx: Context, items: List<PlayItem>) {
    val arr = JSONArray()
    items.forEach { arr.put(JSONObject().put("u", it.uri.toString()).put("n", it.name)) }
    ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("last_queue", arr.toString()).apply()
}

fun loadSavedQueue(ctx: Context): List<PlayItem>? = runCatching {
    val raw = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("last_queue", null) ?: return null
    val arr = JSONArray(raw)
    List(arr.length()) { PlayItem(Uri.parse(arr.getJSONObject(it).getString("u")), arr.getJSONObject(it).getString("n")) }
}.getOrNull()?.takeIf { it.isNotEmpty() }

/** Kept while the notification is shown: the system draws the player card from this session. */
private var session: MediaSession? = null
private var generation = 0
private val lock = Any()

fun cancelLastVideoNotification(context: Context) {
    synchronized(lock) {
        generation++
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIFICATION_ID)
        session?.release()
        session = null
    }
}

private fun playIntent(ctx: Context, target: Int, previous: Boolean = false) = Intent(ctx, MainActivity::class.java)
    .setAction(ACTION_PLAY_QUEUE)
    .putExtra(EXTRA_INDEX, target)
    .putExtra(EXTRA_PREVIOUS, previous)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

private const val CUSTOM_PREVIOUS = "previous"
private const val CUSTOM_PLAY = "play"
private const val CUSTOM_NEXT = "next"

// one millisecond per second: not visible, but the position keeps changing, so the card redraws its bar
private const val CREEP_SPEED = 0.001f

/**
 * The buttons are custom actions, so the card draws the app's own icons instead of the system's.
 * The state is "playing" at a near-zero speed, so that MIUI moves the seek bar to the position.
 */
private fun playbackState(positionMs: Long, index: Int, count: Int): PlaybackState {
    val state = PlaybackState.Builder()
        .setActions(PlaybackState.ACTION_SEEK_TO)
        .setState(PlaybackState.STATE_PLAYING, positionMs, CREEP_SPEED)
    fun button(id: String, label: String, icon: Int) =
        state.addCustomAction(PlaybackState.CustomAction.Builder(id, label, icon).build())
    button(CUSTOM_PREVIOUS, "Previous", R.drawable.ic_notif_previous)
    button(CUSTOM_PLAY, "Play", R.drawable.ic_notif_play)
    if (index < count - 1) button(CUSTOM_NEXT, "Next", R.drawable.ic_notif_next)
    return state.build()
}

/**
 * The system's media player card for the last video: artwork, title, seek bar and
 * previous / play / next. The buttons open the app and play, because the app does not
 * play in the background.
 */
fun showLastVideoNotification(context: Context, items: List<PlayItem>, index: Int, positionMs: Long, durationMs: Long) {
    val ctx = context.applicationContext
    val item = items.getOrNull(index) ?: return
    if (Build.VERSION.SDK_INT >= 33 &&
        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) return
    saveQueue(ctx, items)
    val wanted = synchronized(lock) { ++generation }

    thread {
        val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Last video", NotificationManager.IMPORTANCE_LOW)
        )
        val title = cleanTitle(item.name)
        val art = thumbnail(ctx, item.uri)

        fun open(code: Int, target: Int, previous: Boolean = false) = PendingIntent.getActivity(
            ctx, code, playIntent(ctx, target, previous),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        fun action(icon: Int, label: String, pi: PendingIntent) =
            Notification.Action.Builder(Icon.createWithResource(ctx, icon), label, pi).build()

        synchronized(lock) {
            // the app was opened again while the picture was loading
            if (wanted != generation) return@thread

            val media = session ?: MediaSession(ctx, CHANNEL).also { session = it }
            val metadata = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "unknown Artist")
            if (durationMs > 0) metadata.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
            art?.let { metadata.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
            media.setMetadata(metadata.build())
            media.setPlaybackState(playbackState(positionMs, index, items.size))
            media.setSessionActivity(open(0, index))
            // Android 13+ sends the card's buttons here instead of using the notification actions
            media.setCallback(object : MediaSession.Callback() {
                private fun play(target: Int, previous: Boolean = false) {
                    runCatching { ctx.startActivity(playIntent(ctx, target, previous)) }
                }
                override fun onPlay() = play(index)
                override fun onSkipToPrevious() = play(index, previous = true)
                override fun onSkipToNext() = play(index + 1)
                override fun onCustomAction(action: String, extras: Bundle?) {
                    when (action) {
                        CUSTOM_PREVIOUS -> play(index, previous = true)
                        CUSTOM_PLAY -> play(index)
                        CUSTOM_NEXT -> play(index + 1)
                    }
                }
                override fun onPause() = play(index)   // a headset button, while the state says "playing"
                override fun onSeekTo(pos: Long) {
                    ctx.getSharedPreferences("resume", Context.MODE_PRIVATE)
                        .edit().putLong(item.uri.toString(), pos).apply()
                    media.setPlaybackState(playbackState(pos, index, items.size))
                }
            }, Handler(Looper.getMainLooper()))
            media.isActive = true

            val builder = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText("unknown Artist")
                .setContentIntent(open(0, index))
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)

            val compact = mutableListOf<Int>()
            var n = 0
            builder.addAction(action(R.drawable.ic_notif_previous, "Previous", open(1, index, previous = true))); compact += n++
            builder.addAction(action(R.drawable.ic_notif_play, "Play", open(2, index))); compact += n++
            if (index < items.size - 1) {
                builder.addAction(action(R.drawable.ic_notif_next, "Next", open(3, index + 1))); compact += n++
            }
            builder.setStyle(
                Notification.MediaStyle()
                    .setMediaSession(media.sessionToken)
                    .setShowActionsInCompactView(*compact.toIntArray())
            )

            art?.let { builder.setLargeIcon(it) }
            manager.notify(NOTIFICATION_ID, builder.build())

            // MIUI can show the right time but leave the seek bar at the start: once the card
            // exists, the position is sent again so that the bar moves to it.
            Handler(Looper.getMainLooper()).postDelayed({
                synchronized(lock) {
                    if (wanted == generation) {
                        val at = media.controller.playbackState?.position ?: positionMs
                        // a different value from the first one, so that it counts as a change
                        media.setPlaybackState(playbackState(at + 1000, index, items.size))
                    }
                }
            }, 700)
        }
    }
}
