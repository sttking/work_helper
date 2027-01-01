import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { lostOnLeaving } from '../desktop/unsent';
import type { Item, Overview } from './api';
import { Market } from './Market';

/**
 * The market: two tabs, each its own list and put-up; a pick sends the revision the person was shown and the alias they
 * typed; a refusal is told in the screen's words; following and moving on are the pick's own buttons; an edit is sent on
 * the revision its content was read from.
 *
 * Rule: MKT-C4, MKT-I3, MKT-I4, MKT-I5, QAP-C27, UX-I24
 */

let calls: { url: string; init?: RequestInit }[];
let routes: Record<string, (init?: RequestInit) => { status?: number; body: unknown }>;

const app = (over: Partial<Item> = {}): Item => ({
  id: '7', kind: 'APP', name: 'notes', maintainer: { id: 'user1', name: 'User One' }, latest: { number: 2, title: 'Notes', bundleHash: 'h2' },
  picks: 1, openProposals: 0, uses: [], ...over,
});
const skill = (over: Partial<Item> = {}): Item => ({
  id: '8', kind: 'SKILL', name: 'weekly', maintainer: { id: 'user2' }, latest: { number: 1, description: 'when weekly', body: 'do it' },
  picks: 0, openProposals: 0, uses: [], ...over,
});

function market(over: Partial<Overview> = {}) {
  routes['GET /api/market'] = () => ({ body: { items: [app(), skill()], adminOf: [], skillsOpen: true, ownSkills: [], ...over } });
}

