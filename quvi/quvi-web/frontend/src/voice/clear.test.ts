// Purpose: invariant — neither the voice's panel nor its logo lies on the cards that wait or under a view of the desktop app, and a logo the person dragged stays put.
import { expect, it } from 'vitest';
import { clearOf, clearOfView, STRIP, type Box } from './clear';

const box = (left: number, top: number, right: number, bottom: number): Box => ({ left, top, right, bottom });
const meets = (a: Box, b: Box) => a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom;

const screens = {
  desk: { view: { width: 1280, height: 800 }, logo: box(1204, 632, 1260, 688), card: (top: number) => box(395, top, 1145, 691) },
  phone: { view: { width: 390, height: 780 }, logo: box(322, 576, 378, 632), card: (top: number) => box(16, top, 374, 625) },
};

for (const [name, { view, logo, card }] of Object.entries(screens)) {
  it.each([590, 400, 330, 150, 90])(`on a ${name}, a card that begins at %i is covered by nothing`, (top) => {
    const { lift, panel } = clearOf(card(top), logo, false, view);
    const stands = { ...logo, top: logo.top - lift, bottom: logo.bottom - lift };
    expect(meets(stands, card(top))).toBe(false);
    expect(stands.top).toBeGreaterThanOrEqual(0);
    // At the logo, or where there is room.
    if (panel === null) return expect(meets(box(12, stands.top - 190, 378, stands.top - 10), card(top))).toBe(false);
    const bottom = panel.bottom === undefined ? panel.top! + panel.maxHeight : view.height - panel.bottom;
    const room = box(panel.left, bottom - panel.maxHeight, panel.left + panel.width, bottom);
    expect(meets(room, card(top)) || meets(room, stands)).toBe(false);
    // The state and the buttons, which end the voice.
    expect(panel.maxHeight).toBeGreaterThanOrEqual(88);
    expect([room.left >= 0, room.top >= 0, room.right <= view.width, room.bottom <= view.height]).toEqual([true, true, true, true]);
  });
}

it('leaves the logo where the person put it, on a card too, and moves the panel', () => {
  const { lift, panel } = clearOf(screens.desk.card(400), box(900, 560, 956, 616), true, screens.desk.view);
  expect(lift).toBe(0);
  expect(panel).toMatchObject({ bottom: 410, room: 'full' });
});

it('tells how high the panel may grow at the logo, where a card or the edge of the screen is near', () => {
  const { view } = screens.desk;
  expect(clearOf(box(395, 100, 1145, 300), box(1000, 600, 1056, 656), true, view)).toEqual({ lift: 0, panel: null, height: 280 });
  expect(clearOf(box(395, 300, 1145, 691), box(1000, 240, 1056, 290), false, view)).toEqual({ lift: 0, panel: null, height: 222 });
});

it('changes nothing where the card is out of the way', () => {
  expect(clearOf(box(300, 400, 800, 691), screens.desk.logo, false, screens.desk.view)).toEqual({ lift: 0, panel: null });
});

it.each([[1280, 763], [1920, 1040], [900, 600]])('stands off a view that the app draws above the page, in a window of %i by %i', (width, height) => {
  const room = box(260, 81, width, height);
  for (const place of [null, { x: 700, y: 400 }]) {
    const { at, panel } = clearOfView(room, place, { width });
    const logo = box(at!.x, at!.y, at!.x + 56, at!.y + 56);
    expect(meets(logo, room)).toBe(false);
    // The app's asks begin 62 px down and leave 220 px at the bottom.
    expect([logo.top >= 0, logo.bottom <= 62, logo.right <= width]).toEqual([true, true, true]);
    expect(panel!.bottom! + panel!.maxHeight).toBeLessThanOrEqual(STRIP);
    expect(STRIP).toBeLessThanOrEqual(220);
  }
});

it('leaves the logo where the person put it, beside such a view', () => {
  expect(clearOfView(box(260, 81, 1280, 763), { x: 100, y: 500 }, { width: 1280 }).at).toBeUndefined();
});
