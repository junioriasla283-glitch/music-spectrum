package com.music.spectrum

import android.app.Application
import com.music.spectrum.diagnostics.AppLog
import com.music.spectrum.diagnostics.CrashReporter
import com.music.spectrum.diagnostics.LogUploader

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
    }
}
