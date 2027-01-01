import { createContext } from 'react';

/**
 * 글 속에서 한 사람을 가리키는 태그 — `[@이름](person:계정 "github_login: ada-gh")`. 사람을 정하는 것은 계정 id 이고 이름은 그때의 표시
 * 이름이다.
 *
 * 계약: 서버의 `support/PersonTags.java` 가 같은 모양을 쓰고 읽는다 — 한쪽만 바꾸면 태그가 글자로 보인다.
 */
const TAG_SOURCE = '\\[@([^\\[\\]\\n]{1,120})\\]\\(person:([^\\s()"]{1,900})(?: "([^"\\n]*)")?\\)';
const MARK = '](person:';
const NAME_MAX = 120;

export interface PersonTag {
  name: string;
  /** 태그에 적힌 그대로의 id — 같은 사람인지는 이것으로 견준다. */
  key: string;
  id: string;
  raw: string;
}

/** 지금 보는 사람의 id — 자기를 가리키는 태그를 달리 칠한다. */
export const Viewer = createContext<string | undefined>(undefined);

function keyOf(id: string): string {
  return encodeURIComponent(id).replace(/%40/g, '@').replace(/%2B/g, '+').replace(/[!'()*~]/g, (c) => `%${c.charCodeAt(0).toString(16).toUpperCase()}`);
}

function idOf(key: string): string {
  try {
    return decodeURIComponent(key);
  } catch {
    return key;
  }
}

const tagOf = (m: RegExpMatchArray): PersonTag => ({ name: m[1], key: m[2], id: idOf(m[2]), raw: m[0] });

export function personTag(id: string, name: string): string {
  const shown = name.replace(/[[\]\p{Cc}]+/gu, ' ').trim() || id;
  return `[@${shown.slice(0, NAME_MAX)}](person:${keyOf(id)})`;
}

/** 글을 태그와 그 사이의 글로 나눈다. */
export function splitTags(text: string): (string | PersonTag)[] {
  if (!text.includes(MARK)) return [text];
  const out: (string | PersonTag)[] = [];
  let last = 0;
  for (const m of text.matchAll(new RegExp(TAG_SOURCE, 'g'))) {
    if (m.index > last) out.push(text.slice(last, m.index));
    out.push(tagOf(m));
    last = m.index + m[0].length;
  }
  if (last < text.length) out.push(text.slice(last));
  return out;
}

/** 글이 태그로 시작하면 그 태그. */
export function tagAtStart(text: string): PersonTag | undefined {
  const m = new RegExp(`^${TAG_SOURCE}`).exec(text);
  return m === null ? undefined : tagOf(m);
}

/** 태그를 `@이름` 으로 바꾼 글 — 복사·제목처럼 태그를 그리지 않는 자리에 쓴다. */
export function plainTags(text: string): string {
  return splitTags(text).map((part) => (typeof part === 'string' ? part : `@${part.name}`)).join('');
}

const escaped = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/**
 * 이 화면이 보낸 글을 서버가 돌려준 것인가 — 서버는 글자로 친 `@별칭` 을 태그로 바꾸므로 태그의 자리에서는 `@` 로 시작하는 어떤 말이든 같다고
 * 본다.
 */
export function sameWords(sent: string, told: string): boolean {
  if (sent.trim() === told.trim()) return true;
  if (!told.includes(MARK)) return false;
  const shape = splitTags(told.trim()).map((part) => (typeof part === 'string' ? escaped(part) : '@[^\\n]{1,120}?')).join('');
  return new RegExp(`^${shape}$`).test(plainTags(sent.trim()));
}

/**
 * 입력칸은 태그를 `@이름` 으로 보이고 글은 태그를 든다. 태그인 것은 고르거나 받은 그 자리뿐이다 — 손으로 친 같은 글자는 태그가 되지 않고, 사람이
 * `@이름` 의 글자를 고치면 더는 태그가 아니다. 이름이 같은 두 사람은 뒤의 사람에게 id 를 붙여 가른다.
 */
export class TagLabels {
  // 지금 글에 있는 태그의 `@이름` 만 든다.
  private readonly byKey = new Map<string, string>();

  /** 입력칸에 보일 글. */
  shown(text: string): string {
    return this.pieces(text).map((piece) => piece.shown).join('');
  }

  /** 입력칸의 글이 `next` 가 되었을 때의 태그가 든 글 — 바뀌지 않은 자리의 태그만 남는다. `caret` 은 고친 뒤의 커서다. */
  edited(text: string, next: string, caret = next.length): string {
    const old = this.shown(text);
    const most = Math.min(old.length, next.length);
    let tail = 0;
    let head = 0;
    const growTail = (limit: number) => { while (tail < limit && old[old.length - 1 - tail] === next[next.length - 1 - tail]) tail++; };
    // 고친 것은 커서 앞에서 끝난다 — 같은 글자가 이어질 때 어느 것이 새 글자인지를 커서가 가른다.
    growTail(Math.min(most, next.length - caret));
    while (head < most - tail && old[head] === next[head]) head++;
    growTail(most - head);
    return this.replaced(text, head, old.length - tail, next.slice(head, next.length - tail));
  }

  /** 입력칸에 보이는 글의 `from`~`to` 를 `put` 으로 바꾼, 태그가 든 글. */
  replaced(text: string, from: number, to: number, put: string): string {
    const pieces = this.pieces(text);
    const cut = (start: number, end: number) => {
      let at = 0;
      return pieces.map(({ shown, raw }) => {
        const [a, b] = [at, at += shown.length];
        return a >= start && b <= end ? raw : shown.slice(Math.max(0, start - a), Math.max(0, end - a));
      }).join('');
    };
    return cut(0, from) + put + cut(to, Infinity);
  }

  private pieces(text: string): { shown: string; raw: string }[] {
    const parts = splitTags(text);
    const typed = parts.filter((part) => typeof part === 'string').join('\n');
    const here = new Set(parts.map((part) => (typeof part === 'string' ? '' : part.key)));
    [...this.byKey.keys()].filter((key) => !here.has(key)).forEach((key) => this.byKey.delete(key));
    return parts.map((part) => (typeof part === 'string' ? { shown: part, raw: part } : { shown: this.label(part, typed), raw: part.raw }));
  }

  /** 한 사람을 부를 `@이름`. `typed` 에 글자로 이미 있는 것은 쓰지 않는다 — 태그와 글자가 같아 보인다. */
  private label(tag: PersonTag, typed: string): string {
    const had = this.byKey.get(tag.key);
    if (had !== undefined && had.startsWith(`@${tag.name}`)) return had;
    const taken = (label: string) => typed.includes(label) || [...this.byKey].some(([key, l]) => key !== tag.key && l === label);
    const label = [`@${tag.name}`, `@${tag.name}(${tag.id.split('@')[0]})`].find((l) => !taken(l)) ?? `@${tag.name}(${tag.id})`;
    this.byKey.set(tag.key, label);
    return label;
  }
}
