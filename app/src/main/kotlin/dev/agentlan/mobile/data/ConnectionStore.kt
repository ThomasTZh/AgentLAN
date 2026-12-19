package dev.agentlan.mobile.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Flat, private JSON store for saved LAN connections. Writes are atomic
 * (temp file + rename), a corrupt file is quarantined and replaced with an
 * empty state instead of crashing, and every loaded entry is re-checked
 * against the LAN policy so a tampered file can never point at a public host.
 *
 * No PIN or cookie is ever written here; see [PinVault].
 */
class ConnectionStore(private val file: File) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(ConnectionsFile())
    val state: StateFlow<ConnectionsFile> = _state.asStateFlow()

    @Volatile
    private var loaded = false

    suspend fun ensureLoaded(): ConnectionsFile = mutex.withLock {
        ensureLoadedLocked()
        _state.value
    }

    suspend fun update(transform: (ConnectionsFile) -> ConnectionsFile): ConnectionsFile = mutex.withLock {
        ensureLoadedLocked()
        val next = sanitize(transform(_state.value))
        write(next)
        _state.value = next
        next
    }

    /**
     * Inserts or replaces a connection by id. When [makeActive] is true the
     * connection becomes active and its [SavedConnection.lastUsedAt] is
     * refreshed, so "last used" and "active" always agree.
     */
    suspend fun upsert(
        connection: SavedConnection,
        makeActive: Boolean = true,
        now: Long = System.currentTimeMillis(),
    ): ConnectionsFile = update { current ->
        val stamp = if (connection.lastUsedAt == 0L) now else connection.lastUsedAt
        val next = if (makeActive) connection.copy(lastUsedAt = stamp) else connection
        val existing = current.connections.indexOfFirst { it.id == connection.id }
        val connections = if (existing >= 0) {
            current.connections.toMutableList().also { it[existing] = next }
        } else {
            current.connections + next
        }
        current.copy(
            connections = connections,
            activeId = if (makeActive) connection.id else current.activeId,
        )
    }

    suspend fun select(id: String, now: Long = System.currentTimeMillis()): ConnectionsFile = update { current ->
        if (current.connections.none { it.id == id }) return@update current
        current.copy(
            connections = current.connections.map { if (it.id == id) it.copy(lastUsedAt = now) else it },
            activeId = id,
        )
    }

    suspend fun updateById(
        id: String,
        transform: (SavedConnection) -> SavedConnection,
    ): ConnectionsFile = update { current ->
        current.copy(
            connections = current.connections.map { if (it.id == id) transform(it) else it },
        )
    }

    suspend fun setHarness(id: String, harness: String, hostName: String): ConnectionsFile =
        updateById(id) { it.copy(harness = harness, hostName = hostName) }

    suspend fun markPinSaved(id: String, saved: Boolean): ConnectionsFile =
        updateById(id) { it.copy(pinSaved = saved) }

    suspend fun setAlertsEnabled(id: String, enabled: Boolean): ConnectionsFile =
        updateById(id) { it.copy(alertsEnabled = enabled) }

    suspend fun remove(id: String): ConnectionsFile = update { current ->
        val remaining = current.connections.filterNot { it.id == id }
        val active = if (current.activeId == id) remaining.maxByOrNull { it.lastUsedAt }?.id else current.activeId
        current.copy(connections = remaining, activeId = active)
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        _state.value = sanitize(readFile())
        loaded = true
    }

    private fun readFile(): ConnectionsFile {
        if (!file.isFile) return ConnectionsFile()
        return try {
            ConnectionCodec.decode(file.readText()) ?: quarantineAndReset()
        } catch (_: Exception) {
            quarantineAndReset()
        }
    }

    private fun quarantineAndReset(): ConnectionsFile {
        runCatching {
            file.renameTo(File(file.parentFile, "${file.name}.corrupt-${System.currentTimeMillis()}"))
        }
        return ConnectionsFile()
    }

    private fun sanitize(source: ConnectionsFile): ConnectionsFile {
        val valid = source.connections
            .filter { it.hasValidEndpoint() }
            .distinctBy { it.id }
            .map { connection ->
                connection.copy(
                    name = connection.name.trim().ifEmpty { connection.host },
                    host = connection.host.trim().lowercase(),
                    harness = connection.harness?.trim()?.takeIf { it.isNotEmpty() },
                    hostName = connection.hostName?.trim()?.takeIf { it.isNotEmpty() },
                )
            }
        val activeId = source.activeId?.takeIf { id -> valid.any { it.id == id } }
            ?: valid.maxByOrNull { it.lastUsedAt }?.id
        return ConnectionsFile(version = 1, activeId = activeId, connections = valid)
    }

    private fun write(next: ConnectionsFile) {
        writeAtomic(file, ConnectionCodec.encode(next))
    }
}

/** Atomic write helper shared by the small private stores. */
internal fun writeAtomic(file: File, text: String) {
    val parent = file.parentFile
    if (parent != null && !parent.exists()) parent.mkdirs()
    val temp = File(parent, "${file.name}.tmp")
    try {
        FileOutputStream(temp).use { output ->
            output.write(text.toByteArray(Charsets.UTF_8))
            output.flush()
            runCatching { output.fd.sync() }
        }
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) throw IOException("Could not replace ${file.name}")
        }
    } finally {
        if (temp.exists()) temp.delete()
    }
}
