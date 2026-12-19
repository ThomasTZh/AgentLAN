package dev.agentlan.mobile.ui.workspaces

import dev.agentlan.mobile.net.HostResult
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.HostCommands
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.proto.Workspace
import dev.agentlan.mobile.proto.WorkspaceEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Picker state: known workspaces from `workspace.list` plus a folder browser. */
data class WorkspacePickerState(
    val capabilities: Capabilities = Capabilities(),
    val known: List<Workspace> = emptyList(),
    val knownLoading: Boolean = false,
    val knownLoaded: Boolean = false,
    val knownError: String? = null,
    val browseLoading: Boolean = false,
    val browseLoaded: Boolean = false,
    val browsePath: String? = null,
    val browseParent: String? = null,
    val browseEntries: List<WorkspaceEntry> = emptyList(),
    val browseTruncated: Boolean = false,
    val browseError: String? = null,
    val creating: Boolean = false,
    val createError: String? = null,
) {
    val canBrowse: Boolean get() = capabilities.browse
    val canCreate: Boolean get() = capabilities.create
}

/**
 * Workspace selection for a new chat: known workspaces (`workspace.list`) and
 * computer folder browsing (`workspace.browse`) stay inside the host's allowed
 * roots because the host validates every path. Browsing is gated by
 * [Capabilities.browse] and session creation by [Capabilities.create].
 *
 * The new-chat flow always goes through this picker: there is no implicit
 * default workspace in v1.
 */
class WorkspacePickerController(
    private val commands: HostCommands,
) {
    private val _state = MutableStateFlow(WorkspacePickerState())
    val state: StateFlow<WorkspacePickerState> = _state.asStateFlow()

    private var browseGeneration = 0

    fun setCapabilities(capabilities: Capabilities) {
        _state.update { it.copy(capabilities = capabilities) }
    }

    /** Clears previous results when the picker is closed. */
    fun reset() {
        browseGeneration += 1
        val capabilities = _state.value.capabilities
        _state.value = WorkspacePickerState(capabilities = capabilities)
    }

    /** Loads the known workspaces and, when supported, the starting folder listing. */
    suspend fun load() {
        loadKnown()
        if (_state.value.capabilities.browse) {
            openBrowse(null)
        }
    }

    suspend fun loadKnown() {
        _state.update { it.copy(knownLoading = true, knownError = null) }
        when (val result = commands.workspaceList()) {
            is HostResult.Ok -> _state.update {
                it.copy(
                    known = result.value,
                    knownLoading = false,
                    knownLoaded = true,
                    knownError = null,
                )
            }

            is HostResult.Err -> _state.update {
                it.copy(knownLoading = false, knownLoaded = true, knownError = result.message)
            }
        }
    }

    /** Lists folders at [path]; null asks the host to start at its home or first allowed root. */
    suspend fun openBrowse(path: String?) {
        if (!_state.value.capabilities.browse) {
            _state.update { it.copy(browseError = "Not supported yet: browsing folders.") }
            return
        }
        val generation = ++browseGeneration
        _state.update { it.copy(browseLoading = true, browseError = null) }
        when (val result = commands.workspaceBrowse(path)) {
            is HostResult.Ok -> if (generation == browseGeneration) {
                _state.update {
                    it.copy(
                        browseLoading = false,
                        browseLoaded = true,
                        browsePath = result.value.path,
                        browseParent = result.value.parent,
                        browseEntries = result.value.entries,
                        browseTruncated = result.value.truncated,
                        browseError = null,
                    )
                }
            }

            is HostResult.Err -> if (generation == browseGeneration) {
                _state.update {
                    it.copy(
                        browseLoading = false,
                        browseLoaded = true,
                        browsePath = path,
                        browseParent = null,
                        browseEntries = emptyList(),
                        browseTruncated = false,
                        browseError = result.message,
                    )
                }
            }
        }
    }

    suspend fun enter(entry: WorkspaceEntry) {
        if (!entry.isDirectory) return
        openBrowse(entry.path)
    }

    suspend fun up() {
        val parent = _state.value.browseParent ?: return
        openBrowse(parent)
    }

    /**
     * Creates a chat in [workspaceId]. Returns the created summary or null;
     * failures are kept in [WorkspacePickerState.createError] for the picker.
     */
    suspend fun create(workspaceId: String): SessionSummary? {
        if (!_state.value.capabilities.create) {
            _state.update { it.copy(createError = "Not supported yet: creating chats.") }
            return null
        }
        _state.update { it.copy(creating = true, createError = null) }
        return when (val result = commands.sessionsCreate(workspaceId)) {
            is HostResult.Ok -> {
                _state.update { it.copy(creating = false, createError = null) }
                result.value
            }

            is HostResult.Err -> {
                _state.update { it.copy(creating = false, createError = result.message) }
                null
            }
        }
    }

    fun clearCreateError() {
        _state.update { it.copy(createError = null) }
    }
}
