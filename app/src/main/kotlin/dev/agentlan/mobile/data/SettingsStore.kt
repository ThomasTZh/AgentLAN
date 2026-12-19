package dev.agentlan.mobile.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File

/** Theme choice from the product brief: follow the system, or force light/dark. */
@Serializable
enum class ThemeMode {
    @SerialName("system")
    SYSTEM,

    @SerialName("light")
    LIGHT,

    @SerialName("dark")
    DARK,
}

@Serializable
data class SettingsFile(
    val version: Int = 1,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
)

object SettingsCodec {
    fun encode(file: SettingsFile): String =
        dev.agentlan.mobile.proto.ProtocolJson.encodeToString(SettingsFile.serializer(), file)

    fun decode(raw: String): SettingsFile? =
        runCatching { dev.agentlan.mobile.proto.ProtocolJson.decodeFromString(SettingsFile.serializer(), raw) }.getOrNull()
}

/**
 * Small private JSON settings store (theme now; later notification/alert
 * preferences). File-backed so it runs unchanged in JVM unit tests.
 */
class SettingsStore(private val file: File) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(SettingsFile())
    val state: StateFlow<SettingsFile> = _state.asStateFlow()

    @Volatile
    private var loaded = false

    suspend fun ensureLoaded(): SettingsFile = mutex.withLock {
        ensureLoadedLocked()
        _state.value
    }

    suspend fun update(transform: (SettingsFile) -> SettingsFile): SettingsFile = mutex.withLock {
        ensureLoadedLocked()
        val next = transform(_state.value).copy(version = 1)
        write(next)
        _state.value = next
        next
    }

    suspend fun setThemeMode(mode: ThemeMode): SettingsFile = update { it.copy(themeMode = mode) }

    private fun ensureLoadedLocked() {
        if (loaded) return
        _state.value = readFile()
        loaded = true
    }

    private fun readFile(): SettingsFile {
        if (!file.isFile) return SettingsFile()
        return try {
            SettingsCodec.decode(file.readText()) ?: SettingsFile()
        } catch (_: Exception) {
            SettingsFile()
        }
    }

    private fun write(next: SettingsFile) {
        writeAtomic(file, SettingsCodec.encode(next))
    }
}

/** Android factory: settings live beside the connection file in app-private storage. */
object SettingsStores {
    fun forContext(context: Context): SettingsStore =
        SettingsStore(File(context.applicationContext.filesDir, "settings.json"))
}
