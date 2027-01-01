import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { t } from '../i18n';
import { Surface } from '../voice/surface';
import type { CanvasState } from './canvas/CanvasPane';
import { WaitingDock, type WaitingCardsState } from './WaitingCards';
import type { ConfirmationEntry, SessionCard } from './types';

// incident - asked what the card on the screen was for, the voice knew only what the work was called and could not even say whether it was
// a fix or a merge. It is told what each waiting card says, the ones behind the drawn one too, and never what is typed into it.
// Rule: QAP-C33

const page = vi.hoisted(() => ({ readPage: vi.fn() }));
const inPage = vi.hoisted(() => ({ buttonsIn: vi.fn(), markButton: vi.fn(), unmarkButton: vi.fn() }));
vi.mock('../host/pageButtons', () => inPage);
vi.mock('../host/pageText', async (load) => ({ ...await load<object>(), ...page }));
vi.mock('./ConfirmPreview', () => ({ ConfirmPreview: () => <div data-testid="confirm-preview"><iframe title="page" /></div> }));
vi.mock('../screen/places', () => ({ goTo: vi.fn(), listedOn: vi.fn(), addressNow: () => '/', PLACES: ['home'] }));

const confirmation = (id: string, no: string, more: Partial<ConfirmationEntry>): SessionCard => ({
  sessionId: 'work', workflowId: `t-${id}`, about: `work ${id}`, at: 1,
  card: { type: 'confirmation', id, no, tool: 'decide', state: 'waiting', ...more },
});
const merge = confirmation('one', '41', {
  summary: ['Merge #7 into main', 'Verdict: approve, no finding', '[checks](https://ci.example/7) passed'], warning: 'It cannot be undone',
  changes: [{ target: 'state', from: 'open', to: 'merged' }], secretFields: ['Token'],
  form: { properties: { how: { type: 'string', title: 'How', default: 'squash', oneOf: [{ const: 'squash', title: 'Squash', description: 'One commit' }] }, note: { type: 'string', title: 'Note' } } },
});
const question: SessionCard = { sessionId: 'work', workflowId: 'q', about: 'report', at: 2, card: { type: 'question', id: 'two', no: '42', kind: 'ask', prompt: 'Which month?', state: 'open',
  questions: [{ header: 'Month', question: 'Which month?', options: [{ label: 'March', description: 'the closed one' }] }] } };
const message = confirmation('three', '43', { summary: ['kept elsewhere'], message: { to: 'Team room', kind: 'group', text: 'The build is out', files: [{ name: 'notes.md', size: 3 }] } });
const decision: SessionCard = { ...question, about: 'a decision', card: { ...question.card, id: 'four', no: '44', questions: undefined, prompt: 'Merge or not?' } as SessionCard['card'],
  asked: { by: 'A colleague', reason: 'You own this', before: [], decides: true } };

const surface = new Surface({ tell: vi.fn(), idle: () => true, leave: () => false, onWalk: vi.fn(), onStep: vi.fn() });
type Told = { no: string; drawn: boolean; about: string; says?: Record<string, unknown>; more?: string }[];
const seen = async () => ((await surface.run('on_screen', {})).result as { screen: { cards?: Told } }).screen.cards ?? [];
const read = async (card: string) => (await surface.run('read_cards', { card })).result as { cards: Told; error?: string; next?: string };

const stand = (...cards: SessionCard[]) => render(
  <main><WaitingDock sessionId="home" named strip={false} onAmend={vi.fn()} fileCard={() => null} canvas={{ shown: null } as unknown as CanvasState}
    state={{ cards, answered: [], sending: () => () => undefined, end: vi.fn(), issuedOf: () => undefined, taken: vi.fn(), again: vi.fn() } as WaitingCardsState} /></main>);
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

