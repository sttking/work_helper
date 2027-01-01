import { useLayoutEffect, useRef } from 'react';
import type { PointerEvent, RefObject } from 'react';

const MIN_PX = 40;
const FIT_MAX_VIEWPORT = 0.8;
const HANDLE_PX = 10;

interface Props {
  /** The field the handle drags — render the handle right after it, as its next sibling. */
  target: RefObject<HTMLElement | null>;
  /** Height (px, border included) a double click sets; 0 leaves it. Without it a textarea fits its content, anything else stays. */
  fit?: () => number;
  /** The height the person left the field at — a screen that redraws the field puts it back. */
  onResize?: (px: number) => void;
}

/**
 * Drag handle at the bottom edge of a text field; the height it sets is the field's inline `style.height` with `data-resized`.
 * A field marked `data-no-resize-handle` (one that fills the space left, a flex child) gets none.
 * Do not give the field `resize` or `max-height` of its own — two handles, or a drag that stops.
 */
// The handle sits after the field instead of wrapping it: a textarea takes no children, Monaco owns its box, and a wrapper
// breaks a screen's `> textarea` selector.
export function ResizeHandle({ target, fit, onResize }: Props) {
  const ref = useRef<HTMLDivElement>(null);
  const fitRef = useRef(fit);
  fitRef.current = fit;
  const onResizeRef = useRef(onResize);
  onResizeRef.current = onResize;

  useLayoutEffect(() => {
    const field = target.current;
    const handle = ref.current;
    if (!field || !handle) return;
    handle.hidden = true;
    if (field.hasAttribute('data-no-resize-handle') || field.hasAttribute('data-sql-field')) return;
    field.setAttribute('data-resize-handle', '');
    place(field, handle);
    if (typeof ResizeObserver === 'undefined') return () => field.removeAttribute('data-resize-handle');
    const sizes = new ResizeObserver(() => place(field, handle));
    sizes.observe(field);
    return () => {
      sizes.disconnect();
      field.removeAttribute('data-resize-handle');
    };
  }, [target]);

  const onPointerDown = (e: PointerEvent<HTMLDivElement>) => {
    const field = target.current;
    const handle = ref.current;
    if (e.button !== 0 || !field || !handle) return;
    e.preventDefault(); // keeps the field's text from being selected and focus from moving
    const y0 = e.clientY;
    const h0 = heightOf(field);
    let last = h0;
    handle.setPointerCapture?.(e.pointerId);
    handle.classList.add('resize-handle--active');
    document.documentElement.classList.add('resize-handle-dragging');
    const move = (ev: globalThis.PointerEvent) => { last = setHeight(field, h0 + ev.clientY - y0); };
    const end = () => {
      handle.removeEventListener('pointermove', move);
      handle.removeEventListener('pointerup', end);
      handle.removeEventListener('pointercancel', end);
      handle.classList.remove('resize-handle--active');
      document.documentElement.classList.remove('resize-handle-dragging');
      if (last !== h0) onResizeRef.current?.(last);
    };
    handle.addEventListener('pointermove', move);
    handle.addEventListener('pointerup', end);
    handle.addEventListener('pointercancel', end);
  };

  const onDoubleClick = () => {
    const field = target.current;
    if (!field) return;
    const want = fitRef.current ? fitRef.current() : field instanceof HTMLTextAreaElement ? textareaFit(field) : 0;
    if (want) onResizeRef.current?.(setHeight(field, Math.min(want, window.innerHeight * FIT_MAX_VIEWPORT)));
  };

  return <div ref={ref} className="resize-handle" aria-hidden="true" onPointerDown={onPointerDown} onDoubleClick={onDoubleClick} />;
}

// Pulls the handle up inside the field's bottom border and gives the height it takes (and the gap before it) back with a
// negative margin, so what follows stands where it would without a handle. The space between field and handle (margins,
// the line gap under an inline-block textarea) is measured, not computed — every parent layout differs. Not margin-top: it
// would collapse with the field's margin.
function place(field: HTMLElement, handle: HTMLDivElement) {
  const parent = field.parentElement ? getComputedStyle(field.parentElement) : null;
  // In a flex row the handle cannot stand under the field — same as having none. A hidden field hides it too.
  const row = parent !== null && /flex/.test(parent.display) && !/column/.test(parent.flexDirection);
  handle.hidden = row || !field.offsetWidth || !field.offsetHeight;
  if (handle.hidden || parent === null) return;
  const gap = /flex|grid/.test(parent.display) ? parseFloat(parent.rowGap) || 0 : 0;
  handle.style.top = '0';
  handle.style.margin = '0';
  // The inner width — covering the vertical scrollbar would leave its end out of reach.
  handle.style.width = `${field.clientWidth}px`;
  const t = field.getBoundingClientRect();
  const h = handle.getBoundingClientRect();
  const innerBottom = t.top + field.clientTop + field.clientHeight;
  handle.style.top = `${innerBottom - HANDLE_PX - h.top}px`;
  handle.style.marginBottom = `${-(HANDLE_PX + gap)}px`;
  handle.style.marginLeft = `${t.left + field.clientLeft - h.left}px`;
}

// The computed height follows box-sizing, so it can be written back to style.height as it is.
function heightOf(field: HTMLElement): number {
  return parseFloat(getComputedStyle(field).height) || field.offsetHeight;
}

function setHeight(field: HTMLElement, px: number): number {
  const h = Math.max(MIN_PX, Math.round(px));
  field.style.height = `${h}px`;
  field.setAttribute('data-resized', '');
  return h;
}

function textareaFit(ta: HTMLTextAreaElement): number {
  const prev = ta.style.height;
  ta.style.height = 'auto';
  const h = ta.scrollHeight;
  ta.style.height = prev;
  const cs = getComputedStyle(ta);
  return cs.boxSizing === 'border-box'
    ? h + parseFloat(cs.borderTopWidth) + parseFloat(cs.borderBottomWidth)
    : h - parseFloat(cs.paddingTop) - parseFloat(cs.paddingBottom);
}
