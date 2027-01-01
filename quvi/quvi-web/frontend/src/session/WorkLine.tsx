import { t } from '../i18n';
import { cx } from '../components/cx';
import { formatDateTime, formatTimestamp, useTimePrefs } from '../time';
import { clockOf } from './clock';
import { useNow } from './useSession';
import type { SessionSummary } from './types';
import './work-line.css';

type Work = Pick<SessionSummary, 'state' | 'status' | 'startedAt' | 'endedAt' | 'doing' | 'updatedAt'>;

/** 지금 하는 일 한 마디 — 서버는 계획의 한 줄이나 도구 이름을 준다. 도구 이름은 문장으로 옮기고, 모르면 일하고 있다고만 한다. */
export function doingText(doing: string | undefined): string {
  const said = (doing ?? '').trim();
  if (said === '') return t('work.doing');
  return /^[A-Za-z][\w.:/-]*$/.test(said) ? t('work.doingWith', { tool: said }) : said;
}

/** 대화의 상태 한 줄의 갈래 — 돈 적이 없으면 null 이다. */
export function workStateOf(work: Work): 'running' | 'asking' | 'completed' | 'failed' | 'interrupted' | null {
  if (work.state === 'asking') return 'asking';
  if (work.state === 'running' || work.state === 'background') return 'running';
  if (work.status === 'completed' || work.status === 'failed' || work.status === 'interrupted') return work.status;
  return null;
}

const ENDED = { completed: 'work.completed', failed: 'work.failed', interrupted: 'work.stopped' } as const;

/** 세션 하나가 무엇을 하고 있나 — 작업창의 줄과 대화 안의 작업 카드가 같은 말로 말한다. */
export function WorkLine({ work, className }: { work: Work; className?: string }) {
  const prefs = useTimePrefs();
  const state = workStateOf(work);
  const now = useNow(state === 'running');
  if (state === 'running') {
    return (
      <span className={cx('work-line work-line--running', className)} data-testid="work-line" data-state={state}>
        <span className="spinner work-line__spinner" aria-hidden />
        <span className="work-line__text">{doingText(work.doing)}</span>
        {work.startedAt !== undefined && <span className="work-line__time">{` · ${clockOf(now - work.startedAt)}`}</span>}
      </span>
    );
  }
  if (state === 'asking') {
    return <span className={cx('work-line work-line--asking', className)} data-testid="work-line" data-state={state}>{t('work.needsHuman')}</span>;
  }
  const at = work.endedAt ?? work.updatedAt;
  return (
    <span className={cx('work-line', state === 'failed' && 'work-line--failed', className)} data-testid="work-line" data-state={state ?? 'none'}>
      {state !== null && <span className="work-line__state">{`${t(ENDED[state])} · `}</span>}
      <time className="work-line__text" dateTime={new Date(at).toISOString()} title={formatDateTime(at, prefs)}>{formatTimestamp(at, prefs)}</time>
    </span>
  );
}
