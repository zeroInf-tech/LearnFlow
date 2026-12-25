package com.learnflow.app

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
private const val DAY = 86_400_000L

 data class LearningVideo(
    val uri: String,
    val title: String,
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
    var page by remember { mutableIntStateOf(0) }
    var showStats by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf("智能混合") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val additions = uris.map { uri ->
                try { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                LearningVideo(uri.toString(), queryDisplayName(context, uri))
            }
            videos = (videos + additions).distinctBy { it.uri }
            store.save(videos)
            page = 0
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        background = Color(0xFF090D14), surface = Color(0xFF151C27),
        primary = Color(0xFF70B7FF), secondary = Color(0xFF62D6A4)
    )) {
        Scaffold(containerColor = Color(0xFF090D14), topBar = {
            TopAppBarLite(
                count = videos.size,
                onImport = { picker.launch(arrayOf("video/*")) },
                onStats = { showStats = !showStats }
            )
        }) { padding ->
            if (showStats) {
                StatsScreen(videos = videos, onBack = { showStats = false })
            } else if (videos.isEmpty()) {
                EmptyScreen(onImport = { picker.launch(arrayOf("video/*")) }, modifier = Modifier.padding(padding))
            } else {
                val feed = remember(videos, mode) { buildFeed(videos, mode) }
                if (feed.isEmpty()) EmptyScreen(onImport = { picker.launch(arrayOf("video/*")) })
                else VideoFeed(
                    videos = feed,
                    initialPage = page.coerceIn(0, feed.lastIndex),
                    onPageChanged = { page = it },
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
                    modifier = Modifier.padding(padding)
                )
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("刷流模式", color = Color.LightGray, fontSize = 12.sp)
                        listOf("智能混合", "新知识优先", "复习优先", "纯随机").forEach { item ->
                            FilterChip(selected = mode == item, onClick = { mode = item }, label = { Text(item, fontSize = 11.sp) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopAppBarLite(count: Int, onImport: () -> Unit, onStats: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(Color(0xFF101722)).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("LearnFlow", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("私人学习视频流 · $count 个视频", color = Color.LightGray, fontSize = 11.sp)
        }
        TextButton(onClick = onStats) { Text("统计") }
        Button(onClick = onImport, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) { Text("导入视频") }
    }
}

@Composable
private fun EmptyScreen(onImport: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("把你的学习视频变成私人刷流", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text("导入手机中的 MP4、MOV 或其他系统支持的视频。LearnFlow 会在本机记录观看行为并安排复习。", color = Color.LightGray)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onImport) { Text("选择学习视频") }
    }
}

@Composable
private fun VideoFeed(
    videos: List<LearningVideo>, initialPage: Int, onPageChanged: (Int) -> Unit,
    onEffectiveView: (String) -> Unit, modifier: Modifier = Modifier
) {
    val pager = rememberPagerState(initialPage = initialPage, pageCount = { videos.size })
    val context = LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }
    val scope = rememberCoroutineScope()
    var countedUri by remember { mutableStateOf("") }
    var isPaused by remember { mutableStateOf(false) }

    DisposableEffect(player, pager, videos.size) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && videos.isNotEmpty()) {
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
            val video = videos.getOrNull(pager.currentPage)
            if (video != null && duration > 0 && position.toFloat() / duration >= 0.80f && countedUri != video.uri) {
                countedUri = video.uri
                onEffectiveView(video.uri)
            }
        }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }

    Box(modifier.fillMaxSize().background(Color.Black)) {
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
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0x99000000)).padding(18.dp)) {
                    Text(video.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    val status = when {
                        video.fullViews == 0 -> "新知识 · 尚未观看"
                        video.dueAt <= System.currentTimeMillis() -> "待复习 · 已观看 ${video.fullViews} 次"
                        else -> "熟悉中 · 已观看 ${video.fullViews} 次 · 下次复习 ${daysLabel(video.dueAt)}"
                    }
                    Text(status, color = Color(0xFFB8C8D8), fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("上滑下一个 · 下滑上一个 · 点按暂停/继续", color = Color.LightGray, fontSize = 11.sp)
                }
                Box(Modifier.fillMaxSize().padding(bottom = 100.dp), contentAlignment = Alignment.Center) {
                    TextButton(onClick = { if (player.isPlaying) { player.pause(); isPaused = true } else { player.play(); isPaused = false } }) {
                        Text(if (isPaused) "▶ 继续播放" else "Ⅱ 暂停", color = Color.White)
                    }
                }
            }
        }
    }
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
                LearningVideo(o.getString("uri"), o.optString("title", "学习视频"), o.optInt("fullViews"), o.optLong("lastViewed"), o.optLong("dueAt"), o.optLong("lastEffectiveAt"))
            }
        } catch (_: Exception) { emptyList() }
    }
    fun save(videos: List<LearningVideo>) {
        val array = JSONArray()
        videos.forEach { v -> array.put(JSONObject().put("uri", v.uri).put("title", v.title).put("fullViews", v.fullViews).put("lastViewed", v.lastViewed).put("dueAt", v.dueAt).put("lastEffectiveAt", v.lastEffectiveAt)) }
        prefs.edit().putString(KEY_VIDEOS, array.toString()).apply()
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
                // User setting: 40% new knowledge, 60% review, while either pool remains.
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
