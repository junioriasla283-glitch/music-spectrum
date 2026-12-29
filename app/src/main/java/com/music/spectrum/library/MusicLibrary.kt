package com.music.spectrum.library

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** 音乐库里的一条曲目 */
data class MusicTrack(
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val folder: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val addedAt: Long,
    /** 同目录同名 .lrc 的 uri（SAF 扫描时才可能有） */
    val lrcUri: String? = null,
)

/**
 * 本地音乐库：扫描系统音乐库 / 用户添加的文件夹，做智能过滤后缓存成列表。
 *
 * 过滤口径（宁少勿滥）：
 * 1. 时长 1~25 秒：提示音、铃声、语音片段、微信语音，不算音乐；
 * 2. 时长超过 3 小时：整段录音、有声书；
 * 3. 文件名/标题/所在目录命中录音关键词（录音、record、voice、call、memo、audio- 等）；
 * 4. 读不到时长的保留（有些格式系统不返回），不做删除。
 * 同一个 uri 只留一条，列表按“加入时间倒序”，新加的永远在最上面。
 */
object MusicLibrary {

    private const val FILE_NAME = "music_library.json"
    private const val KEY_TRACKS = "tracks"
    private const val KEY_FOLDERS = "folders"
    private const val KEY_LAST_SCAN = "lastScanAt"

    private const val MIN_MUSIC_DURATION_MS = 25_000L
    private const val MIN_MUSIC_DURATION_RELAXED_MS = 60_000L
    private const val MAX_MUSIC_DURATION_MS = 3 * 60 * 60 * 1000L

    /** 命中即视为录音/语音，不进音乐列表 */
    private val RECORDING_HINTS = listOf(
        "录音", "录制", "语音", "通话", "微信", "麦克风",
        "record", "recorder", "recording", "voice", "voicememo", "memo",
        "call", "wechat", "weixin", "audio-", "aud-", "mic-", "new recording",
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val filteredBuffer = ArrayList<FilteredItem>(256)

    private fun noteFiltered(uri: String, title: String, durationMs: Long, reason: String) {
        if (filteredBuffer.size >= 3000) return
        if (filteredBuffer.any { it.uri == uri }) return
        filteredBuffer.add(FilteredItem(uri = uri, title = title, durationMs = durationMs, reason = reason))
    }

    var tracks by mutableStateOf<List<MusicTrack>>(emptyList())
        private set
    var folders by mutableStateOf<List<String>>(emptyList())
        private set
    var hiddenCount by mutableStateOf(0)
        private set
    var scanning by mutableStateOf(false)
        private set
    var scanScanned by mutableStateOf(0)
        private set
    var scanTotal by mutableStateOf(0)
        private set
    var lastScanAt by mutableStateOf(0L)
        private set
    /** 最近一次扫描结果提示，UI 消费后置空 */
    var notice by mutableStateOf<String?>(null)
        private set

    /** 被过滤清单（可逐个恢复），只保留最近一次扫描的结果 */
    var filteredItems by mutableStateOf<List<FilteredItem>>(emptyList())
        private set

    /** 扫描完成后的结算行，界面展示几秒后自动清掉 */
    var scanSummary by mutableStateOf<String?>(null)
        private set

    /** 最短音乐时长门槛（秒）：25 或 60 */
    var minDurationSec by mutableStateOf(25)
        private set

    data class FilteredItem(
        val uri: String,
        val title: String,
        val durationMs: Long,
        val reason: String,
    )

    fun consumeNotice() { notice = null }

    fun clearScanSummary() { scanSummary = null }

    fun setMinDurationSec(context: Context, seconds: Int) {
        minDurationSec = seconds.coerceIn(5, 300)
        save(context)
    }

    // ---------------- 读取与保存 ----------------

    fun load(context: Context) {
        if (tracks.isNotEmpty()) return
        val f = File(context.filesDir, FILE_NAME)
        if (!f.exists()) return
        runCatching {
            val root = JSONObject(f.readText())
            val array = root.optJSONArray(KEY_TRACKS) ?: JSONArray()
            val list = ArrayList<MusicTrack>(array.length())
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val track = fromJson(o) ?: continue
                list.add(track)
            }
            val folderArray = root.optJSONArray(KEY_FOLDERS) ?: JSONArray()
            val folderList = ArrayList<String>(folderArray.length())
            for (i in 0 until folderArray.length()) {
                folderArray.optString(i, "").takeIf { it.isNotBlank() }?.let { folderList.add(it) }
            }
            tracks = list.sortedByDescending { it.addedAt }
            folders = folderList
            lastScanAt = root.optLong(KEY_LAST_SCAN, 0L)
        }
    }

