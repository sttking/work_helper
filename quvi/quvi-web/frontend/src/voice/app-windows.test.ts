import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { offerCards } from '../screen/cards';
import type { AppWindow } from '../screen/windows';
import { Surface } from './surface';
import { Writing } from './writing';

// incident - with the desktop app's approval up, the voice said only that the person has to press it by hand: it could not say what the
// window asked, nor mark its button. It reads those windows, marks the button there and never answers one.
// Rule: QAP-C36

const auth = vi.hoisted(() => ({ authFetch: vi.fn() }));
vi.mock('../auth/token', async (load) => ({ ...await load<object>(), ...auth }));
vi.mock('../screen/places', () => ({ goTo: vi.fn(), listedOn: vi.fn(), addressNow: () => '/', PLACES: ['home'] }));

const run: AppWindow = { id: 4, about: 'Run on dev1', shown: true, lines: ['Command to run', 'systemctl restart app'],
  buttons: [{ name: 'Reject', answers: 'reject' }, { name: 'Run it', answers: 'approve' }], fields: [{ name: 'Why not (optional)', writable: true }] };
const code: AppWindow = { id: 5, about: 'Sign in to prod1', shown: false, lines: ['a', 'b', 'c', 'd'], buttons: [{ name: 'Send', answers: 'approve' }], fields: [{ name: 'Code', writable: false }] };

const asks = { now: vi.fn(), read: vi.fn(), mark: vi.fn(), write: vi.fn() };
const surface = new Surface({ tell: vi.fn(), idle: () => true, leave: () => false, onWalk: vi.fn(), onStep: vi.fn() });
const mark = async (args: Record<string, unknown>) => {
  surface.spokenTo();
  return surface.run('ready_button', args);
};

beforeEach(() => {
  document.body.innerHTML = '';
  asks.now.mockResolvedValue({ open: [{ about: 'Run on dev1', since: 1 }], ended: [] });
  asks.read.mockResolvedValue([run, code]);
  asks.mark.mockResolvedValue('marked');
  asks.write.mockResolvedValue('written');
  (window as { quringNative?: unknown }).quringNative = { asks };
});
afterEach(() => {
  surface.close();
  delete (window as { quringNative?: unknown }).quringNative;
  vi.clearAllMocks();
});

it('says what the window before the person asks, and of one behind it how it begins', async () => {
  const { desktopWindows } = (await surface.run('on_screen', {})).result as { desktopWindows: { windows: AppWindow[] } };
  expect(desktopWindows.windows).toMatchObject([{ about: 'Run on dev1', lines: run.lines }, { about: 'Sign in to prod1', lines: ['a', 'b', 'c'] }]);
  expect((await surface.run('read_cards', { card: 'prod1' })).result).toMatchObject({ desktopWindows: { windows: [{ lines: code.lines }] } });
});

it.each([['approve', 'Run it'], ['Run it', 'Run it'], ['reject', 'Reject']])('marks the button that is called %s in the window they see', async (name, button) => {
  expect(await mark({ name })).toMatchObject({ outcome: 'marked', result: { marked: true, ready: false, button: { name: button } } });
  expect(asks.mark).toHaveBeenCalledWith(4, button);
});

it('asks which one is meant when a button of the page is called the same, and marks by what it gave', async () => {
  document.body.innerHTML = '<main><form><h2>Budget</h2><button data-answers="approve">Send it</button></form></main>';
  const told = await mark({ name: 'approve' }) as { outcome: string; result: { buttons: { ref: string; name: string }[] } };
  expect(told.outcome).toBe('several');
  expect(told.result.buttons.map((b) => b.name)).toEqual(['Run it', 'Send it']);
  expect(asks.mark).not.toHaveBeenCalled();
  expect(await mark({ ref: told.result.buttons[0].ref })).toMatchObject({ outcome: 'marked' });
  expect(asks.mark).toHaveBeenCalledWith(4, 'Run it');
});

