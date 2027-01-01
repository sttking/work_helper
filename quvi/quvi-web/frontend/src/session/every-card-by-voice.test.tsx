import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { askToCall } from '../host/askToCall';
import { withdraw } from '../screen/ready';
import { SECRET_CARD_PATH } from '../secretcard/path';
import { START_VOICE } from '../voice/asked';
import { Surface } from '../voice/surface';
import type { CanvasState } from './canvas/CanvasPane';
import { WaitingDock, type WaitingCardsState } from './WaitingCards';
import type { ConfirmationEntry, SessionCard } from './types';

// invariant - whatever a card asks to confirm, the voice is told the buttons that answer it as they are called there, and marks the one
// that is said, also while the page is behind, the keyboard is in a frame, or other cards wait. It presses none.
// Rule: QAP-C31, QAP-C33

vi.mock('../screen/places', () => ({ goTo: vi.fn(), listedOn: vi.fn(), addressNow: () => '/', PLACES: ['home'], hold: vi.fn(), leaveFor: vi.fn() }));

type MayHave = { [K in keyof ConfirmationEntry]-?: Record<string, never> extends Pick<ConfirmationEntry, K> ? K : never }[keyof ConfirmationEntry];
const oneOf = (...titles: string[]) => titles.map((title) => ({ const: title, title }));
/** One of each part a card may have. A part that is added has to be put here, or this does not compile. */
const PARTS: Record<MayHave, Partial<ConfirmationEntry>> = {
  summary: { summary: ['Merge #7'] },
  rowCap: { rowCap: 100 },
  expiresAt: { expiresAt: Date.now() + 600_000 },
  no: { no: '8' },
  origin: { origin: 'model' },
  changes: { tool: 'EditSettings', changes: [{ target: 'enabled', from: 'false', to: 'true', edit: { type: 'boolean', default: true } }, { target: 'limit', from: '1', to: '2' }] },
  warning: { warning: 'It cannot be undone' },
  secretFields: { tool: 'EditSettings', secretFields: ['password'] },
  form: { form: { required: ['go'], properties: { go: { type: 'string', title: 'Decision', oneOf: oneOf('Merge', 'Fix', 'Fix & Push') } } } },
  author: {},
  visibility: {},
  decidedAt: {},
  page: { page: `${SECRET_CARD_PATH}?id=1` },
  preview: { preview: { sessionId: 'work', workflowId: 'w', callId: 'x' } },
  message: { message: { to: 'Team room', kind: 'group', text: 'The build is out' } },
  arguments: { arguments: ['path: /srv'] },
  sections: { sections: [{ name: 'Goes with it', items: ['Index on sales'] }] },
  source: { source: 'data (data.example)' },
  secretNames: { tool: 'EditSettings', secretFields: ['password'], secretNames: { password: 'Password' } },
};
const CARDS: Record<string, Partial<ConfirmationEntry>> = {
  ...PARTS,
  'a form picked before it is sent': { form: { properties: { a: { type: 'string', title: 'A', oneOf: oneOf('One', 'Two') }, b: { type: 'boolean', title: 'B' } } } },
  'a form with a secret': { ...PARTS.form, secretFields: ['key'] },
  'attaching a remote server': { form: { required: ['host'], properties: { host: { type: 'string', title: 'Host', oneOf: oneOf('dev1', 'dev2'), 'x-quring-picker': 'remote-server' }, dir: { type: 'string', title: 'Directory' } } } },
  'a picture': { changes: [{ target: 'logo', from: '', to: '', picture: { field: 'logo' } }] },
  'opening the microphone': { tool: START_VOICE },
};

const card = (id: string, more: Partial<ConfirmationEntry>): SessionCard => ({ sessionId: 'work', workflowId: `w-${id}`, about: `work ${id}`, at: 1,
  card: { type: 'confirmation', id, no: id, tool: 'decide', state: 'waiting', ...more } });
const stand = (...cards: SessionCard[]) => render(
  <main><WaitingDock sessionId="home" named strip={false} onAmend={vi.fn()} fileCard={() => null} canvas={{ shown: null } as unknown as CanvasState}
    state={{ cards, answered: [], sending: () => () => undefined, end: vi.fn(), issuedOf: () => undefined, taken: vi.fn(), again: vi.fn() } as WaitingCardsState} /></main>);

const surface = new Surface({ tell: vi.fn(), idle: () => true, leave: () => false, onWalk: vi.fn(), onStep: vi.fn() });
type Told = { cards: { drawn: boolean; says: { buttons: { name: string }[] } }[] };
const buttonsTold = async () => ((await surface.run('read_cards', {})).result as Told).cards.find((one) => one.drawn)!.says.buttons.map((one) => one.name);
const mark = async (name: string) => {
  surface.spokenTo();
  let done: unknown;
  await act(async () => { done = (await surface.run('ready_button', { name })).result; });
  return { done: done as { marked: boolean }, on: document.querySelector<HTMLElement>('[data-ready]') };
};
const nameOf = (el: HTMLElement) => (el.querySelector('.choice-list__title') ?? el).textContent!.trim();
const drawnCard = () => document.querySelector<HTMLElement>('.waiting__card:not([hidden])')!;
const answering = () => [...drawnCard().querySelectorAll<HTMLElement>('[data-answers], .choice-list__button')];

const WHILE: Record<string, () => void> = {
  'in front': () => undefined,
  'the page is behind': () => { vi.spyOn(document, 'hasFocus').mockReturnValue(false); },
  'the keyboard is in a frame': () => { document.body.appendChild(document.createElement('iframe')).focus(); },
};

let sent: ReturnType<typeof vi.fn>;
// Inside the app, whose windows are read without the server: what is sent here is an answer.
beforeEach(() => {
  (window as { quringNative?: unknown }).quringNative = { asks: { read: async () => [] } };
  sent = vi.fn(() => new Promise(() => undefined));
  vi.stubGlobal('fetch', sent);
  vi.spyOn(document, 'hasFocus').mockReturnValue(true);
});
afterEach(() => { withdraw(); cleanup(); document.body.replaceChildren(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });
const decided = () => sent.mock.calls.filter(([url, init]) => url !== '/api/auth/token' && (init as RequestInit | undefined)?.method === 'POST');

describe.each(Object.entries(CARDS))('a card with %s', (_, more) => {
  it('is told with the buttons that stand on it, and each is marked by its name', async () => {
    stand(card('1', more), card('2', {}));
    const names = answering().map(nameOf);
    expect(names.length).toBeGreaterThan(1);
    expect((await buttonsTold()).sort()).toEqual([...names].sort());
    for (const [when, stands] of Object.entries(WHILE)) {
      stands();
      for (const [i, name] of names.entries()) {
        const { done, on } = await mark(name);
        expect([when, name, done.marked, on === answering()[i]]).toEqual([when, name, true, true]);
      }
    }
    expect(decided()).toEqual([]);
  });
});

it('marks both answers of the dialog that asks before a tool of an app is called', async () => {
  void askToCall({ title: 'Call a tool?', confirmLabel: 'Call it', cancelLabel: 'Do not call' })(['Send the report'], 'app' as never);
  for (const name of ['approve', 'Call it', 'reject', 'Do not call']) expect((await mark(name)).done.marked).toBe(true);
  expect(screen.getByRole('alertdialog')).toBeTruthy();
});
