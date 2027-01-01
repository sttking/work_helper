import { useCallback, useEffect, useRef, useState } from 'react';
import { t } from '../i18n';
import { Icon } from '../components/Icon';
import { listSubSessions } from './api';
import { sessionPath } from './SessionList';
import type { SessionBrief, SessionSummary, SubSession, UserMessageEntry, WorkReport } from './types';
import { useSoonChanged } from './useSoonChanged';
import { WorkLine, workStateOf } from './WorkLine';
import './work.css';

const DOING_MS = 5000;
// 카드 목록이 늦거나 오지 않아도 글은 이만큼만 기다린다.
const CARDS_WAIT_MS = 1000;

/** 이 탭에서 본 대화의 맡긴 일 — 돌아오면 다시 읽는 동안 이것이 선다. 늦게 서면 대화가 그만큼 밀린다. */
const seen = new Map<string, SubSession[]>();

/**
 * 이 대화가 연 서브 세션들. 대화가 바뀌었다는 신호마다, 하나라도 도는 동안은 `DOING_MS` 마다 다시 읽는다(「지금 하는 일」은 신호로 오지
 * 않는다). `id` 가 null 이면 읽지 않는다 — 서브 세션은 또 다른 서브 세션을 열지 못한다.
 *
 * @param initial 방금 읽은 대화 상세에 실려 온 목록. 여기서 따로 읽은 목록이 있으면 쓰지 않는다
 * @returns 아직 아무 목록도 모르면 null
 */
export function useSubSessions(id: string | null, updates: number, initial?: SubSession[]): SubSession[] | null {
  const [items, setItems] = useState<SubSession[] | null>(() => (id === null ? [] : seen.get(id) ?? null));
  const listed = useRef(false);
  const [asked, setAsked] = useState(0);
  const again = useCallback(() => setAsked((n) => n + 1), []);

  useEffect(() => {
    listed.current = false;
    setItems(id === null ? [] : seen.get(id) ?? null);
  }, [id]);
  useEffect(() => {
    if (id === null || initial === undefined || listed.current) return;
    seen.set(id, initial);
    setItems(initial);
  }, [id, initial]);
  useEffect(() => {
    if (id === null) return;
    // 초기 상세 응답에 subSessions 가 이미 실려 왔으면 최초 1회 /sub-sessions 요청을 건너뛴다.
    // 이후 신호(updates)나 폴링(asked)이 오면 기존처럼 /sub-sessions 를 다시 읽는다.
    if (initial !== undefined && asked === 0 && updates === 0) return;
    let live = true;
    listSubSessions(id).then((read) => {
      seen.set(id, read);
      if (!live) return;
      listed.current = true;
      setItems(read);
    }, () => undefined);
    return () => { live = false; };
  }, [id, asked, updates, initial !== undefined]);

  useSoonChanged(id !== null, again);

  const shown = id === null ? NO_WORKS : items ?? initial ?? null;
  const running = shown !== null && shown.some((work) => workStateOf(work) === 'running');
  useEffect(() => {
    if (!running) return;
    const poll = setInterval(() => { if (document.visibilityState !== 'hidden') again(); }, DOING_MS);
    return () => clearInterval(poll);
  }, [running, again]);
  return shown;
}

/** 읽은 일이 없을 때의 빈 목록. */
export const NO_WORKS: SubSession[] = [];

/**
 * 처음 여는 동안 글을 붙들지 — 글과 카드는 따로 오므로, 먼저 온 글만 그리면 뒤에 선 카드가 대화를 민다. 한 번 놓으면 다시 붙들지 않는다.
 *
 * @param arrived 글이 왔다
 * @param lacking 카드가 있을 수 있는 대화인데 목록을 아직 모른다
 */
export function useHeldForCards(arrived: boolean, lacking: boolean): boolean {
  const [released, setReleased] = useState(false);
  useEffect(() => {
    if (released || !arrived) return undefined;
    if (!lacking) {
      setReleased(true);
      return undefined;
    }
    const timer = setTimeout(() => setReleased(true), CARDS_WAIT_MS);
    return () => clearTimeout(timer);
  }, [arrived, lacking, released]);
  return arrived && lacking && !released;
}

// 미리 읽어 본 작업 — 읽는 동안 대화 목록이 또 바뀌어도 같은 일로 다시 묻지 않는다.
const asked = new Set<string>();

/**
 * 기본 채팅을 떠나 있는 동안 그 대화가 새로 연 일을 미리 읽어 둔다 — 돌아와서 읽으면 카드가 글보다 늦게 서며 대화를 민다. 이 탭에서 본
 * 적 없는 대화는 읽지 않는다.
 *
 * @param away 떠나 있는 기본 채팅. 화면에 있거나 없으면 null
 * @param rows 내 대화 목록
 */
