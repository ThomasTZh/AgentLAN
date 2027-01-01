package dev.agentlan.mobile.data

import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.ProtocolJson
import dev.agentlan.mobile.proto.SessionOpen
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.proto.TeamState
import dev.agentlan.mobile.proto.TranscriptItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.security.MessageDigest

/** Cached chat list for one connection so the last known list stays readable offline. */
@Serializable
data class CachedSessionList(
    val connectionId: String,
    val sessions: List<SessionSummary> = emptyList(),
    val capabilities: Capabilities? = null,
    val savedAt: Long = 0L,
)

/** The chat the user last opened on a connection; used for offline resume hints. */
@Serializable
data class LastOpened(
    val connectionId: String,
    val sessionId: String,
    val savedAt: Long = 0L,
)

/** Last opened transcript snapshot: shown read-only while the host is unreachable. */
@Serializable
data class CachedTranscript(
    val connectionId: String,
    val sessionId: String,
    val session: SessionSummary? = null,
    val items: List<TranscriptItem> = emptyList(),
    val pendingInteractions: List<Interaction> = emptyList(),
    val activeRun: ActiveRun? = null,
    /** Read-only built-in Agent Teams state; null for older caches/hosts. */
    val team: TeamState? = null,
    val savedAt: Long = 0L,
) {
    val title: String get() = session?.title?.takeIf { it.isNotBlank() } ?: "Chat"
}

@Serializable
data class DraftEntry(
    val connectionId: String,
    val sessionId: String,
    val text: String,
    val updatedAt: Long = 0L,
)

@Serializable
data class DraftsFile(
    val version: Int = 1,
    val drafts: List<DraftEntry> = emptyList(),
)

/**
 * Offline store for the last opened chats and per-chat drafts. Everything is
 * private app storage; file names are SHA-256 digests of host-opaque ids so an
 * id can never escape the cache directory. Corrupt entries read as missing and
 * are overwritten by the next save.
 *
 * Transcripts are cache only: while offline the UI shows them read-only and
 * nothing from this store is ever sent automatically.
 */
class OfflineCache(private val root: File) {
    private val mutex = Mutex()

    private val _draftsVersion = MutableStateFlow(0L)

    /** Bumped after every draft write so a composer can react without polling disk. */
    val draftsVersion: StateFlow<Long> = _draftsVersion.asStateFlow()

