import { useEffect, useId, useRef } from 'react';
import type { CSSProperties, ReactNode } from 'react';
import { flushSync } from 'react-dom';
import { createRoot } from 'react-dom/client';
import { t } from '../i18n';
import { offerDialog } from '../screen/cards';
import { tellScreen } from '../screen/situation';
import { formatDateTime, useTimePrefs } from '../time';
import { cx } from './cx';
import { takeDown } from './takeDown';
import { useScrimClose } from './useScrimClose';

export interface ConfirmOptions {
  title?: string;
  confirmLabel?: string;
  cancelLabel?: string;
  /** Red confirm button, and focus starts on cancel so a stray Enter does not run the irreversible thing. */
  danger?: boolean;
  /** The dialog asks to approve or reject what these lines say, as a confirmation card does: the voice is told of it as of one. */
  asks?: string[];
  /** Epoch ms the answer is taken until. The dialog shows it, and once it passed says so and can only be closed. */
  until?: number;
  /** Called once when `until` passed unanswered, before the promise resolves false: neither a yes nor a no. */
  onExpired?: () => void;
}

interface ViewProps extends Omit<ConfirmOptions, 'onExpired'> {
  message: ReactNode;
  onConfirm: () => void;
  onCancel: () => void;
  closing?: boolean;
  /** Its time passed: the choices give way to words that say so. */
  expired?: boolean;
  /** Drawn where it stands and listens to no key — for a specimen page. */
  inline?: boolean;
  style?: CSSProperties;
}

/** The dialog's markup and keys. Screens call `confirmDialog()`; this is exported for the specimen page. */
export function ConfirmDialogView({ message, title, confirmLabel, cancelLabel, danger, asks, until, onConfirm, onCancel, closing, expired, inline, style }: ViewProps) {
  const cancelRef = useRef<HTMLButtonElement>(null);
  const confirmRef = useRef<HTMLButtonElement>(null);
  const bodyRef = useRef<HTMLDivElement>(null);
  const boxRef = useRef<HTMLDivElement>(null);
  const titleId = useId();
  const messageId = useId();
  const handlers = useRef({ onConfirm, onCancel });
  handlers.current = { onConfirm, onCancel };
  const scrim = useScrimClose(onCancel);
  const prefs = useTimePrefs();

  useEffect(() => {
    if (inline) return;
    (danger || expired ? cancelRef.current : confirmRef.current)?.focus();
    // Window capture, first of all: this opens over an editing modal, and an Esc that leaks closes that one too. The keydown
    // that opened this has already passed capture, so the Enter that pressed [Save] does not also confirm here.
    const onKey = (ev: globalThis.KeyboardEvent) => {
      if (ev.defaultPrevented) return; // a layer above already used it
      if (ev.key !== 'Escape' && ev.key !== 'Enter') return;
      // A button inside the question (one that unfolds a long value) is pressed by its own Enter, never as the answer.
      if (ev.key === 'Enter' && ev.target instanceof HTMLElement && ev.target.closest('button') && bodyRef.current?.contains(ev.target)) {
        ev.stopPropagation();
        return;
      }
      ev.preventDefault();
      ev.stopPropagation();
      // With the focus in no part of the dialog, as after the voice took it off a button, or with the key still held from before it
      // opened, an Enter was not meant as the answer.
      if (ev.key === 'Enter' && (ev.repeat || !(ev.target instanceof Node && boxRef.current?.contains(ev.target)))) return;
      // Enter on a focused [Cancel] is cancel — taking it as confirm would run the delete the keyboard user declined.
      if (ev.key === 'Enter' && ev.target !== cancelRef.current) handlers.current.onConfirm();
      else handlers.current.onCancel();
    };
    window.addEventListener('keydown', onKey, true);
    return () => window.removeEventListener('keydown', onKey, true);
  }, [inline, danger, expired]);

  return (
    <div
      className={cx('confirm-dialog', closing && 'confirm-dialog--closing')}
      style={style}
      {...scrim}
    >
      <div ref={boxRef} className="confirm-dialog__container" role="alertdialog" aria-modal={inline ? undefined : true}
        aria-labelledby={titleId} aria-describedby={messageId}>
        <div className="confirm-dialog__header">
          <h3 className="confirm-dialog__title" id={titleId}>{title ?? t('part.confirmTitle')}</h3>
        </div>
        <div ref={bodyRef} className="confirm-dialog__body">
          <div className="confirm-dialog__message" id={messageId}>{message}</div>
        </div>
        <div className="confirm-dialog__footer">
          {until !== undefined && (
            <span className="confirm-dialog__until" role="status">
              {expired ? t('confirm.state.expired') : t('confirm.until', { time: formatDateTime(until, prefs) })}
            </span>
          )}
          <button ref={cancelRef} type="button" className="button button--dark button--md confirm-dialog__cancel"
            data-answers={asks && !expired ? 'reject' : undefined} onClick={onCancel}>
            {expired ? t('part.close') : cancelLabel ?? t('part.cancel')}
          </button>
          {!expired && (
            <button ref={confirmRef} type="button"
              className={cx('button button--md confirm-dialog__confirm', danger ? 'button--danger' : 'button--primary')}
              data-answers={asks && 'approve'} onClick={onConfirm}>
              {confirmLabel ?? t('part.confirm')}
            </button>
          )}
        </div>
      </div>
    </div>
  );
}

