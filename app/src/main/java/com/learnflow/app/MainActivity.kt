package com.learnflow.app

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.max

private const val PREFS = "learnflow_store"
private const val KEY_VIDEOS = "videos"
private const val KEY_FOLDERS = "folders"
private const val DAY = 86_400_000L
private const val DEFAULT_FOLDER = "未分类"
private const val FOLDER_ALL = "全部"
private const val MODE_REPEAT = "重播"
private const val MODE_AUTO_NEXT = "自动下一个"

data class LearningVideo(
    val uri: String,
    val title: String,
    val folder: String = DEFAULT_FOLDER,
    val fullViews: Int = 0,
    val lastViewed: Long = 0L,
    val dueAt: Long = 0L,
    val lastEffectiveAt: Long = 0L
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { LearnFlowApp() }
    }
}

@Composable
private fun LearnFlowApp() {
    val context = LocalContext.current
    val store = remember { VideoStore(context) }
    var videos by remember { mutableStateOf(store.load()) }
    var savedFolders by remember { mutableStateOf(store.loadFolders()) }
    var selectedFolder by remember { mutableStateOf(FOLDER_ALL) }
    var pendingFolder by remember { mutableStateOf(DEFAULT_FOLDER) }
    var showStats by remember { mutableStateOf(false) }
    var showManage by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf("智能混合") }
    var playMode by remember { mutableStateOf(MODE_REPEAT) }
    var autoLandscape by remember { mutableStateOf(false) }
    var chromeVisible by remember { mutableStateOf(true) }
    var showFolders by remember { mutableStateOf(false) }
    var openFolder by remember { mutableStateOf<String?>(null) }
    var playUri by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    var showNewFolder by remember { mutableStateOf(false) }

    val folders = remember(savedFolders, videos) {
        (savedFolders + videos.map { it.folder }).distinct()
            .filter { it.isNotBlank() }
            .sortedBy { it == DEFAULT_FOLDER }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val dest = pendingFolder
            val additions = uris.map { uri ->
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {}
                LearningVideo(uri = uri.toString(), title = queryDisplayName(context, uri), folder = dest)
            }
            videos = (videos + additions).distinctBy { it.uri }
            if (dest !in savedFolders) savedFolders = savedFolders + dest
            store.save(videos)
            store.saveFolders(savedFolders)
        }
    }

    val visible = remember(videos, selectedFolder) {
        if (selectedFolder == FOLDER_ALL) videos else videos.filter { it.folder == selectedFolder }
    }
    val feed = remember(visible, mode) { buildFeed(visible, mode) }

    val onDelete: (String) -> Unit = { uri ->
        videos = videos.filter { it.uri != uri }
        store.save(videos)
    }

    fun addFolder(name: String) {
        val n = name.trim()
        if (n.isEmpty() || n in folders) return
        savedFolders = savedFolders + n
        store.saveFolders(savedFolders)
    }

    fun renameFolder(old: String, new: String) {
        val n = new.trim()
        if (n.isEmpty() || n == old || n in folders) return
        videos = videos.map { if (it.folder == old) it.copy(folder = n) else it }
        savedFolders = savedFolders.map { if (it == old) n else it }
        store.save(videos)
        store.saveFolders(savedFolders)
        if (selectedFolder == old) selectedFolder = n
    }

    fun deleteFolder(f: String) {
        if (f == DEFAULT_FOLDER) return
        videos = videos.map { if (it.folder == f) it.copy(folder = DEFAULT_FOLDER) else it }
        savedFolders = savedFolders.filter { it != f }
        store.save(videos)
        store.saveFolders(savedFolders)
        if (selectedFolder == f) selectedFolder = FOLDER_ALL
    }

    fun playInFolder(uri: String, folder: String) {
        selectedFolder = folder
        openFolder = null
        playUri = uri
    }

    BackHandler(enabled = showSettings || showPicker || openFolder != null || showFolders || showManage || showStats) {
        when {
            showPicker -> showPicker = false
            showSettings -> showSettings = false
            openFolder != null -> openFolder = null
            showFolders -> showFolders = false
            showManage -> showManage = false
            showStats -> showStats = false
        }
    }

    val goHome = {
        showStats = false
        showManage = false
        showFolders = false
        openFolder = null
        showSettings = false
        showPicker = false
        chromeVisible = true
    }

    val view = LocalView.current
    LaunchedEffect(chromeVisible) {
        val window = (context as? Activity)?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, view)
        if (chromeVisible) controller.show(WindowInsetsCompat.Type.systemBars())
        else controller.hide(WindowInsetsCompat.Type.systemBars())
    }
    DisposableEffect(Unit) {
        onDispose {
            val window = (context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        background = Color(0xFF090D14), surface = Color(0xFF151C27),
        primary = Color(0xFF70B7FF), secondary = Color(0xFF62D6A4)
    )) {
        Scaffold(containerColor = Color(0xFF090D14), topBar = {
            if (chromeVisible) TopAppBarLite(
                count = visible.size,
                onHome = goHome,
                onImport = { showPicker = true },
                onStats = { showStats = true; chromeVisible = true },
                onManage = { showManage = true; chromeVisible = true },
                onFolders = { showFolders = true; chromeVisible = true },
                onSettings = { showSettings = true; chromeVisible = true }
            )
        }) { padding ->
            when {
                showStats -> StatsScreen(videos = videos, onBack = { showStats = false })
                showManage -> ManageScreen(
                    videos = videos, folders = folders, onDelete = onDelete,
                    onBack = { showManage = false }
                )
                showFolders -> FoldersScreen(
                    folders = folders,
                    counts = folders.associateWith { f -> videos.count { it.folder == f } },
                    onOpen = { openFolder = it },
                    onRename = { renameTarget = it },
                    onDelete = { deleteTarget = it },
                    onNew = { showNewFolder = true },
                    onBack = { showFolders = false }
                )
                openFolder != null -> FolderVideosScreen(
                    folder = openFolder!!,
                    videos = videos.filter { it.folder == openFolder },
                    onPlay = { uri -> playInFolder(uri, openFolder!!) },
                    onBack = { openFolder = null }
                )
                visible.isEmpty() -> EmptyScreen(
                    onImport = { showPicker = true }, modifier = Modifier.padding(padding)
                )
                else -> Column(if (chromeVisible) Modifier.padding(padding) else Modifier.fillMaxSize()) {
                    if (chromeVisible) FolderChipsRow(folders = folders, selected = selectedFolder, onSelect = { selectedFolder = it })
                    val playIndex = feed.indexOfFirst { it.uri == playUri }
                    VideoFeed(
                        videos = feed,
                        initialPage = if (playIndex >= 0) playIndex else 0,
                        onPageChanged = {},
                        onEffectiveView = { uri ->
                            val now = System.currentTimeMillis()
                            videos = videos.map { v ->
                                if (v.uri == uri && now - v.lastEffectiveAt > TimeUnit.MINUTES.toMillis(10)) {
                                    val nextCount = v.fullViews + 1
                                    v.copy(fullViews = nextCount, lastViewed = now, lastEffectiveAt = now, dueAt = now + intervalFor(nextCount))
                                } else v
                            }
                            store.save(videos)
                        },
                        playMode = playMode,
                        autoLandscape = autoLandscape,
                        chromeVisible = chromeVisible,
                        onToggleChrome = { chromeVisible = !chromeVisible },
                        modifier = Modifier.weight(1f).fillMaxSize()
                    )
                }
            }
        }
    }

    if (showSettings) {
        SettingsSheet(
            mode = mode, onMode = { mode = it },
            playMode = playMode, onPlayMode = { playMode = it },
            autoLandscape = autoLandscape, onAutoLandscape = { autoLandscape = it },
            onDismiss = { showSettings = false }
        )
    }

    if (showPicker) {
        FolderPickerDialog(
            folders = folders,
            initial = if (selectedFolder == FOLDER_ALL) DEFAULT_FOLDER else selectedFolder,
            onConfirm = { dest ->
                pendingFolder = dest
                showPicker = false
                picker.launch(arrayOf("video/*"))
            },
            onDismiss = { showPicker = false }
        )
    }

    if (showNewFolder) {
        NameDialog(
            title = "新建文件夹", initial = "",
            onConfirm = { addFolder(it); showNewFolder = false },
            onDismiss = { showNewFolder = false }
        )
    }

    if (renameTarget != null) {
        NameDialog(
            title = "重命名文件夹", initial = renameTarget!!,
            onConfirm = { renameFolder(renameTarget!!, it); renameTarget = null },
            onDismiss = { renameTarget = null }
        )
    }

    if (deleteTarget != null) {
        DeleteFolderDialog(
            folder = deleteTarget!!,
            count = videos.count { it.folder == deleteTarget },
            onConfirm = { deleteFolder(deleteTarget!!); deleteTarget = null },
            onDismiss = { deleteTarget = null }
        )
    }
}

