package com.music.spectrum

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

/**
 * 同进程桥接对象：将前台服务捕获的 PCM 帧直接推送给 MainActivity 中的 FFT 频谱管线，
 * 并回传运行状态、授权失效与静音/DRM 检测提示。
 */
internal object SystemAudioBridge {
    @Volatile var isRunning: Boolean = false
    @Volatile var onPcmFrame: ((ShortArray, Int) -> Unit)? = null
    @Volatile var onStateChanged: ((Boolean) -> Unit)? = null
    @Volatile var onProjectionStopped: (() -> Unit)? = null
    @Volatile var onSilentAudioDetected: (() -> Unit)? = null
    @Volatile var onError: ((String) -> Unit)? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    fun notifyRunning(running: Boolean) {
        isRunning = running
        mainHandler.post { onStateChanged?.invoke(running) }
    }

    fun notifyProjectionStopped() {
        mainHandler.post { onProjectionStopped?.invoke() }
    }

    fun notifySilentAudio() {
        mainHandler.post { onSilentAudioDetected?.invoke() }
    }

    fun notifyError(message: String) {
        com.music.spectrum.diagnostics.AppLog.w("SystemAudio", message)
        // 同类提示 5 分钟内只自动上报一次，避免授权取消等重复弹窗刷日志
        com.music.spectrum.diagnostics.LogUploader.uploadErrorAsync(
            fingerprint = "sysaudio:" + message.take(48),
            reason = "system_audio_error",
        )
        mainHandler.post { onError?.invoke(message) }
    }
}

/**
 * Android 10+ (API 29+) 系统音频捕获前台服务
 *
 * 注意 Android 14+ (API 34+) 强制顺序：
 * 1. 必须先调用 startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
 * 2. 再调用 MediaProjectionManager.getMediaProjection(resultCode, data)
 * 3. 在开始录音/捕获之前必须先调用 mediaProjection.registerCallback(...)
 */
