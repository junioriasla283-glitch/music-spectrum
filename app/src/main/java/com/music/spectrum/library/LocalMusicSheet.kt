package com.music.spectrum.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

private val SheetBg = Color(0xFA070F15)
private val SheetAccent = Color(0xFF42F0FF)
private val SheetText = Color(0xF2FFFFFF)
private val SheetSub = Color(0xB3CFE9F5)
private val SheetDivider = Color(0x26B8ECFF)

/**
 * 本地音乐选择面板：
 * - 靠下、偏窄的单手面板，右上角大号关闭键；
 * - 顶部三个入口 + 列表上方“添加新的音乐”常驻行；
 * - 中间搜索框（歌名/歌手/专辑/目录，空格分词全命中）；
 * - 已扫描列表可上下滑动，点一首直接播，长按从列表移除（不删文件）；
 * - “已过滤 N 个”可点开，逐个恢复或一键全部恢复。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LocalMusicSheet(
    visible: Boolean,
    playingUri: String?,
    onPickFolder: () -> Unit,
    onPickFiles: () -> Unit,
    onScanLibrary: () -> Unit,
    onPlay: (MusicTrack) -> Unit,
    onRemove: (MusicTrack) -> Unit,
    onDismiss: () -> Unit,
    onRestoreFiltered: (MusicLibrary.FilteredItem) -> Unit = {},
    onRestoreAllFiltered: () -> Unit = {},
    onRelaxFilterRescan: () -> Unit = {},
) {
    if (!visible) return
    val all = MusicLibrary.tracks
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var showFiltered by remember { mutableStateOf(false) }
    val filtered = remember(all, query) { MusicLibrary.search(all, query) }
    val listState = rememberLazyListState()
    val hidden = MusicLibrary.filteredItems
    // 打开面板先顺手核对一遍文件还在不在（外面删了歌，列表不该还留着点不动的条目）
    LaunchedEffect(Unit) {
        MusicLibrary.pruneMissing(context, auto = true)
    }

    // 结算行只留 5 秒，避免一直占着面板
    LaunchedEffect(MusicLibrary.scanSummary) {
        if (MusicLibrary.scanSummary != null) {
            delay(5000L)
            MusicLibrary.clearScanSummary()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xB3000000))
                .imePadding()
                .clickable(onClick = onDismiss),
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth(0.62f)
                    .fillMaxHeight(0.80f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(SheetBg)
                    .border(0.9.dp, Color(0x4042F0FF), RoundedCornerShape(20.dp))
                    .clickable(enabled = false, onClick = {})
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                // 标题行
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (showFiltered) "已过滤" else "本地音乐",
                            color = SheetText,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(2.dp))
                        if (showFiltered) {
                            Text(
                                text = "共 ${hidden.size} 个被当成录音/短音频，可按需恢复",
                                color = SheetSub,
                                fontSize = 12.5.sp,
                            )
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "共 ${all.size} 首",
                                    color = SheetSub,
                                    fontSize = 12.5.sp,
                                )
                                if (MusicLibrary.hiddenCount > 0) {
                                    Text(
                                        text = " · 已过滤 ${MusicLibrary.hiddenCount} 个 ›",
                                        color = SheetAccent,
                                        fontSize = 12.5.sp,
                                        modifier = Modifier
                                            .clickable { showFiltered = true }
                                            .padding(vertical = 2.dp),
                                    )
                                }
                                val busy = MusicLibrary.pruning || MusicLibrary.scanning
                                Text(
                                    text = if (MusicLibrary.pruning) " · 核对中…" else " · ⟳ 刷新",
                                    color = if (busy) SheetSub else SheetAccent,
                                    fontSize = 12.5.sp,
                                    modifier = Modifier
                                        .clickable(enabled = !busy) { MusicLibrary.refresh(context) }
                                        .padding(vertical = 2.dp, horizontal = 2.dp),
                                )
                            }
                        }
                    }
                    // 大号关闭键
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color(0x26FFFFFF))
                            .border(1.dp, Color(0x55CFE9F5), CircleShape)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("✕", color = SheetText, fontSize = 19.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Spacer(Modifier.height(10.dp))

                if (showFiltered) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SheetPrimaryButton("← 回到列表", Modifier.weight(1f)) { showFiltered = false }
                        SheetMiniButton(
                            "全部恢复",
                            Modifier.weight(1f),
                            enabled = hidden.isNotEmpty(),
                        ) { onRestoreAllFiltered() }
                        SheetMiniButton("放宽到 60 秒重扫", Modifier.weight(1.4f)) { onRelaxFilterRescan() }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (hidden.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("没有被过滤的文件", color = SheetSub, fontSize = 13.sp)
                        }
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(hidden, key = { it.uri }) { item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .padding(horizontal = 8.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            item.title,
                                            color = SheetText,
                                            fontSize = 13.5.sp,
                                            maxLines = 1,
                                        )
                                        Text(
                                            text = "${MusicLibrary.formatDuration(item.durationMs)} · ${item.reason}",
                                            color = SheetSub,
                                            fontSize = 11.5.sp,
                                            maxLines = 1,
                                        )
                                    }
                                    SheetMiniButton("恢复", Modifier.width(64.dp)) { onRestoreFiltered(item) }
                                }
                            }
                        }
                    }
                } else {
                    // 三个入口（扫描中按钮置灰，防连点开多个任务）
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SheetPrimaryButton("＋ 添加文件夹", Modifier.weight(1f)) { onPickFolder() }
                        SheetMiniButton("＋ 添加文件", Modifier.weight(1f)) { onPickFiles() }
                        SheetMiniButton(
                            text = if (MusicLibrary.scanning) "扫描中…" else "扫描音乐库",
                            modifier = Modifier.weight(1f),
                            enabled = !MusicLibrary.scanning,
                        ) { onScanLibrary() }
                    }

                    if (MusicLibrary.scanning) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = if (MusicLibrary.scanTotal > 0) {
                                "正在扫描… ${MusicLibrary.scanScanned}/${MusicLibrary.scanTotal}"
                            } else {
                                "正在扫描… 已读到 ${MusicLibrary.scanScanned} 个音频"
                            },
                            color = SheetAccent,
                            fontSize = 12.5.sp,
                        )
                    } else {
                        val summary = MusicLibrary.scanSummary
                        if (!summary.isNullOrBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(summary, color = SheetAccent, fontSize = 12.5.sp)
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // 搜索框
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(Color(0x1FFFFFFF))
                            .border(0.8.dp, SheetDivider, RoundedCornerShape(11.dp))
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (query.isEmpty()) {
                            Text("搜索歌名 / 歌手 / 专辑 / 文件夹", color = Color(0x80CFE9F5), fontSize = 13.5.sp)
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(color = SheetText, fontSize = 14.sp),
                            cursorBrush = SolidColor(SheetAccent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (query.isNotEmpty()) {
                            Text(
                                "✕",
                                color = SheetSub,
                                fontSize = 14.sp,
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .clickable { query = "" }
                                    .padding(6.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // 列表上方常驻“添加新的音乐”
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(11.dp))
                            .background(Color(0x1A42F0FF))
                            .border(0.8.dp, Color(0x3342F0FF), RoundedCornerShape(11.dp))
                            .clickable { onPickFiles() }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("＋", color = SheetAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Text("添加新的音乐（可多选）", color = SheetAccent, fontSize = 13.5.sp)
                    }

                    Spacer(Modifier.height(6.dp))

                    if (filtered.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = if (all.isEmpty()) {
                                    "还没有音乐：点上方“添加文件夹”选一个音乐目录，或点“扫描音乐库”扫全机音频"
                                } else {
                                    "没有匹配“$query”的歌曲"
                                },
                                color = SheetSub,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                            )
                        }
                    } else {
                        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                            itemsIndexed(filtered, key = { _, item -> item.uri }) { index, track ->
                                val playing = track.uri == playingUri
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (playing) Color(0x2242F0FF) else Color.Transparent)
                                        .combinedClickable(
                                            onClick = { onPlay(track) },
                                            onLongClick = { onRemove(track) },
                                        )
                                        .padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = (index + 1).toString().padStart(2, '0'),
                                        color = if (playing) SheetAccent else Color(0x80CFE9F5),
                                        fontSize = 12.sp,
                                        modifier = Modifier.width(28.dp),
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = track.title,
                                            color = if (playing) SheetAccent else SheetText,
                                            fontSize = 14.5.sp,
                                            fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = buildString {
                                                append(track.artist)
                                                append(" · ")
                                                append(MusicLibrary.formatDuration(track.durationMs))
                                                if (track.folder.isNotBlank()) {
                                                    append(" · ")
                                                    append(track.folder)
                                                }
                                            },
                                            color = SheetSub,
                                            fontSize = 11.5.sp,
                                            maxLines = 1,
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (playing) "播放中" else "▶",
                                        color = if (playing) SheetAccent else SheetSub,
                                        fontSize = 12.5.sp,
                                    )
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
private fun SheetPrimaryButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(Color(0xFF2EC9E4))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Color(0xFF04222B), fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SheetMiniButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(if (enabled) Color(0x1FFFFFFF) else Color(0x0DFFFFFF))
            .border(0.8.dp, if (enabled) SheetDivider else Color(0x1AB8ECFF), RoundedCornerShape(11.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (enabled) SheetText else Color(0x59CFE9F5),
            fontSize = 13.sp,
            maxLines = 1,
        )
    }
}
