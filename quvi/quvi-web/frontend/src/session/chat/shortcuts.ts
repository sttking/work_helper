import { useEffect } from 'react';
import { navigate } from '../../shell/router';
import { NEW_CONVERSATION_PATH } from '../SessionList';

// The shell's shortcuts (SHL-I7b) that the chat screen answers, with their default keys: Alt+N a new conversation, `/` the
// conversation search. The search box is the shell's — it is asked by a window event.
// A person's own keys are not here: nothing stores them yet, so every person has the defaults.

/** The shell opens the work pane and puts focus in its search box. */
export const SEARCH_WORK = 'quvi:search-work';

export type ShortcutAction = 'newConversation' | 'historySearch';

/** Ctrl, Alt or ⌘ — a key with none of them is not a shortcut while text is being typed. */
function modified(e: KeyboardEvent): boolean {
  return e.ctrlKey || e.altKey || e.metaKey;
}

function typing(target: EventTarget | null): boolean {
  const el = target as HTMLElement | null;
  return !!el?.closest?.('input, textarea, select, [contenteditable="true"], [contenteditable=""]');
}

/** The action a key press asks for, or null. Letters are read by their key position: Option+N on a Mac types a character. */
export function shortcutOf(e: KeyboardEvent): ShortcutAction | null {
  if (e.isComposing || e.repeat) return null;
  if (!modified(e) && typing(e.target)) return null;
  if (e.altKey && !e.ctrlKey && !e.metaKey && !e.shiftKey) {
    return e.code === 'KeyN' ? 'newConversation' : null;
  }
  if (e.key === '/' && !modified(e)) return 'historySearch';
  return null;
}

export function useShellShortcuts(): void {
  useEffect(() => {
    const handle = (e: KeyboardEvent) => {
      if (e.defaultPrevented) return;
      const action = shortcutOf(e);
      if (action === null) return;
      e.preventDefault();
      if (action === 'newConversation') navigate(NEW_CONVERSATION_PATH);
      else window.dispatchEvent(new Event(SEARCH_WORK));
    };
    document.addEventListener('keydown', handle);
    return () => document.removeEventListener('keydown', handle);
  }, []);
}
