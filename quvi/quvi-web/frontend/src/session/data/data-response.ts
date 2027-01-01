// web_quvi chat-js/chat/data-response-card.js 의 `dataResponseHtml`, response-display.js·Nl2sqlEnvelopeMapper 가 답 글을 `[[data_response:id]]`
// 자리에서 가르는 규칙을 옮긴 것이다. web_quvi 는 서버가 글을 가른 envelope 를 받지만 quring 은 표지가 남은 글과 `dataResponse` 항목이
// 따로 와서 화면이 가른다 — 규칙은 같다.
import { escapeHtml, renderMarkdown } from '../answer/markdown-renderer';
import type { Row } from '../reducer';
import { bubblesOf } from './answer-bubbles';
import type { AgentMessageEntry, DataResponseEntry } from '../types';

// 값 자리 — 모델이 쓴 글은 markdown(표 포함)으로 그리되 채운 값은 marked 를 거치지 않게, 사용 영역 글자로 비워 두었다가
// 그린 HTML 에서 값 표시로 바꾼다. 값을 글에 그대로 넣으면 `*`·`|` 같은 글자가 markdown 으로 읽힌다.
const HOLE = /(\d+)/g;

export function dataResponseHtml(data: Pick<DataResponseEntry, 'text' | 'parts'>): string {
  const parts = Array.isArray(data.parts) && data.parts.length > 0 ? data.parts : [{ text: data.text }];
  const values: { text: string; expression: string }[] = [];
  const source = parts.map((part) => {
    if (!('expression' in part) || !part.expression) return part.text || '';
    values.push({ text: part.text, expression: part.expression });
    return `${values.length - 1}`;
  }).join('');
  return renderMarkdown(source, (html) => html.replace(HOLE, (_, i: string) =>
    `<span class="data-response-card__value" title="${escapeHtml(values[Number(i)].expression)}">`
    + `${escapeHtml(values[Number(i)].text)}</span>`));
}

// quvi DataResponseRefs·web_quvi Nl2sqlEnvelopeMapper·quring-agent DataResponseRefs 와 같은 문법 — 넷은 함께 바꾼다.
const MARKER = '\\[\\[data_response:([A-Za-z0-9_-]+)]]';
const MARKER_HEAD = '[[data_response:';

/** 이 턴의 카드와 대화 전체의 카드 — 답 글이 앞 턴의 카드를 다시 가리킬 수 있다. */
export interface CardBook {
  /** 줄로 서지 않는 `dataResponse` 항목의 열쇠 — 답 안에 서거나 답이 오기를 기다린다. */
  held: Set<string>;
  /** 답 열쇠 → 그 답이 속한 턴이 만든 카드, 도착한 순서대로. */
  own: Map<string, DataResponseEntry[]>;
  byId: Map<string, DataResponseEntry>;
}

/**
 * 카드는 그 턴의 답 안에 선다. 답(마지막 에이전트 메시지, 중간 말은 빼고)이 아직 없는 도는 턴의 카드는 답이나 턴의 끝을 기다리며 보이지
 * 않고, 답 없이 끝난 턴의 카드는 줄로 남는다(`held` 에 없다). 그 턴의 앞선 말(되물음)이 가리킨 카드는 그 말 안에 서므로 답의 것이 아니다.
 */
export function cardBook(entries: Row[], runningWorkflow: string | null): CardBook {
  const answerOf = new Map<string, string>();
  for (const row of entries) {
    if (row.workflowId !== '' && row.entry.type === 'agentMessage' && (row.entry as AgentMessageEntry).phase !== 'commentary') {
      answerOf.set(row.workflowId, row.key);
    }
  }
  const placedBefore = new Set<string>();
  for (const row of entries) {
    if (row.entry.type !== 'agentMessage' || !answerOf.has(row.workflowId) || answerOf.get(row.workflowId) === row.key) continue;
    for (const m of (row.entry as AgentMessageEntry).text.matchAll(new RegExp(MARKER, 'g'))) placedBefore.add(`${row.workflowId} ${m[1]}`);
  }
  const book: CardBook = { held: new Set(), own: new Map(), byId: new Map() };
  for (const row of entries) {
    if (row.entry.type !== 'dataResponse') continue;
    const card = row.entry as DataResponseEntry;
    book.byId.set(card.id, card);
    const answer = answerOf.get(row.workflowId);
    if (answer !== undefined) {
      book.held.add(row.key);
      if (!placedBefore.has(`${row.workflowId} ${card.id}`)) book.own.set(answer, [...(book.own.get(answer) ?? []), card]);
    } else if (row.workflowId !== '' && row.workflowId === runningWorkflow) {
      book.held.add(row.key);
    }
  }
  return book;
}

