package com.music.spectrum

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 首次启动新手引导：界面 / 手势 / 音源 / 配色与效果，共 4 页。
 * 视觉与设置面板同一套亚克力语汇。
 *
 * @param onClose 参数为“以后不再自动弹出”勾选结果；是否持久化由调用方决定。
 */
@Composable
fun OnboardingGuide(onClose: (dontShowAgain: Boolean) -> Unit) {
    var page by remember { mutableIntStateOf(0) }
    var dontShowAgain by remember { mutableStateOf(true) }
    val pageCount = 4

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xCC020407))
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
            ) { /* 点遮罩不关闭，避免误触跳过引导 */ },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.90f)
                .fillMaxHeight(0.96f)
                .clip(RoundedCornerShape(22.dp))
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(Color(0xF2101A24), Color(0xEC0E1722)),
                    ),
                )
                .border(0.9.dp, Color(0x52B8ECFF), RoundedCornerShape(22.dp))
                .padding(horizontal = 30.dp, vertical = 20.dp),
        ) {
            // 顶部标题
            Text(
                text = "新手引导 ${page + 1} / $pageCount",
                color = AccentCyan,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = when (page) {
                    0 -> "先认识一下界面"
                    1 -> "手势怎么用"
                    2 -> "先选一个音源"
                    else -> "配色和效果随便换"
                },
                color = Color(0xF2FFFFFF),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = when (page) {
                    0 -> "常用的东西都在屏幕边缘和底部那一栏"
                    1 -> "滑哪儿、滑出什么效果，这里说清楚"
                    2 -> "没声音不一定是坏了，多半是音源没选对"
                    else -> "底部胶囊和设置里都能换，即时生效"
                },
                color = Color(0x9EFFFFFF),
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(12.dp))

            // 内容区
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                AnimatedContent(
                    targetState = page,
                    transitionSpec = {
                        (fadeIn() + slideInHorizontally { it / 10 }) togetherWith
                            (fadeOut() + slideOutHorizontally { -it / 10 })
                    },
                    label = "guidePage",
                ) { p ->
                    when (p) {
                        0 -> PageInterface()
                        1 -> PageGestures()
                        2 -> PageSources()
                        else -> PageStyles()
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 底部：勾选 + 指示点 + 按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { dontShowAgain = !dontShowAgain }
                        .padding(end = 6.dp),
                ) {
                    Checkbox(
                        checked = dontShowAgain,
                        onCheckedChange = { dontShowAgain = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = AccentCyan,
                            checkmarkColor = Color(0xFF06222B),
                            uncheckedColor = Color(0x66CCF6FF),
                        ),
                        modifier = Modifier.size(38.dp),
                    )
                    Text(
                        text = "不再自动弹出（设置 → 系统里可再看）",
                        color = Color(0x99FFFFFF),
                        fontSize = 12.sp,
                    )
                }

                Spacer(Modifier.weight(1f))

                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    repeat(pageCount) { i ->
                        Box(
                            modifier = Modifier
                                .padding(vertical = 6.dp)
                                .then(
                                    if (i == page) {
                                        Modifier
                                            .width(22.dp)
                                            .height(8.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(AccentCyan)
                                    } else {
                                        Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(Color(0x40FFFFFF))
                                    },
                                ),
                        )
                    }
                }

                Spacer(Modifier.width(18.dp))

                if (page > 0) {
                    GuideButton("上一步", primary = false) { page-- }
                    Spacer(Modifier.width(10.dp))
                }
                if (page < pageCount - 1) {
                    GuideButton("下一步", primary = true) { page++ }
                    Spacer(Modifier.width(10.dp))
                }
                GuideButton(
                    if (page == pageCount - 1) "开始使用" else "跳过",
                    primary = page == pageCount - 1,
                ) { onClose(dontShowAgain) }
            }
        }
    }
}

private val AccentCyan = Color(0xFF42F0FF)

@Composable
private fun GuideRow(
    icon: String,
    title: String,
    desc: String,
    tint: Color = AccentCyan,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(tint.copy(alpha = 0.14f))
                .border(0.9.dp, tint.copy(alpha = 0.42f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = icon, fontSize = 15.sp)
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(text = title, color = Color(0xE6FFFFFF), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(text = desc, color = Color(0x99FFFFFF), fontSize = 12.5.sp)
        }
    }
}

