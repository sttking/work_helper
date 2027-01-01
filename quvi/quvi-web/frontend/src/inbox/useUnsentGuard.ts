import { useEffect, useRef } from 'react';
import { confirmDialog } from '../components/ConfirmDialog';
import { holdsUnsent } from '../desktop/unsent';
import { t } from '../i18n';
import { setLeaveGuard } from '../shell/router';

/**
 * Leaving with an answer picked or written and not sent asks first — from the first character, and not for a card already
 * answered, handed over or closed. `unsent` is read at the moment of leaving, so it must answer from current state (a ref),
 * and it must be synchronous: a move with nothing to lose happens in the same tick. The browser's own prompt covers a reload
 * or a closed tab.
 */
export function useUnsentGuard(unsent: () => number[]): void {
  const read = useRef(unsent);
  read.current = unsent;
  useEffect(() => {
    setLeaveGuard({
      needsConfirm: () => read.current().length > 0,
      confirm: () => confirmDialog(
        t('inbox.leave.body', { what: t('inbox.leave.answer', { ids: read.current().map((id) => `#${id}`).join(', ') }) }),
        { title: t('inbox.leave.title'), confirmLabel: t('inbox.leave.discard'), cancelLabel: t('inbox.leave.stay'), danger: true },
      ),
    });
    const warn = (e: BeforeUnloadEvent) => {
      if (read.current().length === 0) return;
      e.preventDefault();
      e.returnValue = '';
    };
    window.addEventListener('beforeunload', warn);
    const letGo = holdsUnsent(() => read.current().length > 0);
    return () => {
      letGo();
      setLeaveGuard(null);
      window.removeEventListener('beforeunload', warn);
    };
  }, []);
}
