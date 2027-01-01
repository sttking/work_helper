import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, expect, test, vi } from 'vitest';
import { forgetToken } from '../auth/token';
import { endFind, find } from '../screen/find';
import { drawsAll } from '../screen/find.fixture';
import { askBeforeUnload } from '../desktop/unsent';
import { navigate } from '../shell/router';
import { SecretCardScreen } from './SecretCardScreen';

// invariant — the card an MCP client's link opens is drawn as the console's confirmation card, and a press carries the link's
// card token, not the console card's path: the typed secret travels in that request's body only, and the value an apply issues
// is shown on this page once. Nothing typed or issued is left in an attribute, storage, the address or the console. A card
// that is already answered has nothing to press, and a refused Apply leaves the card usable.
// (web_quvi's quvibot-secret-card-page test, ported to the platform's calls.) Leaving with a secret not applied, or an issued value
// not copied, asks first and names it, never the value.
// Rule: UX-I24

const TOKEN = 'eyJqIjoiMSJ9.tag';
const TYPED = 'pa55-typed-by-the-person';
const ISSUED = 'qk_live_issued_once';
const PAGE = '/quvi-bot/secret-card';

const shown = {
  card: { tool: 'EditResources', versionId: 7, arguments: { area: 'dbSources', op: 'add', values: { dbType: 'POSTGRESQL', dbUserPw: { secret: true } } } },
  targets: ['postgresql://db.example.com/sales'],
  lead: 'Adds the DB Source "Sales".',
  says: ['Its tables can be read right away.'],
  changes: [{ target: 'dbType', to: 'POSTGRESQL', shown: { name: 'DBMS', from: '(none)', to: 'PostgreSQL', rawTo: 'POSTGRESQL' } }],
  secretFields: ['dbUserPw'],
  secretNames: { dbUserPw: 'Password' },
  warning: 'Existing rows are overwritten.',
};

interface Call { url: string; method: string; body: unknown }
let calls: Call[];
let reads: () => Response;
let applies: (n: number) => Response;
let cancels: () => Response;
let applied: number;

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
const open = (view: unknown = shown, answered = false) => () => json({ card: view, expiresAt: Date.now() + 60_000, answered });

const sentences: string[] = [];

beforeAll(askBeforeUnload);

beforeEach(() => {
  calls = [];
  applied = 0;
  sentences.length = 0;
  reads = open();
  applies = () => json({ result: { id: '12' }, issued: [] });
  cancels = () => json({});
  forgetToken();
  window.history.replaceState(null, '', `${PAGE}?card=${TOKEN}`);
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/api/auth/token') return json({ accessToken: 'tok', expiresIn: 300 });
    calls.push({ url, method: init?.method ?? 'GET', body: init?.body === undefined ? undefined : JSON.parse(String(init.body)) });
    if (url.startsWith('/api/secret-cards/apply')) return applies(++applied);
    if (url.startsWith('/api/secret-cards/cancel')) return cancels();
    if (url.startsWith('/api/secret-cards')) return reads();
    return json({}, 404);
  }));
  for (const level of ['log', 'info', 'warn', 'error', 'debug'] as const) {
    vi.spyOn(console, level).mockImplementation((...args: unknown[]) => { sentences.push(args.map(String).join(' ')); });
  }
});
afterEach(() => {
  act(() => { document.querySelectorAll<HTMLButtonElement>('.confirm-dialog:not(.confirm-dialog--closing) .confirm-dialog__cancel').forEach((b) => b.click()); });
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  document.body.innerHTML = '';
});

const apiCalls = () => calls.filter((c) => c.url.startsWith('/api/secret-cards'));

// The page's own address, the DOM (text and every attribute), the stores and the console — a typed or issued value is in none.
function nowhere(value: string) {
  expect(document.documentElement.outerHTML).not.toContain(value);
  expect(window.location.href).not.toContain(value);
  expect(JSON.stringify({ ...window.localStorage })).not.toContain(value);
  expect(JSON.stringify({ ...window.sessionStorage })).not.toContain(value);
  expect(sentences.join('\n')).not.toContain(value);
}

async function drawn() {
  render(<SecretCardScreen />);
  return screen.findByTestId('secret-card-card');
}