it('takes the mark there away when another is asked for, and says when the window waits behind or has gone', async () => {
  await mark({ name: 'approve' });
  asks.mark.mockResolvedValue('behind');
  expect(await mark({ name: 'send' })).toMatchObject({ result: { marked: false } });
  expect(asks.mark).toHaveBeenCalledWith(4, '');
  asks.mark.mockResolvedValue('gone');
  expect(await mark({ name: 'approve' })).toMatchObject({ outcome: 'gone', result: { marked: false } });
});

it('writes the reason as it was said into the field that takes words, and into none for a code', async () => {
  const writing = new Writing({ unknownIn: () => [] });
  const write = (field: string) => writing.run({ text: 'not in the daytime', asking: '', source: 'said', field }, [{ text: 'not in the daytime', written: false } as never]);
  expect((await write('Why not')).result).toMatchObject({ ok: true, wrote: 'not in the daytime' });
  expect(asks.write).toHaveBeenCalledWith(4, 'not in the daytime');
  expect((await write('Code')).result).toHaveProperty('error');
  expect(asks.write).toHaveBeenCalledTimes(1);
});

it('is told the names of the PC only when that window is asked about, and not for a card', async () => {
  const grant: AppWindow = { id: 7, about: 'Open a folder', shown: true, lines: ['May I see this folder?'], buttons: [], onAsking: ['names'] };
  const whole: AppWindow = { ...grant, lines: [...grant.lines, 'D:\\Pay'], onAsking: undefined };
  asks.read.mockImplementation(async (id?: number) => (id === 7 ? [whole] : [grant]));
  const told = async (tool: string, args: object) => JSON.stringify((await surface.run(tool, { ...args })).result);
  for (const first of [await told('on_screen', {}), await told('read_cards', {})]) {
    expect(first).toContain('onAsking');
    expect(first).not.toContain('Pay');
  }
  const gone = offerCards(() => [{ kind: 'confirmation', about: 'Clean the folder', no: '3', drawn: true, says: {} }]);
  try {
    expect(await told('read_cards', { card: 'folder' })).not.toContain('Pay');
    expect(await told('read_cards', { card: '3' })).not.toContain('Open a folder');
    expect(asks.read).not.toHaveBeenCalledWith(7);
    expect(await told('read_cards', { card: 'Open a folder' })).toContain('Pay');
  } finally {
    gone();
  }
});

it('takes a number for a card, never for a window that has it in its words', async () => {
  asks.read.mockResolvedValue([{ ...run, about: 'Run on dev3', lines: ['curl localhost:3000'] }]);
  document.body.innerHTML = '<main><article class="waiting__card"><h2>Lunch</h2><button data-answers="approve">Send it</button></article></main>';
  let front = '5';
  const draw = () => { front = '3'; document.querySelector('h2')!.textContent = 'Firewall'; };
  const gone = offerCards(() => [
    { kind: 'confirmation', about: 'Lunch', no: '5', drawn: front === '5', says: {} }, { kind: 'confirmation', about: 'Firewall', no: '3', drawn: front === '3', says: {}, show: draw }]);
  try {
    expect(await mark({ name: 'approve', about: '3' })).toMatchObject({ result: { button: { name: 'Send it', about: 'Firewall' } } });
    expect(asks.mark).not.toHaveBeenCalled();
  } finally {
    gone();
  }
});

it('says of an app from before it that the window cannot be read, not that there is none', async () => {
  (window as { quringNative?: unknown }).quringNative = { asks: { now: asks.now } };
  expect((await surface.run('on_screen', {})).result).toMatchObject({ desktopWindowsUnread: { about: ['Run on dev1'] } });
  expect(await mark({ name: 'approve' })).toMatchObject({ outcome: 'none', result: { desktopWindows: ['Run on dev1'] } });
});