    private fun save(context: Context) {
        runCatching {
            val root = JSONObject()
            val array = JSONArray()
            tracks.forEach { array.put(toJson(it)) }
            root.put(KEY_TRACKS, array)
            val folderArray = JSONArray()
            folders.forEach { folderArray.put(it) }
            root.put(KEY_FOLDERS, folderArray)
            root.put(KEY_LAST_SCAN, lastScanAt)
            File(context.filesDir, FILE_NAME).writeText(root.toString())
        }
    }

    private fun toJson(t: MusicTrack) = JSONObject().apply {
        put("uri", t.uri)
        put("title", t.title)
        put("artist", t.artist)
        put("album", t.album)
        put("folder", t.folder)
        put("durationMs", t.durationMs)
        put("sizeBytes", t.sizeBytes)
        put("addedAt", t.addedAt)
        t.lrcUri?.let { put("lrcUri", it) }
    }

    private fun fromJson(o: JSONObject): MusicTrack? {
        val uri = o.optString("uri", "")
        if (uri.isBlank()) return null
        return MusicTrack(
            uri = uri,
            title = o.optString("title", ""),
            artist = o.optString("artist", ""),
            album = o.optString("album", ""),
            folder = o.optString("folder", ""),
            durationMs = o.optLong("durationMs", 0L),
            sizeBytes = o.optLong("sizeBytes", 0L),
            addedAt = o.optLong("addedAt", 0L),
            lrcUri = o.optString("lrcUri", "").takeIf { it.isNotBlank() },
        )
    }

    // ---------------- 过滤 ----------------

    private fun looksLikeRecording(text: String): Boolean {
        if (text.isBlank()) return false
        val lower = text.lowercase(Locale.getDefault())
        return RECORDING_HINTS.any { lower.contains(it) }
    }

    /** 返回过滤原因（null 表示保留）。门槛随时长设置变化，默认 25 秒 */
    private fun filterReason(title: String, fileName: String, folder: String, durationMs: Long): String? {
        val minMs = minDurationSec * 1000L
        if (durationMs in 1..minMs) return "时长只有 ${durationMs / 1000} 秒"
        if (durationMs > MAX_MUSIC_DURATION_MS) return "超过 3 小时"
        val probe = "$title\n$fileName\n$folder"
        if (looksLikeRecording(probe)) return "名字像录音/语音"
        return null
    }

    private fun shouldFilter(title: String, fileName: String, folder: String, durationMs: Long): Boolean =
        filterReason(title, fileName, folder, durationMs) != null

    // ---------------- 从“被过滤”里恢复 ----------------

    fun restore(context: Context, item: FilteredItem) {
        scope.launch {
            val meta = readMeta(context, Uri.parse(item.uri), "", applyFilter = false)
            val track = meta.track ?: return@launch
            withContext(Dispatchers.Main) {
                if (tracks.none { it.uri == track.uri }) {
                    tracks = (tracks + track.copy(addedAt = System.currentTimeMillis()))
                        .sortedByDescending { it.addedAt }
                }
                filteredItems = filteredItems.filterNot { it.uri == item.uri }
                hiddenCount = (hiddenCount - 1).coerceAtLeast(0)
                notice = "已恢复：${track.title}"
                save(context)
            }
        }
    }

