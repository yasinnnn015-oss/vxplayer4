package com.example.glassplayer

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Kept outside the composition, so coming back from the player returns to the same tab and folder. */
object FolderNav {
    var page = 1   // 0 folders, 1 videos, 2 link
    var open by mutableStateOf<String?>(null)
    var list = LazyListState()   // scroll position inside the open folder

    var videosList = LazyListState()   // scroll position of the main video list

    // also saved on disk, so closing the app from inside a folder comes back to it
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun restore(ctx: Context) {
        videosList = LazyListState(prefs(ctx).getInt("videos_index", 0), prefs(ctx).getInt("videos_offset", 0))
        val saved = prefs(ctx).getString("open_folder", null) ?: return
        open = saved
        page = 0
        list = LazyListState(prefs(ctx).getInt("folder_index", 0), prefs(ctx).getInt("folder_offset", 0))
    }

    fun saveScroll(ctx: Context) {
        prefs(ctx).edit()
            .putInt("videos_index", videosList.firstVisibleItemIndex)
            .putInt("videos_offset", videosList.firstVisibleItemScrollOffset)
            .putInt("folder_index", list.firstVisibleItemIndex)
            .putInt("folder_offset", list.firstVisibleItemScrollOffset)
            .apply()
    }

    /** A folder counts only while its tab is the one on screen. */
    fun save(ctx: Context, currentPage: Int) {
        prefs(ctx).edit().putString("open_folder", open.takeIf { currentPage == 0 }).apply()
    }
}

/** The folders made by hand: name -> video addresses. Deleting a folder never touches the videos. */
class FolderStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("folders", Context.MODE_PRIVATE)
    var folders by mutableStateOf(read())
        private set

    private fun read(): Map<String, Set<String>> =
        prefs.all.keys.associateWith { prefs.getStringSet(it, emptySet())!!.toSet() }

    fun save(name: String, ids: Set<String>) {
        prefs.edit().putStringSet(name, ids).apply()
        folders = read()
    }

    fun rename(old: String, new: String) {
        val ids = folders[old] ?: return
        prefs.edit().remove(old).putStringSet(new, ids).apply()
        folders = read()
    }

    fun delete(name: String) {
        prefs.edit().remove(name).apply()
        folders = read()
    }
}

/** Which folder popup is open. */
class FolderDialogState {
    var creating by mutableStateOf(false)
    var picking by mutableStateOf<String?>(null)
    var deleting by mutableStateOf<String?>(null)
    var renaming by mutableStateOf<String?>(null)
}

class VideoFolder(
    val key: String, val title: String, val videos: List<DeviceVideo>, val custom: Boolean
)

private val EPISODE_PATTERNS = listOf(
    Regex("""^(.*?)[ ._\-\[(]*s(\d{1,2})[ ._-]*e\d{1,3}""", RegexOption.IGNORE_CASE),   // Show.S01E02
    Regex("""^(.*?)[ ._-]+\d{1,2}x\d{2,3}(?!\d)""", RegexOption.IGNORE_CASE),            // Show 1x02
    Regex("""^(.*?)[ ._\-\[(]+(?:episode|ep|e|قسمت)[ ._-]*\d{1,4}(?![\da-z])""", RegexOption.IGNORE_CASE),
    Regex("""^(.*?) - \d{1,3}(?![\dp])""")                                               // Show - 05
)

