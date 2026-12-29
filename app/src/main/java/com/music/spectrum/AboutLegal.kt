package com.music.spectrum

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 「关于与法律」：应用简介、作者与反馈、隐私政策、用户协议。
 *
 * 纯本地静态内容，不联网、不引第三方富文本库；配色与设置浮层保持同一套深色青色风格。
 * 法律文本以简体中文为准。
 */
enum class InfoPage { INTRO, AUTHOR, PRIVACY, TERMS }

private val InfoAccent = Color(0xFF42F0FF)
private val InfoText = Color(0xE6FFFFFF)
private val InfoSubText = Color(0xB3FFFFFF)
private val InfoDivider = Color(0x26B8ECFF)
private val InfoPanel = Color(0xF20B141C)

private const val CONTACT_EMAIL = "1531158512@qq.com"
private const val LEGAL_UPDATED = "2026-12-29"
private const val PRIVACY_VERSION = "v2"

private data class LegalSection(
    val h: String,
    val paragraphs: List<String> = emptyList(),
    val bullets: List<String> = emptyList(),
)

private data class LegalDoc(
    val title: String,
    val intro: String,
    val sections: List<LegalSection>,
)

@Composable
fun InfoDialogHost(page: InfoPage, onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = InfoPanel,
            border = androidx.compose.foundation.BorderStroke(0.8.dp, Color(0x3342F0FF)),
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .fillMaxHeight(0.92f),
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = when (page) {
                            InfoPage.INTRO -> "功能简介"
                            InfoPage.AUTHOR -> "作者与反馈"
                            InfoPage.PRIVACY -> "隐私政策"
                            InfoPage.TERMS -> "用户协议"
                        },
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x28FFFFFF))
                            .border(0.8.dp, InfoDivider, RoundedCornerShape(10.dp))
                            .clickable(onClick = onClose)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Text("关闭", color = InfoAccent, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.8.dp)
                        .background(InfoDivider),
                )
                Spacer(Modifier.height(12.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 8.dp),
                ) {
                    when (page) {
                        InfoPage.INTRO -> IntroContent()
                        InfoPage.AUTHOR -> AuthorContent()
                        InfoPage.PRIVACY -> LegalContent(MusicLegal.privacy)
                        InfoPage.TERMS -> LegalContent(MusicLegal.terms)
                    }
                }
            }
        }
    }
}

@Composable
private fun IntroContent() {
    IntroBox(MusicLegal.intro)
    Spacer(Modifier.height(14.dp))
    MusicLegal.introHighlights.forEach {
        BulletLine(it)
    }
    Spacer(Modifier.height(10.dp))
    BodyText(MusicLegal.introNote)
}

/** 分节卡片：与辰光时钟「关于本软件」一致的圆角卡片 + 标题行 + 细分隔线。 */
@Composable
private fun InfoCard(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0x14FFFFFF))
            .border(0.8.dp, InfoDivider, RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color(0x3342F0FF))
                    .border(0.8.dp, InfoAccent.copy(alpha = 0.45f), RoundedCornerShape(7.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text("i", color = InfoAccent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(9.dp))
            Text(title, color = Color.White, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.8.dp)
                .background(InfoDivider),
        )
        Spacer(Modifier.height(12.dp))
        content()
    }
}

/** 标题行：圆形头像配细描边；标题用应用名，副标题走统一口径。 */
@Composable
private fun AuthorIdentity() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(
            painter = painterResource(R.drawable.author_avatar),
            contentDescription = "作者头像",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .border(1.dp, InfoAccent.copy(alpha = 0.35f), CircleShape),
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = "音乐频谱显示器",
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "个人开发者 · 设计、开发与维护均为一人完成",
                color = InfoText,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
    }
}

@Composable
private fun AuthorContent() {
    val context = LocalContext.current

    InfoCard(title = "关于本软件 · 私人定制品") {
        AuthorIdentity()
        Spacer(Modifier.height(12.dp))
        BodyText(MusicLegal.authorBody)
    }

    Spacer(Modifier.height(12.dp))

    InfoCard(title = "反馈与交流") {
        Text("反馈邮箱", color = InfoAccent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(
            text = CONTACT_EMAIL,
            color = InfoText,
            fontSize = 14.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable { sendFeedbackEmail(context) }
                .padding(vertical = 2.dp),
        )
    }
}

@Composable
private fun LegalContent(doc: LegalDoc) {
    Text(doc.title, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
    Spacer(Modifier.height(6.dp))
    Text(
        "更新日期：$LEGAL_UPDATED　版本：$PRIVACY_VERSION",
        color = InfoSubText,
        fontSize = 11.5.sp,
    )
    Spacer(Modifier.height(14.dp))
    IntroBox(doc.intro)
    doc.sections.forEach { section ->
        Spacer(Modifier.height(16.dp))
        Text(
            section.h,
            color = Color.White,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(7.dp))
        section.paragraphs.forEach { BodyText(it) }
        section.bullets.forEach { BulletLine(it) }
    }
    Spacer(Modifier.height(18.dp))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(0.8.dp)
            .background(InfoDivider),
    )
    Spacer(Modifier.height(10.dp))
    BodyText("联系邮箱：$CONTACT_EMAIL")
}

@Composable
private fun IntroBox(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x1A42F0FF))
            .border(0.8.dp, Color(0x4742F0FF), RoundedCornerShape(12.dp))
            .padding(13.dp),
    ) {
        Text(text, color = InfoText, fontSize = 13.sp, lineHeight = 22.sp)
    }
}

