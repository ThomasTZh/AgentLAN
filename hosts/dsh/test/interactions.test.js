import test from 'node:test';
import assert from 'node:assert/strict';
import {
  APPROVAL_OPTIONS,
  approvalAnswerFromOutcome,
  approvalOutcomeFromAnswer,
  normalizeApprovalRequest,
  normalizeQuestionRequest,
  parseQuestionReply,
  questionAnswerFromDsh,
  questionAnswerToDsh,
  questionInteractionId,
  reasonTextOf,
  sessionIdOfRequest,
} from '../src/interactions.js';
import { validateInteractionAnswer } from '../../shared/src/index.js';

const NOW = 1_700_000_000_000;

test('approval requests normalize into a confirm interaction', () => {
  const request = {
    agent: { id: 'sess_1', session: { id: 'sess_1' } },
    toolName: 'bash',
    callId: 'call_9',
    reason: 'Run the build script',
  };
  assert.equal(sessionIdOfRequest(request), 'sess_1');
  assert.equal(reasonTextOf(request), 'Run the build script');
  assert.equal(reasonTextOf({ displayReason: { en: 'Localized reason', zh: '原因' } }), 'Localized reason');
  assert.equal(reasonTextOf({ displayReason: { zh: '原因' }, reason: 'fallback' }), '原因');
  assert.equal(reasonTextOf({}), undefined);

  const descriptor = normalizeApprovalRequest(request, { id: 'dsh_approval_1', now: NOW });
  assert.equal(descriptor.event, 'approval/request');
  const { interaction } = descriptor;
  assert.equal(interaction.id, 'dsh_approval_1');
  assert.equal(interaction.kind, 'confirm');
  assert.equal(interaction.title, 'Approval needed');
  assert.equal(interaction.prompt, 'Run the build script');
  assert.match(interaction.detail, /Tool: bash/);
  assert.match(interaction.detail, /Call: call_9/);
  assert.deepEqual(interaction.options, [
    { id: 'allow', label: 'Allow once' },
    { id: 'deny', label: 'Reject' },
  ]);
  assert.equal(interaction.createdAt, NOW);
  assert.deepEqual(APPROVAL_OPTIONS.map((option) => option.id), ['allow', 'deny']);

  const minimal = normalizeApprovalRequest({ toolName: 'fs_write', agent: request.agent }, { id: 'dsh_approval_2', now: NOW });
  assert.equal(minimal.interaction.prompt, 'Allow fs_write to run?');
  assert.equal(minimal.interaction.detail, 'Tool: fs_write');
  const noTool = normalizeApprovalRequest({ agent: request.agent }, { id: 'dsh_approval_3', now: NOW });
  assert.equal(noTool.interaction.prompt, 'Allow tool to run?');

  // Normalized answers validate against the confirm interaction, then map to DSH outcomes.
  assert.equal(approvalOutcomeFromAnswer({ optionId: 'allow' }), 'allowed-once');
  assert.equal(approvalOutcomeFromAnswer({ optionId: 'deny' }), 'rejected');
  assert.equal(approvalOutcomeFromAnswer({ optionId: 'other' }), null);
  assert.equal(approvalOutcomeFromAnswer({ text: 'allow' }), null);
  assert.deepEqual(approvalAnswerFromOutcome('allowed-once'), { optionId: 'allow' });
  assert.deepEqual(approvalAnswerFromOutcome('rejected'), { optionId: 'deny' });
  assert.equal(approvalAnswerFromOutcome('cancelled'), null);
  assert.equal(approvalAnswerFromOutcome('unavailable'), null);
  assert.deepEqual(validateInteractionAnswer(interaction, { optionId: 'allow' }), { optionId: 'allow' });

  assert.throws(() => normalizeApprovalRequest(request, {}), TypeError);
  assert.throws(() => normalizeApprovalRequest(null, { id: 'x' }), TypeError);
});

