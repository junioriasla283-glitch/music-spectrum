# 音乐频谱显示器 · Music Spectrum Display

**把一块 Android 手机/平板横过来，变成一块纯黑底的实时音乐频谱灯。**
**Turn an Android phone or tablet into a pure-black real-time music spectrum display.**

[中文](#中文说明) · [English](#english) · [截图 / Screenshots](#截图--screenshots) · [下载 / Download](#下载安装--download) · [免责声明 / Disclaimer](#免责声明--disclaimer) · [自己编译 / Build](#自己编译--build-from-source)

![license](https://img.shields.io/badge/license-MIT-blue)
![platform](https://img.shields.io/badge/Android-10%2B%20(API%2029)-brightgreen)
![kotlin](https://img.shields.io/badge/Kotlin-2.0-7f52ff)
![compose](https://img.shields.io/badge/Jetpack%20Compose-Canvas-4285f4)
![version](https://img.shields.io/badge/latest-v2.9.16-orange)

纯 Kotlin + Jetpack Compose Canvas 手写，只做 2D 平面频谱，不依赖任何第三方可视化库：音频自己采、FFT 自己算、每一帧自己画。
Written from scratch in Kotlin + Jetpack Compose Canvas — 2D only, no third-party visualizer library. Audio capture, FFT and every frame are implemented by hand.

> **📱 [点这里直接下载最新版 APK](https://github.com/junioriasla283-glitch/music-spectrum/releases/download/latest-apk/music-spectrum-latest.apk)**　v2.9.16 · 24 MB · Android 10 以上 · 免费、无广告、不用注册
>
> **📱 [Download the latest APK](https://github.com/junioriasla283-glitch/music-spectrum/releases/download/latest-apk/music-spectrum-latest.apk)**　v2.9.16 · 24 MB · Android 10+ · free, no ads, no sign-up

## 截图 / Screenshots

真机横屏截图（v2.9.13）。点图可看原尺寸。 / Real device screenshots, landscape (v2.9.13). Click for full size.

<table>
  <tr>
    <td width="50%"><img src="docs/screenshots/01-main-starfall.webp" alt="主界面 · 星雨流光"><br><sub>主界面：星雨流光 + 底部控制栏 / Main screen: Starfall flow with the control bar</sub></td>
    <td width="50%"><img src="docs/screenshots/02-style-firewall.webp" alt="融合火墙"><br><sub>融合火墙：多层火焰幕墙 / Fusion fire wall</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/screenshots/03-style-led.webp" alt="经典 LED 阶梯"><br><sub>经典 LED 阶梯：分层颗粒 + 顶点白线 / Classic LED ladder</sub></td>
    <td width="50%"><img src="docs/screenshots/04-style-bars.webp" alt="圆角柱状"><br><sub>圆角柱状：均衡器柱 + 峰值保持 / Rounded bars with peak hold</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/screenshots/05-settings-style.webp" alt="设置 · 效果"><br><sub>设置：9 种样式一键切换 / Settings: nine styles</sub></td>
    <td width="50%"><img src="docs/screenshots/06-settings-system.webp" alt="设置 · 系统"><br><sub>设置：快捷工具与睡眠定时 / Settings: tools &amp; sleep timer</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/screenshots/07-settings-sound.webp" alt="设置 · 声音"><br><sub>设置：自动增益与灵敏度 / Settings: AGC &amp; sensitivity</sub></td>
    <td width="50%">&nbsp;</td>
  </tr>
</table>

---

## 中文说明

### 它长什么样

纯黑 `#000000` 背景、强制横屏、沉浸式全屏、屏幕常亮。顶部居中标题，右上角等宽数字时钟，底部一层低调的亚克力控制条，点一下屏幕呼出、4 秒无操作自动隐去。所有内容左右对称——横屏左侧有挖孔也不会把界面推偏。

### 9 种频谱样式

| 样式 | 说明 |
| --- | --- |
| 经典多峰 | 连续山峰 + 密集尖刺，低音宽而高，高频密而矮 |
| 星雨流光 | 彩色细尖峰，顶上飘着随能量散落的星点 |
| 对称镜像 | 以屏幕中线上下对称摊开 |
| 圆角柱状 | 经典均衡器柱，带峰值保持横条 |
| 经典 LED 阶梯 | 上下分层的 LED 颗粒阶梯 |
| 胶囊音符律动 | 圆头胶囊随节拍呼吸 |
| 点阵矩阵 | 整面圆点墙，能量从底部逐排点亮 |
| 霓虹光翼 | 从底部中央向左右上方展开的发光羽翼 |
| 融合火墙 | 多层火焰幕墙，底部白热火床 + 上升火星 |

样式只决定形状，颜色由配色主题统一控制，两者互不重复建条目。

### 6 套配色主题

彩虹流光、霓虹赛博、极光幻彩、海洋青蓝、炽焰日落，以及自定义色相。色相可以随时间流动（速度可调），也可以静止。

### 三种音源

- **本地音乐**：按文件夹或全局扫描音乐库，自动过滤过短音频和录音类文件；支持搜索、多选、长按删除。打开列表会自动核对文件是否还在，文件夹里删掉的歌会被摘掉；顶部还有「⟳ 刷新」手动重扫。
- **系统音频（内录）**：走 `MediaProjection` + `AudioPlaybackCapture`，把手机里任何 App 正在放的声音变成频谱。
- **麦克风**：`AudioRecord` 直接采环境声。

本地播放是自己解码的：`MediaExtractor` + `MediaCodec` → PCM → 2048 点 FFT（75% 重叠，每 512 采样推一帧，约 11.6ms 一帧），再映射到 160 个对数频段。频谱柱高与音高的实测误差在 3% 以内。

### 歌词

支持三种来路：歌曲同目录的 `.lrc` 文件、内置缓存、在线匹配（lrclib.net），也可以直接粘贴文本导入。播放时跟着高亮滚动。

### 交互

- 点屏幕：呼出／隐藏控制栏
- 底部栏：切换音源（本地音乐／歌词／麦克风／系统音频），「配色：」「效果：」两个胶囊点一下换下一个
- 左右横滑：拖动当前歌曲播放进度；本地音乐页上下滑切歌
- 左右边缘竖滑：调亮度／音量（热区靠方向判定，不抢中间横滑）
- 双击：暂停／继续

### 其他

- 性能三档：效果全开／标准／省电（省电档静音、暂停、后台、息屏停绘）
- OLED 防烧屏：底层缓慢位移、时钟微移，可开关
- 应用内更新：下载前先给每条线路测速（各试 1MB / 1.2 秒），自动走最快的那条——国内走腾讯云直链（实测 24MB 约 1.5 秒），海外走 GitHub 快链，Gitee 兜底；显示下载总大小与已下载 MB；每天首次打开提醒一次，可以「以后再说」
- 诊断日志：本地滚动记录，可手动导出；只有手动点按才会调用日志上报

### 权限

| 权限 | 用途 |
| --- | --- |
| `RECORD_AUDIO` | 麦克风频谱采集；部分机型 `Visualizer` 也需要 |
| `MODIFY_AUDIO_SETTINGS` | 让音频会话和 `Visualizer` 稳定绑定 |
| `READ_MEDIA_AUDIO` | Android 13+ 读取本地音乐 |
| `READ_EXTERNAL_STORAGE`（≤ Android 12） | 同上，老系统兼容 |
| `FOREGROUND_SERVICE*` | 内录／麦克风在后台继续跑 |

### 隐私

没有账号、没有广告、没有统计画像 SDK，不申请定位和通讯录；音频只在内存里算频谱，不录音、不保存、不上传。

联网上报只有三类，都能在设置里关：崩溃文本日志（手动触发或出错时自动）、应用更新检查，以及新版本首次启动的一条匿名安装统计（只含版本号与时间，不含设备标识、机型或音频信息）。

---

## English

### What it looks like

Pure black `#000000`, forced landscape, immersive full screen, screen kept awake. A centered title, an equal-width digital clock at the top right, and a low-key acrylic control bar along the bottom that appears on tap and hides itself after 4 seconds. Everything is horizontally symmetric — a punch-hole camera on the left edge won't push the layout off-center.

### 9 spectrum styles

| Style | Description |
| --- | --- |
| Classic multi-peak | Continuous hills plus dense spikes: wide and tall in the bass, tight and short up high |
| Starfall flow | Thin colored peaks with sparks drifting off the top |
| Symmetric mirror | Mirrored around the horizontal center line |
| Rounded bars | Classic equalizer bars with peak-hold lines |
| Classic LED ladder | Stacked LED segments, two-tone by height |
| Capsule pulse | Rounded capsules breathing with the beat |
| Dot matrix | A wall of dots lit row by row from the bottom |
| Neon wings | Glowing wings unfolding from the bottom center |
| Fusion fire wall | Layered flame curtains with a white-hot bed and rising sparks |

A style only defines shape; colors come from the color theme, so shapes and palettes never get duplicated into separate entries.

### 6 color themes

Rainbow flow, cyber neon, aurora, ocean cyan, sunset blaze, plus a fully custom hue range. Hue can flow over time (adjustable speed) or stay static.

### Three audio sources

- **Local music** — scan a folder or the whole library, with automatic filtering of very short clips and voice recordings; search, multi-select and long-press delete. Opening the list re-checks that files still exist and drops dead entries; a `⟳ refresh` button re-scans on demand.
- **System audio (internal capture)** — `MediaProjection` + `AudioPlaybackCapture`, so whatever any app is playing becomes the spectrum.
- **Microphone** — direct `AudioRecord` capture of ambient sound.

Local playback decodes audio itself: `MediaExtractor` + `MediaCodec` → PCM → 2048-point FFT (75% overlap, one frame per 512 samples, ~11.6 ms per frame) → 160 logarithmic bands. Measured error between bar position and pitch is within 3%.

### Lyrics

Three sources: a `.lrc` next to the audio file, the built-in cache, or online matching via lrclib.net — plus pasting text directly. Lines highlight and scroll with playback.

### Gestures

- Tap: show / hide the control bar
- Bottom bar: switch source (local music / lyrics / microphone / system audio); the `color:` and `style:` chips cycle on tap
- Horizontal drag: seek the current track; vertical drag on the local music page: change track
- Vertical drag at the screen edges: brightness / volume (hit zones are decided by direction so they don't steal the center swipe)
- Double tap: pause / resume

### Extras

- Three performance levels: full effects / standard / power saving (power saving mutes, pauses, and stops drawing when the screen is off)
- OLED burn-in protection: slow background drift and a micro-shifting clock, toggleable
- In-app updates: every source is speed-tested first (1 MB / 1.2 s each) and the fastest wins — Tencent COS direct link in mainland China (24 MB in ~1.5 s), the GitHub mirror abroad, Gitee as fallback; shows total size and downloaded MB; prompts at most once per day with a "later" option
- Diagnostics: rolling local logs, manual export; uploads only when you tap the button (plus crash text on errors)

### Permissions

| Permission | Why |
| --- | --- |
| `RECORD_AUDIO` | Microphone spectrum capture; some devices also need it for `Visualizer` |
| `MODIFY_AUDIO_SETTINGS` | Keeps the audio session bound to `Visualizer` reliably |
| `READ_MEDIA_AUDIO` | Read local music on Android 13+ |
| `READ_EXTERNAL_STORAGE` (≤ Android 12) | Same, for older systems |
| `FOREGROUND_SERVICE*` | Keep capture running in the background |

### Privacy

No accounts, no ads, no analytics or profiling SDKs, no location or contacts access. Audio is analyzed in memory only — never recorded, stored or uploaded.

There are only three outbound calls, all switchable in settings: crash text logs (manual or on error), update checks, and one anonymous install ping on the first launch of a new version (version number and time only — no device ID, model or audio data).

---


## 免责声明 / Disclaimer

**本应用仅是可个人欣赏的娱乐可视化工具，不是测量仪器、医疗设备、安防或工业控制设备，画面不可用于任何专业判断。** 不提供任何音乐内容、不破解版权保护；你播放或选择的音频由你自行保证来源合法，营业场所播放需自行取得授权。音频仅在本机内存中实时分析，不录音、不上传；严禁用于偷录、窃听、侵犯他人隐私。应用按「现状」提供，不承诺无中断或绝对准确，责任限额为零（本应用免费）；快速闪烁画面可能影响光敏感人群，驾车或操作机械时请勿观看。本应用适用中华人民共和国大陆地区法律，以简体中文文本为准。

完整条文见 **[DISCLAIMER.md](DISCLAIMER.md)**（与应用内「设置 — 关于与法律 — 免责声明」同一份文本）。

*This app is a hobby-grade entertainment visualizer only — not a measuring, medical or safety device. It ships no audio content and bypasses no DRM; you are responsible for the legality of what you play. Audio is analyzed in memory only, never recorded or uploaded. Never use it to record, eavesdrop or surveil others. Provided "as is" with no warranty; liability limited to what you paid (zero). Rapid flashing may affect photosensitive users. Chinese text prevails.*

## 下载安装 / Download

- **[Gitee Releases](https://gitee.com/heyusheng1996/music-spectrum/releases)** — 主通道，国内快 / primary channel, fast in mainland China
- **[最新安装包 · Latest APK](https://github.com/junioriasla283-glitch/music-spectrum/releases/download/latest-apk/music-spectrum-latest.apk)** — 永远是最新一版，海外走这条最快 / always the newest build, fastest outside mainland China

GitHub 侧只保留 [`latest-apk`](https://github.com/junioriasla283-glitch/music-spectrum/releases/tag/latest-apk) 一个滚动 Release（每版覆盖附件），普通版本不单独建 Release，只有重大版本会另立版本号 Release。
On GitHub there is a single rolling release, `latest-apk` (the asset is replaced each build). Ordinary builds don't get their own release; only major versions do.

安装包为 debug 签名，可直接覆盖安装；有新版时应用内会提示，每天首次打开提醒一次，「以后再说」当天不再打扰。
APKs are debug-signed and install over each other directly. The app checks for updates in-app, prompting once per day; "later" silences it for that day.

## 自己编译 / Build from source

需要 JDK 17 与 Android SDK 36（`compileSdk 36` / `minSdk 29`）。Requires JDK 17 and Android SDK 36.

```bash
git clone https://github.com/junioriasla283-glitch/music-spectrum.git
cd music-spectrum
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleDebug
# 产物 / output: app/build/outputs/apk/debug/app-debug.apk
```

仓库带 GitHub Actions（`.github/workflows/android.yml`），推代码会自动编译 debug APK 作为 artifact。
The repo ships with a GitHub Actions workflow that builds a debug APK artifact on every push.

日志上报用的腾讯云密钥不打进仓库，构建时通过环境变量注入（`MUSIC_LOG_COS_ID` / `MUSIC_LOG_COS_KEY` / `MUSIC_LOG_COS_BUCKET` / `MUSIC_LOG_COS_REGION`），也可以写进不进仓库的 `local.properties`；不注入也能正常编译，只是上报功能不生效。
The Tencent Cloud keys used for log upload are never committed; inject them via the environment variables above (or an untracked `local.properties`). Without them the app still builds — log upload is simply inactive.

## 许可 / License

[MIT](LICENSE) © 2026 heyusheng1996

用、改、二次分发都行，保留版权声明即可。别拿去倒卖或冒充官方版本。
Use it, modify it, redistribute it — just keep the copyright notice. Please don't resell it or pass it off as an official build.

反馈 / Feedback: 1531158512@qq.com
