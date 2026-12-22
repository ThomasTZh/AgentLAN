package dev.agentlan.mobile.ui.chat

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.InteractionAnswer
import dev.agentlan.mobile.proto.InteractionOption
import dev.agentlan.mobile.proto.InteractionQuestion
import dev.agentlan.mobile.proto.QuestionAnswer
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors
import kotlinx.coroutines.delay

/**
 * Colours for the approval answer fields. Offline or submitting fields are
 * disabled, so the label, placeholder, supporting text and border use the
 * explicit disabled tokens instead of Material's 38% alpha blend.
 */
@Composable
private fun approvalFieldColors(): TextFieldColors {
    val extra = LocalAgentLanExtraColors.current
    return OutlinedTextFieldDefaults.colors(
        disabledTextColor = extra.disabledText,
        disabledContainerColor = Color.Transparent,
        disabledBorderColor = extra.disabledOutline,
        disabledLabelColor = extra.disabledText,
        disabledPlaceholderColor = extra.disabledText,
        disabledLeadingIconColor = extra.disabledText,
        disabledTrailingIconColor = extra.disabledText,
        disabledSupportingTextColor = extra.disabledText,
    )
}

/**
 * Builds the answer for a top-level choice/confirm interaction using the
 * DSH-web semantics:
 * - single-select: a non-blank trimmed custom answer (when allowCustom) wins
 *   and drops any selected option; otherwise the selected option id is sent;
 * - multi-select (when multiSelect): selected ids plus an optional trimmed
 *   custom answer; custom alone sends `selected: []` + custom;
 * - Skip (only when allowEmpty) sends `{ "selected": [] }` with no custom;
 * - an empty/whitespace-only answer without skip returns null (submit is
 *   disabled in the UI);
 * - `customEnabled`/`multiSelectEnabled` are the client capability gates
 *   (questionCustomAnswers); when false the rich fields are ignored.
 */
fun buildChoiceAnswer(
    interaction: Interaction,
    selectedOptionIds: List<String>,
    custom: String,
    skipped: Boolean = false,
    customEnabled: Boolean = true,
    multiSelectEnabled: Boolean = true,
): InteractionAnswer? {
    if (interaction.kind == "confirm") {
        val optionId = selectedOptionIds.firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
        return InteractionAnswer(optionId = optionId)
    }
    if (interaction.kind != "choice") return null
    val allowCustom = customEnabled && interaction.allowCustom == true
    val multiSelect = multiSelectEnabled && interaction.multiSelect == true
    val allowEmpty = interaction.allowEmpty == true
    val trimmedCustom = if (allowCustom) custom.trim() else ""
    if (skipped) {
        return if (allowEmpty) InteractionAnswer(selected = emptyList()) else null
    }
    if (multiSelect) {
        val selected = selectedOptionIds.filter { it.isNotBlank() }.distinct()
        if (selected.isEmpty() && trimmedCustom.isEmpty()) return null
        return InteractionAnswer(
            selected = selected,
            custom = trimmedCustom.takeIf { it.isNotEmpty() },
        )
    }
    // Single-select: custom is exclusive with the option choice (DSH web).
    if (trimmedCustom.isNotEmpty()) return InteractionAnswer(custom = trimmedCustom)
    val optionId = selectedOptionIds.firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
    return InteractionAnswer(optionId = optionId)
}

/**
 * Builds the `answers` payload of a question-batch interaction.
 *
 * Choice questions follow the same DSH-web rules as [buildChoiceAnswer]:
 * single-select custom replaces the option; multi-select sends `selected` plus
 * optional `custom`; `selected: []` is the explicit Skip answer when
 * `allowEmpty` is true; `skippedQuestions` records questions the user pressed
 * Skip for. Confirm questions keep option-only answers. Text/editor answers
 * keep `text` (empty allowed only with `allowEmpty`). Required questions need
 * an answer (or explicit Skip where allowed); optional unanswered questions
 * are omitted. `customAnswersAllowed`/`multiSelectAllowed` are capability
 * gates; when false the rich fields are ignored.
 */
