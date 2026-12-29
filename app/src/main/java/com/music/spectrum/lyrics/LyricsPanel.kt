package com.music.spectrum.lyrics

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val LyrBg = Color(0xE6081219)
private val LyrAccent = Color(0xFF42F0FF)
private val LyrText = Color(0xF2FFFFFF)
private val LyrDim = Color(0x80CFE9F5)
private val LyrDivider = Color(0x26B8ECFF)

/**
 * 歌词层：叠在主界面下方的半透明面板，跟着播放进度走。
 * 没有歌词时给出三个动作：联网配词、导入 .lrc、手动粘贴。
 */
@Composable
fun LyricsPanel(
    visible: Boolean,
    trackTitle: String,
    lines: List<LyricsStore.Line>,
    positionMs: Long,
    statusText: String?,
    onFetchOnline: () -> Unit,
    onImportFile: () -> Unit,
    onPaste: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    val index = LyricsStore.indexAt(lines, positionMs)
    val listState = rememberLazyListState()

    LaunchedEffect(index, lines.size) {
        if (index >= 0) {
            runCatching { listState.animateScrollToItem((index - 2).coerceAtLeast(0)) }
        }
    }

    Column(
        modifier = modifier
            .heightIn(min = 150.dp, max = 230.dp)
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .background(LyrBg)
            .border(0.8.dp, LyrDivider, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (trackTitle.isBlank()) "歌词" else trackTitle,
                    color = LyrText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                if (!statusText.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(statusText, color = LyrDim, fontSize = 11.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LyrMiniButton("联网配词", onFetchOnline)
                LyrMiniButton("导入", onImportFile)
                LyrMiniButton("粘贴", onPaste)
                LyrMiniButton("关闭", onClose)
            }
        }
        Spacer(Modifier.height(8.dp))

        if (lines.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(110.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = "暂无歌词。可以点“联网配词”自动找，或导入/粘贴同款 .lrc 文本。",
                    color = LyrDim,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            }
        } else {
            LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().height(170.dp)) {
                itemsIndexed(lines) { i, line ->
                    val active = i == index
                    Text(
                        text = line.text,
                        color = if (active) LyrAccent else LyrDim,
                        fontSize = if (active) 15.sp else 12.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(vertical = 3.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LyrMiniButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(Color(0x1FFFFFFF))
            .border(0.8.dp, LyrDivider, RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = LyrText, fontSize = 11.5.sp)
    }
}

/** 手动粘贴歌词：把 LRC 文本贴进来即可，自动按时间轴对齐 */
@Composable
fun LyricsPasteDialog(
    visible: Boolean,
    initialText: String = "",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!visible) return
    var text by remember { mutableStateOf(initialText) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .heightIn(max = 520.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(LyrBg)
                .border(0.8.dp, LyrDivider, RoundedCornerShape(18.dp))
                .padding(18.dp),
        ) {
            Text("粘贴歌词", color = LyrText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "支持标准 LRC（[00:12.34]歌词）。不带时间轴的纯文本也能显示，只是不会逐行高亮。",
                color = LyrDim,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x1FFFFFFF))
                    .border(0.8.dp, LyrDivider, RoundedCornerShape(10.dp))
                    .padding(10.dp),
            ) {
                if (text.isEmpty()) {
                    Text("在这里粘贴歌词文本…", color = Color(0x66CFE9F5), fontSize = 12.5.sp)
                }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    textStyle = TextStyle(color = LyrText, fontSize = 12.5.sp, lineHeight = 19.sp),
                    cursorBrush = SolidColor(LyrAccent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(LyrAccent)
                        .clickable { onConfirm(text) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("保存并使用", color = Color(0xFF04222B), fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x1FFFFFFF))
                        .border(0.8.dp, LyrDivider, RoundedCornerShape(10.dp))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("取消", color = LyrText, fontSize = 13.5.sp)
                }
            }
        }
    }
}
