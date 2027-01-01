import { useEffect, useId, useRef, useState } from 'react';
import type { CSSProperties } from 'react';
import { flushSync } from 'react-dom';
import { createRoot } from 'react-dom/client';
import { useHoldsUnsent } from '../desktop/unsent';
import { t } from '../i18n';
import { cx } from './cx';
import { takeDown } from './takeDown';

/** The longest secret the box takes (a private key file's text fits). */
const MAX_LENGTH = 8192;

export interface SecretInputOptions {
  /** The name of the field being filled — also the box's accessible name. */
  field: string;
  /** What it belongs to (a DB Source's name), said in the sentence above the box. */
  target?: string;
}

interface ViewProps extends SecretInputOptions {
  /** The typed value, or `null` for cancel. The box is already empty when this is called. */
  onDone: (value: string | null) => void;
  closing?: boolean;
  /** Drawn where it stands and listens to no key — for a specimen page. */
  inline?: boolean;
  style?: CSSProperties;
}

/**
 * The dialog's markup and keys. Screens call `secretInputDialog()`; this is exported for the specimen page.
 *
 * The value lives in the uncontrolled input only: no state, attribute or dataset holds it, and the box is emptied before the
 * dialog reports back, so the closing animation never shows it. The character count is the only thing state keeps.
 */
export function SecretInputDialogView({ field, target, onDone, closing, inline, style }: ViewProps) {
  const inputRef = useRef<HTMLInputElement>(null);
  const [length, setLength] = useState(0);
  const [shown, setShown] = useState(false);
  // The browser asks before a reload from the first character, not only once the value is handed over.
  useHoldsUnsent(length > 0 && !inline, true);
  const titleId = useId();
  const messageId = useId();
  const done = useRef(onDone);
  done.current = onDone;

  function finish(accept: boolean) {
    const input = inputRef.current;
    const value = accept && input && input.value.length > 0 ? input.value : null;
    if (input) input.value = '';
    done.current(value);
  }

  useEffect(() => {
    if (inline) return;
    inputRef.current?.focus();
    // Window capture, first of all: this opens above other dialogs, and a key that leaks moves the one beneath. A key a layer
    // above already used (a sign-out notice) is not taken, so what was typed with it is not thrown away.
    const onKey = (ev: globalThis.KeyboardEvent) => {
      if (ev.defaultPrevented) return;
      if (ev.key === 'Escape') {
        ev.preventDefault();
        ev.stopPropagation();
        finish(false);
      } else if (ev.key === 'Enter' && document.activeElement === inputRef.current && (inputRef.current?.value.length ?? 0) > 0) {
        ev.preventDefault();
        ev.stopPropagation();
        finish(true);
      }
    };
    window.addEventListener('keydown', onKey, true);
    return () => window.removeEventListener('keydown', onKey, true);
  }, [inline]);

  return (
    <div className={cx('confirm-dialog', closing && 'confirm-dialog--closing')} style={style}>
      <div className="confirm-dialog__container" role="dialog" aria-modal={inline ? undefined : true}
        aria-labelledby={titleId} aria-describedby={messageId}>
        <div className="confirm-dialog__header">
          <h3 className="confirm-dialog__title" id={titleId}>{t('secretInput.title')}</h3>
        </div>
        <div className="confirm-dialog__body">
          <p className="confirm-dialog__message" id={messageId}>{t('secretInput.message', { field, target: target ?? '' })}</p>
          <div className="confirm-dialog__secret">
            <input ref={inputRef} type={shown ? 'text' : 'password'} className="settings-input confirm-dialog__secret-input"
              autoComplete="off" spellCheck={false} maxLength={MAX_LENGTH} aria-label={field}
              onChange={(ev) => setLength(ev.target.value.length)} />
            <button type="button" className="button button--secondary button--sm"
              onClick={() => { setShown(!shown); inputRef.current?.focus(); }}>
              {t(shown ? 'secretInput.hide' : 'secretInput.reveal')}
            </button>
          </div>
          <small className="confirm-dialog__secret-count">{t('secretInput.length', { n: length })}</small>
        </div>
        <div className="confirm-dialog__footer">
          <button type="button" className="button button--dark button--md confirm-dialog__cancel" onClick={() => finish(false)}>
            {t('part.cancel')}
          </button>
          <button type="button" className="button button--primary button--md confirm-dialog__confirm" disabled={length === 0}
            onClick={() => finish(true)}>
            {t('secretInput.done')}
          </button>
        </div>
      </div>
    </div>
  );
}

// Matches the closing animation in confirm-dialog.css.
const CLOSE_MS = 150;

/**
 * The one masked box every secret a person types goes through — resolves with the typed value, or `null` on cancel or Esc.
 * Focus returns to the opener. The caller keeps the value in memory and sends it in a request body only: never in an
 * attribute, `dataset`, storage, the address, the console or an error message.
 */
export function secretInputDialog(opts: SecretInputOptions): Promise<string | null> {
  return new Promise((resolve) => {
    const restoreTo = document.activeElement as HTMLElement | null;
    const host = document.createElement('div');
    document.body.appendChild(host);
    const root = createRoot(host);
    let settled = false;
    const finish = (value: string | null) => {
      if (settled) return;
      settled = true;
      draw(true);
      if (restoreTo && document.contains(restoreTo)) restoreTo.focus();
      resolve(value);
      takeDown(root, host, CLOSE_MS);
    };
    // The closing draw drops the key listener, so the fading dialog does not take the next key.
    const draw = (closing: boolean) => flushSync(() => root.render(
      <SecretInputDialogView {...opts} closing={closing} inline={closing} onDone={finish} />,
    ));
    draw(false);
  });
}
