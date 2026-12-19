package dev.agentlan.mobile.ui.chat

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.InteractionAnswer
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
 * Builds the `answers` payload of a question-batch interaction. Returns null
 * while a required question is unanswered. Optional questions with no answer
 * are omitted; required questions need a choice/option or (unless `allowEmpty`)
 * non-blank text.
 */
fun buildQuestionAnswers(
    questions: List<InteractionQuestion>,
    selections: Map<String, String>,
    texts: Map<String, String>,
): List<QuestionAnswer>? {
    val answers = mutableListOf<QuestionAnswer>()
    for (question in questions) {
        val required = question.required
        if (question.kind == "confirm" || question.kind == "choice") {
            val optionId = selections[question.id]
            if (optionId.isNullOrBlank()) {
                if (required) return null
            } else {
                answers.add(QuestionAnswer(questionId = question.id, optionId = optionId))
            }
        } else {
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
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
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
    onAnswer: (InteractionAnswer) -> Unit,
) {
    val extra = LocalAgentLanExtraColors.current
    val questions = interaction.questions.orEmpty()
    val selections = remember(interaction.id) { mutableStateMapOf<String, String>() }
    val texts = remember(interaction.id) { mutableStateMapOf<String, String>() }
    LaunchedEffect(interaction.id) {
        questions.forEach { question ->
            if (question.kind != "confirm" && question.kind != "choice") {
                question.defaultValue?.let { texts[question.id] = it }
            }
        }
    }
    val answers = buildQuestionAnswers(questions, selections, texts)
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
                        if (options.isEmpty()) {
                            Text(
                                "No options were provided.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        options.forEach { option ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = enabled) {
                                        if (enabled) selections[question.id] = option.id
                                    }
                                    .testTag("question-${question.id}-option-${option.id}")
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = selections[question.id] == option.id,
                                    onClick = { if (enabled) selections[question.id] = option.id },
                                    enabled = enabled,
                                    colors = RadioButtonDefaults.colors(
                                        unselectedColor = MaterialTheme.colorScheme.outline,
                                        disabledSelectedColor = extra.disabledText,
                                        disabledUnselectedColor = extra.disabledOutline,
                                    ),
                                )
                                Column {
                                    Text(
                                        option.label.ifBlank { option.id },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    option.description?.takeIf { it.isNotBlank() }?.let {
                                        Text(
                                            it,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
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
                onClick = { if (canSubmit) answers?.let { onAnswer(InteractionAnswer(answers = it)) } },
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
