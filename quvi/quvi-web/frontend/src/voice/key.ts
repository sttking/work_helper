import type { Press } from './press';
import type { SmallShown } from './smallView';

// The key that calls the voice (QAP-C26), as the person wrote it: Ctrl+Shift+Space.

export const NO_KEY = 'off';

/** What `window.quringNative.voice` is (quvi-desktop `QuringNative`). */
export interface NativeVoice {
  key: (key: string) => void;
  on: (cb: (e: { what: 'down' | 'held' | 'up' } | { what: 'taken'; taken: boolean } | { what: 'end' | 'mic' | 'waits' } | { what: 'work'; work: string }) => void) => void;
  show: (shown: NativeShown | null) => void;
  level: (level: number) => void;
}

/** `words`, `person` and `model` are for an app from before `view`, which draws nothing else. */
export interface NativeShown {
  state: string;
  shape?: 'opening' | 'blocked';
  words: string;
  person: string;
  model: string;
  view: SmallShown;
}

export const nativeVoice = (): NativeVoice | undefined => (window as { quringNative?: { voice?: NativeVoice } }).quringNative?.voice;

/** The keys of a press, written as the setting is. `apps/_kit/draft-host.js` and `apps/admin/host.js` write it the same way. */
export function keysOf(e: Pick<KeyboardEvent, 'code' | 'ctrlKey' | 'altKey' | 'shiftKey' | 'metaKey'>): string {
  return `${e.ctrlKey ? 'Ctrl+' : ''}${e.altKey ? 'Alt+' : ''}${e.shiftKey ? 'Shift+' : ''}${e.metaKey ? 'Meta+' : ''}${e.code.replace(/^(Key|Digit)/, '')}`;
}

/** The product's own default, which the server gives where neither the person nor the deployment chose another. */
const FIRST = 'Ctrl+Shift+Space';
// Beside macOS's own keys for the input source (⌃Space, ⌃⌥Space), Ctrl+Shift+Space switches the language when Shift comes late.
// No key of macOS, Safari or Chrome is known on ⌃⇧ with a letter.
const FIRST_ON_MAC = 'Ctrl+Shift+X';

/** The key that holds on this device. A Mac has a default of its own, never stored: one person may use a Mac and a PC. */
export const keyHere = (applied: string, chosen: boolean): string =>
  (!chosen && applied === FIRST && navigator.platform?.startsWith('Mac') ? FIRST_ON_MAC : applied);

/** Whether the server and the desktop app take the key: a letter without Ctrl, Alt or Meta could be typed in no program, and F6 alone goes to what the desktop app asks. */
export const canCall = (key: string): boolean => key !== 'F6' && /^(?=.*(Ctrl|Alt|Meta|F\d))(Ctrl\+)?(Alt\+)?(Shift\+)?(Meta\+)?(Space|[A-Z]|[0-9]|F([1-9]|1[0-2]))$/.test(key);

let inApp: ((down: boolean, left: boolean) => void) | null = null;

/**
 * An app's frame says that the key went down or up in it. Taken only while the person is really pressing something there.
 * `left`: the keyboard left the frame with the key still down.
 */
export function pressedInApp(down: boolean, left = false): void {
  if (down && navigator.userActivation?.isActive === false) return;
  inApp?.(down, left);
}

/** Hears the key while this page has the keyboard. In the desktop app the app tells of the press, and here it is only kept from the page. */
export function watchKey(key: string, press: Press, told: boolean): () => void {
  let down = '';
  // Went down in an app's frame, and its end is not known yet.
  let downInApp = false;
  const last = key.slice(key.lastIndexOf('+') + 1);
  const onDown = (e: KeyboardEvent) => {
    // While another key is being chosen, this one is only a key.
    if (keysOf(e) !== key || 'takesKey' in document.documentElement.dataset) return;
    e.preventDefault();
    e.stopPropagation();
    if (told || e.repeat || down || downInApp) return;
    down = e.code;
    press.down();
  };
  const onUp = (e: KeyboardEvent) => {
    if (downInApp ? e.code.replace(/^(Key|Digit)/, '') !== last : e.code !== down) return;
    down = '';
    downInApp = false;
    e.preventDefault();
    press.up();
  };
  // It may be let go where the page does not learn of it.
  const away = () => {
    if (!down && !downInApp) return;
    down = '';
    downInApp = false;
    press.cancel();
  };
  const forwarded = (isDown: boolean, left: boolean) => {
    if (told) return;
    if (isDown) {
      downInApp = true;
      press.down();
      return;
    }
    if (!downInApp) return;
    // The caret came into this page with the key still down: the key then goes up here.
    if (left && document.hasFocus() && document.activeElement?.tagName !== 'IFRAME') return;
    downInApp = false;
    if (left) press.cancel();
    else press.up();
  };
  inApp = forwarded;
  window.addEventListener('keydown', onDown, true);
  window.addEventListener('keyup', onUp, true);
  window.addEventListener('blur', away);
  return () => {
    if (inApp === forwarded) inApp = null;
    window.removeEventListener('keydown', onDown, true);
    window.removeEventListener('keyup', onUp, true);
    window.removeEventListener('blur', away);
    away();
  };
}