test('single questions map to choice, editor or text with matching answers', () => {
  const options = [
    { label: 'Staging', description: 'Stage environment' },
    { label: 'Production' },
  ];
  const choice = normalizeQuestionRequest(
    {
      agent: { id: 's1' },
      questions: [{ id: 'env', header: 'Target', question: 'Where should this deploy?', detail: 'Deploying build 42', options }],
    },
    { id: 'dsh_question_a', now: NOW },
  );
  assert.equal(choice.interaction.kind, 'choice');
  assert.equal(choice.interaction.title, 'Target');
  assert.equal(choice.interaction.prompt, 'Where should this deploy?');
  assert.equal(choice.interaction.detail, 'Deploying build 42');
  // Only the plan review marks its detail as Markdown.
  assert.equal(choice.interaction.detailFormat, undefined);
  assert.equal(choice.interaction.allowCustom, true);
  assert.equal(choice.interaction.allowEmpty, true);
  assert.deepEqual(choice.interaction.options, [
    { id: 'Staging', label: 'Staging', description: 'Stage environment' },
    { id: 'Production', label: 'Production' },
  ]);
  assert.equal(choice.mapping.mode, 'single');
  assert.equal(choice.mapping.single.mode, 'choice');
  assert.equal(choice.mapping.single.allowCustom, true);
  assert.deepEqual(questionAnswerToDsh(choice.mapping, { optionId: 'Staging' }), {
    answers: [{ id: 'env', selected: ['Staging'] }],
  });
  // DSH web single-select custom answers override the selected option.
  assert.deepEqual(questionAnswerToDsh(choice.mapping, { custom: 'Free help' }), {
    answers: [{ id: 'env', selected: [], custom: 'Free help' }],
  });
  assert.deepEqual(questionAnswerToDsh(choice.mapping, { optionId: 'Production', custom: 'Free help' }), {
    answers: [{ id: 'env', selected: [], custom: 'Free help' }],
  });
  assert.deepEqual(questionAnswerToDsh(choice.mapping, { selected: [] }), {
    answers: [{ id: 'env', selected: [] }],
  });
  assert.deepEqual(questionAnswerFromDsh(choice.mapping, { answers: [{ id: 'env', selected: ['Production'] }] }), {
    optionId: 'Production',
  });
  assert.deepEqual(questionAnswerFromDsh(choice.mapping, { answers: [{ id: 'env', selected: ['Production'], custom: 'Other note' }] }), {
    custom: 'Other note',
  });
  assert.deepEqual(questionAnswerFromDsh(choice.mapping, { answers: [{ id: 'env', selected: [], custom: 'Free help' }] }), {
    custom: 'Free help',
  });
  assert.deepEqual(questionAnswerFromDsh(choice.mapping, { answers: [{ id: 'env', selected: [] }] }), { selected: [] });

  // A free-text question without detail is a single-line text interaction.
  const text = normalizeQuestionRequest(
    { agent: { id: 's1' }, questions: [{ id: 'name', question: 'What should we call it?' }] },
    { id: 'dsh_question_b', now: NOW },
  );
  assert.equal(text.interaction.kind, 'text');
  assert.equal(text.interaction.allowEmpty, true);
  assert.equal(text.interaction.detail, undefined);
  assert.deepEqual(questionAnswerToDsh(text.mapping, { text: 'AgentLAN' }), {
    answers: [{ id: 'name', selected: [], custom: 'AgentLAN' }],
  });
  assert.deepEqual(questionAnswerToDsh(text.mapping, { text: '   ' }), { answers: [{ id: 'name', selected: [] }] });
  assert.deepEqual(questionAnswerFromDsh(text.mapping, { answers: [{ id: 'name', selected: [], custom: 'AgentLAN' }] }), { text: 'AgentLAN' });

  // A free-form question carrying content is presented as an editor.
  const editor = normalizeQuestionRequest(
    { agent: { id: 's1' }, questions: [{ id: 'doc', header: 'Edit', question: 'Update the notice', detail: 'Current notice text' }] },
    { id: 'dsh_question_c', now: NOW },
  );
  assert.equal(editor.interaction.kind, 'editor');
  assert.equal(editor.interaction.detail, 'Current notice text');
  assert.equal(editor.interaction.allowEmpty, true);
  assert.deepEqual(questionAnswerToDsh(editor.mapping, { text: 'New notice text' }), {
    answers: [{ id: 'doc', selected: [], custom: 'New notice text' }],
  });
  assert.deepEqual(questionAnswerFromDsh(editor.mapping, { answers: [{ id: 'doc', selected: [], custom: 'New notice text' }] }), {
    text: 'New notice text',
  });

  // Multi-select questions use a multiSelect choice with custom answers.
  const multi = normalizeQuestionRequest(
    { agent: { id: 's1' }, questions: [{ id: 'checks', question: 'Which checks?', options: [{ label: 'Alpha' }, { label: 'Beta' }], multiSelect: true }] },
    { id: 'dsh_question_d', now: NOW },
  );
  assert.equal(multi.interaction.kind, 'choice');
  assert.equal(multi.interaction.multiSelect, true);
  assert.equal(multi.interaction.allowCustom, true);
  assert.equal(multi.interaction.allowEmpty, true);
  assert.equal(multi.interaction.detail, undefined);
  assert.deepEqual(multi.interaction.options.map((option) => option.id), ['Alpha', 'Beta']);
  assert.equal(multi.mapping.single.mode, 'multi-choice');
  assert.deepEqual(questionAnswerToDsh(multi.mapping, { selected: ['Alpha', 'Beta'], custom: 'extra notes' }), {
    answers: [{ id: 'checks', selected: ['Alpha', 'Beta'], custom: 'extra notes' }],
  });
  assert.deepEqual(questionAnswerToDsh(multi.mapping, { custom: 'something else' }), {
    answers: [{ id: 'checks', selected: [], custom: 'something else' }],
  });
  assert.deepEqual(questionAnswerToDsh(multi.mapping, { selected: [] }), { answers: [{ id: 'checks', selected: [] }] });
  assert.deepEqual(questionAnswerToDsh(multi.mapping, { optionId: 'Alpha' }), {
    answers: [{ id: 'checks', selected: ['Alpha'] }],
  });
  assert.deepEqual(questionAnswerFromDsh(multi.mapping, { answers: [{ id: 'checks', selected: ['Alpha'], custom: 'extra' }] }), {
    selected: ['Alpha'],
    custom: 'extra',
  });
  assert.deepEqual(questionAnswerFromDsh(multi.mapping, { answers: [{ id: 'checks', selected: ['Alpha'] }] }), {
    selected: ['Alpha'],
  });
  assert.deepEqual(questionAnswerFromDsh(multi.mapping, { answers: [{ id: 'checks', selected: [] }] }), { selected: [] });

  // With the capability disabled the legacy text/multi-text mapping is kept.
  const legacyMulti = normalizeQuestionRequest(
    { agent: { id: 's1' }, questions: [{ id: 'checks', question: 'Which checks?', options: [{ label: 'Alpha' }, { label: 'Beta' }], multiSelect: true }] },
    { id: 'dsh_question_legacy', now: NOW, allowCustom: false },
  );
  assert.equal(legacyMulti.interaction.kind, 'text');
  assert.match(legacyMulti.interaction.detail, /Options: Alpha, Beta/);
  assert.deepEqual(questionAnswerToDsh(legacyMulti.mapping, { text: 'alpha, beta, note' }), {
    answers: [{ id: 'checks', selected: ['Alpha', 'Beta'], custom: 'note' }],
  });
  const legacyChoice = normalizeQuestionRequest(
    { agent: { id: 's1' }, questions: [{ id: 'env', question: 'Where?', options }] },
    { id: 'dsh_question_legacy2', now: NOW, allowCustom: false },
  );
  assert.equal(legacyChoice.interaction.allowCustom, undefined);
  assert.equal(legacyChoice.interaction.allowEmpty, undefined);
  assert.equal(legacyChoice.mapping.single.allowCustom, false);
});

