package com.example.glassplayer

import kotlin.math.roundToInt
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------- home colours
private val HomeBg = PanelBg                             // home + link page background

// ---------------------------------------------------------------- models

data class PlayItem(val uri: Uri, val name: String)

data class DeviceVideo(
    val id: Long,
    val uri: Uri,
    val name: String,
    val durationMs: Long,
    val size: Long,
    val source: String = "Downloads"   // where it came from, judged by where it is saved
)

private val VIDEO_EXT = setOf("mp4", "mkv", "avi", "mov", "webm", "3gp", "ts", "flv", "wmv", "m4v", "mpg", "mpeg")

/** "Movie.S01E02.mkv" -> "Movie.S01E02" */
fun cleanTitle(name: String): String {
    val ext = name.substringAfterLast('.', "")
    return if (ext.lowercase() in VIDEO_EXT) name.dropLast(ext.length + 1) else name
}

private sealed interface Dlg {
    data class Menu(val v: DeviceVideo, val folder: String? = null) : Dlg   // folder: opened inside a hand-made one
    data class Rename(val v: DeviceVideo) : Dlg
    data class Delete(val v: DeviceVideo) : Dlg
    data class DeleteMany(val items: List<DeviceVideo>) : Dlg
    data class Details(val v: DeviceVideo) : Dlg
}

// ---------------------------------------------------------------- sorting

enum class SortMode(val label: String) {
    NameAsc("Name  A → Z"),
    NameDesc("Name  Z → A"),
    TimeAsc("Date  old → new"),
    TimeDesc("Date  new → old"),
    SizeDesc("Size  large → small"),
    SizeAsc("Size  small → large")
}

/** A → Z ignoring case, with numbers compared by value: "Part 2" comes before "Part 10". */
internal fun compareNames(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        if (a[i] in '0'..'9' && b[j] in '0'..'9') {
            var ei = i
            while (ei < a.length && a[ei] in '0'..'9') ei++
            var ej = j
            while (ej < b.length && b[ej] in '0'..'9') ej++
            val x = a.substring(i, ei).trimStart('0')
            val y = b.substring(j, ej).trimStart('0')
            val c = if (x.length != y.length) x.length - y.length else x.compareTo(y)
            if (c != 0) return c
            i = ei
            j = ej
        } else {
            val c = a[i].uppercaseChar().lowercaseChar().compareTo(b[j].uppercaseChar().lowercaseChar())
            if (c != 0) return c
            i++
            j++
        }
    }
    return (a.length - i) - (b.length - j)
}

internal val byName = Comparator<DeviceVideo> { a, b -> compareNames(a.name, b.name) }

private fun sortVideos(list: List<DeviceVideo>, mode: SortMode): List<DeviceVideo> {
    // the media list arrives newest first
    return when (mode) {
        SortMode.TimeDesc -> list
        SortMode.TimeAsc -> list.reversed()
        SortMode.NameAsc -> list.sortedWith(byName)
        SortMode.NameDesc -> list.sortedWith(byName).reversed()
        SortMode.SizeDesc -> list.sortedByDescending { it.size }
        SortMode.SizeAsc -> list.sortedBy { it.size }
    }
}

// ---------------------------------------------------------------- media store

// keeps the last list so coming back from the player restores the scroll position
private object VideoCache {
    var videos: List<DeviceVideo>? = null
}

private object Thumbs {
    val cache = LruCache<Long, Bitmap>(100)
    val gate = kotlinx.coroutines.sync.Semaphore(4)

    /** The system's own thumbnail (the one the gallery and other players show); it is cached by Android, so it is instant. */
    @Suppress("DEPRECATION")
    fun systemThumb(ctx: Context, v: DeviceVideo): Bitmap? {
        if (Build.VERSION.SDK_INT >= 29) {
            runCatching { ctx.contentResolver.loadThumbnail(v.uri, Size(320, 180), null) }.getOrNull()?.let { return it }
        } else {
            runCatching {
                MediaStore.Video.Thumbnails.getThumbnail(
                    ctx.contentResolver, v.id, MediaStore.Video.Thumbnails.MINI_KIND, null
                )
            }.getOrNull()?.let { return it }
        }
        // fallback: the first frame
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, v.uri)
            r.frameAtTime
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }
}

private fun requiredPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
    Build.VERSION.SDK_INT >= 29 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
}

private fun hasPerms(ctx: Context) = requiredPermissions().all {
    ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
}

/** Which app (or the camera) saved the file, told by its folder; anything unknown counts as a download. */
private fun sourceOf(path: String): String {
    val p = path.lowercase()
    return when {
        "/dcim/camera/" in p -> "Camera"
        "screenrecord" in p || "screen record" in p -> "Screen recordings"
        "telegram" in p || "org.thunderdog" in p -> "Telegram"
        "whatsapp" in p -> "WhatsApp"
        "instagram" in p -> "Instagram"
        "/bluetooth/" in p -> "Bluetooth"
        else -> "Downloads"
    }
}

private fun loadVideos(ctx: Context): List<DeviceVideo> {
    val out = mutableListOf<DeviceVideo>()
    val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val proj = arrayOf(
        MediaStore.Video.Media._ID,
        MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.DURATION,
        MediaStore.Video.Media.SIZE,
        MediaStore.Video.Media.DATA
    )
    ctx.contentResolver.query(collection, proj, null, null, "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use { c ->
        val idC = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
        val nameC = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
        val durC = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
        val sizeC = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
        val pathC = c.getColumnIndex(MediaStore.Video.Media.DATA)
        while (c.moveToNext()) {
            val id = c.getLong(idC)
            val path = if (pathC >= 0) c.getString(pathC).orEmpty() else ""
            out += DeviceVideo(
                id, ContentUris.withAppendedId(collection, id),
                c.getString(nameC) ?: "Video", c.getLong(durC), c.getLong(sizeC),
                sourceOf(path)
            )
        }
    }
    return out
}

private fun applyRename(ctx: Context, v: DeviceVideo, newName: String): Boolean {
    val cv = ContentValues().apply { put(MediaStore.Video.Media.DISPLAY_NAME, newName) }
    return ctx.contentResolver.update(v.uri, cv, null, null) > 0
}

internal fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

