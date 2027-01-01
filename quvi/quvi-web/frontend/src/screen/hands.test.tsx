// invariant - only what changes the view is told of or pressed, by its present name, and nothing is lost by it.
// Rule: QAP-C29
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { act, shownNow } from './hands';

const mocks = vi.hoisted(() => ({ lost: vi.fn(), confirm: vi.fn() }));
vi.mock('../components/ConfirmDialog', () => ({ confirmDialog: mocks.confirm }));
vi.mock('../desktop/unsent', async (load) => ({ ...await load<object>(), lostOnLeaving: mocks.lost }));

const show = (html: string) => { document.body.innerHTML = html; };
const names = () => shownNow().items.map(({ name }) => name);
const refOf = (name: string) => shownNow().items.find((i) => i.name === name)!.ref;
const pressed = (id: string) => {
  const press = vi.fn((e: Event) => e.preventDefault());
  document.getElementById(id)!.addEventListener('click', press);
  return press;
};

beforeEach(() => {
  window.history.replaceState(null, '', '/apps');
  mocks.lost.mockReturnValue(false);
});
afterEach(() => { document.body.replaceChildren(); vi.clearAllMocks(); });

it('tells of nothing that writes, leads out of the console or is not the screen itself', () => {
  show(`<nav><a href="/apps">Rail</a></nav>
    <main>
      <a href="/app/a">Sales</a><a href="/app/b" target="_blank">New tab</a><a href="https://example.com/app/c">Outside</a>
      <a href="/quvi-bot/secret-card/x">Secret</a><a href="/app/d" download>File</a>
      <button>Delete</button><button aria-pressed="false">Star</button><select aria-label="Saved at once"><option>1</option></select>
      <input aria-label="A name"><input type="password" aria-label="Key"><button role="tab" aria-selected="true">Mine</button>
      <button data-looks disabled>Previous</button><button data-looks>Next</button>
      <div data-looks-in><button>Import</button><button aria-pressed="true">All</button><input type="password" aria-label="Key">
        <select aria-label="Order"><option>Name</option><option selected>Newest</option></select></div>
      <div hidden><a href="/app/e">Hidden</a></div>
    </main>`);
  expect(names()).toEqual(['Sales', 'Mine', 'Next', 'All', 'Order']);
  expect(shownNow().items.at(-1)).toMatchObject({ kind: 'choose', value: 'Newest', options: ['Name', 'Newest'] });
});

it('never tells what is typed', () => {
  show('<main><input type="search" aria-label="Find" value="secret words"></main>');
  expect(JSON.stringify(shownNow())).not.toContain('secret');
});

it('presses what was told of, and not what has left the screen since', async () => {
  show('<main><button id="n" data-looks>Next</button></main>');
  const ref = refOf('Next');
  const press = pressed('n');
  expect(await act({ action: 'press', ref })).toEqual({ ok: true });
  expect(press).toHaveBeenCalledOnce();
  document.getElementById('n')!.removeAttribute('data-looks');
  expect(await act({ action: 'press', ref })).toMatchObject({ ok: false });
  show('<main><button id="n" data-looks>Next</button></main>');
  expect(await act({ action: 'press', ref })).toMatchObject({ ok: false });
  expect(press).toHaveBeenCalledOnce();
});

// A row of the work pane is drawn anew each time its task moves on, between the look and the press.
it('opens a link that was drawn anew by where it leads, and never another of its name', async () => {
  show('<main><a id="a" href="/session/w1">Report</a></main>');
  const ref = refOf('Report');
  show('<main><a id="b" href="/session/w2">Report</a><a id="a" href="/session/w1">Report, done</a></main>');
  expect(await act({ action: 'press', ref })).toEqual({ ok: true });
  expect(window.location.pathname).toBe('/session/w1');
  show('<main><a id="b" href="/session/w2">Report</a></main>');
  expect(await act({ action: 'press', ref })).toMatchObject({ ok: false });
  expect(window.location.pathname).toBe('/session/w1');
});

it('asks before what was written is lost, for a link as for a control, and not where nothing is replaced', async () => {
  show('<main><button id="n" data-looks>Next</button><button id="k" data-looks="keeps">Open file</button><a href="/app/a">Sales</a></main>');
  mocks.lost.mockReturnValue(true);
  mocks.confirm.mockResolvedValue(false);
  const press = pressed('n');
  const kept = pressed('k');
  expect(await act({ action: 'press', ref: refOf('Open file') })).toEqual({ ok: true });
  expect(kept).toHaveBeenCalledOnce();
  expect(await act({ action: 'press', ref: refOf('Next') })).toEqual({ ok: false, reason: 'asks' });
  expect(await act({ action: 'press', ref: refOf('Sales') })).toEqual({ ok: false, reason: 'asks' });
  expect(press).not.toHaveBeenCalled();
  expect(window.location.pathname).toBe('/apps');
});

it('leaves only its own controls to a dialog, and no way out of it', async () => {
  show(`<main><button data-looks>Behind</button></main>
    <div aria-modal="true"><button role="tab" id="t">Second</button><a href="/app/a">Sales</a><button>Approve</button></div>`);
  expect(names()).toEqual(['Second', 'Sales']);
  const press = pressed('t');
  expect(await act({ action: 'press', ref: refOf('Second') })).toEqual({ ok: true });
  expect(press).toHaveBeenCalledOnce();
  expect(await act({ action: 'press', ref: refOf('Sales') })).toMatchObject({ ok: false, error: expect.stringContaining('dialog') });
  expect(window.location.pathname).toBe('/apps');
});

it('chooses only an option that is there', async () => {
  show('<main><div data-looks-in><select aria-label="Order"><option value="n">By name</option><option value="d">Newest first</option></select></div></main>');
  const ref = refOf('Order');
  expect(await act({ action: 'choose', ref, value: 'oldest' })).toMatchObject({ ok: false, error: expect.stringContaining('Newest first') });
  expect(await act({ action: 'choose', ref, value: 'newest first' })).toEqual({ ok: true });
  expect(document.querySelector('select')!.value).toBe('d');
});

it('fills a date as it is written, and leaves the one that stands when it is no date', async () => {
  show('<main><div data-looks-in><input type="date" aria-label="From" value="2026-01-01"><input type="number" aria-label="Size"></div></main>');
  const field = document.querySelector('input')!;
  expect(await act({ action: 'type', ref: refOf('From'), value: '2026-12-01' })).toEqual({ ok: true });
  expect(field.value).toBe('2026-12-01');
  expect(await act({ action: 'type', ref: refOf('From'), value: 'December' })).toMatchObject({ ok: false, error: expect.stringContaining('YYYY-MM-DD') });
  expect(field.value).toBe('2026-12-01');
  expect(await act({ action: 'type', ref: refOf('Size'), value: '20' })).toEqual({ ok: true });
  expect(await act({ action: 'type', ref: refOf('From'), value: '' })).toEqual({ ok: true });
  expect(field.value).toBe('');
});