// The voice in a browser's tab knew of no such window. The server passes on what it asks of the person's app.
it('reads and marks the windows of the app from a browser as well, and says where they stand', async () => {
  delete (window as { quringNative?: unknown }).quringNative;
  auth.authFetch.mockImplementation(async (_path: string, init: { body: string }) => {
    const { what } = JSON.parse(init.body) as { what: string };
    return new Response(JSON.stringify({ linked: true, reads: true, ...(what === 'read' ? { windows: [run, code] } : { did: what === 'mark' ? 'marked' : 'written' }) }));
  });
  const { desktopWindows } = (await surface.run('on_screen', {})).result as { desktopWindows: { windows: AppWindow[]; next: string } };
  expect(desktopWindows.windows[0]).toMatchObject({ about: 'Run on dev1', lines: run.lines });
  expect(desktopWindows.next).toContain('not on this page');
  expect(await mark({ name: 'approve' })).toMatchObject({ outcome: 'marked', result: { marked: true, ready: false, button: { name: 'Run it' } } });
  expect(JSON.parse(auth.authFetch.mock.lastCall![1].body)).toEqual({ what: 'mark', window: 4, button: 'Run it' });
});

it('says from a browser that the windows cannot be read when the app does not tell, and nothing of an app that is not there', async () => {
  delete (window as { quringNative?: unknown }).quringNative;
  const answers = (told: object) => auth.authFetch.mockImplementation(async () => new Response(JSON.stringify(told)));
  answers({ linked: true, reads: false });
  expect((await surface.run('on_screen', {})).result).toHaveProperty('desktopWindowsUnknown');
  expect(await mark({ name: 'approve' })).toMatchObject({ outcome: 'none', result: { desktopWindowsUnknown: true } });
  answers({ linked: false, reads: false });
  expect((await surface.run('on_screen', {})).result).not.toHaveProperty('desktopWindowsUnknown');
  // A mark on the page's own card waits for this answer, so it is not asked again at each.
  const asked = auth.authFetch.mock.calls.length;
  await mark({ name: 'approve' });
  expect(auth.authFetch).toHaveBeenCalledTimes(asked);
});

// One late answer was followed by a while in which the voice said that there is no such button, with the window up.
it('says that the windows could not be read, not that there is none, for as long as a late app is left alone', async () => {
  delete (window as { quringNative?: unknown }).quringNative;
  const start = performance.now() + 60_000;
  const clock = vi.spyOn(performance, 'now').mockReturnValue(start);
  auth.authFetch.mockRejectedValue(new Error('no answer'));
  expect((await surface.run('on_screen', {})).result).toHaveProperty('desktopWindowsUnknown');
  auth.authFetch.mockImplementation(async () => new Response(JSON.stringify({ linked: true, reads: true, windows: [run] })));
  const asked = auth.authFetch.mock.calls.length;
  expect((await surface.run('on_screen', {})).result).toHaveProperty('desktopWindowsUnknown');
  expect(await mark({ name: 'Run it' })).toMatchObject({ outcome: 'none', result: { desktopWindowsUnknown: true } });
  expect(await mark({ ref: 'window:4:Run it' })).toMatchObject({ outcome: 'none', result: { desktopWindowsUnknown: true } });
  expect(auth.authFetch).toHaveBeenCalledTimes(asked);
  clock.mockReturnValue(start + 15_000);
  const { result } = await surface.run('on_screen', {});
  expect(result).toMatchObject({ desktopWindows: { windows: [{ about: 'Run on dev1' }] } });
  expect(result).not.toHaveProperty('desktopWindowsUnknown');
  clock.mockRestore();
});

// A model that was asked for "the run button" gave the right name and `approve` as its ref, and was told that there is no such button.
it('finds the button by its name when the ref is none that a tool gave', async () => {
  expect(await mark({ name: 'Run it', ref: 'approve' })).toMatchObject({ outcome: 'marked', result: { button: { name: 'Run it' } } });
  expect(await mark({ ref: 'reject' })).toMatchObject({ outcome: 'marked', result: { button: { name: 'Reject' } } });
  expect(await mark({ name: 'Run it', ref: 'i999' })).toMatchObject({ outcome: 'none' });
});