internal fun fmtSize(bytes: Long): String {
    val mb = bytes / 1048576f
    return if (mb >= 1024) "%.1f GB".format(mb / 1024f) else "%.0f MB".format(mb)
}

/** Height of the bubble + tabs, measured, so lists end right above them on every phone. */
internal object BottomSpace {
    var height by mutableStateOf(130.dp)
}

// ---------------------------------------------------------------- home (2 pages + bottom bar)

@Composable
fun HomeScreen(videoList: LazyListState, onPlay: (List<PlayItem>, Int) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("resume", Context.MODE_PRIVATE) }
    val settings = remember { ctx.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    val clipboard = LocalClipboardManager.current
    val pager = rememberPagerState(initialPage = FolderNav.page, pageCount = { 3 })
    LaunchedEffect(pager.currentPage) { FolderNav.page = pager.currentPage }
    LaunchedEffect(pager.currentPage, FolderNav.open) { FolderNav.save(ctx, pager.currentPage) }
    val folderStore = remember { FolderStore(ctx) }
    val folderDialogs = remember { FolderDialogState() }

    var granted by remember { mutableStateOf(hasPerms(ctx)) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        granted = r.values.all { it }
    }
    var videos by remember { mutableStateOf(VideoCache.videos) }
    var sortMode by remember {
        // saved by name so the choice survives closing the app
        mutableStateOf(runCatching { SortMode.valueOf(settings.getString("sort_by", "") ?: "") }.getOrDefault(SortMode.TimeDesc))
    }
    var folderSortMode by remember {
        mutableStateOf(runCatching { SortMode.valueOf(settings.getString("folder_sort_by", "") ?: "") }.getOrDefault(SortMode.NameAsc))
    }
    var showSearch by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var appliedQuery by remember { mutableStateOf("") }
    LaunchedEffect(query) {
        delay(120)
        appliedQuery = query
    }
    var showSort by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var recents by remember {
        mutableStateOf((settings.getString("recent_links", "") ?: "").split("\n").filter { it.isNotBlank() })
    }
    var dlg by remember { mutableStateOf<Dlg?>(null) }
    var lastDlg by remember { mutableStateOf<Dlg?>(null) }
    var renameText by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<DeviceVideo?>(null) }
    var pendingRename by remember { mutableStateOf<Pair<DeviceVideo, String>?>(null) }
    // multi-select
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var pendingDeleteMany by remember { mutableStateOf<List<DeviceVideo>?>(null) }   // waiting for the system confirmation (API 30+)
    var queueRest by remember { mutableStateOf<List<DeviceVideo>>(emptyList()) }      // API 29: videos still waiting their turn
    var resumeQueue: () -> Unit = {}
    // the menu and the popups are kept apart, so each keeps its content while it closes
    var lastMenu by remember { mutableStateOf<Dlg.Menu?>(null) }
    (dlg as? Dlg.Menu)?.let { lastMenu = it }
    if (dlg != null && dlg !is Dlg.Menu) lastDlg = dlg
    // popups opened from the three-dots menu close back to it
    fun closePopup() {
        dlg = when (dlg) {
            is Dlg.Rename, is Dlg.Delete, is Dlg.Details -> lastMenu
            else -> null
        }
    }

    suspend fun load() {
        val fresh = withContext(Dispatchers.IO) { runCatching { loadVideos(ctx) }.getOrNull() }
        // keep the old list if the query fails
        videos = fresh ?: videos ?: emptyList()
        VideoCache.videos = videos
    }

    fun reload() {
        scope.launch { load() }
    }

    fun forget(v: DeviceVideo) {
        prefs.edit().remove(v.uri.toString()).remove("done_${v.uri}").apply()
    }

    fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

    val senderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            pendingDelete?.let { v ->
                if (Build.VERSION.SDK_INT == 29) runCatching { ctx.contentResolver.delete(v.uri, null, null) }
                forget(v)
            }
            pendingRename?.let { p ->
                if (Build.VERSION.SDK_INT >= 29) runCatching { applyRename(ctx, p.first, p.second) }
            }
            pendingDeleteMany?.let { list ->
                list.forEach { forget(it) }
                selectionMode = false
                selectedIds = emptySet()
            }
            reload()
        }
        pendingDelete = null
        pendingRename = null
        pendingDeleteMany = null
        // API 29 deletes one by one: carry on with the rest of the queue after each confirmation
        if (res.resultCode == Activity.RESULT_OK && queueRest.isNotEmpty()) resumeQueue()
        else if (queueRest.isNotEmpty()) {
            queueRest = emptyList()
            reload()
        }
    }

    fun doDelete(v: DeviceVideo) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                pendingDelete = v
                val pi = MediaStore.createDeleteRequest(ctx.contentResolver, listOf(v.uri))
                senderLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
            } else {
                ctx.contentResolver.delete(v.uri, null, null)
                forget(v)
                reload()
            }
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException) {
                pendingDelete = v
                senderLauncher.launch(IntentSenderRequest.Builder(e.userAction.actionIntent.intentSender).build())
            } else toast("Couldn't delete this video")
        } catch (e: Exception) {
            toast("Couldn't delete this video")
        }
    }

    fun exitSelection() {
        selectionMode = false
        selectedIds = emptySet()
    }

    // API 29 and below: delete one by one. On API 29 the system may ask permission per video.
    fun deleteOneByOne(list: List<DeviceVideo>) {
        var rest = list
        var failed = 0
        while (rest.isNotEmpty()) {
            val v = rest.first()
            rest = rest.drop(1)
            try {
                ctx.contentResolver.delete(v.uri, null, null)
                forget(v)
            } catch (e: SecurityException) {
                if (Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException) {
                    queueRest = rest
                    pendingDelete = v
                    senderLauncher.launch(IntentSenderRequest.Builder(e.userAction.actionIntent.intentSender).build())
                    return
                }
                failed++
            } catch (e: Exception) {
                failed++
            }
        }
        queueRest = emptyList()
        if (failed > 0) toast("Couldn't delete $failed video${if (failed > 1) "s" else ""}")
        exitSelection()
        reload()
    }

    fun doDeleteMany(list: List<DeviceVideo>) {
        if (list.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                pendingDeleteMany = list
                val pi = MediaStore.createDeleteRequest(ctx.contentResolver, list.map { it.uri })
                senderLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
            } catch (e: Exception) {
                pendingDeleteMany = null
                toast("Couldn't delete these videos")
            }
        } else {
            deleteOneByOne(list)
        }
    }
    resumeQueue = {
        val rest = queueRest
        queueRest = emptyList()
        deleteOneByOne(rest)
    }

    fun doRename(v: DeviceVideo, base: String) {
        val clean = base.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (clean.isEmpty()) return
        val ext = v.name.substringAfterLast('.', "")
        val newName = if (ext.isNotEmpty()) "$clean.$ext" else clean
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                pendingRename = v to newName
                val pi = MediaStore.createWriteRequest(ctx.contentResolver, listOf(v.uri))
                senderLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
            } else {
                applyRename(ctx, v, newName)
                reload()
            }
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException) {
                pendingRename = v to newName
                senderLauncher.launch(IntentSenderRequest.Builder(e.userAction.actionIntent.intentSender).build())
            } else toast("Couldn't rename this video")
        } catch (e: Exception) {
            toast("Couldn't rename this video")
        }
    }

    fun playLink(raw: String) {
        val u = raw.trim()
        if (u.isEmpty()) return
        val uri = Uri.parse(if (u.contains("://")) u else "https://$u")
        recents = (listOf(u) + recents.filter { it != u }).take(6)
        settings.edit().putString("recent_links", recents.joinToString("\n")).apply()
        val name = uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: uri.host ?: u
        onPlay(listOf(PlayItem(uri, Uri.decode(name))), 0)
    }

    // the list updates by itself whenever the media store changes (video added, removed or renamed)
    val changes = remember { Channel<Unit>(Channel.CONFLATED) }
    DisposableEffect(granted) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                changes.trySend(Unit)
            }
        }
        if (granted) ctx.contentResolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer)
        onDispose { ctx.contentResolver.unregisterContentObserver(observer) }
    }
    LaunchedEffect(granted) {
        if (!granted) return@LaunchedEffect
        load()
        for (change in changes) {
            delay(500)   // several notifications usually arrive together
            load()
        }
    }
    // also catches anything added while the app was in the background
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (granted) reload() }
    val sortedAll = remember(videos, sortMode) { videos?.let { sortVideos(it, sortMode) } }
    val sorted = remember(sortedAll, appliedQuery) {
        val q = appliedQuery.trim()
        if (q.isEmpty()) sortedAll else sortedAll?.filter { it.name.contains(q, ignoreCase = true) }
    }
    BackHandler(enabled = selectionMode && dlg == null) { exitSelection() }
    BackHandler(enabled = dlg != null) { closePopup() }
    BackHandler(enabled = showSort) { showSort = false }

    LaunchedEffect(pager.currentPage, FolderNav.open) { exitSelection() }

    Box(Modifier.fillMaxSize().background(HomeBg)) {
        val blurR by animateDpAsState(if (dlg != null) 22.dp else 0.dp, glideSpec(300), label = "homeBlur")
        Box(Modifier.fillMaxSize().then(if (blurR > 0.dp) Modifier.blur(blurR) else Modifier)) {
            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                Box(Modifier.fillMaxSize().graphicsLayer {
                    val off = kotlin.math.abs((pager.currentPage - page) + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
                    alpha = 1f - 0.7f * off
                    val sc = 1f - 0.05f * off
                    scaleX = sc; scaleY = sc
                }) {
                if (page == 0) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        FoldersPage(
                            videos = videos, store = folderStore, dialogs = folderDialogs,
                            loading = videos == null && granted,
                            active = pager.currentPage == 0,
                            selecting = selectionMode,
                            openContent = { folder ->
                                var folderQuery by remember(folder.key) { mutableStateOf("") }
                                var folderSearch by remember(folder.key) { mutableStateOf(false) }
                                var folderShowSort by remember(folder.key) { mutableStateOf(false) }
                                BackHandler(enabled = folderShowSort && pager.currentPage == 0) { folderShowSort = false }
                                val shown = remember(videos, folder.videos, folderQuery, folderSortMode) {
                                    val ids = folder.videos.mapTo(HashSet()) { it.id }
                                    val q = folderQuery.trim()
                                    // taken from the full list, which is in date order, so "Newest" works
                                    val inFolder = (videos ?: emptyList()).filter { it.id in ids && it.name.contains(q, ignoreCase = true) }
                                    sortVideos(inFolder, folderSortMode)
                                }
                                LibraryPage(
                                    listState = FolderNav.list, list = shown, query = folderQuery, showSearch = folderSearch,
                                    onToggleSearch = { folderSearch = !folderSearch; if (!folderSearch) folderQuery = "" },
                                    onQuery = { folderQuery = it },
                                    granted = granted, sortMode = folderSortMode, showSort = folderShowSort, prefs = prefs,
                                    onToggleSort = { folderShowSort = !folderShowSort },
                                    onSort = { m ->
                                        folderSortMode = m
                                        settings.edit().putString("folder_sort_by", m.name).apply()
                                    },
                                    onAllow = { permLauncher.launch(requiredPermissions()) },
                                    onPlayAt = { i ->
                                        val queue = shown.sortedWith(byName)
                                        val start = queue.indexOfFirst { it.id == shown[i].id }.coerceAtLeast(0)
                                        onPlay(queue.map { PlayItem(it.uri, it.name) }, start)
                                    },
                                    onMore = { v -> dlg = Dlg.Menu(v, folder.title.takeIf { folder.custom }) },
                                    selectionMode = selectionMode,
                                    selectedIds = selectedIds,
                                    onExitSelect = { exitSelection() },
                                    onToggleSelect = { v ->
                                        selectedIds = if (v.id in selectedIds) selectedIds - v.id else selectedIds + v.id
                                    },
                                    onLongSelect = { v ->
                                        selectionMode = true
                                        selectedIds = selectedIds + v.id
                                    },
                                    onSelectAll = {
                                        val ids = shown.map { it.id }
                                        selectedIds =
                                            if (ids.isNotEmpty() && ids.all { it in selectedIds }) selectedIds - ids.toSet()
                                            else selectedIds + ids
                                    },
                                    onDeleteSelected = {
                                        val items = (videos ?: emptyList()).filter { it.id in selectedIds }
                                        if (items.isNotEmpty()) dlg = Dlg.DeleteMany(items)
                                    },
                                    folderTitle = folder.title,
                                    onBack = { FolderNav.open = null },
                                    folderActions = {
                                        if (folder.custom) {
                                            Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                GlassButton(Icons.Rounded.Add, { folderDialogs.picking = folder.title })
                                                GlassButton(PencilIcon, { folderDialogs.renaming = folder.title })
                                                GlassButton(TrashIcon, { folderDialogs.deleting = folder.title })
                                            }
                                        }
                                    }
                                )
                            }
                        )
                    }
                } else if (page == 1) {
                    LibraryPage(
                        listState = videoList, list = sorted, query = query, showSearch = showSearch,
                        onToggleSearch = { showSearch = !showSearch; if (!showSearch) query = "" },
                        onQuery = { query = it },
                        granted = granted, sortMode = sortMode, showSort = showSort, prefs = prefs,
                        onToggleSort = { showSort = !showSort },
                        onSort = { m ->
                            sortMode = m
                            settings.edit().putString("sort_by", m.name).apply()
                        },
                        onAllow = { permLauncher.launch(requiredPermissions()) },
                        onPlayAt = { i ->
                            val shown = sorted ?: emptyList()
                            // previous / next always go by name A → Z, however the list is sorted
                            val queue = shown.sortedWith(byName)
                            val start = queue.indexOfFirst { it.id == shown[i].id }.coerceAtLeast(0)
                            onPlay(queue.map { PlayItem(it.uri, it.name) }, start)
                        },
                        onMore = { v -> dlg = Dlg.Menu(v) },
                        selectionMode = selectionMode,
                        selectedIds = selectedIds,
                        onExitSelect = { exitSelection() },
                        onToggleSelect = { v ->
                            selectedIds = if (v.id in selectedIds) selectedIds - v.id else selectedIds + v.id
                        },
                        onLongSelect = { v ->
                            selectionMode = true
                            selectedIds = selectedIds + v.id
                        },
                        onSelectAll = {
                            val shown = (sorted ?: emptyList()).map { it.id }
                            selectedIds =
                                if (shown.isNotEmpty() && shown.all { it in selectedIds }) selectedIds - shown.toSet()
                                else selectedIds + shown
                        },
                        onDeleteSelected = {
                            val items = (videos ?: emptyList()).filter { it.id in selectedIds }
                            if (items.isNotEmpty()) dlg = Dlg.DeleteMany(items)
                        }
                    )
                } else {
                    LinkPage(
                        url = url, onUrlChange = { url = it }, recents = recents,
                        onPaste = { clipboard.getText()?.text?.let { url = it.trim() } },
                        onPlayLink = { playLink(it) },
                        onClearRecents = {
                            recents = emptyList()
                            settings.edit().remove("recent_links").apply()
                        }
                    )
                }
                }
            }

            val density = LocalDensity.current
            Column(
                Modifier.align(Alignment.BottomCenter)
                    .onSizeChanged { BottomSpace.height = with(density) { it.height.toDp() } },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                PlayerArgs.watchTick   // redraw after coming back from the player
                val lastUri = settings.getString("last_video", null)
                val last = sortedAll?.firstOrNull { it.uri.toString() == lastUri }
                if (last != null && !selectionMode && settings.getString("bubble_closed", null) != lastUri) {
                    val watched = if (prefs.getBoolean("done_$lastUri", false)) last.durationMs
                        else prefs.getLong(lastUri, 0L).coerceIn(0L, last.durationMs.coerceAtLeast(0L))
                    // same order as the queue: next is the neighbour by name
                    val queue = sortedAll.orEmpty().sortedWith(byName)
                    val at = queue.indexOfFirst { it.id == last.id }.coerceAtLeast(0)
                    fun play(index: Int) = onPlay(queue.map { PlayItem(it.uri, it.name) }, index)
                    LastWatchedBubble(
                        last, watched,
                        onClose = {
                            settings.edit().putString("bubble_closed", lastUri).apply()
                            PlayerArgs.watchTick++   // redraw without the bubble
                        },
                        onNext = if (at < queue.lastIndex) ({ play(at + 1) }) else null,
                        onClick = { play(at) }
                    )
                }
                GlassNavBar(
                    selected = pager.currentPage,
                    onSelect = { i -> scope.launch { pager.animateScrollToPage(i, animationSpec = glideSpec(300)) } }
                )
            }
        }


        FolderDialogs(videos, folderStore, folderDialogs)

        // the three-dots menu comes up from the bottom
        GlassDialog(visible = dlg != null && dlg !is Dlg.DeleteMany, onDismiss = { dlg = null }, bottomSheet = true) {
            lastMenu?.let { d ->
                    // forced left-to-right so the two options always sit on the left side of the popup,
                    // even when the phone language is Persian / RTL
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                cleanTitle(d.v.name), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Left, modifier = Modifier.fillMaxWidth()
                            )
                            GlassActionRow("Rename", onClick = {
                                renameText = d.v.name.substringBeforeLast('.', d.v.name)
                                dlg = Dlg.Rename(d.v)
                            }, icon = PencilIcon)
                            GlassActionRow("Delete", onClick = { dlg = Dlg.Delete(d.v) }, icon = TrashIcon)
                            d.folder?.let { name ->
                                GlassActionRow("Remove from folder", onClick = {
                                    folderStore.save(name, (folderStore.folders[name] ?: emptySet()) - d.v.uri.toString())
                                    dlg = null
                                }, icon = Icons.Rounded.RemoveCircleOutline)
                            }
                            GlassActionRow("Video Details", onClick = { dlg = Dlg.Details(d.v) }, icon = Icons.Rounded.Info)
                        }
                    }
            }
        }

        GlassDialog(visible = dlg != null && dlg !is Dlg.Menu, onDismiss = { closePopup() }) {
            // popup -> popup: the content glides over to the next one,
            // same motion as the player's menus
            AnimatedContent(
                targetState = lastDlg,
                transitionSpec = {
                    (fadeIn(enterSpec(260, 90)) + slideInVertically(enterSpec(340)) { it / 14 }) togetherWith
                        fadeOut(exitSpec(120)) using SizeTransform(clip = true) { _, _ -> glideSpec(340) }
                },
                label = "dialogContent"
            ) { target ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (val d = target) {
                is Dlg.Menu -> {}   // shown in the bottom sheet
                is Dlg.Details -> {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            VideoDetails(d.v) { closePopup() }
                        }
                    }
                }
                is Dlg.DeleteMany -> {
                    val n = d.items.size
                    val everything = n == (videos?.size ?: -1)
                    Text(
                        if (everything) "Delete all $n videos?" else "Delete $n video${if (n > 1) "s" else ""}?",
                        color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold
                    )
                    Text("The files will be removed from your phone.", color = Color.White.copy(0.6f), fontSize = 13.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        GlassChip({ dlg = null }, Modifier.width(140.dp).height(52.dp), label = "Cancel")
                        GradientButton("Delete", null, {
                            doDeleteMany(d.items)
                            dlg = null
                        }, Modifier.width(140.dp))
                    }
                }
                is Dlg.Rename -> {
                    Text("Rename video", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = renameText, onValueChange = { renameText = it }, singleLine = true,
                        shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                            focusedBorderColor = Purple, unfocusedBorderColor = Color.White.copy(0.3f),
                            cursorColor = Purple
                        )
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        GlassChip({ closePopup() }, Modifier.width(140.dp).height(52.dp), label = "Cancel")
                        GradientButton("Save", null, {
                            doRename(d.v, renameText)
                            dlg = null
                        }, Modifier.width(140.dp))
                    }
                }
                is Dlg.Delete -> {
                    Text("Delete this video?", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(
                        cleanTitle(d.v.name), color = Color.White.copy(0.85f),
                        maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                    Text("The file will be removed from your phone.", color = Color.White.copy(0.6f), fontSize = 13.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        GlassChip({ closePopup() }, Modifier.width(140.dp).height(52.dp), label = "Cancel")
                        GradientButton("Delete", null, {
                            doDelete(d.v)
                            dlg = null
                        }, Modifier.width(140.dp))
                    }
                }
                null -> {}
            }
            }
            }
        }
    }
}

