import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { t } from '../i18n';
import { AnsweredQuestion } from './AnsweredQuestion';
import { exchangesOf, laterAnswers } from './answered';
import { Quoting } from './chat/quote';
import type { Row } from './reducer';
import type { AskedQuestion, Entry, QuestionEntry } from './types';

// invariant — an answered question stands as two people talking: what the agent asked is its bubble and what the person answered is
// theirs, each question right above its own answer. A pair is never made up, an answer the agent wrote says so, a hidden value stays
// hidden, and a question nobody answered is not said to be answered.
// Rule: SBS-C15, AGH-I26

afterEach(cleanup);

const PR: AskedQuestion = { header: 'PR', question: 'Open the PR?', options: [{ label: 'Open it (Recommended)' }, { label: 'Later, maybe' }], multiSelect: true };
const NAME: AskedQuestion = { header: 'Name', question: 'Which name?' };
const asked = (questions: AskedQuestion[] | undefined, answer?: string, more: Partial<QuestionEntry> = {}): QuestionEntry => ({
  type: 'question', id: 'q1', kind: 'ask', prompt: questions?.length === 1 ? questions[0].question : '1. Open the PR?\n2. Which name?', state: 'answered', questions, answer, ...more,
});
const bubbles = () => [...document.querySelectorAll('.message-agent-content, .message-user-bubble')]
  .map((b) => `${b.matches('.message-user-bubble') ? 'person' : 'agent'}: ${b.textContent}`);

test('the answer is the person\'s bubble without the recommendation mark, and nothing on it edits', () => {
  render(<AnsweredQuestion question={asked([PR], 'Open it (Recommended), Later, maybe')} />);
  expect(bubbles()).toEqual(['agent: Open the PR?', 'person: Open it, Later, maybe']);
  expect(document.querySelector('.card')).toBeNull();
  expect(screen.getAllByRole('button').map((b) => b.getAttribute('aria-label'))).toEqual([t('chat.copy')]);
});

test('words the person typed keep a mark that is not an option of the question', () => {
  expect(exchangesOf(asked([PR], 'Do B (Recommended)')).pairs[0].answer).toBe('Do B (Recommended)');
});

test('several questions stand each above its own answer, named by header or by the question itself', () => {
  render(<AnsweredQuestion question={asked([PR, NAME], 'PR: Open it (Recommended)\nName: bubbles')} />);
  expect(bubbles()).toEqual(['agent: Open the PR?', 'person: Open it', 'agent: Which name?', 'person: bubbles']);
  expect(exchangesOf(asked([PR, NAME], 'Open the PR?: Later, maybe\nWhich name?: x')).pairs.map((p) => p.answer)).toEqual(['Later, maybe', 'x']);
});

test('an answer that cannot be told apart stands whole under all the questions', () => {
  expect(exchangesOf(asked([PR, NAME], 'just go on')).pairs).toEqual([{ asked: '1. Open the PR?\n2. Which name?', answer: 'just go on' }]);
});

test('a hidden value offers neither copy nor quote', () => {
  render(<Quoting.Provider value={() => undefined}><AnsweredQuestion question={asked([NAME], '••••••')} /></Quoting.Provider>);
  expect(screen.queryAllByRole('button')).toEqual([]);
  fireEvent.contextMenu(screen.getByTestId('question-answer'));
  expect(screen.queryByText(t('chat.quote.menu'))).toBeNull();
  expect(screen.queryByText(t('chat.copy.menu'))).toBeNull();
});

test('an answer the agent wrote says so beside the bubble', () => {
  render(<AnsweredQuestion question={asked([PR], 'Answered by your agent — Open it (Recommended)')} />);
  expect(screen.getByTestId('answered-by-agent').textContent).toBe('Answered by your agent');
  expect(screen.getByTestId('question-answer').textContent).toBe('Open it');
});

test('a question that passed unanswered has no answer bubble and says it no longer waits', () => {
  render(<AnsweredQuestion question={asked([PR], undefined, { state: 'stale' })} />);
  expect(bubbles()).toEqual(['agent: Open the PR?']);
  expect(screen.getByTestId('question-passed').textContent).toBe(t('waiting.closed'));
});

const row = (key: string, entry: object): Row => ({ key, workflowId: 't', entry: { id: key, ...entry } as Entry });

test('a later answer that comes as a message drops the question it repeats, or quotes it once other words came between', () => {
  const question = row('q1', asked([PR], undefined, { async: true }));
  const answer = row('u1', { type: 'userMessage', text: 'Open the PR?: Open it (Recommended)' });
  const talk = row('a1', { type: 'agentMessage', text: 'Meanwhile' });
  expect([...laterAnswers([question, answer]).words]).toEqual([['u1', 'Open it']]);
  expect(laterAnswers([question, talk, answer]).words.get('u1')).toBe('> Open the PR?\n\nOpen it');
  expect(laterAnswers([question, answer]).questions.has('q1')).toBe(true);
  expect(laterAnswers([row('q1', asked([PR], undefined, { async: true, state: 'open' })), answer]).words.size).toBe(0);
});