async function typeSecret(field = 'dbUserPw', value = TYPED) {
  const row = document.querySelector(`[data-secret-field="${field}"]`)!;
  act(() => { fireEvent.click(within(row as HTMLElement).getByRole('button')); });
  const input = document.querySelector<HTMLInputElement>('.confirm-dialog__secret-input')!;
  act(() => { fireEvent.change(input, { target: { value } }); });
  act(() => { fireEvent.click(document.querySelector<HTMLButtonElement>('.confirm-dialog__confirm')!); });
  await waitFor(() => expect(row.textContent).toContain(`Entered · ${value.length} characters`));
}

// The closing dialog stays on screen for its fade — buttons are looked up in the card.
const button = (name: 'Apply' | 'Cancel') => within(screen.getByTestId('secret-card-card')).getByRole('button', { name }) as HTMLButtonElement;
const press = async (name: 'Apply' | 'Cancel') => {
  fireEvent.click(button(name));
};

test('the page reads the card with the link\'s token and draws the console card, a secret field without a value', async () => {
  const card = await drawn();

  expect(apiCalls()).toEqual([{ url: `/api/secret-cards?card=${encodeURIComponent(TOKEN)}`, method: 'GET', body: undefined }]);
  expect(card.textContent!.startsWith('Adds the DB Source "Sales".Its tables can be read right away.')).toBe(true);
  expect([...card.querySelectorAll('td')].map((td) => td.textContent)).toEqual(['DBMS', '(none)', 'PostgreSQL']);
  expect(card.querySelector('details')!.textContent).toContain('POSTGRESQL');
  expect(card.textContent).toContain('Existing rows are overwritten.');
  const row = card.querySelector('[data-secret-field="dbUserPw"]')!;
  expect(row.textContent).toContain('Password Value needed');
  expect(screen.getByText('Values are typed and shown on this page only. After Apply or Cancel, go back to the MCP client.')).toBeTruthy();
});

test('Apply posts the token and the typed value in the body only, and what it issued is shown once, on this page', async () => {
  applies = () => json({ result: { id: '12' }, issued: [{ name: 'callKey', value: ISSUED }] });
  await drawn();
  await typeSecret();
  nowhere(TYPED);
  await press('Apply');

  const issued = await screen.findByTestId('secret-card-issued');
  expect(issued.textContent).toContain(ISSUED);
  expect(issued.textContent).toContain('Shown only now');
  expect(screen.getByText('Applied. The issued value is shown once, on this card only, and is not kept in the conversation.')).toBeTruthy();
  const post = apiCalls().find((c) => c.method === 'POST')!;
  expect(post).toEqual({ url: '/api/secret-cards/apply', method: 'POST', body: { card: TOKEN, secrets: { dbUserPw: TYPED } } });
  nowhere(TYPED);
  // The issued value is drawn as text of the box and of the copy bar — it is in no attribute, store, address or console line.
  expect([...document.querySelectorAll('*')].flatMap((el) => [...el.attributes].map((a) => a.value)).join('\n')).not.toContain(ISSUED);
  expect(window.location.href).not.toContain(ISSUED);
  expect(JSON.stringify({ ...window.localStorage, ...window.sessionStorage })).not.toContain(ISSUED);
  expect(sentences.join('\n')).not.toContain(ISSUED);
  // Nor is it found on the screen, or told beside what is.
  drawsAll();
  const main = document.body.appendChild(document.createElement('main'));
  main.append(issued.closest('body > div')!);
  expect((await find(ISSUED)).kind).toBe('none');
  expect((await find('Applied')).kind).toBe('ok');
  await endFind();
  // Nothing is left to press once it applied.
  expect(button('Apply').disabled).toBe(true);
  expect(button('Cancel').disabled).toBe(true);
});

test('Apply on a card with nothing issued says it applied and shows no issued box', async () => {
  await drawn();
  await typeSecret();
  await press('Apply');

  expect(await screen.findByText('Applied.')).toBeTruthy();
  expect(screen.queryByTestId('secret-card-issued')).toBeNull();
});

test('Apply asks nothing of the server until every secret field is filled, and says which is missing', async () => {
  await drawn();
  await press('Apply');

  expect(screen.getByText('Enter the secret first — Password')).toBeTruthy();
  expect(apiCalls().filter((c) => c.method === 'POST')).toEqual([]);
});

