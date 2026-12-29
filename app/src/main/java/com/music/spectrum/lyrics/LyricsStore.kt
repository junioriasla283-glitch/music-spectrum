package com.music.spectrum.lyrics

import android.content.Context
import android.net.Uri
import com.music.spectrum.library.MusicTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * 歌词：三级来源
 * 1. 同目录同名 .lrc（在扫描文件夹时顺带识别，走到最前面最准）；
 * 2. 手动导入 / 粘贴（存本地，永久生效）；
 * 3. 在线查询（lrclib.net 公开接口，免费、无需密钥，返回带时间轴的 LRC）。
 *
 * 查不到就老实显示“暂无歌词”，不会伪造。
 */
object LyricsStore {

    data class Line(val timeMs: Long, val text: String)

    private const val SEARCH_URL = "https://lrclib.net/api/search"
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val CACHE_DIR = "lyrics"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 联网查询结果提示，UI 消费后置空 */
    var notice by androidx.compose.runtime.mutableStateOf<String?>(null)
        private set

    fun consumeNotice() { notice = null }

    fun keyOf(track: MusicTrack): String {
        val raw = "${track.title}|${track.artist}|${track.durationMs / 1000}"
        return raw.lowercase(Locale.getDefault()).hashCode().toUInt().toString(16)
    }

    private fun cacheFile(context: Context, track: MusicTrack): File {
        val dir = File(context.filesDir, CACHE_DIR).apply { mkdirs() }
        return File(dir, "${keyOf(track)}.lrc")
    }

    /** 读已经存下来的歌词（含手动导入与已缓存的在线歌词） */
    fun loadCached(context: Context, track: MusicTrack): List<Line>? {
        val f = cacheFile(context, track)
        if (!f.exists()) return null
        val text = runCatching { f.readText() }.getOrNull() ?: return null
        val lines = parse(text)
        return lines.ifEmpty { null }
    }

    fun save(context: Context, track: MusicTrack, lrcText: String) {
        runCatching { cacheFile(context, track).writeText(lrcText) }
    }

    /** 同目录同名 .lrc：扫描时把 lrc 的 uri 记在 track 上，这里直接读 */
    fun loadSidecar(context: Context, lrcUri: String?): List<Line>? {
        if (lrcUri.isNullOrBlank()) return null
        val text = runCatching {
            context.contentResolver.openInputStream(Uri.parse(lrcUri))?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull() ?: return null
        return parse(text).ifEmpty { null }
    }

    /**
     * 解析 LRC：支持 [mm:ss.xx]/[mm:ss]/[hh:mm:ss.xx]，一行多时间戳，忽略 [offset:] 等标签。
     * 纯文本歌词（无时间轴）也接受，按行给 0 时间，界面退化为整段展示。
     */
    fun parse(raw: String): List<Line> {
        if (raw.isBlank()) return emptyList()
        val tag = Regex("""\[(\d{1,2}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
        val out = ArrayList<Line>()
        raw.lineSequence().forEach { line ->
            val matches = tag.findAll(line).toList()
            val text = line.replace(tag, "").trim()
            if (matches.isEmpty()) {
                if (text.isNotEmpty()) out.add(Line(0L, text))
                return@forEach
            }
            matches.forEach { m ->
                val min = m.groupValues[1].toLongOrNull() ?: 0L
                val sec = m.groupValues[2].toLongOrNull() ?: 0L
                val fracRaw = m.groupValues[3]
                val frac = when (fracRaw.length) {
                    0 -> 0L
                    1 -> fracRaw.toLong() * 100
                    2 -> fracRaw.toLong() * 10
                    else -> fracRaw.take(3).toLong()
                }
                out.add(Line(min * 60_000 + sec * 1000 + frac, text))
            }
        }
        return out.filter { it.text.isNotBlank() }.sortedBy { it.timeMs }
    }

    /** 当前应该高亮哪一行 */
    fun indexAt(lines: List<Line>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var idx = -1
        for (i in lines.indices) {
            if (lines[i].timeMs <= positionMs) idx = i else break
        }
        return if (idx < 0) 0 else idx
    }

    /** 在线查歌词：先用“歌名 + 歌手”搜，再按时长挑最接近的；拿到就缓存下来 */
    fun fetchOnline(context: Context, track: MusicTrack, onDone: (List<Line>?, String) -> Unit) {
        val app = context.applicationContext
        scope.launch {
            try {
                val query = buildString {
                    append("?track_name=").append(enc(track.title))
                    if (track.artist.isNotBlank() && track.artist != "未知艺术家") {
                        append("&artist_name=").append(enc(track.artist))
                    }
                }
                val body = httpGet("$SEARCH_URL$query")
                val array = JSONArray(body)
                if (array.length() == 0) {
                    withContext(Dispatchers.Main) { onDone(null, "在线没找到这首歌的歌词") }
                    return@launch
                }
                var bestLrc: String? = null
                var bestScore = Double.MAX_VALUE
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    val synced = o.optString("syncedLyrics", "")
                    if (synced.isBlank()) continue
                    val durSec = o.optDouble("duration", 0.0)
                    val mine = track.durationMs / 1000.0
                    val score = if (durSec > 0 && mine > 0) kotlin.math.abs(durSec - mine) else 999.0
                    if (score < bestScore) {
                        bestScore = score
                        bestLrc = synced
                    }
                }
                val lrc = bestLrc
                if (lrc.isNullOrBlank()) {
                    withContext(Dispatchers.Main) { onDone(null, "这首歌只有纯文本歌词，暂不支持") }
                    return@launch
                }
                save(app, track, lrc)
                val lines = parse(lrc)
                withContext(Dispatchers.Main) { onDone(lines, "已联网匹配歌词") }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onDone(null, "联网查歌词失败：${e.message ?: "网络异常"}") }
            }
        }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun httpGet(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("User-Agent", "MusicSpectrum/2.7 (Android)")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw RuntimeException("HTTP $code")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
