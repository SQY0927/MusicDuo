package com.eq.audio

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.eq.audio.audio.AudioController
import com.eq.audio.audio.QueuedTrack
import com.eq.audio.audio.LevelMeters
import com.eq.audio.audio.WavWriter
import com.eq.audio.data.BuiltInPresets
import com.eq.audio.data.EqSettings
import com.eq.audio.data.EffectCatalog
import com.eq.audio.data.Preset
import com.eq.audio.data.SettingsStore
import com.eq.audio.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import kotlin.random.Random

data class AppState(
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val loop: Boolean = false,
    val shuffle: Boolean = false,
    val volume: Float = 1f,
    val exportProgress: Float? = null,
    val meters: LevelMeters = LevelMeters(0f, 0f, -120f, -120f, 0f)
)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val store = SettingsStore(application)
    private val decoder = com.eq.audio.audio.AudioDecoder(application)
    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state.asStateFlow()
    private val _settings = MutableStateFlow(store.loadSettings())
    val settings: StateFlow<EqSettings> = _settings.asStateFlow()
    private val _playlist = MutableStateFlow(store.loadPlaylist())
    val playlist: StateFlow<List<Track>> = _playlist.asStateFlow()
    private val _presets = MutableStateFlow(BuiltInPresets.all + store.loadPresets())
    val presets: StateFlow<List<Preset>> = _presets.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _message = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val message: SharedFlow<String> = _message.asSharedFlow()
    private var currentTrack: Track? = null
    private var shuffle = false
    private var volume = 1f
    private var saveJob: Job? = null
    private var loadJob: Job? = null

    init {
        AudioController.initialize(application)
        AudioController.configure(_settings.value)
        viewModelScope.launch {
            while (true) {
                val snapshot = AudioController.snapshot()
                if (snapshot.isPlaying || _state.value.isPlaying) {
                    val ended = AudioController.hasEnded()
                    val meter = AudioController.meters() ?: _state.value.meters
                    _state.value = _state.value.copy(
                        currentTrack = snapshot.currentTrack ?: currentTrack,
                        isPlaying = snapshot.isPlaying,
                        positionMs = snapshot.positionMs,
                        durationMs = snapshot.durationMs,
                        meters = meter
                    )
                    currentTrack = snapshot.currentTrack ?: currentTrack
                    if (ended && !_settings.value.loopEnabled) nextInternal()
                }
                delay(150)
            }
        }
    }

    fun addTracks(uris: List<Uri>, context: Context) {
        if (uris.isEmpty() || _busy.value) return
        viewModelScope.launch {
            _busy.value = true
            runCatching {
                withContext(Dispatchers.IO) {
                    uris.mapNotNull { uri ->
                        runCatching {
                            runCatching {
                                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            val imported = decoder.importAudio(uri)
                            val id = System.currentTimeMillis() + Random.nextLong(0, 1_000_000)
                            val file = File(context.filesDir, "audio/$id.audio").apply { parentFile?.mkdirs() }
                            imported.file.renameTo(file) || imported.file.copyTo(file).also { imported.file.delete() }
                            Track(id, uri.toString(), imported.name)
                        }.getOrNull()
                    }
                }
            }.onSuccess { added ->
                if (added.isEmpty()) {
                    _message.emit("没有添加可读取的音频")
                } else {
                    val first = added.first()
                    val updated = _playlist.value + added
                    _playlist.value = updated
                    store.savePlaylist(updated)
                    playTrack(first)
                    _message.emit("已添加 ${added.size} 首音频")
                }
            }.onFailure { _message.emit(it.message ?: "音频添加失败") }
            _busy.value = false
        }
    }

    fun playTrack(track: Track) {
        if (_busy.value) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _busy.value = true
            AudioController.pause()
            runCatching {
                withContext(Dispatchers.IO) {
                    val file = trackFile(track)
                    AudioController.load(track, file, _settings.value)
                }
            }.onSuccess {
                currentTrack = track
                _state.value = _state.value.copy(currentTrack = track, isPlaying = false, positionMs = 0)
                AudioController.play()
                _state.value = AudioController.snapshot().copy(loop = _settings.value.loopEnabled, shuffle = shuffle, volume = volume)
            }.onFailure {
                if (it is CancellationException) return@launch
                _message.emit(it.message ?: "音频加载失败")
            }
            _busy.value = false
        }
    }

    fun togglePlay() {
        if (currentTrack == null) {
            _playlist.value.firstOrNull()?.let(::playTrack)
        } else if (AudioController.snapshot().isPlaying) {
            AudioController.pause()
        } else {
            AudioController.play()
        }
        _state.value = AudioController.snapshot().copy(loop = _settings.value.loopEnabled, shuffle = shuffle, volume = volume)
    }

    fun stop() {
        AudioController.stop()
        _state.value = _state.value.copy(isPlaying = false, positionMs = 0)
    }

    fun seekTo(progress: Float) {
        AudioController.seekTo(progress)
        _state.value = AudioController.snapshot().copy(loop = _settings.value.loopEnabled, shuffle = shuffle, volume = volume)
    }

    fun setLoop(enabled: Boolean) {
        updateSettings { it.copy(loopEnabled = enabled) }
    }

    fun setShuffle(enabled: Boolean) { shuffle = enabled }

    fun setVolume(value: Float) {
        volume = value.coerceIn(0f, 1f)
        AudioController.setVolume(volume)
        _state.value = _state.value.copy(volume = volume)
    }

    fun next() { nextInternal() }
    fun previous() {
        val tracks = _playlist.value
        val index = tracks.indexOfFirst { it.id == currentTrack?.id }
        if (index >= 0) playTrack(tracks[if (index <= 0) tracks.lastIndex else index - 1])
    }

    private fun nextInternal() {
        val tracks = _playlist.value
        if (tracks.isEmpty()) return
        val currentIndex = tracks.indexOfFirst { it.id == currentTrack?.id }
        val next = if (shuffle && tracks.size > 1) {
            var index = currentIndex
            while (index == currentIndex) index = Random.nextInt(tracks.size)
            tracks[index]
        } else if (currentIndex < tracks.lastIndex) {
            tracks[currentIndex + 1]
        } else {
            AudioController.stop()
            _state.value = _state.value.copy(isPlaying = false, positionMs = 0)
            return
        }
        playTrack(next)
    }

    fun removeTrack(track: Track) {
        val updated = _playlist.value.filterNot { it.id == track.id }
        _playlist.value = updated
        store.savePlaylist(updated)
        trackFile(track).delete()
        if (currentTrack?.id == track.id) {
            AudioController.unload()
            currentTrack = null
            _state.value = AppState(loop = _settings.value.loopEnabled, shuffle = shuffle, volume = volume)
        }
    }

    fun clearPlaylist() {
        AudioController.unload()
        _playlist.value.forEach { trackFile(it).delete() }
        _playlist.value = emptyList()
        store.savePlaylist(emptyList())
        currentTrack = null
        _state.value = AppState(loop = _settings.value.loopEnabled, shuffle = shuffle, volume = volume)
    }

    fun updateGain(index: Int, value: Float) {
        if (index !in 0..30) return
        val snapped = (Math.round(value * 2f) / 2f).coerceIn(-6f, 6f)
        updateSettings { current ->
            current.copy(gains = current.gains.mapIndexed { i, old -> if (i == index) snapped else old }, activePreset = "custom")
        }
    }

    fun resetEq() = updateSettings { it.copy(gains = List(31) { 0f }, activePreset = "flat") }
    fun applyPreset(preset: Preset) = updateSettings { it.copy(gains = preset.gains.map { gain -> gain.coerceIn(-6f, 6f) }, activePreset = preset.id) }

    fun savePreset(name: String) {
        if (name.isBlank()) return
        _presets.value = BuiltInPresets.all + store.addPreset(name, _settings.value.gains)
    }

    fun importPresets(uri: Uri, context: Context) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { store.importPresets(context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: error("预设文件无效")) }
            }.onSuccess {
                _presets.value = BuiltInPresets.all + it
                _message.emit("预设已导入")
            }.onFailure { _message.emit(it.message ?: "预设导入失败") }
        }
    }

    fun exportPresets(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(store.exportPresets().toByteArray()) } ?: error("无法写入文件") }
            }.onSuccess { _message.emit("预设已导出") }.onFailure { _message.emit(it.message ?: "预设导出失败") }
        }
    }

    fun updateEffect(key: String, value: Float) {
        val definition = EffectCatalog.definitions.firstOrNull { it.key == key } ?: return
        updateSettings { it.copy(effects = it.effects + (key to value.coerceIn(0f, definition.max))) }
    }

    fun updateSettings(transform: (EqSettings) -> EqSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        AudioController.configure(updated)
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(500)
            withContext(Dispatchers.IO) { store.saveSettings(_settings.value) }
        }
    }

    fun resetEffects() = updateSettings {
        it.copy(
            effects = EffectCatalog.defaults(), dynamicEqEnabled = false, dynamicThreshold = -30f,
            dynamicRatio = 6f, channelMode = "stereo", surroundEnabled = false, splitChannelEnabled = false,
            leftGain = 1f, rightGain = 1f, softMode = false
        )
    }

    fun resetAll() = updateSettings { EqSettings() }
    fun saveSettings() { store.saveSettings(_settings.value) }

    fun loadSettings(context: Context) {
        runCatching { store.loadSettings() }.onSuccess {
            _settings.value = it
            AudioController.configure(it)
            _message.emit("设置已加载")
        }.onFailure { _message.emit("设置加载失败") }
    }

    fun importSettings(uri: Uri, context: Context) {
        viewModelScope.launch {
            var imported: EqSettings? = null
            runCatching {
                val text = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: error("设置文件无效") }
                val raw = JSONObject(text)
                if (raw.has("linearPhaseEnabled") && !raw.has("softMode")) raw.put("softMode", raw.getBoolean("linearPhaseEnabled"))
                if (raw.has("dynEQThreshold") && !raw.has("dynamicThreshold")) raw.put("dynamicThreshold", raw.getDouble("dynEQThreshold"))
                if (raw.has("dynEQRatio") && !raw.has("dynamicRatio")) raw.put("dynamicRatio", raw.getDouble("dynEQRatio"))
                if (raw.has("leftChannelGain") && !raw.has("leftGain")) raw.put("leftGain", raw.getDouble("leftChannelGain"))
                if (raw.has("rightChannelGain") && !raw.has("rightGain")) raw.put("rightGain", raw.getDouble("rightChannelGain"))
                val loaded = EqSettings.fromJson(raw)
                if (raw.has("customPresets")) withContext(Dispatchers.IO) { store.importLegacyPresets(raw) }
                imported = loaded
                loaded
            }.onSuccess {
                _presets.value = BuiltInPresets.all + store.loadPresets()
                updateSettings { imported ?: it }
                _message.emit("设置已导入")
            }.onFailure { _message.emit(it.message ?: "设置导入失败") }
        }
    }

    fun exportSettings(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(_settings.value.toJson().toString(2).toByteArray()) } ?: error("无法写入文件")
                }
            }.onSuccess { _message.emit("设置已导出") }.onFailure { _message.emit(it.message ?: "设置导出失败") }
        }
    }

    fun exportAudio(uri: Uri, context: Context) {
        val track = currentTrack
        if (track == null) {
            viewModelScope.launch { _message.emit("请先选择音频") }
            return
        }
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            val wasPlaying = AudioController.snapshot().isPlaying
            AudioController.pause()
            runCatching {
                val targetRate = _settings.value.exportSampleRate.takeIf { it > 0 } ?: track.sampleRate
                withContext(Dispatchers.IO) {
                    val rendered = AudioController.render(_settings.value, targetRate)
                    context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                        WavWriter.write(output, rendered, targetRate, _settings.value.exportFormat) { progress ->
                            _state.value = _state.value.copy(exportProgress = progress)
                        }
                    } ?: error("无法写入导出文件")
                }
            }.onSuccess { _message.emit("导出完成") }.onFailure { _message.emit(it.message ?: "导出失败") }
            _state.value = _state.value.copy(exportProgress = null)
            if (wasPlaying) AudioController.play()
            _busy.value = false
        }
    }

    fun visualization(): FloatArray? = AudioController.visualization()

    private fun trackFile(track: Track): File = File(getApplication<Application>().filesDir, "audio/${track.id}.audio")

    override fun onCleared() {
        saveJob?.cancel()
        store.saveSettings(_settings.value)
        AudioController.release()
        super.onCleared()
    }
}
