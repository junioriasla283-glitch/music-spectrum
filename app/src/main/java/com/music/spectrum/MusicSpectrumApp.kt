package com.music.spectrum

import android.app.Application
import com.music.spectrum.diagnostics.AppLog
import com.music.spectrum.diagnostics.CrashReporter
import com.music.spectrum.diagnostics.LogUploader
import com.music.spectrum.diagnostics.UpdateStats

/**
 * 自用诊断：启动文件日志、崩溃捕获与上报初始化。
 */
class MusicSpectrumApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        LogUploader.init(this)
        CrashReporter.install(this)
        AppLog.i("App", "应用进程启动")
        // 新版本第一次启动上报一条匿名安装统计（开关在 设置·系统，默认开）
        runCatching {
            val settings = SettingsRepository(this).load()
            UpdateStats.reportIfNeeded(this, settings.updateStatsEnabled)
        }.onFailure { AppLog.w("App", "更新统计初始化失败：${it.message}") }
    }
}
