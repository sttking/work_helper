import { useState } from 'react';
import { t } from '../i18n';
import { Folded } from './Folded';
import { LinkButton } from './LinkButton';

const FOLD_CHARS = 200;
const FOLD_ROWS = 6;
const SHOWN_ARGUMENTS = 8;

/**
 * The call a person is asked to let through — `head` names the tool, `lines` are its arguments as quring wrote them, one each. A
 * long value and the arguments past the eighth are folded and say how much there is; opened, every character is there. Drawn as
 * text only: a link made of `[label](address)` would hide the address that is sent.
 */
export function CallLines({ head, lines }: { head?: string; lines: string[] }) {
  const [all, setAll] = useState(false);
  const rest = lines.length - SHOWN_ARGUMENTS;
  return (
    <ul className="call-lines">
      {head !== undefined && <li>{head}</li>}
      {(all ? lines : lines.slice(0, SHOWN_ARGUMENTS)).map((line, i) => (
        <li key={i}><Folded text={line} chars={FOLD_CHARS} rows={FOLD_ROWS} /></li>
      ))}
      {rest > 0 && (
        <li>
          <LinkButton data-looks="keeps" className="call-lines__more" aria-expanded={all} onClick={() => setAll(!all)}>
            {all ? t('callLines.fold') : t('callLines.rest', { count: rest, total: lines.length })}
          </LinkButton>
        </li>
      )}
    </ul>
  );
}
