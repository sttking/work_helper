import { sessionPath } from '../SessionList';
import { navigate } from '../../shell/router';
import { givesOver, handedOver } from '../../screen/overReload';

/** The message a person pressed to go into a work, and how far below the top of the conversation it stood. */
export interface Place {
  row: string;
  y: number;
}

// The history entry carries only a key: a reload keeps the entry's state and drops this map, so a reloaded conversation opens at
// its latest words, but for one asked for in words, which hands its place on. The time of the load keeps a key from before the reload from meaning a new place.
const places = new Map<string, Place>();
const LOADED = Date.now();
let count = 0;

function keep(place: Place): string {
  const key = `${LOADED}-${++count}`;
  places.set(key, place);
  return key;
}

type Marks = { place?: string; cameFrom?: string } | null;
const marks = () => window.history.state as Marks;
const mark = (more: NonNullable<Marks>) => window.history.replaceState({ ...marks(), ...more }, '');

/** The place the history entry on the screen returns to, or null where the conversation opens at its latest words. */
export function placeHere(): Place | null {
  return places.get(marks()?.place ?? '') ?? null;
}

// What stands within so little of the end is read at the end.
const END_PX = 40;
const handed = handedOver<Place & { key: string }>('place');
if (handed) places.set(handed.key, { row: handed.row, y: handed.y });
givesOver('place', (asked) => {
  const area = asked ? document.querySelector<HTMLElement>('.chat-message-area') : null;
  if (!area || area.scrollHeight - area.scrollTop - area.clientHeight < END_PX) return undefined;
  const { top } = area.getBoundingClientRect();
  const row = [...area.querySelectorAll<HTMLElement>('[data-row]')].find((el) => el.getBoundingClientRect().bottom > top);
  if (!row) return undefined;
  const place = { row: row.dataset.row!, y: row.getBoundingClientRect().top - top };
  const key = keep(place);
  mark({ place: key });
  return { ...place, key };
});

const isPlain = (e: { button: number; metaKey: boolean; ctrlKey: boolean; shiftKey: boolean; altKey: boolean }) =>
  e.button === 0 && !e.metaKey && !e.ctrlKey && !e.shiftKey && !e.altKey;

/** What was pressed last: the key of its place and the address it leads to. */
export interface Pressed {
  key: string;
  to: string;
}

/**
 * Call on a press anywhere in the conversation, before the screen moves. Null when the press goes into no other conversation.
 *
 * @param area the scrolling element; the messages in it carry `data-row`
 */
export function pressedIn(area: HTMLElement, e: Parameters<typeof isPlain>[0] & { target: EventTarget }): Pressed | null {
  const link = (e.target as Element).closest?.<HTMLAnchorElement>('a[href^="/session/"]');
  if (!link || link.target || !isPlain(e)) return null;
  // A card of handed-over work stands under its turn and is read after it — the message above it is the one that holds the place.
  const row = [...area.querySelectorAll<HTMLElement>('[data-row]')]
    .filter((el) => el.contains(link) || (el.compareDocumentPosition(link) & Node.DOCUMENT_POSITION_FOLLOWING) !== 0).pop();
  if (!row) return null;
  const key = keep({ row: row.dataset.row!, y: row.getBoundingClientRect().top - area.getBoundingClientRect().top });
  mark({ place: key });
  return { key, to: link.pathname };
}

/**
 * Call when the conversation leaves the screen, the address already being the next one's. A place is kept only for the work it was
 * pressed for: left another way, the conversation opens at its latest words again.
 *
 * @param here the key of the place this entry came with
 */
export function leftFor(pressed: Pressed | null, here: string | undefined): void {
  if (pressed !== null && window.location.pathname === pressed.to) mark({ cameFrom: pressed.key });
  else if (pressed !== null) places.delete(pressed.key);
  if (here !== undefined && here !== pressed?.key) places.delete(here);
}

export const placeKeyHere = (): string | undefined => marks()?.place;

/** The way back at the head of a work. The link itself moves the screen when this work was not opened from a message. */
export function backToPlace(home: string, e: Parameters<typeof isPlain>[0] & { preventDefault(): void }): void {
  const place = places.get(marks()?.cameFrom ?? '');
  if (place === undefined || !isPlain(e)) return;
  e.preventDefault();
  // A key of its own — the entry the person pressed in keeps its place for the browser's back.
  navigate(sessionPath(home), false, { place: keep(place) });
}