beforeEach(() => {
  calls = [];
  routes = {};
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    const answer = routes[`${init?.method ?? 'GET'} ${url}`]?.(init) ?? { body: {} };
    return new Response(JSON.stringify(answer.body), { status: answer.status ?? 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const sent = (url: string) => calls.filter((c) => c.url === url && c.init?.method === 'POST').map((c) => JSON.parse(String(c.init?.body)));

test('each tab lists its own kind and has its own put-up', async () => {
  market();
  render(<Market me="user3" onOpenApp={() => undefined} onAppsChanged={() => undefined} />);

  expect(await screen.findByTestId('market-7')).toBeTruthy();
  expect(screen.queryByTestId('market-8')).toBeNull();
  expect(screen.getByTestId('market-put-up').textContent).toBe('Put up an app');

  fireEvent.click(screen.getByTestId('market-tab-skill'));
  expect(await screen.findByTestId('market-8')).toBeTruthy();
  expect(screen.queryByTestId('market-7')).toBeNull();
  fireEvent.click(screen.getByTestId('market-put-up'));
  expect(await screen.findByTestId('market-put-up-skill')).toBeTruthy();
});

test('a pick sends the revision shown and the alias typed, and a clash is told in the screen\'s words', async () => {
  market();
  routes['POST /api/market/7/pick'] = () => ({ status: 409, body: { code: 'market.nameClash', message: 'server words' } });
  const changed = vi.fn();
  render(<Market me="user3" onOpenApp={() => undefined} onAppsChanged={changed} />);

  fireEvent.click(await screen.findByTestId('market-7'));
  fireEvent.change(screen.getByLabelText('Alias'), { target: { value: 'notes-2' } });
  fireEvent.click(screen.getByTestId('market-pick'));

  await waitFor(() => expect(sent('/api/market/7/pick')).toEqual([{ alias: 'notes-2', revision: 2 }]));
  expect(await screen.findByText('You already have this name — pick it under another alias.')).toBeTruthy();
  expect(changed).not.toHaveBeenCalled();
});

test('a held pick behind the latest offers to move on, and the app opens under its alias', async () => {
  market({ items: [app({ mine: { alias: 'notes-2', follows: false, carried: 1, hidden: false } })] });
  routes['POST /api/market/7/pick/move'] = () => ({ body: app({ mine: { alias: 'notes-2', follows: false, carried: 2, hidden: false } }) });
  const open = vi.fn();
  const changed = vi.fn();
  render(<Market me="user3" onOpenApp={open} onAppsChanged={changed} />);

  fireEvent.click(await screen.findByTestId('market-7'));
  fireEvent.click(screen.getByTestId('market-move-on'));
  await waitFor(() => expect(sent('/api/market/7/pick/move')).toEqual([{ revision: 2 }]));
  await waitFor(() => expect(changed).toHaveBeenCalled());

  fireEvent.click(screen.getByTestId('market-open'));
  expect(open).toHaveBeenCalledWith('notes-2');
});

test('where personal Skills are off, a Skill cannot be picked and the screen says why', async () => {
  market({ skillsOpen: false });
  render(<Market me="user3" onOpenApp={() => undefined} onAppsChanged={() => undefined} />);

  fireEvent.click(screen.getByTestId('market-tab-skill'));
  fireEvent.click(await screen.findByTestId('market-8'));
  expect((screen.getByTestId('market-pick') as HTMLButtonElement).disabled).toBe(true);
  expect(screen.getAllByText(/Personal Memory·Skill is off/).length).toBeGreaterThan(0);
});

test('the person offered the maintainer role answers it on the item', async () => {
  market({ items: [app({ offeredTo: { id: 'user3' } })] });
  routes['POST /api/market/7/handover/answer'] = () => ({ body: app({ maintainer: { id: 'user3' } }) });
  render(<Market me="user3" onOpenApp={() => undefined} onAppsChanged={() => undefined} />);

  fireEvent.click(await screen.findByTestId('market-7'));
  fireEvent.click(screen.getByTestId('market-accept'));
  await waitFor(() => expect(sent('/api/market/7/handover/answer')).toEqual([{ accept: true }]));
});

test('an edit begun before a newer revision came is sent on the one it began from, and begun again it starts from the latest', async () => {
  const mine = { alias: 'weekly', follows: false, carried: 1, hidden: false };
  const newer = skill({ mine: { ...mine, follows: true, carried: 2 }, latest: { number: 2, description: 'when monthly', body: 'do more' } });
  market({ items: [skill({ mine })] });
  routes['POST /api/market/8/pick/follow'] = () => {
    market({ items: [newer] });
    return { body: newer };
  };
  routes['POST /api/market/8/proposals'] = () => ({ status: 409, body: { code: 'market.stale', message: 'server words' } });
  render(<Market me="user3" onOpenApp={() => undefined} onAppsChanged={() => undefined} />);
  const body = () => document.getElementById('mk-edit-body') as HTMLTextAreaElement;

  fireEvent.click(screen.getByTestId('market-tab-skill'));
  fireEvent.click(await screen.findByTestId('market-8'));
  fireEvent.click(screen.getByTestId('market-edit'));
  fireEvent.change(body(), { target: { value: 'do it well' } });
  fireEvent.click(screen.getByRole('switch'));
  await screen.findByText('do more');
  fireEvent.click(screen.getByTestId('market-edit-submit'));

  await waitFor(() => expect(sent('/api/market/8/proposals')).toEqual([{ base: 1, note: '', description: 'when weekly', body: 'do it well' }]));
  expect(await screen.findByText(/A newer revision came meanwhile/)).toBeTruthy();
  expect(body().value).toBe('do it well');

  fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
  fireEvent.click(screen.getByTestId('market-edit'));
  expect(body().value).toBe('do more');
  fireEvent.click(screen.getByTestId('market-edit-submit'));
  await waitFor(() => expect(sent('/api/market/8/proposals')[1]).toEqual({ base: 2, note: '', description: 'when monthly', body: 'do more' }));
});

const folderOf = (id: string) => [['manifest.json', JSON.stringify({ id, name: 'Notes' })], ['index.html', '<p>']].map(([name, text]) => {
  const file = new File([text], name);
  // jsdom's files cannot be read as text.
  Object.defineProperties(file, { webkitRelativePath: { value: `${id}/${name}` }, text: { value: async () => text } });
  return file;
});
const pickFolder = (id: string) => fireEvent.change(document.querySelector('input[type="file"]')!, { target: { files: folderOf(id) } });

test('a folder picked to put up or to save, and not sent, is lost on leaving', async () => {
  market();
  render(<Market me="user1" onOpenApp={() => undefined} onAppsChanged={() => undefined} />);
  fireEvent.click(await screen.findByTestId('market-put-up'));
  expect(lostOnLeaving()).toBe(false);
  fireEvent.click(screen.getByTestId('market-put-up-from-folder'));
  pickFolder('notes');
  await waitFor(() => expect(lostOnLeaving()).toBe(true));
  fireEvent.click(screen.getByRole('button', { name: /Back|list/i }));
  fireEvent.click(await screen.findByRole('button', { name: 'Discard and continue' }));
  await waitFor(() => expect(lostOnLeaving()).toBe(false));

  fireEvent.click(await screen.findByTestId('market-7'));
  fireEvent.click(await screen.findByTestId('market-edit'));
  pickFolder('notes');
  await waitFor(() => expect(lostOnLeaving()).toBe(true));
  fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
  expect(lostOnLeaving()).toBe(false);
});

const own = (id: string, over = {}) => ({ id, name: id.toUpperCase(), rail: '', bundleHash: 'h', group: 'mine', changedAt: '2026-03-12T10:20:00Z', starred: false, pinned: false, ...over });
const mine = (q: string, items: unknown[]) => {
  routes[`GET /api/apps?${q === '' ? '' : `q=${q}&`}group=mine&order=changed&page=1&size=20`] = () => ({ body: { items, total: items.length } });
};

test('one of my apps is put up by its id, the latest changed picked at first, and one that reads data says it is not shared', async () => {
  market();
  mine('', [own('orders'), own('stock', { tools: { 'quvi-data': ['ReadDataEndpoint'] } })]);
  routes['POST /api/market/apps'] = () => ({ body: app({ id: '9', name: 'stock-market' }) });
  render(<Market me="user1" onOpenApp={() => undefined} onAppsChanged={() => undefined} />);
  fireEvent.click(await screen.findByTestId('market-put-up'));

  expect(((await screen.findByTestId('market-own-orders')) as HTMLInputElement).checked).toBe(true);
  expect(screen.queryByText(/not shared with it/)).toBeNull();
  expect(lostOnLeaving()).toBe(false);
  fireEvent.click(screen.getByTestId('market-own-stock'));
  expect(screen.getByText(/not shared with it/)).toBeTruthy();
  expect(lostOnLeaving()).toBe(true);
  fireEvent.click(screen.getByTestId('market-put-up-submit'));
  await waitFor(() => expect(sent('/api/market/apps')).toEqual([{ appId: 'stock', requirements: '' }]));
});

test('an app the search hides is not put up, and with no app of mine the folder is still a way', async () => {
  market();
  mine('', [own('orders')]);
  mine('stock', [own('stock')]);
  mine('zzz', []);
  render(<Market me="user1" onOpenApp={() => undefined} onAppsChanged={() => undefined} />);
  fireEvent.click(await screen.findByTestId('market-put-up'));
  await screen.findByTestId('market-own-orders');
  const submit = () => screen.getByTestId('market-put-up-submit') as HTMLButtonElement;
  expect(submit().disabled).toBe(false);

  fireEvent.change(screen.getByLabelText('App to put up', { selector: 'input[type=search]' }), { target: { value: 'stock' } });
  expect(((await screen.findByTestId('market-own-stock')) as HTMLInputElement).checked).toBe(false);
  expect(submit().disabled).toBe(true);
  fireEvent.change(screen.getByLabelText('App to put up', { selector: 'input[type=search]' }), { target: { value: 'zzz' } });
  await waitFor(() => expect(screen.queryByTestId('market-own-stock')).toBeNull());
  fireEvent.click(screen.getByTestId('market-put-up-from-folder'));
  pickFolder('notes');
  await waitFor(() => expect(submit().disabled).toBe(false));
});

test('a skill picked to put up instead of the first is lost on leaving', async () => {
  market({ ownSkills: [{ id: 'a', name: 'one' }, { id: 'b', name: 'two' }] as Overview['ownSkills'] });
  render(<Market me="user1" onOpenApp={() => undefined} onAppsChanged={() => undefined} />);
  fireEvent.click(await screen.findByTestId('market-tab-skill'));
  fireEvent.click(await screen.findByTestId('market-put-up'));
  expect(lostOnLeaving()).toBe(false);
  fireEvent.change(document.getElementById('mk-put-up-skill')!, { target: { value: 'b' } });
  expect(lostOnLeaving()).toBe(true);
});

test('a revision being written is asked about before a tab, a section or the way back takes its place, and staying keeps it', async () => {
  market();
  render(<Market me="user3" onOpenApp={() => undefined} onAppsChanged={() => undefined} />);
  const body = () => document.getElementById('mk-edit-body') as HTMLTextAreaElement | null;
  fireEvent.click(screen.getByTestId('market-tab-skill'));
  fireEvent.click(await screen.findByTestId('market-8'));
  fireEvent.click(screen.getByTestId('market-edit'));
  fireEvent.click(screen.getByTestId('market-section-uses'));
  expect(screen.queryByRole('alertdialog')).toBeNull();
  expect(body()).toBeNull();

  fireEvent.click(screen.getByTestId('market-section-content'));
  fireEvent.click(screen.getByTestId('market-edit'));
  fireEvent.change(body()!, { target: { value: 'do it well' } });
  for (const press of [screen.getByTestId('market-tab-app'), screen.getByTestId('market-section-uses'), screen.getByRole('button', { name: /Back|list/i })]) {
    fireEvent.click(press);
    fireEvent.click(await screen.findByRole('button', { name: 'Stay' }));
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(body()!.value).toBe('do it well');
  }
  fireEvent.click(screen.getByTestId('market-section-uses'));
  fireEvent.click(await screen.findByRole('button', { name: 'Discard and continue' }));
  await waitFor(() => expect(body()).toBeNull());
});