fun buildQuestionAnswers(
    questions: List<InteractionQuestion>,
    selections: Map<String, String>,
    texts: Map<String, String>,
    customAnswers: Map<String, String> = emptyMap(),
    multiSelections: Map<String, List<String>> = emptyMap(),
    skippedQuestions: Set<String> = emptySet(),
    customAnswersAllowed: Boolean = true,
    multiSelectAllowed: Boolean = true,
): List<QuestionAnswer>? {
    val answers = mutableListOf<QuestionAnswer>()
    for (question in questions) {
        val required = question.required
        when {
            question.kind == "confirm" -> {
                val optionId = selections[question.id]
                if (optionId.isNullOrBlank()) {
                    if (required) return null
                } else {
                    answers.add(QuestionAnswer(questionId = question.id, optionId = optionId))
                }
            }

            question.kind == "choice" -> {
                val allowCustom = customAnswersAllowed && question.allowCustom == true
                val multiSelect = multiSelectAllowed && question.multiSelect == true
                val allowEmpty = question.allowEmpty == true
                val custom = if (allowCustom) customAnswers[question.id]?.trim().orEmpty() else ""
                val skipped = allowEmpty && question.id in skippedQuestions
                if (skipped) {
                    answers.add(QuestionAnswer(questionId = question.id, selected = emptyList()))
                    continue
                }
                if (multiSelect) {
                    val selected = (
                        multiSelections[question.id]
                            ?: selections[question.id]?.takeIf { it.isNotBlank() }?.let { listOf(it) }
                            ?: emptyList()
                        ).filter { it.isNotBlank() }.distinct()
                    if (selected.isNotEmpty() || custom.isNotEmpty()) {
                        answers.add(
                            QuestionAnswer(
                                questionId = question.id,
                                custom = custom.takeIf { it.isNotEmpty() },
                                selected = selected,
                            ),
                        )
                    } else if (required) {
                        return null
                    }
                } else {
                    if (custom.isNotEmpty()) {
                        // Single-select custom is exclusive and drops the option.
                        answers.add(QuestionAnswer(questionId = question.id, custom = custom))
                    } else {
                        val optionId = selections[question.id]
                        if (!optionId.isNullOrBlank()) {
                            answers.add(QuestionAnswer(questionId = question.id, optionId = optionId))
                        } else if (required) {
                            return null
                        }
                    }
                }
            }

            else -> {
                val value = texts[question.id].orEmpty()
                val allowEmpty = question.allowEmpty == true
                if (value.isBlank()) {
                    if (required) {
                        if (!allowEmpty) return null
                        answers.add(QuestionAnswer(questionId = question.id, text = value))
                    }
                    // Optional blank text/editor answers are omitted.
                } else {
                    answers.add(QuestionAnswer(questionId = question.id, text = value))
                }
            }
        }
    }
    return answers
}

/**
 * Content of the approval/question bottom sheet. All fields are driven by the
 * normalized [Interaction]: confirm/choice options (host labels, yes/no
 * fallback), free text, editor content with defaults, and question batches.
 * The sheet is thumb-height (wraps its content), queues pending requests FIFO
 * (the container shows the first; "N more waiting" is shown here) and cannot
 * be dismissed without deciding.
 */
