package com.eq.audio.data

import org.json.JSONArray
import org.json.JSONObject

data class Track(
    val id: Long,
    val uri: String,
    val name: String,
    val durationMs: Long = 0,
    val sampleRate: Int = 0,
    val channels: Int = 0
)

data class EqSettings(
    val gains: List<Float> = List(31) { 0f },
    val qValues: List<Float> = List(31) { 1.4f },
    val effects: Map<String, Float> = EffectCatalog.defaults(),
    val eqEnabled: Boolean = true,
    val softMode: Boolean = false,
    val linearPhaseEnabled: Boolean = false,
    val dynamicEqEnabled: Boolean = false,
    val dynamicThreshold: Float = -30f,
    val dynamicRatio: Float = 6f,
    val dynamicAttackMs: Float = 5f,
    val dynamicReleaseMs: Float = 180f,
    val midSideEnabled: Boolean = false,
    val limiterEnabled: Boolean = true,
    val limiterThresholdDb: Float = -1f,
    val limiterReleaseMs: Float = 80f,
    val channelMode: String = "stereo",
    val surroundEnabled: Boolean = false,
    val splitChannelEnabled: Boolean = false,
    val leftGain: Float = 1f,
    val rightGain: Float = 1f,
    val loopEnabled: Boolean = false,
    val exportFormat: String = "wav16",
    val exportSampleRate: Int = 0,
    val activePreset: String = "flat"
) {
    fun nativeParams(): FloatArray {
        val effectValues = EffectCatalog.keys.map { effects[it] ?: 0f }
        return gains.toFloatArray() + qValues.toFloatArray() + effectValues.toFloatArray() + floatArrayOf(
            if (eqEnabled) 1f else 0f,
            if (softMode) 1f else 0f,
            if (dynamicEqEnabled) 1f else 0f,
            dynamicThreshold,
            dynamicRatio,
            when (channelMode) { "left" -> 1f; "right" -> 2f; else -> 0f },
            if (surroundEnabled) 1f else 0f,
            if (splitChannelEnabled) 1f else 0f,
            leftGain,
            rightGain,
            if (linearPhaseEnabled) 1f else 0f,
            dynamicAttackMs,
            dynamicReleaseMs,
            if (midSideEnabled) 1f else 0f,
            if (limiterEnabled) 1f else 0f,
            limiterThresholdDb,
            limiterReleaseMs
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 4)
        put("gains", JSONArray(gains))
        put("qValues", JSONArray(qValues))
        put("effects", JSONObject(effects))
        put("eqEnabled", eqEnabled)
        put("softMode", softMode)
        put("linearPhaseEnabled", linearPhaseEnabled)
        put("dynamicEqEnabled", dynamicEqEnabled)
        put("dynamicThreshold", dynamicThreshold)
        put("dynamicRatio", dynamicRatio)
        put("dynamicAttackMs", dynamicAttackMs)
        put("dynamicReleaseMs", dynamicReleaseMs)
        put("midSideEnabled", midSideEnabled)
        put("limiterEnabled", limiterEnabled)
        put("limiterThresholdDb", limiterThresholdDb)
        put("limiterReleaseMs", limiterReleaseMs)
        put("channelMode", channelMode)
        put("surroundEnabled", surroundEnabled)
        put("splitChannelEnabled", splitChannelEnabled)
        put("leftGain", leftGain)
        put("rightGain", rightGain)
        put("loopEnabled", loopEnabled)
        put("exportFormat", exportFormat)
        put("exportSampleRate", exportSampleRate)
        put("activePreset", activePreset)
    }

    companion object {
        fun fromJson(json: JSONObject): EqSettings {
            val gainsArray = json.optJSONArray("gains")
            val gains = List(31) { i ->
                gainsArray?.optDouble(i, 0.0)?.toFloat()?.coerceIn(-6f, 6f) ?: 0f
            }
            val qArray = json.optJSONArray("qValues")
            val qValues = List(31) { i ->
                qArray?.optDouble(i, 1.4)?.toFloat()?.coerceIn(0.3f, 10f) ?: 1.4f
            }
            val effectJson = json.optJSONObject("effects") ?: JSONObject()
            val effects = EffectCatalog.defaults().mapValues { (key, default) ->
                val max = EffectCatalog.max(key)
                (if (effectJson.has(key)) effectJson.optDouble(key, default.toDouble()).toFloat() else default)
                    .coerceIn(0f, max)
            }
            return EqSettings(
                gains = gains,
                qValues = qValues,
                effects = effects,
                eqEnabled = json.optBoolean("eqEnabled", true),
                softMode = json.optBoolean("softMode", false),
                linearPhaseEnabled = json.optBoolean("linearPhaseEnabled", false),
                dynamicEqEnabled = json.optBoolean("dynamicEqEnabled", false),
                dynamicThreshold = json.optDouble("dynamicThreshold", -30.0).toFloat().coerceIn(-60f, 0f),
                dynamicRatio = json.optDouble("dynamicRatio", 6.0).toFloat().coerceIn(1f, 40f),
                dynamicAttackMs = json.optDouble("dynamicAttackMs", 5.0).toFloat().coerceIn(0.1f, 100f),
                dynamicReleaseMs = json.optDouble("dynamicReleaseMs", 180.0).toFloat().coerceIn(10f, 2000f),
                midSideEnabled = json.optBoolean("midSideEnabled", false),
                limiterEnabled = json.optBoolean("limiterEnabled", true),
                limiterThresholdDb = json.optDouble("limiterThresholdDb", -1.0).toFloat().coerceIn(-20f, 0f),
                limiterReleaseMs = json.optDouble("limiterReleaseMs", 80.0).toFloat().coerceIn(10f, 1000f),
                channelMode = json.optString("channelMode", "stereo").takeIf { it in listOf("stereo", "left", "right") } ?: "stereo",
                surroundEnabled = json.optBoolean("surroundEnabled", false),
                splitChannelEnabled = json.optBoolean("splitChannelEnabled", false),
                leftGain = json.optDouble("leftGain", 1.0).toFloat().coerceIn(0f, 2f),
                rightGain = json.optDouble("rightGain", 1.0).toFloat().coerceIn(0f, 2f),
                loopEnabled = json.optBoolean("loopEnabled", false),
                exportFormat = json.optString("exportFormat", "wav16").takeIf { it in ExportFormats } ?: "wav16",
                exportSampleRate = json.optInt("exportSampleRate", 0).takeIf { it in SampleRates } ?: 0,
                activePreset = json.optString("activePreset", "flat")
            )
        }
    }
}