export function useWorksKept(away: string | null, rows: readonly SessionSummary[]): void {
  useEffect(() => {
    const known = away === null ? undefined : seen.get(away);
    if (away === null || known === undefined) return;
    const fresh = rows.filter((row) => row.parentSessionId === away && !asked.has(row.id) && !known.some((work) => work.id === row.id));
    if (fresh.length === 0) return;
    fresh.forEach((row) => asked.add(row.id));
    listSubSessions(away).then((read) => { seen.set(away, read); }, () => fresh.forEach((row) => asked.delete(row.id)));
  }, [away, rows]);
}

const titleOf = (work: { title?: string; task?: string }) => work.title?.trim() || work.task?.trim() || t('session.untitled');

/** 맡긴 일 하나 — 맡긴 답 아래에 서고, 누르면 그 세션으로 간다. */
export function WorkCard({ work }: { work: SubSession }) {
  return (
    <a className="work-card" href={sessionPath(work.id)} data-testid={`work-card-${work.id}`}>
      <span className="work-card__head">
        <Icon name="listTodo" />
        <b className="work-card__title" title={titleOf(work)}>{titleOf(work)}</b>
        <Icon name="chevronRight" className="work-card__go" />
      </span>
      <WorkLine work={work} />
    </a>
  );
}

const TOLD: Partial<Record<WorkReport['status'], Parameters<typeof t>[0]>> = {
  asking: 'work.needsHuman', failed: 'work.failed', interrupted: 'work.stopped',
};

/** 서브 세션의 소식이 온 자리 — 아래의 답이 어느 작업의 것인지 제목으로 말한다. 에이전트에게 간 글은 보이지 않는다. */
export function WorkReports({ message }: { message: UserMessageEntry }) {
  return (
    <div className="work-reports" data-testid="work-reports">
      {(message.reports ?? []).map((report) => (
        <a key={report.sessionId} className="work-report" href={sessionPath(report.sessionId)}>
          <Icon name="listTodo" />
          <span className="work-report__title">{titleOf(report)}</span>
          {TOLD[report.status] && <span className="work-report__told">{t(TOLD[report.status]!)}</span>}
          <Icon name="chevronRight" />
        </a>
      ))}
    </div>
  );
}

/** 기다리던 일의 소식이 온 자리 — 무슨 일인지는 아래의 답이 말한다. 에이전트에게 간 글은 보이지 않는다. */
export function WaitNews() {
  return (
    <div className="work-reports" data-testid="wait-news">
      <span className="work-report work-report--plain">{t('session.message.waited')}</span>
    </div>
  );
}

const PARTS = [['request', 'brief.request'], ['goal', 'brief.goal'], ['constraints', 'brief.constraints'], ['context', 'brief.context'], ['scope', 'brief.scope'], ['tell', 'brief.tell']] as const;

/** 기본 채팅이 연 세션의 맨 위 — 접으면 요청 원문과 목표 두 줄, 펴면 맡긴 것 전부. */
export function BriefBox({ brief }: { brief: SessionBrief }) {
  const [open, setOpen] = useState(false);
  const files = brief.requestFiles ?? [];
  const request = brief.request?.trim() ?? '';
  const attached = files.length > 0 ? t('brief.files', { names: files.join(', ') }) : '';
  return (
    <section className="brief" aria-label={t('brief.title')} data-testid="brief" data-open={open}>
      <header className="brief__head">
        <h3 className="brief__title">{t('brief.title')}</h3>
        <button type="button" data-looks="keeps" className="brief__toggle" aria-expanded={open} data-testid="brief-toggle" onClick={() => setOpen((o) => !o)}>
          {t(open ? 'brief.fold' : 'brief.unfold')}
          <Icon name="chevronDown" className="brief__chevron" />
        </button>
      </header>
      {open ? (
        <dl className="brief__parts">
          {PARTS.map(([key, name]) => {
            const text = [brief[key]?.trim(), key === 'request' ? attached : ''].filter(Boolean).join('\n');
            return text !== '' && <div key={key} className="brief__part"><dt>{t(name)}</dt><dd>{text}</dd></div>;
          })}
        </dl>
      ) : (
        <>
          {request !== '' && <p className="brief__request">{`“${request}”`}{attached !== '' && ` (${attached})`}</p>}
          {brief.goal && <p className="brief__goal">{`${t('brief.goal')}: ${brief.goal}`}</p>}
        </>
      )}
    </section>
  );
}
