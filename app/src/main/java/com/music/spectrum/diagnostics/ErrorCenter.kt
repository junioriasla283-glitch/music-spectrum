package com.music.spectrum.diagnostics

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 需要直接弹在画面上的严重错误（如 GL 初始化失败、录音链路起不来）。
 * 普通警告只进日志文件，不打扰使用。
 */
data class FatalError(
    val title: String,
    val detail: String,
    val timeMs: Long = System.currentTimeMillis(),
)

object ErrorCenter {

    private const val MAX_DETAIL_CHARS = 6000

    private val _fatalError = MutableStateFlow<FatalError?>(null)
    val fatalError: StateFlow<FatalError?> = _fatalError.asStateFlow()

    fun report(
        title: String,
        detail: String,
        throwable: Throwable? = null,
        fingerprint: String = title,
    ) {
        val stack = throwable?.let { "\n\n" + AppLog.stackTraceToString(it) }.orEmpty()
        val fullDetail = (detail + stack).take(MAX_DETAIL_CHARS)

        AppLog.e("FATAL", "$title | $detail", throwable)
        // 自动上报内部有同指纹冷却，不会因为连续报错刷爆日志桶
        LogUploader.uploadErrorAsync(fingerprint, title)

        _fatalError.value = FatalError(title, fullDetail)
    }

    fun dismiss() {
        _fatalError.value = null
    }
}