test('plan review is a generic question batch with the plan as detail', () => {
  const plan = '# Ship it\n\n1. Build\n2. Deploy';
  const descriptor = normalizeQuestionRequest(
    {
      agent: { id: 's1' },
      questions: [
        {
          id: 'plan-review',
          header: 'Plan review',
          question: 'Approve this plan and leave plan mode?',
          detail: plan,
          options: [
            { label: 'Approve', description: 'Leave plan mode; the plan is carried out from the next step.' },
            { label: 'Keep planning', description: 'Stay in plan mode; feedback goes back to the model.' },
          ],
          intent: { kind: 'plan-review', approve: 'Approve', callId: 'call_plan' },
        },
      ],
      signal: undefined,
    },
    { id: 'dsh_question_plan', now: NOW },
  );
  const { interaction, mapping } = descriptor;
  assert.equal(interaction.kind, 'questions');
  assert.equal(interaction.title, 'Plan review');
  assert.equal(interaction.prompt, 'Approve this plan and leave plan mode?');
  assert.equal(interaction.detail, plan);
  // v1.5.2: the plan review marks its detail as Markdown for clients that know it.
  assert.equal(interaction.detailFormat, 'markdown');
  assert.deepEqual(interaction.questions, [
    {
      id: 'plan-review',
      prompt: 'Approve this plan and leave plan mode?',
      kind: 'choice',
      options: [
        { id: 'Approve', label: 'Approve', description: 'Leave plan mode; the plan is carried out from the next step.' },
        { id: 'Keep planning', label: 'Keep planning', description: 'Stay in plan mode; feedback goes back to the model.' },
      ],
      required: true,
    },
  ]);
  assert.deepEqual(validateInteractionAnswer(interaction, { answers: [{ questionId: 'plan-review', optionId: 'Approve' }] }), {
    answers: [{ questionId: 'plan-review', optionId: 'Approve' }],
  });
  assert.deepEqual(questionAnswerToDsh(mapping, { answers: [{ questionId: 'plan-review', optionId: 'Approve' }] }), {
    answers: [{ id: 'plan-review', selected: ['Approve'] }],
  });
  assert.deepEqual(questionAnswerToDsh(mapping, { answers: [{ questionId: 'plan-review', optionId: 'Keep planning' }] }), {
    answers: [{ id: 'plan-review', selected: ['Keep planning'] }],
  });
  assert.deepEqual(questionAnswerFromDsh(mapping, { answers: [{ id: 'plan-review', selected: ['Approve'] }] }), {
    answers: [{ questionId: 'plan-review', optionId: 'Approve' }],
  });
  // Missing required plan answer is rejected by shared validation.
  assert.throws(() => validateInteractionAnswer(interaction, { answers: [] }), (error) => error.code === 'bad-request');
  // custom-only web answers are preserved for the resolved event.
  assert.deepEqual(questionAnswerFromDsh(mapping, { answers: [{ id: 'plan-review', selected: [], custom: 'Rework step 2' }] }), {
    answers: [{ questionId: 'plan-review', text: 'Rework step 2' }],
  });
});

