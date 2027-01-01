import type { ReactNode } from 'react';

const URL_RE = /\bhttps?:\/\/[^\s<>"'`]+/g;
const TRAILING_PUNCT = /[.,!?;:]$/;

function endsUnbalanced(url: string, open: string, close: string): boolean {
  return url.endsWith(close) && url.split(open).length < url.split(close).length;
}

function trimUrl(raw: string): [string, string] {
  let end = raw.length;
  for (; end > 0; end--) {
    const url = raw.slice(0, end);
    if (!TRAILING_PUNCT.test(url) && !endsUnbalanced(url, '(', ')') && !endsUnbalanced(url, '[', ']')) break;
  }
  return [raw.slice(0, end), raw.slice(end)];
}

/** Only the addresses that stand written out become links; every character stays in sight. */
export function linkAddresses(text: string): ReactNode {
  if (!text.includes('http://') && !text.includes('https://')) return text;
  const parts: ReactNode[] = [];
  let last = 0;
  let key = 0;
  for (const match of text.matchAll(URL_RE)) {
    const start = match.index ?? 0;
    if (start > last) parts.push(text.slice(last, start));
    const [url, trail] = trimUrl(match[0]);
    parts.push(
      <a key={key++} href={url} target="_blank" rel="noopener noreferrer">
        {url}
      </a>,
    );
    if (trail) parts.push(trail);
    last = start + match[0].length;
  }
  if (last < text.length) parts.push(text.slice(last));
  return parts;
}
