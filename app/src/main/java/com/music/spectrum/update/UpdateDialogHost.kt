package com.music.spectrum.update

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val DialogBg = Color(0xEE101C26)
private val TitleColor = Color(0xFFEAF6FF)
private val BodyColor = Color(0xB8DDF6FF)
private val Accent = Color(0xFF42F0FF)

/** 字节 → MB（保留一位小数），下载进度里显示文件大小和已下载量 */
private fun formatMb(bytes: Long): String =
    String.format(java.util.Locale.CHINA, "%.1f", bytes / 1024.0 / 1024.0)

/**
 * 全局更新弹窗宿主：挂在 App 根 Composable，任何界面触发下载/检查都能显示。
 * 启动静默检测只更新设置页提示，不会自动弹到这里。
 */
@Composable
fun UpdateDialogHost() {
    val context = LocalContext.current
    val phase = AppUpdater.phase
    val toast = AppUpdater.toast

    LaunchedEffect(toast) {
        if (!toast.isNullOrBlank()) {
            Toast.makeText(context, toast, Toast.LENGTH_LONG).show()
            AppUpdater.consumeToast()
        }
    }

    when (val p = phase) {
        is UpdatePhase.Available -> {
            val info = p.info
            AlertDialog(
                // 点弹窗外、按返回键都不关闭：只有“立即更新/以后再说”两个按钮能关，
                // 避免刚弹出来手一滑碰到旁边就没了（那样今天就再也不提示了）
                onDismissRequest = { },
                containerColor = DialogBg,
                title = {
                    Text(
                        if (info.major) "发现重要新版本 v${info.versionName}" else "发现新版本 v${info.versionName}",
                        color = TitleColor,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                text = {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        if (info.major) {
                            Text(
                                "这次是重要版本更新，强烈建议更新到最新版，功能更完整、问题修复也最彻底。",
                                color = Accent,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        val shownNotes = info.notesFull.ifBlank { info.notes }
                        if (shownNotes.isNotBlank()) {
                            Text(shownNotes, color = BodyColor, fontSize = 13.sp, lineHeight = 20.sp)
                        } else {
                            Text("优化体验与稳定性。", color = BodyColor, fontSize = 13.sp)
                        }
                        // 完整说明已经在 App 内滚动显示，正常不引导跳网页；
                        // 只有清单没给完整说明时，才给一个归档入口兜底。
                        if (info.notesUrl.isNotBlank() && info.notesFull.isBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "查看完整更新说明 ›",
                                color = Accent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickable {
                                    try {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(info.notesUrl))
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    } catch (_: Exception) {
                                        Toast.makeText(context, "没有可用的浏览器", Toast.LENGTH_SHORT).show()
                                    }
                                },
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            if (info.major) {
                                "现在先不更新也能继续用，不强制。下次打开会再提醒你一次，也可以在设置里手动检查更新。"
                            } else {
                                "现在先不更新也能继续用，今天不再提示，明天打开会再提醒。"
                            },
                            color = BodyColor.copy(alpha = 0.75f),
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                    }
                },
                confirmButton = {
                    // 实心高亮按钮：深色弹窗里一眼就能看到“立即更新”
                    Button(
                        onClick = { AppUpdater.download(context, info) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Accent,
                            contentColor = Color(0xFF04222B),
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(44.dp)
                            .widthIn(min = 128.dp),
                    ) {
                        Text(
                            "立即更新",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
                dismissButton = if (!info.force) {
                    {
                        TextButton(
                            onClick = { AppUpdater.snoozeToday(context) },
                            modifier = Modifier.height(44.dp),
                        ) {
                            Text(if (info.major) "暂不更新" else "以后再说", color = BodyColor, fontSize = 14.sp)
                        }
                    }
                } else {
                    null
                },
            )
        }

        is UpdatePhase.Downloading -> {
            AlertDialog(
                onDismissRequest = { /* 下载中不允许关闭 */ },
                containerColor = DialogBg,
                title = { Text("正在下载 v${p.info.versionName}", color = TitleColor) },
                text = {
                    Column {
                        LinearProgressIndicator(
                            progress = if (p.picking) 0f else p.percent / 100f,
                            color = Accent,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = if (p.picking && p.doneBytes == 0L) {
                                    "正在连接最快线路…"
                                } else if (p.totalBytes > 0) {
                                    "已下载 ${formatMb(p.doneBytes)} MB / 共 ${formatMb(p.totalBytes)} MB"
                                } else {
                                    "已下载 ${formatMb(p.doneBytes)} MB"
                                },
                                color = BodyColor,
                                fontSize = 13.sp,
                            )
                            Text(
                                if (p.picking && p.doneBytes == 0L) "" else "${p.percent}%",
                                color = Accent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "请保持网络畅通，下载完成后会提示安装。",
                            color = BodyColor.copy(alpha = 0.7f),
                            fontSize = 11.5.sp,
                        )
                    }
                },
                confirmButton = {},
            )
        }

        is UpdatePhase.Ready -> {
            AlertDialog(
                onDismissRequest = { AppUpdater.dismiss() },
                containerColor = DialogBg,
                title = { Text("下载完成", color = TitleColor, fontWeight = FontWeight.SemiBold) },
                text = {
                    Text(
                        "安装包 ${formatMb(p.file.length())} MB 已准备好，点击“立即安装”。若系统弹出未知应用授权，请允许后返回再点一次。",
                        color = BodyColor,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                    )
                },
                confirmButton = {
                    Button(
                        onClick = { AppUpdater.install(context, p.file) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Accent,
                            contentColor = Color(0xFF04222B),
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(44.dp)
                            .widthIn(min = 128.dp),
                    ) {
                        Text("立即安装", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { AppUpdater.dismiss() }) {
                        Text("稍后", color = BodyColor)
                    }
                },
            )
        }

        is UpdatePhase.Failed -> {
            AlertDialog(
                onDismissRequest = { AppUpdater.dismiss() },
                containerColor = DialogBg,
                title = { Text("更新失败", color = TitleColor, fontWeight = FontWeight.SemiBold) },
                text = { Text(p.message, color = BodyColor, fontSize = 13.sp, lineHeight = 20.sp) },
                confirmButton = {
                    if (p.info != null) {
                        TextButton(onClick = { AppUpdater.download(context, p.info) }) {
                            Text("重试", color = Accent)
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { AppUpdater.dismiss() }) {
                        Text("取消", color = BodyColor)
                    }
                },
            )
        }

        UpdatePhase.Hidden -> Unit
    }
}
