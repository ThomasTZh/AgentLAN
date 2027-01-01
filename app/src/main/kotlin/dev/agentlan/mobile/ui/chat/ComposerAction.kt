package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.data.FollowUpMode

/** Which primary composer button is shown: Send or Stop. */
enum class ComposerButtonKind { SEND, STOP }

/**
 * Resolved primary composer button (v1.6.1 matrix): [followUpMode] is set only
 * for a Send while a run is active; [busy] shows the Send/Stop spinner
 * (`composer.sending` or `state.stopping`).
 */
data class ComposerButtonState(
    val kind: ComposerButtonKind,
    val followUpMode: FollowUpMode? = null,
    val enabled: Boolean,
    val busy: Boolean = false,
)

/** One long-press composer action: Queue, Steer or Stop. */
enum class ComposerMenuAction { QUEUE, STEER, STOP }

data class ComposerMenuItem(
    val action: ComposerMenuAction,
    val label: String,
    val enabled: Boolean,
    /** Accessibility/supporting description for the row. */
    val description: String,
)

/**
 * Pure primary-button resolution for the composer (spec v1.6.1 section 1.3).
 *
 * While idle the primary is Send and follows the existing `canSend` rules.
 * While a run is active:
 * - an empty draft is Stop when the host supports stop (a disabled Send with
 *   no Stop action when it does not);
 * - a non-empty draft is Send with the effective follow-up mode on hosts
 *   advertising queue and/or steer, enabled only when the draft is ready;
 * - legacy hosts without queue/steer keep Stop replacing Send while running;
 * - `composer.sending` shows a disabled Send spinner, not Stop.
 */
fun composerButton(state: ChatUiState): ComposerButtonState {
    val busy = state.composer.sending || state.stopping
    if (!state.running) {
        return ComposerButtonState(
            kind = ComposerButtonKind.SEND,
            followUpMode = null,
            enabled = state.canSend,
            busy = busy,
        )
    }
    val effective = state.effectiveFollowUpMode
    if (state.composer.sending && effective != null) {
        return ComposerButtonState(
            kind = ComposerButtonKind.SEND,
            followUpMode = effective,
            enabled = false,
            busy = true,
        )
    }
    if (!state.hasDraft) {
        return if (state.capabilities.stop) {
            ComposerButtonState(
                kind = ComposerButtonKind.STOP,
                followUpMode = null,
                enabled = state.canStop,
                busy = state.stopping,
            )
        } else {
            ComposerButtonState(
                kind = ComposerButtonKind.SEND,
                followUpMode = effective,
                enabled = false,
                busy = state.stopping,
            )
        }
    }
    if (effective == null) {
        // Legacy host (no queue/steer): Stop keeps replacing Send while running.
        return if (state.capabilities.stop) {
            ComposerButtonState(
                kind = ComposerButtonKind.STOP,
                followUpMode = null,
                enabled = state.canStop,
                busy = state.stopping,
            )
        } else {
            ComposerButtonState(
                kind = ComposerButtonKind.SEND,
                followUpMode = null,
                enabled = false,
                busy = state.stopping,
            )
        }
    }
    return ComposerButtonState(
        kind = ComposerButtonKind.SEND,
        followUpMode = effective,
        enabled = state.followUpDraftReady,
        busy = busy,
    )
}

/**
 * Long-press menu rows while a run is active, in exact Queue, Steer, Stop
 * order. Rows for capabilities the host does not advertise are absent; on a
 * legacy host without queue/steer the menu is empty (long-press does nothing).
 * Queue/Steer are disabled when the draft is not ready; Stop is disabled only
 * while stopping.
 */
fun composerMenu(state: ChatUiState): List<ComposerMenuItem> {
    if (!state.running) return emptyList()
    if (!state.capabilities.queue && !state.capabilities.steer) return emptyList()
    return buildList {
        if (state.capabilities.queue) {
            add(
                ComposerMenuItem(
                    action = ComposerMenuAction.QUEUE,
                    label = "Queue",
                    enabled = state.followUpDraftReady,
                    description = "Queue. Send after the current reply.",
                ),
            )
        }
        if (state.capabilities.steer) {
            add(
                ComposerMenuItem(
                    action = ComposerMenuAction.STEER,
                    label = "Steer",
                    enabled = state.followUpDraftReady,
                    description = "Steer. Redirect the running reply now.",
                ),
            )
        }
        if (state.capabilities.stop) {
            add(
                ComposerMenuItem(
                    action = ComposerMenuAction.STOP,
                    label = "Stop",
                    enabled = state.canStop,
                    description = "Stop. Stop the running reply.",
                ),
            )
        }
    }
}
