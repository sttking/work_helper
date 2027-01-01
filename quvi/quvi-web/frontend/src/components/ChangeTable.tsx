import { t } from '../i18n';
import { linkAddresses } from './addresses';
import { Folded } from './Folded';

/** One item a write changes, as it is stored: `target` is its stored name, `from` and `to` the stored values. */
export interface Change {
  target: string;
  from?: string;
  to?: string;
  /** The item and its values in the person's words. `rawFrom`·`rawTo`: the stored values those words stand for. Absent on a card from before there were any. */
  shown?: { name: string; from: string; to: string; rawFrom?: string; rawTo?: string };
  /** The write leaves it as it is. */
  kept?: boolean;
}

/** What is no changed item but has to be read before pressing. */
export interface CardSection {
  name: string;
  items?: string[];
  /** Kept as it is written, line breaks and all. */
  text?: string;
}

const CHARS = 150;
const TEXT_CHARS = 1500;

export const nameOf = (change: Change) => change.shown?.name ?? change.target;
export const wasOf = (change: Change) => change.shown?.from ?? change.from ?? '';
export const willOf = (change: Change) => change.shown?.to ?? change.to ?? '';

// 끝에서만 다른 두 값은 앞만 보이면 같아 보인다 — 달라지는 자리 조금 앞에서부터 보인다.
function differsAt(a: string, b: string): number {
  const [x, y] = [Array.from(a), Array.from(b)];
  let i = 0;
  while (i < x.length && i < y.length && x[i] === y[i]) i++;
  return i < CHARS - 30 || x.length === 0 || y.length === 0 ? 0 : i - 30;
}

// 값에 적힌 `[이름](주소)` 를 링크로 바꾸면 저장될 주소가 이름 뒤로 숨는다 — 드러난 주소만 링크로 연다.
function Value({ value, from = 0 }: { value: string; from?: number }) {
  return <Folded text={value} chars={CHARS} rows={8} from={from} draw={linkAddresses} />;
}

function Row({ change }: { change: Change }) {
  const [was, will] = [wasOf(change), willOf(change)];
  const from = differsAt(was, will);
  return <tr><td>{nameOf(change)}</td><td><Value value={was} from={from} /></td><td><Value value={will} from={from} /></td></tr>;
}

/** What a write changes: item, now, after. The items it leaves as they are stay folded under the table and say how many they are. */
export function ChangeTable({ changes, ...rest }: { changes: Change[]; 'data-testid'?: string }) {
  const changed = changes.filter((change) => !change.kept);
  const kept = changes.filter((change) => change.kept);
  return (
    <>
      {changed.length > 0 && (
        <table className="change-table" {...rest}>
          <thead>
            <tr><th>{t('confirm.changes.target')}</th><th>{t('confirm.changes.from')}</th><th>{t('confirm.changes.to')}</th></tr>
          </thead>
          <tbody>{changed.map((change, i) => <Row key={i} change={change} />)}</tbody>
        </table>
      )}
      {kept.length > 0 && (
        <details className="change-table__fold">
          <summary>{t('confirm.changes.kept', { n: kept.length })}</summary>
          <table className="change-table">
            <tbody>{kept.map((change, i) => <tr key={i}><td>{nameOf(change)}</td><td><Value value={willOf(change)} /></td></tr>)}</tbody>
          </table>
        </details>
      )}
    </>
  );
}

const hidesStored = ({ shown }: Change) => shown?.rawFrom !== undefined || shown?.rawTo !== undefined;

/** The tool that writes, and the stored value behind each one said in words — folded: nobody needs it to decide, and nobody is kept from it. */
export function StoredValues({ tool, changes }: { tool: string; changes: Change[] }) {
  return (
    <details className="change-table__fold">
      <summary>{t('confirm.stored')}</summary>
      <dl className="change-table__stored">
        <div><dt>{t('confirm.stored.tool')}</dt><dd><code>{tool}</code></dd></div>
        {changes.filter(hidesStored).map((change, i) => (
          <div key={i}>
            <dt>{nameOf(change)}</dt>
            <dd>
              <code>{change.target}</code>: {!change.kept && <><code>{change.from}</code> → </>}<code>{change.to}</code>
            </dd>
          </div>
        ))}
      </dl>
    </details>
  );
}

export function CardSections({ sections }: { sections: CardSection[] }) {
  return (
    <>
      {sections.map(({ name, items = [], text }, i) => (
        <section key={i} className="card-section" aria-label={name}>
          <b>{name}</b>
          {text !== undefined ? <pre><Folded text={text} chars={TEXT_CHARS} rows={30} draw={linkAddresses} /></pre>
            : items.length === 1 ? <span><Value value={items[0]} /></span>
              : <ul>{items.map((item, j) => <li key={j}><Value value={item} /></li>)}</ul>}
        </section>
      ))}
    </>
  );
}
