# 音乐频谱显示器 · Music Spectrum Display

把一块 Android 平板／手机横过来，变成一块纯黑底的实时音乐频谱灯。

用 Kotlin + Jetpack Compose Canvas 手写，只做 2D 平面频谱，不依赖任何第三方可视化库，画面自己画、音频自己算 FFT。

当前版本：**2.9.11**（versionCode 60）　|　源码：[GitHub](https://github.com/junioriasla283-glitch/music-spectrum)

---

## 它长什么样

纯黑 `#000000` 背景、强制横屏、沉浸式全屏、屏幕常亮。顶部居中标题，右上角等宽数字时钟，底部一层低调的亚克力控制条，点一下屏幕呼出、4 秒无操作自动隐去。

## 9 种频谱样式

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

## 6 套配色主题

彩虹流光、霓虹赛博、极光幻彩、海洋青蓝、炽焰日落，以及自定义色相。色相可以随时间流动（速度可调），也可以静止。

## 三种音源

- **本地音乐**：按文件夹或全局扫描音乐库，自动过滤过短音频和录音类文件；支持搜索、多选、长按删除。打开列表会自动核对文件是否还在，文件夹里删掉的歌会被摘掉；顶部还有「⟳ 刷新」手动重扫。
- **系统音频（内录）**：走 `MediaProjection` + `AudioPlaybackCapture`，把手机里任何 App 正在放的声音变成频谱。
- **麦克风**：`AudioRecord` 直接采环境声。

本地播放是自己解码的：`MediaExtractor` + `MediaCodec` → PCM → 2048 点 FFT（75% 重叠，每 512 采样推一帧，约 11.6ms 一帧），再映射到 160 个对数频段。频谱柱高与音高的实测误差在 3% 以内。

## 歌词

支持三种来路：歌曲同目录的 `.lrc` 文件、内置缓存、在线匹配（lrclib.net），也可以直接粘贴文本导入。播放时跟着高亮滚动。

## 交互

- 点屏幕：呼出／隐藏控制栏
- 底部栏：切换音源（本地音乐／歌词／麦克风／系统音频），「配色：」「效果：」两个胶囊点一下换下一个
- 左右横滑：拖动当前歌曲播放进度；本地音乐页上下滑切歌
- 左右边缘竖滑：调亮度／音量（热区靠方向判定，不抢中间横滑）
- 双击：暂停／继续

## 其他

- 性能三档：效果全开／标准／省电（省电档静音、暂停、后台、息屏停绘）
- OLED 防烧屏：底层缓慢位移、时钟微移，可开关
- 应用内更新：检查新版本、显示下载总大小与已下载 MB；每天首次打开提醒一次，可以「以后再说」
- 诊断日志：本地滚动记录，可手动导出；只有手动点按才会调用日志上报

## 权限

| 权限 | 用途 |
| --- | --- |
| `RECORD_AUDIO` | 麦克风频谱采集；部分机型 `Visualizer` 也需要 |
| `MODIFY_AUDIO_SETTINGS` | 让音频会话和 `Visualizer` 稳定绑定 |
| `READ_MEDIA_AUDIO` | Android 13+ 读取本地音乐 |
| `READ_EXTERNAL_STORAGE`（≤ Android 12） | 同上，老系统兼容 |
| `FOREGROUND_SERVICE*` | 内录／麦克风在后台继续跑 |

## 自己编译

需要 JDK 17 和 Android SDK 36（`compileSdk 36` / `minSdk 29`）：

```bash
git clone https://github.com/junioriasla283-glitch/music-spectrum.git
cd music-spectrum
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

仓库里带了 GitHub Actions（`.github/workflows/android.yml`），推代码会自动编译出 debug APK 作为 artifact。

日志上报的腾讯云密钥不打进仓库，构建时通过环境变量注入（`MUSIC_LOG_COS_ID` / `MUSIC_LOG_COS_KEY` / `MUSIC_LOG_COS_BUCKET` / `MUSIC_LOG_COS_REGION`），也可以写进不进仓库的 `local.properties`；不注入也能正常编译，只是上报功能不生效。

## 下载安装

- [Gitee Releases](https://gitee.com/heyusheng1996/music-spectrum/releases) —— 主下载通道，国内速度快
- [GitHub Releases](https://github.com/junioriasla283-glitch/music-spectrum/releases) —— 镜像

有新版时应用内会提示更新，每天首次打开提醒一次，「以后再说」当天不再打扰。

## 许可

[MIT](LICENSE) © 2026 heyusheng1996

用、改、二次分发都行，保留版权声明即可。别拿去倒卖或冒充官方版本。
