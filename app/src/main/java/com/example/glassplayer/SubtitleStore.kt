package com.example.glassplayer

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException

/** A subtitle file the user loaded for a video. */
class SavedSub(val file: File, val name: String, val mime: String, val source: String? = null) {
    /** Also used as the track id, so a track can be traced back to its file. */
    val key: String get() = "ext_${file.name}"

    fun toConfig(selected: Boolean): MediaItem.SubtitleConfiguration =
        MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(file))
            .setId(key)
            .setMimeType(mime)
            .setLabel(name)
            .setSelectionFlags(if (selected) C.SELECTION_FLAG_DEFAULT else 0)
            .build()
}

/** Track id without the source number that ExoPlayer puts in front of it when subtitles are added. */
fun Format.trackKey(): String? = id?.replaceFirst(Regex("^\\d+:"), "")

/** Remembers the loaded subtitle files of every video, also after the app is closed. */
object SubtitleStore {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("subtitles", Context.MODE_PRIVATE)

    /** Permanent folder: the system may empty the cache folder at any time. */
    fun dir(ctx: Context): File = File(ctx.filesDir, "subtitles").apply { mkdirs() }

    fun list(ctx: Context, video: String): List<SavedSub> = runCatching {
        val arr = JSONArray(prefs(ctx).getString(video, "[]"))
        List(arr.length()) {
            val o = arr.getJSONObject(it)
            SavedSub(
                File(o.getString("path")), o.getString("name"), o.getString("mime"),
                o.optString("source").ifEmpty { null }
            )
        }.filter { it.file.exists() }
    }.getOrDefault(emptyList())

    // only on-device providers: a cloud file can fail to open just because the phone is offline
    private val localSources = setOf(
        "com.android.externalstorage.documents",
        "com.android.providers.downloads.documents",
        "com.android.providers.media.documents"
    )

    private fun originalGone(ctx: Context, sub: SavedSub): Boolean {
        val uri = Uri.parse(sub.source ?: return false)
        if (uri.authority !in localSources) return false
        // a removed SD card is not a deleted file
        if (uri.authority == "com.android.externalstorage.documents") {
            val volume = runCatching { DocumentsContract.getDocumentId(uri).substringBefore(':') }.getOrNull() ?: return false
            if (volume != "primary" && volume != "home" && !File("/storage/$volume").exists()) return false
        }
        return try {
            ctx.contentResolver.openFileDescriptor(uri, "r")?.close()
            false
        } catch (e: FileNotFoundException) {
            true
        } catch (e: Exception) {
            false   // no permission or unknown error: keep the subtitle
        }
    }

    /** The saved subtitles, after deleting the copies whose original file was deleted from the phone. */
    fun available(ctx: Context, video: String): List<SavedSub> {
        val (gone, kept) = list(ctx, video).partition { originalGone(ctx, it) }
        if (gone.isNotEmpty()) {
            gone.forEach { it.file.delete() }
            save(ctx, video, kept)
        }
        return kept
    }

    private fun save(ctx: Context, video: String, subs: List<SavedSub>) {
        val arr = JSONArray()
        subs.forEach { arr.put(JSONObject().put("path", it.file.absolutePath).put("name", it.name).put("mime", it.mime).put("source", it.source ?: "")) }
        prefs(ctx).edit().putString(video, arr.toString()).apply()
    }

    /** Adds [sub] as the newest one. Loading the same file again replaces the old copy. */
    fun add(ctx: Context, video: String, sub: SavedSub) {
        val (same, others) = list(ctx, video).partition {
            it.name == sub.name && it.file.readBytes().contentEquals(sub.file.readBytes())
        }
        same.forEach { it.file.delete() }
        save(ctx, video, others + sub)
    }

    fun remove(ctx: Context, video: String, key: String) {
        val (gone, kept) = list(ctx, video).partition { it.key == key }
        gone.forEach { it.file.delete() }
        save(ctx, video, kept)
    }

    /** [item] with all saved subtitles of its video; the newest one is selected. */
    fun attach(ctx: Context, item: MediaItem): MediaItem {
        // most videos never had a subtitle loaded: skip the work, so long lists open faster
        if (!prefs(ctx).contains(item.mediaId)) return item
        val subs = available(ctx, item.mediaId)
        return item.buildUpon()
            .setSubtitleConfigurations(subs.mapIndexed { i, s -> s.toConfig(i == subs.lastIndex) })
            .build()
    }
}
