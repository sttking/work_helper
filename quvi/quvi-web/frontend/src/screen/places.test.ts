// invariant - whoever is taken somewhere loses nothing they made, goes to one thing they named and never to a guess.
// Rule: QAP-C27, MSG-I19
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { navigate, setLeaveGuard } from '../shell/router';
import { goTo, tellOffered } from './places';

const mocks = vi.hoisted(() => ({ apps: vi.fn(), confirm: vi.fn(), lost: vi.fn(), sessions: vi.fn(), works: vi.fn(async (): Promise<unknown[]> => []), home: vi.fn(() => ({ kind: 'chat', id: 'home' })), rooms: vi.fn(), room: vi.fn() }));
vi.mock('../messages/api', async (load) => ({ ...await load<object>(), findRooms: mocks.rooms, getRoom: mocks.room }));
vi.mock('../apps', async (load) => ({ ...await load<object>(), fetchAppPage: mocks.apps }));
vi.mock('../session/api', async (load) => ({ ...await load<object>(), listSessions: mocks.sessions, listSubSessions: mocks.works }));
vi.mock('../shell/home', async (load) => ({ ...await load<object>(), currentHome: mocks.home }));
vi.mock('../components/ConfirmDialog', () => ({ confirmDialog: mocks.confirm }));
vi.mock('../desktop/unsent', async (load) => ({ ...await load<object>(), lostOnLeaving: mocks.lost }));

const path = () => window.location.pathname;
const apps = (...names: string[]) => mocks.apps.mockResolvedValue({ items: names.map((name) => ({ id: `id-${name}`, name })), total: names.length });
beforeEach(() => {
  window.history.replaceState(null, '', '/session/s1');
  mocks.lost.mockReturnValue(false);
  tellOffered({ settings: false, servers: false, auditLog: false });
});
afterEach(() => { setLeaveGuard(null); document.body.replaceChildren(); vi.clearAllMocks(); });

it('goes to the screen named, and to none the person has not', async () => {
  expect(await goTo('explore')).toEqual({ kind: 'moved', path: '/apps' });
  expect(path()).toBe('/apps');
  expect(await goTo('settings')).toEqual({ kind: 'not-offered' });
  expect(path()).toBe('/apps');
  tellOffered({ settings: true, servers: false, auditLog: false });
  await goTo('settings');
  expect(path()).toBe('/settings');
  tellOffered({ settings: true, servers: false, auditLog: false, noMessages: true, noMarket: true });
  for (const place of ['messages', 'market', 'room']) expect(await goTo(place, 'x')).toEqual({ kind: 'not-offered' });
  expect(path()).toBe('/settings');
});

it('opens the one app of that name, asks among several, and says what there is when none has it', async () => {
  apps('Sales', 'Sales plan');
  expect(await goTo('app', 'sa les')).toMatchObject({ kind: 'moved' });
  expect(path()).toBe('/app/id-Sales');
  apps('Sales north', 'Sales plan');
  expect(await goTo('app', 'sales')).toMatchObject({ kind: 'several', found: [{ id: 'id-Sales north' }, { id: 'id-Sales plan' }] });
  expect(path()).toBe('/app/id-Sales');
  await goTo('app', '', 'id-Sales plan');
  expect(path()).toBe('/app/id-Sales%20plan');
  mocks.apps.mockImplementation(async ({ q }) => ({ items: q ? [] : [{ id: 'x', name: 'Stock' }] }));
  expect(await goTo('app', 'stalk')).toEqual({ kind: 'none', others: [{ id: 'x', name: 'Stock' }] });
});

it('asks before what was written is lost, and goes only when the person says so', async () => {
  mocks.lost.mockReturnValue(true);
  mocks.confirm.mockResolvedValueOnce(false);
  expect(await goTo('explore')).toEqual({ kind: 'asks' });
  await Promise.resolve();
  expect(path()).toBe('/session/s1');
  mocks.confirm.mockResolvedValueOnce(true);
  await goTo('explore');
  await vi.waitFor(() => expect(path()).toBe('/apps'));
});

it('leaves the asking to a screen that asks itself', async () => {
  setLeaveGuard({ needsConfirm: () => true, confirm: async () => false });
  expect(await goTo('explore')).toEqual({ kind: 'asks' });
  expect(path()).toBe('/session/s1');
});