test('Cancel posts the token and nothing else, drops what was typed, and writes nothing', async () => {
  await drawn();
  await typeSecret();
  await press('Cancel');

  expect(await screen.findByText('Cancelled — nothing was changed.')).toBeTruthy();
  expect(apiCalls().filter((c) => c.method === 'POST')).toEqual([{ url: '/api/secret-cards/cancel', method: 'POST', body: { card: TOKEN } }]);
  nowhere(TYPED);
  expect(button('Apply').disabled).toBe(true);
});

test('a refused Apply keeps the card open: the server\'s sentence shows, the typed value stays, and pressing again goes through', async () => {
  applies = (n) => (n === 1 ? json({ code: 'input.invalid', message: 'The connection test failed: host unreachable.' }, 400) : json({ result: {}, issued: [] }));
  await drawn();
  await typeSecret();
  await press('Apply');

  expect(await screen.findByText('Not applied — The connection test failed: host unreachable.')).toBeTruthy();
  expect(button('Apply').disabled).toBe(false);
  expect(screen.getByTestId('secret-card-card').querySelector('[data-secret-field="dbUserPw"]')!.textContent).toContain('Entered');

  await press('Apply');
  expect(await screen.findByText('Applied.')).toBeTruthy();
  const posts = apiCalls().filter((c) => c.method === 'POST');
  expect(posts.map((p) => p.body)).toEqual([{ card: TOKEN, secrets: { dbUserPw: TYPED } }, { card: TOKEN, secrets: { dbUserPw: TYPED } }]);
  nowhere(TYPED);
});

test('a link that names its data server sends that name with the read, the Apply and the Cancel', async () => {
  window.history.replaceState(null, '', `${PAGE}?card=${TOKEN}&server=b-data`);
  await drawn();
  await typeSecret();
  await press('Apply');
  expect(await screen.findByText('Applied.')).toBeTruthy();
  cleanup();
  await drawn();
  await press('Cancel');
  expect(await screen.findByText('Cancelled — nothing was changed.')).toBeTruthy();

  const read = { url: `/api/secret-cards?card=${TOKEN}&server=b-data`, method: 'GET', body: undefined };
  expect(apiCalls()).toEqual([
    read,
    { url: '/api/secret-cards/apply', method: 'POST', body: { card: TOKEN, server: 'b-data', secrets: { dbUserPw: TYPED } } },
    read,
    { url: '/api/secret-cards/cancel', method: 'POST', body: { card: TOKEN, server: 'b-data' } },
  ]);
});

test('an answered card is not drawn and only says so', async () => {
  reads = open(shown, true);
  render(<SecretCardScreen />);

  expect(await screen.findByText('This card was already answered — ask again from the MCP client to redo it.')).toBeTruthy();
  expect(screen.queryByTestId('secret-card-card')).toBeNull();
  expect(screen.queryByRole('button', { name: 'Apply' })).toBeNull();
});

test('an expired, invalid or someone else\'s link shows the server\'s sentence and no card', async () => {
  reads = () => json({ code: 'input.invalid', message: 'This card has expired — ask again from the MCP client.' }, 400);
  render(<SecretCardScreen />);

  expect(await screen.findByText('This card has expired — ask again from the MCP client.')).toBeTruthy();
  expect(screen.queryByTestId('secret-card-card')).toBeNull();
  expect(document.documentElement.outerHTML).not.toContain(TOKEN);
});

test('an address without a card token asks nothing and says to come through the link', () => {
  window.history.replaceState(null, '', PAGE);
  render(<SecretCardScreen />);

  expect(screen.getByText('This card cannot be opened — come here through the link the MCP client opened.')).toBeTruthy();
  expect(apiCalls()).toEqual([]);
});

test('a read that never reached the server says so without the address in the words', async () => {
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url === '/api/auth/token') return json({ accessToken: 'tok', expiresIn: 300 });
    throw new Error(`Failed to fetch ${url}`);
  }));
  render(<SecretCardScreen />);

  expect(await screen.findByText('Could not connect to the server. Try again in a moment.')).toBeTruthy();
  expect(document.documentElement.outerHTML).not.toContain(TOKEN);
});

