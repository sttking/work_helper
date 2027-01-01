import { clockOf } from '../session/clock';

// The voice's small window as it is drawn wherever it stands. Plain DOM, so that a page without React can build it in too: it is given
// words only, and draws them with small-window.css. The logo is put into `logo` by whoever makes it.

/** Its parts in px, as small-window.css has them. The head keeps its height whatever is said, so that nothing below it moves. */
export const HEAD_PX = 102;
const LIST_PX = 13;
const ROW_PX = 44;
const WAITS_PX = 48;
const QUIET_PX = 30;
/** Running work beyond this is counted in one line. */
export const MOST_RUNNING = 3;

export type SmallButton = 'mic' | 'copy' | 'open' | 'end';

export interface SmallShown {
  /** What the voice does. */
  words: string;
  /** What went wrong, in the place of what was said. */
  alert: string;
  person: string;
  model: string;
  /** Whether the person's words were for the voice is not known yet. */
  isUnsure: boolean;
  /** The person's words came after the voice's. */
  isPersonLast: boolean;
  /** What a press of the logo does; its name. Null where a press does nothing. */
  logo: string | null;
  isOn: boolean;
  mic: { label: string; isClosed: boolean } | null;
  /** The name of the button that ends the voice; null while there is nothing to end. */
  end: string | null;
  /** The same press, where what goes is the window and no voice. */
  shut?: string;
  /** The name of the button that copies what is written in it. */
  copy?: { label: string; isDone: boolean };
  /** The name of the button that opens the console, where the browser has none on the window itself. */
  open?: string;
  /** `few`: the same in a word or two, where there is no room for the line. */
  waits: { text: string; note: string; few: string } | null;
  running: { id: string; title: string; doing: string; since?: number }[];
  runningFew: string;
  /** The line that counts the running work which has no line of its own; '' for none. */
  more: string;
  ended: { id: string; title: string; when: string; isFailed: boolean } | null;
}

export interface SmallDoes {
  press: (what: SmallButton) => void;
  /** To the conversation of a piece of work, to where the first card waits, or, for null, to the console as it stands. */
  go: (to: { work: string } | 'waits' | null) => void;
  /** There is no room for all the lines: `px` more would do. Within the person's press. */
  grow: (px: number) => void;
}

export interface SmallView {
  root: HTMLElement;
  logo: HTMLButtonElement;
  show: (shown: SmallShown) => void;
  close: () => void;
}

const PATHS = {
  mic: ['M9 6a3 3 0 0 1 6 0v5a3 3 0 0 1-6 0z', 'M5 11a7 7 0 0 0 14 0', 'M12 18v3'],
  micClosed: ['M9 6a3 3 0 0 1 6 0v5a3 3 0 0 1-6 0z', 'M5 11a7 7 0 0 0 14 0', 'M12 18v3', 'M4 3l16 18'],
  end: ['M12 3v8', 'M6.8 6.8a7.5 7.5 0 1 0 10.4 0'],
  open: ['M14 4h6v6', 'M20 4l-8 8', 'M19 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1h5'],
  copy: ['M11 9h7a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2h-7a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2z', 'M5 15V6a2 2 0 0 1 2-2h8'],
  next: ['M9 5l7 7-7 7'],
  more: ['M5 9l7 7 7-7'],
  done: ['M5 12.5l4.5 4.5L19 7.5'],
  failed: ['M18 6L6 18', 'M6 6l12 12'],
};
const SVG = 'http://www.w3.org/2000/svg';

/** How high it is with all its lines. */
export function heightOf({ waits, running, more, ended }: Pick<SmallShown, 'waits' | 'running' | 'more' | 'ended'>): number {
  const lines = (waits ? WAITS_PX : 0) + Math.min(running.length, MOST_RUNNING) * ROW_PX + (more ? QUIET_PX : 0) + (ended ? QUIET_PX : 0);
  return HEAD_PX + (lines ? LIST_PX + lines : 0);
}

