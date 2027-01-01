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

    @Test
    fun nearbyPermissionFlagsDefaultFalseAndPersistAlongsideTheTheme() = runBlocking {
        val file = File(temp.root, "settings.json")
        val store = SettingsStore(file)
        val initial = store.ensureLoaded()
        assertFalse(initial.nearbyPermissionPromptSeen)
        assertFalse(initial.nearbyPermissionRequested)
        // Defaults are not written to the file.
        assertFalse(file.exists())

        store.setNearbyPermissionPromptSeen(true)
        val promptSeen = SettingsStore(file).apply { ensureLoaded() }.state.value
        assertTrue(promptSeen.nearbyPermissionPromptSeen)
        assertFalse(promptSeen.nearbyPermissionRequested)

        store.setNearbyPermissionRequested(true)
        val both = SettingsStore(file).apply { ensureLoaded() }.state.value
        assertTrue(both.nearbyPermissionPromptSeen)
        assertTrue(both.nearbyPermissionRequested)

        store.setThemeMode(ThemeMode.DARK)
        val reloaded = SettingsStore(file).apply { ensureLoaded() }
        assertEquals(ThemeMode.DARK, reloaded.state.value.themeMode)
        assertTrue(reloaded.state.value.nearbyPermissionPromptSeen)
        assertTrue(reloaded.state.value.nearbyPermissionRequested)

        val raw = file.readText()
        assertTrue(raw.contains("\"nearbyPermissionPromptSeen\":true"))
        assertTrue(raw.contains("\"nearbyPermissionRequested\":true"))
        assertEquals(1, SettingsCodec.decode(raw)!!.version)
    }

    @Test
    fun localNetworkPermissionFlagsDefaultFalseAndPersistAlongsideTheTheme() = runBlocking {
        val file = File(temp.root, "settings.json")
        val store = SettingsStore(file)
        val initial = store.ensureLoaded()
        assertFalse(initial.localNetworkPermissionPromptSeen)
        assertFalse(initial.localNetworkPermissionRequested)
        assertFalse(file.exists())

        store.setLocalNetworkPermissionPromptSeen(true)
        val promptSeen = SettingsStore(file).apply { ensureLoaded() }.state.value
        assertTrue(promptSeen.localNetworkPermissionPromptSeen)
        assertFalse(promptSeen.localNetworkPermissionRequested)
        assertFalse("nearby flags must remain independent", promptSeen.nearbyPermissionPromptSeen)

        store.setLocalNetworkPermissionRequested(true)
        val both = SettingsStore(file).apply { ensureLoaded() }.state.value
        assertTrue(both.localNetworkPermissionPromptSeen)
        assertTrue(both.localNetworkPermissionRequested)

        store.setThemeMode(ThemeMode.DARK)
        val reloaded = SettingsStore(file).apply { ensureLoaded() }
        assertEquals(ThemeMode.DARK, reloaded.state.value.themeMode)
        assertTrue(reloaded.state.value.localNetworkPermissionPromptSeen)
        assertTrue(reloaded.state.value.localNetworkPermissionRequested)

        val raw = file.readText()
        assertTrue(raw.contains("\"localNetworkPermissionPromptSeen\":true"))
        assertTrue(raw.contains("\"localNetworkPermissionRequested\":true"))
        assertEquals(1, SettingsCodec.decode(raw)!!.version)
    }

    @Test
    fun workDetailsDefaultsAreDetailedAndOnCompletion() = runBlocking {
        val file = File(temp.root, "settings.json")
        val store = SettingsStore(file)
        val initial = store.ensureLoaded()
        assertEquals(WorkDetailsMode.DETAILED, initial.workDetails)
        assertEquals(CollapseTiming.ON_COMPLETION, initial.collapseTiming)
        // Defaults are not written to the file.
        assertFalse(file.exists())
    }

    @Test
    fun workDetailsAndCollapseTimingPersistAlongsideThemeAndNearbyFlags() = runBlocking {
        val file = File(temp.root, "settings.json")
        val store = SettingsStore(file)
        store.setThemeMode(ThemeMode.DARK)
        store.setNearbyPermissionPromptSeen(true)

        store.setWorkDetails(WorkDetailsMode.VERBOSE)
        assertTrue(file.readText().contains("\"workDetails\":\"verbose\""))
        store.setCollapseTiming(CollapseTiming.ON_NEXT_MESSAGE)
        val raw = file.readText()
        assertTrue(raw.contains("\"collapseTiming\":\"next-input\""))
        assertTrue(raw.contains("\"themeMode\":\"dark\""))
        assertTrue(raw.contains("\"nearbyPermissionPromptSeen\":true"))

        val reloaded = SettingsStore(file).apply { ensureLoaded() }.state.value
        assertEquals(ThemeMode.DARK, reloaded.themeMode)
        assertEquals(WorkDetailsMode.VERBOSE, reloaded.workDetails)
        assertEquals(CollapseTiming.ON_NEXT_MESSAGE, reloaded.collapseTiming)
        assertTrue(reloaded.nearbyPermissionPromptSeen)
    }

    @Test
    fun allWorkDetailsModesAndCollapseTimingsRoundTrip() = runBlocking {
        val file = File(temp.root, "settings.json")
        val store = SettingsStore(file)
        for (mode in WorkDetailsMode.entries) {
            store.setWorkDetails(mode)
            assertEquals(mode, SettingsStore(file).apply { ensureLoaded() }.state.value.workDetails)
            val raw = file.readText()
            when (mode) {
                WorkDetailsMode.DETAILED -> {
                    // Default omitted from the JSON but decodes back to DETAILED.
                    assertFalse(raw.contains("\"workDetails\""))
                    assertEquals(WorkDetailsMode.DETAILED, SettingsCodec.decode(raw)!!.workDetails)
                }
                else -> assertTrue("${mode.wire} should be stored", raw.contains("\"workDetails\":\"${mode.wire}\""))
            }
        }
        for (timing in CollapseTiming.entries) {
            store.setCollapseTiming(timing)
            assertEquals(timing, SettingsStore(file).apply { ensureLoaded() }.state.value.collapseTiming)
            val raw = file.readText()
            when (timing) {
                CollapseTiming.ON_COMPLETION -> {
                    assertFalse(raw.contains("\"collapseTiming\""))
                    assertEquals(CollapseTiming.ON_COMPLETION, SettingsCodec.decode(raw)!!.collapseTiming)
                }
                else -> assertTrue("${timing.wire} should be stored", raw.contains("\"collapseTiming\":\"${timing.wire}\""))
            }
        }
    }

    @Test
    fun unknownOrMissingWorkDetailsFieldsFallBackWithoutLosingOtherSettings() {
        val unknown = SettingsCodec.decode(
            """{"version":1,"themeMode":"dark","nearbyPermissionPromptSeen":true,"workDetails":"bogus","collapseTiming":"later"}""",
        )!!
        assertEquals(ThemeMode.DARK, unknown.themeMode)
        assertTrue(unknown.nearbyPermissionPromptSeen)
        assertEquals(WorkDetailsMode.DETAILED, unknown.workDetails)
        assertEquals(CollapseTiming.ON_COMPLETION, unknown.collapseTiming)

        val nulls = SettingsCodec.decode(
            """{"version":1,"themeMode":"light","workDetails":null,"collapseTiming":null,"nearbyPermissionRequested":true}""",
        )!!
        assertEquals(ThemeMode.LIGHT, nulls.themeMode)
        assertTrue(nulls.nearbyPermissionRequested)
        assertEquals(WorkDetailsMode.DETAILED, nulls.workDetails)
        assertEquals(CollapseTiming.ON_COMPLETION, nulls.collapseTiming)

        val old = SettingsCodec.decode("""{"version":1,"themeMode":"dark"}""")!!
        assertEquals(ThemeMode.DARK, old.themeMode)
        assertEquals(WorkDetailsMode.DETAILED, old.workDetails)
        assertEquals(CollapseTiming.ON_COMPLETION, old.collapseTiming)

        val wrongType = SettingsCodec.decode("""{"themeMode":"dark","workDetails":7,"collapseTiming":false}""")!!
        assertEquals(ThemeMode.DARK, wrongType.themeMode)
        assertEquals(WorkDetailsMode.DETAILED, wrongType.workDetails)
        assertEquals(CollapseTiming.ON_COMPLETION, wrongType.collapseTiming)
    }

    @Test
    fun textSizeDefaultsToSmallAndIsNotWrittenUntilChanged() = runBlocking {
        val file = File(temp.root, "settings.json")
        val store = SettingsStore(file)
        val initial = store.ensureLoaded()
        assertEquals(TextSizePreset.SMALL, initial.textSize)
        assertEquals(TextSizePreset.SMALL, store.state.value.textSize)
        // Defaults are not written to the file.
        assertFalse(file.exists())
    }

    @Test
    fun normalAndLargeTextSizesPersistAndSmallIsTheOmittedDefault() = runBlocking {
        val file = File(temp.root, "settings.json")
        val store = SettingsStore(file)
        store.ensureLoaded()

        store.setTextSize(TextSizePreset.NORMAL)
        assertTrue(file.readText().contains("\"textSize\":\"normal\""))
        assertEquals(TextSizePreset.NORMAL, store.state.value.textSize)
        assertEquals(
            TextSizePreset.NORMAL,
            SettingsStore(file).apply { ensureLoaded() }.state.value.textSize,
        )

        store.setTextSize(TextSizePreset.LARGE)
        assertTrue(file.readText().contains("\"textSize\":\"large\""))
        assertEquals(
            TextSizePreset.LARGE,
            SettingsStore(file).apply { ensureLoaded() }.state.value.textSize,
        )

        store.setTextSize(TextSizePreset.SMALL)
        val raw = file.readText()
        // Small is the default, so it is omitted from the file and decodes back.
        assertFalse(raw.contains("\"textSize\""))
        assertEquals(TextSizePreset.SMALL, SettingsCodec.decode(raw)!!.textSize)
        assertEquals(
            TextSizePreset.SMALL,
            SettingsStore(file).apply { ensureLoaded() }.state.value.textSize,
        )
    }

    @Test
    fun textSizePersistsAlongsideThemeAndWorkDetails() = runBlocking {
        val file = File(temp.root, "settings.json")
        val store = SettingsStore(file)
        store.ensureLoaded()
        store.setThemeMode(ThemeMode.DARK)
        store.setWorkDetails(WorkDetailsMode.COMPACT)
        store.setCollapseTiming(CollapseTiming.ON_NEXT_MESSAGE)
        store.setTextSize(TextSizePreset.LARGE)

        val raw = file.readText()
        assertTrue(raw.contains("\"themeMode\":\"dark\""))
        assertTrue(raw.contains("\"workDetails\":\"compact\""))
        assertTrue(raw.contains("\"collapseTiming\":\"next-input\""))
        assertTrue(raw.contains("\"textSize\":\"large\""))

        val reloaded = SettingsStore(file).apply { ensureLoaded() }.state.value
        assertEquals(ThemeMode.DARK, reloaded.themeMode)
        assertEquals(WorkDetailsMode.COMPACT, reloaded.workDetails)
        assertEquals(CollapseTiming.ON_NEXT_MESSAGE, reloaded.collapseTiming)
        assertEquals(TextSizePreset.LARGE, reloaded.textSize)
    }

    @Test
    fun unknownNullMissingOrWrongTypeTextSizeFallsBackToSmallWithoutLosingOtherSettings() {
        val unknown = SettingsCodec.decode(
            """{"version":1,"themeMode":"dark","workDetails":"verbose","textSize":"huge"}""",
        )!!
        assertEquals(ThemeMode.DARK, unknown.themeMode)
        assertEquals(WorkDetailsMode.VERBOSE, unknown.workDetails)
        assertEquals(TextSizePreset.SMALL, unknown.textSize)

        val nulls = SettingsCodec.decode(
            """{"version":1,"themeMode":"light","textSize":null,"workDetails":"standard","collapseTiming":"next-input"}""",
        )!!
        assertEquals(ThemeMode.LIGHT, nulls.themeMode)
        assertEquals(WorkDetailsMode.STANDARD, nulls.workDetails)
        assertEquals(CollapseTiming.ON_NEXT_MESSAGE, nulls.collapseTiming)
        assertEquals(TextSizePreset.SMALL, nulls.textSize)

        val old = SettingsCodec.decode("""{"version":1,"themeMode":"dark","workDetails":"compact"}""")!!
        assertEquals(ThemeMode.DARK, old.themeMode)
        assertEquals(WorkDetailsMode.COMPACT, old.workDetails)
        assertEquals(TextSizePreset.SMALL, old.textSize)

        val wrongType = SettingsCodec.decode("""{"themeMode":"dark","textSize":3}""")!!
        assertEquals(ThemeMode.DARK, wrongType.themeMode)
        assertEquals(TextSizePreset.SMALL, wrongType.textSize)
    }

    @Test
    fun allTextSizePresetsRoundTrip() = runBlocking {
        val file = File(temp.root, "settings.json")
        val store = SettingsStore(file)
        for (preset in TextSizePreset.entries) {
            store.setTextSize(preset)
            assertEquals(
                preset,
                SettingsStore(file).apply { ensureLoaded() }.state.value.textSize,
            )
            assertEquals(preset, SettingsCodec.decode(file.readText())!!.textSize)
        }
    }

    @Test
    fun sendWhileWorkingAndFoldedRepliesDefaultAndPersist() = runBlocking {
        val file = File(temp.root, "settings.json")
        val store = SettingsStore(file)
        val initial = store.ensureLoaded()
        assertEquals(FollowUpMode.QUEUE, initial.sendWhileWorking)
        assertEquals(FoldedReplies.FINAL, initial.foldedReplies)
        assertEquals(FollowUpMode.QUEUE, FollowUpMode.default)
        assertEquals(FoldedReplies.FINAL, FoldedReplies.default)
        assertFalse(file.exists())

        store.setSendWhileWorking(FollowUpMode.STEER)
        assertTrue(file.readText().contains("\"sendWhileWorking\":\"steer\""))
        store.setFoldedReplies(FoldedReplies.ALL)
        val raw = file.readText()
        assertTrue(raw.contains("\"foldedReplies\":\"all\""))

        val reloaded = SettingsStore(file).apply { ensureLoaded() }.state.value
        assertEquals(FollowUpMode.STEER, reloaded.sendWhileWorking)
        assertEquals(FoldedReplies.ALL, reloaded.foldedReplies)

        store.setSendWhileWorking(FollowUpMode.QUEUE)
        store.setFoldedReplies(FoldedReplies.FINAL)
        val back = SettingsStore(file).apply { ensureLoaded() }.state.value
        assertEquals(FollowUpMode.QUEUE, back.sendWhileWorking)
        assertEquals(FoldedReplies.FINAL, back.foldedReplies)
    }

    @Test
    fun unknownNullMissingOrWrongTypeV161SettingsFallBackWithoutLosingOtherSettings() = runBlocking {
        val unknown = SettingsCodec.decode(
            """{"version":1,"themeMode":"dark","workDetails":"verbose","collapseTiming":"next-input","textSize":"large","sendWhileWorking":"steerish","foldedReplies":"everything"}""",
        )!!
        assertEquals(ThemeMode.DARK, unknown.themeMode)
        assertEquals(WorkDetailsMode.VERBOSE, unknown.workDetails)
        assertEquals(CollapseTiming.ON_NEXT_MESSAGE, unknown.collapseTiming)
        assertEquals(TextSizePreset.LARGE, unknown.textSize)
        assertEquals(FollowUpMode.QUEUE, unknown.sendWhileWorking)
        assertEquals(FoldedReplies.FINAL, unknown.foldedReplies)

        val nulls = SettingsCodec.decode(
            """{"version":1,"themeMode":"light","workDetails":"standard","sendWhileWorking":null,"foldedReplies":null}""",
        )!!
        assertEquals(ThemeMode.LIGHT, nulls.themeMode)
        assertEquals(WorkDetailsMode.STANDARD, nulls.workDetails)
        assertEquals(FollowUpMode.QUEUE, nulls.sendWhileWorking)
        assertEquals(FoldedReplies.FINAL, nulls.foldedReplies)

        val old = SettingsCodec.decode("""{"version":1,"themeMode":"dark","workDetails":"compact"}""")!!
        assertEquals(ThemeMode.DARK, old.themeMode)
        assertEquals(WorkDetailsMode.COMPACT, old.workDetails)
        assertEquals(FollowUpMode.QUEUE, old.sendWhileWorking)
        assertEquals(FoldedReplies.FINAL, old.foldedReplies)

        val wrongType = SettingsCodec.decode(
            """{"themeMode":"dark","workDetails":"verbose","sendWhileWorking":true,"foldedReplies":2}""",
        )!!
        assertEquals(ThemeMode.DARK, wrongType.themeMode)
        assertEquals(WorkDetailsMode.VERBOSE, wrongType.workDetails)
        assertEquals(FollowUpMode.QUEUE, wrongType.sendWhileWorking)
        assertEquals(FoldedReplies.FINAL, wrongType.foldedReplies)

        // A saved non-default value survives a corrupt sibling value.
        val file = File(temp.root, "settings.json")
        file.writeText(
            """{"version":1,"themeMode":"dark","sendWhileWorking":"steer","foldedReplies":"bogus"}""",
        )
        val loaded = SettingsStore(file).apply { ensureLoaded() }.state.value
        assertEquals(ThemeMode.DARK, loaded.themeMode)
        assertEquals(FollowUpMode.STEER, loaded.sendWhileWorking)
        assertEquals(FoldedReplies.FINAL, loaded.foldedReplies)
    }

    @Test
    fun followUpModeAndFoldedRepliesWireHelpers() {
        assertEquals(FollowUpMode.QUEUE, FollowUpMode.fromWire("queue"))
        assertEquals(FollowUpMode.STEER, FollowUpMode.fromWire("steer"))
        assertEquals(FollowUpMode.QUEUE, FollowUpMode.fromWire(null))
        assertEquals(FollowUpMode.QUEUE, FollowUpMode.fromWire("unknown"))
        assertEquals(FoldedReplies.ALL, FoldedReplies.fromWire("all"))
        assertEquals(FoldedReplies.FINAL, FoldedReplies.fromWire("final"))
        assertEquals(FoldedReplies.FINAL, FoldedReplies.fromWire(null))
        assertEquals(FoldedReplies.FINAL, FoldedReplies.fromWire("unknown"))
        assertEquals("Queue", FollowUpMode.QUEUE.label)
        assertEquals("Steer", FollowUpMode.STEER.label)
        assertEquals("All replies", FoldedReplies.ALL.label)
        assertEquals("Final answer only", FoldedReplies.FINAL.label)
    }
}
