import { Button } from '../components/Button';
import { Folded } from '../components/Folded';
import { Loading } from '../components/Loading';
import { t, type StringKey } from '../i18n';
import { formatDateTime, useTimePrefs } from '../time';
import type { Commit, CommitTrigger, Item } from './api';
import { ConditionChip } from './items';

/** 커밋 목록은 처음엔 최근 것만 펼친다(web_quvi 와 같은 수). */
const COMMITS_SHOWN = 10;
// A shared body can be four times as long as one's own — it opens in place.
const BODY_CHARS = 240;
const BODY_ROWS = 4;

const TRIGGER_LABEL: Record<CommitTrigger, StringKey> = {
  MANUAL: 'myContext.trigger.manual',
  BEFORE_AGENT_EDIT: 'myContext.trigger.beforeAgentEdit',
  BEFORE_RESTORE: 'myContext.trigger.beforeRestore',
  RESTORE: 'myContext.trigger.restore',
};

function triggerLabel(c: Commit): string {
  const label = TRIGGER_LABEL[c.trigger] ? t(TRIGGER_LABEL[c.trigger]) : c.trigger;
  return c.trigger === 'RESTORE' && c.restoredFrom != null ? t('myContext.restoredToLabel', { n: c.restoredFrom, label }) : label;
}

/** Items someone else keeps and that load into this person's turns — nothing here takes a press but unfolding. */
export function SharedItems({ lead, items, empty }: { lead: string; items: Item[]; empty: string }) {
  return (
    <>
      <p className="mc-lead">{lead}</p>
      {items.length === 0 && <p className="mc-none">{empty}</p>}
      {items.length > 0 && (
        <ul className="mc-list">
          {items.map((item) => (
            <li key={item.id} className="mc-item mc-item--read" data-testid={`my-context-shared-${item.id}`}>
              <span className="mc-item__name">{item.name}</span>
              {item.kind === 'SKILL' ? <ConditionChip item={item} /> : <span className="mc-item__when">{t('myContext.always')}</span>}
              {item.body && <div className="mc-item__whole"><Folded text={item.body} chars={BODY_CHARS} rows={BODY_ROWS} /></div>}
            </li>
          ))}
        </ul>
      )}
    </>
  );
}

interface CommitsProps {
  /** `null` until they are read. */
  commits: Commit[] | null;
  error: string;
  all: boolean;
  onAll: () => void;
  onCommit: () => void;
  onRevert: (c: Commit) => void;
}

/** 커밋 — 지금 상태 전체를 남겨 두고 그때로 되돌리는 자리. 화면은 남긴 상태라 부르고, agent 가 커밋 번호로 말하는 그 번호를 앞에 세운다. */
export function Commits({ commits, error, all, onAll, onCommit, onRevert }: CommitsProps) {
  const time = useTimePrefs();
  const shown = commits === null ? [] : all ? commits : commits.slice(0, COMMITS_SHOWN);
  return (
    <>
      <p className="mc-lead">{t('myContext.commit.desc')}</p>
      <div className="mc-commit-now">
        <Button variant="dark" size="sm" data-testid="my-context-commit" onClick={onCommit}>{t('myContext.commitNow')}</Button>
      </div>
      {commits === null && <Loading />}
      {error && <p className="mc-none mc-none--failed" role="alert">{error}</p>}
      {commits !== null && commits.length === 0 && !error && <p className="mc-none">{t('myContext.noCommits')}</p>}
      {shown.length > 0 && (
        <ul className="mc-rows">
          {shown.map((c) => (
            <li key={c.id} className="mc-row" data-testid={`my-context-commit-${c.id}`}>
              <span className="mc-row__text">
                <span className="mc-row__title">{`#${c.id} · ${formatDateTime(c.at, time)}`}</span>
                <span className="mc-row__desc">{triggerLabel(c)}</span>
                <span className="mc-row__desc">{c.names.length === 0 ? t('myContext.emptyCommit') : c.names.join(', ')}</span>
              </span>
              <Button variant="dark" size="sm" aria-label={t('myContext.revertTo', { n: c.id })} onClick={() => onRevert(c)}>
                {t('myContext.revert')}
              </Button>
            </li>
          ))}
        </ul>
      )}
      {commits !== null && commits.length > shown.length && (
        <div className="mc-more">
          <Button variant="dark" size="sm" onClick={onAll}>{t('myContext.moreCommits', { n: commits.length - shown.length })}</Button>
        </div>
      )}
    </>
  );
}