@Composable
fun ApprovalSheetContent(
    interaction: Interaction,
    pendingCount: Int,
    submitting: Boolean,
    error: String?,
    online: Boolean,
    onAnswer: (InteractionAnswer) -> Unit,
    onDismissError: () -> Unit = {},
    /**
     * Host capability `questionCustomAnswers`: when false, rich choice fields
     * (allowCustom row, multiSelect checkboxes) are hidden and the sheet falls
     * back to the legacy single-option behavior. Production passes the active
     * host's capability; the default true keeps standalone sheet rendering
     * usable in tests.
     */
    questionCustomAnswers: Boolean = true,
    /**
     * Copy handler for Markdown detail code blocks. Defaults keep existing
     * callers and tests compiling; ChatScreen wires it to the clipboard.
     */
    onCopyCode: (String) -> Unit = {},
    /**
     * Link interceptor for Markdown detail links; null opens links normally.
     * Only used when [Interaction.detailFormat] is `"markdown"`.
     */
    onLinkClick: ((String) -> Boolean)? = null,
) {
    val enabled = online && !submitting
    val title = interaction.title?.takeIf { it.isNotBlank() } ?: defaultInteractionTitle(interaction.kind)

    var nowMs by remember(interaction.id) { mutableStateOf(System.currentTimeMillis()) }
    val expiresAt = interaction.expiresAt
    LaunchedEffect(interaction.id, expiresAt) {
        if (expiresAt == null) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            if (nowMs >= expiresAt) break
            delay(500)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 24.dp)
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .testTag("approval-sheet"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (pendingCount > 1) {
                Text(
                    "${pendingCount - 1} more waiting",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        interaction.prompt?.takeIf { it.isNotBlank() }?.let { prompt ->
            Text(
                prompt,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        interaction.detail?.takeIf { it.isNotBlank() }?.let { detail ->
            if (interaction.detailFormat == "markdown") {
                // Additive v1.5.2: a host that marks the detail as Markdown (the
                // DSH plan review plan) gets the full Markdown view; absent or
                // unknown formats keep the plain small text below.
                MarkdownView(
                    text = detail,
                    onCopyCode = onCopyCode,
                    onLinkClick = onLinkClick,
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .testTag("approval-detail-markdown"),
                )
            } else {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        if (expiresAt != null) {
            val remaining = expiresAt - nowMs
            Text(
                if (remaining > 0) "Expires in ${formatRemaining(remaining)}" else "Timed out",
                style = MaterialTheme.typography.labelSmall,
                color = if (remaining > 0) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.error
                },
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (submitting) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 8.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Sending…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (error != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .testTag("approval-error"),
            ) {
                Text(
                    error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onDismissError,
                    colors = ButtonDefaults.textButtonColors(
                        disabledContentColor = LocalAgentLanExtraColors.current.disabledText,
                    ),
                ) { Text("Dismiss") }
            }
        }
        if (!online) {
            Text(
                "Reconnect to answer this request.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Spacer(Modifier.height(12.dp))

        when (interaction.kind) {
            "confirm", "choice" -> ChoiceButtons(
                interaction = interaction,
                enabled = enabled,
                questionCustomAnswers = questionCustomAnswers,
                onAnswer = onAnswer,
            )

            "text" -> FreeTextAnswer(
                interaction = interaction,
                enabled = enabled,
                onAnswer = onAnswer,
            )

            "editor" -> EditorAnswer(
                interaction = interaction,
                enabled = enabled,
                onAnswer = onAnswer,
            )

            "questions" -> QuestionsAnswer(
                interaction = interaction,
                enabled = enabled,
                questionCustomAnswers = questionCustomAnswers,
                onAnswer = onAnswer,
            )

            else -> Text(
                "This request cannot be shown in this app.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun ChoiceButtons(
    interaction: Interaction,
    enabled: Boolean,
    questionCustomAnswers: Boolean,
    onAnswer: (InteractionAnswer) -> Unit,
) {
    val extra = LocalAgentLanExtraColors.current
    val options = interactionOptions(interaction)
    if (options.isEmpty()) {
        Text(
            "This request has no options.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        return
    }
    val allowCustom = questionCustomAnswers && interaction.kind == "choice" && interaction.allowCustom == true
    val multiSelect = questionCustomAnswers && interaction.kind == "choice" && interaction.multiSelect == true
    val allowEmpty = interaction.kind == "choice" && interaction.allowEmpty == true
    if (allowCustom || multiSelect || allowEmpty) {
        RichChoiceAnswer(
            interaction = interaction,
            options = options,
            enabled = enabled,
            allowCustom = allowCustom,
            multiSelect = multiSelect,
            allowEmpty = allowEmpty,
            questionCustomAnswers = questionCustomAnswers,
            onAnswer = onAnswer,
        )
        return
    }
    // Legacy plain choice/confirm: an option tap answers immediately.
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { index, option ->
            val primary = interaction.kind == "confirm" && index == 0
            val choose = { if (enabled) onAnswer(InteractionAnswer(optionId = option.id)) }
            if (primary) {
                Button(
                    onClick = choose,
                    enabled = enabled,
                    colors = ButtonDefaults.buttonColors(
                        disabledContainerColor = extra.disabledContainer,
                        disabledContentColor = extra.disabledText,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("approval-option-${option.id}"),
                ) { Text(option.label.ifBlank { option.id }) }
            } else {
                OutlinedButton(
                    onClick = choose,
                    enabled = enabled,
                    colors = ButtonDefaults.outlinedButtonColors(disabledContentColor = extra.disabledText),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("approval-option-${option.id}"),
                ) { Text(option.label.ifBlank { option.id }) }
            }
            option.description?.takeIf { it.isNotBlank() }?.let { description ->
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
    }
}

/**
 * DSH-web-style option question form used when the host advertises a rich
 * choice: optional multi-select checkboxes, an optional "Type your answer"
 * custom row (exclusive with the option in single-select, additive in
 * multi-select), an optional Skip (`selected: []`) and an explicit Submit.
 */
@Composable
private fun RichChoiceAnswer(
    interaction: Interaction,
    options: List<InteractionOption>,
    enabled: Boolean,
    allowCustom: Boolean,
    multiSelect: Boolean,
    allowEmpty: Boolean,
    questionCustomAnswers: Boolean,
    onAnswer: (InteractionAnswer) -> Unit,
) {
    val extra = LocalAgentLanExtraColors.current
    var selected by remember(interaction.id) { mutableStateOf<List<String>>(emptyList()) }
    var custom by remember(interaction.id) { mutableStateOf("") }
    val canSubmit = enabled && (selected.isNotEmpty() || (allowCustom && custom.trim().isNotEmpty()))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            ChoiceOptionRow(
                option = option,
                selected = option.id in selected,
                multiSelect = multiSelect,
                enabled = enabled,
                tag = "approval-option-${option.id}",
                onSelect = {
                    if (multiSelect) {
                        selected = if (option.id in selected) {
                            selected.filterNot { it == option.id }
                        } else {
                            selected + option.id
                        }
                    } else {
                        selected = listOf(option.id)
                        custom = ""
                    }
                },
            )
        }
        if (allowCustom) {
            CustomAnswerField(
                value = custom,
                onValueChange = { value ->
                    custom = value
                    if (!multiSelect) selected = emptyList()
                },
                multiSelect = multiSelect,
                enabled = enabled,
                tag = "approval-custom",
                checkboxTag = "approval-custom-checkbox",
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (allowEmpty) {
                OutlinedButton(
                    onClick = {
                        if (enabled) {
                            buildChoiceAnswer(
                                interaction = interaction,
                                selectedOptionIds = emptyList(),
                                custom = "",
                                skipped = true,
                                customEnabled = questionCustomAnswers,
                                multiSelectEnabled = questionCustomAnswers,
                            )?.let(onAnswer)
                        }
                    },
                    enabled = enabled,
                    colors = ButtonDefaults.outlinedButtonColors(disabledContentColor = extra.disabledText),
                    modifier = Modifier.testTag("approval-skip"),
                ) { Text("Skip") }
                Spacer(Modifier.width(8.dp))
            }
            Button(
                onClick = {
                    if (enabled) {
                        buildChoiceAnswer(
                            interaction = interaction,
                            selectedOptionIds = selected,
                            custom = custom,
                            customEnabled = questionCustomAnswers,
                            multiSelectEnabled = questionCustomAnswers,
                        )?.let(onAnswer)
                    }
                },
                enabled = canSubmit,
                colors = ButtonDefaults.buttonColors(
                    disabledContainerColor = extra.disabledContainer,
                    disabledContentColor = extra.disabledText,
                ),
                modifier = Modifier.testTag("approval-submit"),
            ) { Text("Submit") }
        }
    }
}

@Composable
private fun ChoiceOptionRow(
    option: InteractionOption,
    selected: Boolean,
    multiSelect: Boolean,
    enabled: Boolean,
    tag: String,
    onSelect: () -> Unit,
) {
    val extra = LocalAgentLanExtraColors.current
    val rowModifier = if (multiSelect) {
        Modifier.toggleable(
            value = selected,
            enabled = enabled,
            role = Role.Checkbox,
            onValueChange = { if (enabled) onSelect() },
        )
    } else {
        Modifier.selectable(
            selected = selected,
            enabled = enabled,
            role = Role.RadioButton,
            onClick = { if (enabled) onSelect() },
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(rowModifier)
            .testTag(tag)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (multiSelect) {
            Checkbox(
                checked = selected,
                onCheckedChange = { if (enabled) onSelect() },
                enabled = enabled,
                colors = CheckboxDefaults.colors(
                    uncheckedColor = MaterialTheme.colorScheme.outline,
                    disabledCheckedColor = extra.disabledText,
                    disabledUncheckedColor = extra.disabledOutline,
                ),
            )
        } else {
            RadioButton(
                selected = selected,
                onClick = { if (enabled) onSelect() },
                enabled = enabled,
                colors = RadioButtonDefaults.colors(
                    unselectedColor = MaterialTheme.colorScheme.outline,
                    disabledSelectedColor = extra.disabledText,
                    disabledUnselectedColor = extra.disabledOutline,
                ),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                option.label.ifBlank { option.id },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            option.description?.takeIf { it.isNotBlank() }?.let { description ->
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * The DSH-web "Type your answer" row: an Edit icon for single-select or a
 * checkbox reflecting a non-blank custom value for multi-select, plus the
 * text field. The caller controls clearing options/custom per the selection
 * rules.
 */
@Composable
private fun CustomAnswerField(
    value: String,
    onValueChange: (String) -> Unit,
    multiSelect: Boolean,
    enabled: Boolean,
    tag: String,
    checkboxTag: String,
) {
    val extra = LocalAgentLanExtraColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (multiSelect) {
            Checkbox(
                checked = value.isNotBlank(),
                onCheckedChange = { checked -> if (enabled && !checked) onValueChange("") },
                enabled = enabled,
                colors = CheckboxDefaults.colors(
                    uncheckedColor = MaterialTheme.colorScheme.outline,
                    disabledCheckedColor = extra.disabledText,
                    disabledUncheckedColor = extra.disabledOutline,
                ),
                modifier = Modifier.testTag(checkboxTag),
            )
        } else {
            Icon(
                imageVector = Icons.Filled.Edit,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .size(18.dp),
            )
        }
        OutlinedTextField(
            value = value,
            onValueChange = { if (enabled) onValueChange(it) },
            enabled = enabled,
            colors = approvalFieldColors(),
            label = { Text("Type your answer") },
            minLines = 1,
            maxLines = 4,
            modifier = Modifier
                .weight(1f)
                .testTag(tag),
        )
    }
}

@Composable
private fun FreeTextAnswer(
    interaction: Interaction,
    enabled: Boolean,
    onAnswer: (InteractionAnswer) -> Unit,
) {
    val extra = LocalAgentLanExtraColors.current
    var value by remember(interaction.id) { mutableStateOf(interaction.defaultValue ?: "") }
    val allowEmpty = interaction.allowEmpty == true
    val canSubmit = enabled && (value.isNotBlank() || allowEmpty)
    Column {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            label = { Text("Your answer") },
            enabled = enabled,
            colors = approvalFieldColors(),
            minLines = 1,
            maxLines = 4,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("approval-text"),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(
                onClick = { if (canSubmit) onAnswer(InteractionAnswer(text = value)) },
                enabled = canSubmit,
                colors = ButtonDefaults.buttonColors(
                    disabledContainerColor = extra.disabledContainer,
                    disabledContentColor = extra.disabledText,
                ),
                modifier = Modifier
                    .padding(top = 8.dp)
                    .testTag("approval-submit"),
            ) { Text("Send") }
        }
    }
}

@Composable
private fun EditorAnswer(
    interaction: Interaction,
    enabled: Boolean,
    onAnswer: (InteractionAnswer) -> Unit,
) {
    val extra = LocalAgentLanExtraColors.current
    var value by remember(interaction.id) { mutableStateOf(interaction.defaultValue ?: "") }
    val allowEmpty = interaction.allowEmpty == true
    val canSubmit = enabled && (value.isNotBlank() || allowEmpty)
    Column {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            label = { Text("Content") },
            enabled = enabled,
            colors = approvalFieldColors(),
            minLines = 5,
            maxLines = 12,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("approval-editor"),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(
                onClick = { if (canSubmit) onAnswer(InteractionAnswer(text = value)) },
                enabled = canSubmit,
                colors = ButtonDefaults.buttonColors(
                    disabledContainerColor = extra.disabledContainer,
                    disabledContentColor = extra.disabledText,
                ),
                modifier = Modifier
                    .padding(top = 8.dp)
                    .testTag("approval-submit"),
            ) { Text("Save") }
        }
    }
}

@Composable
private fun QuestionsAnswer(
    interaction: Interaction,
    enabled: Boolean,
    questionCustomAnswers: Boolean,
    onAnswer: (InteractionAnswer) -> Unit,
) {
    val extra = LocalAgentLanExtraColors.current
    val questions = interaction.questions.orEmpty()
    val selections = remember(interaction.id) { mutableStateMapOf<String, String>() }
    val multiSelections = remember(interaction.id) { mutableStateMapOf<String, List<String>>() }
    val customs = remember(interaction.id) { mutableStateMapOf<String, String>() }
    val skipped = remember(interaction.id) { mutableStateMapOf<String, Boolean>() }
    val texts = remember(interaction.id) { mutableStateMapOf<String, String>() }
    LaunchedEffect(interaction.id) {
        questions.forEach { question ->
            if (question.kind != "confirm" && question.kind != "choice") {
                question.defaultValue?.let { texts[question.id] = it }
            }
        }
    }
    val answers = buildQuestionAnswers(
        questions = questions,
        selections = selections,
        texts = texts,
        customAnswers = customs,
        multiSelections = multiSelections,
        skippedQuestions = skipped.filterValues { it }.keys,
        customAnswersAllowed = questionCustomAnswers,
        multiSelectAllowed = questionCustomAnswers,
    )
    val canSubmit = enabled && answers != null
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (questions.isEmpty()) {
            Text(
                "This request has no questions.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        questions.forEach { question ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        question.prompt.ifBlank { "Question" },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (question.kind == "confirm" || question.kind == "choice") {
                        val options = questionOptions(question)
                        val isChoice = question.kind == "choice"
                        val allowCustom = questionCustomAnswers && isChoice && question.allowCustom == true
                        val multiSelect = questionCustomAnswers && isChoice && question.multiSelect == true
                        val allowEmpty = isChoice && question.allowEmpty == true
                        if (options.isEmpty()) {
                            Text(
                                "No options were provided.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        options.forEach { option ->
                            ChoiceOptionRow(
                                option = option,
                                selected = if (multiSelect) {
                                    multiSelections[question.id].orEmpty().contains(option.id)
                                } else {
                                    selections[question.id] == option.id
                                },
                                multiSelect = multiSelect,
                                enabled = enabled,
                                tag = "question-${question.id}-option-${option.id}",
                                onSelect = {
                                    skipped.remove(question.id)
                                    if (multiSelect) {
                                        val current = multiSelections[question.id].orEmpty()
                                        multiSelections[question.id] = if (option.id in current) {
                                            current.filterNot { it == option.id }
                                        } else {
                                            current + option.id
                                        }
                                    } else {
                                        selections[question.id] = option.id
                                        customs.remove(question.id)
                                    }
                                },
                            )
                        }
                        if (allowCustom) {
                            CustomAnswerField(
                                value = customs[question.id].orEmpty(),
                                onValueChange = { value ->
                                    customs[question.id] = value
                                    skipped.remove(question.id)
                                    if (!multiSelect) selections.remove(question.id)
                                },
                                multiSelect = multiSelect,
                                enabled = enabled,
                                tag = "question-${question.id}-custom",
                                checkboxTag = "question-${question.id}-custom-checkbox",
                            )
                        }
                        if (allowEmpty) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (skipped[question.id] == true) {
                                    Text(
                                        "Skipped",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.testTag("question-${question.id}-skipped"),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                TextButton(
                                    onClick = {
                                        if (enabled) {
                                            selections.remove(question.id)
                                            multiSelections.remove(question.id)
                                            customs.remove(question.id)
                                            skipped[question.id] = true
                                        }
                                    },
                                    enabled = enabled,
                                    modifier = Modifier.testTag("question-${question.id}-skip"),
                                ) { Text("Skip") }
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = texts[question.id].orEmpty(),
                            onValueChange = { texts[question.id] = it },
                            enabled = enabled,
                            colors = approvalFieldColors(),
                            label = { Text(if (question.kind == "editor") "Content" else "Answer") },
                            minLines = if (question.kind == "editor") 3 else 1,
                            maxLines = if (question.kind == "editor") 10 else 3,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp)
                                .testTag("question-${question.id}"),
                        )
                    }
                    if (!question.required) {
                        Text(
                            "Optional",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Button(
                onClick = { if (canSubmit) onAnswer(InteractionAnswer(answers = answers)) },
                enabled = canSubmit,
                colors = ButtonDefaults.buttonColors(
                    disabledContainerColor = extra.disabledContainer,
                    disabledContentColor = extra.disabledText,
                ),
                modifier = Modifier.testTag("approval-submit"),
            ) { Text("Submit") }
        }
    }
}