// ---------------------------------------------------------------- page 1 : library

@Composable
private fun LibraryPage(
    listState: LazyListState,
    list: List<DeviceVideo>?,
    query: String,
    showSearch: Boolean,
    onToggleSearch: () -> Unit,
    onQuery: (String) -> Unit,
    granted: Boolean,
    sortMode: SortMode,
    showSort: Boolean,
    prefs: SharedPreferences,
    onToggleSort: () -> Unit,
    onSort: (SortMode) -> Unit,
    onAllow: () -> Unit,
    onPlayAt: (Int) -> Unit,
    onMore: (DeviceVideo) -> Unit,
    selectionMode: Boolean,
    selectedIds: Set<Long>,
    onExitSelect: () -> Unit,
    onToggleSelect: (DeviceVideo) -> Unit,
    onLongSelect: (DeviceVideo) -> Unit,
    onSelectAll: () -> Unit,
    onDeleteSelected: () -> Unit,
    folderTitle: String? = null,            // set inside a folder: a back button
    onBack: () -> Unit = {},
    folderActions: @Composable () -> Unit = {}
) {
    // left-to-right layout even when the phone language is Persian / RTL
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    // the top bar (with the search box and sort panel) stays put; only the list under it scrolls
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            if (selectionMode) {
                SelectionBar(list, selectedIds, onExitSelect, onSelectAll, onDeleteSelected, Modifier.padding(bottom = 12.dp))
            } else {
                Column {
                Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (folderTitle != null) {
                        GlassButton(Icons.AutoMirrored.Rounded.ArrowBack, onBack)
                        Spacer(Modifier.width(10.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            androidx.compose.ui.text.buildAnnotatedString {
                                if (folderTitle != null) append(folderTitle) else {
                                    pushStyle(androidx.compose.ui.text.SpanStyle(color = Purple))
                                    append("VX")
                                    pop()
                                    append(" Player")
                                }
                            }, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontSize = if (folderTitle != null) 22.sp else 30.sp, fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (list != null) "${list.size} videos" else "Your videos",
                            color = Color.White.copy(0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    GlassButton(Icons.Rounded.Search, onToggleSearch)
                    Spacer(Modifier.width(10.dp))
                    GlassButton(SortArrows, onToggleSort)
                }
                folderActions()
                }
            }

            AnimatedVisibility(
                visible = showSearch,
                enter = dropEnter(),
                exit = dropExit()
            ) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(showSearch) {
                    if (showSearch) focus.requestFocus()
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = onQuery,
                    singleLine = true,
                    placeholder = { Text("Search videos", color = Color.White.copy(0.4f)) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            Icon(
                                Icons.Rounded.Close, null, tint = Color.White.copy(0.7f),
                                modifier = Modifier.clip(CircleShape).clickable { onQuery("") }.padding(6.dp)
                            )
                        }
                    },
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.padding(bottom = 12.dp).fillMaxWidth().focusRequester(focus),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedBorderColor = Purple, unfocusedBorderColor = Color.White.copy(0.3f),
                        cursorColor = Purple
                    )
                )
            }

            AnimatedVisibility(
                visible = showSort && !selectionMode,
                enter = dropEnter(),
                exit = dropExit()
            ) {
                SortPanel(sortMode, onSort)
            }
    }
    LazyColumn(
        // the "Loading…" row gets its own state, or it would reset the saved position to the top
        state = if (granted && list == null) rememberLazyListState() else listState,
        modifier = Modifier.fillMaxWidth().weight(1f),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = BottomSpace.height + 4.dp)
    ) {
        if (!granted) {
            item {
                Glass(Modifier.fillMaxWidth(), RoundedCornerShape(24.dp)) {
                    Column(
                        Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(PlaylistIcon, null, tint = Color.White, modifier = Modifier.size(40.dp))
                        Text(
                            "Allow access to show all the videos on your phone.",
                            color = Color.White, fontWeight = FontWeight.Medium
                        )
                        GradientButton("Allow access", Icons.Rounded.PlayArrow, onAllow, Modifier.fillMaxWidth())
                    }
                }
            }
        } else if (list == null) {
            item {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                    val breathe = rememberInfiniteTransition(label = "loading")
                    val la by breathe.animateFloat(
                        0.4f, 1f, infiniteRepeatable(tween<Float>(800, easing = EaseInOutCubic), RepeatMode.Reverse), label = "la"
                    )
                    Text("Loading…", color = Color.White.copy(0.7f), modifier = Modifier.graphicsLayer { alpha = la })
                }
            }
        } else if (list.isEmpty()) {
            item {
                Text(if (query.isNotBlank()) "No videos match your search." else if (folderTitle != null) "No videos in this folder." else "No videos found on this phone.", color = Color.White.copy(0.7f), modifier = Modifier.padding(24.dp))
            }
        } else {
            itemsIndexed(list, key = { _, v -> v.id }) { i, v ->
                VideoRow(v, i, prefs,
                    Modifier,   // no item animation: it left ghost rows drawn over each other while the sort panel was open
                    selectionMode = selectionMode, selected = v.id in selectedIds,
                    onClick = { if (selectionMode) onToggleSelect(v) else onPlayAt(i) },
                    onLongClick = { if (selectionMode) onToggleSelect(v) else onLongSelect(v) },
                    onMore = { onMore(v) })
            }
        }
    }
    }
    }
}

