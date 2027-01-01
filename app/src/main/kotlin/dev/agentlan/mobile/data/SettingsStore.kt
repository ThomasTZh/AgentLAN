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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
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
    /** True once the first-run nearby-devices rationale has been shown. */
    val nearbyPermissionPromptSeen: Boolean = false,
    /** True once the system nearby-devices permission dialog has been launched. */
    val nearbyPermissionRequested: Boolean = false,
    /** True once the first-run Android 17+ local-network rationale has been shown. */
    val localNetworkPermissionPromptSeen: Boolean = false,
    /** True once the system Android 17+ local-network permission dialog has been launched. */
    val localNetworkPermissionRequested: Boolean = false,
    /** How much detail the Work details group and member rows show (default Detailed). */
    val workDetails: WorkDetailsMode = WorkDetailsMode.DETAILED,
    /** When a completed turn's Work details group auto-collapses (default On completion). */
    val collapseTiming: CollapseTiming = CollapseTiming.ON_COMPLETION,
    /** Default delivery for the normal Send while a run is active (v1.6.1, default Queue). */
    val sendWhileWorking: FollowUpMode = FollowUpMode.QUEUE,
    /** Which assistant replies stay visible when Work details fold (v1.6.1, default Final answer only). */
    val foldedReplies: FoldedReplies = FoldedReplies.FINAL,
    /** Whole-app text-size preset (default Small, the current/default size). */
    val textSize: TextSizePreset = TextSizePreset.SMALL,
)

object SettingsCodec {
    fun encode(file: SettingsFile): String =
        dev.agentlan.mobile.proto.ProtocolJson.encodeToString(SettingsFile.serializer(), file)

    /**
     * Tolerant decode: known fields are read individually so a missing, null or
     * unknown value falls back to that field's default without discarding the
     * other saved preferences (for example the theme). Returns null only when
     * the raw text is not a JSON object.
     */
    fun decode(raw: String): SettingsFile? = runCatching {
        val obj = dev.agentlan.mobile.proto.ProtocolJson.parseToJsonElement(raw) as? JsonObject
            ?: return@runCatching null
        val defaults = SettingsFile()
        fun boolField(name: String): Boolean =
            (obj[name] as? JsonPrimitive)?.booleanOrNull ?: false
        fun stringField(name: String): String? {
            val primitive = obj[name] as? JsonPrimitive ?: return null
            return if (primitive.isString) primitive.content else null
        }
        SettingsFile(
            version = (obj["version"] as? JsonPrimitive)?.intOrNull ?: defaults.version,
            themeMode = when (stringField("themeMode")) {
                "light" -> ThemeMode.LIGHT
                "dark" -> ThemeMode.DARK
                else -> defaults.themeMode
            },
            nearbyPermissionPromptSeen = boolField("nearbyPermissionPromptSeen"),
            nearbyPermissionRequested = boolField("nearbyPermissionRequested"),
            localNetworkPermissionPromptSeen = boolField("localNetworkPermissionPromptSeen"),
            localNetworkPermissionRequested = boolField("localNetworkPermissionRequested"),
            workDetails = WorkDetailsMode.fromWire(stringField("workDetails")),
            collapseTiming = CollapseTiming.fromWire(stringField("collapseTiming")),
            sendWhileWorking = FollowUpMode.fromWire(stringField("sendWhileWorking")),
            foldedReplies = FoldedReplies.fromWire(stringField("foldedReplies")),
            textSize = TextSizePreset.fromWire(stringField("textSize")),
        )
    }.getOrNull()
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

    suspend fun setNearbyPermissionPromptSeen(seen: Boolean): SettingsFile =
        update { it.copy(nearbyPermissionPromptSeen = seen) }

    suspend fun setNearbyPermissionRequested(requested: Boolean): SettingsFile =
        update { it.copy(nearbyPermissionRequested = requested) }

    suspend fun setLocalNetworkPermissionPromptSeen(seen: Boolean): SettingsFile =
        update { it.copy(localNetworkPermissionPromptSeen = seen) }

    suspend fun setLocalNetworkPermissionRequested(requested: Boolean): SettingsFile =
        update { it.copy(localNetworkPermissionRequested = requested) }

    suspend fun setWorkDetails(mode: WorkDetailsMode): SettingsFile =
        update { it.copy(workDetails = mode) }

    suspend fun setCollapseTiming(timing: CollapseTiming): SettingsFile =
        update { it.copy(collapseTiming = timing) }

    suspend fun setSendWhileWorking(mode: FollowUpMode): SettingsFile =
        update { it.copy(sendWhileWorking = mode) }

    suspend fun setFoldedReplies(mode: FoldedReplies): SettingsFile =
        update { it.copy(foldedReplies = mode) }

    suspend fun setTextSize(preset: TextSizePreset): SettingsFile =
        update { it.copy(textSize = preset) }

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
