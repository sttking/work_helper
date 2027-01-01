import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../App';
import { navigate } from '../shell/router';
import { setTheme } from '../theme';
import { setTimePrefs } from '../time';
import { door, question, resetDoor, stubFetch } from './testDoor';

// invariant — one Issue at /admin/inbox/<id> is drawn in full when it is a Question (the question and its evidence, the box to
// answer it for a person who may, the answer received with the agent's Trace and Branch, the closing reason, the timeline) and
// any other kind opens a conversation that reads it; its options are read even where nobody may answer; a refusal is shown in quvi's own words.
// Rule: ISS-I11, ISS-C14

beforeEach(() => {
  resetDoor();
  setTheme('light');
  setTimePrefs({ timeDisplay: 'absolute', clock: '24h' });
  stubFetch();
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const at = (id: number) => window.history.replaceState(null, '', `/admin/inbox/${id}`);
const main = () => document.querySelector('.issue-detail__main') as HTMLElement;
const optionsToRead = () => [...main().querySelectorAll('.iq-options > li')].map((li) => li.textContent);
const side = () => document.querySelector('.issue-detail__side') as HTMLElement;

async function show(issue: Record<string, unknown>) {
  door.issues = [issue];
  at(Number(issue.id));
  render(<App />);
  await screen.findByTestId('inbox-issue');
  await screen.findByRole('heading', { level: 1 });
}

test('an open Question is drawn whole: header, opener, the question with its evidence, the answer box and the side facts', async () => {
  door.branches = [{ versionId: 31, name: 'my-answers', createdBy: 'ada', createdByName: 'Ada', mine: true }];
  await show(question(7, {
    events: [{ id: 1, type: 'CREATED', actorId: 'agent1', actorName: 'Agent', viaAgent: true, detail: 'question:QUVI_BOT:run1', createdAt: '2026-12-01T09:00:00' }],
  }));
  expect(door.calls[0]).toEqual({ server: 'quvi-data', name: 'GetIssue', arguments: { id: 7 } });
  expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('#7Question title 7');
  expect(document.querySelector('.admin-page-header .status-badge')?.textContent).toBe('Open');
  expect(document.querySelector('.issue-detail__sub')?.textContent).toContain('Agent opened this on');
  expect(main().textContent).toContain('What does S mean in 7?');
  expect(main().textContent).toContain('S is the most common value');
  expect(main().querySelector('details.iq-evidence')?.textContent).toContain('SELECT status');
  // The box to answer is the queue's, without its triage: here the assignee and Close do that.
  expect(main().querySelector('form.iq-answer')).not.toBeNull();
  // The options stand once: the box to answer carries them.
  expect(optionsToRead()).toEqual([]);
  expect(within(main()).queryByRole('button', { name: 'Skip' })).toBeNull();
  expect(within(main()).queryByRole('button', { name: 'Hand to someone who knows' })).toBeNull();
  expect(within(main()).getByRole('option', { name: 'My answer Branch · my-answers' })).toBeTruthy();
  expect(side().textContent).toContain('Unassigned');
  expect(side().textContent).toContain('Semantic Layer');
  expect(main().textContent).toContain('asked this');
  expect(main().querySelector('.issue-event strong')?.textContent).toBe('Agent');
  expect(main().querySelector('.issue-event .pill')?.textContent).toBe('via the agent');
});

test('answering from the Issue asks the person, writes the answer, and draws the answer received', async () => {
  await show(question(7));
  fireEvent.click(within(main()).getAllByRole('radio')[0]);
  fireEvent.click(within(main()).getByRole('button', { name: 'Answer' }));
  const dialog = await screen.findByRole('alertdialog');
  expect(door.written).toEqual([]);
  door.issues = [question(7, {
    state: 'CLOSED', closeReason: 'COMPLETED',
    events: [{ id: 2, type: 'ANSWERED', actorId: 'ada', actorName: 'Ada', detail: 'Shipped', body: null, createdAt: '2026-12-02T10:00:00' }],
  }, { answer: { labels: ['Shipped'], text: 'yes', answeredBy: 'Ada', answeredAt: '2026-12-02T10:00:00', branchVersionId: 31, workflowId: null } })];
  fireEvent.click(within(dialog).getByRole('button', { name: 'Approve' }));
  await waitFor(() => expect(main().querySelector('.iq-answered')).not.toBeNull());
  expect(door.written).toEqual([{ name: 'AnswerQuestion', args: { id: 7, labels: ['Shipped'] } }]);
  expect(main().querySelector('form.iq-answer')).toBeNull();
  expect(main().querySelector('.iq-answered__who')?.textContent).toContain('Ada answered on');
  const run = main().querySelector('.iq-answered__run') as HTMLElement;
  expect(run.textContent).toContain('This answer is recorded only');
  expect(run.textContent).toContain('Branch #31');
  expect(document.querySelector('.admin-page-header .status-badge')?.textContent).toBe('Completed');
});

test('the answer received shows what was picked and not, the free answer, and the agent\'s Trace and Branch once it has edited', async () => {
  await show(question(7, {
    state: 'CLOSED', closeReason: 'COMPLETED',
    links: [{ id: 5, type: 'BRANCH', refId: '31', label: 'answers-from-ada' }, { id: 6, type: 'TRACE', refId: 'wf-9', label: 'wf-9' }],
  }, { answer: { labels: ['Stocked'], text: 'Also returns', answeredBy: 'Ada', answeredAt: '2026-12-02T10:00:00', branchVersionId: 31, workflowId: 'wf-9' } }));
  const options = [...main().querySelectorAll('.iq-answered__option')].map((li) => li.textContent);
  expect(options).toEqual(['Not pickedShipped', 'PickedStocked', 'Not pickedCancelled']);
  expect(main().querySelector('.iq-answered__option--picked')?.textContent).toBe('PickedStocked');
  expect(optionsToRead()).toEqual([]);
  expect(main().textContent).toContain('Also returns');
  const run = main().querySelector('.iq-answered__run') as HTMLElement;
  expect(run.textContent).toContain('wf-9');
  expect(run.textContent).toContain('Branch answers-from-ada');
  expect(run.textContent).not.toContain('recorded only');
  // An answered Question has no box to answer again.
  expect(main().querySelector('form.iq-answer')).toBeNull();
});

test('closed as not planned says so in the header, still shows the options, and the timeline carries its reason', async () => {
  await show(question(7, {
    state: 'CLOSED', closeReason: 'NOT_PLANNED', assigneeId: 'bo', assigneeName: 'Bo',
    events: [
      { id: 1, type: 'ASSIGNED', actorId: 'ada', actorName: 'Ada', detail: 'bo', detailName: 'Bo', createdAt: '2026-12-02T10:00:00' },
      { id: 2, type: 'CLOSED', actorId: 'bo', actorName: 'Bo', detail: 'NOT_PLANNED\nS is not a status', createdAt: '2026-12-03T10:00:00' },
    ],
  }));
  expect(document.querySelector('.admin-page-header .status-badge')?.textContent).toBe('Not planned');
  expect(document.querySelector('.admin-page-header .status-badge--success')).toBeNull();
  const lines = [...main().querySelectorAll('.issue-event')].map((li) => li.textContent);
  expect(lines[0]).toContain('assigned Bo');
  expect(lines[1]).toContain('closed this as Not planned — S is not a status');
  expect(side().textContent).toContain('Bo');
  expect(optionsToRead()).toEqual(['ShippedLeft the warehouse', 'Stocked', 'Cancelled']);
  expect(main().querySelector('form.iq-answer')).toBeNull();
});

test('a person who reads only sees the open Question and its options without the box to answer it', async () => {
  door.canAnswer = false;
  await show(question(7));
  expect(main().textContent).toContain('What does S mean in 7?');
  expect(optionsToRead()).toEqual(['ShippedLeft the warehouse', 'Stocked', 'Cancelled']);
  expect(main().querySelector('form.iq-answer')).toBeNull();
  expect(main().querySelector('input')).toBeNull();
  expect(door.calls.map((c) => c.name)).not.toContain('ListAnswerBranches');
});

test('an Issue that is not a Question opens a conversation that reads it, as every old operator address does', async () => {
  door.issues = [{ id: 12, title: 'Fix the revenue column', kind: 'GOLD_SQL', state: 'OPEN', createdBy: 'ada', createdAt: '2026-12-01T09:00:00', body: 'Wrong join', events: [], links: [] }];
  at(12);
  render(<App />);
  await waitFor(() => {
    const created = (fetch as unknown as { mock: { calls: [string, RequestInit?][] } }).mock.calls.find(([url, init]) => url === '/api/sessions' && init?.method === 'POST');
    expect(String(created?.[1]?.body)).toContain('#12');
  });
  expect(document.querySelector('form.iq-answer')).toBeNull();
});

test("quvi's refusal — an Issue of another Universe or one that is not there — is shown as it wrote it", async () => {
  door.refused = { GetIssue: 'Issue 99 is in another Universe.' };
  at(99);
  render(<App />);
  expect(await screen.findByText('Could not load: Issue 99 is in another Universe.')).toBeTruthy();
});

test('a deployment without the screen tools opens a conversation that reads the Issue, like any old operator address', async () => {
  door.open = false;
  at(7);
  render(<App />);
  await waitFor(() => {
    const created = (fetch as unknown as { mock: { calls: [string, RequestInit?][] } }).mock.calls.find(([url, init]) => url === '/api/sessions' && init?.method === 'POST');
    expect(String(created?.[1]?.body)).toContain('#7');
  });
});

test('the answer written and not sent is something to lose on leaving; once sent it is not', async () => {
  await show(question(7));
  act(() => navigate('/settings'));
  expect(window.location.pathname).toBe('/settings');
  cleanup();

  await show(question(7));
  fireEvent.change(main().querySelector('textarea') as HTMLTextAreaElement, { target: { value: 'x' } });
  const unload = new Event('beforeunload', { cancelable: true });
  window.dispatchEvent(unload);
  expect(unload.defaultPrevented).toBe(true);
  act(() => navigate('/settings'));
  expect((await screen.findByRole('alertdialog')).textContent).toContain('the answer to question #7');
});