test('question batches keep nested kinds, optional questions and skipped answers', () => {
  const questions = [
    { id: 'q_mode', header: 'Mode', question: 'Which mode?', options: [{ label: 'Fast' }, { label: 'Careful' }] },
    { id: 'q_note', question: 'Add a note', detail: 'Shown to the model' },
    { id: 'q_tags', question: 'Pick tags', options: [{ label: 'api' }, { label: 'ui' }], multiSelect: true },
    { id: 'q_why', question: 'Why?' },
  ];
  const descriptor = normalizeQuestionRequest({ agent: { id: 's1' }, questions }, { id: 'dsh_question_batch', now: NOW });
  const { interaction, mapping } = descriptor;
  assert.equal(interaction.kind, 'questions');
  assert.equal(interaction.title, 'Mode');
  assert.equal(interaction.prompt, '4 questions from DSH');
  assert.equal(interaction.questions.length, 4);
  const [mode, note, tags, why] = interaction.questions;
  assert.equal(mode.kind, 'choice');
  assert.equal(mode.required, false);
  assert.equal(mode.allowCustom, true);
  assert.equal(mode.allowEmpty, true);
  assert.deepEqual(mode.options.map((option) => option.id), ['Fast', 'Careful']);
  assert.equal(note.kind, 'editor');
  assert.match(note.prompt, /Shown to the model/);
  assert.equal(note.required, false);
  assert.equal(tags.kind, 'choice');
  assert.equal(tags.multiSelect, true);
  assert.equal(tags.allowCustom, true);
  assert.equal(tags.allowEmpty, true);
  assert.equal(tags.required, false);
  assert.deepEqual(tags.options.map((option) => option.id), ['api', 'ui']);
  assert.equal(why.kind, 'text');
  assert.equal(why.required, false);
  assert.equal(why.allowEmpty, true);
  assert.deepEqual(mapping.questions.map((question) => [question.id, question.mode]), [
    ['q_mode', 'choice'],
    ['q_note', 'text'],
    ['q_tags', 'multi-choice'],
    ['q_why', 'text'],
  ]);
  assert.equal(mapping.questions[0].allowCustom, true);
  assert.equal(mapping.questions[2].allowCustom, true);

  // Answer mode+tags and omit the optional note/why; shared validation allows omissions.
  const answer = {
    answers: [
      { questionId: 'q_mode', optionId: 'Careful' },
      { questionId: 'q_tags', selected: ['api'], custom: 'extra' },
    ],
  };
  const validated = validateInteractionAnswer(interaction, answer);
  assert.deepEqual(validated, {
    answers: [
      { questionId: 'q_mode', optionId: 'Careful' },
      { questionId: 'q_tags', selected: ['api'], custom: 'extra' },
    ],
  });
  assert.deepEqual(questionAnswerToDsh(mapping, validated), {
    answers: [
      { id: 'q_mode', selected: ['Careful'] },
      { id: 'q_note', selected: [] },
      { id: 'q_tags', selected: ['api'], custom: 'extra' },
      { id: 'q_why', selected: [] },
    ],
  });

  // All four answered, including a custom single-choice answer and multi-select.
  const fullAnswer = {
    answers: [
      { questionId: 'q_mode', custom: 'Custom mode' },
      { questionId: 'q_note', text: 'Note text' },
      { questionId: 'q_tags', selected: ['ui'], custom: 'also' },
      { questionId: 'q_why', text: '' },
    ],
  };
  const fullValidated = validateInteractionAnswer(interaction, fullAnswer);
  assert.deepEqual(questionAnswerToDsh(mapping, fullValidated), {
    answers: [
      { id: 'q_mode', selected: [], custom: 'Custom mode' },
      { id: 'q_note', selected: [], custom: 'Note text' },
      { id: 'q_tags', selected: ['ui'], custom: 'also' },
      { id: 'q_why', selected: [] },
    ],
  });

  // DSH answer -> normalized for external (web) answers, skipping unanswered items.
  const external = questionAnswerFromDsh(mapping, {
    answers: [
      { id: 'q_mode', selected: ['Fast'] },
      { id: 'q_note', selected: [], custom: 'Note text' },
      { id: 'q_tags', selected: ['api', 'ui'], custom: 'also' },
    ],
  });
  assert.deepEqual(external, {
    answers: [
      { questionId: 'q_mode', optionId: 'Fast' },
      { questionId: 'q_note', text: 'Note text' },
      { questionId: 'q_tags', selected: ['api', 'ui'], custom: 'also' },
    ],
  });
  assert.deepEqual(questionAnswerFromDsh(mapping, {
    answers: [
      { id: 'q_mode', selected: [], custom: 'Web custom' },
      { id: 'q_note', selected: [], custom: 'Note text' },
      { id: 'q_tags', selected: ['ui'], custom: 'web extra' },
    ],
  }), {
    answers: [
      { questionId: 'q_mode', custom: 'Web custom' },
      { questionId: 'q_note', text: 'Note text' },
      { questionId: 'q_tags', selected: ['ui'], custom: 'web extra' },
    ],
  });
  assert.deepEqual(questionAnswerFromDsh(mapping, { answers: [] }), { answers: [] });
});

