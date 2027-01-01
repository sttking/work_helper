import { t } from '../i18n';
import type { PageText } from '../host/pageText';
import { isClosedToAgents } from './closed';
import { roots } from './hands';

// The words the person has before them on a screen of the console, as they read them, and never what somebody typed into a field. What an
// app, a page in the Canvas or a result draws stands in a frame of its own and is read there.

const LEFT_OUT = 'script, style, noscript, template, svg, iframe, canvas, input, select, textarea, button, [contenteditable]:not([contenteditable="false"]), [hidden], [aria-hidden="true"], [data-find="off"], .voice, .waiting__card';
const MAX_CHARS = 4_000;
/** Of a file in the Canvas that is looked through whole. The page stands still meanwhile. */
const MAX_WHOLE_CHARS = 200_000;
const MAX_WHOLE_MS = 1_000;
/** What the console says around a file in the Canvas, such as the page and the zoom, is no word of the file: a scan would seem to have some. */
const VIEWER_BAR = '.document-bar, .cv-turn-head';
/** Laid over the picture of a page, piece by piece, each at a place of its own. */
const WORD_LAYER = 'document-page__words';

interface Box { top: number; bottom: number }

/** @param whole what is scrolled away too */
function read(within: Element[], max: number, whole: boolean, skip: (el: Element) => boolean): PageText {
  const lines: PageText['lines'] = [];
  const until = performance.now() + MAX_WHOLE_MS;
  let line = '';
  let lineInView = false;
  /** Stands before the first words that follow. */
  let lead = '';
  let chars = 0;
  let cut = false;
  const end = () => {
    const text = line.replace(/\s+/g, ' ').replace(/( \| ?)+$/, '').trim();
    line = '';
    if (text === '' || cut) return;
    chars += lead.length + text.length + 1;
    cut = chars > max || (whole && performance.now() > until);
    // One line longer than all there is room for is still told as far as it goes.
    if (!cut || lines.length === 0) lines.push({ text: (lead + text).slice(0, max), inView: lineInView });
    lead = '';
  };
  const add = (text: string, inView: boolean) => {
    if (line.trim() === '') lineInView = inView;
    line += text;
  };
  const layer = (el: Element, inView: boolean) => {
    let right: number | null = null;
    for (const piece of el.querySelectorAll('span, br')) {
      if (piece.tagName === 'BR') {
        end();
        right = null;
      } else if (piece.querySelector('span, br') === null) {
        const at = piece.getBoundingClientRect();
        if (right !== null && at.left - right > at.height / 4) line += ' ';
        add(piece.textContent ?? '', inView);
        right = at.right;
      }
    }
    end();
  };
  const visit = (el: Element, seen: Box, wasInView: boolean) => {
    if (cut || skip(el) || el.matches(LEFT_OUT)) return;
    const { top, bottom, height } = el.getBoundingClientRect();
    // A part without a height of its own may hold one that has it.
    const inView = wasInView && !(height > 0 && (bottom <= seen.top || top >= seen.bottom));
    if (!inView && !whole) return;
    const style = getComputedStyle(el);
    if (style.display === 'none' || style.visibility === 'hidden') return;
    if (el.classList.contains(WORD_LAYER)) return layer(el, inView);
    const within = height > 0 && /auto|scroll|hidden|clip/.test(style.overflowY) ? { top: Math.max(top, seen.top), bottom: Math.min(bottom, seen.bottom) } : seen;
    const isCell = style.display === 'table-cell';
    const isLine = !isCell && !/^(inline|contents)/.test(style.display);
    const isRaw = /^(pre|break-spaces)/.test(style.whiteSpace);
    if (isLine || el.tagName === 'BR') end();
    if (el.matches('.message-user')) lead = `${t('voice.words.theirs')}: `;
    if (el.tagName === 'DEL') line += `(${t('voice.words.removed')}) `;
    const folded = el instanceof HTMLDetailsElement && !el.open;
    for (const node of el.childNodes) {
      // Folded, it shows its first summary alone, though what is in it keeps its size.
      if (folded && node !== el.querySelector(':scope > summary')) continue;
      if (node instanceof Text) {
        if (isRaw && /\n/.test(node.data)) raw(node, within, inView);
        else add(node.data, inView);
      } else if (node instanceof Element) visit(node, within, inView);
    }
    if (isCell) line += ' | ';
    if (isLine) end();
  };
  /** Text whose own breaks are its lines: a whole file may be one. Where a line stands is found by halves, since each asked for is laid out. */
  const raw = (node: Text, seen: Box, inView: boolean) => {
    const rows = node.data.split('\n');
    const starts: number[] = [];
    rows.reduce((at, row) => { starts.push(at); return at + row.length + 1; }, 0);
    const range = document.createRange();
    const first = (past: (box: DOMRect) => boolean) => {
      let [low, high] = [0, rows.length];
      while (low < high) {
        const at = (low + high) >> 1;
        range.setStart(node, starts[at]);
        range.setEnd(node, Math.min(node.length, starts[at] + rows[at].length + 1));
        const box = range.getBoundingClientRect();
        if (past(box)) high = at;
        else low = at + 1;
      }
      return low;
    };
    const [from, to] = !inView || typeof range.getBoundingClientRect !== 'function' ? [0, inView ? rows.length : 0]
      : [first((box) => box.bottom > seen.top), first((box) => box.top >= seen.bottom)];
    for (let i = whole ? 0 : from; i < (whole ? rows.length : to) && !cut; i++) {
      if (i > 0) end();
      add(rows[i], i >= from && i < to);
    }
  };
  within.forEach((root) => { visit(root, { top: 0, bottom: window.innerHeight }, true); end(); });
  return { lines, cut };
}

/** `cut`: more is in view than is told. Null where no words stand. `apart`: a part that is told by itself. */
export function wordsInView(apart: Element | null = null): { text: string; cut: boolean } | null {
  const { lines, cut } = read(roots().filter((root) => !isClosedToAgents(root)), MAX_CHARS, false, (el) => el === apart);
  return lines.length === 0 ? null : { text: lines.map((line) => line.text).join('\n').slice(0, MAX_CHARS), cut };
}

/** @param max null: the whole of it, what is scrolled away too */
export const wordsOn = (part: Element, max: number | null): PageText => read([part], max ?? MAX_WHOLE_CHARS, max === null, (el) => el.matches(VIEWER_BAR));