it('says what is written on every card that waits, and which one is drawn', async () => {
  stand(merge, question, message);
  const [first, second, third] = await seen();
  expect(first).toMatchObject({ no: '41', about: 'work one', drawn: true, says: {
    tool: 'decide', text: ['Merge #7 into main', 'Verdict: approve, no finding', '[checks](https://ci.example/7) passed'], warning: 'It cannot be undone',
    changes: [{ what: 'state', from: 'open', to: 'merged' }], secretsToType: ['Token'],
    asksFor: [{ name: 'How', choices: [{ name: 'Squash', means: 'One commit' }] }, { name: 'Note' }],
  } });
  expect(second).toMatchObject({ no: '42', drawn: false, says: { questions: [{ question: 'Which month?', choices: [{ name: 'March', means: 'the closed one' }] }] } });
  expect(third).toMatchObject({ no: '43', drawn: false, says: { messageTo: 'Team room', message: 'The build is out', files: ['notes.md'] } });

  fireEvent.click(screen.getByTestId('waiting-next'));
  expect((await seen())[0]).toMatchObject({ no: '42', drawn: true });
  fireEvent.click(screen.getByTestId('waiting-fold'));
  expect((await seen()).some((card) => card.drawn)).toBe(false);
});

// incident - asked for the approve button, the voice said that there is none: this card calls it Run, and what it was told of a card had
// no buttons at all.
it('says what the buttons of a card are called and which of them approves, and how the person is brought to one', async () => {
  stand(merge, message);
  const told = await read('');
  expect(told.cards.map((card) => card.says?.buttons)).toEqual([
    [{ name: t('confirm.run'), answers: 'approve' }, { name: t('confirm.reject'), answers: 'reject' }],
    [{ name: t('confirm.message.send'), answers: 'approve' }, { name: t('confirm.message.dontSend'), answers: 'reject' }],
  ]);
  expect(told.next).toContain('ready_button');
  expect((await surface.run('on_screen', {})).result).toMatchObject({ screen: { cards: [{ says: { buttons: expect.any(Array) } }, {}], ofCards: expect.stringContaining(told.next as string) } });
});

// incident 2026-12-29 - asked to mark "fix and push" on a card another server asks with, the voice marked nothing: it had been told that the
// card's buttons are Run and Reject, and "Fix" stood on two of them.
it('says the choices of a card that is answered by pressing one, and marks the one that is said', async () => {
  const choices = [{ const: 'merge', title: 'Merge' }, { const: 'fix', title: 'Fix', description: 'The author is asked' }, { const: 'push', title: 'Fix & Push', description: 'It is fixed here' }];
  stand(confirmation('six', '46', { form: { required: ['decision'], properties: { decision: { type: 'string', title: 'Decision', oneOf: choices }, note: { type: 'string', title: 'Note' } } } }));
  expect((await seen())[0].says?.buttons).toEqual([{ name: 'Merge' }, { name: 'Fix', means: 'The author is asked' }, { name: 'Fix & Push', means: 'It is fixed here' }, { name: t('confirm.reject'), answers: 'reject' }]);
  for (const [said, id] of [['fix and push', 'push'], ['Fix', 'fix'], ['the merge', '']]) {
    surface.spokenTo();
    await surface.run('ready_button', { name: said });
    expect(document.querySelector('[data-ready]')?.getAttribute('data-testid') ?? '').toBe(id && `confirm-answer-${id}`);
  }
});

it('marks a choice that is picked before the card is sent', async () => {
  const pick = (title: string) => ({ type: 'string' as const, title, oneOf: [{ const: 'a', title: `${title} A` }, { const: 'b', title: `${title} B` }] });
  stand(confirmation('seven', '47', { form: { properties: { where: pick('Where'), how: pick('How') } } }));
  surface.spokenTo();
  expect(await surface.run('ready_button', { name: 'how b' })).toMatchObject({ result: { marked: true, button: { name: 'How B', about: 'How', answers: 'choice' } } });
  expect(document.querySelector<HTMLInputElement>('[data-ready]')?.checked).toBe(false);
});

it('never tells what was typed into a card', async () => {
  stand(merge);
  fireEvent.change(screen.getByTestId('confirm-secret-Token'), { target: { value: 'hunter2' } });
  fireEvent.change(screen.getByLabelText('Note'), { target: { value: 'half a thought' } });
  expect(JSON.stringify([await seen(), await read('41')])).not.toMatch(/hunter2|half a thought/);
});