@Composable
private fun SelectionBar(
    list: List<DeviceVideo>?,
    selectedIds: Set<Long>,
    onExitSelect: () -> Unit,
    onSelectAll: () -> Unit,
    onDeleteSelected: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shownIds = list?.map { it.id } ?: emptyList()
    val allSelected = shownIds.isNotEmpty() && shownIds.all { it in selectedIds }
    val count = selectedIds.size
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        GlassButton(Icons.Rounded.Close, onExitSelect)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "$count selected", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text("of ${list?.size ?: 0} videos", color = Color.White.copy(0.7f), fontSize = 13.sp, maxLines = 1)
        }
        GlassChip(onSelectAll, icon = SelectAllMark, label = if (allSelected) "None" else "All")
        Spacer(Modifier.width(10.dp))
        GlassButton(
            TrashIcon, { if (count > 0) onDeleteSelected() },
            modifier = Modifier.alpha(if (count > 0) 1f else 0.4f), tint = Color.White
        )
    }
}

/** Stroke-only icon on a 24 x 24 grid with round ends. */
private fun lineIcon(name: String, width: Float, draw: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = androidx.compose.ui.graphics.vector.PathData(draw),
            stroke = androidx.compose.ui.graphics.SolidColor(Color.White),
            strokeLineWidth = width,
            strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
            strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round
        )
        .build()

