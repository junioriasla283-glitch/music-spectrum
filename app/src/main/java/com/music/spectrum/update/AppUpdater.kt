package com.music.spectrum.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicLong

/** 云端版本信息（对应 COS 上的 music-spectrum/version.json） */
data class UpdateInfo(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val notes: String,
    val force: Boolean,
    /** 重要版本：文案加重“强烈建议更新”，但仍然允许用户跳过 */
    val major: Boolean = false,
    /** 备用下载地址（腾讯云 COS 直链，通常比 Gitee 转跳快）；空表示没有 */
    val apkUrlCos: String = "",
    /** 第三个兜底地址（Gitee 原链）；空表示没有 */
    val apkUrlGitee: String = "",
    /** 海外快链（GitHub 滚动 Release）；空表示没有 */
    val apkUrlGitHub: String = "",
    /** 完整更新说明；清单里 `release_notes_full`，在 App 内直接完整展示 */
    val notesFull: String = "",
    /** 网页版归档地址；只有清单没给完整说明时才作为兜底入口 */
    val notesUrl: String = "",
    /** 这一版在云端发布的时间（秒）；用来识别“版本号没变但包换了”的补丁 */
    val publishedAt: Long = 0L,
)

/** 更新弹窗所处的阶段；Hidden 时不弹窗 */
sealed interface UpdatePhase {
    data object Hidden : UpdatePhase
    data class Available(val info: UpdateInfo) : UpdatePhase
    data class Downloading(
        val info: UpdateInfo,
        val percent: Int,
        /** 已下载字节数 */
        val doneBytes: Long = 0L,
        /** 安装包总字节数；服务器没给长度时为 0 */
        val totalBytes: Long = 0L,
        /** 正在挑最快线路（还没有真实字节进门），界面显示“正在连接…” */
        val picking: Boolean = false,
    ) : UpdatePhase
    data class Ready(val info: UpdateInfo, val file: File) : UpdatePhase
    data class Failed(val info: UpdateInfo?, val message: String) : UpdatePhase
}

/**
 * 应用内更新：COS 静态 version.json + 应用私有目录下载 + FileProvider 拉起系统安装器。
 * 单例 + Compose State，任何界面都能观察；不内置任何上传/写密钥。
 */
object AppUpdater {

    // 公有读桶，music-spectrum/ 前缀与流光素材隔离
    private const val VERSION_URL =
        "https://oled-clock-media-1567795587.cos.ap-guangzhou.myqcloud.com/music-spectrum/version.json"
    /** 从 {语言: 文案} / 文案数组 / 纯文本里取当前语言（缺了回退中文、英文） */
    private fun pickLocalized(raw: Any?): String {
        fun textOf(v: Any?): String = when (v) {
            null -> ""
            is String -> v.trim()
            is org.json.JSONArray -> buildString {
                for (i in 0 until v.length()) {
                    val line = v.optString(i, "").trim()
                    if (line.isNotEmpty()) append(line).append('\n')
                }
            }.trim()
            else -> v.toString().trim()
        }
        if (raw is org.json.JSONObject) {
            val lang = java.util.Locale.getDefault().language
            val order = when (lang) {
                "zh" -> listOf("zh", "zh_cn", "zh_hans", "zh_hant", "en")
                "en" -> listOf("en", "zh", "zh_hant")
                else -> listOf(lang, "zh", "en", "zh_hant")
            }
            for (k in order) textOf(raw.opt(k)).takeIf { it.isNotEmpty() }?.let { return it }
            val it = raw.keys()
            while (it.hasNext()) {
                val v = textOf(raw.opt(it.next()))
                if (v.isNotEmpty()) return v
            }
            return ""
        }
        return textOf(raw)
    }

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000

    // 每日一次提醒的控制位：只记“最后提醒日期”，换一天就重新提醒
    private const val PROMPT_PREFS = "update_prompt"
    private const val KEY_LAST_PROMPT_DATE = "last_prompt_date"
    private const val KEY_BEST_URL = "best_download_url"
    private const val KEY_BEST_URL_TS = "best_download_url_ts"

    private var lastCheckDay: String? = null

    // 重大版本主动提醒：本次运行里已经主动弹过 / 上次主动弹的时间，避免反复打扰
    private var majorPromptedInSession = false
    private var lastMajorRemindAt = 0L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 弹窗阶段（仅手动检查 / 下载流程会改变；启动静默检测不直接弹窗） */
    var phase by mutableStateOf<UpdatePhase>(UpdatePhase.Hidden)
        private set