@Composable
private fun TopAppBarLite(
    count: Int, onHome: () -> Unit, onImport: () -> Unit,
    onStats: () -> Unit, onManage: () -> Unit, onFolders: () -> Unit, onSettings: () -> Unit
) {
    val btnPad = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
    Row(Modifier.fillMaxWidth().background(Color(0xFF101722)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("LearnFlow", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("$count 个视频", color = Color.LightGray, fontSize = 10.sp)
        }
        TextButton(onClick = onHome, contentPadding = btnPad) { Text("视频", fontSize = 12.sp) }
        TextButton(onClick = onFolders, contentPadding = btnPad) { Text("文件夹", fontSize = 12.sp) }
        TextButton(onClick = onManage, contentPadding = btnPad) { Text("管理", fontSize = 12.sp) }
        TextButton(onClick = onStats, contentPadding = btnPad) { Text("统计", fontSize = 12.sp) }
        TextButton(onClick = onSettings, contentPadding = btnPad) { Text("设置", fontSize = 12.sp) }
        Button(onClick = onImport, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("导入", fontSize = 12.sp) }
    }
}

@Composable
private fun FolderChipsRow(folders: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(selected = selected == FOLDER_ALL, onClick = { onSelect(FOLDER_ALL) }, label = { Text(FOLDER_ALL, fontSize = 11.sp) })
        folders.forEach { f ->
            FilterChip(selected = selected == f, onClick = { onSelect(f) }, label = { Text(f, fontSize = 11.sp) })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(
    mode: String, onMode: (String) -> Unit,
    playMode: String, onPlayMode: (String) -> Unit,
    autoLandscape: Boolean, onAutoLandscape: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color(0xFF151C27)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            Text("设置", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))

            Text("播放方式", color = Color.LightGray, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = playMode == MODE_REPEAT, onClick = { onPlayMode(MODE_REPEAT) }, label = { Text("重播当前", fontSize = 11.sp) })
                FilterChip(selected = playMode == MODE_AUTO_NEXT, onClick = { onPlayMode(MODE_AUTO_NEXT) }, label = { Text("自动下一个", fontSize = 11.sp) })
            }
            Spacer(Modifier.height(16.dp))

            Text("刷流方式", color = Color.LightGray, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("智能混合", "新知识优先", "复习优先", "纯随机").forEach { item ->
                    FilterChip(selected = mode == item, onClick = { onMode(item) }, label = { Text(item, fontSize = 11.sp) })
                }
            }
            Spacer(Modifier.height(16.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("自动横屏", color = Color.White, fontSize = 15.sp)
                    Text("横屏视频加载后自动转横屏播放", color = Color.LightGray, fontSize = 11.sp)
                }
                Switch(checked = autoLandscape, onCheckedChange = onAutoLandscape)
            }
            Spacer(Modifier.height(20.dp))
            Text("点按面板外区域即可关闭，不影响正在播放的视频。", color = Color(0xFF8899AA), fontSize = 11.sp)
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun EmptyScreen(onImport: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("把你的学习视频变成私人刷流", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text("导入手机中的 MP4、MOV 或其他系统支持的视频，可按文件夹分类、只刷某一类。", color = Color.LightGray)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onImport) { Text("选择学习视频") }
    }
}

@Composable
private fun VideoFeed(
    videos: List<LearningVideo>, initialPage: Int, onPageChanged: (Int) -> Unit,
    onEffectiveView: (String) -> Unit, playMode: String,
    autoLandscape: Boolean, chromeVisible: Boolean, onToggleChrome: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pager = rememberPagerState(initialPage = initialPage.coerceIn(0, (videos.size - 1).coerceAtLeast(0)), pageCount = { videos.size })
    val context = LocalContext.current
    val activity = context as? Activity
    val player = remember { ExoPlayer.Builder(context).build() }
    val scope = rememberCoroutineScope()
    var countedUri by remember { mutableStateOf("") }
    var isPaused by remember { mutableStateOf(false) }
    var videoIsLandscape by remember { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }

    val enterLandscape = {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        fullscreen = true
    }
    val exitLandscape = {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        fullscreen = false
    }

    LaunchedEffect(playMode) {
        player.repeatMode = if (playMode == MODE_REPEAT) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    DisposableEffect(player, playMode, videos.size) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && videos.isNotEmpty() && playMode != MODE_REPEAT) {
                    scope.launch { pager.animateScrollToPage((pager.currentPage + 1) % videos.size) }
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(pager.currentPage, videos.getOrNull(pager.currentPage)?.uri) {
        val video = videos.getOrNull(pager.currentPage) ?: return@LaunchedEffect
        countedUri = ""
        player.stop()
        player.setMediaItem(MediaItem.fromUri(Uri.parse(video.uri)))
        player.prepare()
        player.playWhenReady = true
        isPaused = false
        onPageChanged(pager.currentPage)
    }
    LaunchedEffect(player, pager.currentPage) {
        while (true) {
            delay(1000)
            val duration = player.duration
            val position = player.currentPosition
            val vs = player.videoSize
            if (vs.width > 0 && vs.height > 0) {
                val land = vs.width >= vs.height
                videoIsLandscape = land
                if (autoLandscape) {
                    if (land && !fullscreen) enterLandscape()
                    else if (!land && fullscreen) exitLandscape()
                } else if (!land && fullscreen) exitLandscape()
            }
            val video = videos.getOrNull(pager.currentPage)
            if (video != null && duration > 0 && position.toFloat() / duration >= 0.80f && countedUri != video.uri) {
                countedUri = video.uri
                onEffectiveView(video.uri)
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            player.release()
        }
    }

    Box(modifier.fillMaxSize().background(Color.Black).clickable { onToggleChrome() }) {
        VerticalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 1) { index ->
            val video = videos[index]
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                if (index == pager.currentPage) {
                    AndroidView(
                        factory = { ctx -> PlayerView(ctx).apply { this.player = player; useController = false } },
                        update = { it.player = player },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if (chromeVisible && !fullscreen) {
                    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0x99000000)).padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(video.title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        val status = when {
                            video.fullViews == 0 -> "新知识 · 尚未观看"
                            video.dueAt <= System.currentTimeMillis() -> "待复习 · 已观看 ${video.fullViews} 次"
                            else -> "熟悉中 · 已观看 ${video.fullViews} 次 · 下次复习 ${daysLabel(video.dueAt)}"
                        }
                        Text(status, color = Color(0xFFB8C8D8), fontSize = 11.sp)
                    }
                }
                if (chromeVisible) {
                    Box(Modifier.fillMaxSize().padding(bottom = if (fullscreen) 0.dp else 100.dp), contentAlignment = Alignment.Center) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { if (player.isPlaying) { player.pause(); isPaused = true } else { player.play(); isPaused = false } }) {
                                Text(if (isPaused) "▶ 继续播放" else "Ⅱ 暂停", color = Color.White)
                            }
                            if (videoIsLandscape) {
                                TextButton(onClick = { if (fullscreen) exitLandscape() else enterLandscape() }) {
                                    Text(if (fullscreen) "退出横屏" else "横屏全屏", color = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ManageScreen(
    videos: List<LearningVideo>, folders: List<String>,
    onDelete: (String) -> Unit, onBack: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("管理视频", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("返回") }
        }
        Spacer(Modifier.height(12.dp))
        if (videos.isEmpty()) {
            Text("还没有视频", color = Color.LightGray)
        } else {
            LazyColumn {
                items(videos) { v ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(v.title, color = Color.White, fontSize = 15.sp, maxLines = 1)
                            Text("${v.folder} · 已看 ${v.fullViews} 次", color = Color.LightGray, fontSize = 11.sp)
                        }
                        TextButton(onClick = { onDelete(v.uri) }) { Text("删除", color = Color(0xFFFF6B6B)) }
                    }
                    HorizontalDivider(color = Color(0xFF263243))
                }
            }
        }
    }
}

@Composable
private fun FoldersScreen(
    folders: List<String>,
    counts: Map<String, Int>,
    onOpen: (String) -> Unit,
    onRename: (String) -> Unit,
    onDelete: (String) -> Unit,
    onNew: () -> Unit,
    onBack: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("文件夹 · 共 ${folders.size} 个", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onNew) { Text("新建") }
            TextButton(onClick = onBack) { Text("返回") }
        }
        Spacer(Modifier.height(12.dp))
        if (folders.isEmpty()) {
            Text("还没有文件夹", color = Color.LightGray)
        } else {
            LazyColumn {
                items(folders) { f ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(f, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text("${counts[f] ?: 0} 个视频", color = Color.LightGray, fontSize = 11.sp)
                        }
                        TextButton(onClick = { onOpen(f) }) { Text("打开", fontSize = 12.sp) }
                        if (f != DEFAULT_FOLDER) {
                            TextButton(onClick = { onRename(f) }) { Text("重命名", fontSize = 12.sp) }
                            TextButton(onClick = { onDelete(f) }) { Text("删除", fontSize = 12.sp, color = Color(0xFFFF6B6B)) }
                        }
                    }
                    HorizontalDivider(color = Color(0xFF263243))
                }
            }
        }
    }
}

@Composable
private fun FolderVideosScreen(
    folder: String,
    videos: List<LearningVideo>,
    onPlay: (String) -> Unit,
    onBack: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(folder, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("${videos.size} 个视频", color = Color.LightGray, fontSize = 12.sp)
            TextButton(onClick = onBack) { Text("返回") }
        }
        Spacer(Modifier.height(12.dp))
        if (videos.isEmpty()) {
            Text("该文件夹还没有视频", color = Color.LightGray)
        } else {
            LazyColumn {
                items(videos) { v ->
                    Row(Modifier.fillMaxWidth().clickable { onPlay(v.uri) }.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(v.title, color = Color.White, fontSize = 15.sp, maxLines = 1)
                            Text("已看 ${v.fullViews} 次", color = Color.LightGray, fontSize = 11.sp)
                        }
                        Text("播放", color = Color(0xFF70B7FF), fontSize = 13.sp)
                    }
                    HorizontalDivider(color = Color(0xFF263243))
                }
            }
        }
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("名称") }) },
        confirmButton = { TextButton(onClick = { onConfirm(name) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun DeleteFolderDialog(folder: String, count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除文件夹") },
        text = { Text("将删除文件夹「$folder」，其中的 $count 个视频会移到「$DEFAULT_FOLDER」，不会被删除。") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("删除", color = Color(0xFFFF6B6B)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun FolderPickerDialog(
    folders: List<String>, initial: String,
    onConfirm: (String) -> Unit, onDismiss: () -> Unit
) {
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择导入到哪个文件夹") },
        text = {
            Column {
                folders.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = f == initial, onClick = { onConfirm(f) })
                        Text(f, color = Color.White)
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = newName, onValueChange = { newName = it },
                    label = { Text("新建文件夹名称") }, singleLine = true
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val name = newName.trim()
                if (name.isNotEmpty()) onConfirm(name) else onDismiss()
            }) { Text("新建并导入") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun StatsScreen(videos: List<LearningVideo>, onBack: () -> Unit) {
    val now = System.currentTimeMillis()
    val newCount = videos.count { it.fullViews == 0 }
    val dueCount = videos.count { it.fullViews > 0 && it.dueAt <= now }
    val stableCount = videos.count { it.fullViews >= 5 && it.dueAt > now }
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("学习统计", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("返回") }
        }
        Spacer(Modifier.height(18.dp))
        StatLine("视频总数", videos.size.toString())
        StatLine("文件夹数", videos.map { it.folder }.distinct().size.toString())
        StatLine("新知识", newCount.toString())
        StatLine("待复习", dueCount.toString())
        StatLine("熟悉中", stableCount.toString())
        StatLine("有效观看累计", videos.sumOf { it.fullViews }.toString())
        Spacer(Modifier.height(16.dp))
        Text("说明：熟悉度仅根据有效观看次数和时间间隔估算，不代表真实知识掌握。", color = Color.LightGray, fontSize = 12.sp)
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Color.LightGray)
        Text(value, color = Color.White, fontWeight = FontWeight.Bold)
    }
    HorizontalDivider(color = Color(0xFF263243))
}

private class VideoStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): List<LearningVideo> {
        return try {
            val array = JSONArray(prefs.getString(KEY_VIDEOS, "[]"))
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                LearningVideo(
                    uri = o.getString("uri"),
                    title = o.optString("title", "学习视频"),
                    folder = o.optString("folder", DEFAULT_FOLDER),
                    fullViews = o.optInt("fullViews"),
                    lastViewed = o.optLong("lastViewed"),
                    dueAt = o.optLong("dueAt"),
                    lastEffectiveAt = o.optLong("lastEffectiveAt")
                )
            }
        } catch (_: Exception) { emptyList() }
    }

    fun loadFolders(): List<String> {
        return try {
            val array = JSONArray(prefs.getString(KEY_FOLDERS, "[]"))
            (0 until array.length()).map { array.getString(it) }
        } catch (_: Exception) { emptyList() }
    }

    fun save(videos: List<LearningVideo>) {
        val array = JSONArray()
        videos.forEach { v ->
            array.put(JSONObject()
                .put("uri", v.uri).put("title", v.title).put("folder", v.folder)
                .put("fullViews", v.fullViews).put("lastViewed", v.lastViewed)
                .put("dueAt", v.dueAt).put("lastEffectiveAt", v.lastEffectiveAt))
        }
        prefs.edit().putString(KEY_VIDEOS, array.toString()).apply()
    }

    fun saveFolders(folders: List<String>) {
        val array = JSONArray()
        folders.forEach { array.put(it) }
        prefs.edit().putString(KEY_FOLDERS, array.toString()).apply()
    }
}

private fun buildFeed(videos: List<LearningVideo>, mode: String): List<LearningVideo> {
    if (mode == "纯随机") return videos.shuffled()
    val now = System.currentTimeMillis()
    val newItems = videos.filter { it.fullViews == 0 }.shuffled()
    val reviewed = videos.filter { it.fullViews > 0 }.sortedByDescending { priority(it, now) }
    val mixed = mutableListOf<LearningVideo>()
    var n = 0; var r = 0
    while (n < newItems.size || r < reviewed.size) {
        when (mode) {
            "新知识优先" -> { if (n < newItems.size) mixed += newItems[n++] else if (r < reviewed.size) mixed += reviewed[r++] }
            "复习优先" -> { if (r < reviewed.size) mixed += reviewed[r++] else if (n < newItems.size) mixed += newItems[n++] }
            else -> {
                if (n < newItems.size && (r >= reviewed.size || mixed.count { it.fullViews == 0 } < (mixed.size + 1) * 0.4)) mixed += newItems[n++]
                else if (r < reviewed.size) mixed += reviewed[r++]
                else if (n < newItems.size) mixed += newItems[n++]
            }
        }
    }
    return mixed
}

private fun priority(v: LearningVideo, now: Long): Double {
    val overdue = if (v.dueAt == 0L) 1.0 else ((now - v.dueAt).toDouble() / (60.0 * DAY)).coerceIn(0.0, 1.0)
    val elapsed = if (v.lastViewed == 0L) 1.0 else ((now - v.lastViewed).toDouble() / (60.0 * DAY)).coerceIn(0.0, 1.0)
    val familiarity = (v.fullViews / 8.0).coerceIn(0.0, 1.0)
    return overdue * 0.55 + elapsed * 0.30 + (1.0 - familiarity) * 0.15
}

private fun intervalFor(views: Int): Long = when (views) {
    1 -> TimeUnit.HOURS.toMillis(1)
    2 -> 1 * DAY
    3 -> 3 * DAY
    4 -> 7 * DAY
    5 -> 15 * DAY
    6 -> 30 * DAY
    else -> 60 * DAY
}

private fun daysLabel(dueAt: Long): String {
    val remaining = max(0L, dueAt - System.currentTimeMillis())
    val days = TimeUnit.MILLISECONDS.toDays(remaining)
    return if (days == 0L) "今天" else "$days 天后"
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    val projection = arrayOf(android.provider.OpenableColumns.DISPLAY_NAME)
    return try {
        context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else "学习视频"
        } ?: "学习视频"
    } catch (_: Exception) { "学习视频" }
}
