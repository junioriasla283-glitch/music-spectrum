package com.music.spectrum

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * 亮度与媒体音量手势控制器
 * - 左侧边缘上下滑动：通过 WindowManager.LayoutParams.screenBrightness 调节应用亮度
 * - 右侧边缘上下滑动：通过 AudioManager.STREAM_MUSIC 调节媒体音量
 */
object EdgeControlHelper {

    fun getCurrentBrightness(activity: Activity?): Float {
        if (activity == null) return 0.6f
        val winVal = activity.window.attributes.screenBrightness
        if (winVal in 0.01f..1.0f) return winVal
        return try {
            val sysVal = Settings.System.getInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
            (sysVal / 255f).coerceIn(0.05f, 1.0f)
        } catch (_: Exception) {
            0.6f
        }
    }

    fun applyBrightness(activity: Activity?, brightness: Float): Float {
        val clamped = brightness.coerceIn(0.03f, 1.0f)
        if (activity != null) {
            val lp = activity.window.attributes
            lp.screenBrightness = clamped
            activity.window.attributes = lp
        }
        return clamped
    }

    fun getMediaVolumeRatio(context: Context): Float {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 0.5f
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        return (curVol.toFloat() / maxVol).coerceIn(0f, 1f)
    }

    fun applyMediaVolumeRatio(context: Context, ratio: Float): Float {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 0.5f
        val clamped = ratio.coerceIn(0f, 1f)
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val targetVol = (clamped * maxVol).roundToInt().coerceIn(0, maxVol)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
        return targetVol.toFloat() / maxVol
    }
}

/**
 * 亮度 / 音量平滑浮层指示器（松手后短暂保留并自动淡出）
 */
@Composable
fun GestureHudOverlay(
    visible: Boolean,
    label: String,
    progress: Float,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier,
    ) {
        val pct = (progress.coerceIn(0f, 1f) * 100).roundToInt()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0x66101822))
                .border(0.8.dp, Color(0x389BE8FF), RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Text(
                text = label,
                color = Color(0xE6FFFFFF),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Box(
                modifier = Modifier
                    .width(96.dp)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0x33FFFFFF)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0xFF00E5FF)),
                )
            }
            Text(
                text = "$pct%",
                color = Color(0xFF00E5FF),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
