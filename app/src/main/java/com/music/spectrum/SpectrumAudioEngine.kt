package com.music.spectrum

import android.annotation.SuppressLint
import android.content.Context
import com.music.spectrum.diagnostics.AppLog
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.audiofx.Visualizer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * 预处理后的频谱帧快照（通过 StateFlow 与 UI 绘制层解耦）
 */
class SpectrumFrame(
    val bands: FloatArray,
    val bassEnergy: Float,
    val isSilent: Boolean,
)

/**
 * 频谱音频核心参数（可在此集中调优）
 */
object SpectrumConfig {
    const val SAMPLE_RATE = 44100
    const val FFT_SIZE = 2048           // 频率分辨率 ≈ 21.5Hz，兼顾低频分辨与延迟
    const val HOP_SIZE = FFT_SIZE / 4   // 75%重叠：每512采样(≈11.6ms)推进一帧，起峰更跟手
    const val BAND_COUNT = 160          // 更细腻的全宽频段桶数
    const val MIN_FREQ_HZ = 32f
    const val MAX_FREQ_HZ = 13500f
    const val DB_FLOOR = -56f
    const val DB_CEIL = -6f
    const val HORIZONTAL_PADDING_DP = 10f
}

/**
 * 基-2 原地 Cooley-Tukey FFT（复用内部数组，零每帧堆分配）
 */
private class Radix2Fft(private val size: Int) {
    private val real = FloatArray(size)
    private val imag = FloatArray(size)
    private val window = FloatArray(size)
    private val bitRev = IntArray(size)
    private val cosTable = FloatArray(size / 2)
    private val sinTable = FloatArray(size / 2)

    init {
        require(size > 0 && (size and (size - 1)) == 0) { "FFT size must be power of 2" }
        val bits = 31 - Integer.numberOfLeadingZeros(size)
        for (i in 0 until size) {
            window[i] = (0.5 * (1.0 - cos(2.0 * PI * i / (size - 1)))).toFloat()
            bitRev[i] = Integer.reverse(i) ushr (32 - bits)
        }
        for (i in 0 until size / 2) {
            val angle = -2.0 * PI * i / size
            cosTable[i] = cos(angle).toFloat()
            sinTable[i] = sin(angle).toFloat()
        }
    }

    fun computeMagnitudes(samples: FloatArray, outMagnitudes: FloatArray) {
        val len = min(samples.size, size)
        for (i in 0 until size) {
            val s = if (i < len) samples[i] * window[i] else 0f
            val r = bitRev[i]
            real[r] = s
            imag[r] = 0f
        }

        var step = 2
        while (step <= size) {
            val half = step ushr 1
            val tableStep = size / step
            var i = 0
            while (i < size) {
                var k = 0
                var t = 0
                while (k < half) {
                    val c = cosTable[t]
                    val s = sinTable[t]
                    val idx1 = i + k
                    val idx2 = idx1 + half
                    val tr = real[idx2] * c - imag[idx2] * s
                    val ti = real[idx2] * s + imag[idx2] * c
                    real[idx2] = real[idx1] - tr
                    imag[idx2] = imag[idx1] - ti
                    real[idx1] += tr
                    imag[idx1] += ti
                    k++
                    t += tableStep
                }
                i += step
            }
            step = step shl 1
        }

        val scale = 2.0f / size
        val bins = min(outMagnitudes.size, size / 2)
        for (i in 0 until bins) {
            outMagnitudes[i] = hypot(real[i], imag[i]) * scale
        }
    }
}

/**
 * 梅尔刻度全宽频段映射器：
 * - 预计算每个频段起止 FFT bin 与高频补偿增益（避免低频拥挤、保证右侧高频有起伏）
 * - 支持自动增益控制（AGC）与用户灵敏度倍率
 */