export function smallView(doc: Document, does: SmallDoes): SmallView {
  const make = <K extends keyof HTMLElementTagNameMap>(tag: K, className: string, testId?: string, ...inside: Node[]) => {
    const el = doc.createElement(tag);
    el.className = className;
    if (testId) el.dataset.testid = `small-window-${testId}`;
    el.append(...inside);
    return el;
  };
  const icon = (name: keyof typeof PATHS) => {
    const svg = doc.createElementNS(SVG, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('aria-hidden', 'true');
    for (const d of PATHS[name]) svg.appendChild(doc.createElementNS(SVG, 'path')).setAttribute('d', d);
    return svg;
  };
  const button = (className: string, testId: string, press: () => void, ...inside: Node[]) => {
    const el = make('button', className, testId, ...inside);
    el.type = 'button';
    el.addEventListener('click', press);
    return el;
  };
  const write = (el: HTMLElement, text: string) => { if (el.textContent !== text) el.textContent = text; };
  const name = (el: HTMLElement, label: string) => { el.title = label; el.setAttribute('aria-label', label); };
  const offer = (el: HTMLElement, label: string | null | undefined) => {
    el.hidden = !label;
    if (label) name(el, label);
  };

  let shown: SmallShown | null = null;
  let missing = 0;
  const grow = () => does.grow(missing);

  const logo = make('button', 'small-window__logo', 'logo');
  logo.type = 'button';
  const words = make('strong', 'small-window__words', 'state');
  words.setAttribute('role', 'status');
  const waitsFew = button('small-window__few small-window__few--waits', 'waits-few', grow);
  const runningFew = button('small-window__few', 'running-few', grow);
  const mic = button('', 'mic', () => does.press('mic'), icon('mic'), icon('micClosed'));
  const copy = button('', 'copy', () => does.press('copy'), icon('copy'), icon('done'));
  const open = button('', 'open', () => does.press('open'), icon('open'));
  const end = button('', 'end', () => does.press('end'), icon('end'));
  const shut = button('', 'shut', () => does.press('end'), icon('failed'));
  const said = (testId: string) => {
    const text = make('span', '');
    return { text, line: make('p', `small-window__${testId}`, testId, text) };
  };
  const person = said('person');
  const model = said('model');
  const alert = make('p', 'small-window__alert', 'alert');
  alert.setAttribute('role', 'alert');
  const talk = make('div', 'small-window__talk', undefined,
    make('div', 'small-window__line', undefined, words, waitsFew, runningFew, make('span', 'small-window__acts', undefined, mic, copy, open, end, shut)), person.line, model.line, alert);

  // The lines stand from the beginning and are filled in: one that is made anew would take the keyboard and a press from the person.
  const line = (className: string, testId: string, go: () => void, mark: Node, aside: Node) => {
    const title = make('b', '');
    const note = make('span', '');
    const press = button(`small-window__row ${className}`, testId, go, make('span', 'small-window__mark', undefined, mark), make('span', 'small-window__two', undefined, title, note), aside);
    return { title, note, press, item: make('li', '', undefined, press) };
  };
  const time = () => make('span', 'small-window__time');
  const waits = line('small-window__row--waits', 'waits', () => does.go('waits'), make('i', 'small-window__dot'), icon('next'));
  const works = Array.from({ length: MOST_RUNNING }, (_, i) => {
    const at = time();
    const go = () => { const work = shown?.running[i]; if (work) does.go({ work: work.id }); };
    return { at, ...line('', `work-${i}`, go, make('i', 'spinner'), at) };
  });
  const more = line('small-window__row--quiet', 'more', () => does.go(null), icon('more'), time());
  const endedAt = time();
  const endedMark = make('span', '', undefined, icon('done'), icon('failed'));
  const ended = line('small-window__row--quiet', 'ended', () => { if (shown?.ended) does.go({ work: shown.ended.id }); }, endedMark, endedAt);
  const lines = [waits, ...works, more, ended];
  const list = make('ul', 'small-window__work', undefined, ...lines.map((l) => l.item));
  const root = make('main', 'small-window', undefined, make('header', 'small-window__head', undefined, logo, talk), list);
  root.dataset.testid = 'small-window';

  const fill = (l: { title: HTMLElement; note: HTMLElement; item: HTMLElement }, title: string | undefined, note = '') => {
    l.item.hidden = title === undefined;
    write(l.title, title ?? '');
    l.title.title = title ?? '';
    write(l.note, note);
  };

  const tick = () => {
    works.forEach(({ at }, i) => {
      const since = shown?.running[i]?.since;
      write(at, since === undefined ? '' : clockOf(Date.now() - since));
    });
  };

  // What finds no room is left out whole, and the head then says how much there is.
  const fit = () => {
    if (!shown) return;
    const used = [shown.waits !== null, ...works.map((_, i) => i < shown!.running.length), shown.more !== '', shown.ended !== null];
    list.hidden = !used.includes(true);
    lines.forEach((l, i) => { l.item.hidden = !used[i]; });
    const room = root.clientHeight;
    missing = Math.max(0, heightOf(shown) - room);
    let bottom = HEAD_PX + LIST_PX;
    let isFull = false;
    lines.forEach((l, i) => {
      if (!used[i]) return;
      bottom += l === waits ? WAITS_PX : l === more || l === ended ? QUIET_PX : ROW_PX;
      isFull ||= missing > 0 && bottom > room;
      if (isFull) l.item.hidden = true;
    });
    if (lines.every((l) => l.item.hidden)) list.hidden = true;
    waitsFew.hidden = missing === 0 || !shown.waits;
    runningFew.hidden = missing === 0 || shown.running.length === 0;
    for (const { text, line: p } of [person, model]) p.toggleAttribute('data-cut', text.offsetHeight > p.clientHeight + 2 || text.offsetWidth > p.clientWidth + 2);
  };

  const view = doc.defaultView as (Window & typeof globalThis) | null;
  const ticking = view?.setInterval(tick, 1_000);
  const sizes = view?.ResizeObserver ? new view.ResizeObserver(fit) : null;
  sizes?.observe(root);

  return {
    root,
    logo,
    show: (next) => {
      shown = next;
      name(logo, next.logo ?? '');
      logo.disabled = next.logo === null;
      logo.setAttribute('aria-pressed', String(next.isOn));
      write(words, next.words);
      offer(mic, next.mic?.label);
      mic.toggleAttribute('data-closed', next.mic?.isClosed === true);
      offer(copy, next.copy?.label);
      copy.toggleAttribute('data-done', next.copy?.isDone === true);
      offer(open, next.open);
      offer(end, next.end);
      offer(shut, next.shut);
      write(alert, next.alert);
      alert.hidden = next.alert === '';
      write(person.text, next.person);
      person.line.hidden = next.person === '' || next.alert !== '';
      person.line.toggleAttribute('data-unsure', next.isUnsure);
      person.line.toggleAttribute('data-last', next.isPersonLast);
      write(model.text, next.model);
      model.line.hidden = next.model === '' || next.alert !== '';
      write(waitsFew, next.waits?.few ?? '');
      write(runningFew, next.runningFew);
      fill(waits, next.waits?.text, next.waits?.note);
      works.forEach((l, i) => fill(l, next.running[i]?.title, next.running[i]?.doing));
      fill(more, next.more || undefined);
      fill(ended, next.ended?.title);
      write(endedAt, next.ended?.when ?? '');
      ended.press.toggleAttribute('data-failed', next.ended?.isFailed === true);
      tick();
      fit();
    },
    close: () => {
      if (ticking !== undefined) view?.clearInterval(ticking);
      sizes?.disconnect();
      root.remove();
    },
  };
}