    /** 最近一次查到的新版本，供设置页显示“发现新版本” */
    var latest by mutableStateOf<UpdateInfo?>(null)
        private set

    /** 设置行“检查中”状态 */
    var checking by mutableStateOf(false)
        private set

    /** 一次性轻提示（已是最新 / 网络错误 / 授权引导），UI 消费后置空 */
    var toast by mutableStateOf<String?>(null)
        private set

    fun consumeToast() { toast = null }

    private fun todayKey(): String =
        java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.CHINA).format(java.util.Date())

    /** 今天是否还没提醒过（每天最多弹一次） */
    private fun shouldPromptToday(context: Context): Boolean =
        context.getSharedPreferences(PROMPT_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LAST_PROMPT_DATE, null) != todayKey()

    private fun markPromptedToday(context: Context) {
        context.getSharedPreferences(PROMPT_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_PROMPT_DATE, todayKey())
            .apply()
    }

    /** 跨天回到前台时补一次检查：App 常挂后台也能“明天接着提醒” */
    fun checkIfNewDay(context: Context) {
        val today = todayKey()
        if (lastCheckDay == today) return
        check(context, manual = false)
    }

    /**
     * 回到前台时用：如果还没更新的版本是“重要版本”，就再主动提醒一次。
     * 隔 6 小时才再提醒，防止切出去切回来就被弹一次。
     */
    fun remindMajorOnResume(context: Context) {
        val info = latest ?: return
        if (!info.major) return
        if (phase != UpdatePhase.Hidden) return
        val now = System.currentTimeMillis()
        if (now - lastMajorRemindAt < 6 * 60 * 60 * 1000L) return
        lastMajorRemindAt = now
        majorPromptedInSession = true
        phase = UpdatePhase.Available(info)
    }

    fun currentVersionCode(context: Context): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    fun currentVersionName(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    /** 关闭弹窗；下载中不允许直接关掉，避免状态与文件不一致 */
    fun dismiss() {
        if (phase !is UpdatePhase.Downloading) phase = UpdatePhase.Hidden
    }

    /** “以后再说”：关掉弹窗并记下今天已提醒（同一天不再自动弹，明天照常提醒） */
    fun snoozeToday(context: Context) {
        markPromptedToday(context.applicationContext)
        dismiss()
    }

    /**
     * 检查更新。
     * @param manual true=用户在设置里点击：显示检查态、无新版/失败都给反馈并弹更新窗；
     *               false=启动静默：只有查到新版才更新 [latest]，其余无声。
     */
    /** 从云端清单读最新版本信息（带时间戳绕开缓存）；失败抛异常 */
    private suspend fun fetchInfo(app: Context): UpdateInfo = withContext(Dispatchers.IO) {
        val body = httpGetString("$VERSION_URL?ts=${System.currentTimeMillis()}")
        val o = JSONObject(body)
        val base = UpdateInfo(
            versionCode = o.getLong("versionCode"),
            versionName = o.optString("versionName", ""),
            apkUrl = o.getString("apkUrl"),
            notes = o.optString("releaseNotes", "").trim(),
            force = o.optBoolean("forceUpdate", false),
            apkUrlCos = o.optString("apkUrlCos", "").trim(),
            apkUrlGitee = o.optString("apkUrlGitee", "").trim(),
            apkUrlGitHub = o.optString("apkUrlGitHub", "").trim(),
            notesFull = pickLocalized(o.opt("release_notes_full")),
            notesUrl = o.optString("notesUrl", "").trim(),
            publishedAt = o.optLong("publishedAt", 0L),
        )
        val major = o.optBoolean("majorUpdate", false)
        base.copy(major = major || isMajorJump(currentVersionName(app), base.versionName))
    }

    fun check(context: Context, manual: Boolean) {
        if (checking) return
        val app = context.applicationContext
        checking = true
        lastCheckDay = todayKey()
        if (manual) toast = "正在检查更新…"
        scope.launch {
            try {
                val info = fetchInfo(app)
                val current = currentVersionCode(app)
                post {
                    checking = false
                    if (info.versionCode > current || isSameVersionHotfix(app, info, current)) {
                        latest = info
                        if (manual) {
                            // 用户自己点的“检查更新”，不受每日一次限制
                            phase = UpdatePhase.Available(info)
                        } else if (info.major) {
                            // 重大版本：不排“每日一次”的队，发现了就主动弹出来告诉用户
                            // （同一会话只主动弹一次，用户点了“暂不更新”就本次运行不再弹）
                            if (!majorPromptedInSession) {
                                majorPromptedInSession = true
                                lastMajorRemindAt = System.currentTimeMillis()
                                phase = UpdatePhase.Available(info)
                            }
                        } else if (shouldPromptToday(app)) {
                            // 普通版本：每天首次打开才打扰一次；用户点了按钮后才会记下当天已提醒
                            phase = UpdatePhase.Available(info)
                        }
                    } else if (manual) {
                        toast = "已是最新版本（v${currentVersionName(app)}）"
                    }
                }
            } catch (e: Exception) {
                post {
                    checking = false
                    if (manual) {
                        toast = "检查更新失败：${e.message ?: "网络异常"}"
                    }
                }
            }
        }
    }

    /**
     * 重要版本判定：优先看云端 majorUpdate 字段；没写时按版本号推断
     * （主版本或次版本变了，如 2.7.x → 2.8.x / 3.x，就算重要版本）。
     */
    /**
     * 补丁判定：版本号完全一样，但云端是在本机这一刻安装之后才重新发的包。
     * 这样临时修个小 bug 可以不用改版本号，用户点“检查更新”也能拿到新包；
     * 老清单没有 publishedAt 字段时一律返回 false，不会误报。
     */
    private fun isSameVersionHotfix(app: Context, info: UpdateInfo, current: Long): Boolean {
        if (info.versionCode != current) return false
        val published = info.publishedAt
        if (published <= 0L) return false
        val installedAt = try {
            app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime / 1000L
        } catch (e: Exception) {
            return false
        }
        return published > installedAt + 120L
    }

    private fun isMajorJump(currentName: String, newName: String): Boolean {
        fun segs(v: String) = v.trim().removePrefix("v").removePrefix("V")
            .split(".")
            .mapNotNull { it.toIntOrNull() }
        val a = segs(currentName)
        val b = segs(newName)
        if (a.size < 2 || b.size < 2) return false
        return b[0] != a[0] || b[1] != a[1]
    }

    /**
     * 下载 APK 到 files/updates（无需存储权限），带进度。
     *
     * 提速做法：
     * 1. 优先走 COS 直链（同城节点，少一次 302 转跳），失败再换 Gitee；
     * 2. 服务器支持 Range 时切 6 段并发下载，每段各开一条连接，速度基本按条数叠加；
     * 3. 单段也把缓冲区放大到 256KB，减少系统调用次数。
     */
    fun download(context: Context, info: UpdateInfo) {
        val app = context.applicationContext
        markPromptedToday(app)
        // 点下去立刻给反馈，先显示“正在连接”，别让人盯着 0% 干等
        phase = UpdatePhase.Downloading(info, 0, picking = true)
        scope.launch {
            val dir = File(app.filesDir, "updates").apply { mkdirs() }
            post { phase = UpdatePhase.Downloading(info, 0, picking = true) }
            // 点“立即下载”时再问一次云端：直接拿当下最新的那一版，
            // 不按版本号一版一版往上爬（弹窗里的版本可能已经过期几分钟）。
            var target0 = info
            try {
                val newest = fetchInfo(app)
                if (newest.versionCode > info.versionCode) {
                    target0 = newest
                    com.music.spectrum.diagnostics.AppLog.i(
                        "Updater",
                        "弹窗是 v${info.versionName}，云端已是 v${newest.versionName}，直接下最新",
                    )
                    post { phase = UpdatePhase.Downloading(newest, 0, picking = true) }
                } else if (newest.versionCode == currentVersionCode(app)) {
                    // 装的就是最新版（可能刚装完），不用重复下载
                    post {
                        phase = UpdatePhase.Hidden
                        toast = "已是最新版本（v${currentVersionName(app)}）"
                    }
                    return@launch
                }
            } catch (e: Exception) {
                com.music.spectrum.diagnostics.AppLog.w("Updater", "下载前复查版本失败：${e.message}")
            }
            val info = target0
            val target = File(dir, "update-${info.versionCode}.apk")
            if (target.exists() && target.length() > 1_000_000L) {
                // 这个版本之前已经下过，直接进安装，不重复下
                post { phase = UpdatePhase.Ready(info, target) }
                return@launch
            }
            val tmpFile = File(dir, "update-${info.versionCode}.apk.tmp")
            val urls = rankBySpeed(
                listOf(info.apkUrlCos, info.apkUrl, info.apkUrlGitHub, info.apkUrlGitee)
                    .filter { it.isNotBlank() }
                    .distinct(),
                app,
            )
            post { phase = UpdatePhase.Downloading(info, 0, picking = true) }
            var lastError: Exception? = null
            try {
                for (url in urls) {
                    try {
                        if (tmpFile.exists()) tmpFile.delete()
                        downloadFrom(url, tmpFile, info)
                        if (target.exists()) target.delete()
                        if (!tmpFile.renameTo(target)) {
                            tmpFile.copyTo(target, overwrite = true)
                            tmpFile.delete()
                        }
                        rememberLine(app, url)
                        post { phase = UpdatePhase.Ready(info, target) }
                        return@launch
                    } catch (e: Exception) {
                        lastError = e
                        com.music.spectrum.diagnostics.AppLog.w(
                            "Updater",
                            "下载失败（${url.take(48)}…）：${e.message}",
                        )
                    }
                }
                throw lastError ?: RuntimeException("没有可用下载地址")
            } catch (e: Exception) {
                if (tmpFile.exists()) tmpFile.delete()
                post {
                    phase = UpdatePhase.Failed(info, "下载失败：${e.message ?: "网络异常"}")
                }
            }
        }
    }

    /**
     * 选线路，目标是“点下去就动起来”：
     * 1. 上次成功下载用过的线路直接沿用，完全跳过测速（常态就是 0 等待）；
     * 2. 没有记忆时并行测速，各下最多 512KB、最多 900 毫秒，总耗时≈0.9 秒，
     *    而不是以前一条一条串着测（4 条线最坏要 4 秒多）；
     * 3. 失败或没测到速度的线路排最后当兜底。
     */
    private suspend fun rankBySpeed(urls: List<String>, app: android.content.Context): List<String> {
        if (urls.size <= 1) return urls
        val cached = cachedLine(app)
        if (cached != null && urls.contains(cached)) {
            com.music.spectrum.diagnostics.AppLog.i(
                "Updater",
                "沿用上次成功的线路，跳过测速 ${cached.take(56)}",
            )
            return listOf(cached) + urls.filter { it != cached }
        }
        val scored = coroutineScope {
            urls.map { url ->
                async(Dispatchers.IO) {
                    val speed = try {
                        probeSpeed(url)
                    } catch (e: Exception) {
                        com.music.spectrum.diagnostics.AppLog.w("Updater", "测速失败：${e.message}")
                        -1.0
                    }
                    com.music.spectrum.diagnostics.AppLog.i("Updater", "测速 $speed B/s  ${url.take(60)}")
                    url to speed
                }
            }.awaitAll()
        }
        return scored.sortedByDescending { it.second }.map { it.first }
    }

    /** 上次成功下载用过的线路（12 小时内有效） */
    private fun cachedLine(app: android.content.Context): String? {
        val p = app.getSharedPreferences(PROMPT_PREFS, android.content.Context.MODE_PRIVATE)
        val url = p.getString(KEY_BEST_URL, null) ?: return null
        val ts = p.getLong(KEY_BEST_URL_TS, 0L)
        if (url.isBlank() || System.currentTimeMillis() - ts > 12 * 60 * 60 * 1000L) return null
        return url
    }

    private fun rememberLine(context: android.content.Context, url: String) {
        context.getSharedPreferences(PROMPT_PREFS, android.content.Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_BEST_URL, url)
            .putLong(KEY_BEST_URL_TS, System.currentTimeMillis())
            .apply()
    }

    /** 下最多 1MB 或最多 1.2 秒，返回实测字节/秒 */
    private fun probeSpeed(urlStr: String): Double {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 3_000
            readTimeout = 3_000
            instanceFollowRedirects = true
            setRequestProperty("Range", "bytes=0-1048575")
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            if (conn.responseCode !in 200..299) throw RuntimeException("测速被拒 ${conn.responseCode}")
            val cap = 512 * 1024
            val start = System.currentTimeMillis()
            var got = 0L
            conn.inputStream.use { input ->
                val buf = ByteArray(64 * 1024)
                while (got < cap) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    got += read
                    if (System.currentTimeMillis() - start >= 900) break
                }
            }
            val ms = (System.currentTimeMillis() - start).coerceAtLeast(1)
            if (got < 24 * 1024) return 0.0
            return got * 1000.0 / ms
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun downloadFrom(urlStr: String, tmpFile: File, info: UpdateInfo) =
        withContext(Dispatchers.IO) {
            val probe = probeRange(urlStr)
            val size = probe.second
            if (size <= 0L) throw RuntimeException("服务器没给文件大小")
            post { phase = UpdatePhase.Downloading(info, 0, 0L, size) }

            if (probe.first && size > 6 * 1024 * 1024L) {
                downloadSegmented(urlStr, tmpFile, size, info)
            } else {
                downloadSingle(urlStr, tmpFile, size, info)
            }
        }

    /** 探一下是否支持 Range，顺便拿到真实字节数（返回 支持Range to 总长度） */
    private fun probeRange(urlStr: String): Pair<Boolean, Long> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("Range", "bytes=0-0")
            setRequestProperty("Accept-Encoding", "identity")
        }
        return try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_PARTIAL) { // 206
                val range = conn.getHeaderField("Content-Range") ?: ""
                val total = range.substringAfterLast('/').toLongOrNull() ?: 0L
                true to total
            } else if (code in 200..299) {
                false to conn.contentLengthLong
            } else {
                throw RuntimeException("服务器返回 $code")
            }
        } finally {
            conn.disconnect()
        }
    }

    /** 6 段并发：每段独立连接 + 独立 Range，往同一文件的对应位置写 */
    private suspend fun downloadSegmented(
        urlStr: String,
        tmpFile: File,
        size: Long,
        info: UpdateInfo,
    ) = coroutineScope {
        val parts = 6
        val chunk = size / parts
        val done = AtomicLong(0L)
        var lastPercent = -1
        var lastPosted = 0L

        fun report(force: Boolean = false) {
            val d = done.get()
            val percent = (d * 100 / size).toInt().coerceIn(0, 99)
            if (force || percent != lastPercent || d - lastPosted >= 256 * 1024L) {
                lastPercent = percent
                lastPosted = d
                post { phase = UpdatePhase.Downloading(info, percent, d, size) }
            }
        }

        val jobs = (0 until parts).map { i ->
            async(Dispatchers.IO) {
                val start = i * chunk
                val end = if (i == parts - 1) size - 1 else start + chunk - 1
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = true
                    setRequestProperty("Range", "bytes=$start-$end")
                    setRequestProperty("Accept-Encoding", "identity")
                }
                try {
                    if (conn.responseCode != HttpURLConnection.HTTP_PARTIAL) {
                        throw RuntimeException("分段下载被拒绝（${conn.responseCode}）")
                    }
                    RandomAccessFile(tmpFile, "rw").use { raf ->
                        raf.seek(start)
                        var pos = start
                        conn.inputStream.use { input ->
                            val buf = ByteArray(256 * 1024)
                            while (pos <= end) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                raf.write(buf, 0, read)
                                pos += read
                                done.addAndGet(read.toLong())
                                report()
                            }
                        }
                        if (pos <= end) throw RuntimeException("分段数据不完整")
                    }
                } finally {
                    conn.disconnect()
                }
            }
        }
        jobs.awaitAll()
        report(force = true)
    }

    /** 单连接兜底（服务器不支持分段时走这里） */
    private fun downloadSingle(
        urlStr: String,
        tmpFile: File,
        size: Long,
        info: UpdateInfo,
    ) {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            if (conn.responseCode !in 200..299) throw RuntimeException("服务器返回 ${conn.responseCode}")
            val total = if (size > 0) size else conn.contentLengthLong
            var done = 0L
            var lastPercent = -1
            var lastPosted = 0L
            conn.inputStream.use { input ->
                tmpFile.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        done += read
                        val percent = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 99) else 0
                        if (percent != lastPercent || done - lastPosted >= 256 * 1024) {
                            lastPercent = percent
                            lastPosted = done
                            val d = done
                            val t = if (total > 0) total else 0L
                            post { phase = UpdatePhase.Downloading(info, percent, d, t) }
                        }
                    }
                    out.flush()
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    /** 调起系统安装器；Android 8+ 未授权“安装未知应用”时先跳设置 */
    fun install(context: Context, file: File) {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !app.packageManager.canRequestPackageInstalls()
        ) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${app.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            app.startActivity(intent)
            toast = "请先允许“安装未知应用”，返回后再点一次安装"
            return
        }
        val uri = FileProvider.getUriForFile(
            app,
            "${app.packageName}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_TASK,
            )
        }
        app.startActivity(intent)
    }

    private fun httpGetString(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val stream = if (conn.responseCode in 200..299) conn.inputStream
            else throw RuntimeException("HTTP ${conn.responseCode}")
            return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun post(action: () -> Unit) {
        mainHandler.post(action)
    }
}
