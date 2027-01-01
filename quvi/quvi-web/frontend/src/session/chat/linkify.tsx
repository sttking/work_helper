import { Fragment, useContext, type ReactNode } from 'react';
import { linkAddresses } from '../../components/addresses';
import { splitTags, Viewer, type PersonTag } from './personTags';

/** 사람 태그 — `@이름` 으로 서고 누구인지는 `title` 이 말한다. */
function Tagged({ tag }: { tag: PersonTag }) {
  const mine = useContext(Viewer) === tag.id;
  return <span className="person-tag" data-mine={mine || undefined} title={tag.id} translate="no">@{tag.name}</span>;
}

/** Splits plain text into text nodes, clickable http(s) links and the people it tags. */
export function linkify(text: string): ReactNode {
  const parts = splitTags(text);
  if (parts.length === 1 && typeof parts[0] === 'string') return linkAddresses(text);
  return parts.map((part, i) => (typeof part === 'string' ? <Fragment key={i}>{linkAddresses(part)}</Fragment> : <Tagged key={i} tag={part} />));
}

const LABELLED_RE = /\[([^\][\n]{1,80})\]\((https:\/\/[^\s()<>]+)\)/g;

function hostOf(url: string): string | null {
  try {
    return new URL(url).host;
  } catch {
    return null;
  }
}

/**
 * {@link linkify} for the words another server wrote on a card: `[label](https://…)` also stands as a link by its label. The host
 * always follows the label, because the label is the server's to choose and the person decides from this card.
 */
export function linkifyCard(text: string): ReactNode {
  const parts: ReactNode[] = [];
  let last = 0;
  for (const match of text.matchAll(LABELLED_RE)) {
    const host = hostOf(match[2]);
    if (host === null) continue;
    const start = match.index ?? 0;
    if (start > last) parts.push(<Fragment key={last}>{linkify(text.slice(last, start))}</Fragment>);
    parts.push(
      <Fragment key={`at-${start}`}>
        <a href={match[2]} title={match[2]} target="_blank" rel="noopener noreferrer">{match[1]}</a>
        <span className="cv-confirm-meta"> ({host})</span>
      </Fragment>,
    );
    last = start + match[0].length;
  }
  if (last === 0) return linkify(text);
  if (last < text.length) parts.push(<Fragment key={last}>{linkify(text.slice(last))}</Fragment>);
  return parts;
}

/** The same words where nothing can be pressed: the label alone. */
export function plainCard(text: string): string {
  return text.replace(LABELLED_RE, '$1');
}