    fun restoreAll(context: Context) {
        val list = filteredItems
        if (list.isEmpty()) return
        scope.launch {
            val restored = ArrayList<MusicTrack>()
            list.forEach { item ->
                val meta = runCatching { readMeta(context, Uri.parse(item.uri), "", applyFilter = false) }.getOrNull()
                meta?.track?.let { restored.add(it) }
            }
            withContext(Dispatchers.Main) {
                val existing = tracks.associateBy { it.uri }.toMutableMap()
                var added = 0
                val now = System.currentTimeMillis()
                restored.forEach { t ->
                    if (!existing.containsKey(t.uri)) {
                        existing[t.uri] = t.copy(addedAt = now)
                        added++
                    }
                }
                tracks = existing.values.sortedByDescending { it.addedAt }
                filteredItems = emptyList()
                hiddenCount = 0
                notice = "已全部恢复：新增 $added 首"
                save(context)
            }
        }
    }

    // ---------------- 合并 ----------------

    private fun merge(context: Context, incoming: List<MusicTrack>, filtered: Int, source: String) {
        val now = System.currentTimeMillis()
        val existing = tracks.associateBy { it.uri }.toMutableMap()
        var added = 0
        incoming.forEach { candidate ->
            val old = existing[candidate.uri]
            if (old == null) {
                existing[candidate.uri] = candidate.copy(addedAt = now)
                added++
            } else {
                // 已有条目只更新元数据，加入时间保持不变（列表位置稳定）
                existing[candidate.uri] = candidate.copy(addedAt = old.addedAt)
            }
        }
        tracks = existing.values.sortedByDescending { it.addedAt }
        lastScanAt = now
        save(context)
        hiddenCount = filtered
        filteredItems = filteredBuffer.toList()
        scanSummary = buildString {
            append("${source}完成：新增 $added 首，当前共 ${tracks.size} 首")
            if (filtered > 0) append("，过滤 $filtered 个")
        }
        notice = buildString {
            append("$source：新增 $added 首，共 ${tracks.size} 首")
            if (filtered > 0) append("，过滤 $filtered 个短音频/录音")
        }
    }

    // ---------------- 添加单个/多个文件 ----------------

