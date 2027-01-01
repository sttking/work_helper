import { Fragment, useState, type ReactNode } from 'react';
import { t } from '../i18n';
import { LinkButton } from './LinkButton';

const asIs = (text: string): ReactNode => text;

interface FoldedProps {
  text: string;
  chars: number;
  rows: number;
  /** Where in the text the folded part starts, in characters — for a text whose telling part is further in. */
  from?: number;
  /** How the whole text is drawn. The folded head is always plain: a link cut in the middle would open another address. */
  draw?: (text: string) => ReactNode;
}

/** A text of a confirmation card. A long one is folded, says its whole length, and opens in place to the last character. */
export function Folded({ text, chars, rows, from = 0, draw = asIs }: FoldedProps) {
  const [open, setOpen] = useState(false);
  const all = Array.from(text);
  const head = all.slice(from, from + chars).join('').split('\n').slice(0, rows).join('\n');
  if (head.length === text.length) return <>{draw(text)}</>;
  return (
    <>
      {open ? draw(text) : `${from > 0 ? '…' : ''}${head}${from + chars < all.length || head.length < all.slice(from).join('').length ? '…' : ''}`}{' '}
      <LinkButton data-looks="keeps" className="call-lines__more" aria-expanded={open} onClick={() => setOpen(!open)}>
        {open ? t('callLines.fold') : t('callLines.whole', { count: all.length.toLocaleString() })}
      </LinkButton>
    </>
  );
}

// As much as a card showed of a server's words before it could fold: nothing that was in sight is folded now.
const SAID_LINES = 30;
const SAID_CHARS = 500;

/** The words a server, or quring, puts to the person — each line an `<li>` for the caller's list. */
export function SaidLines({ lines, draw }: { lines: string[]; draw?: (text: string) => ReactNode }) {
  const [all, setAll] = useState(false);
  const rest = lines.length - SAID_LINES;
  return (
    <Fragment>
      {(all ? lines : lines.slice(0, SAID_LINES)).map((line, i) => (
        <li key={i}><Folded text={line} chars={SAID_CHARS} rows={SAID_LINES} draw={draw} /></li>
      ))}
      {rest > 0 && (
        <li>
          <LinkButton data-looks="keeps" className="call-lines__more" aria-expanded={all} onClick={() => setAll(!all)}>
            {all ? t('callLines.fold') : t('callLines.restLines', { count: rest, total: lines.length })}
          </LinkButton>
        </li>
      )}
    </Fragment>
  );
}
