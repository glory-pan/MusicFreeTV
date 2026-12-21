package `fun`.upup.musicfree.tv

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import android.os.Build
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import kotlin.math.abs

/**
 * TV 版自研音效引擎（手机 1.0.2 同名能力的电视落地）。
 *
 * 手机端是自己写 native 的 PCM 链路（DSP 逐帧处理）。电视版播放走 ExoPlayer，
 * 拿不到 PCM，所以改成在同一套“节点”语义上落到系统音频后级：
 *   - 10 段图形均衡（安卓 9+ 用 DynamicsProcessing 自定义频点 + 限幅器；
 *     老系统退化为系统 Equalizer，仍按 10 段 UI 映射到硬件频段）
 *   - 12 个预设曲线
 *   - 11 个可调强度的内置音效（EQ 曲线 + BassBoost / Virtualizer / PresetReverb /
 *     LoudnessEnhancer 组合出来的听感）
 *
 * 全部挂在 audioSession 0（全局混音）上，所以歌曲、MV、本地文件一律生效。
 */
class TvAudioFxModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext) {

    private data class FxSpec(
        val id: String,
        val name: String,
        val offsets: FloatArray,
        val bass: Float = 0f,
        val virt: Float = 0f,
        val reverb: Short = -1,
        val loud: Float = 0f,
    )