data class Preset(val id: String, val name: String, val gains: List<Float>, val builtIn: Boolean = false, val qValues: List<Float> = List(31) { 1.4f })

object EffectCatalog {
    val definitions = listOf(
        EffectDefinition("bassBoost", "低音增强", "basic", 500f),
        EffectDefinition("dynamicBass", "动态低音", "basic", 500f),
        EffectDefinition("warmth", "温暖感", "basic", 500f),
        EffectDefinition("vocalEnhance", "人声增强", "basic", 500f),
        EffectDefinition("presence", "临场感", "basic", 500f),
        EffectDefinition("clarity", "清晰度", "basic", 500f),
        EffectDefinition("trebleBoost", "高音增强", "basic", 500f),
        EffectDefinition("dynamicEnhance", "动态压缩", "spatial", 500f),
        EffectDefinition("ambiance", "氛围感", "spatial", 500f),
        EffectDefinition("surround", "环绕感", "spatial", 500f),
        EffectDefinition("reverb", "混响", "spatial", 500f),
        EffectDefinition("stereoWidener", "立体声展宽", "spatial", 500f),
        EffectDefinition("harmonicExciter", "谐波激励", "professional", 500f),
        EffectDefinition("tubeSaturation", "电子管饱和", "professional", 500f),
        EffectDefinition("deEsser", "去齿音", "professional", 500f),
        EffectDefinition("loudnessMaximizer", "响度最大化", "master", 500f),
        EffectDefinition("outputGain", "输出增益", "master", 300f),
        EffectDefinition("stereoBalance", "声道平衡", "master", 100f)
    )
    val keys = definitions.map { it.key }
    val categories = listOf(
        "basic" to "基础增强",
        "spatial" to "空间效果",
        "professional" to "专业处理",
        "master" to "母带处理"
    )
    fun defaults() = definitions.associate { it.key to if (it.key == "outputGain") 100f else if (it.key == "stereoBalance") 50f else 0f }
    fun max(key: String) = definitions.first { it.key == key }.max
}

data class EffectDefinition(val key: String, val name: String, val category: String, val max: Float)

object ExportFormats = listOf("wav16", "wav24", "wav32")
object SampleRates = listOf(0, 44100, 48000, 96000, 192000)

object BuiltInPresets {
    val all = listOf(
        Preset("flat", "平坦", List(31) { 0f }, true),
        Preset("rock", "摇滚", listOf(3, 3, 2, 2, 1, 0, -1, -1, 0, 1, 2, 3, 4, 4, 3, 2, 1, 0, 0, 1, 2, 3, 4, 4, 3, 2, 1, 0, -1, -1, 0).map { it.toFloat() }, true),
        Preset("classical", "古典", (listOf(4, 3, 2, 1) + List(21) { 0 } + listOf(1, 2, 3, 4, 4, 4)).map { it.toFloat() }, true),
        Preset("pop", "流行", listOf(-1, 0, 0, 1, 2, 3, 4, 4, 3, 2, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 2, 3, 3, 2, 1, 0, 0, -1, -1, -1).map { it.toFloat() }, true),
        Preset("jazz", "爵士", listOf(2, 2, 1, 0, 0, 0, 0, 0, 1, 2, 3, 3, 2, 1, 0, 0, 0, 0, 0, 0, 0, 0, 1, 2, 3, 3, 2, 1, 0, 0, 0).map { it.toFloat() }, true),
        Preset("bass", "低音", (listOf(4, 4, 3, 3, 2, 2, 1) + List(24) { 0 }).map { it.toFloat() }, true),
        Preset("treble", "高音", (List(24) { 0 } + listOf(1, 2, 3, 4, 4, 4, 4)).map { it.toFloat() }, true),
        Preset("vocal", "人声", listOf(-2, -1, 0, 0, 1, 2, 3, 4, 4, 3, 2, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -2, -2).map { it.toFloat() }, true),
        Preset("fengxue", "仿:风雪调音", listOf(3, 3, 3, 3, 3, 3, 2, 2, 2, 2, 1, 1, 1, 2, 2, 2, 2, 1, 0, -1, 1, 0, 0, 1, -2, 0, -1, -1, 1, 2, 1).map { it.toFloat() }, true),
        Preset("ultimate", "极致听感", listOf(2, 2, 2, 2, 3, 3, 3, 2, 2, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, -1, -1, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2).map { it.toFloat() }, true)
    ).map { preset -> preset.copy(gains = preset.gains.map { it.coerceIn(-6f, 6f) }) }
}
