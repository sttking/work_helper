// web_quvi 채팅의 markdown-renderer.js 를 옮긴 것 — 모양을 같게 두려고 규칙을 바꾸지 않았다.
// HTML·링크 주소의 안전은 markdown.js(QuviMarkdown.secure)가 진다. 셋 다 전역을 세우는 스크립트다.
import '@vendor/shared-js/escape.js';
import '@vendor/shared-js/markdown.js';
import '@vendor/shared-js/sql-format.js';
import { tagAtStart, type PersonTag } from '../chat/personTags';

interface MarkedLike {
  setOptions(o: object): void;
  use(o: object): void;
  parse(text: string): string;
}

interface Globals {
  marked?: MarkedLike;
  hljs?: { highlight(code: string, o: { language: string }): { value: string } };
  QuviMarkdown?: { secure(marked: MarkedLike, o: { linkTarget: string }): boolean };
  QuviEscape: { escapeHtml(text: unknown): string };
  SqlFormat: { format(sql: string): string };
}

const g = globalThis as unknown as Globals;
export const escapeHtml = (text: unknown) => g.QuviEscape.escapeHtml(text);

let markedConfigured = false;

// 공용 설정이 없으면 false — 부르는 쪽은 marked 를 쓰지 않고 글자로 보인다.
function configureMark(): boolean {
  if (markedConfigured) return true;
  const marked = g.marked;
  if (marked === undefined || g.QuviMarkdown === undefined) return false;

  marked.setOptions({ breaks: true, gfm: true, headerIds: false, mangle: false });
  g.QuviMarkdown.secure(marked, { linkTarget: '_blank' });

  const renderer = {
    code(code: string | { text: string; lang?: string }, language?: string) {
      const codeText = typeof code === 'object' ? code.text : code;
      const codeLang = typeof code === 'object' ? code.lang : language;

      if (codeLang === 'sql') {
        const formatted = g.SqlFormat.format(codeText);
        if (g.hljs !== undefined) {
          try {
            const highlighted = g.hljs.highlight(formatted, { language: 'sql' }).value;
            return `<pre><code class="hljs language-sql">${highlighted}</code></pre>`;
          } catch {
            // fall through
          }
        }
        return `<pre><code class="language-sql">${escapeHtml(formatted)}</code></pre>`;
      }

      if (codeLang && g.hljs !== undefined) {
        try {
          const highlighted = g.hljs.highlight(codeText, { language: codeLang }).value;
          return `<pre><code class="hljs language-${escapeHtml(codeLang)}">${highlighted}</code></pre>`;
        } catch {
          // fall through
        }
      }

      return `<pre><code>${escapeHtml(codeText)}</code></pre>`;
    },
  };

  marked.use({
    renderer,
    // 링크 규칙보다 먼저 선다 — 맡기면 모르는 주소라 이름만 남는다.
    extensions: [{
      name: 'personTag',
      level: 'inline',
      start: (src: string) => { const at = src.indexOf('[@'); return at < 0 ? undefined : at; },
      tokenizer: (src: string) => { const tag = tagAtStart(src); return tag && { type: 'personTag', raw: tag.raw, tag }; },
      renderer: ({ tag }: { tag: PersonTag }) =>
        `<span class="person-tag" title="${escapeHtml(tag.id)}" translate="no">@${escapeHtml(tag.name)}</span>`,
    }],
    // 단일 ~ 숫자범위(43~45)를 취소선으로 오인하지 않게 GFM strikethrough 비활성.
    // marked.use() 래퍼는 override가 정확히 false 일 때만 빌트인으로 폴백하므로
    // undefined 를 반환해 del 토크나이저가 매칭을 포기하게 한다.
    tokenizer: { del() { return undefined; } },
  });
  markedConfigured = true;
  return true;
}

// 숫자 하나로 된 칸 — 부호·쉼표·소수·끝의 % 까지. 단위나 글이 붙으면 숫자 칸이 아니다.
const NUMERIC_CELL = /^[+\-−]?\d[\d,]*(\.\d+)?%?$/;

/** 숫자 열의 위치 — 빈 칸을 뺀 모든 칸이 숫자이고 숫자 칸이 하나라도 있는 열. `rows` 는 머리 행을 뺀 본문 행이다. */
export function numericColumns(rows: string[][]): Set<number> {
  const width = rows.reduce((w, r) => Math.max(w, r.length), 0);
  const out = new Set<number>();
  for (let i = 0; i < width; i++) {
    const cells = rows.map((r) => (r[i] || '').trim()).filter(Boolean);
    if (cells.length && cells.every((c) => NUMERIC_CELL.test(c))) out.add(i);
  }
  return out;
}

// 반각 글자 수로 어림한 글의 폭 — 한글·한자·가나는 둘로 센다.
const WIDE = /[\u1100-\u11ff\u2e80-\ud7ff\uf900-\ufaff\uff00-\uff60]/g;
const widthOf = (text: string) => text.length + (text.match(WIDE)?.length ?? 0);
const LONG_CELL = 20;
/** 폰의 말풍선 안에 옆으로 서는 폭. 칸마다 좌우 여백이 반각 셋을 쓴다. */
const PHONE_WIDTH = 36;
const CELL_PADDING = 3;