it('moves nothing under a dialog', async () => {
  const dialog = document.createElement('div');
  dialog.setAttribute('aria-modal', 'true');
  document.body.append(dialog);
  expect(await goTo('explore')).toEqual({ kind: 'held' });
  expect(path()).toBe('/session/s1');
  expect(navigate('/session/s1')).toBe(true);
});

it('goes back only once a screen that asks itself has been answered', async () => {
  const back = vi.spyOn(window.history, 'back').mockImplementation(() => undefined);
  let answer = (_: boolean) => {};
  navigate('/apps');
  setLeaveGuard({ needsConfirm: () => true, confirm: () => new Promise((done) => { answer = done; }) });
  expect(await goTo('back')).toEqual({ kind: 'asks' });
  answer(false);
  await Promise.resolve();
  expect(back).not.toHaveBeenCalled();
  expect(await goTo('back')).toEqual({ kind: 'asks' });
  answer(true);
  await vi.waitFor(() => expect(back).toHaveBeenCalledOnce());
  back.mockRestore();
});

it('asks nothing of who is there already', async () => {
  mocks.lost.mockReturnValue(true);
  window.history.replaceState(null, '', '/apps');
  expect(await goTo('explore')).toEqual({ kind: 'there', path: '/apps' });
  expect(mocks.confirm).not.toHaveBeenCalled();
});

it('says so when the screen asked for stands already', async () => {
  window.history.replaceState(null, '', '/apps');
  expect(await goTo('explore')).toEqual({ kind: 'there', path: '/apps' });
});

// incident - with no screen before it, "back" left the product for the empty page of the tab, and the voice ended with the page.
it('goes back to a screen of the product only, and never out of it', async () => {
  const back = vi.spyOn(window.history, 'back');
  mocks.lost.mockReturnValue(true);
  expect(await goTo('back')).toEqual({ kind: 'stayed' });
  navigate('/session/s2', true);
  expect(await goTo('back')).toEqual({ kind: 'stayed' });
  expect(back).not.toHaveBeenCalled();
  expect(mocks.confirm).not.toHaveBeenCalled();
  mocks.lost.mockReturnValue(false);

  navigate('/apps');
  navigate('/new');
  expect(await goTo('back')).toEqual({ kind: 'moved', path: '/apps' });
  expect(await goTo('back')).toEqual({ kind: 'moved', path: '/session/s2' });
  expect(await goTo('back')).toEqual({ kind: 'stayed' });
  expect(back).toHaveBeenCalledTimes(2);
  back.mockRestore();
});

it('goes forward to where a step back came from, and to none after another move or another site', async () => {
  const forward = vi.spyOn(window.history, 'forward');
  navigate('/session/s1');
  navigate('/apps');
  expect(await goTo('forward')).toEqual({ kind: 'stayed' });
  await goTo('back');
  expect(await goTo('forward')).toEqual({ kind: 'moved', path: '/apps' });
  await goTo('back');
  vi.stubGlobal('navigation', { canGoForward: false });
  expect(await goTo('forward')).toEqual({ kind: 'stayed' });
  vi.unstubAllGlobals();
  navigate('/new');
  expect(await goTo('forward')).toEqual({ kind: 'stayed' });
  expect(forward).toHaveBeenCalledOnce();
  forward.mockRestore();
});

it('still tells a move back from none when the browser does not go', async () => {
  navigate('/apps');
  const back = vi.spyOn(window.history, 'back').mockImplementation(() => undefined);
  expect(await goTo('back')).toEqual({ kind: 'stayed' });
  back.mockRestore();
});

// A task that is finished leaves the list of conversations and its search, and its card stays in the conversation it was handed on in.
it('finds a task that was handed to the agent also once it is finished, by its name, by some words of it, and as the latest', async () => {
  mocks.sessions.mockImplementation(async ({ search }) => ({ items: search ? [] : [{ id: 's9', title: 'Orders of May' }] }));
  mocks.works.mockResolvedValue([{ id: 'w2', title: 'The cat on the roof', task: 'Write a story of a cat' }, { id: 'w1', title: 'The keeper of the lighthouse', task: 'Write a story' }]);
  expect(await goTo('conversation', 'cat on the roof')).toMatchObject({ kind: 'moved', path: '/session/w2' });
  expect(await goTo('conversation', 'lighthouse story')).toMatchObject({ kind: 'moved', path: '/session/w1' });
  expect(await goTo('conversation', 'story')).toMatchObject({ kind: 'several', found: [{ id: 'w2' }, { id: 'w1' }] });
  expect(await goTo('conversation')).toEqual({ kind: 'none', others: [{ id: 'w2', name: 'The cat on the roof' }, { id: 'w1', name: 'The keeper of the lighthouse' }, { id: 's9', name: 'Orders of May' }] });
  expect(await goTo('conversation', 'budget')).toMatchObject({ kind: 'none', others: [{ id: 'w2' }, { id: 'w1' }, { id: 's9' }] });
  expect(path()).toBe('/session/w1');
});

