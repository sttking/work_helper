import { createContext, useContext, type ReactNode } from 'react';
import { t } from '../../i18n';
import { cx } from '../../components/cx';
import { Icon } from '../../components/Icon';
import type { BubbleAnswer } from './bubbleMenu';
import { linkify } from './linkify';
import { plainTags } from './personTags';

/** 인용에 싣는 글자 수. */
export const QUOTE_MAX = 200;

/** 고른 말을 이 대화의 입력칸에 인용으로 넣는다. 입력칸이 없는 자리에는 없다. */
export const Quoting = createContext<((words: string) => void) | undefined>(undefined);

const LEADING = /^(?:>[^\n]*(?:\n|$))+/;

/**
 * 말 앞의 인용과 그 아래의 말. 이 화면이 넣는 모양(짧은 인용, 빈 줄, 말)만 인용이다 — 사람이 붙여 넣은 긴 `>` 글은 그대로 말이라 줄지 않는다.
 */
export function splitQuote(text: string): { quote: string; rest: string } {
  const head = LEADING.exec(text)?.[0] ?? '';
  const quote = head.split('\n').map((line) => line.replace(/^> ?/, '')).join('\n').trim();
  const rest = text.slice(head.length);
  if (quote === '' || quote.length > QUOTE_MAX || (rest !== '' && !rest.startsWith('\n'))) return { quote: '', rest: text };
  return { quote, rest: rest.replace(/^\n+/, '') };
}

/** 표에서 고른 글은 칸 사이가 탭이다 — 표를 통째로 인용할 때와 같은 모양으로 둔다. */
const cellsApart = (picked: string) => picked.split('\n').map((line) => line.trim().replace(/[ ]*\t\s*/g, ' · ')).join('\n');

/** 글 앞의 인용과 그 뒤의 빈 줄, 있는 그대로 — 뒤에 말을 이으면 보낼 글이 된다. 없으면 빈 글이다. */
export function quoteHead(text: string): string {
  const { quote, rest } = splitQuote(text);
  const head = text.slice(0, text.length - rest.length);
  return quote !== '' && head.endsWith('\n\n') ? head : '';
}

/** 이 말을 인용해 답하는 길 — 인용의 인용은 만들지 않는다. */
export function useQuoting(text: string): BubbleAnswer | undefined {
  const quoting = useContext(Quoting);
  // A question may come without its words.
  if (quoting === undefined || !text) return undefined;
  const words = splitQuote(text).rest || text;
  return { label: t('chat.quote.menu'), run: () => quoting(words), words, runPicked: (picked) => quoting(cellsApart(picked)) };
}

/** 꾸밈 기호를 뗀 글 — 인용은 그려지지 않고 글자로 선다. */
function withoutMarkup(text: string): string {
  return text.split('\n')
    .filter((line) => !/^\s*(```|~~~)/.test(line) && !/^\s*\|?\s*:?-{2,}[\s:|-]*$/.test(line))
    .map((line) => {
      const cells = /^\s*\|(.*)\|\s*$/.exec(line);
      return (cells ? cells[1].split('|').map((cell) => cell.trim()).join(' · ') : line)
        .replace(/^\s*(?:#{1,6}|>|[-*+])\s+/, '')
        .replace(/!?\[([^\]\n]*)\]\([^)\n]*\)/g, '$1')
        .replace(/(\*\*|__|~~)(?=\S)(.+?)\1/g, '$2')
        .replace(/(^|[^\w*])\*(?=\S)([^*]+)\*(?![\w*])/g, '$1$2')
        .replace(/`([^`]+)`/g, '$1')
        .trim();
    })
    .filter((line) => line !== '')
    .join('\n');
}

/** 고른 말의 인용(`> …`). 인용할 글이 없으면 빈 글이다. */
export function quoteOf(words: string): string {
  // 앞의 `@` 는 뗀다 — 사람이 여럿인 대화에서는 인용 속의 이름이 에이전트를 부른다.
  const plain = withoutMarkup(plainTags(words)).replace(/(^|[\s(])@(?=\S)/g, '$1');
  const letters = Array.from(plain);
  let cut = plain;
  if (plain.length > QUOTE_MAX) {
    while (letters.join('').length > QUOTE_MAX - 1) letters.pop();
    cut = `${letters.join('').trimEnd()}…`;
  }
  return cut === '' ? '' : cut.split('\n').map((line) => `> ${line}`).join('\n');
}

/** 쓰던 글 앞에 인용을 세운 글 — 이미 선 인용은 새것으로 바뀐다. 빈 줄이 없으면 이어 쓴 말까지 인용으로 읽힌다. */
export function withQuote(draft: string, words: string): string {
  const quote = quoteOf(words);
  return quote === '' ? draft : `${quote}\n\n${splitQuote(draft).rest}`;
}

/** 사람의 말 — 앞에 인용이 있으면 따로 세운다. */
export function SaidWords({ text, own = (words) => words }: { text: string; own?: (words: ReactNode) => ReactNode }) {
  const { quote, rest } = splitQuote(text);
  return (
    <>
      {quote !== '' && (
        <blockquote className={cx('message-quote', rest === '' && 'message-quote--alone')} title={quote} data-testid="quoted">
          <Icon name="replyArrow" /><span className="message-quote__words">{quote}</span>
        </blockquote>
      )}
      {rest !== '' && own(linkify(rest))}
    </>
  );
}