private class MelFrequencyMapper(
    private val fftSize: Int,
    private val sampleRate: Int,
    private val bandCount: Int,
) {
    private val maxBin = fftSize / 2 - 1
    private val binStart = IntArray(bandCount)
    private val binEnd = IntArray(bandCount)
    private val binCenterFloat = FloatArray(bandCount)
    private val eqGainDb = FloatArray(bandCount)
    private val edgeFactor = FloatArray(bandCount)
    private val scratch = FloatArray(bandCount)
    private val sorted = FloatArray(bandCount)
    // 本地 Visualizer 专用：全局峰值包络（dB），避免静音首帧把每段水位锁死到 -140dB 导致顶满
    private var visPeakDb = Float.NaN
    private var visDynamicDb = 34f

    fun resetVisualizerState() {
        visPeakDb = Float.NaN
        visDynamicDb = 34f
    }

    // 自动增益包络（慢速自适应音乐整体响度）
    private var agcPeak = 0.35f

    private fun hzToMel(hz: Float): Float = (2595.0 * log10(1.0 + hz / 700.0)).toFloat()
    private fun melToHz(mel: Float): Float = (700.0 * (10.0.pow(mel / 2595.0) - 1.0)).toFloat()

    init {
        val minMel = hzToMel(SpectrumConfig.MIN_FREQ_HZ)
        val maxF = min(sampleRate * 0.46f, SpectrumConfig.MAX_FREQ_HZ).coerceAtLeast(SpectrumConfig.MIN_FREQ_HZ + 1f)
        val maxMel = hzToMel(maxF)
        val span = maxMel - minMel

        for (i in 0 until bandCount) {
            val t0 = i.toFloat() / bandCount
            val t1 = (i + 1).toFloat() / bandCount
            val tc = (t0 + t1) * 0.5f

            val f0 = melToHz(minMel + span * t0)
            val f1 = melToHz(minMel + span * t1)
            val fc = melToHz(minMel + span * tc)

            val b0f = (f0 * fftSize / sampleRate).coerceIn(1f, maxBin.toFloat())
            val b1f = (f1 * fftSize / sampleRate).coerceIn(b0f, maxBin.toFloat())
            binStart[i] = b0f.toInt().coerceIn(1, maxBin)
            binEnd[i] = b1f.toInt().coerceIn(binStart[i], maxBin)
            binCenterFloat[i] = (fc * fftSize / sampleRate).coerceIn(1f, maxBin.toFloat())

            // 均衡曲线：低频克制避免堆积，中高频与极高频明显补偿确保右侧活跃
            eqGainDb[i] = when {
                fc < 110f -> -4.0f + (fc - 32f).coerceAtLeast(0f) / 78f * 2.5f
                fc < 380f -> -1.5f + (fc - 110f) / 270f * 4.5f
                fc < 1400f -> 3.0f + (fc - 380f) / 1020f * 5.0f
                fc < 4500f -> 8.0f + (fc - 1400f) / 3100f * 6.0f
                else -> 14.0f + (fc - 4500f).coerceAtLeast(0f) / 12000f * 7.5f
            }

            // 仅最外侧轻柔收边（不超过 15%），保持左右满屏视觉
            edgeFactor[i] = if (tc > 0.94f) {
                val u = (tc - 0.94f) / 0.06f
                1f - u * 0.06f
            } else {
                1f
            }
        }
    }

    fun map(
        magnitudes: FloatArray,
        outBands: FloatArray,
        preGainDb: Float,
        sensitivity: Float,
        autoGain: Boolean,
        frameScale: Float = 1f,
        energyRef: Float = 1f,
        // 逐链路可调的曲线参数：本地播放单独用一套更"透"的曲线，系统内录/麦克风沿用默认值不受影响
        curvePower: Float = 1.62f,
        gateOffset: Float = 0.06f,
        // 右侧高频额外补偿（dB，0 = 不加），以及顶部软膝（1 = 不压，0.45 = 越接近顶端越收紧）
        highTiltDb: Float = 0f,
        softKnee: Float = 1f,
        // 均衡曲线缩放：1 = 原曲线（低频-4dB 到高频+19dB，补偿力度很大），
        // 本地播放按需压低到 0.5，避免高频被抬到和低频一样高、整排一起顶到天花板
        eqScale: Float = 1f,
        // 低频搁架：左侧最低几段整体压低（dB，负值），到 bandCount 的 30% 处衰减为 0。
        // 作用是给低音留出"往上还能再涨"的空间，避免一开低音就把左侧整段钉在天花板上
        lowShelfDb: Float = 0f,
        // 归一化上限：默认 1.0，放大到 1.5 后强拍不会被提前削平，交给后面的 AGC 统一收
        normCeil: Float = 1f,
        // AGC 目标峰值与最大放大倍数（本地单独收紧，DJ 这类大响度曲子不容易整屏齐平）
        agcTargetPeak: Float = 0.86f,
        agcGainMax: Float = 2.15f,
        dbFloor: Float = SpectrumConfig.DB_FLOOR,
        dbCeil: Float = SpectrumConfig.DB_CEIL,
    ): Float {
        val ref = if (energyRef > 0f) energyRef else 1f
        val dbRange = (dbCeil - dbFloor).coerceAtLeast(6f)
        var frameMax = 0f

        for (i in 0 until bandCount) {
            val s = binStart[i]
            val e = binEnd[i]
            var energy = 0f
            if (s == e) {
                val cf = binCenterFloat[i]
                val lo = cf.toInt().coerceIn(1, maxBin - 1)
                val frac = (cf - lo).coerceIn(0f, 1f)
                energy = magnitudes[lo] * (1f - frac) + magnitudes[lo + 1] * frac
            } else {
                var sum = 0f
                for (b in s..e) {
                    val m = magnitudes[b]
                    sum += m * m
                }
                energy = kotlin.math.sqrt(sum / (e - s + 1))
            }

            // highTiltDb：右侧频段额外补偿，按频段位置从 0 线性加到设定值，杜绝右半屏死寂
            val tilt = if (highTiltDb != 0f) {
                highTiltDb * (i.toFloat() / (bandCount - 1).coerceAtLeast(1))
            } else 0f
            val shelf = if (lowShelfDb != 0f) {
                val f = i.toFloat() / (bandCount - 1).coerceAtLeast(1)
                lowShelfDb * (1f - (f / 0.30f).coerceIn(0f, 1f))
            } else 0f
            val db = (20f * log10((energy / ref).coerceAtLeast(1e-6f))) +
                eqGainDb[i] * eqScale + preGainDb + tilt + shelf
            val rawNorm = ((db - dbFloor) / dbRange).coerceIn(0f, normCeil)
            // 拉开动态对比度：微弱底噪压低沉底，强拍与主旋律大胆冲顶，错落有致
            val gated = ((rawNorm - gateOffset) / (1f - gateOffset).coerceAtLeast(0.5f)).coerceIn(0f, 1f)
            val curved = gated.pow(curvePower) * edgeFactor[i]
            scratch[i] = curved
            if (curved > frameMax) frameMax = curved
        }

        // 自动增益（AGC）：小声缓慢放大，大声快速收紧，避免长时间贴底或爆顶
        val agcGain = if (autoGain) {
            val targetPeak = max(frameMax, 0.12f)
            // 重叠FFT调用更密，按 hop/整窗 的时间比例换算EMA系数，保持相同真实增益速度
            val fs = frameScale.coerceIn(0.05f, 1f).toDouble()
            val upA = 1.0 - Math.pow(0.85, fs)
            val downA = 1.0 - Math.pow(0.992, fs)
            agcPeak = if (targetPeak > agcPeak) {
                (agcPeak * (1.0 - upA) + targetPeak * upA).toFloat()
            } else {
                (agcPeak * (1.0 - downA) + targetPeak * downA).toFloat()
            }
            (agcTargetPeak / agcPeak.coerceAtLeast(0.22f)).coerceIn(0.5f, agcGainMax)
        } else {
            1.0f
        }

        val totalGain = (agcGain * sensitivity).coerceIn(0.35f, 3.2f)
        var bassSum = 0f
        val bassEnd = (bandCount * 0.14f).toInt().coerceAtLeast(6)

        for (i in 0 until bandCount) {
            // 3 点轻量平滑消除相邻频段毛刺
            val prev = if (i > 0) scratch[i - 1] else scratch[i]
            val curr = scratch[i]
            val next = if (i < bandCount - 1) scratch[i + 1] else scratch[i]
            val smoothed = (prev * 0.22f + curr * 0.56f + next * 0.22f) * totalGain
            var clamped = smoothed.coerceIn(0f, 1f)
            if (softKnee < 1f) {
                // 顶部软膝：0.72 以上开始收，越接近顶越难顶满，鼓点还在顶但不会整排糊到最上面
                val knee = 0.72f
                if (clamped > knee) clamped = knee + (clamped - knee) * softKnee
            }
            outBands[i] = clamped
            if (i < bassEnd) bassSum += clamped
        }

        return (bassSum / bassEnd).coerceIn(0f, 1f)
    }

    // ===== 本地播放：宽窗口绝对刻度 =====
    // 回到"所有段共用一把尺子"的老路子，但这把尺子做两件事：
    // 1) 窗口放宽到 90dB，低频强、高频弱都能装进去，不会两头被削平；
    // 2) 尺子顶端跟着整首曲子的最高档慢慢平移（约 2 秒时间常数），小声的曲子也不会全黑。
    // 横向再补一条 +12dB 的线性倾斜，把高频那一侧的落差补回来一点，但不补到和低频一样高。
    private var localTopDb = Float.NaN

    fun resetLocalWindow() { localTopDb = Float.NaN }

    fun mapLocalWindow(
        magnitudes: FloatArray,
        outBands: FloatArray,
        preGainDb: Float,
        gain: Float,
        // 62dB 窗口：既能把"低频强、中高频弱"这几十 dB 装进去，鼓点一下又能跳两成多高度
        winDb: Float = 62f,
        // 右侧线性补 10dB：中高频那截抬一点，但不抬到跟低频一样高
        tiltDb: Float = 10f,
        // 0.62 的对比曲线：把弱的那一截抬起来（不是压下去）。
        // 实测同一首歌右侧只剩 0.17 高度时，0.62 能抬到 0.26，右边才看得见；
        // 而左侧峰值被压到 0.73，不再贴天花板。
        gammaCurve: Float = 0.62f,
        // 尺子顶端跟得快、放得慢：强拍立刻抬尺子，安静下来慢慢降，避免整屏忽明忽暗
        attack: Float = 0.35f,
        release: Float = 0.015f,
    ): Float {
        var frameMaxDb = -140f
        val denom = (bandCount - 1).coerceAtLeast(1)
        for (i in 0 until bandCount) {
            val s0 = binStart[i]
            val e0 = binEnd[i]
            var energy: Float
            if (s0 == e0) {
                val cf = binCenterFloat[i]
                val lo = cf.toInt().coerceIn(1, maxBin - 1)
                val frac = (cf - lo).coerceIn(0f, 1f)
                energy = magnitudes[lo] * (1f - frac) + magnitudes[lo + 1] * frac
            } else {
                var sum = 0f
                for (b in s0..e0) {
                    val m = magnitudes[b]
                    sum += m * m
                }
                energy = kotlin.math.sqrt(sum / (e0 - s0 + 1))
            }
            val db = (20f * log10(energy.coerceAtLeast(1e-8f))) + preGainDb
            scratch[i] = db
            if (db > frameMaxDb) frameMaxDb = db
        }

        var top = localTopDb
        top = if (top.isNaN()) frameMaxDb else if (frameMaxDb > top) {
            top + (frameMaxDb - top) * attack
        } else {
            top - (top - frameMaxDb) * release
        }
        localTopDb = top

        var bassSum = 0f
        val bassEnd = (bandCount * 0.14f).toInt().coerceAtLeast(6)
        for (i in 0 until bandCount) {
            val f = i.toFloat() / denom
            val db = scratch[i] + tiltDb * f
            val floor = top - winDb
            var v = ((db - floor) / winDb).coerceIn(0f, 1f)
            if (gammaCurve != 1f) v = v.pow(gammaCurve)
            // 乘 0.97：给顶端留一条细缝，任何一段都不会贴死在天花板上
            val out = (v * gain * 0.97f).coerceIn(0f, 1f)
            outBands[i] = out
            if (i < bassEnd) bassSum += out
        }
        return (bassSum / bassEnd).coerceIn(0f, 1f)
    }

    // ===== 本地播放专用：逐段自比映射 =====
    // 每一段都拿自己最近的高水位当尺子，而不是所有段共用一把绝对尺子。
    // 低频再猛也只会占满自己那一格，不会把整块屏幕的尺子顶爆；高频哪怕只有 -80dB 的镲片，
    // 也能在自己的格子里跳起来。横向再乘一条固定的“左高右低”形状，保证始终是下坡。
    private val localPeakDb = FloatArray(bandCount) { Float.NaN }

    fun resetLocalPeak() {
        for (i in 0 until bandCount) localPeakDb[i] = Float.NaN
    }

    fun mapLocalSelf(
        magnitudes: FloatArray,
        outBands: FloatArray,
        preGainDb: Float,
        gain: Float,
        winDb: Float = 34f,
        gammaCurve: Float = 1.15f,
        peakMax: Float = 0.95f,
        drop: Float = 0.40f,
        absFloorDb: Float = -90f,
        attack: Float = 0.06f,
        release: Float = 0.004f,
    ): Float {
        var bassSum = 0f
        val bassEnd = (bandCount * 0.14f).toInt().coerceAtLeast(6)
        val denom = (bandCount - 1).coerceAtLeast(1)
        for (i in 0 until bandCount) {
            val s0 = binStart[i]
            val e0 = binEnd[i]
            var energy: Float
            if (s0 == e0) {
                val cf = binCenterFloat[i]
                val lo = cf.toInt().coerceIn(1, maxBin - 1)
                val frac = (cf - lo).coerceIn(0f, 1f)
                energy = magnitudes[lo] * (1f - frac) + magnitudes[lo + 1] * frac
            } else {
                var sum = 0f
                for (b in s0..e0) {
                    val m = magnitudes[b]
                    sum += m * m
                }
                energy = kotlin.math.sqrt(sum / (e0 - s0 + 1))
            }

            val db = (20f * log10(energy.coerceAtLeast(1e-8f))) + preGainDb
            val prevPeak = localPeakDb[i]
            var peak = if (prevPeak.isNaN()) db else prevPeak
            peak = if (db > peak) {
                peak + (db - peak) * attack      // 上升快：鼓点一响水位立刻跟上
            } else {
                peak - (peak - db) * release     // 回落慢：安静一下不会整段塌掉
            }
            localPeakDb[i] = peak

            val floor = max(peak - winDb, absFloorDb)
            val span = max(peak - floor, 1f)
            var v = ((db - floor) / span).coerceIn(0f, 1f).pow(gammaCurve)
            v *= peakMax - drop * (i.toFloat() / denom)   // 固定左高右低形状
            if (peak < absFloorDb + 4f) v = 0f            // 这一段压根没内容就别硬抬
            val out = (v * gain).coerceIn(0f, 1f)
            outBands[i] = out
            if (i < bassEnd) bassSum += out
        }
        return (bassSum / bassEnd).coerceIn(0f, 1f)
    }

    /**
     * 本地播放（Visualizer.getFft）专用映射。
     *
     * 这条链路的 8bit 复数字节，不同机型/系统版本刻度差得离谱：有的给的是幅度，
     * 有的本身就已经是 dB。之前按“绝对 dB”或“相对整曲平均能量”去换算，都会被整体
     * 响度带偏，结果就是整排顶到屏幕最上沿、毫无起伏。
     *
     * 现在改成“拿这一帧自己的分位数做对比拉伸”：先把每个频段换成 dB 并补上均衡曲线，
     * 再按本帧第 10% / 90% 分位拉成 0..1。整体刻度乘多少、加多少全部抵消，剩下的
     * 纯粹是频段之间的强弱关系。于是每首歌都是同一把尺子：中间那档大约半屏高，
     * 最活跃的频段冲到九成，安静的频段贴底，鼓点一砸立刻有层次。
     */
    fun mapVisualizer(magnitudes: FloatArray, outBands: FloatArray, sensitivity: Float): Float {
        var frameMaxDb = -120f
        var frameMinDb = 0f

        for (i in 0 until bandCount) {
            val s = binStart[i]
            val e = binEnd[i]
            val energy: Float
            if (s == e) {
                val cf = binCenterFloat[i]
                val lo = cf.toInt().coerceIn(1, maxBin - 1)
                val frac = (cf - lo).coerceIn(0f, 1f)
                energy = magnitudes[lo] * (1f - frac) + magnitudes[lo + 1] * frac
            } else {
                var sum = 0f
                for (b in s..e) {
                    val m = magnitudes[b]
                    sum += m * m
                }
                energy = kotlin.math.sqrt(sum / (e - s + 1))
            }
            // 仅叠加 30% 均衡曲线，避免右侧高频被过度拉平
            val db = 20f * log10(energy.coerceAtLeast(1e-5f))
            scratch[i] = db
            if (db > frameMaxDb) frameMaxDb = db
            if (db < frameMinDb) frameMinDb = db
        }

        // 若整帧能量极低（静音/切歌空隙），直接输出 0 且不污染峰值包络，防止下一帧突然整排顶满
        if (frameMaxDb < -72f) {
            for (i in 0 until bandCount) outBands[i] = 0f
            return 0f
        }

        // 平滑跟踪本机当前曲目的全局峰值 dB：起峰快、回落慢，自动抵消不同机型 Visualizer 的刻度差异
        visPeakDb = if (visPeakDb.isNaN()) {
            frameMaxDb
        } else {
            val k = if (frameMaxDb > visPeakDb) 0.35f else 0.025f
            visPeakDb + (frameMaxDb - visPeakDb) * k
        }

        // 依据实际频段跨度自适应视觉动态范围（限制在 24~46dB，保证有高低错落且不顶满）
        val rawSpan = (frameMaxDb - frameMinDb).coerceIn(24f, 46f)
        visDynamicDb += (rawSpan - visDynamicDb) * 0.08f
        val rangeDb = visDynamicDb.coerceIn(24f, 46f)
        val floor = visPeakDb - rangeDb

        // 以默认 sensitivity=1.15f 对应约 1.0x 基准增益，避免默认就整体爆顶
        val sens = (sensitivity / 1.15f).coerceIn(0.35f, 1.65f)
        var bassSum = 0f
        val bassEnd = (bandCount * 0.14f).toInt().coerceAtLeast(6)

        for (i in 0 until bandCount) {
            val norm = ((scratch[i] - floor) / rangeDb).coerceIn(0f, 1f)
            // 拉开强弱层次：安静频段贴底，主旋律/鼓点自然起伏
            val gated = ((norm - 0.08f) / 0.92f).coerceIn(0f, 1f)
            val v = (gated.pow(1.45f) * sens * edgeFactor[i]).coerceIn(0f, 1f)
            outBands[i] = v
            if (i < bassEnd) bassSum += v
        }
        return (bassSum / bassEnd).coerceIn(0f, 1f)
    }
}