@Composable
private fun PageInterface() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        GuideRow("⚙️", "左上角「设置」", "亮度音量、频谱效果、配色、日志都在里面")
        GuideRow("🕐", "右上角时间", "跟随系统时间，可在「显示」设置里关掉")
        GuideRow("📊", "中间频谱", "跟着音乐实时跳动，这是主画面")
        GuideRow("🎛️", "底部胶囊栏", "换音源、换配色、换效果，两侧箭头也能切")
    }
}

@Composable
private fun PageGestures() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        GuideRow("↔", "屏幕中间左右横滑", "正在放本地音乐或系统音频时＝拖这首歌的进度；麦克风或还没选音源时＝换频谱效果")
        GuideRow("↕", "屏幕中间上下滑", "上一首 / 下一首（只对正在用的音源生效：本地音乐、系统音频）")
        GuideRow("☀", "贴左边缘上下滑", "调亮度；区域已放宽，明显竖着划才触发", Color(0xFF7FE9FF))
        GuideRow("🔊", "贴右边缘上下滑", "调音量；横着划不会误触", Color(0xFFFF9E96))
        GuideRow("●", "单击 / 双击 / 长按", "单击收起按钮，双击播放暂停，长按打开设置")
        GuideRow("🎛️", "想稳一点就点底栏", "底栏「效果」胶囊换样式、「配色」换颜色，两侧 ‹ › 也能切，不用记手势")
    }
}

@Composable
private fun PageSources() {
    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SourceCard(
            icon = "♪",
            title = "本地音乐",
            desc = "播放手机里的歌，频谱跟着这首走，最省电；列表可搜索、可上下滑选歌。",
            highlight = false,
            modifier = Modifier.weight(1f),
        )
        SourceCard(
            icon = "🎤",
            title = "麦克风",
            desc = "听周围的声音，外放、现场、说话都能带动频谱。",
            highlight = false,
            modifier = Modifier.weight(1f),
        )
        SourceCard(
            icon = "◉",
            title = "系统音频",
            desc = "抓手机里正在放的声音，任何 App 的音乐都接得住。",
            highlight = true,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PageStyles() {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SourceCard(
                icon = "🎨",
                title = "配色",
                desc = "底部点「配色」胶囊切换彩虹流光、霓虹、极光等；设置里还能自定义颜色。",
                highlight = false,
                modifier = Modifier.weight(1f),
            )
            SourceCard(
                icon = "✨",
                title = "效果",
                desc = "底部点「效果」胶囊换样式；麦克风或没选音源时，屏幕中间左右横滑也能换。",
                highlight = true,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = "小提示：底部胶囊两侧的 ‹ › 箭头也能切换；更细的灵敏度、光效和舞台灯在「设置 → 效果」里调。\n使用前请阅读《用户协议》《隐私政策》《免责声明》，随时可在「设置 → 关于与法律」查看。",
            color = Color(0x99FFFFFF),
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun SourceCard(
    icon: String,
    title: String,
    desc: String,
    highlight: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .height(178.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                if (highlight) Color(0x1F42F0FF) else Color(0x0FFFFFFF),
            )
            .border(
                1.dp,
                if (highlight) Color(0xBF42F0FF) else Color(0x38B8ECFF),
                RoundedCornerShape(18.dp),
            )
            .padding(22.dp),
        verticalArrangement = Arrangement.Top,
    ) {
        Text(text = icon, fontSize = 28.sp)
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = title, color = Color(0xF2FFFFFF), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            if (highlight) {
                Spacer(Modifier.width(8.dp))
                Text(text = "推荐", color = AccentCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(text = desc, color = Color(0x9EFFFFFF), fontSize = 14.sp, lineHeight = 22.sp)
    }
}

@Composable
private fun GuideButton(text: String, primary: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(24.dp))
            .background(if (primary) Color(0x30FFFFFF) else Color(0x1DFFFFFF))
            .border(
                0.9.dp,
                if (primary) Color(0x99CCF6FF) else Color(0x3DFFFFFF),
                RoundedCornerShape(24.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 11.dp),
    ) {
        Text(
            text = text,
            color = Color(0xF2FFFFFF),
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