test('invalid question requests and interaction ids', () => {
  assert.equal(normalizeQuestionRequest({ questions: [] }, { id: 'x' }), null);
  assert.equal(normalizeQuestionRequest({}, { id: 'x' }), null);
  assert.equal(normalizeQuestionRequest({ questions: [{ question: 'no id' }] }, { id: 'x' }), null);
  assert.throws(() => normalizeQuestionRequest({ questions: [{ id: 'q', question: 'q' }] }, {}), TypeError);
  assert.equal(
    questionInteractionId({ wait: { callId: 'call_9', timed: true } }, 'rand'),
    'dsh_question_call_9',
  );
  assert.equal(questionInteractionId({ questions: [] }, 'rand'), 'dsh_question_rand');
  assert.equal(sessionIdOfRequest({ agent: { session: { id: 'sess_a' } } }), 'sess_a');
  assert.equal(sessionIdOfRequest({ agent: { id: 'agent_b' } }), 'agent_b');
  assert.equal(sessionIdOfRequest({}), null);
});

test('user-question-reply messages parse into call id and answers', () => {
  const payload = {
    kind: 'answer_to_pending_question',
    tool: 'ask_user_question',
    callId: 'call_42',
    questions: [{ id: 'q1', question: 'Which?', options: [{ label: 'A' }, { label: 'B' }] }],
    answers: [{ id: 'q1', selected: ['B'] }, { id: 'q2', selected: [], custom: 'note' }],
  };
  const message = {
    id: 'msg_1',
    role: 'user',
    source: { kind: 'user-question-reply', callId: 'call_42', outcome: 'answered' },
    content: [{ type: 'text', text: JSON.stringify(payload) }],
  };
  assert.deepEqual(parseQuestionReply(message), {
    callId: 'call_42',
    answers: [
      { id: 'q1', selected: ['B'] },
      { id: 'q2', selected: [], custom: 'note' },
    ],
  });
  assert.equal(parseQuestionReply({ source: { kind: 'user' }, content: [] }), null);
  assert.equal(parseQuestionReply(null), null);
  assert.deepEqual(parseQuestionReply({ source: { kind: 'user-question-reply', callId: 'c' }, content: [{ type: 'text', text: 'not json' }] }), {
    callId: 'c',
    answers: [],
  });
  assert.deepEqual(
    parseQuestionReply({
      source: { kind: 'user-question-reply', callId: 'c' },
      content: [{ type: 'text', text: JSON.stringify({ callId: 'different', answers: [] }) }],
    }),
    { callId: 'c', answers: [] },
  );
  assert.deepEqual(parseQuestionReply({ source: { kind: 'user-question-reply' }, content: [] }), null);
});

