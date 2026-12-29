package com.music.spectrum.diagnostics

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * 把合并后的日志写成临时文件并调起系统分享（微信/文件/邮件均可）。
 */
object DiagnosticShare {

    fun shareLog(context: Context) {
        val text = AppLog.combinedText()
        val shareDir = File(context.filesDir, "logs/share").apply { mkdirs() }
        val file = File(shareDir, "music-spectrum-diagnostic.txt")
        file.writeText(
            if (text.isBlank()) "暂无日志" else text,
            Charsets.UTF_8,
        )

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "音乐频谱诊断日志")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "导出诊断日志"))
    }
}
