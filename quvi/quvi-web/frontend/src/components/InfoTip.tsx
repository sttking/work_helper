import { useCallback, useEffect, useId, useLayoutEffect, useRef, useState } from 'react';
import type { HTMLAttributes, ReactNode } from 'react';
import { t } from '../i18n';
import { cx } from './cx';

const HAS_POPOVER = typeof HTMLElement !== 'undefined' && typeof HTMLElement.prototype.showPopover === 'function';

// One tip open at a time across the page.
let closeCurrent: (() => void) | null = null;
// A press that starts inside a tip and drags out (selecting the body's text) blurs with no relatedTarget — not a leave.
let lastDownInTip = false;
if (typeof document !== 'undefined') {
  document.addEventListener('pointerdown', (ev) => {
    lastDownInTip = ev.target instanceof Element && ev.target.closest('.info-tip') !== null;
  }, true);
}

// A mouse click also focuses the i; only a keyboard focus should open it. Engines without `:focus-visible` count every focus.
function focusVisible(el: Element): boolean {
  try {
    return el.matches(':focus-visible');
  } catch {
    return true;
  }
}

function place(btn: HTMLElement, pop: HTMLElement) {
  const r = btn.getBoundingClientRect();
  const p = pop.getBoundingClientRect();
  const gap = 8;
  const edge = 8;
  let top = r.bottom + gap;
  // Above when there is no room below but room above.
  if (top + p.height > window.innerHeight - edge && r.top - gap - p.height > edge) top = r.top - gap - p.height;
  const left = Math.min(Math.max(r.left + r.width / 2 - p.width / 2, edge), window.innerWidth - p.width - edge);
  pop.style.top = `${top}px`;
  pop.style.left = `${left}px`;
}

interface Props {
  /** Plain text; `\n` breaks a paragraph. */
  text?: string;
  /** Trusted markup (a `<code>` or two) instead of `text` — read-only: no link, button or input, a pointer cannot cross to it. */
  children?: ReactNode;
  /** Starts pinned open — for a specimen page. */
  defaultOpen?: boolean;
  className?: string;
}

/**
 * The i after a label or title — a multi-line explanation that opens on hover or keyboard focus, closes on Esc, and pins on a
 * tap. Place it right after the label as a sibling, never inside a `<label>`, `<button>` or `<a>`; wrap both in `InfoTipHead`
 * when the label is a block.
 */
export function InfoTip({ text, children, defaultOpen = false, className }: Props) {
  const [open, setOpen] = useState(defaultOpen);
  const [pinned, setPinned] = useState(defaultOpen);
  const btnRef = useRef<HTMLButtonElement>(null);
  const popRef = useRef<HTMLSpanElement>(null);
  const tipRef = useRef<HTMLSpanElement>(null);
  const hideTimer = useRef<ReturnType<typeof setTimeout>>(undefined);
  const id = useId();

  const close = useCallback(() => {
    clearTimeout(hideTimer.current);
    setOpen(false);
    setPinned(false);
  }, []);

  const show = useCallback((pin: boolean) => {
    clearTimeout(hideTimer.current);
    if (closeCurrent && closeCurrent !== close) closeCurrent();
    closeCurrent = close;
    setOpen(true);
    if (pin) setPinned(true);
  }, [close]);

  useLayoutEffect(() => {
    const pop = popRef.current;
    const btn = btnRef.current;
    if (!pop || !btn) return;
    if (open) {
      if (HAS_POPOVER) { if (!pop.matches(':popover-open')) pop.showPopover(); } else pop.classList.add('is-open');
      place(btn, pop);
    } else {
      if (HAS_POPOVER) { if (pop.matches(':popover-open')) pop.hidePopover(); } else pop.classList.remove('is-open');
      if (closeCurrent === close) closeCurrent = null;
    }
  }, [open, close]);

  useEffect(() => {
    if (!open) return;
    const onKey = (ev: KeyboardEvent) => { if (ev.key === 'Escape') close(); };
    const onClick = (ev: MouseEvent) => { if (!tipRef.current?.contains(ev.target as Node)) close(); };
    const reposition = () => { if (btnRef.current && popRef.current) place(btnRef.current, popRef.current); };
    document.addEventListener('keydown', onKey);
    document.addEventListener('click', onClick, true);
    window.addEventListener('scroll', reposition, true);
    window.addEventListener('resize', reposition);
    return () => {
      document.removeEventListener('keydown', onKey);
      document.removeEventListener('click', onClick, true);
      window.removeEventListener('scroll', reposition, true);
      window.removeEventListener('resize', reposition);
    };
  }, [open, close]);

  useEffect(() => () => {
    clearTimeout(hideTimer.current);
    if (closeCurrent === close) closeCurrent = null;
  }, [close]);

  return (
    <span ref={tipRef} className={cx('info-tip', className)}
      // Touch opens on the tap only — a hover open would fight the tap's pin toggle.
      onPointerOver={(ev) => { if (ev.pointerType === 'mouse') show(false); }}
      onPointerOut={(ev) => {
        if (ev.pointerType !== 'mouse' || pinned || tipRef.current?.contains(ev.relatedTarget as Node)) return;
        // Wait a moment so the pointer can cross from the i to the body.
        hideTimer.current = setTimeout(close, 120);
      }}
      onFocus={(ev) => { if (ev.target === btnRef.current && focusVisible(btnRef.current)) show(false); }}
      onBlur={(ev) => {
        if (tipRef.current?.contains(ev.relatedTarget as Node)) return;
        if (!ev.relatedTarget && lastDownInTip) return;
        close();
      }}>
      <button ref={btnRef} type="button" className="info-tip__btn" aria-label={t('part.infoTip.label')} aria-describedby={id}
        aria-expanded={open}
        onClick={(ev) => { ev.preventDefault(); if (pinned) close(); else show(true); }}>
        <svg viewBox="0 0 20 20" aria-hidden="true">
          <circle cx="10" cy="10" r="8.25" fill="none" stroke="currentColor" strokeWidth="1.5" />
          <rect x="9.25" y="8.75" width="1.5" height="5.25" rx=".75" fill="currentColor" />
          <circle cx="10" cy="6.25" r="1" fill="currentColor" />
        </svg>
      </button>
      <span ref={popRef} className="info-tip__pop" id={id} role="tooltip" popover={HAS_POPOVER ? 'manual' : undefined}>
        {children ?? text}
      </span>
    </span>
  );
}

/** Keeps a block label or title and its i on one line. */
export function InfoTipHead({ className, ...rest }: HTMLAttributes<HTMLSpanElement>) {
  return <span className={cx('info-tip-head', className)} {...rest} />;
}