/** Select all: three ticked lines, centred on the 24 x 24 grid (4..20 top to bottom). */
private val SelectAllMark: ImageVector by lazy {
    lineIcon("SelectAllMark", 1.8f) {
        moveTo(3f, 6f); lineTo(5f, 8f); lineTo(9f, 4f)
        moveTo(3f, 12f); lineTo(5f, 14f); lineTo(9f, 10f)
        moveTo(3f, 18f); lineTo(5f, 20f); lineTo(9f, 16f)
        moveTo(13f, 6f); horizontalLineTo(21f)
        moveTo(13f, 12f); horizontalLineTo(21f)
        moveTo(13f, 18f); horizontalLineTo(21f)
    }
}

/** Rename: a slim pencil. */
private val PencilIcon: ImageVector by lazy {
    lineIcon("Pencil", 1.8f) {
        moveTo(4f, 20f); lineTo(5f, 15.5f); lineTo(15.8f, 4.7f)
        quadTo(17f, 3.5f, 18.2f, 4.7f); lineTo(19.3f, 5.8f); quadTo(20.5f, 7f, 19.3f, 8.2f)
        lineTo(8.5f, 19f); close()
        moveTo(14f, 6.5f); lineTo(17.5f, 10f)
    }
}

/** Delete: a rounded trash can. */
private val TrashIcon: ImageVector by lazy {
    lineIcon("Trash", 1.8f) {
        moveTo(4f, 6.5f); horizontalLineTo(20f)
        moveTo(9f, 6.5f); verticalLineTo(5f); quadTo(9f, 3.5f, 10.5f, 3.5f); horizontalLineTo(13.5f)
        quadTo(15f, 3.5f, 15f, 5f); verticalLineTo(6.5f)
        moveTo(6f, 6.5f); lineTo(6.8f, 18.5f); quadTo(7f, 20.5f, 9f, 20.5f); horizontalLineTo(15f)
        quadTo(17f, 20.5f, 17.2f, 18.5f); lineTo(18f, 6.5f)
        moveTo(10f, 10.5f); verticalLineTo(16.5f); moveTo(14f, 10.5f); verticalLineTo(16.5f)
    }
}

