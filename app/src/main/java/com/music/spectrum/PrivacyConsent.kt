package com.music.spectrum

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 首次启动隐私同意状态。
 *
 * - [STATUS_UNKNOWN]：还没选过，启动时先弹隐私门；
 * - [STATUS_ACCEPTED]：同意当前版本政策，允许崩溃/错误日志自动上报与启动静默更新检查；
 * - [STATUS_DECLINED]：暂不同意，仍可使用全部本地可视化功能，但不自动联网。
 *
 * 同意记录按政策版本分键（[KEY_PREFIX] + [POLICY_VERSION]）；以后政策有重大变更、
 * 需要重新征得同意时，递增 [POLICY_VERSION]，旧同意不会被当成新版本的同意。
 * 选择只保存在本机，撤回后回到未同意状态，不删除任何用户设置。
 */
object PrivacyConsent {
    const val POLICY_VERSION = "v2"

    private const val PREFS_NAME = "privacy_prefs"
    private const val KEY_PREFIX = "privacy_consent_"
    private const val KEY_ACCEPTED_AT_PREFIX = "privacy_consent_at_"

    const val STATUS_UNKNOWN = "unknown"
    const val STATUS_ACCEPTED = "accepted"
    const val STATUS_DECLINED = "declined"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun key() = KEY_PREFIX + POLICY_VERSION

    fun status(context: Context): String =
        when (prefs(context).getString(key(), null)) {
            STATUS_ACCEPTED -> STATUS_ACCEPTED
            STATUS_DECLINED -> STATUS_DECLINED
            else -> STATUS_UNKNOWN
        }

    fun isAccepted(context: Context): Boolean = status(context) == STATUS_ACCEPTED

    fun accept(context: Context) {
        prefs(context).edit()
            .putString(key(), STATUS_ACCEPTED)
            .putLong(KEY_ACCEPTED_AT_PREFIX + POLICY_VERSION, System.currentTimeMillis())
            .apply()
    }

    fun decline(context: Context) {
        prefs(context).edit()
            .putString(key(), STATUS_DECLINED)
            .apply()
    }

    /** 撤回同意：清除当前版本的选择，下次启动重新弹隐私门。 */
    fun reset(context: Context) {
        prefs(context).edit()
            .remove(key())
            .remove(KEY_ACCEPTED_AT_PREFIX + POLICY_VERSION)
            .apply()
    }
}

private val ConsentAccent = Color(0xFF42F0FF)
private val ConsentText = Color(0xE6FFFFFF)
private val ConsentSubText = Color(0xB3FFFFFF)
private val ConsentDivider = Color(0x26B8ECFF)
private val ConsentPanel = Color(0xF20B141C)

/**
 * 首次启动 / 手动重新授权时的隐私同意弹窗。
 *
 * 不允许点外部或返回键误关闭；“暂不同意”也会关闭弹窗进入应用（核心频谱功能完全本地可用），
 * 只是不进行崩溃自动上报和静默更新检查。完整政策通过 [onShowDoc] 打开。
 */
@Composable
fun PrivacyConsentDialog(
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onShowDoc: (InfoPage) -> Unit,
) {
    Dialog(
        onDismissRequest = { /* 必须明确选择，不允许误触关闭 */ },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = ConsentPanel,
            border = androidx.compose.foundation.BorderStroke(0.8.dp, Color(0x3342F0FF)),
            modifier = Modifier
                .fillMaxWidth(0.82f)
                .fillMaxHeight(0.86f),
        ) {
            Column(modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp)) {
                Text(
                    "隐私政策与用户协议",
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "更新日期：2026-12-29　版本：${PrivacyConsent.POLICY_VERSION}",
                    color = ConsentSubText,
                    fontSize = 11.5.sp,
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.8.dp)
                        .background(ConsentDivider),
                )
                Spacer(Modifier.height(12.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 8.dp),
                ) {
                    ConsentParagraph(
                        "欢迎使用音乐频谱显示器。在使用前，请知悉以下要点：",
                    )
                    ConsentBullet("麦克风、系统声音和你选择的本地音乐，只在本机实时分析成频谱画面，不录音、不保存、不上传音频。")
                    ConsentBullet("仅在你同意后，崩溃与错误文本日志才会自动上传到独立的腾讯云日志桶，用于排查闪退；你也可以随时在设置里手动导出或上传。")
                    ConsentBullet("同意后会在启动时静默检查一次新版本，安装包通过 Gitee 下载，是否安装由你决定。")
                    ConsentBullet("新版本第一次启动时会上报一条匿名更新统计（仅版本号与时间，不含设备信息），用于判断更新是否送达；可在“设置—系统”随时关闭。")
                    ConsentBullet("本应用无账号、无广告、无统计画像 SDK，不申请定位、通讯录和存储全盘权限。")
                    Spacer(Modifier.height(10.dp))
                    Row {
                        Text(
                            "查看完整《隐私政策》",
                            color = ConsentAccent,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onShowDoc(InfoPage.PRIVACY) }
                                .padding(vertical = 2.dp),
                        )
                        Spacer(Modifier.width(18.dp))
                        Text(
                            "《用户协议》",
                            color = ConsentAccent,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onShowDoc(InfoPage.TERMS) }
                                .padding(vertical = 2.dp),
                        )
                        Spacer(Modifier.width(18.dp))
                        Text(
                            "《免责声明》",
                            color = ConsentAccent,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onShowDoc(InfoPage.DISCLAIMER) }
                                .padding(vertical = 2.dp),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    ConsentParagraph(
                        "你可以“暂不同意”并继续使用全部本地频谱功能；仅自动日志上报与静默更新检查不会开启，之后可在“设置—关于与法律—隐私授权”中重新选择或撤回。",
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "暂不同意",
                        color = ConsentSubText,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onDecline)
                            .padding(horizontal = 18.dp, vertical = 11.dp),
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(ConsentAccent)
                            .clickable(onClick = onAccept)
                            .padding(horizontal = 30.dp, vertical = 11.dp),
                    ) {
                        Text(
                            "同意并继续",
                            color = Color(0xFF06222B),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConsentParagraph(text: String) {
    Text(
        text,
        color = ConsentText,
        fontSize = 13.sp,
        lineHeight = 22.sp,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

@Composable
private fun ConsentBullet(text: String) {
    Row(modifier = Modifier.padding(start = 2.dp, bottom = 8.dp)) {
        Box(
            modifier = Modifier
                .padding(top = 9.dp, end = 9.dp)
                .height(5.dp)
                .width(5.dp)
                .clip(RoundedCornerShape(50))
                .background(ConsentAccent),
        )
        Text(text, color = ConsentText, fontSize = 13.sp, lineHeight = 22.sp)
    }
}
