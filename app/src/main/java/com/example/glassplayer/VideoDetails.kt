package com.example.glassplayer

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.provider.MediaStore
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class FileDetails(
    val path: String = "—",
    val resolution: String = "—",
    val videoCodec: String = "—",
    val audioCodec: String = "—"
)

/** The usual short codec names; anything else shows as the part after the slash. */
private fun codecName(mime: String) = when (mime) {
    "video/avc" -> "avc1"
    "video/hevc" -> "hvc1"
    "video/av01" -> "av01"
    "video/x-vnd.on2.vp9" -> "vp9"
    "audio/mp4a-latm" -> "mp4a"
    else -> mime.substringAfter('/')
}

/** Reads the file's header; whatever can't be read stays as a dash. */
private fun readDetails(ctx: Context, v: DeviceVideo): FileDetails {
    val path = runCatching {
        ctx.contentResolver.query(v.uri, arrayOf(MediaStore.Video.Media.DATA), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: "—"
    var resolution = "—"
    var video = "—"
    var audio = "—"
    val extractor = MediaExtractor()
    runCatching {
        extractor.setDataSource(ctx, v.uri, null)
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("video/") && video == "—") {
                video = codecName(mime)
                resolution = "${f.getInteger(MediaFormat.KEY_WIDTH)} × ${f.getInteger(MediaFormat.KEY_HEIGHT)}"
            } else if (mime.startsWith("audio/") && audio == "—") {
                audio = codecName(mime)
            }
        }
    }
    extractor.release()
    return FileDetails(path, resolution, video, audio)
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, color = Purple, fontSize = 13.sp, modifier = Modifier.width(100.dp))
        Text(value, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}

/** The "Video Details" popup's content. */
@Composable
internal fun VideoDetails(v: DeviceVideo, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val info by produceState(FileDetails(), v.uri) {
        value = withContext(Dispatchers.IO) { readDetails(ctx, v) }
    }
    Text("Video Details", color = Color.White, fontSize = 20.sp)
    Column(
        Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DetailLine("File name", cleanTitle(v.name))
        DetailLine("Path", info.path)
        DetailLine("Size", fmtSize(v.size))
        DetailLine("Resolution", info.resolution)
        DetailLine("Video codec", info.videoCodec)
        DetailLine("Audio codec", info.audioCodec)
        DetailLine("Length", fmtTime(v.durationMs))
    }
    GradientButton("OK", null, onClose, Modifier.fillMaxWidth())
}