/** Sort button: one arrow down, one arrow up. */
private val SortArrows: ImageVector by lazy {
    lineIcon("SortArrows", 2f) {
        moveTo(8f, 5f); verticalLineTo(19f); moveTo(4f, 15f); lineTo(8f, 19f); lineTo(12f, 15f)
        moveTo(16f, 19f); verticalLineTo(5f); moveTo(12f, 9f); lineTo(16f, 5f); lineTo(20f, 9f)
    }
}

/** A over Z with a down arrow. */
private val SortLetters: ImageVector by lazy {
    lineIcon("SortLetters", 1.8f) {
        moveTo(4f, 10f); lineTo(7f, 3f); lineTo(10f, 10f); moveTo(5.2f, 7.6f); horizontalLineTo(8.8f)
        moveTo(4.5f, 14f); horizontalLineTo(9.5f); lineTo(4.5f, 21f); horizontalLineTo(9.5f)
        moveTo(17f, 3.5f); verticalLineTo(20f); moveTo(13.5f, 16.5f); lineTo(17f, 20f); lineTo(20.5f, 16.5f)
    }
}

/** Name / Date and the direction, shown in the list itself under the top bar. */
@Composable
private fun SortPanel(mode: SortMode, onSort: (SortMode) -> Unit) {
    val byName = mode == SortMode.NameAsc || mode == SortMode.NameDesc
    val bySize = mode == SortMode.SizeDesc || mode == SortMode.SizeAsc
    val byDate = !byName && !bySize
    val first = mode == SortMode.NameAsc || mode == SortMode.TimeDesc || mode == SortMode.SizeDesc   // A → Z / Newest / Largest
    // the same framed panel as the popups
    PopupPanel(Modifier.fillMaxWidth().padding(bottom = 12.dp), RoundedCornerShape(28.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            SortChoice("Name", byName, { if (!byName) onSort(SortMode.NameAsc) }, Modifier.fillMaxWidth(), SortLetters)
            SortChoice("Date", byDate, { if (!byDate) onSort(SortMode.TimeDesc) }, Modifier.fillMaxWidth(), Icons.Rounded.CalendarMonth)
            SortChoice("Size", bySize, { if (!bySize) onSort(SortMode.SizeDesc) }, Modifier.fillMaxWidth(), Icons.Rounded.SdStorage)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SortChoice(
                    if (byName) "A → Z" else if (bySize) "Largest" else "Newest", first,
                    { onSort(if (byName) SortMode.NameAsc else if (bySize) SortMode.SizeDesc else SortMode.TimeDesc) },
                    Modifier.weight(1f)
                )
                SortChoice(
                    if (byName) "Z → A" else if (bySize) "Smallest" else "Oldest", !first,
                    { onSort(if (byName) SortMode.NameDesc else if (bySize) SortMode.SizeAsc else SortMode.TimeAsc) },
                    Modifier.weight(1f)
                )
            }
        }
    }
}