test('a card for a setting that issues a secret and takes none has no field to fill and applies with the token alone', async () => {
  const issuing = {
    card: { tool: 'EditResources', versionId: 7, arguments: { area: 'signupCodes', op: 'add', values: {} } },
    targets: ['Signup Code'],
    changes: [{ target: 'name', to: 'spring', shown: { name: 'Name', from: '(none)', to: 'spring' } }],
    issues: ['code'],
  };
  reads = open(issuing);
  applies = () => json({ result: {}, issued: [{ name: 'code', value: ISSUED }] });
  const card = await drawn();

  expect(card.querySelector('[data-secret-field]')).toBeNull();
  expect(card.textContent).toContain('Name');
  await press('Apply');
  expect((await screen.findByTestId('secret-card-issued')).textContent).toContain(ISSUED);
  expect(apiCalls().find((c) => c.method === 'POST')!.body).toEqual({ card: TOKEN });
});

test('a card that deletes presses with the danger Apply, and a card with a secret to re-enter changes the button\'s words', async () => {
  reads = open({ ...shown, card: { ...shown.card, arguments: { area: 'dbSources', op: 'delete', id: 3 } } });
  await drawn();
  expect(button('Apply').className).toContain('button--danger');
  await typeSecret();
  expect(within(document.querySelector('[data-secret-field="dbUserPw"]') as HTMLElement).getByRole('button').textContent).toBe('Enter again');
});

// Whether the browser would ask before a reload or a closed tab.
function unloadAsks() {
  const e = new Event('beforeunload', { cancelable: true });
  window.dispatchEvent(e);
  return e.defaultPrevented;
}

// Tries another screen, stays, and gives back what the person was asked.
async function askedOnLeaving() {
  let went = true;
  act(() => { went = navigate('/apps'); });
  expect(went).toBe(false);
  const ask = screen.getByRole('alertdialog');
  const said = ask.textContent!;
  fireEvent.click(within(ask).getByRole('button', { name: 'Stay' }));
  await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
  expect(window.location.pathname).toBe(PAGE);
  return said;
}

test('leaving with a secret entered and not applied asks first, by the field\'s name; a cancelled card holds nothing', async () => {
  await drawn();
  expect(unloadAsks()).toBe(false);
  await typeSecret();
  expect(unloadAsks()).toBe(true);
  const said = await askedOnLeaving();
  expect(said).toContain('Entered but not applied, and will be lost: Password');
  expect(said).not.toContain('What you wrote or attached');
  nowhere(TYPED);

  await press('Cancel');
  await screen.findByText('Cancelled — nothing was changed.');
  expect(unloadAsks()).toBe(false);
  expect(navigate('/apps')).toBe(true);
});

test('a secret still being typed in its box is asked about before a reload, and not once the box is cancelled', async () => {
  await drawn();
  fireEvent.click(screen.getByRole('button', { name: 'Enter value' }));
  act(() => { fireEvent.change(document.querySelector('.confirm-dialog__secret-input')!, { target: { value: TYPED } }); });
  expect(unloadAsks()).toBe(true);
  act(() => { fireEvent.click(document.querySelector('.confirm-dialog__cancel')!); });
  expect(unloadAsks()).toBe(false);
});

test('leaving with an issued value asks first, by its name, until every one is copied', async () => {
  applies = () => json({ result: {}, issued: [{ name: 'callKey', value: ISSUED }, { name: 'code', value: 'second-issued' }] });
  vi.stubGlobal('navigator', { ...window.navigator, clipboard: { writeText: vi.fn(async () => undefined) } });
  await drawn();
  await typeSecret();
  await press('Apply');
  const copies = within(await screen.findByTestId('secret-card-issued')).getAllByRole('button', { name: 'Copy' });
  const said = await askedOnLeaving();
  expect(said).toContain('cannot be shown again once you leave: callKey, code');
  expect(said).not.toContain(ISSUED);
  expect(said).not.toContain('Entered but not applied');

  await act(async () => { fireEvent.click(copies[0]); });
  expect(await askedOnLeaving()).toContain('once you leave: code.');
  await act(async () => { fireEvent.click(copies[1]); });
  expect(unloadAsks()).toBe(false);
  expect(navigate('/apps')).toBe(true);
});
