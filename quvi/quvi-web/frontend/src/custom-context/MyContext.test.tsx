import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { myContextChanged, type Item, type Overview } from './api';
import { MyContextModal } from './MyContextModal';
import { MyContextStatus } from './MyContextStatus';

let calls: { url: string; init?: RequestInit }[];
let routes: Record<string, () => { status?: number; body: unknown }>;

beforeEach(() => {
  calls = [];
  routes = { 'GET /api/custom-context/personal/commits': () => ({ body: { commits: [] } }) };
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    const answer = routes[`${init?.method ?? 'GET'} ${url}`]?.() ?? { body: {} };
    return new Response(JSON.stringify(answer.body), { status: answer.status ?? 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const item = (over: Partial<Item>): Item => ({ id: '1', owner: 'PERSON', kind: 'MEMORY', name: 'my-rule', body: 'b', on: true, ...over });

function overview(over: Partial<Overview>, query = '') {
  routes[`GET /api/custom-context${query}`] = () => ({
    body: {
      personalEnabled: true, personalLoads: over.personalEnabled ?? true, canWriteOrganization: false, canApprove: false, organization: [], personal: [], changes: [], notLoading: [],
      ...over,
    },
  });
}

const confirmShown = () => waitFor(() => {
  const message = document.querySelector('.confirm-dialog:not(.confirm-dialog--closing) .confirm-dialog__message');
  if (!message) throw new Error('no confirm dialog');
  return message;
});
const confirm = () => fireEvent.click(document.querySelector('.confirm-dialog:not(.confirm-dialog--closing) .confirm-dialog__confirm')!);

const posted = (suffix: string) => calls.filter((c) => c.init?.method === 'POST' && c.url.endsWith(suffix));

// ===== 입력창 아래 줄 — ported from web_quvi my-context-status-while-closed.test.mjs =====
// invariant — a person asking questions always knows when an item of theirs that is on does not load: with personal
// context closed, the line under the input still stands, names the item and says what is missing (personal context).
// Rule: ACC-I4

test('closed, the line still stands while an item is on, and says none of it loads because personal context is not open', async () => {
  overview({ personalEnabled: false, personal: [item({ id: '1', name: 'my-rule' }), item({ id: '2', kind: 'SKILL', name: 'my-skill' })] });
  render(<MyContextStatus />);
  const line = await screen.findByTestId('my-context-status');
  expect(line.textContent).toContain('my-rule');
  expect(line.textContent).toContain('1 for certain questions only');
  expect(screen.getByTestId('my-context-status-warn').textContent).toBe('None added to questions right now — personal context is not open');
  expect(line.getAttribute('title')).toContain('personal context is not open');
  expect(line.className).toContain('my-context-status--closed');
});

test('closed, pressing the line does not open the window — its registration is refused', async () => {
  overview({ personalEnabled: false, personal: [item({})] });
  render(<MyContextStatus />);
  fireEvent.click(await screen.findByTestId('my-context-status'));
  expect(screen.queryByTestId('my-context')).toBeNull();
});

// invariant — whoever has nothing on can still open the window from the same place, except where nothing of theirs would load
// or their state could not be read.
// Rule: ACC-I4
const invite = 'Add my context';

test('with nothing of mine, the line offers to add one and opens the window on the examples', async () => {
  overview({});
  render(<MyContextStatus />);
  const line = await screen.findByTestId('my-context-status');
  expect(line.textContent).toBe(invite);
  fireEvent.click(line);
  expect(await within(await screen.findByTestId('my-context')).findByText('Tone of answers')).toBeTruthy();
});

test('with only items that are off, the line offers the same and opens the window on the list', async () => {
  overview({ personal: [item({ id: '1', name: 'my-rule', on: false })] });
  render(<MyContextStatus />);
  const line = await screen.findByTestId('my-context-status');
  expect(line.textContent).toBe(invite);
  fireEvent.click(line);
  expect(await screen.findByTestId('my-context-item-1')).toBeTruthy();
});

test('nothing is offered where none of mine would load, nor when it could not be read', async () => {
  const refused: (() => void)[] = [
    () => overview({ personalEnabled: false, personal: [item({ on: false })] }),
    () => overview({ personalEnabled: true, personalLoads: false }),
    () => { routes['GET /api/custom-context'] = () => ({ status: 500, body: { code: 'x', message: 'down' } }); },
  ];
  render(<MyContextStatus />);
  for (const answer of refused) {
    overview({});
    act(() => myContextChanged());
    await screen.findByTestId('my-context-status');
    answer();
    act(() => myContextChanged());
    await waitFor(() => expect(screen.queryByTestId('my-context-status')).toBeNull());
  }
});

test('the window stays open when its last item goes and the line is read again', async () => {
  overview({ personal: [item({ id: '1', name: 'my-rule' })] });
  render(<MyContextStatus />);
  fireEvent.click(await screen.findByTestId('my-context-status'));
  await screen.findByTestId('my-context-item-1');
  overview({ personal: [] });
  act(() => myContextChanged());
  await waitFor(() => expect(screen.getByTestId('my-context-status').textContent).toBe(invite));
  expect(screen.getByTestId('my-context')).toBeTruthy();
  overview({ personalEnabled: false });
  act(() => myContextChanged());
  await waitFor(() => expect(screen.queryByTestId('my-context-status')).toBeNull());
  expect(screen.getByTestId('my-context')).toBeTruthy();
});

test('open, only the items the server names are said not to load', async () => {
  overview({
    personal: [item({ id: '1', name: 'my-rule' }), item({ id: '2', kind: 'SKILL', name: 'shadowed' })],
    notLoading: [{ id: '2', name: 'shadowed', missing: 'PRODUCT_SKILL_NAME' }],
  });
  render(<MyContextStatus />);
  expect((await screen.findByTestId('my-context-status-warn')).textContent).toBe('Not added to questions right now: shadowed');
});

test('in a conversation of a Universe the person does not reach, the line says nothing loads there', async () => {
  overview({ personalEnabled: true, personalLoads: true, personal: [item({})] });
  overview({ personalEnabled: true, personalLoads: false, personal: [item({})] }, '?universeId=2');
  const { rerender } = render(<MyContextStatus universeId={2} />);
  expect((await screen.findByTestId('my-context-status-warn')).textContent).toContain('personal context is not open');
  rerender(<MyContextStatus />);
  await waitFor(() => expect(screen.queryByTestId('my-context-status-warn')).toBeNull());
  expect(screen.getByTestId('my-context-status').textContent).toContain('my-rule');
});

test('closing the window reads the line again — what was changed inside shows at once', async () => {
  overview({ personal: [item({ on: false })] });
  render(<MyContextStatus />);
  await waitFor(() => expect(calls.filter((c) => c.url === '/api/custom-context')).toHaveLength(1));
  overview({ personal: [item({ on: true, name: 'now-on' })] });
  render(<MyContextModal onClose={() => undefined} />);
  await screen.findByTestId('my-context');
  await act(async () => {
    fireEvent.click(within(screen.getByTestId('my-context')).getAllByRole('button', { name: 'Close' })[0]);
  });
  await waitFor(() => expect(screen.getByTestId('my-context-status').textContent).toContain('now-on'));
});

// ===== 회사·Group 이 정한 것 — ported from web_quvi my-context-universe-read-only.test.mjs =====
// invariant — My context shows the organization items that load into the person's turns (those that are on) read-only:
// they carry no switch, edit or delete, and an item that is off loads for nobody, so it is not shown.

const shown = () => render(<MyContextModal onClose={() => undefined} />);
const own = async (id: string) => within(await screen.findByTestId(`my-context-item-${id}`));
const opened = async (place: string) => fireEvent.click(await screen.findByTestId(`my-context-open-${place}`));

test('organization items that are on open from their row without handles, and one that is off does not show', async () => {
  overview({
    personal: [item({ id: '1', name: 'my-rule' })],
    organization: [
      item({ id: '10', owner: 'ORGANIZATION', name: 'shared-memory', body: 'say the date' }),
      item({ id: '11', owner: 'ORGANIZATION', kind: 'SKILL', name: 'shared-skill', description: 'when asking about sales' }),
      item({ id: '12', owner: 'ORGANIZATION', name: 'shared-off', on: false }),
    ],
  });
  shown();
  // 내 것은 그대로 고칠 수 있다.
  expect((await own('1')).getByRole('switch', { name: 'my-rule' })).toBeTruthy();
  expect((await screen.findByTestId('my-context-open-organization')).textContent).toContain('2');
  await opened('organization');
  expect(screen.getByTestId('my-context-shared-10').textContent).toContain('say the date');
  expect(screen.getByTestId('my-context-shared-11').textContent).toContain('when asking about sales');
  expect(screen.queryByText('shared-off')).toBeNull();
  for (const id of ['10', '11']) {
    const row = within(screen.getByTestId(`my-context-shared-${id}`));
    expect(row.queryAllByRole('button')).toHaveLength(0);
    expect(row.queryAllByRole('switch')).toHaveLength(0);
  }
});

test('with no organization item, its place says so', async () => {
  overview({});
  shown();
  await opened('organization');
  expect(screen.getByText('Nothing is applied to everyone.')).toBeTruthy();
});

test('each Group of mine has its own place, read-only', async () => {
  overview({ groups: [{ groupId: '7', name: 'Sales', items: [item({ id: '70', owner: 'GROUP', name: 'sales-terms' })] }] } as Partial<Overview>);
  shown();
  await opened('group:7');
  expect(within(screen.getByTestId('my-context-shared-70')).queryAllByRole('button')).toHaveLength(0);
  expect(screen.getByText('sales-terms')).toBeTruthy();
});

// ===== 닫힌 등록 =====
// invariant — while personal context is closed, registration is closed too and the window says why; what exists stays visible.
// Rule: ACC-I3

test('closed, the window says why it cannot register and offers neither Write new nor an example', async () => {
  overview({ personalEnabled: false, personal: [item({ name: 'kept' })] });
  shown();
  expect((await screen.findByTestId('my-context-closed')).textContent)
    .toBe('Personal context is not open in this deployment, so you cannot add new items. Existing items are not added to questions.');
  expect(screen.queryByTestId('my-context-add')).toBeNull();
  expect(screen.getByText('kept')).toBeTruthy();
  cleanup();
  overview({ personalEnabled: false });
  shown();
  await screen.findByTestId('my-context-closed');
  expect(screen.queryByText('Tone of answers')).toBeNull();
});

// ===== 목록 =====

test('items stand under when they are read, and a side with none is not drawn', async () => {
  overview({ personal: [item({ id: '1', name: 'my-rule', body: '# Amounts\n\n- in millions' })] });
  shown();
  const every = within(await screen.findByRole('region', { name: 'Every question' }));
  expect(every.getByText('Amounts in millions')).toBeTruthy();
  expect(screen.queryByRole('region', { name: 'Certain questions only' })).toBeNull();
});

test('an item that is on but does not load is not tinted as if it worked', async () => {
  overview({ personal: [item({ id: '1' }), item({ id: '2', kind: 'SKILL', name: 'shadowed' })],
    notLoading: [{ id: '2', name: 'shadowed', missing: 'PRODUCT_SKILL_NAME' }] });
  shown();
  expect((await screen.findByTestId('my-context-item-1')).className).toContain('mc-item--on');
  expect(screen.getByTestId('my-context-item-2').className).not.toContain('mc-item--on');
  expect(screen.getByTestId('my-context-item-2').textContent).toContain('a Product skill has the same name');
});

test('an item placed where conversations do not load it says so and is moved by its button', async () => {
  overview({
    personal: [item({ id: '7', name: 'old-rule' }), item({ id: '8', kind: 'SKILL', name: 'shadowed' })],
    notLoading: [{ id: '7', name: 'old-rule', missing: 'PLACEMENT' }, { id: '8', name: 'shadowed', missing: 'PRODUCT_SKILL_NAME' }],
  });
  routes['POST /api/custom-context/personal/7/load-here'] = () => ({ body: { turnedOff: [] } });
  shown();
  expect((await screen.findByTestId('my-context-item-7')).textContent).toContain('placed where conversations do not load it');
  expect(screen.getAllByText('Use in conversations')).toHaveLength(1);
  overview({ personal: [item({ id: '7', name: 'old-rule' })] });
  fireEvent.click(screen.getByText('Use in conversations'));
  await waitFor(() => expect(posted('/personal/7/load-here')).toHaveLength(1));
  await waitFor(() => expect(screen.queryByText('Use in conversations')).toBeNull());
});

// invariant — a deletion on the screen takes no commit, so it asks first.
// Rule: ACC-C6
test('deleting asks first, and only the answer deletes', async () => {
  overview({ personal: [item({ id: '1', name: 'my-rule' })] });
  shown();
  fireEvent.click((await own('1')).getByText('Delete'));
  expect((await confirmShown()).textContent).toContain("Delete 'my-rule'?");
  expect(posted('/personal/1/delete')).toHaveLength(0);
  overview({ personal: [] });
  confirm();
  await waitFor(() => expect(posted('/personal/1/delete')).toHaveLength(1));
  await waitFor(() => expect(screen.queryByTestId('my-context-item-1')).toBeNull());
  await waitFor(() => expect(document.activeElement).toBe(screen.getByTestId('my-context-add')));
});

// ===== 등록·켜기 — 소유마다 켜진 memory 하나 =====

test('registering a memory that turns another off says which', async () => {
  overview({ personal: [item({ id: '1', name: 'old-tone' })] });
  routes['POST /api/custom-context/personal'] = () => ({ body: { item: item({ id: '2', name: 'new-tone' }), turnedOff: ['old-tone'] } });
  shown();
  fireEvent.click(await screen.findByTestId('my-context-add'));
  fireEvent.change(await screen.findByTestId('cc-name'), { target: { value: 'new-tone' } });
  fireEvent.change(screen.getByLabelText('What should be followed?'), { target: { value: '**say** it short' } });
  fireEvent.click(screen.getByTestId('my-context-save'));
  expect(await screen.findByText('Saved — only one Memory is on at a time, so this turned off: old-tone')).toBeTruthy();
  expect(JSON.parse(String(posted('/api/custom-context/personal')[0].init!.body)))
    .toEqual({ kind: 'MEMORY', name: 'new-tone', body: '**say** it short' });
});

test('an example fills the new form and is not saved until save is pressed', async () => {
  overview({});
  shown();
  fireEvent.click(await screen.findByText('Tone of answers'));
  expect((await screen.findByTestId('cc-name') as HTMLInputElement).value).toBe('Tone of answers');
  expect((screen.getByTestId('cc-body') as HTMLTextAreaElement).value).toBe('Put the conclusion first and keep sentences short.');
  expect(posted('/api/custom-context/personal')).toHaveLength(0);
  fireEvent.click(screen.getByTestId('my-context-save'));
  await waitFor(() => expect(posted('/api/custom-context/personal')).toHaveLength(1));
});

test('editing asks the condition and offers no name or kind to change', async () => {
  overview({ personal: [item({ id: '5', kind: 'SKILL', name: 'sales', description: 'when sales', body: 'old' })] });
  routes['POST /api/custom-context/personal/5'] = () => ({ body: item({ id: '5' }) });
  shown();
  fireEvent.click((await own('5')).getByRole('button', { name: 'sales' }));
  const editor = within(await screen.findByTestId('my-context-editor'));
  expect(editor.queryByTestId('cc-name')).toBeNull();
  expect(editor.queryByTestId('cc-kind-memory')).toBeNull();
  expect(editor.getByText('Certain questions only')).toBeTruthy();
  fireEvent.change(editor.getByTestId('cc-condition'), { target: { value: 'when orders' } });
  fireEvent.click(screen.getByTestId('my-context-save'));
  await screen.findByText('Saved.');
  expect(JSON.parse(String(posted('/api/custom-context/personal/5')[0].init!.body))).toEqual({ description: 'when orders', body: 'old' });
});

test('back returns to the item it was opened from, and asks first when something was written', async () => {
  overview({ personal: [item({ id: '1', name: 'my-rule' })] });
  shown();
  const row = async () => (await own('1')).getByRole('button', { name: 'my-rule' });
  fireEvent.click(await row());
  fireEvent.click(await screen.findByTestId('my-context-back'));
  await waitFor(async () => expect(document.activeElement).toBe(await row()));
  fireEvent.click(await row());
  fireEvent.change(await screen.findByTestId('cc-body'), { target: { value: 'changed' } });
  fireEvent.click(screen.getByTestId('my-context-back'));
  await confirmShown();
  expect(screen.getByTestId('my-context-editor')).toBeTruthy();
  confirm();
  await waitFor(() => expect(screen.queryByTestId('my-context-editor')).toBeNull());
});

test('a refused save stays in the editor with the reason in the person\'s words', async () => {
  overview({ personal: [] });
  routes['POST /api/custom-context/personal'] = () => ({ status: 400, body: { code: 'customContext.nameTaken', message: 'the name is already used: x' } });
  shown();
  fireEvent.click(await screen.findByTestId('my-context-add'));
  fireEvent.change(await screen.findByTestId('cc-name'), { target: { value: 'x' } });
  fireEvent.change(screen.getByTestId('cc-body'), { target: { value: 'b' } });
  fireEvent.click(screen.getByTestId('my-context-save'));
  expect(await screen.findByText('Could not save: That name is already used.')).toBeTruthy();
  expect((screen.getByTestId('cc-body') as HTMLTextAreaElement).value).toBe('b');
});

// ===== 커밋 =====

test('commits list newest first with their trigger, and revert asks first and posts the commit', async () => {
  overview({ personal: [item({})] });
  routes['GET /api/custom-context/personal/commits'] = () => ({
    body: { commits: [
      { id: 3, at: 1_700_000_200_000, trigger: 'RESTORE', restoredFrom: 1, names: ['my-rule'] },
      { id: 2, at: 1_700_000_100_000, trigger: 'BEFORE_RESTORE', names: [] },
      { id: 1, at: 1_700_000_000_000, trigger: 'MANUAL', names: ['my-rule'] },
    ] },
  });
  routes['POST /api/custom-context/personal/commits/1/restore'] = () => ({ body: { commit: { id: 4, at: 1, trigger: 'RESTORE', restoredFrom: 1, names: [] } } });
  shown();
  await opened('commits');
  const row = async (id: number) => (await screen.findByTestId(`my-context-commit-${id}`)).textContent;
  expect(await row(3)).toMatch(/^#3 · .*Revert to #1my-rule/);
  expect(await row(2)).toMatch(/^#2 · .*Before a revertEmpty/);
  expect(await row(1)).toMatch(/^#1 · .*Kept by youmy-rule/);
  fireEvent.click(screen.getByRole('button', { name: 'Revert to #1' }));
  expect((await confirmShown()).textContent).toContain('Revert to #1. Anything made after it will be removed');
  expect(posted('/commits/1/restore')).toHaveLength(0);
  confirm();
  await screen.findByText('Reverted to #1.');
  expect(posted('/commits/1/restore')).toHaveLength(1);
});

test('keeping a state with nothing new says none was kept', async () => {
  overview({ personal: [item({})] });
  routes['POST /api/custom-context/personal/commits'] = () => ({ body: {} });
  shown();
  await opened('commits');
  fireEvent.click(await screen.findByTestId('my-context-commit'));
  expect(await screen.findByText('Same as the last state you kept, so no new one was kept.')).toBeTruthy();
});

test('kept states that cannot be read say so in the list and in their place, not that there are none', async () => {
  overview({ personal: [item({})] });
  routes['GET /api/custom-context/personal/commits'] = () => ({ status: 500, body: { code: 'x', message: 'down' } });
  shown();
  await waitFor(() => expect(screen.getByTestId('my-context-open-commits').textContent).toContain('The list could not be loaded'));
  await opened('commits');
  expect(screen.getByRole('alert').textContent).toBe('Could not load the states you kept: down');
  expect(screen.queryByText('No state kept yet.')).toBeNull();
});
