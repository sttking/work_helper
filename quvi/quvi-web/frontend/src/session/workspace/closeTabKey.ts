import { useEffect, useRef } from 'react';
import { closeAsking, type CanvasState } from '../canvas/CanvasPane';
import { ESC_OWNERS } from '../chat/keybindings';
import { SqlTabs } from './db-sql-tabs';
import { Workspace } from './workspace';

/** Ctrl+W (⌘W) of the desktop app (quvi-desktop main/closeTab.ts), sent also while a page in the Canvas has the keyboard. A browser keeps the key. */
export const CLOSE_TAB = 'quring:close-tab';

// Wider than what takes Esc: 내 설정 and the voice's settings are dialogs of no such class. The find box of the SQL editor calls itself
// a dialog too, and stays in the page while it is closed.
const COVERS = `${ESC_OWNERS}, [role="dialog"]:not([hidden]):not(.find-widget), [role="alertdialog"]:not([hidden])`;
const covered = () => document.querySelector(COVERS) !== null;

/** Once, as the page starts: on every screen, the key is taken while a dialog or a menu is up. Else a window beside the main one closes with it. */
export function keepWindowUnderDialog(): void {
  window.addEventListener(CLOSE_TAB, (e) => { if (covered()) e.preventDefault(); });
}

/**
 * The key closes the tab in front as its close button does. It is taken also when there is nothing to close — not taken, it closes
 * a window opened beside the main one.
 */
export function useCloseTabKey(canvas: CanvasState | undefined): void {
  const now = useRef(canvas);
  now.current = canvas;
  useEffect(() => {
    const onKey = (e: Event) => {
      e.preventDefault();
      // A dialog or a menu that is up has the keyboard — the question of the tab being closed too.
      if (!Workspace.isOpen() || covered()) return;
      if (Workspace.isSqlActive()) {
        const tab = SqlTabs.active();
        if (tab) void SqlTabs.close(tab.id);
      } else if (now.current?.shown) void closeAsking(now.current, now.current.shown);
    };
    window.addEventListener(CLOSE_TAB, onKey);
    return () => window.removeEventListener(CLOSE_TAB, onKey);
  }, []);
}
