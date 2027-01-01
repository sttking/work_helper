import { act, cleanup, fireEvent, render } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { Shell } from './Shell';

// The sidebar on its own, beside a screen with something to press.
let phone: boolean;
let widthChange: ((e: { matches: boolean }) => void) | null;

beforeEach(() => {
  phone = false;
  widthChange = null;
  Object.defineProperty(window, 'matchMedia', {
    configurable: true,
    writable: true,
    value: () => ({ matches: phone, addEventListener: (_: string, fn: typeof widthChange) => { widthChange = fn; }, removeEventListener() {} }),
  });
  vi.stubGlobal('fetch', vi.fn(async (url: string) => new Response(JSON.stringify(url === '/api/sessions' ? { items: [] } : {}), { status: 200 })));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  delete (window as { matchMedia?: unknown }).matchMedia;
  window.localStorage.clear();
});

function shell(onScreenClick = () => {}) {
  return render(
    <Shell path="/session/c1" title="" apps={[]}>
      <button type="button" data-testid="on-screen" onClick={onScreenClick}>on screen</button>
    </Shell>,
  );
}

const toggle = () => document.getElementById('gnbToggle') as HTMLButtonElement;
const state = () => ({
  collapsed: document.documentElement.classList.contains('gnb-collapsed'),
  signOut: document.querySelector('aside.gnb [data-testid="sign-out"]') !== null,
  expanded: toggle().getAttribute('aria-expanded'),
});

// Ported from web_quvi gnb-collapse-storage-blocked.test.mjs.
// incident — 2026-10-29 (#2551): in a browser with site data blocked, folding threw from localStorage: the sidebar folded and
// sign-out disappeared with it. With storage blocked only the memory is lost.
describe('with site storage blocked', () => {
  beforeEach(() => {
    const blocked = () => { throw new Error('SecurityError: The operation is insecure.'); };
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(blocked);
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(blocked);
    vi.spyOn(Storage.prototype, 'removeItem').mockImplementation(blocked);
  });

  test('the toggle still folds the sidebar and back again, sign-out in it all along', () => {
    shell();
    expect(state()).toEqual({ collapsed: false, signOut: true, expanded: 'true' });

    fireEvent.click(toggle());
    expect(state()).toEqual({ collapsed: true, signOut: true, expanded: 'false' });

    fireEvent.click(toggle());
    expect(state()).toEqual({ collapsed: false, signOut: true, expanded: 'true' });
  });

  test('widening from a phone falls back to no memory (unfolded)', () => {
    phone = true;
    shell();
    expect(state().collapsed).toBe(true);

    act(() => widthChange!({ matches: false }));
    expect(state()).toEqual({ collapsed: false, signOut: true, expanded: 'true' });
  });
});

// Ported from web_quvi gnb-phone-panel-outside-tap.test.mjs.
// incident — 2026-11-18: the rail panel unfolded on a phone took taps inside windows standing over it (modal, confirm, session
// warning) as outside taps, so the window stayed and the button the person pressed only answered the second time. A tap outside
// folds the panel and stops there; a tap inside a window over it reaches that window. (The original's account modal has no
// counterpart; quring-web's modal is `.modal`.)
describe('the rail panel unfolded on a phone', () => {
  function unfolded(onScreenClick?: () => void) {
    phone = true;
    shell(onScreenClick);
    fireEvent.click(toggle());
    expect(state().collapsed).toBe(false);
  }

  test('a tap outside it folds it, and the tap does not reach the screen beneath', () => {
    const pressed = vi.fn();
    unfolded(pressed);

    fireEvent.click(document.querySelector('[data-testid="on-screen"]')!);

    expect(state().collapsed).toBe(true);
    expect(pressed).not.toHaveBeenCalled();
  });

  for (const layer of ['modal-overlay', 'modal', 'confirm-dialog', 'session-timeout-dim', 'session-timeout-expired', 'toast']) {
    test(`a tap inside a window standing over it (.${layer}) reaches that window and leaves the panel open`, () => {
      unfolded();
      const over = document.body.appendChild(Object.assign(document.createElement('div'), { className: layer }));
      const button = over.appendChild(document.createElement('button'));
      const pressed = vi.fn();
      button.addEventListener('click', pressed);

      fireEvent.click(button);

      expect(pressed).toHaveBeenCalledTimes(1);
      expect(state().collapsed).toBe(false);
      over.remove();
    });
  }
});

// invariant — SHL-I6: however many apps there are, 새 앱 만들기 and the messages to check stand outside the part that scrolls with them.
test('the apps scroll by themselves: the new-app button and the messages to check are outside', () => {
  shell();
  const menu = document.querySelector('[data-testid="rail-menu"]')!;
  expect(menu.querySelector('[data-testid="rail-explore"]')).not.toBeNull();
  expect(menu.querySelector('[data-testid="rail-new-app"], [data-testid="to-check"]')).toBeNull();
  expect(document.querySelector('.gnb-nav [data-testid="rail-new-app"]')).not.toBeNull();
  expect(document.querySelector('.gnb-nav [data-testid="to-check"]')).not.toBeNull();
});
