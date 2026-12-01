package com.eq.audio.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class SettingsStore(context: Context) {
    private val file = File(context.filesDir, "eq_settings.json")
    private val presetFile = File(context.filesDir, "custom_presets.json")
    private val playlistFile = File(context.filesDir, "playlist.json")

    fun loadSettings(): EqSettings = runCatching {
        if (file.exists()) EqSettings.fromJson(JSONObject(file.readText())) else EqSettings()
    }.getOrDefault(EqSettings())

    fun saveSettings(settings: EqSettings) = runCatching {
        file.writeText(settings.toJson().toString(2))
    }

    fun loadPresets(): List<Preset> = runCatching {
        val array = JSONArray(presetFile.readText())
        List(array.length()) { i ->
            val item = array.getJSONObject(i)
            Preset(
                item.getString("id"),
                item.getString("name"),
                List(31) { index -> item.getJSONArray("gains").getDouble(index).toFloat().coerceIn(-6f, 6f) },
                qValues = List(31) { index -> item.optJSONArray("qValues")?.optDouble(index, 1.4)?.toFloat()?.coerceIn(0.3f, 10f) ?: 1.4f }
            )
        }
    }.getOrDefault(emptyList())

    fun savePresets(presets: List<Preset>) {
        val array = JSONArray()
        presets.forEach { preset ->
            array.put(JSONObject().apply {
                put("id", preset.id)
                put("name", preset.name)
                put("gains", JSONArray(preset.gains))
                put("qValues", JSONArray(preset.qValues))
            })
        }
        presetFile.writeText(array.toString(2))
    }

    fun addPreset(name: String, gains: List<Float>, qValues: List<Float> = List(31) { 1.4f }): List<Preset> {
        val preset = Preset(UUID.randomUUID().toString(), name.trim(), gains.map { it.coerceIn(-6f, 6f) }, qValues = qValues.map { it.coerceIn(0.3f, 10f) })
        return (loadPresets() + preset).also(::savePresets)
    }

    fun deletePreset(id: String): List<Preset> = loadPresets().filterNot { it.id == id }.also(::savePresets)

    fun importPresets(json: String): List<Preset> {
        val root = runCatching { JSONObject(json) }.getOrNull()
        val array = root?.optJSONArray("presets") ?: runCatching { JSONArray(json) }.getOrElse {
            val source = root ?: error("预设文件格式无效")
            JSONArray().apply {
                source.keys().forEach { key ->
                    val item = source.getJSONObject(key)
                    put(JSONObject().apply {
                        put("id", key)
                        put("name", item.optString("name", key))
                        put("gains", item.getJSONArray("gains"))
                    })
                }
            }
        }
        val imported = List(array.length()) { index ->
            val item = array.getJSONObject(index)
            val gainArray = item.getJSONArray("gains")
            Preset(
                UUID.randomUUID().toString(),
                item.getString("name").take(60),
                List(31) { gainArray.optDouble(it, 0.0).toFloat().coerceIn(-6f, 6f) },
                qValues = List(31) { item.optJSONArray("qValues")?.optDouble(it, 1.4)?.toFloat()?.coerceIn(0.3f, 10f) ?: 1.4f }
            )
        }
        return (loadPresets() + imported).also(::savePresets)
    }

    fun importLegacyPresets(item: JSONObject) {
        val presets = item.optJSONArray("customPresets") ?: return
        val imported = List(presets.length()) { index ->
            val preset = presets.getJSONObject(index)
            val gains = preset.getJSONArray("gains")
            Preset(UUID.randomUUID().toString(), preset.optString("name", "导入预设"), List(31) { gains.optDouble(it, 0.0).toFloat().coerceIn(-6f, 6f) })
        }
        savePresets(loadPresets() + imported)
    }

    fun exportPresets(): String = JSONObject().apply {
        put("version", 1)
        put("presets", JSONArray().apply {
            loadPresets().forEach { preset ->
                put(JSONObject().apply {
                    put("id", preset.id)
                    put("name", preset.name)
                    put("gains", JSONArray(preset.gains))
                put("qValues", JSONArray(preset.qValues))
                })
            }
        })
    }.toString(2)

    fun loadPlaylist(): List<Track> = runCatching {
        val array = JSONArray(playlistFile.readText())
        List(array.length()) { i ->
            val item = array.getJSONObject(i)
            Track(item.getLong("id"), item.getString("uri"), item.getString("name"), item.optLong("durationMs"))
        }
    }.getOrDefault(emptyList())

    fun savePlaylist(tracks: List<Track>) {
        val array = JSONArray()
        tracks.forEach { track ->
            array.put(JSONObject().apply {
                put("id", track.id)
                put("uri", track.uri)
                put("name", track.name)
                put("durationMs", track.durationMs)
            })
        }
        playlistFile.writeText(array.toString(2))
    }
}
