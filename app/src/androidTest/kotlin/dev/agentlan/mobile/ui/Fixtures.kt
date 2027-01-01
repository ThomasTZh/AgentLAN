package dev.agentlan.mobile.ui

import dev.agentlan.mobile.proto.BrowseResult
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.proto.Workspace
import dev.agentlan.mobile.proto.WorkspaceEntry

/** Fixtures for Compose UI tests: capability sets and sample protocol objects. */
object UiFixtures {
    val full = Capabilities(
        rename = true,
        delete = true,
        pin = true,
        archive = true,
        search = true,
        create = true,
        browse = true,
        modelPicker = true,
        thinkingPicker = true,
        images = true,
        files = true,
        editMessage = true,
        retryMessage = true,
        stop = true,
        interactions = true,
        alerts = true,
        deliveryTicks = false,
        liveFollow = true,
        agentUpdates = true,
        fileDownload = true,
        questionCustomAnswers = true,
        autocomplete = true,
        hostCommands = true,
        agentTeams = true,
        queue = true,
        steer = true,
    )

    /** Pi-like host: no pin/archive, delivery ticks on. */
    val piLike = full.copy(
        pin = false,
        archive = false,
        editMessage = false,
        retryMessage = false,
        deliveryTicks = true,
        agentUpdates = false,
        questionCustomAnswers = false,
        agentTeams = false,
    )

    fun session(
        id: String,
        title: String,
        updatedAt: Long = 10L,
        pinned: Boolean = false,
        archived: Boolean = false,
        running: Boolean = false,
        pending: Int = 0,
        workspace: String? = "site",
        preview: String? = "Last message",
    ): SessionSummary = SessionSummary(
        id = id,
        title = title,
        workspaceId = workspace?.let { "/home/me/$it" },
        workspaceName = workspace,
        createdAt = 1L,
        updatedAt = updatedAt,
        pinned = pinned,
        archived = archived,
        running = running,
        pendingInteractions = pending,
        preview = preview,
    )

    fun workspace(id: String, name: String, exists: Boolean = true): Workspace =
        Workspace(id = id, name = name, path = id, known = true, exists = exists)

    fun entry(name: String, path: String, isDirectory: Boolean = true): WorkspaceEntry =
        WorkspaceEntry(name = name, path = path, isDirectory = isDirectory)

    fun browse(
        path: String,
        parent: String? = null,
        entries: List<WorkspaceEntry> = emptyList(),
        truncated: Boolean = false,
    ): BrowseResult = BrowseResult(path = path, parent = parent, entries = entries, truncated = truncated)
}
