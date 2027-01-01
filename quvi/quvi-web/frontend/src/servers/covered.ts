// What the page draws over others, for the view the desktop app draws above the whole page (서버's work space): a native
// view cannot be put under a CSS z-index, so the page takes it down while something covers it. q-play's lib/covered.ts.

const MODAL = '[aria-modal="true"]';
const OVER = '[role="dialog"], [role="alertdialog"], [role="menu"], [role="listbox"]';

/** Whether something the page draws over others would sit under the view at `r`: a modal anywhere, a dialog or menu where they meet. */
export function coveredAt(r: Pick<DOMRect, 'left' | 'right' | 'top' | 'bottom'>, doc: Document = document): boolean {
  if (doc.querySelector(MODAL) !== null) return true;
  for (const el of doc.querySelectorAll(OVER)) {
    const o = el.getBoundingClientRect();
    if (o.width > 0 && o.height > 0 && o.left < r.right && o.right > r.left && o.top < r.bottom && o.bottom > r.top) return true;
  }
  return false;
}
