// Where the person dragged the logo to, in this browser. Null is its own place: above the composer, at the side of the thumb.

export interface Place { x: number; y: number }

const KEY = 'quring.voice.place';
const SIZE = 56;
const EDGE = 8;

/** The logo's upper left corner with the pointer in its middle, all of it on the screen. */
export function placeAt(x: number, y: number): Place {
  const within = (at: number, room: number) => Math.max(EDGE, Math.min(at - SIZE / 2, room - SIZE - EDGE));
  return { x: within(x, window.innerWidth), y: within(y, window.innerHeight) };
}

export function rememberPlace(place: Place | null): void {
  if (place) localStorage.setItem(KEY, JSON.stringify(place));
}

export function rememberedPlace(): Place | null {
  try {
    const { x, y } = JSON.parse(localStorage.getItem(KEY) ?? '') as Place;
    // The window may be smaller than it was.
    return Number.isFinite(x) && Number.isFinite(y) ? placeAt(x + SIZE / 2, y + SIZE / 2) : null;
  } catch {
    return null;
  }
}