test('DSH 0.4 approval-intent questions map to fixed choices without custom answers', () => {
  const descriptor = normalizeQuestionRequest(
    {
      agent: { id: 's1' },
      questions: [
        {
          id: 'q_approval',
          header: 'Screen control',
          question: 'Allow the app to control the screen?',
          options: [{ label: 'Allow' }, { label: 'Reject' }],
          intent: { kind: 'approval', approve: 'Allow', reject: 'Reject', callId: 'call_approval' },
        },
      ],
    },
    { id: 'dsh_question_approval', now: NOW },
  );
  assert.equal(descriptor.event, 'user-questions/request');
  assert.equal(descriptor.interaction.kind, 'choice');
  assert.equal(descriptor.interaction.title, 'Screen control');
  assert.equal(descriptor.interaction.prompt, 'Allow the app to control the screen?');
  assert.equal('allowCustom' in descriptor.interaction, false);
  assert.equal('allowEmpty' in descriptor.interaction, false);
  assert.deepEqual(descriptor.interaction.options, [
    { id: 'Allow', label: 'Allow' },
    { id: 'Reject', label: 'Reject' },
  ]);
  assert.deepEqual(descriptor.mapping, {
    mode: 'single',
    single: { mode: 'choice', questionId: 'q_approval', options: ['Allow', 'Reject'], allowCustom: false },
  });
  assert.deepEqual(questionAnswerToDsh(descriptor.mapping, { optionId: 'Allow' }), {
    answers: [{ id: 'q_approval', selected: ['Allow'] }],
  });
  // Custom text is not a valid answer for a fixed approval choice.
  assert.throws(() => validateInteractionAnswer(descriptor.interaction, { text: 'maybe' }), (error) => error.code === 'bad-request');

  // A blocking approval intent without `wait` has a deterministic id from intent.callId.
  assert.equal(
    questionInteractionId({ questions: [{ intent: { kind: 'approval', callId: 'call_approval' } }] }, 'rand'),
    'dsh_question_call_approval',
  );

  // Multi-question batches never allow custom answers on an approval question.
  const batch = normalizeQuestionRequest(
    {
      agent: { id: 's1' },
      questions: [
        {
          id: 'q1',
          question: 'Allow screen control?',
          options: [{ label: 'Allow' }, { label: 'Reject' }],
          intent: { kind: 'approval', approve: 'Allow', reject: 'Reject' },
        },
        { id: 'q2', question: 'Note?', options: [{ label: 'A' }, { label: 'B' }] },
      ],
    },
    { id: 'dsh_question_batch', now: NOW },
  );
  assert.equal(batch.interaction.kind, 'questions');
  const approvalQuestion = batch.interaction.questions.find((question) => question.id === 'q1');
  assert.equal('allowCustom' in approvalQuestion, false);
  assert.equal('allowEmpty' in approvalQuestion, false);
});