// Matches the closing animation in confirm-dialog.css.
const CLOSE_MS = 150;

/**
 * Asks before an action — resolves true on confirm, false on cancel, Esc, a scrim click or once `until` passed. Focus returns to
 * the opener.
 */
export function confirmDialog(message: ReactNode, { onExpired, ...opts }: ConfirmOptions = {}): Promise<boolean> {
  return new Promise((resolve) => {
    const restoreTo = document.activeElement as HTMLElement | null;
    const host = document.createElement('div');
    document.body.appendChild(host);
    const root = createRoot(host);
    let settled = false;
    let expired = false;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const gone = tellScreen(() => ({ dialog: [opts.title, typeof message === 'string' ? message : ''].filter(Boolean).join(': ') || t('part.confirmTitle') }));
    const answered = opts.asks && offerDialog({ about: opts.title ?? t('part.confirmTitle'), says: { text: opts.asks, buttons: [
      { name: opts.confirmLabel ?? t('part.confirm'), answers: 'approve' }, { name: opts.cancelLabel ?? t('part.cancel'), answers: 'reject' },
    ] } });
    const timePassed = () => opts.until !== undefined && Date.now() >= opts.until;
    // It stays up to say so: the person may be away when the time passes.
    const expire = () => {
      if (settled || expired) return;
      expired = true;
      answered?.();
      onExpired?.();
      resolve(false);
      draw(false);
    };
    const finish = (answer: boolean) => {
      if (settled) return;
      // The timer stands still while the computer sleeps, so a press can come before it.
      if (!expired && timePassed()) {
        expire();
        return;
      }
      settled = true;
      clearTimeout(timer);
      gone();
      answered?.();
      draw(true);
      if (restoreTo && document.contains(restoreTo)) restoreTo.focus();
      resolve(answer);
      takeDown(root, host, CLOSE_MS);
    };
    const draw = (closing: boolean) => flushSync(() => root.render(
      // `inline` while closing drops the key listener — the fading dialog must not take the next key.
      <ConfirmDialogView message={message} {...opts} closing={closing} expired={expired} inline={closing}
        onConfirm={() => finish(true)} onCancel={() => finish(false)} />,
    ));
    if (timePassed()) {
      expire();
      return;
    }
    draw(false);
    if (opts.until !== undefined) timer = setTimeout(expire, opts.until - Date.now());
  });
}
