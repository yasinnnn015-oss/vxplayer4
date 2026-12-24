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
import android.graphics.Shader
import android.graphics.RectF
import android.graphics.PorterDuffXfermode
import android.graphics.PorterDuff
import android.graphics.Paint
import android.graphics.LinearGradient
import android.graphics.Canvas
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.text.format.DateUtils
import android.view.View
import android.widget.RemoteViews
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

private var generation = 0
private val lock = Any()

private fun playIntent(ctx: Context, target: Int, previous: Boolean = false) = Intent(ctx, MainActivity::class.java)
    .setAction(ACTION_PLAY_QUEUE)
    .putExtra(EXTRA_INDEX, target)
    .putExtra(EXTRA_PREVIOUS, previous)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

/** The picture for the large card: it melts into whatever colour the system's card has. */
private fun fadedArt(src: Bitmap): Bitmap {
    val w = 510
    val h = 240
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    // centre crop
    val scale = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
    val dx = (w - src.width * scale) / 2f
    val dy = (h - src.height * scale) / 2f
    canvas.drawBitmap(src, null, RectF(dx, dy, dx + src.width * scale, dy + src.height * scale), Paint(Paint.FILTER_BITMAP_FLAG))
    // each pass keeps only as much of the picture as the gradient is opaque
    val mask = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    val clear = 0x00000000
    mask.shader = LinearGradient(
        0f, 0f, w.toFloat(), 0f,
        intArrayOf(0xFF000000.toInt(), 0xE6000000.toInt(), 0x99000000.toInt(), 0x40000000, clear),
        floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f), Shader.TileMode.CLAMP
    )
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), mask)
    val solid = 0xFF000000.toInt()
    mask.shader = LinearGradient(
        0f, 0f, 0f, h.toFloat(), intArrayOf(clear, solid, solid, clear), floatArrayOf(0f, 0.1f, 0.9f, 1f), Shader.TileMode.CLAMP
    )
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), mask)
    return out
}

/**
 * A card of the app's own, without a media session: everything on it, the progress bar too, is part of
 * the notification, so nothing disappears when the app is closed. The buttons open the app and play.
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
        // kept small: the picture travels inside the notification
        val art = thumbnail(ctx, item.uri)?.let {
            Bitmap.createScaledBitmap(it, 400, (400f * it.height / it.width).toInt().coerceAtLeast(1), true)
        }

        val bigArt = art?.let { fadedArt(it) }

        fun open(code: Int, target: Int, previous: Boolean = false) = PendingIntent.getActivity(
            ctx, code, playIntent(ctx, target, previous),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        fun card(layout: Int) = RemoteViews(ctx.packageName, layout).apply {
            setTextViewText(R.id.notif_title, title)
            if (layout == R.layout.notif_card_small) art?.let { setImageViewBitmap(R.id.notif_art, it) }
            val done = if (durationMs > 0) (positionMs * 1000 / durationMs).toInt().coerceIn(0, 1000) else 0
            setProgressBar(R.id.notif_bar, 1000, done, false)
            setOnClickPendingIntent(R.id.notif_previous, open(1, index, previous = true))
            setOnClickPendingIntent(R.id.notif_play, open(2, index))
            if (index < items.size - 1) setOnClickPendingIntent(R.id.notif_next, open(3, index + 1))
            else setViewVisibility(R.id.notif_next, View.INVISIBLE)
        }

        val big = card(R.layout.notif_card_big).apply {
            bigArt?.let { setImageViewBitmap(R.id.notif_art, it) }
            setTextViewText(R.id.notif_position, DateUtils.formatElapsedTime(positionMs / 1000))
            setTextViewText(R.id.notif_duration, if (durationMs > 0) DateUtils.formatElapsedTime(durationMs / 1000) else "")
        }

        val notification = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentIntent(open(0, index))
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(card(R.layout.notif_card_small))
            .setCustomBigContentView(big)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .build()

        // a newer call may have finished loading first
        synchronized(lock) { if (wanted == generation) manager.notify(NOTIFICATION_ID, notification) }
    }
}
