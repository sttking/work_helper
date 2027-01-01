import { useEffect, useRef, type RefObject } from 'react';
import { Workspace } from '../workspace/workspace';

// web_quvi chat-js/chat/keybindings.js, the parts that apply to the conversation pane:
//   Ctrl/Cmd + Shift + O : to the chat input
//   Escape               : stop the running answer, whose waiting words then open the next one — only from the input or its submit button, and only when no window,
//                          menu or confirm is up (that Esc is theirs); else end the result panel's full screen. The
//                          report/dashboard shortcuts have no screen here.

// Things that take Esc for themselves. A menu closes on the same keydown without preventDefault, so whether one was up is
// caught at capture time — otherwise the Esc that closed it would also stop the answer.
export const ESC_OWNERS = '.ctx-menu:not([hidden]), .menu__list:not([hidden]), .confirm-dialog, .modal';

interface Options {
  input: RefObject<HTMLTextAreaElement | null>;
  submit: RefObject<HTMLButtonElement | null>;
  /** A turn is running and can be stopped (the submit button is the stop button). */
  canStop: boolean;
  onStop: () => void;
}

export function useChatKeybindings({ input, submit, canStop, onStop }: Options): void {
  // The listeners are bound once; the latest values are read through refs.
  const latest = useRef({ canStop, onStop });
  latest.current = { canStop, onStop };

  useEffect(() => {
    let escOwnedElsewhere = false;
    const capture = (e: KeyboardEvent) => {
      if (e.key === 'Escape') escOwnedElsewhere = document.querySelector(ESC_OWNERS) !== null;
    };
    const handle = (e: KeyboardEvent) => {
      if (e.isComposing) return;
      if (e.key === 'Escape') {
        // keyCode 229 is the macOS Korean IME's cancel-composition Esc — isComposing can arrive false.
        if (escOwnedElsewhere || e.defaultPrevented || e.repeat || e.keyCode === 229) return;
        if (document.querySelector('.confirm-dialog, .modal')) return;
        if (latest.current.canStop && (e.target === input.current || e.target === submit.current)) {
          e.preventDefault();
          latest.current.onStop();
          return;
        }
        // The Esc of a field being edited (the SQL editor) is that field's — it closes the suggestions or undoes the edit.
        if ((e.target as Element | null)?.closest?.('.monaco-editor, [contenteditable="true"]')) return;
        if (Workspace.exitFull()) e.preventDefault();
        return;
      }
      if ((e.ctrlKey || e.metaKey) && e.shiftKey && (e.key === 'O' || e.key === 'o')) {
        e.preventDefault();
        // The result panel covering the conversation steps aside first — full screen ends. On a phone the conversation is the
        // strip docked below the panel: there only its composer opens, and closing the panel is the strip's own button.
        if (Workspace.isDockFolded() || (Workspace.isChatHidden() && !Workspace.isChatDocked())) {
          if (Workspace.isChatDocked()) Workspace.askInDock(true);
          else Workspace.applyFull(false);
          // The pane is inert until it is drawn uncovered.
          requestAnimationFrame(() => input.current?.focus({ preventScroll: true }));
          return;
        }
        input.current?.focus({ preventScroll: true });
      }
    };
    document.addEventListener('keydown', capture, true);
    document.addEventListener('keydown', handle);
    return () => {
      document.removeEventListener('keydown', capture, true);
      document.removeEventListener('keydown', handle);
    };
  }, [input, submit]);
}