/**
 * 音频采集与 FFT 控制器（与 UI 完全解耦，通过 StateFlow<SpectrumFrame> 发布数据）
 */
class SpectrumAudioController(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val fft = Radix2Fft(SpectrumConfig.FFT_SIZE)
    private val mapper = MelFrequencyMapper(
        fftSize = SpectrumConfig.FFT_SIZE,
        sampleRate = SpectrumConfig.SAMPLE_RATE,
        bandCount = SpectrumConfig.BAND_COUNT,
    )

    // Visualizer 给不了 2048 点：captureSize 最多 1024，回调只有 512 组复数（bin 宽 ≈43Hz）。
    // 之前把它们当成 2048 点的 bin（21.5Hz）来映射，等于整个频谱只用了左边的数据，
    // 屏幕上 88% 之后全是空柱子，而且所有频率都画在真实频率的一半处。这里按真实 bin 数建映射器。
    private var visualizerMapper: MelFrequencyMapper? = null
    private var visualizerMapperKey = -1
    private val visualizerSmooth = FloatArray(SpectrumConfig.BAND_COUNT)

    private fun visualizerMapperFor(binCount: Int, sampleRate: Int): MelFrequencyMapper {
        val safeBins = binCount.coerceAtLeast(8)
        val key = safeBins * 1_000_003 + sampleRate
        val cached = visualizerMapper
        if (cached != null && visualizerMapperKey == key) return cached
        val built = MelFrequencyMapper(
            fftSize = safeBins * 2,
            sampleRate = sampleRate,
            bandCount = SpectrumConfig.BAND_COUNT,
        )
        visualizerSmooth.fill(0f)
        visualizerMapper = built
        visualizerMapperKey = key
        return built
    }

    private val zeroBands = FloatArray(SpectrumConfig.BAND_COUNT)
    private val _frameFlow = MutableStateFlow(SpectrumFrame(zeroBands, 0f, true))
    val frameFlow: StateFlow<SpectrumFrame> = _frameFlow.asStateFlow()

    @Volatile var mode: AudioSourceMode = AudioSourceMode.IDLE
        private set
    @Volatile var sensitivity: Float = 1.15f
    @Volatile var autoGainEnabled: Boolean = true

    @Volatile private var paused = false
    @Volatile private var suspendedByLifecycle = false
    @Volatile private var playerPrepared = false
    @Volatile private var sessionGeneration = 0

    private var micJob: Job? = null
    private var localJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var mediaPlayer: MediaPlayer? = null
    @Volatile private var lastLocalUri: Uri? = null
    @Volatile private var lastLocalPosMs: Long = 0L
    @Volatile private var localDurationMsValue: Long = 0L
    @Volatile private var pendingSeekMs: Long = -1L
    @Volatile private var usingPcmLocal: Boolean = false
    @Volatile private var localSampleRate: Int = SpectrumConfig.SAMPLE_RATE
    // PCM 直解失败的原始原因（回退到 MediaPlayer 时一并带上，便于定位是哪一步出的问题）
    @Volatile private var localDecodeError: String = ""
    private var localMapper: MelFrequencyMapper? = null
    private var localMapperRate: Int = -1
    private var visualizer: Visualizer? = null

    private val audioManager by lazy {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    private var audioFocusRequest: AudioFocusRequest? = null
    @Volatile private var hasAudioFocus = false
    @Volatile private var pausedByFocusLoss = false

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                if (mode == AudioSourceMode.LOCAL_MUSIC) {
                    pausedByFocusLoss = false
                    paused = true
                    if (usingPcmLocal) {
                        audioTrack?.let { tr -> try { tr.pause() } catch (_: Exception) {} }
                    } else if (playerPrepared) {
                        mediaPlayer?.let { mp -> try { if (mp.isPlaying) mp.pause() } catch (_: Exception) {} }
                    }
                    _frameFlow.value = SpectrumFrame(zeroBands, 0f, true)
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (mode == AudioSourceMode.LOCAL_MUSIC) {
                    pausedByFocusLoss = !paused
                    if (usingPcmLocal) {
                        audioTrack?.let { tr -> try { tr.pause() } catch (_: Exception) {} }
                    } else if (playerPrepared) {
                        mediaPlayer?.let { mp -> try { if (mp.isPlaying) mp.pause() } catch (_: Exception) {} }
                    }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (mode == AudioSourceMode.LOCAL_MUSIC) {
                    if (usingPcmLocal) {
                        audioTrack?.let { tr -> try { tr.setVolume(0.25f) } catch (_: Exception) {} }
                    } else if (playerPrepared) {
                        mediaPlayer?.let { mp -> try { mp.setVolume(0.25f, 0.25f) } catch (_: Exception) {} }
                    }
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                if (mode == AudioSourceMode.LOCAL_MUSIC) {
                    if (usingPcmLocal) {
                        audioTrack?.let { tr ->
                            try { tr.setVolume(1f) } catch (_: Exception) {}
                            if (pausedByFocusLoss && !paused && !suspendedByLifecycle) {
                                pausedByFocusLoss = false
                                try { tr.play() } catch (_: Exception) {}
                            }
                        }
                    } else if (playerPrepared) {
                        mediaPlayer?.let { mp ->
                            try { mp.setVolume(1f, 1f) } catch (_: Exception) {}
                            if (pausedByFocusLoss && !paused && !suspendedByLifecycle) {
                                pausedByFocusLoss = false
                                try { if (!mp.isPlaying) mp.start() } catch (_: Exception) {}
                            }
                        }
                    }
                }
            }
        }
    }

    private fun requestLocalAudioFocus(): Boolean {
        val am = audioManager ?: return false
        val req = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener(focusChangeListener, mainHandler)
            .build()
            .also { audioFocusRequest = it }
        return try {
            val granted = am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            hasAudioFocus = granted
            granted
        } catch (_: Exception) {
            false
        }
    }

    private fun abandonLocalAudioFocus() {
        val req = audioFocusRequest ?: return
        hasAudioFocus = false
        pausedByFocusLoss = false
        try {
            audioManager?.abandonAudioFocusRequest(req)
        } catch (_: Exception) {
        }
    }

    // 三缓冲复用 + 轻量 DSP 锁，避免高频 GC 与跨线程切换音源时的竞态读写
    private val dspLock = Any()
    private val bandRing = Array(3) { FloatArray(SpectrumConfig.BAND_COUNT) }
    private var ringWriteIdx = 0
    private val magnitudes = FloatArray(SpectrumConfig.FFT_SIZE / 2)
    // 重叠分析窗：每次左移一个 hop 再追加新样本，避免整窗跳变的阶梯延迟
    private val micWindow = FloatArray(SpectrumConfig.FFT_SIZE)
    private val sysWindow = FloatArray(SpectrumConfig.FFT_SIZE)

    // —— 本地播放（PCM）专用：按“此刻正在出声的那一段”取窗 ——
    // 解码线程只负责把样本塞进这个环、把原声写进 AudioTrack；频谱由 pullLocalFrame()
    // 依据 AudioTrack 播放头回算，保证画面对上耳朵听到的那一拍。
    private val localRing = FloatArray(1 shl 15)                       // 32768 个单声道样本（≈0.74s@44.1k）
    private val localWindow = FloatArray(SpectrumConfig.FFT_SIZE)
    private val localHann = FloatArray(SpectrumConfig.FFT_SIZE) { i ->
        (0.5 - 0.5 * kotlin.math.cos(2.0 * Math.PI * i / (SpectrumConfig.FFT_SIZE - 1).toDouble())).toFloat()
    }
    @Volatile private var localRingWritten = 0L
    @Volatile private var localQueuedFrames = 0L
    private var localPullJob: Job? = null
    // 连续取到空样本的次数：偶尔断一拍时先别刷成空屏，避免画面闪一下没了
    private var localSilentPulls = 0

    // 系统内录专用 FIFO 采样累积缓冲（容量 = 4 个 FFT 窗口，防止无界堆积且避免补零/丢样）
    private val sysPcmQueue = FloatArray(SpectrumConfig.FFT_SIZE * 4)
    private var sysQueueRead = 0
    private var sysQueueWrite = 0
    private var sysQueueCount = 0

    private fun resetSystemPcmBufferLocked() {
        sysQueueRead = 0
        sysQueueWrite = 0
        sysQueueCount = 0
        sysWindow.fill(0f)
    }

    private fun postError(onError: (String) -> Unit, message: String) {
        if (Looper.myLooper() == Looper.getMainLooper()) onError(message)
        else mainHandler.post { onError(message) }
    }

    private fun publishFrame(finished: FloatArray, bass: Float, silent: Boolean) {
        ringWriteIdx = (ringWriteIdx + 1) % bandRing.size
        _frameFlow.value = SpectrumFrame(finished, bass, silent)
    }

    /**
     * 起播、切歌、跳转时先把画面清零：
     * 否则新歌开头那零点几秒，屏上还挂着上一首最后那几根柱子，看着像卡住了。
     */
    private fun clearLocalFrame() {
        synchronized(dspLock) {
            bandRing.forEach { it.fill(0f) }
            ringWriteIdx = 0
        }
        localSilentPulls = 0
        publishFrame(bandRing[0], 0f, silent = true)
    }

    /**
     * 本地播放的取帧循环：约每 13ms 取一次（比 60fps 略快），
     * 用 AudioTrack.playbackHeadPosition 算出“此刻已经放到耳朵的这一拍”对应到环形缓存的哪个位置，
     * 从那里往回取 2048 个样本做 FFT。这样画面和声音共用同一个时间基准，不会领先也不会落后。
     */
    private fun startLocalPull(generation: Int) {
        localPullJob?.cancel()
        localPullJob = scope.launch {
            while (isActive && sessionGeneration == generation && mode == AudioSourceMode.LOCAL_MUSIC) {
                if (!paused && !suspendedByLifecycle && !pausedByFocusLoss) {
                    pullLocalFrame()
                }
                delay(13)
            }
        }
    }

    private fun pullLocalFrame() {
        val tr = audioTrack ?: return
        val written = localRingWritten
        val fftSize = SpectrumConfig.FFT_SIZE
        if (written < fftSize) return
        val head = try {
            tr.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        } catch (_: Exception) {
            return
        }
        if (head <= 0L) return
        // 已入队但还没放出来的样本数（≈ AudioTrack 缓冲深度，一般 90~110ms）
        val ahead = (localQueuedFrames - head).coerceIn(0L, 400_000L)
        val audibleEnd = written - ahead
        val start = audibleEnd - fftSize
        if (start < 0L) return
        val ringCap = localRing.size
        if (written - start > ringCap) return
        synchronized(dspLock) {
            var peak = 0f
            for (i in 0 until fftSize) {
                val sample = localRing[((start + i) % ringCap).toInt()]
                localWindow[i] = sample * localHann[i]
                val a = kotlin.math.abs(sample)
                if (a > peak) peak = a
            }
            fft.computeMagnitudes(localWindow, magnitudes)
            val target = bandRing[ringWriteIdx]
            // 注意：必须用“本地这条音频的真实采样率”建映射，否则频段边界整体偏，
            // 44.1k/48k 来回切时右侧高频会整段对不上、看起来像没声音
            val localMap = localMapperFor(localSampleRate)
            val bass = localMap.mapLocalWindow(
                magnitudes,
                target,
                preGainDb = 22f,
                // ×0.8：默认灵敏度 1.15 时实际增益 0.92，让最响的那一段停在 0.73 左右，
                // 顶端留出两成多给鼓点冲，不再整排贴到天花板
                gain = sensitivity * 0.8f,
            )
            // 这一拍取到的是空样本（解码/缓冲刚好断了一下）：先别把整屏刷成空的，
            // 只有连着空了 0.5 秒以上，才当成真的静音画成空。
            if (peak < (12f / 32768f)) {
                localSilentPulls++
                if (localSilentPulls < 40) return
            } else {
                localSilentPulls = 0
            }
            publishFrame(target, bass, silent = peak < (12f / 32768f))
        }
    }

    @SuppressLint("MissingPermission")
    fun startMicrophone(onError: (String) -> Unit) {
        stopAll(stopSystemService = true)
        val generation = sessionGeneration
        paused = false
        suspendedByLifecycle = false

        val minBuf = AudioRecord.getMinBufferSize(
            SpectrumConfig.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            postError(onError, "当前设备不支持该麦克风采样参数")
            return
        }

        val bufferSize = max(minBuf * 2, SpectrumConfig.FFT_SIZE * 4)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SpectrumConfig.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize,
            )
        } catch (e: Exception) {
            postError(onError, "麦克风初始化失败：${e.message}")
            return
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            postError(onError, "麦克风未能初始化，请检查权限或是否被其他应用占用")
            return
        }

        try {
            recorder.startRecording()
        } catch (e: Exception) {
            recorder.release()
            postError(onError, "启动麦克风录音失败：${e.message}")
            return
        }

        audioRecord = recorder
        mode = AudioSourceMode.MICROPHONE
        micJob = scope.launch {
            val hopShort = ShortArray(SpectrumConfig.HOP_SIZE)
            val fftSize = SpectrumConfig.FFT_SIZE
            try {
                while (isActive && sessionGeneration == generation) {
                    if (paused || suspendedByLifecycle) {
                        _frameFlow.value = SpectrumFrame(zeroBands, 0f, true)
                        delay(36)
                        continue
                    }
                    val readCount = recorder.read(hopShort, 0, hopShort.size)
                    if (readCount > 0) {
                        var peak = 0
                        synchronized(dspLock) {
                            if (sessionGeneration == generation) {
                                val n = min(readCount, hopShort.size)
                                System.arraycopy(micWindow, n, micWindow, 0, fftSize - n)
                                val tail = fftSize - n
                                for (i in 0 until n) {
                                    val s = hopShort[i]
                                    val a = kotlin.math.abs(s.toInt())
                                    if (a > peak) peak = a
                                    micWindow[tail + i] = s / 32768f
                                }
                                fft.computeMagnitudes(micWindow, magnitudes)
                                val target = bandRing[ringWriteIdx]
                                val bass = mapper.map(
                                    magnitudes, target,
                                    preGainDb = 16f,
                                    sensitivity = sensitivity,
                                    autoGain = autoGainEnabled,
                                    frameScale = n.toFloat() / fftSize,
                                )
                                publishFrame(target, bass, silent = peak < 12)
                            }
                        }
                    } else {
                        delay(10)
                    }
                }
            } catch (_: Exception) {
                // 正常取消
            }
        }
    }

    private fun localMapperFor(sampleRate: Int): MelFrequencyMapper {
        val sr = sampleRate.coerceAtLeast(8000)
        val cached = localMapper
        if (cached != null && localMapperRate == sr) return cached
        val built = MelFrequencyMapper(
            fftSize = SpectrumConfig.FFT_SIZE,
            sampleRate = sr,
            bandCount = SpectrumConfig.BAND_COUNT,
        )
        localMapper = built
        localMapperRate = sr
        return built
    }

    /**
     * 本地音乐播放：优先使用 MediaExtractor + MediaCodec + AudioTrack 直接解码 16bit PCM，
     * 将真实音频样本直接送入与“系统音频”完全相同的 2048 点 Radix2Fft + MelFrequencyMapper 管线，
     * 彻底绕过部分机型 Visualizer 8bit 量化失真 / 斜坡假频谱问题，并实现零滞后精准卡点。
     * 若遇极少数特殊编码无法硬/软解，则自动回退到 MediaPlayer + Visualizer。
     */
    fun startLocalAudio(uri: Uri, startAtMs: Long = 0L, onError: (String) -> Unit) {
        stopAll(stopSystemService = true)
        ExternalMediaController.pauseActive(context)
        requestLocalAudioFocus()
        val generation = sessionGeneration
        paused = false
        pausedByFocusLoss = false
        suspendedByLifecycle = false
        usingPcmLocal = true
        pendingSeekMs = -1L
        localDurationMsValue = 0L
        lastLocalUri = uri
        lastLocalPosMs = startAtMs.coerceAtLeast(0L)
        mode = AudioSourceMode.LOCAL_MUSIC

        synchronized(dspLock) {
            resetSystemPcmBufferLocked()
        }

        localJob = scope.launch {
            var extractor: MediaExtractor? = null
            var codec: MediaCodec? = null
            var track: AudioTrack? = null
            var pcmStarted = false

            // 先探一次文件能不能打开。库里残留的失效条目（文件被删/移走）会让后面的
            // MediaPlayer 报一条看不懂的 code=1，这里提前拦下并说明是哪个文件
            val readable = try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
            } catch (e: Exception) {
                AppLog.w("AudioEngine", "本地文件打开失败 uri=$uri", e)
                false
            }
            if (!readable && sessionGeneration == generation) {
                postError(onError, "这首歌的文件读不到了（可能已被移动或删除）：${uri.lastPathSegment ?: uri}")
                stopAll(stopSystemService = false)
                return@launch
            }

            fun buildTrack(sr: Int, ch: Int): AudioTrack {
                val outMask = if (ch >= 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
                val outCh = if (ch >= 2) 2 else 1
                val minBuf = AudioTrack.getMinBufferSize(sr, outMask, AudioFormat.ENCODING_PCM_16BIT)
                // 保持紧凑的约 90~100ms 硬件缓冲，让听感与 FFT 频谱紧贴同一拍
                val targetBuf = max(minBuf, (sr / 11) * outCh * 2)
                return AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sr)
                            .setChannelMask(outMask)
                            .build(),
                    )
                    .setBufferSizeInBytes(targetBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }

            try {
                extractor = MediaExtractor().apply { setDataSource(context, uri, null) }
                var audioTrackIdx = -1
                var inputFormat: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/")) {
                        audioTrackIdx = i
                        inputFormat = fmt
                        break
                    }
                }
                if (audioTrackIdx < 0 || inputFormat == null) {
                    throw IllegalStateException("未找到音频轨")
                }
                extractor.selectTrack(audioTrackIdx)
                val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
                val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                    inputFormat.getLong(MediaFormat.KEY_DURATION)
                } else 0L
                localDurationMsValue = (durationUs / 1000L).coerceAtLeast(0L)

                var sampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else SpectrumConfig.SAMPLE_RATE
                localSampleRate = sampleRate
                var channelCount = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else 2

                codec = MediaCodec.createDecoderByType(mime)
                codec.configure(inputFormat, null, null, 0)
                codec.start()

                if (startAtMs > 0L) {
                    extractor.seekTo(startAtMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                }

                val bufferInfo = MediaCodec.BufferInfo()
                var inputEos = false
                var outputBufferShort = ShortArray(4096)
                var playChunk = ShortArray(4096)

                track = buildTrack(sampleRate, channelCount)
                if (sessionGeneration != generation) {
                    try { track.release() } catch (_: Exception) {}
                    return@launch
                }
                audioTrack = track
                playerPrepared = true
                if (!paused && !suspendedByLifecycle) {
                    track.play()
                }
                pcmStarted = true
                AppLog.i(
                    "AudioEngine",
                    "本地解码起播 mime=$mime sr=$sampleRate ch=$channelCount uri=$uri",
                )
                localRingWritten = 0L
                localQueuedFrames = 0L
                clearLocalFrame()
                startLocalPull(generation)

                while (isActive && sessionGeneration == generation) {
                    val seekReq = pendingSeekMs
                    if (seekReq >= 0L) {
                        pendingSeekMs = -1L
                        try {
                            extractor.seekTo(seekReq * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                            codec.flush()
                            track?.flush()
                            localRingWritten = 0L
                            localQueuedFrames = 0L
                            localMapperFor(localSampleRate).resetLocalWindow()
                            clearLocalFrame()
                            inputEos = false
                            lastLocalPosMs = seekReq
                            synchronized(dspLock) { resetSystemPcmBufferLocked() }
                        } catch (_: Exception) {}
                    }

                    if (paused || suspendedByLifecycle || pausedByFocusLoss) {
                        track?.let { tr ->
                            try {
                                if (tr.playState == AudioTrack.PLAYSTATE_PLAYING) tr.pause()
                            } catch (_: Exception) {}
                        }
                        _frameFlow.value = SpectrumFrame(zeroBands, 0f, true)
                        delay(24)
                        continue
                    } else {
                        track?.let { tr ->
                            try {
                                if (tr.playState != AudioTrack.PLAYSTATE_PLAYING) tr.play()
                            } catch (_: Exception) {}
                        }
                    }

                    if (!inputEos) {
                        val inIdx = codec.dequeueInputBuffer(5_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                inBuf.clear()
                                val sampleSize = extractor.readSampleData(inBuf, 0)
                                if (sampleSize < 0) {
                                    codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputEos = true
                                } else {
                                    codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                    extractor.advance()
                                }
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 5_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = codec.outputFormat
                            val newRate = if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            } else sampleRate
                            val newCh = if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            } else channelCount
                            if (newRate != sampleRate || newCh != channelCount) {
                                sampleRate = newRate
                                channelCount = newCh
                                localSampleRate = newRate
                                val oldTrack = track
                                val rebuilt = buildTrack(sampleRate, channelCount)
                                track = rebuilt
                                audioTrack = rebuilt
                                if (!paused && !suspendedByLifecycle && !pausedByFocusLoss) {
                                    rebuilt.play()
                                }
                                try { oldTrack?.stop(); oldTrack?.release() } catch (_: Exception) {}
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && bufferInfo.size > 0 && sessionGeneration == generation) {
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                val shortCount = bufferInfo.size / 2
                                if (outputBufferShort.size < shortCount) {
                                    outputBufferShort = ShortArray(shortCount)
                                }
                                outBuf.asShortBuffer().get(outputBufferShort, 0, shortCount)

                                val ch = channelCount.coerceAtLeast(1)
                                val frameCount = shortCount / ch
                                if (frameCount > 0) {
                                    // 更新精确播放时间（供歌词同步）
                                    if (bufferInfo.presentationTimeUs >= 0L) {
                                        lastLocalPosMs = bufferInfo.presentationTimeUs / 1000L
                                    }

                                    // 只做两件事：样本塞进环形缓存 + 原声写进 AudioTrack。
                                    // 频谱不在这里算 —— 这里算出的画面一定比声音早，因为 AudioTrack
                                    // 里还压着约 100ms 没放出来；改由 pullLocalFrame 按播放头取窗。
                                    val ringCap = localRing.size
                                    val outCh = if (ch >= 2) 2 else 1
                                    var writeIdx = localRingWritten
                                    val tr = track
                                    var offset = 0
                                    while (offset < frameCount && sessionGeneration == generation) {
                                        val slice = min(2048, frameCount - offset)
                                        val needed = slice * outCh
                                        if (playChunk.size < needed) playChunk = ShortArray(needed)
                                        for (i in 0 until slice) {
                                            val base = (offset + i) * ch
                                            var mono: Float
                                            if (ch == 1) {
                                                val v = outputBufferShort[base]
                                                mono = v / 32768f
                                                if (outCh == 2) {
                                                    playChunk[i * 2] = v
                                                    playChunk[i * 2 + 1] = v
                                                } else {
                                                    playChunk[i] = v
                                                }
                                            } else {
                                                var acc = 0
                                                for (c in 0 until ch) acc += outputBufferShort[base + c]
                                                mono = (acc.toFloat() / ch) / 32768f
                                                if (outCh == 2) {
                                                    playChunk[i * 2] = outputBufferShort[base]
                                                    playChunk[i * 2 + 1] = outputBufferShort[base + 1]
                                                } else {
                                                    playChunk[i] = (acc / ch).toShort()
                                                }
                                            }
                                            localRing[((writeIdx + i) % ringCap).toInt()] = if (mono.isFinite()) mono else 0f
                                        }
                                        // 先真正入队，再推进计数：计数代表“AudioTrack 已经吃到哪”，
                                        // 这样用播放头回算此刻出声位置时不会因为写入阻塞而偏到前面
                                        if (tr != null) {
                                            tr.write(playChunk, 0, needed, AudioTrack.WRITE_BLOCKING)
                                        }
                                        writeIdx += slice
                                        localRingWritten = writeIdx
                                        localQueuedFrames += slice
                                        offset += slice
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                // 单曲循环：回到起点继续播
                                extractor.seekTo(0L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                                codec.flush()
                                inputEos = false
                                lastLocalPosMs = 0L
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                // 不再静默吞掉异常：把真实原因写进诊断日志，稍后用户导日志就能定位
                localDecodeError = "${e.javaClass.simpleName}: ${e.message}"
                AppLog.e("AudioEngine", "本地 PCM 解码失败 uri=$uri", e)
                if (!pcmStarted && sessionGeneration == generation) {
                    // 极少数编码解码器无法初始化时自动回退到 MediaPlayer
                    mainHandler.post {
                        if (sessionGeneration == generation) {
                            startLocalAudioLegacyFallback(uri, startAtMs, generation, onError)
                        }
                    }
                }
            } finally {
                try { codec?.stop() } catch (_: Exception) {}
                try { codec?.release() } catch (_: Exception) {}
                try { extractor?.release() } catch (_: Exception) {}
                if (audioTrack === track) audioTrack = null
                try { track?.pause() } catch (_: Exception) {}
                try { track?.release() } catch (_: Exception) {}
            }
        }
    }

    private fun startLocalAudioLegacyFallback(uri: Uri, startAtMs: Long, generation: Int, onError: (String) -> Unit) {
        if (sessionGeneration != generation) return
        usingPcmLocal = false
        val player = MediaPlayer()
        mediaPlayer = player
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            player.setDataSource(context, uri)
            player.isLooping = true
            player.setOnPreparedListener { mp ->
                if (sessionGeneration != generation || mediaPlayer !== mp) return@setOnPreparedListener
                playerPrepared = true
                if (startAtMs > 0L) {
                    try { mp.seekTo(startAtMs.toInt()) } catch (_: Exception) {}
                }
                if (!paused && !suspendedByLifecycle) {
                    if (!hasAudioFocus) requestLocalAudioFocus()
                    try {
                        mp.start()
                    } catch (e: Exception) {
                        postError(onError, "无法开始播放：${e.message}")
                        stopAll(stopSystemService = false)
                        return@setOnPreparedListener
                    }
                }
                attachVisualizer(mp.audioSessionId, generation, onError)
            }
            player.setOnErrorListener { mp, what, extra ->
                if (sessionGeneration != generation || mediaPlayer !== mp) return@setOnErrorListener true
                val reason = localDecodeError.takeIf { it.isNotBlank() }
                val msg = if (reason != null) {
                    "音频播放失败（code=$what, extra=$extra）\n解码原因：$reason"
                } else {
                    "音频播放失败（code=$what, extra=$extra）"
                }
                AppLog.e("AudioEngine", "MediaPlayer 回退失败 code=$what extra=$extra uri=$uri")
                postError(onError, msg)
                stopAll(stopSystemService = false)
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            AppLog.e("AudioEngine", "MediaPlayer 回退读取失败 uri=$uri", e)
            postError(onError, "无法读取该音频文件：${e.javaClass.simpleName} ${e.message}")
            stopAll(stopSystemService = false)
        }
    }

    /** 本地音乐播放进度（毫秒），给歌词滚动用；没在播本地音乐就返回 0 */
    fun localPositionMs(): Long {
        if (mode != AudioSourceMode.LOCAL_MUSIC) return 0L
        if (usingPcmLocal) return lastLocalPosMs.coerceAtLeast(0L)
        val player = mediaPlayer ?: return 0L
        return try {
            if (playerPrepared) player.currentPosition.toLong().coerceAtLeast(0L) else 0L
        } catch (e: Exception) {
            0L
        }
    }

    /** 本地音乐的时长（毫秒），没准备好返回 0 */
    fun localDurationMs(): Long {
        if (mode != AudioSourceMode.LOCAL_MUSIC) return 0L
        if (usingPcmLocal) return localDurationMsValue.coerceAtLeast(0L)
        val player = mediaPlayer ?: return 0L
        return try {
            if (playerPrepared) player.duration.toLong().coerceAtLeast(0L) else 0L
        } catch (e: Exception) {
            0L
        }
    }

    /** 拖动进度条式跳转（歌词会跟着重新对齐） */
    fun seekLocalTo(positionMs: Long) {
        if (mode != AudioSourceMode.LOCAL_MUSIC) return
        val total = localDurationMs()
        val target = if (total > 0L) positionMs.coerceIn(0L, total) else positionMs.coerceAtLeast(0L)
        lastLocalPosMs = target
        if (usingPcmLocal) {
            pendingSeekMs = target
            return
        }
        val player = mediaPlayer ?: return
        try {
            if (playerPrepared) player.seekTo(target.toInt())
        } catch (_: Exception) {}
    }

    /** 记住当前本地歌曲播到哪，然后彻底停掉（切到系统音频时用，进度留着待续播） */
    fun suspendLocal() {
        if (mode == AudioSourceMode.LOCAL_MUSIC) {
            if (usingPcmLocal) {
                lastLocalPosMs = lastLocalPosMs.coerceAtLeast(0L)
            } else {
                val player = mediaPlayer
                if (player != null && playerPrepared) {
                    lastLocalPosMs = try { player.currentPosition.toLong() } catch (_: Exception) { lastLocalPosMs }
                }
            }
        }
        stopAll(stopSystemService = false)
    }

    fun suspendedLocalUri(): Uri? = lastLocalUri

    fun suspendedLocalPositionMs(): Long = lastLocalPosMs

    fun hasSuspendedLocal(): Boolean = lastLocalUri != null

    private fun attachVisualizer(audioSessionId: Int, generation: Int, onError: (String) -> Unit) {
        if (sessionGeneration != generation) return
        visualizerSmooth.fill(0f)
        visualizerMapper?.resetVisualizerState()
        var created: Visualizer? = null
        try {
            created = Visualizer(audioSessionId).apply {
                val range = Visualizer.getCaptureSizeRange()
                captureSize = min(max(range[0], SpectrumConfig.FFT_SIZE), range[1])
                setDataCaptureListener(
                    object : Visualizer.OnDataCaptureListener {
                        override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) = Unit

                        override fun onFftDataCapture(v: Visualizer?, fftBytes: ByteArray?, samplingRate: Int) {
                            if (fftBytes == null || paused || suspendedByLifecycle || sessionGeneration != generation) return
                            synchronized(dspLock) {
                                if (paused || suspendedByLifecycle || sessionGeneration != generation) return
                                val pairCount = min(fftBytes.size / 2, magnitudes.size)
                                val inv = 1f / 128f
                                var peak = 0f
                                magnitudes[0] = kotlin.math.abs(fftBytes[0].toInt()) * inv
                                for (k in 1 until pairCount) {
                                    val re = fftBytes[k * 2].toFloat() * inv
                                    val im = fftBytes[k * 2 + 1].toFloat() * inv
                                    val m = hypot(re, im)
                                    magnitudes[k] = m
                                    if (m > peak) peak = m
                                }
                                for (k in pairCount until magnitudes.size) magnitudes[k] = 0f
                                val sr = if (samplingRate > 0) samplingRate else SpectrumConfig.SAMPLE_RATE
                                val visMapper = visualizerMapperFor(pairCount, sr)
                                val target = bandRing[ringWriteIdx]
                                // Visualizer 给的 8bit 数据在不同机型上刻度差别很大（有的是幅度、有的本身是 dB），
                                // 按绝对音量算必然整排顶到最上沿。这里改用“本帧分位数拉伸”（见 mapVisualizer），
                                // 整体响度被自动抵消，画面只剩频段之间的强弱关系。
                                visMapper.mapVisualizer(
                                    magnitudes = magnitudes,
                                    outBands = target,
                                    sensitivity = sensitivity,
                                )
                                // Visualizer 每秒只给约 20 张互不重叠的快照，逐帧毛刺很明显：
                                // 这里做一层快起慢落的轻平滑，只用于本地播放这条链路。
                                var bassSum = 0f
                                val bassEnd = (SpectrumConfig.BAND_COUNT * 0.14f).toInt().coerceAtLeast(6)
                                for (i in 0 until SpectrumConfig.BAND_COUNT) {
                                    val cur = visualizerSmooth[i]
                                    val value = target[i]
                                    val down = if (peak < 0.004f) 0.55f else 0.30f
                                    val cur2 = cur + (value - cur) * if (value > cur) 0.92f else down
                                    visualizerSmooth[i] = cur2
                                    target[i] = cur2
                                    if (i < bassEnd) bassSum += cur2
                                }
                                publishFrame(target, (bassSum / bassEnd).coerceIn(0f, 1f), silent = peak < 0.002f)
                            }
                        }
                    },
                    Visualizer.getMaxCaptureRate(),
                    false,
                    true,
                )
                enabled = true
            }
            visualizer = created
        } catch (e: Exception) {
            try { created?.release() } catch (_: Exception) {}
            postError(onError, "频谱分析器初始化失败：${e.message}")
        }
    }

    /**
     * 切换到系统音频捕获模式（不释放仍在运行的 MediaProjection 前台服务）
     */
    fun startSystemAudio() {
        stopAll(stopSystemService = false)
        val generation = sessionGeneration
        paused = false
        suspendedByLifecycle = false
        synchronized(dspLock) {
            resetSystemPcmBufferLocked()
        }
        mode = AudioSourceMode.SYSTEM_AUDIO
        SystemAudioBridge.onPcmFrame = { pcmShort, readCount ->
            if (readCount > 0 && mode == AudioSourceMode.SYSTEM_AUDIO && !paused && !suspendedByLifecycle && sessionGeneration == generation) {
                synchronized(dspLock) {
                    if (mode == AudioSourceMode.SYSTEM_AUDIO && !paused && !suspendedByLifecycle && sessionGeneration == generation) {
                        val cap = sysPcmQueue.size
                        val incoming = min(readCount, pcmShort.size)
                        val startOffset: Int
                        val writeLen: Int
                        if (incoming >= cap) {
                            // 单次异常大块直接丢弃旧数据，保留最新一个缓冲容量
                            resetSystemPcmBufferLocked()
                            startOffset = incoming - cap
                            writeLen = cap
                        } else {
                            // 积压超过上限时丢弃最旧采样追帧，控制延迟
                            val overflow = sysQueueCount + incoming - cap
                            if (overflow > 0) {
                                sysQueueRead = (sysQueueRead + overflow) % cap
                                sysQueueCount -= overflow
                            }
                            startOffset = 0
                            writeLen = incoming
                        }

                        for (i in 0 until writeLen) {
                            val s = pcmShort[startOffset + i] / 32768f; sysPcmQueue[sysQueueWrite] = if (s.isFinite()) s else 0f
                            sysQueueWrite = (sysQueueWrite + 1) % cap
                        }
                        sysQueueCount += writeLen

                        // 重叠分析：每攒够一个 hop 就推进一帧；窗口仍为2048，低频分辨不丢、起峰更及时
                        val fftSize = SpectrumConfig.FFT_SIZE
                        val hop = SpectrumConfig.HOP_SIZE
                        while (sysQueueCount >= hop) {
                            System.arraycopy(sysWindow, hop, sysWindow, 0, fftSize - hop)
                            var peak = 0f
                            val tail = fftSize - hop
                            for (i in 0 until hop) {
                                val sample = sysPcmQueue[sysQueueRead]
                                sysQueueRead = (sysQueueRead + 1) % cap
                                sysWindow[tail + i] = sample
                                val a = kotlin.math.abs(sample)
                                if (a > peak) peak = a
                            }
                            sysQueueCount -= hop
                            fft.computeMagnitudes(sysWindow, magnitudes)
                            val target = bandRing[ringWriteIdx]
                            val bass = mapper.map(
                                magnitudes,
                                target,
                                preGainDb = 16f,
                                sensitivity = sensitivity,
                                autoGain = autoGainEnabled,
                                frameScale = hop.toFloat() / fftSize,
                            )
                            publishFrame(target, bass, silent = peak < (12f / 32768f))
                        }
                    }
                }
            }
        }
    }

    fun onHostPause() {
        suspendedByLifecycle = true
        synchronized(dspLock) {
            resetSystemPcmBufferLocked()
        }
        if (mode == AudioSourceMode.LOCAL_MUSIC) {
            if (usingPcmLocal) {
                audioTrack?.let { tr -> try { if (tr.playState == AudioTrack.PLAYSTATE_PLAYING) tr.pause() } catch (_: Exception) {} }
            } else if (playerPrepared) {
                mediaPlayer?.let { mp -> try { if (mp.isPlaying) mp.pause() } catch (_: Exception) {} }
            }
        }
        // 系统音频捕获模式下故意不停止 MediaProjection 前台服务，便于切去其他音乐 App 后继续保活
    }

    fun onHostResume() {
        suspendedByLifecycle = false
        if (!paused && mode == AudioSourceMode.LOCAL_MUSIC) {
            ExternalMediaController.pauseActive(context)
            requestLocalAudioFocus()
            if (usingPcmLocal) {
                audioTrack?.let { tr -> try { if (tr.playState != AudioTrack.PLAYSTATE_PLAYING) tr.play() } catch (_: Exception) {} }
            } else if (playerPrepared) {
                mediaPlayer?.let { mp -> try { if (!mp.isPlaying) mp.start() } catch (_: Exception) {} }
            }
        }
        // 若系统音频服务仍存活则自动重新挂接 PCM 回调（免弹窗复用！）
        if (SystemAudioBridge.isRunning && mode != AudioSourceMode.LOCAL_MUSIC && mode != AudioSourceMode.MICROPHONE) {
            if (mode != AudioSourceMode.SYSTEM_AUDIO) startSystemAudio()
        }
    }

    fun togglePause(): Boolean {
        if (mode == AudioSourceMode.IDLE) return false
        paused = !paused
        if (paused) {
            synchronized(dspLock) {
                resetSystemPcmBufferLocked()
            }
            _frameFlow.value = SpectrumFrame(zeroBands, 0f, true)
        }
        if (mode == AudioSourceMode.LOCAL_MUSIC) {
            if (usingPcmLocal) {
                audioTrack?.let { tr ->
                    try {
                        if (paused && tr.playState == AudioTrack.PLAYSTATE_PLAYING) tr.pause()
                        else if (!paused && !suspendedByLifecycle && tr.playState != AudioTrack.PLAYSTATE_PLAYING) {
                            ExternalMediaController.pauseActive(context)
                            requestLocalAudioFocus()
                            tr.play()
                        }
                    } catch (_: Exception) {}
                }
            } else if (playerPrepared) {
                mediaPlayer?.let { mp ->
                    try {
                        if (paused && mp.isPlaying) mp.pause()
                        else if (!paused && !suspendedByLifecycle && !mp.isPlaying) {
                            ExternalMediaController.pauseActive(context)
                            requestLocalAudioFocus()
                            mp.start()
                        }
                    } catch (_: Exception) {}
                }
            }
        }
        return paused
    }

    fun stopAll(stopSystemService: Boolean = true) {
        sessionGeneration += 1
        mode = AudioSourceMode.IDLE
        paused = false
        playerPrepared = false
        suspendedByLifecycle = false
        _frameFlow.value = SpectrumFrame(zeroBands, 0f, true)
        SystemAudioBridge.onPcmFrame = null
        synchronized(dspLock) {
            resetSystemPcmBufferLocked()
        }
        if (stopSystemService && SystemAudioBridge.isRunning) {
            try {
                context.startService(SystemAudioCaptureService.createStopIntent(context))
            } catch (_: Exception) {}
        }
        micJob?.cancel()
        micJob = null
        localJob?.cancel()
        localJob = null
        localPullJob?.cancel()
        localPullJob = null
        localRingWritten = 0L
        localQueuedFrames = 0L
        usingPcmLocal = false
        pendingSeekMs = -1L
        audioTrack?.let { tr ->
            try { tr.pause() } catch (_: Exception) {}
            try { tr.release() } catch (_: Exception) {}
        }
        audioTrack = null
        audioRecord?.let { rec ->
            try { if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) rec.stop() } catch (_: Exception) {}
            try { rec.release() } catch (_: Exception) {}
        }
        audioRecord = null
        visualizer?.let { vis ->
            try { vis.enabled = false; vis.release() } catch (_: Exception) {}
        }
        visualizer = null
        mediaPlayer?.let { mp ->
            try { if (playerPrepared && mp.isPlaying) mp.stop() } catch (_: Exception) {}
            try { mp.release() } catch (_: Exception) {}
        }
        mediaPlayer = null
        abandonLocalAudioFocus()
    }

    fun release(stopSystemService: Boolean = false) {
        stopAll(stopSystemService = stopSystemService)
        scope.cancel()
    }
}