    suspend fun saveSessionList(
        connectionId: String,
        sessions: List<SessionSummary>,
        capabilities: Capabilities? = null,
        now: Long = System.currentTimeMillis(),
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val payload = CachedSessionList(
                connectionId = connectionId,
                sessions = sessions,
                capabilities = capabilities,
                savedAt = now,
            )
            writeAtomic(sessionListFile(connectionId), ProtocolJson.encodeToString(CachedSessionList.serializer(), payload))
        }
    }

    suspend fun loadSessionList(connectionId: String): CachedSessionList? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = sessionListFile(connectionId)
            if (!file.isFile) return@withLock null
            runCatching { ProtocolJson.decodeFromString(CachedSessionList.serializer(), file.readText()) }.getOrNull()
                ?.takeIf { it.connectionId == connectionId }
        }
    }

    /** Removes one cached transcript (used when the host reports the chat deleted). */
    suspend fun deleteTranscript(connectionId: String, sessionId: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            transcriptFile(connectionId, sessionId).delete()
            val last = lastOpenedFile(connectionId)
            if (last.isFile) {
                val decoded = runCatching { ProtocolJson.decodeFromString(LastOpened.serializer(), last.readText()) }.getOrNull()
                if (decoded != null && decoded.connectionId == connectionId && decoded.sessionId == sessionId) {
                    last.delete()
                }
            }
        }
    }

    suspend fun saveLastOpened(
        connectionId: String,
        sessionId: String,
        now: Long = System.currentTimeMillis(),
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val payload = LastOpened(connectionId = connectionId, sessionId = sessionId, savedAt = now)
            writeAtomic(lastOpenedFile(connectionId), ProtocolJson.encodeToString(LastOpened.serializer(), payload))
        }
    }

    suspend fun loadLastOpened(connectionId: String): String? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = lastOpenedFile(connectionId)
            if (!file.isFile) return@withLock null
            runCatching { ProtocolJson.decodeFromString(LastOpened.serializer(), file.readText()) }.getOrNull()
                ?.takeIf { it.connectionId == connectionId && it.sessionId.isNotBlank() }
                ?.sessionId
        }
    }

    suspend fun saveTranscript(snapshot: CachedTranscript) = withContext(Dispatchers.IO) {
        mutex.withLock {
            writeAtomic(
                transcriptFile(snapshot.connectionId, snapshot.sessionId),
                ProtocolJson.encodeToString(CachedTranscript.serializer(), snapshot),
            )
        }
    }

    suspend fun loadTranscript(connectionId: String, sessionId: String): CachedTranscript? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val file = transcriptFile(connectionId, sessionId)
                if (!file.isFile) return@withLock null
                runCatching { ProtocolJson.decodeFromString(CachedTranscript.serializer(), file.readText()) }
                    .getOrNull()
                    ?.takeIf { it.connectionId == connectionId && it.sessionId == sessionId }
            }
        }

    /** All cached transcripts of one connection, newest first. */
    suspend fun listTranscripts(connectionId: String): List<CachedTranscript> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val dir = connectionDir(connectionId)
            val files = dir.listFiles { file -> file.isFile && file.name.startsWith("transcript-") && file.name.endsWith(".json") }
                ?: return@withLock emptyList()
            files.mapNotNull { file ->
                runCatching { ProtocolJson.decodeFromString(CachedTranscript.serializer(), file.readText()) }.getOrNull()
            }.filter { it.connectionId == connectionId }.sortedByDescending { it.savedAt }
        }
    }

    suspend fun saveDraft(
        connectionId: String,
        sessionId: String,
        text: String,
        now: Long = System.currentTimeMillis(),
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = readDrafts().drafts.filterNot { it.connectionId == connectionId && it.sessionId == sessionId }
            val next = if (text.isBlank()) {
                current
            } else {
                current + DraftEntry(connectionId = connectionId, sessionId = sessionId, text = text, updatedAt = now)
            }
            writeDrafts(DraftsFile(drafts = next))
        }
    }

    suspend fun loadDraft(connectionId: String, sessionId: String): String? = withContext(Dispatchers.IO) {
        mutex.withLock {
            readDrafts().drafts
                .firstOrNull { it.connectionId == connectionId && it.sessionId == sessionId }
                ?.text
                ?.takeIf { it.isNotEmpty() }
        }
    }

    suspend fun clearDraft(connectionId: String, sessionId: String) = saveDraft(connectionId, sessionId, "")

    /** Every non-empty draft for one connection, keyed by session id. */
    suspend fun loadDrafts(connectionId: String): Map<String, String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            readDrafts().drafts
                .filter { it.connectionId == connectionId && it.text.isNotBlank() }
                .associate { it.sessionId to it.text }
        }
    }

    /** Drops every cached transcript, chat list and draft belonging to a removed connection. */
    suspend fun clearConnection(connectionId: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            connectionDir(connectionId).deleteRecursively()
            val current = readDrafts()
            val remaining = current.drafts.filterNot { it.connectionId == connectionId }
            if (remaining.size != current.drafts.size) writeDrafts(DraftsFile(drafts = remaining))
        }
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        mutex.withLock {
            root.deleteRecursively()
            writeDrafts(DraftsFile())
        }
    }

    private fun readDrafts(): DraftsFile {
        val file = draftsFile()
        if (!file.isFile) return DraftsFile()
        return runCatching { ProtocolJson.decodeFromString(DraftsFile.serializer(), file.readText()) }.getOrNull()
            ?: DraftsFile()
    }

    private fun writeDrafts(next: DraftsFile) {
        writeAtomic(draftsFile(), ProtocolJson.encodeToString(DraftsFile.serializer(), next))
        _draftsVersion.value = _draftsVersion.value + 1
    }

    private fun connectionDir(connectionId: String): File = File(root, "conn-${sha256Hex(connectionId).take(32)}")

    private fun sessionListFile(connectionId: String): File = File(connectionDir(connectionId), "sessions.json")

    private fun transcriptFile(connectionId: String, sessionId: String): File =
        File(connectionDir(connectionId), "transcript-${sha256Hex(sessionId)}.json")

    private fun lastOpenedFile(connectionId: String): File = File(connectionDir(connectionId), "last-opened.json")

    private fun draftsFile(): File = File(root, "drafts.json")

    companion object {
        fun forContext(context: android.content.Context): OfflineCache =
            OfflineCache(File(context.applicationContext.filesDir, "offline"))

        fun snapshot(connectionId: String, sessionId: String, open: SessionOpen, now: Long = System.currentTimeMillis()): CachedTranscript =
            CachedTranscript(
                connectionId = connectionId,
                sessionId = sessionId,
                session = open.session,
                items = open.transcript.items,
                pendingInteractions = open.pendingInteractions,
                activeRun = open.activeRun,
                team = open.team,
                savedAt = now,
            )

        fun sha256Hex(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
