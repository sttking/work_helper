// invariant — the Canvas's save control asks for a name, an address and a range (only the person, picked Groups, or — to an operator
// only — everyone), saves through the session's own canvas door with the page the Canvas shows, keeps a refusal in the open window
// with its reason, and closes with a link to the saved app when it was saved. The Groups it offers are the ones the server lists for the
// person, and their ids go back as the text they came in. Over a shared app of the person's own, the range shown is the range the app
// has after the save: "keep" says the present one and names none, and "Only you" pressed is sent as PERSONAL.
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { onAlert } from '../../components/Toast';
import { saveCanvasApp } from '../api';
import { SaveAsAppDialog, suggestedAddress, suggestedName } from './SaveAsAppDialog';

interface Call {
  url: string;
  body?: Record<string, unknown>;
}

let calls: Call[];
let roles: string[];
let shareGroups: { id: string; name: string }[];
let groupsStatus: number;
let standing: { status: number; body: unknown };
let answer: { status: number; body: unknown };

beforeEach(() => {
  calls = [];
  roles = [];
  shareGroups = [{ id: '8123456789012345678', name: 'Sales' }, { id: '8123456789012345679', name: 'Finance' }];
  groupsStatus = 200;
  standing = { status: 404, body: {} };
  answer = { status: 200, body: { id: 'dash', name: 'dash', created: true, visibility: 'PERSONAL', address: '/app/dash' } };
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit = {}) => {
    calls.push({ url, body: typeof init.body === 'string' ? JSON.parse(init.body) as Record<string, unknown> : undefined });
    const json = (b: unknown, status = 200) => new Response(JSON.stringify(b), { status });
    if (url === '/api/auth/token') return json({ accessToken: 'tok', expiresIn: 300 });
    if (url === '/api/me') return json({ id: 'user1', name: 'User', roles });
    if (url === '/api/apps/share-groups') return json({ items: shareGroups }, groupsStatus);
    if (url.startsWith('/api/apps/')) return json(standing.body, standing.status);
    if (url.endsWith('/canvas/app')) return json(answer.body, answer.status);
    return json({});
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const saved = () => calls.filter((c) => c.url.endsWith('/canvas/app'));
const confirmButton = () => screen.getByTestId('canvas-save-confirm') as HTMLButtonElement;
/** Presses save once the dialog knows what stands at the address. */
async function pressSave() {
  await waitFor(() => expect(confirmButton().disabled).toBe(false));
  fireEvent.click(confirmButton());
}

test('the name and address are suggested from the page the Canvas shows', () => {
  expect(suggestedName('outputs/sales/Q4 board.html')).toBe('Q4 board');
  expect(suggestedAddress('Q4 board')).toBe('Q4-board');
  expect(suggestedAddress('월별 매출')).toBe('');
});

test('saving sends the page, the address and the name, and closes', async () => {
  const onClose = vi.fn();
  render(<SaveAsAppDialog sessionId="s1" page="outputs/dash/index.html" onClose={onClose} />);
  expect((screen.getByTestId('canvas-save-name') as HTMLInputElement).value).toBe('index');
  fireEvent.change(screen.getByTestId('canvas-save-name'), { target: { value: 'Sales board' } });
  expect((screen.getByTestId('canvas-save-address') as HTMLInputElement).value).toBe('Sales-board');
  fireEvent.change(screen.getByTestId('canvas-save-address'), { target: { value: 'sales' } });
  await pressSave();
  await waitFor(() => expect(onClose).toHaveBeenCalled());
  expect(saved().map((c) => c.body)).toEqual([{ page: 'outputs/dash/index.html', id: 'sales', name: 'Sales board' }]);
  expect(saved()[0].url).toBe('/api/sessions/s1/canvas/app');
});

test('an address that is not a word cannot be saved', () => {
  render(<SaveAsAppDialog sessionId="s1" page="outputs/a.html" onClose={() => undefined} />);
  fireEvent.change(screen.getByTestId('canvas-save-address'), { target: { value: 'has space' } });
  expect((screen.getByTestId('canvas-save-confirm') as HTMLButtonElement).disabled).toBe(true);
});

test('a refusal stays in the open window with its reason and nothing closes', async () => {
  answer = { status: 409, body: { code: 'app.conflict', message: 'the address is already used by another app' } };
  const onClose = vi.fn();
  render(<SaveAsAppDialog sessionId="s1" page="outputs/a.html" onClose={onClose} />);
  await pressSave();
  expect((await screen.findByTestId('canvas-save-refused')).textContent).toContain('already used by another app');
  expect(onClose).not.toHaveBeenCalled();
});

test('only an operator is offered everyone, and picking it is sent as ALL with no Groups', async () => {
  render(<SaveAsAppDialog sessionId="s1" page="outputs/a.html" onClose={() => undefined} />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/me')).toBe(true));
  expect(screen.queryByTestId('canvas-save-all')).toBeNull();
  // whoever is not an operator can still pick Groups
  expect(screen.getByTestId('canvas-save-groups')).toBeTruthy();
  cleanup();

  roles = ['UNIVERSE_ADMIN'];
  render(<SaveAsAppDialog sessionId="s1" page="outputs/a.html" onClose={() => undefined} />);
  fireEvent.click(await screen.findByTestId('canvas-save-all'));
  fireEvent.click(screen.getByTestId('canvas-save-confirm'));
  await waitFor(() => expect(saved()).toHaveLength(1));
  expect(saved()[0].body).toMatchObject({ visibility: 'ALL' });
  expect(saved()[0].body).not.toHaveProperty('sharedWithGroups');
  expect(calls.some((c) => c.url === '/api/apps/share-groups')).toBe(false);
});

test('a System Admin is offered everyone too', async () => {
  roles = ['SYSTEM_ADMIN'];
  render(<SaveAsAppDialog sessionId="s1" page="outputs/a.html" onClose={() => undefined} />);
  expect(await screen.findByTestId('canvas-save-all')).toBeTruthy();
});

test('choosing Groups lists the ones the server gives, and the ids picked are sent as the text they came in', async () => {
  render(<SaveAsAppDialog sessionId="s1" page="outputs/a.html" onClose={() => undefined} />);
  // nothing is asked of the server until Groups is chosen
  expect(calls.some((c) => c.url === '/api/apps/share-groups')).toBe(false);

  fireEvent.click(screen.getByTestId('canvas-save-groups'));
  const sales = await screen.findByTestId('canvas-save-group-8123456789012345678');
  expect(screen.getByLabelText('Finance')).toBeTruthy();
  // saving waits for a Group: none picked would share to nobody
  expect((screen.getByTestId('canvas-save-confirm') as HTMLButtonElement).disabled).toBe(true);

  fireEvent.click(sales);
  fireEvent.click(screen.getByTestId('canvas-save-group-8123456789012345679'));
  fireEvent.click(screen.getByTestId('canvas-save-confirm'));
  await waitFor(() => expect(saved()).toHaveLength(1));
  expect(saved()[0].body).toMatchObject({ visibility: 'GROUPS', sharedWithGroups: ['8123456789012345678', '8123456789012345679'] });
  // the raw text of the request still holds the ids as strings, not as rounded numbers
  expect(JSON.stringify(saved()[0].body)).toContain('"8123456789012345678"');
});

test('a person who is in no Group sees that there is none to pick and cannot save to Groups', async () => {
  shareGroups = [];
  render(<SaveAsAppDialog sessionId="s1" page="outputs/a.html" onClose={() => undefined} />);
  fireEvent.click(screen.getByTestId('canvas-save-groups'));

  expect(await screen.findByTestId('canvas-save-groups-none')).toBeTruthy();
  expect((screen.getByTestId('canvas-save-confirm') as HTMLButtonElement).disabled).toBe(true);
  fireEvent.click(screen.getByTestId('canvas-save-personal'));
  expect((screen.getByTestId('canvas-save-confirm') as HTMLButtonElement).disabled).toBe(false);
});

test('Groups that cannot be read say so and save nothing', async () => {
  groupsStatus = 500;
  render(<SaveAsAppDialog sessionId="s1" page="outputs/a.html" onClose={() => undefined} />);
  fireEvent.click(screen.getByTestId('canvas-save-groups'));

  expect(await screen.findByTestId('canvas-save-groups-failed')).toBeTruthy();
  expect((screen.getByTestId('canvas-save-confirm') as HTMLButtonElement).disabled).toBe(true);
});

test('a share the server refuses (a Group the person is not in) stays in the open window', async () => {
  answer = { status: 403, body: { code: 'app.shareForbidden', message: 'you are not in this Group' } };
  const onClose = vi.fn();
  render(<SaveAsAppDialog sessionId="s1" page="outputs/a.html" onClose={onClose} />);
  fireEvent.click(screen.getByTestId('canvas-save-groups'));
  fireEvent.click(await screen.findByTestId('canvas-save-group-8123456789012345678'));
  fireEvent.click(screen.getByTestId('canvas-save-confirm'));

  expect((await screen.findByTestId('canvas-save-refused')).textContent).toContain('you are not in this Group');
  expect(onClose).not.toHaveBeenCalled();
});

test('"Only you" pressed over a shared app is sent as PERSONAL', async () => {
  standing = { status: 200, body: { id: 'a', name: 'a', group: 'mine', visibility: 'GROUPS' } };
  render(<SaveAsAppDialog sessionId="s1" page="outputs/a.html" onClose={() => undefined} />);
  await screen.findByTestId('canvas-save-keep');
  fireEvent.click(screen.getByTestId('canvas-save-personal'));
  expect(screen.getByTestId('canvas-save-personal-note').textContent).toContain('System Admin');
  await pressSave();
  await waitFor(() => expect(saved()).toHaveLength(1));
  expect(saved()[0].body).toMatchObject({ id: 'a', visibility: 'PERSONAL' });
});

test('over a shared app the range it has is shown as the default, and saving with it names no range', async () => {
  standing = { status: 200, body: { id: 'a', name: 'a', group: 'mine', visibility: 'USERS' } };
  render(<SaveAsAppDialog sessionId="s1" page="outputs/a.html" onClose={() => undefined} />);
  // not savable while the range shown may still be wrong
  expect(confirmButton().disabled).toBe(true);
  const keep = await screen.findByTestId('canvas-save-keep');
  expect(keep.textContent).toContain('People I picked');
  expect(keep.getAttribute('aria-pressed')).toBe('true');
  expect(screen.getByTestId('canvas-save-personal').getAttribute('aria-pressed')).toBe('false');
  await pressSave();
  await waitFor(() => expect(saved()).toHaveLength(1));
  expect(saved()[0].body).not.toHaveProperty('visibility');

  // another address with no app there offers nothing to keep
  standing = { status: 404, body: {} };
  fireEvent.change(screen.getByTestId('canvas-save-address'), { target: { value: 'fresh' } });
  expect(screen.queryByTestId('canvas-save-keep')).toBeNull();
  expect(screen.getByTestId('canvas-save-personal').getAttribute('aria-pressed')).toBe('true');
});

test('when what stands at the address cannot be read, the default says it keeps the range instead of "Only you"', async () => {
  standing = { status: 500, body: {} };
  render(<SaveAsAppDialog sessionId="s1" page="outputs/a.html" onClose={() => undefined} />);
  expect((await screen.findByTestId('canvas-save-keep')).getAttribute('aria-pressed')).toBe('true');
  await pressSave();
  await waitFor(() => expect(saved()).toHaveLength(1));
  expect(saved()[0].body).not.toHaveProperty('visibility');
});

test('an app others may read whose data is not shared with it says so after the save; one that reads none does not', async () => {
  answer = { status: 200, body: { id: 'a', name: 'a', created: true, visibility: 'GROUPS', address: '/app/a', dataEndpoints: ['endpoint-0a1b2c3d4e5f', 'endpoint-1a1b2c3d4e5f'] } };
  const said: string[] = [];
  const stop = onAlert((message, type) => { if (type === 'warning') said.push(message); });
  render(<SaveAsAppDialog sessionId="s1" page="outputs/a.html" onClose={() => undefined} />);
  await pressSave();
  await waitFor(() => expect(said).toHaveLength(1));
  expect(said[0]).toContain('(2)');

  cleanup();
  answer = { status: 200, body: { id: 'a', name: 'a', created: true, visibility: 'GROUPS', address: '/app/a' } };
  const onClose = vi.fn();
  render(<SaveAsAppDialog sessionId="s1" page="outputs/a.html" onClose={onClose} />);
  await pressSave();
  await waitFor(() => expect(onClose).toHaveBeenCalled());
  expect(said).toHaveLength(1);
  stop();
});

// The wire examples the agent also reads (contracts/fixtures): what this screen sends is a shape of the request example, and what
// it reads from the answer is spelled as the answer example spells it.
test('the request and the answer are the shapes of the contract examples', async () => {
  const dir = resolve(process.cwd(), '../../contracts/fixtures/valid');
  const input = JSON.parse(readFileSync(resolve(dir, 'web-agent.canvas-app-input.basic.json'), 'utf8')) as Record<string, unknown>;
  const output = JSON.parse(readFileSync(resolve(dir, 'web-agent.canvas-app.basic.json'), 'utf8')) as Record<string, unknown>;
  answer = { status: 200, body: output };
  const result = await saveCanvasApp('s1', { page: String(input.page), id: String(input.id), name: String(input.name), visibility: String(input.visibility) });
  expect(Object.keys(saved()[0].body ?? {}).every((k) => k in input)).toBe(true);
  expect(result).toEqual(output);
});
