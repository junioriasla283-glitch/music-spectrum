package com.music.spectrum.diagnostics

import android.app.Application

/**
 * 捕获未处理崩溃：同步落盘 + 记录待补传标记，然后交回系统默认处理器。
 * 真正的网络上报放在下次启动，避免在濒死进程的主线程上联网。
 */
object CrashReporter {

    private const val PREFS = "music_diagnostics"
    private const val KEY_PENDING_CRASH_AT = "pending_crash_at"
    private const val KEY_DIALOG_CRASH_AT = "crash_dialog_shown_at"

    fun install(app: Application) {
        val prefs = app.getSharedPreferences(PREFS, 0)
        val previous = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val now = System.currentTimeMillis()
                prefs.edit().putLong(KEY_PENDING_CRASH_AT, now).apply()
                AppLog.writeBlocking(
                    "E",
                    "CRASH",
                    "线程 ${thread.name} 发生未捕获异常（待下次启动上报）",
                    throwable,
                )
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    /** 读取待补传崩溃时间；只有上传成功后才清除。 */
    fun getPendingCrashAt(app: Application): Long? {
        val at = app.getSharedPreferences(PREFS, 0).getLong(KEY_PENDING_CRASH_AT, 0L)
        return if (at > 0L) at else null
    }

    fun clearPendingCrash(app: Application) {
        app.getSharedPreferences(PREFS, 0).edit().remove(KEY_PENDING_CRASH_AT).apply()
    }

    /** 崩溃提示只对同一次崩溃展示一次；没网导致后台补传失败时不重复弹窗。 */
    fun shouldShowCrashDialog(app: Application, crashAt: Long): Boolean {
        val shownAt = app.getSharedPreferences(PREFS, 0).getLong(KEY_DIALOG_CRASH_AT, 0L)
        return shownAt != crashAt
    }

    fun markCrashDialogShown(app: Application, crashAt: Long) {
        app.getSharedPreferences(PREFS, 0).edit().putLong(KEY_DIALOG_CRASH_AT, crashAt).apply()
    }
}