it('asks also about a single one when it has only some of the words', async () => {
  mocks.sessions.mockImplementation(async ({ search }) => ({ items: search ? [] : [{ id: 's9', title: 'Sales report' }] }));
  mocks.works.mockResolvedValue([{ id: 'w1', title: 'The keeper of the lighthouse', task: 'Write a story' }]);
  const from = path();
  expect(await goTo('conversation', 'budget report')).toEqual({ kind: 'several', found: [{ id: 's9', name: 'Sales report' }] });
  expect(await goTo('conversation', 'the lighthouse story task')).toMatchObject({ kind: 'several', found: [{ id: 'w1' }] });
  expect(path()).toBe(from);
});

it('puts the task handed on last on top, also when an earlier one moved since', async () => {
  mocks.sessions.mockResolvedValue({ items: [] });
  mocks.works.mockResolvedValue([{ id: 'w1', title: 'Earlier', createdAt: 1, updatedAt: 9 }, { id: 'w2', title: 'Later', createdAt: 5, updatedAt: 6 }]);
  expect(await goTo('conversation')).toMatchObject({ others: [{ id: 'w2' }, { id: 'w1' }] });
});

it('goes to the task handed on last without asking, and tells which one it is', async () => {
  mocks.sessions.mockResolvedValue({ items: [] });
  const minute = 60_000;
  mocks.works.mockResolvedValue([{ id: 'w1', title: 'Report', status: 'completed', createdAt: Date.now() - 50 * minute, updatedAt: Date.now() },
    { id: 'w2', title: 'Report', state: 'running', createdAt: Date.now() - 2 * minute, updatedAt: Date.now() - minute }]);
  expect(await goTo('last_task')).toMatchObject({ kind: 'moved', path: '/session/w2', task: { id: 'w2', name: 'Report', state: 'running', minutesAgo: 2 } });
  expect(await goTo('last_task')).toMatchObject({ kind: 'there', task: { id: 'w2' } });
  expect(await goTo('conversation', 'report')).toMatchObject({ kind: 'several', found: [{ id: 'w2', state: 'running', minutesAgo: 2 }, { id: 'w1', state: 'completed', minutesAgo: 50 }] });
  mocks.works.mockResolvedValue([]);
  expect(await goTo('last_task')).toEqual({ kind: 'none', others: [] });
  expect(path()).toBe('/session/w2');
});

it('finds a conversation that is both listed and handed on once, and still finds one when the tasks cannot be read', async () => {
  mocks.sessions.mockResolvedValue({ items: [{ id: 'w2', title: 'The cat on the roof' }] });
  mocks.works.mockResolvedValue([{ id: 'w2', title: 'The cat on the roof' }]);
  expect(await goTo('conversation', 'cat')).toMatchObject({ kind: 'moved', path: '/session/w2' });
  mocks.works.mockRejectedValue(new Error('offline'));
  mocks.sessions.mockResolvedValue({ items: [{ id: 's9', title: 'Orders of May' }] });
  expect(await goTo('conversation', 'orders')).toMatchObject({ kind: 'moved', path: '/session/s9' });
});

it('finds and opens no room that is closed to agents, by its name or by its id', async () => {
  mocks.rooms.mockResolvedValue({ rooms: [{ id: 'r1', name: 'Pay review', agentsRead: false }], messages: [] });
  mocks.room.mockImplementation(async (id: string) => ({ id, agentsRead: id !== 'r1' }));
  expect(await goTo('room', 'pay')).toEqual({ kind: 'none', others: [] });
  expect(await goTo('room', '', 'r1')).toEqual({ kind: 'none' });
  expect(path()).toBe('/session/s1');
  mocks.rooms.mockResolvedValue({ rooms: [{ id: 'r1', name: 'Pay review', agentsRead: false }, { id: 'r2', name: 'Pay day', agentsRead: true }], messages: [] });
  expect(await goTo('room', 'pay')).toEqual({ kind: 'moved', path: '/messages/r2' });
});
