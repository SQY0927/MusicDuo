package com.eq.audio

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.eq.audio.ui.EqApp
import com.eq.audio.ui.theme.LocalAudioEqTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    private val audioPicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) vm.addTracks(uris, applicationContext)
    }

    private val presetPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importPresets(uri, applicationContext)
    }

    private val presetExport = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) vm.exportPresets(uri)
    }

    private val settingsPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importSettings(uri, applicationContext)
    }

    private val settingsExport = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) vm.exportSettings(uri)
    }

    private val audioExport = registerForActivityResult(
        ActivityResultContracts.CreateDocument("audio/wav")
    ) { uri ->
        if (uri != null) vm.exportAudio(uri, applicationContext)
    }

    private val storagePermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // SAF remains usable even when legacy storage permission is denied.
        audioPicker.launch(arrayOf("audio/*"))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingAudio(intent)
        setContent {
            LocalAudioEqTheme {
                EqApp(
                    vm = vm,
                    onPickAudio = ::requestAudioSelection,
                    onImportPresets = { presetPicker.launch(arrayOf("application/json")) },
                    onExportPresets = { presetExport.launch(jsonFileName("eq_presets")) },
                    onImportSettings = { settingsPicker.launch(arrayOf("application/json")) },
                    onExportSettings = { settingsExport.launch(jsonFileName("eq_settings")) },
                    onExportAudio = {
                        audioExport.launch(
                            "local_audio_eq_${fileTimestamp()}.wav"
                        )
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingAudio(intent)
    }

    private fun requestAudioSelection() {
        val needsLegacyPermission = Build.VERSION.SDK_INT <= Build.VERSION_CODES.S
        val permissionGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
        if (needsLegacyPermission && !permissionGranted) {
            storagePermission.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        } else {
            audioPicker.launch(arrayOf("audio/*"))
        }
    }

    private fun handleIncomingAudio(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri -> vm.addTracks(listOf(uri), applicationContext) }
        }
    }

    private fun jsonFileName(prefix: String): String =
        "${prefix}_${fileTimestamp()}.json"

    private fun fileTimestamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
}
