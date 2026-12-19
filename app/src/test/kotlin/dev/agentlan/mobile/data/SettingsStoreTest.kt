package dev.agentlan.mobile.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SettingsStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun defaultsToFollowTheSystem() = runBlocking {
        val store = SettingsStore(File(temp.root, "settings.json"))
        val loaded = store.ensureLoaded()
        assertEquals(ThemeMode.SYSTEM, loaded.themeMode)
        assertEquals(1, loaded.version)
    }

    @Test
    fun themeOverridePersistsAcrossStores() = runBlocking {
        val file = File(temp.root, "settings.json")
        val store = SettingsStore(file)
        store.setThemeMode(ThemeMode.DARK)
        assertTrue(file.isFile)
        assertTrue(file.readText().contains("\"themeMode\":\"dark\""))
        assertTrue(file.readText().contains("\"themeMode\":\"dark\""))

        val reloaded = SettingsStore(file)
        assertEquals(ThemeMode.DARK, reloaded.ensureLoaded().themeMode)

        store.setThemeMode(ThemeMode.LIGHT)
        assertTrue(file.readText().contains("\"themeMode\":\"light\""))
        assertEquals(ThemeMode.LIGHT, SettingsStore(file).apply { ensureLoaded() }.state.value.themeMode)

        store.setThemeMode(ThemeMode.SYSTEM)
        // The default (system) is omitted from the file and reads back as SYSTEM.
        assertEquals(ThemeMode.SYSTEM, SettingsStore(file).apply { ensureLoaded() }.state.value.themeMode)
        assertEquals(ThemeMode.SYSTEM, SettingsCodec.decode(file.readText())!!.themeMode)
    }

    @Test
    fun corruptOrUnknownSettingsFallBackToDefaults() = runBlocking {
        val file = File(temp.root, "settings.json")
        file.writeText("{ broken")
        val corrupted = SettingsStore(file)
        assertEquals(ThemeMode.SYSTEM, corrupted.ensureLoaded().themeMode)

        file.writeText("""{"themeMode":"neon","version":1}""")
        val unknown = SettingsStore(file)
        assertEquals(ThemeMode.SYSTEM, unknown.ensureLoaded().themeMode)
    }

    @Test
    fun allThreeThemeModesRoundTrip() = runBlocking {
        val file = File(temp.root, "settings.json")
        val store = SettingsStore(file)
        for (mode in ThemeMode.entries) {
            store.setThemeMode(mode)
            val reloaded = SettingsStore(file)
            assertEquals(mode, reloaded.ensureLoaded().themeMode)
        }
    }

    @Test
    fun settingsFileHasNoSecretsAndNoTempLeftovers() = runBlocking {
        val file = File(temp.root, "settings.json")
        val store = SettingsStore(file)
        store.update { it.copy(themeMode = ThemeMode.DARK) }
        val raw = file.readText()
        assertFalse(raw.contains("pin", ignoreCase = true))
        assertFalse(raw.contains("cookie", ignoreCase = true))
        assertEquals(listOf("settings.json"), temp.root.list()!!.toList())
        assertEquals(1, SettingsCodec.decode(raw)!!.version)
    }
}
