package com.eq.audio

import com.eq.audio.data.BuiltInPresets
import com.eq.audio.data.EffectCatalog
import com.eq.audio.data.EqSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioConfigurationTest {
    @Test
    fun nativeParameterLayoutIsStable() {
        val params = EqSettings().nativeParams()
        assertEquals(59, params.size)
        assertEquals(31, params.copyOfRange(0, 31).size)
        assertEquals(1f, params[49], 0f)
        assertEquals(0f, params[50], 0f)
        assertEquals(-30f, params[52], 0f)
        assertEquals(1f, params[57], 0f)
        assertEquals(1f, params[58], 0f)
    }

    @Test
    fun allBuiltInPresetsHave31ValidBands() {
        BuiltInPresets.all.forEach { preset ->
            assertEquals(31, preset.gains.size)
            assertTrue(preset.gains.all { it in -6f..6f })
        }
    }

    @Test
    fun effectCatalogCoversPrototypeControls() {
        assertEquals(18, EffectCatalog.definitions.size)
        assertEquals(100f, EffectCatalog.defaults()["outputGain"] ?: 0f, 0f)
        assertEquals(50f, EffectCatalog.defaults()["stereoBalance"] ?: 0f, 0f)
        assertEquals(300f, EffectCatalog.max("outputGain"), 0f)
        assertEquals(100f, EffectCatalog.max("stereoBalance"), 0f)
    }
}
