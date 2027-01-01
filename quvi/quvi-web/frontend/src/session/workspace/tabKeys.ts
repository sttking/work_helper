import { useEffect, useRef } from 'react';
import { desktopShell } from '../../desktop/api';
import type { CanvasState } from '../canvas/CanvasPane';
import { ESC_OWNERS } from '../chat/keybindings';
import { ClosedTabs } from './closedTabs';
import { SqlTabs } from './db-sql-tabs';
import { Workspace } from './workspace';

type Key = Pick<KeyboardEvent, 'key' | 'code' | 'ctrlKey' | 'altKey' | 'shiftKey' | 'metaKey' | 'repeat'>;
export type TabAction = { do: 'step' | 'move'; by: 1 | -1 } | { do: 'nth'; at: number } | { do: 'reopen' };

const onMac = () => navigator.platform?.startsWith('Mac') === true;

/** Chrome's tab keys, those of its own table for macOS there. Letters and digits by their place: a Korean input method gives no letter. */
export function tabActionOf(e: Key, mac = onMac()): TabAction | null {
  const turn = (by: 1 | -1, moves = false): TabAction => ({ do: moves ? 'move' : 'step', by });
  if (e.ctrlKey && !e.altKey && !e.metaKey) {
    if (e.code === 'Tab') return turn(e.shiftKey ? -1 : 1);
    // By `key`: the number pad has them too, when it is not typing numbers.
    if (e.key === 'PageDown') return turn(1, e.shiftKey);
    if (e.key === 'PageUp') return turn(-1, e.shiftKey);
  }
  if (mac && e.metaKey && !e.ctrlKey) {
    const [next, previous] = e.altKey && !e.shiftKey ? ['ArrowRight', 'ArrowLeft'] : e.shiftKey && !e.altKey ? ['BracketRight', 'BracketLeft'] : [];
    if (e.code === next) return turn(1);
    if (e.code === previous) return turn(-1);
  }
  if (e.altKey || (mac ? !e.metaKey || e.ctrlKey : !e.ctrlKey || e.metaKey)) return null;
  if (e.shiftKey) return e.code === 'KeyT' && !e.repeat ? { do: 'reopen' } : null;
  const digit = /^Digit([1-9])$/.exec(e.code)?.[1] ?? (/^Numpad[1-9]$/.test(e.code) && /^[1-9]$/.test(e.key) ? e.key : undefined);
  if (digit === undefined) return null;
  return { do: 'nth', at: digit === '9' ? -1 : Number(digit) - 1 };
}

export const FRAME_TAB_KEY = 'quring-page-tab-key';

/**
 * Put into a page of the Canvas: the screen does not hear a key pressed there. A key the page took for itself is the page's. Only
 * in the desktop app — in a browser these are the browser's keys.
 */
export const frameTabKeyScript = (): string => (desktopShell() === null ? '' : `<script>addEventListener('keydown', function (e) {
  if (!e.isTrusted || e.defaultPrevented || !(e.ctrlKey || e.metaKey) || !/^(Tab|KeyT|Page(Up|Down)|(Digit|Numpad)[1-9]|Arrow(Left|Right)|Bracket(Left|Right))$/.test(e.code)) return;
  parent.postMessage({ type: '${FRAME_TAB_KEY}', key: e.key, code: e.code, ctrlKey: e.ctrlKey, altKey: e.altKey, shiftKey: e.shiftKey, metaKey: e.metaKey, repeat: e.repeat }, '*');
});</script>`);

/** One place of the strip: a file or an answer, an SQL tab, or the one that folds an answer's middle queries. */
interface Place { front: boolean; show: () => void; move: (by: 1 | -1) => void }

function strip(canvas: CanvasState | undefined): Place[] {
  const sql = Workspace.isSqlActive();
  return [
    ...(canvas?.tabs ?? []).map((tab) => ({ front: !sql && canvas!.active === tab.key, show: () => canvas!.select(tab.key), move: (by: 1 | -1) => canvas!.move(tab.key, by) })),
    ...SqlTabs.shownCells().map((cell) => {
      const ids = 'mids' in cell ? cell.mids.map((m) => m.id) : [cell.tab.id];
      const active = ids.find((id) => id === SqlTabs.activeId);
      return { front: sql && active !== undefined, show: () => { SqlTabs.activate(active ?? ids[0]); }, move: (by: 1 | -1) => SqlTabs.move(ids[0], by) };
    }),
  ];
}

/** @return whether there was anything to do */
function act(action: TabAction, canvas: CanvasState | undefined): boolean {
  if (document.querySelector(ESC_OWNERS) !== null) return false;
  if (action.do === 'reopen') return reopen(canvas);
  const places = strip(canvas);
  if (!Workspace.isOpen() || places.length < 2) return false;
  const at = places.findIndex((p) => p.front);
  if (action.do === 'move') {
    places[at]?.move(action.by);
    return true;
  }
  let to = action.do === 'nth' ? action.at : at < 0 ? 0 : (at + action.by + places.length) % places.length;
  if (to < 0) to = places.length - 1;
  if (to >= places.length) return false;
  if (to !== at) {
    keepFocus();
    places[to].show();
  }
  return true;
}

function reopen(canvas: CanvasState | undefined): boolean {
  while (ClosedTabs.all.length > 0) {
    const last = ClosedTabs.all[ClosedTabs.all.length - 1];
    if (!Workspace.isOpen() && !last.withPanel) return false;
    ClosedTabs.all = ClosedTabs.all.slice(0, -1);
    // One that stands again already, opened from the conversation meanwhile, is not closed any more.
    if (last.sql ? SqlTabs.reopen(last.sql, last.at) : canvas?.reopen(last.canvas, last.at)) {
      keepFocus();
      return true;
    }
  }
  return false;
}

/** The caret of the strip goes along to the tab in front. That of a page about to be hidden comes back to the screen, which hears the next key. */
function keepFocus(): void {
  const el = document.activeElement;
  if (el?.closest('#dbSqlTabsList')) SqlTabs.focusActive = true;
  else if (el instanceof HTMLIFrameElement) {
    el.blur();
    window.focus();
  }
}

/** Chrome's tab keys on the tabs of the Canvas, in the desktop app. With nothing to do the key is left alone. */
export function useTabKeys(canvas: CanvasState | undefined): void {
  const now = useRef(canvas);
  now.current = canvas;
  useEffect(() => {
    if (desktopShell() === null) return undefined;
    // On the document, before an editor's own keys; on the window before it the voice's key, which the person chose, is taken out.
    const onKey = (e: KeyboardEvent) => {
      const action = e.defaultPrevented ? null : tabActionOf(e);
      if (action === null || !act(action, now.current)) return;
      e.preventDefault();
      e.stopPropagation();
    };
    // Only of the page that has the keyboard, and while the person is really pressing: its code moves no tab by itself.
    const onMessage = (e: MessageEvent) => {
      const said = e.data as (Key & { type?: unknown }) | null;
      if (said?.type !== FRAME_TAB_KEY || navigator.userActivation?.isActive === false) return;
      const frame = document.activeElement;
      if (!(frame instanceof HTMLIFrameElement) || frame.contentWindow !== e.source || !frame.closest('#workspace')) return;
      const action = tabActionOf(said);
      if (action !== null) act(action, now.current);
    };
    document.addEventListener('keydown', onKey, true);
    window.addEventListener('message', onMessage);
    return () => {
      document.removeEventListener('keydown', onKey, true);
      window.removeEventListener('message', onMessage);
      ClosedTabs.clear();
    };
  }, []);
}