@Composable
private fun BodyText(text: String) {
    Text(
        text,
        color = InfoText,
        fontSize = 13.sp,
        lineHeight = 22.sp,
        modifier = Modifier.padding(bottom = 7.dp),
    )
}

@Composable
private fun BulletLine(text: String) {
    Row(modifier = Modifier.padding(start = 4.dp, bottom = 7.dp)) {
        Box(
            modifier = Modifier
                .padding(top = 9.dp, end = 9.dp)
                .size(5.dp)
                .clip(RoundedCornerShape(50))
                .background(InfoAccent),
        )
        Text(text, color = InfoText, fontSize = 13.sp, lineHeight = 22.sp)
    }
}

private fun sendFeedbackEmail(context: Context) {
    val intent = Intent(
        Intent.ACTION_SENDTO,
        Uri.parse("mailto:$CONTACT_EMAIL"),
    ).putExtra(Intent.EXTRA_SUBJECT, "音乐频谱显示器 反馈与建议")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

private object MusicLegal {
    const val intro =
        "音乐频谱显示器是一款纯黑沉浸、强制横屏的 2D 音乐频谱可视化工具。它把麦克风、系统播放声音或你选择的本地音乐，实时变成跳动的频谱柱、山峰波形与光效，可当作桌面氛围灯或音乐摆件使用。"

    val introHighlights = listOf(
        "多种 2D 频谱样式与配色，光效、律动强度、灵敏度均可调节；",
        "支持麦克风/环境声、系统声音捕获、本地音频文件三种来源；",
        "横屏常亮、顶部时钟、镜面倒影、手势操作与快捷设置磁贴；",
        "免费、无广告、无账号；声音只在本机实时分析成画面，不录音、不上传音频。",
    )

    const val introNote =
        "本应用不提供音频录制、保存或下载功能，所有可视化均在你的设备本地完成。"

    const val authorBody =
        "本软件由个人独立开发，仅供日常使用与交流。使用问题或建议可通过下方反馈邮箱发送。未经许可，请勿商用、倒卖或冒充官方版本。"

    val privacy = LegalDoc(
        title = "隐私政策",
        intro = "音乐频谱显示器（以下简称“本应用”，包名 com.music.spectrum）是一款音频频谱可视化工具。本应用不提供注册登录，没有账号体系，不含广告 SDK，也不接入广告画像或统计追踪 SDK。请在使用麦克风、系统声音捕获及联网功能前完整阅读本政策。",
        sections = listOf(
            LegalSection(
                h = "一、声音与音频（核心说明）",
                paragraphs = listOf(
                    "1. 麦克风/环境声、系统播放声音以及你选择的本地音频，均只在设备内存中进行实时音频分析（如 FFT 频谱计算）并渲染为画面。本应用不录音、不保存音频文件、不上传音频，也不识别你说了什么或播放的是什么歌曲。",
                    "2. 本地音频通过系统文件选择器（SAF）由你主动选择，本应用不会扫描或读取你的整个音乐库与存储。",
                    "3. 系统声音捕获通过安卓 MediaProjection 能力实现，需要你在系统弹窗中明确授权，并通过前台服务和常驻通知保持运行；你可以随时停止捕获或撤销授权。",
                ),
            ),
            LegalSection(
                h = "二、本地设置",
                paragraphs = listOf(
                    "你的频谱样式、配色、光效、律动、时钟、性能档位等偏好，通过系统本地存储（SharedPreferences 等）保存在设备上，不会上传到本应用自有服务器，因为本应用没有这类业务服务器。",
                ),
            ),
            LegalSection(
                h = "三、诊断日志与崩溃信息",
                paragraphs = listOf(
                    "1. 应用运行日志、错误堆栈、设备型号、系统版本、应用版本，以及一个随机生成或由 ANDROID_ID 截断得到的匿名标识，会先保存在本机。",
                    "2. 发生崩溃或反复出错时，相关文本日志可能自动上传到独立的腾讯云对象存储（COS）日志桶，用于开发者排查闪退与采集失败；你也可以在“设置—诊断与帮助”中手动导出或上传日志。",
                    "3. 日志是文本诊断信息，不包含麦克风录音、系统声音或你选择的歌曲文件本身；但可能包含操作状态、技术参数，以及偶尔出现的文件名或内容标识。请勿在反馈中加入身份证号、银行卡号等与故障无关的敏感信息。",
                ),
            ),
            LegalSection(
                h = "四、应用更新",
                paragraphs = listOf(
                    "本应用提供应用内更新。启动后会静默请求一次版本清单（托管于腾讯云 COS）；发现新版本时，安装包通过 Gitee（gitee.com）下载。上述请求会向服务方暴露你的网络 IP、请求时间和应用版本号，不涉及你的位置、账号或音频内容。",
                    "安装包下载完成并经系统安装器校验后，是否安装由你本人决定；本应用不会在后台静默安装任何程序。",
                    "新版本第一次启动时，会向同一独立日志桶上报一条匿名更新统计，内容仅含版本号、版本名、上一版本号与上报时间，用于判断更新是否真正送达；不含设备标识、账号、机型，也不含任何音频或文件信息。你可在“设置—系统—更新使用统计”关闭；关闭后不再上报。",
                ),
            ),
            LegalSection(
                h = "五、系统权限清单",
                paragraphs = listOf("为实现频谱与控制功能，本应用可能申请以下权限，均可由你决定是否授予，并可在系统设置中随时撤销："),
                bullets = listOf(
                    "麦克风（RECORD_AUDIO）：仅在使用麦克风/环境声或部分机型绑定 Visualizer 时用于实时频谱分析，不录音、不上传；",
                    "修改音频设置（MODIFY_AUDIO_SETTINGS）：用于在更多机型上稳定绑定音频会话；",
                    "前台服务及 mediaProjection 类型权限：用于系统声音捕获时保持运行并显示常驻通知；",
                    "通知权限（POST_NOTIFICATIONS）：用于前台服务与播放控制通知，拒绝不影响频谱主功能；",
                    "网络与网络状态（INTERNET、ACCESS_NETWORK_STATE）：用于诊断日志上报与应用更新；",
                    "安装未知应用（REQUEST_INSTALL_PACKAGES）：仅在你主动更新时调起系统安装器；",
                    "通知监听权限（可选）：仅通过 MediaSession 读取当前播放应用的播放状态以实现切歌/播放控制，不读取通知正文、验证码或聊天内容；",
                    "本应用不申请通讯录、短信、定位、相机和存储全盘读取权限；选择本地音频走系统文件选择器。",
                ),
            ),
            LegalSection(
                h = "六、第三方服务与开源组件",
                paragraphs = listOf(
                    "联网时可能访问：腾讯云对象存储 COS（诊断日志桶与更新版本清单）、Gitee（安装包下载）。服务方按其自身隐私政策处理请求中的 IP 与时间信息。",
                    "本应用使用 AndroidX Compose/Material3、Android 系统音频 API（AudioRecord、MediaPlayer、Visualizer、MediaSession、MediaProjection）、kotlinx-coroutines 等系统能力与开源组件，它们主要在本机运行，不用于广告、画像或追踪。",
                ),
            ),
            LegalSection(
                h = "七、信息存储与删除",
                paragraphs = listOf(
                    "设置与本地缓存保存在应用私有存储中；卸载应用或在系统设置中清除应用数据，通常会删除这些信息。诊断日志保留在本机，直到被上传、清除或卸载。第三方服务对其收到的请求信息按法律法规和自身政策保留。",
                ),
            ),
            LegalSection(
                h = "八、你的选择",
                paragraphs = listOf(
                    "你可以拒绝麦克风、系统录屏、通知监听或通知权限；拒绝后对应的音源捕获或播放控制不可用，但本地音频文件可视化等不依赖该权限的功能仍可使用。你可以在“诊断与帮助”中手动导出或上传日志，可在“设置—系统—更新使用统计”关闭匿名安装统计，也可以不使用日志上报与应用更新。",
                ),
            ),
            LegalSection(
                h = "九、未成年人保护",
                paragraphs = listOf(
                    "本应用是通用影音可视化工具，不要求注册，不含社交、直播、消费或内容发布功能。未成年人应在监护人指导与同意下使用麦克风与系统声音捕获功能。",
                ),
            ),
            LegalSection(
                h = "十、安全与政策更新",
                paragraphs = listOf(
                    "本应用采用最小权限、本地分析与独立日志桶等措施。互联网传输不存在绝对安全，请避免在日志或反馈邮件中发送无关敏感信息。",
                    "当功能、权限、第三方服务或法律法规发生变化时，本政策会在应用内更新并标注日期。本政策以简体中文版本为准。",
                ),
            ),
            LegalSection(
                h = "十一、联系开发者",
                paragraphs = listOf(
                    "如对本政策或个人信息处理有疑问，可发送邮件至 $CONTACT_EMAIL，邮件中请注明应用名称“音乐频谱显示器”。",
                ),
            ),
        ),
    )

    val terms = LegalDoc(
        title = "用户协议",
        intro = "欢迎使用音乐频谱显示器。本协议是你与本应用个人开发者之间就下载、安装和使用本应用所订立的约定。你安装或使用本应用，即表示已阅读并接受本协议；如不同意，可停止安装或使用。",
        sections = listOf(
            LegalSection(
                h = "一、服务内容",
                paragraphs = listOf(
                    "1. 本应用提供本地音乐、麦克风环境声与系统播放声音的实时频谱可视化，以及相关样式、配色、光效、时钟、手势和播放控制功能。",
                    "2. 本应用不提供账号注册、云同步、社交、音频录制保存或音频下载服务。部分能力依赖麦克风、系统录屏授权、通知监听、前台服务及具体设备的音频框架，可能因系统版本、省电策略、音频焦点或机型差异而不可用。",
                    "3. 受安卓系统限制及版权保护（DRM）影响，部分流媒体应用或受保护内容在系统声音捕获时可能输出静音，这属于系统与版权保护机制，并非本应用故障。",
                ),
            ),
            LegalSection(
                h = "二、使用规范与音频版权",
                paragraphs = listOf(
                    "1. 你仅可在自己的设备上为个人欣赏与可视化目的使用本应用。不得利用本应用对捕获或选择的音频进行非法录音、复制、传播、售卖或用于其他侵犯他人著作权、邻接权或隐私权的行为。",
                    "2. 你选择的本地音频文件应来自合法来源，相关版权责任由你自行承担。",
                    "3. 不得对本应用进行反向工程、破解签名、恶意攻击，或将其用于违法违规用途。",
                ),
            ),
            LegalSection(
                h = "三、知识产权",
                paragraphs = listOf(
                    "本应用的程序代码、界面设计、渲染算法、图标与文案，除法律另有规定或第三方权利保留外，归开发者或相应权利人所有。未经许可，不得复制、售卖、冒充官方版本或用于商业分发。所使用的开源组件归各自权利人所有并遵循其许可协议。",
                ),
            ),
            LegalSection(
                h = "四、诊断日志与反馈",
                paragraphs = listOf(
                    "你可以自愿上传诊断日志或发送反馈，用于帮助开发者定位闪退、采集失败与显示问题。开发者仅将这些信息用于故障排查与产品改进，不用于广告营销。",
                ),
            ),
            LegalSection(
                h = "五、应用更新",
                paragraphs = listOf(
                    "本应用可能通过应用内更新提供新版本。是否下载与安装由你自行决定；更新可能调整、优化或移除部分旧功能。安装前请确认来源为本应用官方更新通道。",
                ),
            ),
            LegalSection(
                h = "六、免责声明",
                paragraphs = listOf(
                    "本应用按“现状”提供，在法律允许的最大范围内，不对不间断运行、频谱显示绝对准确、所有设备与播放器兼容作出明示或默示担保。",
                    "因权限被拒绝、系统省电或后台清理、音频焦点冲突、设备兼容、DRM 限制、网络或第三方服务变更等原因导致的采集失败、显示异常或数据丢失，开发者不承担间接损失或预期利益损失，但不排除法律不允许排除的责任。",
                ),
            ),
            LegalSection(
                h = "七、协议变更与终止",
                paragraphs = listOf(
                    "功能更新可能导致本协议内容调整，更新后的协议将在应用内公示。你可以随时停止使用并卸载本应用；卸载后本地数据通常会被清除。",
                ),
            ),
            LegalSection(
                h = "八、法律适用与联系",
                paragraphs = listOf(
                    "本协议的订立、解释与争议解决适用中华人民共和国大陆地区法律。如发生争议，双方应先友好协商；协商不成的，可依法向有管辖权的人民法院提起诉讼。",
                    "联系邮箱：$CONTACT_EMAIL。本协议以简体中文版本为准。",
                ),
            ),
        ),
    )
}
