import { act, cleanup, render } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest';
import { hand, watchKeys, withdraw } from '../screen/ready';
import { t } from '../i18n';
import { Surface } from '../voice/surface';
import type { CanvasState } from './canvas/CanvasPane';
import { WaitingDock, type WaitingCardsState } from './WaitingCards';
import type { ConfirmationEntry, QuestionEntry, SessionCard } from './types';

// invariant - what a person says is picked on a card is picked for them, and the card goes nowhere until their own press on its last
// button. A choice that is itself the answer, and a yes-or-no that may let more happen, are marked and never set.
// Rule: QAP-C37, QAP-C31, QRG-I4

vi.mock('../screen/places', () => ({ goTo: vi.fn(), listedOn: vi.fn(), addressNow: () => '/', PLACES: ['home'], hold: vi.fn(), leaveFor: vi.fn() }));

const answered = vi.fn();
const base = { sessionId: 'work', workflowId: 'w', about: 'the work', at: 1 };
const asks = (...questions: NonNullable<QuestionEntry['questions']>): SessionCard => ({ ...base, card: { type: 'question', id: 'q', no: '42', kind: 'ask', prompt: 'Which?', state: 'open', questions } });
const confirms = (more: Partial<ConfirmationEntry>): SessionCard => ({ ...base, card: { type: 'confirmation', id: 'c', no: '43', tool: 'decide', state: 'waiting', ...more } });
const options = (...labels: string[]) => labels.map((label) => ({ label }));
const stand = (card: SessionCard) => render(
  <main><WaitingDock sessionId="home" named strip={false} onAmend={vi.fn()} fileCard={() => null} canvas={{ shown: null } as unknown as CanvasState}
    state={{ cards: [card], answered: [], sending: () => answered, end: vi.fn(), issuedOf: () => undefined, taken: vi.fn(), again: vi.fn() } as unknown as WaitingCardsState} /></main>);

const surface = new Surface({ tell: vi.fn(), idle: () => true, leave: () => false, onWalk: vi.fn(), onStep: vi.fn() });
type Result = { done: boolean; marked?: boolean; sendMarked?: boolean; next: string; stands?: { open: number; questions: { picked: string[] }[] } };
const run = async (tool: string, args: Record<string, unknown>) => {
  let done: unknown;
  await act(async () => { done = (await surface.run(tool, args)).result; });
  return done as Result;
};
const pick = (choice: string, question = '') => run('work_card', { action: 'pick', choice, question });
const checked = () => [...document.querySelectorAll<HTMLInputElement>('input:checked')].map((el) => el.closest('label')?.textContent);
const marked = () => document.querySelector('[data-ready]');

beforeAll(watchKeys);
// Inside the app, whose windows are read without the server: what is sent here is an answer.
beforeEach(() => { answered.mockClear(); (window as { quringNative?: unknown }).quringNative = { asks: { read: async () => [] } }; vi.stubGlobal('fetch', vi.fn(() => new Promise(() => undefined))); surface.spokenTo(); });
afterEach(() => { withdraw(); cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

it('picks on a card that a pick by hand would send, changes it and takes it off, and sends none of them', async () => {
  stand(asks({ header: 'Do', question: 'Register it?', options: options('Register', 'Do not register') }));
  expect(await pick('Register')).toMatchObject({ done: true, sendMarked: true, stands: { open: 0, questions: [{ picked: ['Register'] }] } });
  expect(marked()?.textContent).toBe(t('part.askQuestion.submit'));
  expect(document.activeElement).toBe(document.body);
  expect(await pick('Do not register')).toMatchObject({ done: true, stands: { questions: [{ picked: ['Do not register'] }] } });
  expect(await run('work_card', { action: 'unpick', choice: 'Do not register' })).toMatchObject({ done: true, stands: { open: 1, questions: [{ picked: [] }] } });
  expect(marked()).toBeNull();
  expect(checked()).toEqual([]);
  expect(answered).not.toHaveBeenCalled();
  expect(fetch).not.toHaveBeenCalled();
});

it('finds the question that is meant among several, tells what is left, and marks the button that sends once nothing is', async () => {
  stand(asks({ header: 'Menu', question: 'Register the menu?', options: options('Yes', 'No') }, { header: 'Parts', question: 'Which parts?', multiSelect: true, options: options('Login', 'Payment', 'Search') }));
  expect(await pick('Yes', '1')).toMatchObject({ done: true, sendMarked: false, stands: { open: 1 }, next: expect.stringContaining('1 of 2') });
  await pick('Login', 'parts');
  expect(await pick('Search', '2')).toMatchObject({ sendMarked: true, stands: { open: 0, questions: [{ picked: ['Yes'] }, { picked: ['Login', 'Search'] }] } });
  expect(await run('work_card', { action: 'unpick', choice: 'Login' })).toMatchObject({ stands: { questions: [{}, { picked: ['Search'] }] } });
  expect(await run('work_card', { action: 'show', question: 'previous' })).toMatchObject({ done: true, question: { no: 1, picked: ['Yes'] } });
  expect(await run('work_card', { action: 'show', question: 'previous' })).toMatchObject({ done: false });
  expect(answered).not.toHaveBeenCalled();
});

it('picks none when several questions have the choice, when none has it, and on words that are long past', async () => {
  stand(asks({ header: 'A', question: 'First?', options: options('Yes', 'No') }, { header: 'B', question: 'Second?', options: options('Yes', 'No') }));
  expect(await pick('Yes')).toMatchObject({ done: false, found: [{ question: 1 }, { question: 2 }] });
  expect(await pick('not Yes', '1')).toMatchObject({ done: false });
  const now = performance.now();
  vi.spyOn(performance, 'now').mockReturnValue(now + 120_000);
  expect(await pick('Yes', '1')).toMatchObject({ done: false });
  expect(checked()).toEqual([]);
});

it('on a confirmation picks what is picked before the last press, and only marks what is the answer or a yes-or-no', async () => {
  vi.spyOn(hand, 'made').mockReturnValue(false);
  const of = (title: string, ...titles: string[]) => ({ type: 'string' as const, title, oneOf: titles.map((one) => ({ const: one, title: one })) });
  stand(confirms({ form: { required: ['when', 'why'], properties: { when: of('When', 'Today', 'Tomorrow'), where: of('Where', 'Inside', 'Outside'), why: { type: 'string', title: 'Why' }, always: { type: 'boolean', title: 'Always allow' } } } }));
  expect(await pick('tomorrow')).toMatchObject({ done: true, sendMarked: false, stands: { open: 0, empty: ['Why'], questions: [{ picked: ['Tomorrow'] }, { optional: true }] } });
  expect(await pick('Always allow')).toMatchObject({ marked: true });
  expect(marked()).toHaveProperty('checked', false);
  cleanup();
  stand(confirms({ form: { required: ['decision'], properties: { decision: of('Decision', 'Merge', 'Fix', 'Fix & Push') } } }));
  surface.spokenTo();
  expect(await pick('fix and push')).toMatchObject({ marked: true });
  expect(marked()?.textContent).toBe('Fix & Push');
  expect(fetch).not.toHaveBeenCalled();
});