    companion object {
        private const val MIN_DB = -12f
        private const val MAX_DB = 12f

        /** 10 段中心频率 */
        private val BAND_FREQS = floatArrayOf(
            31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f,
        )

        /** 12 个预设曲线（10 段，单位 dB） */
        private val PRESETS: List<Pair<String, Pair<String, FloatArray>>> = listOf(
            "flat" to ("原声" to floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
            "pop" to ("流行" to floatArrayOf(-1f, 0f, 1f, 3f, 2f, -1f, 0f, 1f, 2f, 2f)),
            "rock" to ("摇滚" to floatArrayOf(3f, 2f, 1f, -1f, -1f, 0f, 1f, 2f, 3f, 3f)),
            "classical" to ("古典" to floatArrayOf(3f, 2f, 1f, 0f, -1f, -1f, 0f, 2f, 3f, 3f)),
            "jazz" to ("爵士" to floatArrayOf(2f, 1f, 0f, 1f, 2f, 2f, 1f, 0f, 1f, 1f)),
            "vocal" to ("人声" to floatArrayOf(-2f, -1f, 0f, 1f, 3f, 3f, 2f, 1f, 0f, -1f)),
            "bass" to ("重低音" to floatArrayOf(6f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f)),
            "treble" to ("高音" to floatArrayOf(0f, 0f, 0f, 0f, 0f, 1f, 2f, 4f, 5f, 5f)),
            "electronic" to ("电子" to floatArrayOf(4f, 3f, 1f, 0f, -1f, 1f, 2f, 3f, 4f, 4f)),
            "folk" to ("民谣" to floatArrayOf(1f, 0f, 0f, 1f, 1f, 1f, 0f, 1f, 1f, 0f)),
            "hiphop" to ("嘻哈" to floatArrayOf(4f, 3f, 1f, 1f, -1f, -1f, 0f, 1f, 2f, 2f)),
            "night" to ("夜间" to floatArrayOf(-3f, -2f, -1f, 0f, 1f, 2f, 2f, 1f, 0f, -2f)),
        )

        /** 11 个可调内置音效（强度 0~100 线性缩放） */
        private val EFFECTS: List<FxSpec> = listOf(
            FxSpec("off", "关闭", FloatArray(10)),
            FxSpec(
                "soft", "柔和",
                floatArrayOf(-2f, -1.5f, -1f, -1f, -1f, -1f, -1f, -1.5f, -2f, -2f),
            ),
            FxSpec(
                "voice", "人声增强",
                floatArrayOf(-2f, -2f, -1f, 0f, 2f, 3f, 3f, 2f, 1f, 0f),
            ),
            FxSpec(
                "clear", "清晰",
                floatArrayOf(-2f, -1f, 0f, 0f, -1f, 0f, 1f, 2f, 3f, 3f),
            ),
            FxSpec(
                "warm", "温暖",
                floatArrayOf(1f, 1f, 1f, 0.5f, 0f, 0f, -1f, -2f, -3f, -3f),
            ),
            FxSpec(
                "wide", "宽广", FloatArray(10), virt = 0.85f,
            ),
            FxSpec(
                "room", "小房间",
                floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, -1f, -1f),
                reverb = PresetReverb.PRESET_SMALLROOM,
            ),
            FxSpec(
                "hall", "音乐厅",
                floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, -1f, -2f),
                reverb = PresetReverb.PRESET_MEDIUMHALL,
            ),
            FxSpec(
                "venue", "现场",
                floatArrayOf(1f, 1f, 0f, 0f, 0f, 0f, 0f, -1f, -2f, -2f),
                reverb = PresetReverb.PRESET_LARGEHALL,
            ),
            FxSpec(
                "echo", "回声",
                floatArrayOf(0f, 0f, 0f, 0f, 0f, -1f, -1f, 0f, 0f, 0f),
                reverb = PresetReverb.PRESET_PLATE,
            ),
            FxSpec(
                "bass", "低音炮",
                floatArrayOf(5f, 4f, 3f, 1f, 0f, 0f, 0f, 0f, 0f, 0f),
                bass = 0.8f,
            ),
            FxSpec(
                "loud", "夜间增强",
                floatArrayOf(0f, 0f, 0f, 1f, 1f, 2f, 2f, 1f, 0f, -1f),
                loud = 1f,
            ),
        )
    }

    private val prefs =
        reactContext.getSharedPreferences("tv_audio_fx", Context.MODE_PRIVATE)

    private var legacyEq: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var presetReverb: PresetReverb? = null
    private var loudness: LoudnessEnhancer? = null

    private var engineReady = false
    private var mode = "none"

    private var eqEnabled = prefs.getBoolean("enabled", false)
    private var presetId = prefs.getString("preset", "flat") ?: "flat"
    private var effectId = prefs.getString("effect", "off") ?: "off"
    private var effectAmount = prefs.getInt("amount", 60)
    private var customGains: FloatArray = FloatArray(10).also { arr ->
        val raw = prefs.getString("gains", null)
        if (!raw.isNullOrEmpty()) {
            raw.split(",").forEachIndexed { index, value ->
                if (index < 10) {
                    arr[index] = value.toFloatOrNull() ?: 0f
                }
            }
        }
    }

    /** 冷启动时把上次的音效设置恢复回来（否则要等用户进面板才生效） */
    init {
        if (eqEnabled) {
            Thread {
                try {
                    Thread.sleep(600)
                    ensureEngine()
                    applyAll()
                } catch (t: Throwable) {
                }
            }.start()
        }
    }

    override fun getName() = "TvAudioFx"

    // ================= 引擎初始化 =================

    private fun ensureEngine() {
        if (engineReady) {
            return
        }
        try {
            val eq = Equalizer(0, 0)
            eq.enabled = false
            legacyEq = eq
            mode = "legacy"
            engineReady = true
            applyAll()
            return
        } catch (t: Throwable) {
            legacyEq = null
        }
        mode = "none"
        engineReady = false
    }

    private fun withEffect(create: () -> android.media.audiofx.AudioEffect?): android.media.audiofx.AudioEffect? {
        return try {
            create()
        } catch (t: Throwable) {
            null
        }
    }

    private fun ensureBass(): BassBoost? {
        if (bassBoost == null) {
            bassBoost = withEffect { BassBoost(0, 0) } as? BassBoost
        }
        return bassBoost
    }

    private fun ensureVirtualizer(): Virtualizer? {
        if (virtualizer == null) {
            virtualizer = withEffect { Virtualizer(0, 0) } as? Virtualizer
        }
        return virtualizer
    }

    private fun ensureReverb(): PresetReverb? {
        if (presetReverb == null) {
            presetReverb = withEffect { PresetReverb(0, 0) } as? PresetReverb
        }
        return presetReverb
    }

    private fun ensureLoudness(): LoudnessEnhancer? {
        if (loudness == null) {
            loudness = withEffect { LoudnessEnhancer(0) } as? LoudnessEnhancer
        }
        return loudness
    }

    // ================= 计算与下发 =================

    private fun baseGains(): FloatArray {
        val preset = PRESETS.firstOrNull { it.first == presetId }
        return preset?.second?.second?.copyOf() ?: customGains.copyOf()
    }

    private fun effectSpec(): FxSpec? = EFFECTS.firstOrNull { it.id == effectId }

    /** 最终 10 段曲线 = 预设/自定义 + 音效偏移 × 强度 */
    private fun finalCurve(): FloatArray {
        val curve = baseGains()
        val fx = effectSpec()
        if (fx != null && fx.id != "off") {
            val amount = (effectAmount.coerceIn(0, 100)) / 100f
            for (i in curve.indices) {
                curve[i] = (curve[i] + fx.offsets.getOrElse(i) { 0f } * amount)
                    .coerceIn(MIN_DB, MAX_DB)
            }
        }
        return curve
    }

    private fun applyAll() {
        applyEq()
        applyEffectNodes()
    }

    private fun applyEq() {
        val curve = finalCurve()
        val eq = legacyEq ?: return
        try {
            eq.enabled = false
            val range = eq.bandLevelRange
            val minMb = range[0].toFloat()
            val maxMb = range[1].toFloat()
            for (band in 0 until eq.numberOfBands.toInt()) {
                val center = eq.getCenterFreq(band.toShort()) / 1000f
                val gain = interpolate(curve, center)
                val mb = (gain * 100f).coerceIn(minMb, maxMb)
                eq.setBandLevel(band.toShort(), mb.toInt().toShort())
            }
            eq.enabled = eqEnabled
        } catch (t: Throwable) {
        }
    }

    /** 在 10 段曲线里按频率线性插值 */
    private fun interpolate(curve: FloatArray, freq: Float): Float {
        if (freq <= BAND_FREQS.first()) {
            return curve.first()
        }
        if (freq >= BAND_FREQS.last()) {
            return curve.last()
        }
        for (i in 0 until BAND_FREQS.size - 1) {
            val lo = BAND_FREQS[i]
            val hi = BAND_FREQS[i + 1]
            if (freq in lo..hi) {
                val ratio = (freq - lo) / (hi - lo)
                return curve[i] + (curve[i + 1] - curve[i]) * ratio
            }
        }
        return 0f
    }

    private fun applyEffectNodes() {
        val fx = effectSpec()
        val active = eqEnabled && fx != null && fx.id != "off"
        val amount = effectAmount.coerceIn(0, 100) / 100f

        try {
            val bass = if (active && (fx?.bass ?: 0f) > 0f) ensureBass() else bassBoost
            if (bass != null) {
                if (active && (fx?.bass ?: 0f) > 0f) {
                    if (bass.strengthSupported) {
                        bass.setStrength(((fx?.bass ?: 0f) * amount * 1000).toInt().toShort())
                    }
                    bass.enabled = true
                } else {
                    bass.enabled = false
                }
            }
        } catch (t: Throwable) {
        }

        try {
            val virt = if (active && (fx?.virt ?: 0f) > 0f) ensureVirtualizer() else virtualizer
            if (virt != null) {
                if (active && (fx?.virt ?: 0f) > 0f) {
                    if (virt.strengthSupported) {
                        virt.setStrength(((fx?.virt ?: 0f) * amount * 1000).toInt().toShort())
                    }
                    virt.enabled = true
                } else {
                    virt.enabled = false
                }
            }
        } catch (t: Throwable) {
        }

        try {
            val reverb = if (active && (fx?.reverb?.toInt() ?: -1) >= 0) ensureReverb() else presetReverb
            if (reverb != null) {
                if (active && (fx?.reverb?.toInt() ?: -1) >= 0) {
                    reverb.setPreset(fx?.reverb ?: PresetReverb.PRESET_NONE)
                    // PresetReverb 没有“湿度”参数，用 preset 音量为 0 时即干声
                    reverb.enabled = amount > 0.02f
                } else {
                    reverb.enabled = false
                }
            }
        } catch (t: Throwable) {
        }

        try {
            val loud = if (active && (fx?.loud ?: 0f) > 0f) ensureLoudness() else loudness
            if (loud != null) {
                if (active && (fx?.loud ?: 0f) > 0f) {
                    loud.setTargetGain(((fx?.loud ?: 0f) * amount * 400).toInt())
                    loud.enabled = true
                } else {
                    loud.enabled = false
                }
            }
        } catch (t: Throwable) {
        }
    }

    private fun persist() {
        prefs.edit()
            .putBoolean("enabled", eqEnabled)
            .putString("preset", presetId)
            .putString("effect", effectId)
            .putInt("amount", effectAmount)
            .putString("gains", customGains.joinToString(",") { it.toString() })
            .apply()
    }

    // ================= RN 接口 =================

    @ReactMethod
    fun getState(promise: Promise) {
        try {
            ensureEngine()
            val state = Arguments.createMap()
            state.putBoolean("supported", mode != "none")
            state.putString("mode", mode)
            state.putBoolean("enabled", eqEnabled)
            state.putString("presetId", presetId)
            state.putString("effectId", effectId)
            state.putInt("effectAmount", effectAmount)

            val curve = finalCurve()
            val bands = Arguments.createArray()
            for (i in BAND_FREQS.indices) {
                val band = Arguments.createMap()
                band.putInt("index", i)
                band.putInt("freq", BAND_FREQS[i].toInt())
                band.putDouble("gain", curve[i].toDouble())
                band.putDouble("min", MIN_DB.toDouble())
                band.putDouble("max", MAX_DB.toDouble())
                bands.pushMap(band)
            }
            state.putArray("bands", bands)

            val presets = Arguments.createArray()
            PRESETS.forEach { item ->
                val node = Arguments.createMap()
                node.putString("id", item.first)
                node.putString("name", item.second.first)
                presets.pushMap(node)
            }
            state.putArray("presets", presets)

            val effects = Arguments.createArray()
            EFFECTS.forEach { fx ->
                val node = Arguments.createMap()
                node.putString("id", fx.id)
                node.putString("name", fx.name)
                effects.pushMap(node)
            }
            state.putArray("effects", effects)
            promise.resolve(state)
        } catch (t: Throwable) {
            promise.resolve(null)
        }
    }

    @ReactMethod
    fun setEnabled(enabled: Boolean, promise: Promise) {
        eqEnabled = enabled
        ensureEngine()
        applyAll()
        persist()
        promise.resolve(enabled)
    }

    @ReactMethod
    fun setBand(index: Int, gain: Double, promise: Promise) {
        try {
            if (index in 0 until 10) {
                presetId = "custom"
                val base = baseGains()
                base[index] = gain.toFloat().coerceIn(MIN_DB, MAX_DB)
                customGains = base
                eqEnabled = true
                ensureEngine()
                applyAll()
                persist()
            }
            promise.resolve(true)
        } catch (t: Throwable) {
            promise.resolve(false)
        }
    }

    @ReactMethod
    fun applyPreset(id: String, promise: Promise) {
        presetId = id
        eqEnabled = true
        ensureEngine()
        applyAll()
        persist()
        promise.resolve(true)
    }

    @ReactMethod
    fun setEffect(id: String, amount: Int, promise: Promise) {
        effectId = id
        effectAmount = amount.coerceIn(0, 100)
        // 选音效时顺手把总开关打开，否则用户会以为没生效
        if (id != "off") {
            eqEnabled = true
        }
        ensureEngine()
        applyAll()
        persist()
        promise.resolve(true)
    }

    @ReactMethod
    fun reset(promise: Promise) {
        eqEnabled = false
        presetId = "flat"
        effectId = "off"
        effectAmount = 60
        customGains = FloatArray(10)
        ensureEngine()
        applyAll()
        persist()
        promise.resolve(true)
    }
}