/** A sort choice, in the same style as every other option. */
@Composable
private fun SortChoice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    GlassOptionRow(label, selected, onClick, modifier, icon)
}

// ---------------------------------------------------------------- page 2 : link + pick

@Composable
private fun LinkPage(
    url: String,
    onUrlChange: (String) -> Unit,
    recents: List<String>,
    onPaste: () -> Unit,
    onPlayLink: (String) -> Unit,
    onClearRecents: () -> Unit
) {
    // left-to-right layout even when the phone language is Persian / RTL
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = BottomSpace.height + 4.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(Modifier.enterRise(0)) {
            Text("Play from link", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Text("MP4, HLS (.m3u8), DASH and more", color = Color.White.copy(0.7f))
        }

        Glass(Modifier.fillMaxWidth().enterRise(70), RoundedCornerShape(26.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = onUrlChange,
                    singleLine = true,
                    placeholder = { Text("https://…/video.m3u8", color = Color.White.copy(0.4f), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { onPlayLink(url) }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedBorderColor = Purple, unfocusedBorderColor = Color.White.copy(0.3f),
                        cursorColor = Purple
                    )
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlassChip(onPaste, label = "Paste")
                    GradientButton("Play link", Icons.Rounded.PlayArrow, { onPlayLink(url) }, Modifier.weight(1f))
                }
            }
        }

        if (recents.isNotEmpty()) {
            Row(Modifier.enterRise(140), verticalAlignment = Alignment.CenterVertically) {
                Text("Recent links", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                GlassChip(onClearRecents, label = "Clear")
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                recents.forEachIndexed { idx, link ->
                    val src = remember { MutableInteractionSource() }
                    Glass(
                        Modifier.fillMaxWidth().enterRise(200 + 50 * idx.coerceAtMost(5), 16).pressScale(src, 0.97f).clickable(
                            interactionSource = src, indication = null
                        ) { onPlayLink(link) },
                        RoundedCornerShape(18.dp)
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Link, null, tint = Purple, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(link, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                        }
                    }
                }
            }
        }

    }
    }
}

// ---------------------------------------------------------------- bottom bar + dialog

/** The last watched video, floating above the tabs: name and how far it was watched. */
@Composable
private fun LastWatchedBubble(
    v: DeviceVideo, watchedMs: Long, onClose: () -> Unit,
    onNext: (() -> Unit)?, onClick: () -> Unit
) {
    val src = remember { MutableInteractionSource() }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth().pressScale(src, 0.96f)
                .clip(RoundedCornerShape(22.dp))
                .background(PanelBg)
                .border(1.dp, GlassBorder, RoundedCornerShape(22.dp))
                .clickable(interactionSource = src, indication = null, onClick = onClick)
                .padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            VideoThumb(v, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    cleanTitle(v.name), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                val frac = if (v.durationMs > 0) (watchedMs.toFloat() / v.durationMs).coerceIn(0f, 1f) else 0f
                Box(
                    Modifier.padding(vertical = 6.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50))
                        .background(Color.White.copy(0.18f))
                ) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(frac).clip(RoundedCornerShape(50)).background(Purple))
                }
                Text("${fmtTime(watchedMs)} / ${fmtTime(v.durationMs)}", color = Color.White.copy(0.7f), fontSize = 12.sp)
            }
            Spacer(Modifier.width(6.dp))
            BubbleButton(Icons.Rounded.PlayArrow, "Play", onClick, 32.dp)
            BubbleButton(Icons.Rounded.SkipNext, "Next video", onNext, 30.dp)
            Icon(
                Icons.Rounded.Close, "Close", tint = Color.White.copy(0.7f),
                modifier = Modifier.clip(CircleShape).clickable(onClick = onClose).padding(6.dp).size(18.dp)
            )
          }
        }
    }
}

@Composable
private fun BubbleButton(icon: ImageVector, label: String, onClick: (() -> Unit)?, size: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(50))
            // a disabled button still swallows the tap, so it does not start the video
            .clickable { onClick?.invoke() },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, label, tint = Color.White.copy(if (onClick != null) 1f else 0.3f), modifier = Modifier.size(size))
    }
}