/** The series a file name belongs to, or null when it doesn't look like an episode. */
private fun seriesName(fileName: String): String? {
    // Persian digits count as digits too
    val name = cleanTitle(fileName)
        .map { if (it in '۰'..'۹') '0' + (it - '۰') else it }.joinToString("")
        .replace(Regex("""^\[[^\]]*]\s*"""), "")
    val match = EPISODE_PATTERNS.firstNotNullOfOrNull { it.find(name) } ?: return null
    return match.groupValues[1]
        .replace(Regex("""[._\-]+"""), " ")
        .replace(Regex("""(?i)\b(season \d+|فصل \d+)"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim(' ', '(', '[')
        .takeIf { it.isNotEmpty() }
}

fun buildFolders(videos: List<DeviceVideo>, custom: Map<String, Set<String>>): List<VideoFolder> {
    val mine = custom.keys.sorted().map { name ->
        val ids = custom.getValue(name)
        VideoFolder("c:$name", name, videos.filter { it.uri.toString() in ids }.sortedWith(byName), true)
    }
    val series = videos.mapNotNull { v -> seriesName(v.name)?.let { it to v } }
        .groupBy({ it.first.lowercase() }, { it })
        .map { (key, list) ->
            val title = list.first().first.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
            VideoFolder("s:$key", title, list.map { it.second }.sortedWith(byName), false)
        }
        .sortedBy { it.title.lowercase() }
    // one folder per source; an episode from an unknown place stays in its series folder only
    val sources = videos
        .filter { it.source != "Downloads" || seriesName(it.name) == null }
        .groupBy { it.source }
        .map { (source, list) -> VideoFolder("a:$source", source, list.sortedWith(byName), false) }
        .sortedBy { it.title }
    // every folder in one list, by name, numbers counted by value
    return (mine + sources + series).sortedWith { x, y -> compareNames(x.title, y.title) }
}

@Composable
private fun FolderCard(title: String, subtitle: String, onClick: () -> Unit) {
    Glass(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(22.dp)).clickable(onClick = onClick), RoundedCornerShape(22.dp)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Folder, null, tint = Purple, modifier = Modifier.size(38.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = Color(0xFFB8BEC7), fontSize = 12.sp)
            }
        }
    }
}

@Composable
fun FoldersPage(
    videos: List<DeviceVideo>?,
    store: FolderStore,
    dialogs: FolderDialogState,
    active: Boolean,
    selecting: Boolean,
    loading: Boolean,
    openContent: @Composable (VideoFolder) -> Unit
) {
    val folders = remember(videos, store.folders) { buildFolders(videos ?: emptyList(), store.folders) }
    val open = folders.firstOrNull { it.key == FolderNav.open }
    // while selecting, the back button leaves the selection first
    BackHandler(enabled = active && open != null && !selecting) { FolderNav.open = null }

    // hoisted, so coming out of a folder shows the list where it was left
    val foldersScroll = rememberLazyListState()
    // videos not read yet: wait, so the folder list doesn't flash before the saved folder
    if (loading && FolderNav.open != null) return

    // going in slides from the right, coming out slides back from the left
    AnimatedContent(
        targetState = open,
        contentKey = { it != null },
        transitionSpec = {
            val dir = if (targetState != null) 1 else -1
            (fadeIn(enterSpec(220, 50)) + slideInHorizontally(enterSpec(300)) { dir * it / 5 }) togetherWith
                (fadeOut(exitSpec(110)) + slideOutHorizontally(exitSpec(160)) { -dir * it / 8 })
        },
        modifier = Modifier.fillMaxSize(),
        label = "folderOpen"
    ) { folder ->
        if (folder != null) {
            openContent(folder)
        } else {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Folders", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                GlassChip({ dialogs.creating = true }, label = "+ New folder")
            }
            LazyColumn(
                state = foldersScroll,
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = BottomSpace.height + 4.dp)
            ) {
                if (folders.isEmpty()) item(key = "empty") {
                    Text("No videos found yet. You can make your own folder.", color = Color(0xFFB8BEC7))
                }
                items(folders, key = { it.key }) { f ->
                    FolderCard(f.title, "${f.videos.size} videos") {
                        FolderNav.list = LazyListState()
                        FolderNav.open = f.key
                    }
                }
            }
            }
        }
    }
}

/** The new-folder, choose-videos and delete-folder popups; drawn above the bottom bar. */
@Composable
fun FolderDialogs(videos: List<DeviceVideo>?, store: FolderStore, state: FolderDialogState) {
    var name by remember { mutableStateOf("") }
    var lastPick by remember { mutableStateOf("") }   // stays filled while the popup fades out
    state.picking?.let { lastPick = it }
    var newName by remember { mutableStateOf("") }
    var lastRename by remember { mutableStateOf("") }
    state.renaming?.let {
        if (it != lastRename) lastRename = it
    }
    LaunchedEffect(state.renaming) { state.renaming?.let { newName = it } }
    BackHandler(enabled = state.creating || state.picking != null || state.deleting != null || state.renaming != null) {
        state.creating = false; state.picking = null; state.deleting = null; state.renaming = null
    }

    GlassDialog(visible = state.renaming != null, onDismiss = { state.renaming = null }) {
        Text("Rename folder", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(
            value = newName, onValueChange = { newName = it }, singleLine = true,
            shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                focusedBorderColor = Purple, unfocusedBorderColor = Color.White.copy(0.3f), cursorColor = Purple
            )
        )
        val clean = newName.trim()
        val taken = clean != lastRename && clean in store.folders
        if (taken && state.renaming != null) Text("A folder with this name exists", color = Color(0xFFB8BEC7), fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            GlassChip({ state.renaming = null }, Modifier.width(120.dp).height(52.dp), label = "Cancel")
            GradientButton("Save", null, {
                val old = state.renaming
                if (old != null && clean.isNotEmpty() && !taken) {
                    if (clean != old) {
                        store.rename(old, clean)
                        FolderNav.open = "c:$clean"
                    }
                    state.renaming = null
                }
            }, Modifier.width(120.dp))
        }
    }

    GlassDialog(visible = state.creating, onDismiss = { state.creating = false }) {
        Text("New folder", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(
            value = name, onValueChange = { name = it }, singleLine = true,
            shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                focusedBorderColor = Purple, unfocusedBorderColor = Color.White.copy(0.3f), cursorColor = Purple
            )
        )
        val clean = name.trim()
        if (clean in store.folders) Text("A folder with this name exists", color = Color(0xFFB8BEC7), fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            GlassChip({ state.creating = false }, Modifier.width(120.dp).height(52.dp), label = "Cancel")
            GradientButton("Create", null, {
                if (clean.isNotEmpty() && clean !in store.folders) {
                    store.save(clean, emptySet())
                    state.creating = false
                    name = ""
                    FolderNav.open = "c:$clean"
                    state.picking = clean
                }
            }, Modifier.width(120.dp))
        }
    }

    GlassDialog(visible = state.picking != null, onDismiss = { state.picking = null }) {
        val folder = lastPick
        var chosen by remember(folder, state.picking != null) { mutableStateOf(emptySet<String>()) }
        val inside = remember(folder, state.picking != null) { store.folders[folder] ?: emptySet() }
        Text("Add videos", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        LazyColumn(Modifier.heightIn(max = 360.dp)) {
            itemsIndexed((videos ?: emptyList()).filter { it.uri.toString() !in inside }.sortedWith(byName), key = { _, v -> v.id }) { i, v ->
                val id = v.uri.toString()
                val on = id in chosen
                // the very same row as the playlist on the playback screen
                GlassOptionRow("${i + 1}. ${cleanTitle(v.name)}", on, { chosen = if (on) chosen - id else chosen + id })
            }
        }
        GradientButton("Save", null, {
            store.save(folder, (store.folders[folder] ?: emptySet()) + chosen)
            state.picking = null
        }, Modifier.fillMaxWidth())
    }

    GlassDialog(visible = state.deleting != null, onDismiss = { state.deleting = null }) {
        Text("Delete this folder?", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("The videos stay on your phone.", color = Color(0xFFB8BEC7), fontSize = 13.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            GlassChip({ state.deleting = null }, Modifier.width(120.dp).height(52.dp), label = "Cancel")
            GradientButton("Delete", null, {
                state.deleting?.let { store.delete(it) }
                state.deleting = null
                FolderNav.open = null
            }, Modifier.width(120.dp))
        }
    }
}