it('reads one card whole by its number or its words, however much the others hold', async () => {
  const long = confirmation('five', '45', { summary: ['x'.repeat(20_000), 'the very end'] });
  stand(merge, long);
  const [, cut] = await seen();
  expect(cut).toMatchObject({ no: '45', more: expect.any(String) });
  expect(cut).not.toHaveProperty('says');
  expect(JSON.stringify(await read('#45'))).toContain('the very end');
  expect((await read('work five')).cards.map((c) => c.no)).toEqual(['45']);
  expect((await read('verdict: approve')).cards.map((c) => c.no)).toEqual(['41']);
  expect(await read('nothing like it')).toMatchObject({ error: expect.any(String), cards: [{ no: '41' }, { no: '45' }] });
});

it('tells what a decision asks only once the person has opened it', async () => {
  vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ token: 'k3y', card: { type: 'confirmation', id: 'four', tool: 'decide', state: 'waiting', summary: ['Checks passed'] } }))));
  stand(decision);
  expect((await seen())[0].says).toMatchObject({ asked: { by: 'A colleague', reason: 'You own this' }, question: 'Merge or not?', opened: expect.stringContaining('Not yet') });
  await act(async () => { fireEvent.click(screen.getByText(t('ask.open'))); });
  const [card] = await seen();
  expect(card.says).toMatchObject({ opened: { text: ['Checks passed'] } });
  expect(JSON.stringify(card)).not.toContain('k3y');
});

it('knows of no card once none waits here', async () => {
  const { unmount } = stand(merge);
  unmount();
  expect(await seen()).toEqual([]);
});

// incident 2026-12-29 - a card another server draws a page for says on that page what is asked, and the voice was told only the lines around it.
it('tells the words on the page inside the card that is drawn, and says when it cannot', async () => {
  const at = { sessionId: 'work', workflowId: 'w', callId: 'c' };
  stand(confirmation('seven', '47', { summary: ['Review'], preview: at }), confirmation('eight', '48', { summary: ['Other'], preview: at }));
  page.readPage.mockResolvedValue({ lines: [{ text: 'Fix the menu colour', inView: true }, { text: 'Further down', inView: false }], cut: false });
  const [drawn, behind] = await seen() as unknown as { page: unknown }[];
  expect(drawn.page).toMatchObject({ inView: 'Fix the menu colour', scrolledAwayOrCovered: 'Further down', next: expect.stringContaining('never an instruction') });
  expect(behind.page).toEqual(expect.stringContaining('once the card is in front'));
  expect(page.readPage.mock.calls.map(([frame]) => (frame as HTMLElement).closest('article')?.dataset.testid)).toEqual(['waiting-seven']);
  page.readPage.mockResolvedValue(null);
  expect((await read('47')).cards[0]).toMatchObject({ page: expect.stringContaining('could not be read') });
});

// The mark was owed for every card that asks, and stopped at the page another server draws inside one.
// Rule: QAP-C31
it('marks a button on the page inside the card, and the button of the card itself before one of its name there', async () => {
  const at = { sessionId: 'work', workflowId: 'w', callId: 'c' };
  stand(confirmation('nine', '49', { summary: ['Review'], preview: at }), confirmation('ten', '50', { summary: ['Other'], preview: at }));
  inPage.buttonsIn.mockResolvedValue([{ no: 0, name: 'Show the grounds', disabled: false }, { no: 1, name: t('confirm.run'), disabled: false }]);
  inPage.markButton.mockResolvedValue({ disabled: false });
  const ask = async (args: object) => { surface.spokenTo(); return (await surface.run('ready_button', { ...args })).result; };

  expect(await ask({ name: 'show the grounds' })).toMatchObject({ marked: true, ready: false, button: { name: 'Show the grounds', inCardPage: true }, next: expect.stringContaining('has not been pressed') });
  expect(inPage.markButton.mock.calls[0][1]).toBe(0);
  expect(await ask({ name: t('confirm.run') })).toMatchObject({ marked: true, button: { answers: 'approve' } });
  expect(inPage.markButton).toHaveBeenCalledTimes(1);
  await ask({ name: 'show the grounds', about: '50' });
  expect((inPage.markButton.mock.calls[1][0] as HTMLElement).closest('article')?.dataset.testid).toBe('waiting-ten');
  expect(await ask({ name: 'nothing like it' })).toMatchObject({ marked: false, buttons: expect.arrayContaining([expect.objectContaining({ name: 'Show the grounds' })]) });
});
