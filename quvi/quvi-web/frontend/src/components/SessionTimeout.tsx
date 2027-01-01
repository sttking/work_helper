import { useEffect, useId, useRef } from 'react';
import { createPortal } from 'react-dom';
import { t } from '../i18n';
import { Button } from './Button';
import { Icon } from './Icon';

export type SessionTimeoutState = 'active' | 'warn' | 'expired';

function duration(seconds: number): string {
  const h = Math.floor(seconds / 3600);
  const m = Math.floor((seconds % 3600) / 60);
  if (h > 0 && m > 0) return t('part.sessionTimeout.hoursMinutes', { h, m });
  if (h > 0) return t('part.sessionTimeout.hours', { h });
  return t('part.sessionTimeout.minutes', { m: Math.max(1, m) });
}

interface Props {
  /** `active` draws nothing. The caller keeps the clock; after `onDismiss` it passes `active` until the next activity. */
  state: SessionTimeoutState;
  /** Shown as m:ss while `warn`. */
  secondsLeft: number;
  /** How long unused before the warning — the body says "not used for …". */
  idleSeconds: number;
  onExtend: () => void;
  /** The person chose to sign out; ask about unsaved changes before ending the session. */
  onSignOut: () => void;
  /** The × — closes the warning without extending. */
  onDismiss: () => void;
  onSignInAgain: () => void;
  /** Ended because the same account signed in elsewhere — says so instead of "time ran out". */
  elsewhere?: boolean;
  /** Drawn where it stands, takes no focus and no keys — for a specimen page. */
  inline?: boolean;
}

/**
 * The automatic sign-out notice: a countdown dialog before the end, a full page after it. While the dialog is up any key
 * but Tab extends — the trip to a button differs per person — and Tab stays between its buttons.
 */
export function SessionTimeout({ state, secondsLeft, idleSeconds, onExtend, onSignOut, onDismiss, onSignInAgain, elsewhere, inline }: Props) {
  const ids = useId();
  const modalRef = useRef<HTMLDivElement>(null);
  const extendRef = useRef<HTMLButtonElement>(null);
  const againRef = useRef<HTMLButtonElement>(null);
  const onExtendRef = useRef(onExtend);
  onExtendRef.current = onExtend;

  useEffect(() => {
    if (state !== 'warn' || inline) return;
    const restoreTo = document.activeElement as HTMLElement | null;
    extendRef.current?.focus();
    const onKey = (ev: KeyboardEvent) => {
      if (ev.key === 'Shift') return;
      if (ev.key === 'Tab') {
        const buttons = modalRef.current ? Array.from(modalRef.current.querySelectorAll('button')) : [];
        const first = buttons[0];
        const last = buttons[buttons.length - 1];
        if (ev.shiftKey && document.activeElement === first) { ev.preventDefault(); last.focus(); }
        else if (!ev.shiftKey && document.activeElement === last) { ev.preventDefault(); first.focus(); }
        return;
      }
      // A confirm or input dialog underneath listens on the same window capture; stopImmediatePropagation keeps this key
      // from also approving it (Enter) or closing it (Esc). It only wins over listeners added after this one.
      ev.preventDefault();
      ev.stopImmediatePropagation();
      onExtendRef.current();
    };
    window.addEventListener('keydown', onKey, true);
    return () => {
      window.removeEventListener('keydown', onKey, true);
      if (restoreTo && document.contains(restoreTo)) restoreTo.focus();
    };
  }, [state, inline]);

  useEffect(() => {
    if (state === 'expired' && !inline) againRef.current?.focus();
  }, [state, inline]);

  if (state === 'active') return null;

  const markup = state === 'warn' ? (
    <div className="session-timeout-dim">
      <div ref={modalRef} className="session-timeout-modal" role="alertdialog" aria-modal={inline ? undefined : true}
        aria-labelledby={`${ids}-title`} aria-describedby={`${ids}-body`}>
        <Button variant="ghost" square className="session-timeout-modal__close" aria-label={t('part.close')}
          data-tooltip={t('part.close')} onClick={onDismiss}>
          <Icon name="close" />
        </Button>
        <p className="session-timeout-modal__eyebrow">{t('part.sessionTimeout.eyebrow')}</p>
        <h2 className="session-timeout-modal__title" id={`${ids}-title`}>
          {`${t('part.sessionTimeout.title')} `}
          <em className="session-timeout-modal__count">
            {t('part.sessionTimeout.remaining', { m: Math.floor(secondsLeft / 60), s: String(secondsLeft % 60).padStart(2, '0') })}
          </em>
        </h2>
        <p className="session-timeout-modal__body" id={`${ids}-body`}>{t('part.sessionTimeout.body', { duration: duration(idleSeconds) })}</p>
        <div className="session-timeout-modal__actions">
          <Button variant="secondary" size="lg" onClick={onSignOut}>
            {t('part.sessionTimeout.signOut')}
          </Button>
          <Button ref={extendRef} variant="primary" size="lg" onClick={onExtend}>
            {t('part.sessionTimeout.extend')}
          </Button>
        </div>
        <p className="session-timeout-modal__hint">{t('part.sessionTimeout.anyKey')}</p>
      </div>
    </div>
  ) : (
    <div className="session-timeout-expired" role="alertdialog" aria-modal={inline ? undefined : true} aria-labelledby={`${ids}-expired`}>
      <h2 className="session-timeout-expired__title" id={`${ids}-expired`}>
        {t(elsewhere ? 'part.sessionTimeout.elsewhereTitle' : 'part.sessionTimeout.expiredTitle')}
      </h2>
      <p className="session-timeout-expired__body">{t(elsewhere ? 'part.sessionTimeout.elsewhereBody' : 'part.sessionTimeout.expiredBody')}</p>
      <div className="session-timeout-expired__actions">
        <Button ref={againRef} variant="primary" size="lg" onClick={onSignInAgain}>
          {t('part.sessionTimeout.signInAgain')}
        </Button>
      </div>
    </div>
  );
  return inline ? markup : createPortal(markup, document.body);
}
