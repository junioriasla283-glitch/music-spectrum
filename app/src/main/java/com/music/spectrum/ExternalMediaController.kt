package com.music.spectrum

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import androidx.core.app.NotificationManagerCompat
import java.util.concurrent.Executors

/**
 * 轻量级系统通知监听服务（不读取、不上传任何通知内容），
 * 仅用于满足 Android 系统调用 MediaSessionManager.getActiveSessions() 的权限前提，
 * 以直接控制网易云音乐 / QQ音乐 / 酷狗 / Spotify 等外部音乐软件。
 */
class MediaControlNotificationListener : NotificationListenerService()

/**
 * 外部音乐软件统一媒体控制器：
 * 1. 优先使用 MediaSessionManager + MediaController.transportControls（兼容性最好、支持多播放器）
 * 2. 若未开启通知使用权或未找到活跃会话，自动回退到 AudioManager.dispatchMediaKeyEvent()
 */
object ExternalMediaController {
    private val executor = Executors.newSingleThreadExecutor()

    fun hasNotificationAccess(context: Context): Boolean {
        return try {
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        } catch (_: Exception) {
            false
        }
    }

    fun openNotificationAccessSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    /**
     * 显式暂停所有正在播放的外部音乐会话（仅发送 pause，不会误触发 play）。
     * 在切到本地音乐播放时调用，防止双音源同时出声。
     */
    fun pauseActive(context: Context) {
        val appCtx = context.applicationContext
        executor.execute {
            var pausedAny = false
            if (hasNotificationAccess(appCtx)) {
                try {
                    val mgr = appCtx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                    if (mgr != null) {
                        val component = ComponentName(appCtx, MediaControlNotificationListener::class.java)
                        val sessions = mgr.getActiveSessions(component)
                        for (c in sessions) {
                            if (c.packageName == appCtx.packageName) continue
                            val state = c.playbackState?.state
                            if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                                try {
                                    c.transportControls.pause()
                                    pausedAny = true
                                } catch (_: Exception) {
                                }
                            }
                        }
                    }
                } catch (_: SecurityException) {
                } catch (_: Exception) {
                }
            }
            if (!pausedAny) {
                try {
                    val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    if (am != null && am.isMusicActive) {
                        dispatchMediaKey(appCtx, KeyEvent.KEYCODE_MEDIA_PAUSE)
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    fun togglePlayPause(context: Context) {
        val appCtx = context.applicationContext
        executor.execute {
            val controller = pickBestController(appCtx)
            if (controller != null) {
                try {
                    val state = controller.playbackState?.state
                    if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                        controller.transportControls.pause()
                    } else {
                        controller.transportControls.play()
                    }
                    return@execute
                } catch (_: Exception) {
                }
            }
            dispatchMediaKey(appCtx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
    }

    fun skipToNext(context: Context) {
        val appCtx = context.applicationContext
        executor.execute {
            val controller = pickBestController(appCtx)
            if (controller != null) {
                try {
                    controller.transportControls.skipToNext()
                    return@execute
                } catch (_: Exception) {
                }
            }
            dispatchMediaKey(appCtx, KeyEvent.KEYCODE_MEDIA_NEXT)
        }
    }

    /** 外部播放器的当前进度与总时长（毫秒），拿不到就 null / 0 */
    data class ExternalPlayback(val positionMs: Long, val durationMs: Long)

    fun getPlayback(context: Context): ExternalPlayback? {
        val controller = pickBestController(context.applicationContext) ?: return null
        return try {
            val state = controller.playbackState ?: return null
            val speed = if (state.state == PlaybackState.STATE_PLAYING) state.playbackSpeed else 0f
            val since = (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime).coerceAtLeast(0L)
            val pos = (state.position + (since * speed).toLong()).coerceAtLeast(0L)
            val dur = try {
                controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            } catch (_: Exception) {
                0L
            }
            ExternalPlayback(pos, dur)
        } catch (_: Exception) {
            null
        }
    }

    /** 把外部播放器跳到指定位置；成功与否通过 onDone 回传 */
    fun seekTo(context: Context, positionMs: Long, onDone: (Boolean) -> Unit = {}) {
        val appCtx = context.applicationContext
        executor.execute {
            val controller = pickBestController(appCtx)
            if (controller != null) {
                try {
                    controller.transportControls.seekTo(positionMs.coerceAtLeast(0L))
                    onDone(true)
                    return@execute
                } catch (_: Exception) {
                }
            }
            onDone(false)
        }
    }

    /** 拖动进度并返回失败原因（用于提示用户到底卡在哪一步）。 */
    fun seekToDetailed(context: Context, positionMs: Long, onDone: (Boolean, String) -> Unit) {
        val appCtx = context.applicationContext
        executor.execute {
            if (!hasNotificationAccess(appCtx)) {
                onDone(false, "没开「通知使用权」，读不到其他播放器的进度，去设置里授权后再滑")
                return@execute
            }
            val controller = pickBestController(appCtx)
            if (controller == null) {
                onDone(false, "没找到正在播放的播放器，可能它已经停了或退出了")
                return@execute
            }
            val pkg = controller.packageName ?: ""
            val label = appLabel(appCtx, pkg)
            try {
                controller.transportControls.seekTo(positionMs.coerceAtLeast(0L))
                onDone(true, "")
            } catch (e: Exception) {
                onDone(false, "$label 没开放进度控制（不少在线音乐和视频 App 会锁掉），可以用上下滑切歌")
            }
        }
    }

    private fun appLabel(context: Context, pkg: String): String {
        if (pkg.isEmpty()) return "当前播放器"
        return try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            "当前播放器"
        }
    }

    fun getCurrentTrackInfo(context: Context): Pair<String, String>? {
        val controller = pickBestController(context.applicationContext) ?: return null
        return try {
            val md = controller.metadata ?: return null
            val title = md.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
            val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim().orEmpty()
            if (title.isEmpty() && artist.isEmpty()) null else (title to artist)
        } catch (_: Exception) {
            null
        }
    }

    fun skipToPrevious(context: Context) {
        val appCtx = context.applicationContext
        executor.execute {
            val controller = pickBestController(appCtx)
            if (controller != null) {
                try {
                    controller.transportControls.skipToPrevious()
                    return@execute
                } catch (_: Exception) {
                }
            }
            dispatchMediaKey(appCtx, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }
    }

    private fun pickBestController(context: Context): MediaController? {
        if (!hasNotificationAccess(context)) return null
        return try {
            val mgr = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                ?: return null
            val component = ComponentName(context, MediaControlNotificationListener::class.java)
            val sessions = mgr.getActiveSessions(component)
            if (sessions.isEmpty()) return null

            val external = sessions.filter { it.packageName != context.packageName }
            val candidates = external.ifEmpty { sessions }

            // 优先选正在播放/缓冲的会话，其次选暂停中的会话，最后取首个活跃会话
            candidates.firstOrNull {
                val s = it.playbackState?.state
                s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING
            } ?: candidates.firstOrNull {
                it.playbackState?.state == PlaybackState.STATE_PAUSED
            } ?: candidates.firstOrNull()
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun dispatchMediaKey(context: Context, keyCode: Int) {
        try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val now = SystemClock.uptimeMillis()
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        } catch (_: Exception) {
        }
    }
}
