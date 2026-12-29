package com.music.spectrum.diagnostics

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 应用内文件日志：
 * - 当前日志 current.log，超过约 300KB 轮转为 previous.log，最多两份，不无限占空间；
 * - 普通写入走单线程队列，崩溃瞬间用 writeBlocking 同步落盘，避免进程被杀丢最后一段。
 */
object AppLog {

    private const val DIR_NAME = "logs"
    private const val CURRENT_NAME = "current.log"
    private const val PREVIOUS_NAME = "previous.log"
    private const val MAX_FILE_BYTES = 300L * 1024L

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    @Volatile
    private var logDir: File? = null

    @Volatile
    private var deviceInfoLine: String = ""

    fun init(context: Context) {
        if (logDir != null) return
        val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
        logDir = dir
        deviceInfoLine = buildDeviceInfo(context)
        writeBlocking("I", "AppLog", "日志系统启动：$deviceInfoLine", null)
    }

    fun deviceInfo(): String = deviceInfoLine

    fun d(tag: String, message: String) = writeAsync("D", tag, message, null)
    fun i(tag: String, message: String) = writeAsync("I", tag, message, null)
    fun w(tag: String, message: String, tr: Throwable? = null) = writeAsync("W", tag, message, tr)
    fun e(tag: String, message: String, tr: Throwable? = null) = writeAsync("E", tag, message, tr)

    private fun writeAsync(level: String, tag: String, message: String, tr: Throwable?) {
        if (logDir == null) return
        ioExecutor.execute { writeBlocking(level, tag, message, tr) }
    }

    /** 崩溃处理器调用：绕过线程池，直接写文件。 */
    fun writeBlocking(level: String, tag: String, message: String, tr: Throwable?) {
        val dir = logDir ?: return
        runCatching {
            rotateIfNeeded(dir)
            val time = timeFormat.format(Date())
            val body = buildString {
                append(time).append(' ').append(level).append('/').append(tag).append(": ")
                append(message)
                append('\n')
                if (tr != null) {
                    append(stackTraceToString(tr))
                    append('\n')
                }
            }
            File(dir, CURRENT_NAME).appendText(body, Charsets.UTF_8)
        }
    }

    private fun rotateIfNeeded(dir: File) {
        val current = File(dir, CURRENT_NAME)
        if (current.exists() && current.length() > MAX_FILE_BYTES) {
            val previous = File(dir, PREVIOUS_NAME)
            if (previous.exists()) previous.delete()
            current.renameTo(previous)
        }
    }

    fun currentLogFile(): File? = logDir?.let { File(it, CURRENT_NAME) }

    fun allLogFiles(): List<File> {
        val dir = logDir ?: return emptyList()
        return listOf(PREVIOUS_NAME, CURRENT_NAME).map { File(dir, it) }.filter { it.exists() }
    }

    /** 合并历史与当前日志，供分享/上传，总量控制在约 600KB 内。 */
    fun combinedText(maxBytes: Int = 600 * 1024): String {
        val files = allLogFiles()
        if (files.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("===== 音乐频谱诊断日志 =====\n")
        sb.append(deviceInfoLine).append("\n\n")
        // previous 在前，current 在后
        files.sortedBy { it.name }.forEach { f ->
            runCatching {
                val bytes = f.readBytes()
                val take = if (bytes.size > maxBytes) bytes.copyOfRange(bytes.size - maxBytes, bytes.size) else bytes
                sb.append("----- ${f.name} -----\n")
                sb.append(String(take, Charsets.UTF_8))
                sb.append('\n')
            }
        }
        return sb.toString()
    }

    fun clear() {
        ioExecutor.execute {
            logDir?.listFiles()?.forEach { runCatching { it.delete() } }
        }
    }

    fun stackTraceToString(tr: Throwable): String {
        val sw = StringWriter()
        tr.printStackTrace(PrintWriter(sw))
        return sw.toString()
    }

    private fun buildDeviceInfo(context: Context): String {
        val pkg = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull()
        val versionName = pkg?.versionName ?: "unknown"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkg?.longVersionCode?.toString() ?: "?"
        } else {
            @Suppress("DEPRECATION")
            pkg?.versionCode?.toString() ?: "?"
        }
        return "app=$versionName($versionCode), android=${Build.VERSION.RELEASE}(API${Build.VERSION.SDK_INT}), " +
            "brand=${Build.BRAND}, model=${Build.MODEL}, device=${Build.DEVICE}"
    }
}
