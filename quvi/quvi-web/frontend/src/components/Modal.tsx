import { useEffect, useId, useRef } from 'react';
import type { HTMLAttributes, KeyboardEvent, PointerEvent as ReactPointerEvent, ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { t } from '../i18n';
import { AlertIcon } from './Alert';
import { cx } from './cx';
import { Icon } from './Icon';
import { useScrimClose } from './useScrimClose';

const FOCUSABLE = 'a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]),'
  + ' [tabindex]:not([tabindex="-1"])';

function focusables(root: Element): HTMLElement[] {
  // offsetParent is null for hidden nodes — and for every node in jsdom, which has no layout; there `hidden` is the only signal.
  return Array.from(root.querySelectorAll<HTMLElement>(FOCUSABLE)).filter((n) => !n.closest('[hidden]'));
}

/** A Tab that leaves an open modal lets the person work the screen behind it unseen — wrap it at both ends. */
function trapTab(root: Element, ev: KeyboardEvent | globalThis.KeyboardEvent) {
  const nodes = focusables(root);
  if (nodes.length === 0) return;
  const first = nodes[0];
  const last = nodes[nodes.length - 1];
  if (ev.shiftKey && (document.activeElement === first || !root.contains(document.activeElement))) {
    ev.preventDefault();
    last.focus();
  } else if (!ev.shiftKey && (document.activeElement === last || !root.contains(document.activeElement))) {
    ev.preventDefault();
    first.focus();
  }
}

// Dragging by the header (web_quvi chat-js/chat/modal-drag.js) — to write while reading the answer behind. Once moved, the
// scrim lets presses through to the page behind, so a click there no longer closes it; × and Esc still do. Closing unmounts
// the box, so the next opening is centred again.
// Pressing these inside the header is their own job, not a drag.
const NOT_A_HANDLE = 'button, a, input, select, textarea, label, [role="button"], .info-tip';
// What stays on screen when dragged out (px): enough header to grab it again.
export const KEEP_VISIBLE = 96;
export const HEADER_KEEP = 48;
// Below this a press is a click — pressing the title alone does not lift the box off its scrim.
export const DRAG_THRESHOLD = 4;
// A phone's modal takes the whole width; there is nowhere to move it (the chat's mobile edge).
const NARROW = '(max-width: 767px)';

function clamp(v: number, min: number, max: number): number {
  return Math.min(Math.max(v, min), max);
}

function startDrag(overlay: HTMLElement, box: HTMLElement, e: ReactPointerEvent) {
  const rect = box.getBoundingClientRect();
  const dx = e.clientX - rect.left;
  const dy = e.clientY - rect.top;
  const startX = e.clientX;
  const startY = e.clientY;
  let moving = false;

  const onMove = (ev: PointerEvent) => {
    if (!moving) {
      if (Math.hypot(ev.clientX - startX, ev.clientY - startY) < DRAG_THRESHOLD) return;
      moving = true;
      // The width is pinned as it is — turning fixed changes what the width is measured against.
      box.style.width = `${rect.width}px`;
      overlay.classList.add('modal--floating');
    }
    box.style.left = `${clamp(ev.clientX - dx, KEEP_VISIBLE - rect.width, window.innerWidth - KEEP_VISIBLE)}px`;
    box.style.top = `${clamp(ev.clientY - dy, 0, window.innerHeight - HEADER_KEEP)}px`;
  };
  const onUp = () => {
    document.removeEventListener('pointermove', onMove);
    document.removeEventListener('pointerup', onUp);
    document.removeEventListener('pointercancel', onUp);
    document.body.classList.remove('modal-dragging');
  };
  document.addEventListener('pointermove', onMove);
  document.addEventListener('pointerup', onUp);
  document.addEventListener('pointercancel', onUp);
  // Text passed over while dragging is not selected.
  document.body.classList.add('modal-dragging');
}

interface Props extends Omit<HTMLAttributes<HTMLDivElement>, 'title'> {
  open: boolean;
  onClose: () => void;
  title: ReactNode;
  /** Right end of the footer — the cancel/confirm buttons. */
  footer?: ReactNode;
  footerLeft?: ReactNode;
  /**
   * The footer line for a refused save or a check's result — above the buttons, never scrolled away. Pass `''` to keep the
   * line's place while there is nothing to say; omit it for a modal that has no such line.
   */
  message?: ReactNode;
  /** What `message` says: a refusal unless told otherwise, `success` or `warning` for a check's result. */
  messageTone?: 'error' | 'success' | 'warning';
  /** `false` drops the × — for a result that must not close until the person has taken it (the parent also ignores Esc). */
  closable?: boolean;
  size?: 'lg' | 'xl' | 'wide' | 'diff';
  scroll?: boolean;
  /** Fixes the height so the footer stays put across steps; use with `scroll`. */
  tall?: boolean;
  medium?: boolean;
  app?: boolean;
  /** Drawn where it stands instead of over the page, and takes no focus — for a specimen page. */
  inline?: boolean;
  /**
   * Not draggable — a dragged modal lets presses through to the page behind, so a choice that must be made before the page is
   * used (a purpose picked before any question) stays on its scrim.
   */
  pinned?: boolean;
  /** Rises from the bottom edge at the full width, where a thumb reaches — for a choice on a phone. Never dragged. */
  sheet?: boolean;
}

/**
 * Esc, a click that starts and ends on the scrim, and the × all call `onClose`; the parent decides whether to close.
 * Opening moves focus inside (an `autoFocus` child wins, else the body's first control, else the footer's last button) and
 * closing returns it to where it was.
 */
export function Modal({ open, onClose, title, footer, footerLeft, message, messageTone = 'error', closable = true, size, scroll, tall, medium, app, inline, pinned, sheet, className, children, ...rest }: Props) {
  const containerRef = useRef<HTMLDivElement>(null);
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;
  const scrim = useScrimClose(() => onCloseRef.current());
  const titleId = useId();

  useEffect(() => {
    if (!open || inline) return;
    const restoreTo = document.activeElement as HTMLElement | null;
    const box = containerRef.current;
    if (box && !box.contains(document.activeElement)) {
      const body = box.querySelector('.modal__body');
      const footerButtons = box.querySelectorAll<HTMLElement>('.modal__footer-right button:not([disabled])');
      const target = (body && focusables(body)[0]) || footerButtons[footerButtons.length - 1] || focusables(box)[0] || box;
      target.focus();
    }
    return () => {
      // The opener may have gone meanwhile (the list was redrawn).
      if (restoreTo && document.contains(restoreTo)) restoreTo.focus();
    };
  }, [open, inline]);

  if (!open) return null;

  const onHeaderDown = (ev: ReactPointerEvent<HTMLDivElement>) => {
    const target = ev.target as Element;
    if (ev.button !== 0 || window.matchMedia?.(NARROW).matches || target.closest(NOT_A_HANDLE)) return;
    const box = containerRef.current;
    const overlay = box?.parentElement;
    if (!box || !overlay) return;
    ev.preventDefault();
    startDrag(overlay, box, ev);
  };

  const onKeyDown = (ev: KeyboardEvent<HTMLDivElement>) => {
    // A key a field already took (an autocomplete closing its list) is not the modal's.
    if (ev.defaultPrevented || inline) return;
    if (ev.key === 'Escape') {
      ev.preventDefault();
      onCloseRef.current();
    } else if (ev.key === 'Tab' && containerRef.current) {
      trapTab(containerRef.current, ev);
    }
  };

  const markup = (
    <div
      className={cx('modal', (scroll || sheet) && 'modal--scroll', sheet && 'modal--sheet', medium && 'modal--medium', app && 'modal--app', className)}
      {...scrim}
      onKeyDown={onKeyDown}
      {...rest}
    >
      <div
        ref={containerRef}
        className={cx('modal__container', size && `modal__container--${size}`, tall && 'modal__container--tall')}
        role="dialog"
        aria-modal={inline ? undefined : true}
        aria-labelledby={titleId}
        tabIndex={-1}
      >
        <div className={cx('modal__header', !app && 'modal__header--bar', !inline && !pinned && !sheet && 'modal__header--grip')}
          onPointerDown={inline || pinned || sheet ? undefined : onHeaderDown}>
          <h2 className="modal__title" id={titleId}>{title}</h2>
          {closable && (
            <button type="button" className="modal__close" aria-label={t('part.close')} onClick={() => onCloseRef.current()}>
              <Icon name="close" />
            </button>
          )}
        </div>
        <div className="modal__body">{children}</div>
        {(footer !== undefined || footerLeft !== undefined) && (
          <div className={cx('modal__footer', message !== undefined && 'modal__footer--message',
            message !== undefined && footerLeft === undefined && 'modal__footer--message-inline')}>
            {message !== undefined && (
              <p data-test-result className={cx('alert', 'alert--compact', `alert--${messageTone}`)} role="alert" hidden={!message}>
                <AlertIcon tone={messageTone} /><span className="alert__message">{message}</span>
              </p>
            )}
            <div className="modal__footer-left">{footerLeft}</div>
            <div className="modal__footer-right">{footer}</div>
          </div>
        )}
      </div>
    </div>
  );
  return inline ? markup : createPortal(markup, document.body);
}