export type Piece = { kind: 'text'; text: string } | { kind: 'card'; card: DataResponseEntry };

/**
 * 답 글을 글과 카드의 차례로 가른다 — 답이 카드를 가리킨 자리에 카드가 서고, 가리키지 않은 카드는 글보다 앞에 온다. 모르는 id 나 이미
 * 선 카드를 다시 가리킨 자리는 글에서 걷는다 — 표지가 화면에 그대로 나가지 않게.
 *
 * @param shown 지금 보이는 글 — 흐르는 답은 `full` 의 앞부분이다. 아직 쓰이지 않은 자리의 카드는 그 자리에 닿을 때 선다
 * @param full 답의 글 전부 — 어느 카드를 가리켰는지는 여기서 읽어 흐르는 동안 카드가 앞에서 자리로 옮겨 앉지 않게 한다
 * @param open 글이 아직 오는 중 — 끝이 반쯤 쓰인 표지(`[[data_resp`)는 보이지 않는다
 * @param before 나뉜 답에서 앞 말풍선들의 글 — 거기 선 카드는 다시 서지 않는다
 */
export function piecesOf(shown: string, full: string, own: DataResponseEntry[], byId: ReadonlyMap<string, DataResponseEntry>,
  open: boolean, before = ''): Piece[] {
  const text = open ? withoutOpenMarker(shown) : shown;
  if (own.length === 0 && !text.includes(MARKER_HEAD)) return [{ kind: 'text', text }];

  const pointed = new Set<string>();
  for (const m of full.matchAll(new RegExp(MARKER, 'g'))) {
    if (byId.has(m[1])) pointed.add(m[1]);
  }
  const out: Piece[] = own.filter((c) => !pointed.has(c.id)).map((card) => ({ kind: 'card', card }));
  const placed = new Set([...before.matchAll(new RegExp(MARKER, 'g'))].map((m) => m[1]));
  let from = 0;
  const add = (part: string) => {
    if (part.trim() !== '') out.push({ kind: 'text', text: part.trim() });
  };
  for (const m of text.matchAll(new RegExp(MARKER, 'g'))) {
    add(text.slice(from, m.index));
    from = m.index + m[0].length;
    const card = byId.get(m[1]);
    // trap: Set#add answers the set itself, never whether the id was new.
    if (card !== undefined && !placed.has(m[1])) {
      placed.add(m[1]);
      out.push({ kind: 'card', card });
    }
  }
  add(text.slice(from));
  return out;
}

/** 말풍선마다의 글 — 카드는 빼고, 글이 없는 말풍선은 없다. */
export function bubbleTextsOf(text: string, open = false): string[] {
  return bubblesOf(text, open)
    .map((bubble) => piecesOf(bubble, bubble, [], new Map(), open).flatMap((p) => (p.kind === 'text' ? [p.text] : [])).join('\n\n'))
    .filter((said) => said !== '');
}

/** 답 전체의 글 — 카드를 빼고, 글 사이와 말풍선 사이는 빈 줄(web_quvi `combinedText`). */
export function answerTextOf(text: string): string {
  return bubbleTextsOf(text).join('\n\n');
}

// 오는 중인 글의 끝에 반쯤 쓰인 표지가 있으면 거둔다 — `[`·`[[data_re`·`[[data_response:dr_`·`[[data_response:dr_1]`.
function withoutOpenMarker(text: string): string {
  const at = text.lastIndexOf('[');
  if (at < 0) return text;
  const start = at > 0 && text[at - 1] === '[' ? at - 1 : at;
  const candidate = text.slice(start);
  const open = MARKER_HEAD.startsWith(candidate) || new RegExp(`^\\[\\[data_response:[A-Za-z0-9_-]*]?$`).test(candidate);
  return open ? text.slice(0, start) : text;
}