class SystemAudioCaptureService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var mediaProjection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null
    private var projectionCallback: MediaProjection.Callback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCaptureAndSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    SystemAudioBridge.notifyError("系统音频捕获需要 Android 10（API 29）及以上版本")
                    stopSelf()
                    return START_NOT_STICKY
                }

                // 第一步：Android 14+ 必须在获取 MediaProjection 之前先启动 mediaProjection 类型前台服务
                startForegroundCompat()

                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    SystemAudioBridge.notifyError("未获得屏幕录制/音频捕获授权")
                    stopCaptureAndSelf()
                    return START_NOT_STICKY
                }

                startCaptureInternal(resultCode, resultData)
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundCompat() {
        ensureNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "系统音频频谱分析",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "用于实时分析其他应用正在播放的音频频谱，不录制或保存屏幕画面"
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = createStopIntent(this)
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("正在分析系统音频频谱")
            .setContentText("仅读取播放混音用于 FFT 频谱绘制，不保存画面")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "停止", stopPendingIntent)
            .build()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    @SuppressLint("MissingPermission")
    private fun startCaptureInternal(resultCode: Int, resultData: Intent) {
        stopCaptureResources()

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (projectionManager == null) {
            SystemAudioBridge.notifyError("当前设备不支持 MediaProjection 服务")
            stopCaptureAndSelf()
            return
        }

        val projection = try {
            projectionManager.getMediaProjection(resultCode, resultData)
        } catch (e: Exception) {
            SystemAudioBridge.notifyError("获取系统音频授权失败：${e.message}")
            stopCaptureAndSelf()
            return
        }

        if (projection == null) {
            SystemAudioBridge.notifyError("系统未返回有效的 MediaProjection 实例")
            stopCaptureAndSelf()
            return
        }

        // 第二步：Android 14+ 强制要求先注册 Callback，再创建/启动捕获
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                // 授权被用户撤销或系统回收令牌时，清理资源并通知 UI 提示重新授权
                SystemAudioBridge.notifyProjectionStopped()
                stopCaptureAndSelf()
            }
        }
        projection.registerCallback(callback, mainHandler)
        projectionCallback = callback
        mediaProjection = projection

        // 第三步：构建 AudioPlaybackCaptureConfiguration，仅捕获媒体/游戏/未知类型音频，
        // 自动排除通话（USAGE_VOICE_COMMUNICATION）、闹钟、铃声与通知提示音。
        // 注：Android SDK 不存在 PrivacyLevel.PRIVACY_LEVEL_PRIVACY_SENSITIVE；
        // 应用隐私/DRM 限制由播放方控制（ALLOW_CAPTURE_BY_NONE 等），捕获方无法强行绕过。
        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()

        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) {
            SystemAudioBridge.notifyError("当前设备不支持 44.1kHz / 16bit 系统音频捕获")
            stopCaptureAndSelf()
            return
        }
        val bufferSize = max(minBuffer * 2, FFT_FRAME_SIZE * 4)

        val recorder = try {
            AudioRecord.Builder()
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(bufferSize)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()
        } catch (e: Exception) {
            SystemAudioBridge.notifyError("系统音频 AudioRecord 初始化失败：${e.message}")
            stopCaptureAndSelf()
            return
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            SystemAudioBridge.notifyError("系统音频捕获未能初始化，请确认已授予录音与屏幕投射权限")
            stopCaptureAndSelf()
            return
        }

        try {
            recorder.startRecording()
        } catch (e: Exception) {
            recorder.release()
            SystemAudioBridge.notifyError("启动系统音频捕获失败：${e.message}")
            stopCaptureAndSelf()
            return
        }

        audioRecord = recorder
        SystemAudioBridge.notifyRunning(true)

        // 第四步：后台 IO 协程持续读取 PCM（44.1kHz / 16bit / 单声道，直接送入 FFT 无需重采样）
        captureJob = serviceScope.launch {
            val pcmShort = ShortArray(FFT_FRAME_SIZE)
            var consecutiveSilentFrames = 0
            var silentNotified = false

            try {
                while (isActive) {
                    val readCount = recorder.read(pcmShort, 0, pcmShort.size)
                    when {
                        readCount > 0 -> {
                            var peak = 0
                            for (i in 0 until readCount) {
                                val v = abs(pcmShort[i].toInt())
                                if (v > peak) peak = v
                            }
                            if (peak == 0) {
                                consecutiveSilentFrames += 1
                                if (consecutiveSilentFrames >= SILENT_FRAME_THRESHOLD && !silentNotified) {
                                    silentNotified = true
                                    SystemAudioBridge.notifySilentAudio()
                                }
                            } else {
                                consecutiveSilentFrames = 0
                                silentNotified = false
                            }
                            SystemAudioBridge.onPcmFrame?.invoke(pcmShort, readCount)
                        }
                        readCount == AudioRecord.ERROR_INVALID_OPERATION ||
                            readCount == AudioRecord.ERROR_BAD_VALUE ||
                            readCount == AudioRecord.ERROR_DEAD_OBJECT -> {
                            SystemAudioBridge.notifyProjectionStopped()
                            stopCaptureAndSelf()
                            break
                        }
                        else -> delay(12)
                    }
                }
            } catch (_: Exception) {
                // 正常取消或停止
            }
        }
    }

    private fun stopCaptureResources() {
        captureJob?.cancel()
        captureJob = null

        audioRecord?.let { rec ->
            try {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            } catch (_: Exception) {}
            try { rec.release() } catch (_: Exception) {}
        }
        audioRecord = null

        val projection = mediaProjection
        val callback = projectionCallback
        mediaProjection = null
        projectionCallback = null
        if (projection != null) {
            if (callback != null) {
                try { projection.unregisterCallback(callback) } catch (_: Exception) {}
            }
            try { projection.stop() } catch (_: Exception) {}
        }
    }

    private fun stopCaptureAndSelf() {
        stopCaptureResources()
        SystemAudioBridge.notifyRunning(false)
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {}
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 用户从最近任务划掉「完全退出软件」时才停止系统音频捕获并释放授权
        stopCaptureAndSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        stopCaptureResources()
        SystemAudioBridge.notifyRunning(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.music.spectrum.action.START_SYSTEM_AUDIO"
        const val ACTION_STOP = "com.music.spectrum.action.STOP_SYSTEM_AUDIO"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "system_audio_capture"
        private const val NOTIFICATION_ID = 2001
        private const val SAMPLE_RATE = 44100
        private const val FFT_FRAME_SIZE = 512
        // 约 2.5 秒连续全零（44100 / 512 ≈ 86 fps * 2.5s ≈ 215 帧）
        private const val SILENT_FRAME_THRESHOLD = 220

        fun createStartIntent(context: Context, resultCode: Int, data: Intent): Intent =
            Intent(context, SystemAudioCaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }

        fun createStopIntent(context: Context): Intent =
            Intent(context, SystemAudioCaptureService::class.java).apply {
                action = ACTION_STOP
            }
    }
}
