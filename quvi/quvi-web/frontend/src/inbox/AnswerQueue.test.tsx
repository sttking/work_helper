import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../App';
import { navigate } from '../shell/router';
import { setTheme } from '../theme';
import { setTimePrefs } from '../time';
import { door, question, resetDoor, stubFetch } from './testDoor';

// invariant — the queue of open Questions is stepped one card at a time with web_quvi's keys, a write is asked of the person
// before anything is written, and a person who rejects it writes nothing and the card stays answerable. A person without the
// answer handle gets the questions listed, not stepped through.
// Rule: ISS-I10

beforeEach(() => {
  resetDoor();
  setTheme('light');
  setTimePrefs({ timeDisplay: 'absolute', clock: '24h' });
  window.history.replaceState(null, '', '/admin/inbox/answer');
  stubFetch();
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const card = () => screen.getByTestId('iq-card');
const press = (key: string, init: KeyboardEventInit = {}) => fireEvent.keyDown(document.body, { key, ...init });
// The kernel's dialog leaves the page a moment after the click — a key pressed before that belongs to it, so wait it out.
const decide = async (name: string) => {
  fireEvent.click(await within(await screen.findByRole('alertdialog')).findByRole('button', { name }));
  await waitFor(() => expect(document.querySelector('.confirm-dialog')).toBeNull());
};
const approve = () => decide('Approve');
const reject = () => decide('Reject');
const footer = (modal: HTMLElement, name: string) => within(modal.querySelector('.modal__footer') as HTMLElement).getByRole('button', { name });
const counter = () => document.querySelector('.admin-page-header__right')?.textContent;

// The keys are listened for from an effect that runs after the first card is drawn — let it settle before pressing one.
async function ready() {
  await screen.findByTestId('iq-card');
  await act(async () => {});
}

async function open(...ids: number[]) {
  door.issues = ids.map((id) => question(id));
  render(<App />);
  await ready();
}

test('the queue reads open Questions oldest first, 50 at a time, and shows one card with its progress', async () => {
  await open(7, 8, 9);
  expect(door.calls[0]).toEqual({ server: 'quvi-data', name: 'ListOpenQuestions', arguments: { page: 0, size: 50 } });
  expect(card().textContent).toContain('What does S mean in 7?');
  expect(card().textContent).toContain('Status code');
  expect(card().textContent).toContain('ORDERS.STATUS');
  expect(counter()).toBe('#7 · 1 / 3');
  expect(document.querySelectorAll('.iq-progress__dot')).toHaveLength(3);
  expect(document.querySelector('.iq-progress__dot--now')?.getAttribute('data-issue-id')).toBe('7');
  expect(screen.getByText('3 open questions')).toBeTruthy();
  // The evidence is folded away and carries the SQL and the result rows.
  const evidence = card().querySelector('details.iq-evidence') as HTMLDetailsElement;
  expect(evidence.open).toBe(false);
  expect(evidence.textContent).toContain('SELECT status');
  expect(evidence.textContent).toContain('S');
  expect(screen.getByText('1–4 pick · T free answer · Enter answer (Ctrl+Enter inside the free answer) · S skip')).toBeTruthy();
});

test('keys 1–4 pick (the same key again undoes a single pick), T goes to the free answer, S skips', async () => {
  await open(7, 8);
  const picked = () => [...card().querySelectorAll<HTMLInputElement>('.choice-list__input')].map((i) => i.checked);
  press('2');
  expect(picked()).toEqual([false, true, false]);
  press('1');
  expect(picked()).toEqual([true, false, false]);
  press('1');
  expect(picked()).toEqual([false, false, false]);
  // Only an option with a key chip answers its key: a 4th key on three options does nothing.
  press('4');
  expect(picked()).toEqual([false, false, false]);
  press('t');
  expect(document.activeElement).toBe(card().querySelector('textarea'));
  // Typing a letter in the free answer is typing, not a key.
  fireEvent.keyDown(document.activeElement as Element, { key: 's' });
  expect(counter()).toBe('#7 · 1 / 2');
  (document.activeElement as HTMLElement).blur();
  press('s');
  expect(counter()).toBe('#8 · 2 / 2');
  expect(document.querySelector('.iq-progress__dot--skipped')?.getAttribute('data-issue-id')).toBe('7');
  expect(door.written).toEqual([]);
});

test('a several-pick question takes checkboxes and the number keys toggle each', async () => {
  door.issues = [question(7, {}, { multiSelect: true })];
  render(<App />);
  await ready();
  expect(card().querySelectorAll('input[type="checkbox"]')).toHaveLength(3);
  expect(card().textContent).toContain('Pick all that apply');
  press('1');
  press('3');
  press('1');
  expect([...card().querySelectorAll<HTMLInputElement>('.choice-list__input')].map((i) => i.checked)).toEqual([false, false, true]);
});

test('nothing is answered until something is picked or written, and Enter answers — in the free answer it takes Ctrl+Enter', async () => {
  await open(7);
  const answer = screen.getByRole('button', { name: 'Answer' }) as HTMLButtonElement;
  expect(answer.disabled).toBe(true);
  press('Enter');
  expect(door.calls.filter((c) => c.name === 'AnswerQuestion')).toHaveLength(0);

  fireEvent.change(card().querySelector('textarea') as HTMLTextAreaElement, { target: { value: 'Shipped, mostly' } });
  expect(answer.disabled).toBe(false);
  // A plain Enter in the textarea is a line break.
  fireEvent.keyDown(card().querySelector('textarea') as HTMLTextAreaElement, { key: 'Enter' });
  expect(door.calls.filter((c) => c.name === 'AnswerQuestion')).toHaveLength(0);
  fireEvent.keyDown(card().querySelector('textarea') as HTMLTextAreaElement, { key: 'Enter', ctrlKey: true });
  await approve();
  await waitFor(() => expect(door.written).toHaveLength(1));
});

test('answering asks the person first and sends the picked labels, the free answer and the Branch', async () => {
  door.branches = [
    { versionId: 31, name: 'my-answers', createdBy: 'ada', createdByName: 'Ada', mine: true },
    { versionId: 32, name: 'fix-status', createdBy: 'bo', createdByName: 'Bo', mine: false },
  ];
  await open(7, 8);
  const select = card().querySelector('select') as HTMLSelectElement;
  expect([...select.options].map((o) => o.textContent)).toEqual(['None chosen', 'My answer Branch · my-answers', 'fix-status · Bo']);
  press('1');
  fireEvent.change(card().querySelector('textarea') as HTMLTextAreaElement, { target: { value: 'and returns' } });
  fireEvent.change(select, { target: { value: '32' } });
  fireEvent.click(screen.getByRole('button', { name: 'Answer' }));

  // quvi's own question is on the kernel's dialog, and nothing has been written while it is open.
  const dialog = await screen.findByRole('alertdialog');
  expect(dialog.textContent).toContain('quvi asks: AnswerQuestion #7?');
  expect(door.written).toEqual([]);
  await approve();

  await waitFor(() => expect(counter()).toBe('#8 · 2 / 2'));
  expect(door.written).toEqual([{ name: 'AnswerQuestion', args: { id: 7, labels: ['Shipped'], text: 'and returns', branchVersionId: 32 } }]);
  expect(document.querySelector('.iq-progress__dot--answered')?.getAttribute('data-issue-id')).toBe('7');
});

test('without a free answer or a chosen Branch the answer carries only the labels', async () => {
  await open(7);
  press('2');
  press('Enter');
  await approve();
  await waitFor(() => expect(door.written).toHaveLength(1));
  expect(door.written[0].args).toEqual({ id: 7, labels: ['Stocked'] });
});

test('a person who rejects the confirmation writes nothing, sees no error, and the card stays answerable', async () => {
  await open(7, 8);
  press('1');
  fireEvent.click(screen.getByRole('button', { name: 'Answer' }));
  await reject();
  await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
  expect(door.written).toEqual([]);
  expect(document.querySelector('.toast--error')).toBeNull();
  expect(counter()).toBe('#7 · 1 / 2');
  expect((card().querySelector('.choice-list__input') as HTMLInputElement).checked).toBe(true);
  // The same card can still be answered.
  fireEvent.click(screen.getByRole('button', { name: 'Answer' }));
  await approve();
  await waitFor(() => expect(door.written).toHaveLength(1));
});

test("quvi's refusal of an answer is shown in its own words and the card stays", async () => {
  door.refused = { AnswerQuestion: 'This question was already answered.' };
  await open(7);
  press('1');
  fireEvent.click(screen.getByRole('button', { name: 'Answer' }));
  expect(await screen.findByText('Could not answer: This question was already answered.')).toBeTruthy();
  expect(counter()).toBe('#7 · 1 / 1');
});

test('the done summary lists how each was settled, and "back to skipped" brings the skipped ones back', async () => {
  await open(7, 8, 9);
  press('s');
  press('2');
  press('Enter');
  await approve();
  await waitFor(() => expect(counter()).toBe('#9 · 3 / 3'));
  press('s');
  const done = await screen.findByTestId('iq-done');
  expect(done.textContent).toContain('All done');
  expect(done.textContent).toContain('1 answered · 0 handed over · 0 wrong · 2 skipped');
  expect([...done.querySelectorAll('li')].map((li) => li.textContent)).toEqual([
    'Skipped #7Question title 7', 'Answered #8Question title 8', 'Skipped #9Question title 9',
  ]);
  expect((done.querySelector('li a') as HTMLAnchorElement).getAttribute('href')).toBe('/admin/inbox/7');
  expect(document.querySelector('.iq-done__title')?.nextElementSibling?.classList.contains('info-tip')).toBe(true);

  fireEvent.click(screen.getByRole('button', { name: 'Back to skipped questions' }));
  expect(counter()).toBe('#7 · 1 / 3');
  expect(screen.queryByTestId('iq-done')).toBeNull();
});

test('a list longer than the batch says how many are loaded of how many there are', async () => {
  door.total = 120;
  await open(7);
  expect(screen.getByText('Loaded the 1 opened first (120 in all). Open this page again after answering them to continue.')).toBeTruthy();
  expect(screen.getByText('120 open questions')).toBeTruthy();
});

test('no open question is an empty state, not a card', async () => {
  door.issues = [];
  render(<App />);
  expect(await screen.findByText('No questions are waiting for an answer.')).toBeTruthy();
  expect(screen.queryByTestId('iq-card')).toBeNull();
  expect(screen.queryByText(/1–4 pick/)).toBeNull();
});

test('a reader without the answer handle gets every question listed — no dots, no keys, no answer box', async () => {
  door.canAnswer = false;
  door.issues = [question(7), question(8)];
  render(<App />);
  await screen.findByText('What does S mean in 7?');
  expect(screen.getByText('What does S mean in 8?')).toBeTruthy();
  expect([...document.querySelectorAll('.iq-options')].map((ul) => [...ul.children].map((li) => li.textContent)))
    .toEqual([['ShippedLeft the warehouse', 'Stocked', 'Cancelled'], ['ShippedLeft the warehouse', 'Stocked', 'Cancelled']]);
  expect(document.querySelector('.iq-progress')).toBeNull();
  expect(document.querySelector('form.iq-answer')).toBeNull();
  expect(screen.queryByText(/1–4 pick/)).toBeNull();
  expect(door.calls.map((c) => c.name)).not.toContain('ListAnswerBranches');
  press('1');
  expect(door.written).toEqual([]);
});

test('a deployment without the screen tools says so plainly instead of failing', async () => {
  door.open = false;
  render(<App />);
  expect(await screen.findByText('This deployment has no Inbox question screens.')).toBeTruthy();
});

test('a Question opened by Survey names Survey, not its execution account', async () => {
  door.issues = [question(7, { createdBy: 'svc-run', createdByName: null }, { source: 'SURVEY' })];
  render(<App />);
  await screen.findByTestId('iq-card');
  expect(document.querySelector('.iq-card__meta')?.textContent).toContain('Survey');
  expect(document.querySelector('.iq-card__meta')?.textContent).not.toContain('svc-run');
});

// ── Hand to someone who knows ────────────────────────────────────────────────────────────

const openForward = async () => {
  door.people = [{ userId: 'bo', name: 'Bo' }, { userId: 'cy', name: 'cy' }];
  await open(7, 8);
  fireEvent.click(screen.getByRole('button', { name: 'Hand to someone who knows' }));
  return screen.findByRole('dialog');
};

test('handing over asks for a person, then the person is asked, and the card is settled as handed over', async () => {
  const modal = await openForward();
  expect(door.calls.find((c) => c.name === 'ListIssueAssignees')?.arguments).toEqual({ issueId: 7 });
  expect([...within(modal).getAllByRole('option')].map((o) => o.textContent)).toEqual(['Choose a person', 'Bo (bo)', 'cy']);
  // The person to hand to is required — nothing is sent without one.
  fireEvent.click(footer(modal, 'Hand over'));
  expect(within(modal).getByText('Choose who to pass it to.')).toBeTruthy();
  expect(door.calls.filter((c) => c.name === 'ForwardQuestion')).toHaveLength(0);

  fireEvent.change(within(modal).getByRole('combobox'), { target: { value: 'bo' } });
  fireEvent.change(within(modal).getByRole('textbox'), { target: { value: 'knows the sales tables' } });
  fireEvent.click(footer(modal, 'Hand over'));
  await approve();
  await waitFor(() => expect(counter()).toBe('#8 · 2 / 2'));
  expect(door.written).toEqual([{ name: 'ForwardQuestion', args: { id: 7, assigneeId: 'bo', note: 'knows the sales tables' } }]);
  expect(document.querySelector('.iq-progress__dot--forwarded')?.getAttribute('data-issue-id')).toBe('7');
});

test('only the remark failing still counts as handed over: the modal says so and closing it settles the card', async () => {
  door.answers = { ForwardQuestion: { noteFailed: 'comment refused' } };
  const modal = await openForward();
  fireEvent.change(within(modal).getByRole('combobox'), { target: { value: 'bo' } });
  fireEvent.change(within(modal).getByRole('textbox'), { target: { value: 'a remark' } });
  fireEvent.click(footer(modal, 'Hand over'));
  await approve();
  expect(await within(modal).findByText('Handed over, but the remark was not left as a comment: comment refused')).toBeTruthy();
  // Still on the card until the modal is closed, and the hand-over is never sent a second time.
  expect(counter()).toBe('#7 · 1 / 2');
  fireEvent.click(footer(modal, 'Close'));
  await waitFor(() => expect(counter()).toBe('#8 · 2 / 2'));
  expect(door.written).toHaveLength(1);
  expect(document.querySelector('.iq-progress__dot--forwarded')).not.toBeNull();
});

test('a hand-over quvi refuses is reported in the modal and the card stays pending; cancelling leaves it as it was', async () => {
  door.refused = { ForwardQuestion: 'No access to that Universe.' };
  const modal = await openForward();
  fireEvent.change(within(modal).getByRole('combobox'), { target: { value: 'bo' } });
  fireEvent.click(footer(modal, 'Hand over'));
  expect(await within(modal).findByText('Could not answer: No access to that Universe.')).toBeTruthy();
  fireEvent.click(footer(modal, 'Cancel'));
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(counter()).toBe('#7 · 1 / 2');
  expect(door.written).toEqual([]);
});

test('a rejected confirmation keeps the hand-over modal open and writes nothing', async () => {
  const modal = await openForward();
  fireEvent.change(within(modal).getByRole('combobox'), { target: { value: 'bo' } });
  fireEvent.click(footer(modal, 'Hand over'));
  await reject();
  await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
  expect(screen.getByRole('dialog')).toBeTruthy();
  expect(door.written).toEqual([]);
});

// ── The question is wrong ────────────────────────────────────────────────────────────────

test('a wrong question needs its reason, is asked, and is settled as wrong', async () => {
  await open(7, 8);
  fireEvent.click(screen.getByRole('button', { name: 'The question is wrong' }));
  const modal = await screen.findByRole('dialog');
  fireEvent.click(footer(modal, 'Close'));
  expect(within(modal).getByText('Write what is wrong with it.')).toBeTruthy();
  expect(door.calls.filter((c) => c.name === 'CloseWrongQuestion')).toHaveLength(0);

  fireEvent.change(within(modal).getByRole('textbox'), { target: { value: '  S is not a status  ' } });
  fireEvent.click(footer(modal, 'Close'));
  await approve();
  await waitFor(() => expect(counter()).toBe('#8 · 2 / 2'));
  expect(door.written).toEqual([{ name: 'CloseWrongQuestion', args: { id: 7, reason: 'S is not a status' } }]);
  expect(document.querySelector('.iq-progress__dot--wrong')).not.toBeNull();
});

// ── Leaving with an answer not sent ─────────────────────────────────────────────────────────

test('leaving with a pick or a word not sent asks first, from the first character; a sent card does not', async () => {
  await open(7, 8);
  // Nothing to lose: the move happens at once.
  act(() => navigate('/settings'));
  expect(window.location.pathname).toBe('/settings');
  cleanup();

  window.history.replaceState(null, '', '/admin/inbox/answer');
  render(<App />);
  await screen.findByTestId('iq-card');
  fireEvent.change(card().querySelector('textarea') as HTMLTextAreaElement, { target: { value: 'a' } });
  act(() => navigate('/settings'));
  const ask = await screen.findByRole('alertdialog');
  expect(ask.textContent).toContain('Unsaved changes in the answer to question #7 will be lost.');
  fireEvent.click(within(ask).getByRole('button', { name: 'Stay' }));
  await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
  expect(window.location.pathname).toBe('/admin/inbox/answer');

  // The browser's own prompt guards a reload too.
  const unload = new Event('beforeunload', { cancelable: true });
  window.dispatchEvent(unload);
  expect(unload.defaultPrevented).toBe(true);

  // Sent, the card is no longer something to lose.
  fireEvent.click(screen.getByRole('button', { name: 'Answer' }));
  await approve();
  await waitFor(() => expect(counter()).toBe('#8 · 2 / 2'));
  const again = new Event('beforeunload', { cancelable: true });
  window.dispatchEvent(again);
  expect(again.defaultPrevented).toBe(false);
  act(() => navigate('/settings'));
  expect(window.location.pathname).toBe('/settings');
});

test('a skipped card keeps what was written on it as something to lose', async () => {
  await open(7, 8);
  fireEvent.change(card().querySelector('textarea') as HTMLTextAreaElement, { target: { value: 'later' } });
  fireEvent.click(screen.getByRole('button', { name: 'Skip' }));
  act(() => navigate('/settings'));
  expect((await screen.findByRole('alertdialog')).textContent).toContain('#7');
});
