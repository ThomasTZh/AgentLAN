package dev.agentlan.mobile.support

import dev.agentlan.mobile.proto.Capabilities

/** Capability sets shaped like the v1 hosts, used to prove gating is capability-driven. */
object TestCapabilities {
    /** A host advertising every capability (DSH-like in v1). */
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

    /** A host without pin/archive/edit/retry and with delivery ticks (Pi-like in v1). */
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

    val none = Capabilities()
}