    fun addFiles(context: Context, uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val found = ArrayList<MusicTrack>(uris.size)
            var filtered = 0
            uris.forEach { uri ->
                val meta = readMeta(context, uri)
                if (meta == null || meta.filtered) {
                    filtered++
                } else {
                    found.add(meta.track!!)
                }
            }
            withContext(Dispatchers.Main) { merge(context, found, filtered, "添加文件") }
        }
    }

    // ---------------- 添加文件夹（递归扫描） ----------------

    fun addFolder(context: Context, treeUri: Uri) {
        val key = treeUri.toString()
        if (!folders.contains(key)) {
            folders = folders + key
        }
        rescanFolder(context, treeUri)
    }

    private fun rescanFolder(context: Context, treeUri: Uri) {
        scope.launch {
            var filtered = 0
            val collected = ArrayList<MusicTrack>()
            try {
                val (tracks, dropped) = scanTree(context, treeUri) { scanned, total ->
                    scanScanned = scanned
                    scanTotal = total
                }
                filtered += dropped
                collected.addAll(tracks)
            } catch (_: Exception) {
            }
            withContext(Dispatchers.Main) { merge(context, collected, filtered, "添加文件夹") }
        }
    }

    fun rescanAll(context: Context) {
        if (scanning) return
        val folderList = folders
        scanning = true
        scanScanned = 0
        scanTotal = 0
        scope.launch {
            var filtered = 0
            val collected = ArrayList<MusicTrack>()
            try {
                folderList.forEach { folderKey ->
                    val result = scanTree(context, Uri.parse(folderKey)) { scanned, total ->
                        scanScanned = scanned
                        scanTotal = total
                    }
                    collected.addAll(result.first)
                    filtered += result.second
                }
                withContext(Dispatchers.Main) {
                    scanning = false
                    if (folderList.isEmpty()) {
                        notice = "还没有添加文件夹，点上方“添加文件夹”选一个音乐目录"
                    } else {
                        merge(context, collected, filtered, "重新扫描")
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    scanning = false
                    notice = "扫描失败：${e.message ?: "无法读取该目录"}"
                }
            }
        }
    }

    /** 扫描系统音乐库（全机音频，一次扫完，最快） */
    fun scanSystemLibrary(context: Context) {
        if (scanning) return
        scanning = true
        scanScanned = 0
        scanTotal = 0
        filteredBuffer.clear()
        scope.launch {
            val found = ArrayList<MusicTrack>()
            var filtered = 0
            try {
                val projection = arrayOf(
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.ALBUM,
                    MediaStore.Audio.Media.DURATION,
                    MediaStore.Audio.Media.SIZE,
                    MediaStore.Audio.Media.DISPLAY_NAME,
                    MediaStore.Audio.Media.DATA,
                )
                val cursor: Cursor? = context.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    "${MediaStore.Audio.Media.DATE_ADDED} DESC",
                )
                cursor?.use { c ->
                    val idIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val titleIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artistIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val albumIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                    val durIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                    val sizeIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                    val nameIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                    val dataIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                    scanTotal = c.count
                    while (c.moveToNext()) {
                        scanScanned++
                        val id = c.getLong(idIdx)
                        val uri = ContentUris.withAppendedId(
                            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                            id,
                        ).toString()
                        val title = c.getString(titleIdx) ?: ""
                        val name = c.getString(nameIdx) ?: ""
                        val path = runCatching { c.getString(dataIdx) }.getOrNull() ?: ""
                        val folder = path.substringBeforeLast('/', "").substringAfterLast('/')
                        val duration = c.getLong(durIdx)
                        val reason = filterReason(title, name, "${folder} $path", duration)
                        if (reason != null) {
                            filtered++
                            noteFiltered(uri, title.ifBlank { name.substringBeforeLast('.') }, duration, reason)
                            continue
                        }
                        found.add(
                            MusicTrack(
                                uri = uri,
                                title = title.ifBlank { name.substringBeforeLast('.') },
                                artist = c.getString(artistIdx)?.takeIf { it != "<unknown>" } ?: "未知艺术家",
                                album = c.getString(albumIdx) ?: "",
                                folder = folder,
                                durationMs = duration,
                                sizeBytes = c.getLong(sizeIdx),
                                addedAt = 0L,
                            ),
                        )
                    }
                }
                withContext(Dispatchers.Main) {
                    scanning = false
                    merge(context, found, filtered, "系统音乐库")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    scanning = false
                    notice = "扫描系统音乐库失败：${e.message ?: "没有读取音频的权限"}"
                }
            }
        }
    }

    private data class MetaResult(val track: MusicTrack?, val filtered: Boolean)

    private fun readMeta(context: Context, uri: Uri, fallbackFolder: String = "", applyFilter: Boolean = true): MetaResult {
        val resolver = context.contentResolver
        var name = uri.lastPathSegment ?: ""
        var size = 0L
        runCatching {
            resolver.query(uri, null, null, null, null)?.use { c ->
                val nameIdx = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                if (c.moveToFirst()) {
                    if (nameIdx >= 0) c.getString(nameIdx)?.let { name = it }
                    if (sizeIdx >= 0) size = c.getLong(sizeIdx)
                }
            }
        }
        var title = name.substringBeforeLast('.')
        var artist = "未知艺术家"
        var album = ""
        var duration = 0L
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }?.let { title = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }?.let { artist = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() }?.let { album = it }
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            // 读不到元数据就按文件名走，时长未知则不参与“太短”过滤
        } finally {
            runCatching { retriever.release() }
        }
        if (applyFilter) {
            val reason = filterReason(title, name, fallbackFolder, duration)
            if (reason != null) {
                noteFiltered(uri.toString(), title.ifBlank { name.substringBeforeLast('.') }, duration, reason)
                return MetaResult(null, true)
            }
        }
        return MetaResult(
            MusicTrack(
                uri = uri.toString(),
                title = title,
                artist = artist,
                album = album,
                folder = fallbackFolder,
                durationMs = duration,
                sizeBytes = size,
                addedAt = System.currentTimeMillis(),
            ),
            false,
        )
    }

    /** 递归扫描一个 SAF 目录树，回调进度 */
    private data class DocChild(val id: String, val name: String, val mime: String, val size: Long)

    /** 递归扫描一个 SAF 目录树，回调进度；同目录同名 .lrc 会一起绑定 */
    private fun scanTree(
        context: Context,
        treeUri: Uri,
        onProgress: (scanned: Int, total: Int) -> Unit,
    ): Pair<List<MusicTrack>, Int> {
        val resolver = context.contentResolver
        val found = ArrayList<MusicTrack>()
        var filtered = 0
        var scanned = 0
        var total = 0

        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return found to filtered
        val rootFolderName = runCatching {
            resolver.query(
                DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId),
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull().orEmpty()

        val stack = ArrayDeque<Pair<String, String>>() // docId to 目录名
        stack.addLast(rootDocId to rootFolderName)

        while (stack.isNotEmpty()) {
            val (docId, folderName) = stack.removeLast()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val cursor = runCatching {
                resolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_SIZE,
                    ),
                    null, null, null,
                )
            }.getOrNull() ?: continue

            val children = ArrayList<DocChild>()
            cursor.use { c ->
                while (c.moveToNext()) {
                    val childId = c.getString(0) ?: continue
                    val childName = c.getString(1) ?: ""
                    val mime = c.getString(2) ?: ""
                    val size = if (c.isNull(3)) 0L else c.getLong(3)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        stack.addLast(childId to childName)
                    } else {
                        children.add(DocChild(childId, childName, mime, size))
                    }
                }
            }

            // 先把本目录里的 .lrc 全部找出来，音频按“同名”配歌词
            val lrcByName = HashMap<String, String>()
            children.forEach { child ->
                if (child.name.endsWith(".lrc", ignoreCase = true)) {
                    lrcByName[child.name.substringBeforeLast('.').lowercase(Locale.getDefault())] = child.id
                }
            }

            children.forEach { child ->
                if (!child.mime.startsWith("audio/") && !isAudioName(child.name)) return@forEach
                scanned++
                total = maxOf(total, scanned)
                if (scanned % 20 == 0) onProgress(scanned, total)
                val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, child.id)
                val meta = readMeta(context, uri, folderName)
                if (meta.filtered || meta.track == null) {
                    filtered++
                } else {
                    val base = child.name.substringBeforeLast('.').lowercase(Locale.getDefault())
                    val lrcDocId = lrcByName[base]
                    val lrcUri = lrcDocId?.let { DocumentsContract.buildDocumentUriUsingTree(treeUri, it).toString() }
                    found.add(
                        meta.track.copy(
                            sizeBytes = if (child.size > 0) child.size else meta.track.sizeBytes,
                            lrcUri = lrcUri,
                        ),
                    )
                }
            }
        }
        onProgress(scanned, total)
        return found to filtered
    }

    private fun isAudioName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.getDefault())
        return ext in setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "wma", "ape", "mp4a", "mka")
    }

    // ---------------- 增删 ----------------

    /** 正在核对“文件还在不在”，界面用来把刷新按钮改成“核对中…” */
    var pruning by mutableStateOf(false)
        private set
    private var lastPruneAt = 0L

    /** 这条曲目对应的文件还能不能打开：能打开就算在，打不开就算没了 */
    private fun stillThere(context: Context, uriString: String): Boolean {
        val uri = Uri.parse(uriString)
        val scheme = uri.scheme
        if (scheme == null || scheme == "file") {
            val path = uri.path ?: return false
            return File(path).exists()
        }
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 把“文件已经被删掉”的曲目从列表里摘掉。
     * 返回清掉的条数；返回 -1 表示整张列表全都打不开（多半是存储没挂上或权限被收回），什么都没动。
     */
    private suspend fun pruneNow(context: Context): Int = withContext(Dispatchers.IO) {
        val snapshot = tracks
        if (snapshot.isEmpty()) return@withContext 0
        val alive = ArrayList<MusicTrack>(snapshot.size)
        var dead = 0
        snapshot.forEach { t ->
            if (stillThere(context, t.uri)) alive.add(t) else dead++
        }
        if (dead == 0) return@withContext 0
        if (alive.isEmpty() && snapshot.size > 3) return@withContext -1
        withContext(Dispatchers.Main) {
            tracks = alive
            save(context)
        }
        dead
    }

    /**
     * 轻量核对：只检查文件在不在，不重新扫描。
     * [auto] = true 是在打开面板时顺手做的，静默、十几秒内不重复做。
     */
    fun pruneMissing(context: Context, auto: Boolean = false) {
        if (pruning || scanning) return
        val now = System.currentTimeMillis()
        if (auto && now - lastPruneAt < 15_000L) return
        lastPruneAt = now
        pruning = true
        scope.launch {
            val removed = pruneNow(context)
            withContext(Dispatchers.Main) {
                pruning = false
                when {
                    removed > 0 -> notice = "已清掉 $removed 首：文件已经不在手机里了"
                    removed < 0 -> notice = "文件全都读不到，像是存储没挂上或权限被收回，这次没动列表"
                    auto -> Unit
                    else -> notice = "核对完了，列表都是能放的"
                }
            }
        }
    }

    /**
     * 用户点“刷新”：先摘掉已经没了的，再把添加过的文件夹重扫一遍补上新加的。
     */
    fun refresh(context: Context) {
        if (pruning || scanning) return
        lastPruneAt = System.currentTimeMillis()
        pruning = true
        scope.launch {
            val removed = pruneNow(context)
            withContext(Dispatchers.Main) {
                pruning = false
                if (removed > 0) notice = "已清掉 $removed 首：文件已经不在手机里了"
                else if (removed < 0) notice = "文件全都读不到，像是存储没挂上或权限被收回，这次没动列表"
            }
            if (folders.isNotEmpty()) {
                rescanAll(context)
            } else if (removed == 0) {
                withContext(Dispatchers.Main) { notice = "刷新完了，列表都是能放的" }
            }
        }
    }

    fun removeTrack(context: Context, uri: String) {
        tracks = tracks.filterNot { it.uri == uri }
        save(context)
    }

    fun removeFolder(context: Context, folderUri: String) {
        folders = folders.filterNot { it == folderUri }
        save(context)
    }

    /** 搜索：标题/艺术家/专辑/目录/文件名，空格分词，全部命中才算 */
    fun search(source: List<MusicTrack>, query: String): List<MusicTrack> {
        val q = query.trim()
        if (q.isEmpty()) return source
        val tokens = q.split(' ', '\u3000').filter { it.isNotBlank() }
        return source.filter { t ->
            val haystack = "${t.title}\n${t.artist}\n${t.album}\n${t.folder}\n${t.uri}".lowercase(Locale.getDefault())
            tokens.all { haystack.contains(it.lowercase(Locale.getDefault())) }
        }
    }

    fun formatDuration(ms: Long): String {
        if (ms <= 0) return "--:--"
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format(Locale.CHINA, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.CHINA, "%d:%02d", m, s)
    }

    fun formatSize(bytes: Long): String = when {
        bytes <= 0 -> ""
        bytes >= 1024L * 1024L * 1024L -> String.format(Locale.CHINA, "%.1f GB", bytes / 1024.0 / 1024.0 / 1024.0)
        bytes >= 1024L * 1024L -> String.format(Locale.CHINA, "%.1f MB", bytes / 1024.0 / 1024.0)
        else -> String.format(Locale.CHINA, "%d KB", bytes / 1024)
    }

    fun hasAudioPermission(context: Context): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            android.Manifest.permission.READ_MEDIA_AUDIO
        } else {
            android.Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return androidx.core.content.ContextCompat.checkSelfPermission(context, permission) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    fun audioPermissionName(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            android.Manifest.permission.READ_MEDIA_AUDIO
        } else {
            android.Manifest.permission.READ_EXTERNAL_STORAGE
        }
}