@Composable
private fun GlassNavBar(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    // solid, in the popup colour: nothing shows through
    Box(
        modifier.navigationBarsPadding().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 14.dp).fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(PanelBg)
            .border(1.dp, GlassBorder, RoundedCornerShape(50))
    ) {
        Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NavItem(Icons.Rounded.Folder, "Folders", selected == 0, { onSelect(0) }, Modifier.weight(1f))
            NavItem(PlaylistIcon, "Videos", selected == 1, { onSelect(1) }, Modifier.weight(1f))
            NavItem(Icons.Rounded.Link, "Link", selected == 2, { onSelect(2) }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun NavItem(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val a by animateFloatAsState(if (active) 1f else 0f, glideSpec(300), label = "nav")
    val iconScale by animateFloatAsState(if (active) 1.12f else 1f, pressSpec(), label = "navIcon")
    val src = remember { MutableInteractionSource() }
    Box(
        modifier.height(48.dp).pressScale(src, 0.93f).clip(RoundedCornerShape(50))
            .background(Purple.copy(alpha = a))
            .clickable(interactionSource = src, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.graphicsLayer { scaleX = iconScale; scaleY = iconScale })
            AnimatedVisibility(
                active,
                enter = expandHorizontally(enterSpec(340)) + fadeIn(enterSpec(260, 60)),
                exit = shrinkHorizontally(exitSpec(220)) + fadeOut(exitSpec(120))
            ) {
                Text(label, color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
internal fun GlassDialog(
    visible: Boolean, onDismiss: () -> Unit, bottomSheet: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(Modifier.fillMaxSize()) {
        Scrim(visible, onDismiss, 0.55f)
        if (bottomSheet) {
            // how far the finger has pulled the sheet down
            var drag by remember { mutableFloatStateOf(0f) }
            LaunchedEffect(visible) { if (visible) drag = 0f }
            val closeAt = with(LocalDensity.current) { 90.dp.toPx() }
            AnimatedVisibility(
                visible, Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically(enterSpec(340)) { it },
                exit = slideOutVertically(exitSpec(220)) { it }
            ) {
                PopupPanel(
                    Modifier.widthIn(max = 520.dp).fillMaxWidth()
                        .offset { IntOffset(0, drag.roundToInt()) }
                        .draggable(
                            rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) },
                            Orientation.Vertical,
                            onDragStopped = {
                                if (drag > closeAt) onDismiss()
                                else animate(drag, 0f) { value, _ -> drag = value }
                            }
                        )
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                    RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
                ) {
                    Column(
                        Modifier.navigationBarsPadding().padding(start = 22.dp, end = 22.dp, top = 10.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // grab handle
                        Box(
                            Modifier.align(Alignment.CenterHorizontally).size(40.dp, 4.dp)
                                .background(Color.White.copy(0.35f), CircleShape)
                        )
                        content()
                    }
                }
            }
        } else {
            PopIn(visible, Modifier.align(Alignment.Center)) {
                PopupPanel(
                    Modifier.padding(24.dp).widthIn(max = 420.dp).fillMaxWidth()
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                    RoundedCornerShape(28.dp)
                ) {
                    Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- video row

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VideoRow(
    v: DeviceVideo,
    index: Int,
    prefs: SharedPreferences,
    modifier: Modifier,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val tick = PlayerArgs.watchTick
    val done = remember(v.id, tick) { prefs.getBoolean("done_${v.uri}", false) }
    val frac = remember(v.id, done, tick) {
        when {
            done -> 1f
            v.durationMs > 0 -> (prefs.getLong(v.uri.toString(), 0L).toFloat() / v.durationMs).coerceIn(0f, 1f)
            else -> 0f
        }
    }
    val src = remember { MutableInteractionSource() }
    // a hold of 0.25 s starts selection (the system default is 0.4 s)
    val baseVc = LocalViewConfiguration.current
    val fastVc = remember(baseVc) {
        object : ViewConfiguration by baseVc {
            override val longPressTimeoutMillis: Long get() = 250L
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides fastVc) {
    Box(modifier) {
        Glass(
            Modifier.padding(vertical = 4.dp).fillMaxWidth()
                .then(if (selectionMode) Modifier else Modifier.pressScale(src, 0.97f))
                .combinedClickable(
                    interactionSource = src, indication = null, onClick = onClick,
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongClick()
                    }
                ),
            RoundedCornerShape(22.dp)
        ) {
            Column {
                Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // compact watch progress under the thumbnail
                    Column(Modifier.width(108.dp)) {
                        Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f).clip(RoundedCornerShape(12.dp))) {
                            VideoThumb(v, Modifier.fillMaxSize())
                            Text(
                                fmtTime(v.durationMs), color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, lineHeight = 9.sp,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp)
                                    .background(Color.Black.copy(0.65f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                        }
                        Row(Modifier.padding(top = 5.dp, start = 2.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(50))
                                    .background(Color.White.copy(0.15f))
                            ) {
                                Box(
                                    Modifier.fillMaxHeight().fillMaxWidth(frac).clip(RoundedCornerShape(50))
                                        .background(Purple)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                when {
                                    done -> "Watched"
                                    frac <= 0f -> "New"
                                    else -> "${(frac * 100).toInt()}%"
                                },
                                color = Color(0xFFB8BEC7),
                                fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1
                            )
                        }
                    }
                    Column(
                        Modifier.weight(1f).align(Alignment.CenterVertically),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            cleanTitle(v.name), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                        Text(fmtSize(v.size), color = Color(0xFFB8BEC7), fontSize = 11.sp)
                    }
                    if (selectionMode) {
                        Box(Modifier.size(32.dp).align(Alignment.CenterVertically), contentAlignment = Alignment.Center) {
                            Box(
                                Modifier.size(24.dp).clip(CircleShape).background(if (selected) Purple else Color.Transparent)
                                    .border(2.dp, if (selected) Purple else Color.White.copy(0.6f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                if (selected) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        }
                    } else {
                        val moreSrc = remember { MutableInteractionSource() }
                        Box(
                            Modifier.size(32.dp).align(Alignment.CenterVertically).pressScale(moreSrc, 0.8f).clip(CircleShape)
                                .clickable(interactionSource = moreSrc, indication = null, onClick = onMore),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.MoreVert, null, tint = Color.White.copy(0.85f))
                        }
                    }
                }
            }
        }
    }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun VideoThumb(v: DeviceVideo, modifier: Modifier) {
    // default system thumbnail, like other players
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(Thumbs.cache.get(v.id), v.id) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                Thumbs.gate.acquire()
                try { Thumbs.systemThumb(ctx, v) } finally { Thumbs.gate.release() }
            }?.also { Thumbs.cache.put(v.id, it) }
        }
    }
    Box(modifier.background(Color.White.copy(0.08f))) {
        bmp?.let {
            Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}