/**
 * 폰에서 행마다 카드로 풀 표인가 — 글 열이 숫자 열보다 많고, 긴 글이 있고, 폰 폭에 다 서지 않는 세 열 이상의 표.
 * 숫자가 많은 표는 위아래로 견주어 읽으므로 표로 둔다. `rows` 는 머리 행을 뺀 본문 행이다.
 */
export function readsAsCards(head: string[], rows: string[][]): boolean {
  if (head.length < 3 || !rows.length) return false;
  const numeric = numericColumns(rows);
  const widest = head.map((_, i) => Math.max(...rows.map((r) => widthOf((r[i] || '').trim()))));
  const text = widest.filter((w, i) => w > 0 && !numeric.has(i));
  if (text.length <= numeric.size || !text.some((w) => w >= LONG_CELL)) return false;
  return head.reduce((sum, name, i) => sum + Math.max(widest[i], widthOf(name.trim())) + CELL_PADDING, 0) > PHONE_WIDTH;
}

// 표는 그대로 두고 카드에 쓸 열 이름만 칸에 적는다 — 카드로 보이는 것은 폰 폭의 answer.css 뿐이라, 넓은 화면과 표 복사는 바뀌지 않는다.
function markCards(frame: HTMLElement, head: string[], body: HTMLTableRowElement[]) {
  frame.classList.add('message-markdown__table--cards');
  body.forEach((tr) => [...tr.cells].forEach((cell, i) => {
    if (i > 0 && head[i]) cell.setAttribute('data-label', head[i]);
    // 칸이 [이름 | 값] 격자가 되면 글과 코드가 저마다 격자 칸이 된다 — 값을 하나로 묶는다.
    const value = document.createElement('span');
    value.append(...cell.childNodes);
    cell.append(value);
  }));
}

// 답이 쓴 표를 둥근 틀에 넣는다 — 틀이 가로 스크롤을 지고, 숫자 열은 오른쪽에 선다. 조회 결과라는 머리 줄은 붙이지 않는다:
// 에이전트가 적은 표에 붙이면 적은 숫자가 조회 결과로 읽힌다.
function decorateTables(html: string): string {
  if (!html.includes('<table') || typeof document === 'undefined') return html;
  const tpl = document.createElement('template');
  tpl.innerHTML = html;
  tpl.content.querySelectorAll('table').forEach((table) => {
    const frame = document.createElement('div');
    frame.className = 'message-markdown__table';
    table.replaceWith(frame);
    frame.appendChild(table);
    const body = [...table.querySelectorAll('tbody tr')] as HTMLTableRowElement[];
    const rows = body.map((tr) => [...tr.cells].map((td) => td.textContent ?? ''));
    const head = [...(table.tHead?.rows[0]?.cells ?? [])].map((th) => (th.textContent ?? '').trim());
    if (readsAsCards(head, rows)) markCards(frame, head, body);
    const numeric = numericColumns(rows);
    if (!numeric.size) return;
    ([...table.querySelectorAll('thead tr'), ...body] as HTMLTableRowElement[]).forEach((tr) => {
      [...tr.cells].forEach((cell, i) => {
        if (numeric.has(i)) cell.classList.add('is-numeric');
      });
    });
  });
  return tpl.innerHTML;
}

// 세 자리부터의 번호는 항목에 자릿수를 단다 — 화면이 그 항목의 글만 더 뒤에 세운다(messages.css). CSS 만으로는 자릿수를 알지 못한다.
function markWideNumbers(html: string): string {
  if (!html.includes('<ol') || typeof document === 'undefined') return html;
  const tpl = document.createElement('template');
  tpl.innerHTML = html;
  tpl.content.querySelectorAll('ol').forEach((ol) => {
    [...ol.children].forEach((li, i) => {
      const digits = String(ol.start + i).length;
      if (digits > 2) li.setAttribute('data-digits', String(digits));
    });
  });
  return tpl.innerHTML;
}

/**
 * 전역 marked 가 서기 전이면 글자를 escape 하고 줄바꿈만 `<br>` 로 바꾼 HTML 이다.
 *
 * @param fill 그린 HTML 을 표 꾸미기 전에 바꾼다 — 채워 넣은 값도 숫자 열 판정에 든다
 */
export function renderMarkdown(text: string, fill: (html: string) => string = (html) => html): string {
  if (!text) return '';
  if (!configureMark()) return fill(escapeHtml(text).replace(/\n/g, '<br>'));
  try {
    return markWideNumbers(decorateTables(fill((g.marked as MarkedLike).parse(text))));
  } catch (e) {
    console.error('Markdown rendering error:', e);
    return fill(escapeHtml(text).replace(/\n/g, '<br>'));
  }
}
