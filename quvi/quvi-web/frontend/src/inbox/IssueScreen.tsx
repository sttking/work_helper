import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { AdminPageHeader } from '../components/AdminPageHeader';
import { DetailPanel, DetailText } from '../components/DetailPanel';
import { EmptyState } from '../components/EmptyState';
import { LoadFailed, Loading } from '../components/Loading';
import { Pill, type PillTone } from '../components/Pill';
import { StatusBadge } from '../components/StatusBadge';
import { showAlert } from '../components/Toast';
import { t, type StringKey } from '../i18n';
import { OldScreenLink } from '../links/OldScreenLink';
import { useTimePrefs } from '../time';
import { answerQuestion, getIssue, isAbsent, listAnswerBranches, sentenceOf, type AnswerBody, type AnswerBranch, type Issue, type IssueEvent } from './api';
import { AnswerForm, AnsweredBox, EMPTY_DRAFT, QuestionBlock, QuestionOptions, hasAnswer, whenOf } from './Question';
import { useUnsentGuard } from './useUnsentGuard';
import './inbox.css';

/**
 * One Issue at `/admin/inbox/<id>` — drawn in full for a Question: the question and its evidence, the box to answer it, the
 * answer received, and the timeline. Any other kind is not drawn here: its notification link opens a
 * conversation that reads it, as every old operator screen address does.
 */
/** The two addresses this screen set draws: the queue of open Questions and one Issue. */
export const isInboxScreen = (pathname: string) => /^\/admin\/inbox\/(answer|\d+)\/?$/.test(pathname);

export const issuePath = (id: number | string) => `/admin/inbox/${id}`;

type Load =
  | { kind: 'loading' }
  | { kind: 'failed'; absent: boolean; said: string }
  | { kind: 'ready'; issue: Issue; canAnswer: boolean; branches: AnswerBranch[] };

const KIND_TONE: Record<string, PillTone> = { SEMANTIC_LAYER: 'blue', GOLD_SQL: 'purple', VOC: 'red', QUFEED: 'green' };

/** An enum word the string catalogue knows, else the word itself (a kind or reason added after this screen was built). */
function known(prefix: string, word: string | null | undefined): string {
  if (!word) return '';
  const sentence = t(`${prefix}.${word}` as StringKey) as string | undefined;
  return sentence ?? word;
}

export function IssueScreen({ id }: { id: number }) {
  const [load, setLoad] = useState<Load>({ kind: 'loading' });
  const read = useCallback(async (live: () => boolean) => {
    try {
      const { issue, canAnswer } = await getIssue(id);
      const answerable = canAnswer && issue.question != null && issue.state === 'OPEN' && issue.question.answer == null;
      const branches = answerable ? await listAnswerBranches().catch(() => []) : [];
      if (live()) setLoad({ kind: 'ready', issue, canAnswer, branches });
    } catch (e) {
      if (live()) setLoad({ kind: 'failed', absent: isAbsent(e), said: sentenceOf(e, '') });
    }
  }, [id]);
  useEffect(() => {
    let live = true;
    setLoad({ kind: 'loading' });
    void read(() => live);
    return () => { live = false; };
  }, [read]);

  return (
    <div className="inbox issue-detail voc-detail" data-testid="inbox-issue">
      {load.kind === 'loading' && <Loading />}
      {load.kind === 'failed' && load.absent && <OldScreenLink />}
      {load.kind === 'failed' && !load.absent && <EmptyState><LoadFailed detail={load.said || t('inbox.loadFailed')} /></EmptyState>}
      {load.kind === 'ready' && load.issue.question == null && <OldScreenLink />}
      {load.kind === 'ready' && load.issue.question != null && <Detail issue={load.issue} canAnswer={load.canAnswer} branches={load.branches} onAnswered={() => void read(() => true)} />}
    </div>
  );
}

function Detail({ issue, canAnswer, branches, onAnswered }: { issue: Issue; canAnswer: boolean; branches: AnswerBranch[]; onAnswered: () => void }) {
  useTimePrefs();
  const q = issue.question;
  const open = issue.state === 'OPEN';
  const asking = canAnswer && q != null && open && q.answer == null;
  const [draft, setDraft] = useState<AnswerBody>(EMPTY_DRAFT);
  const [busy, setBusy] = useState(false);
  const sent = useRef(false);
  const latest = useRef({ draft, asking });
  latest.current = { draft, asking };
  useUnsentGuard(() => (latest.current.asking && !sent.current && hasAnswer(latest.current.draft) ? [issue.id] : []));

  async function submit() {
    setBusy(true);
    try {
      if (await answerQuestion(issue.id, draft)) {
        sent.current = true;
        // The box the answer leaves behind says it is recorded only — a toast would be gone with the next draw.
        onAnswered();
      }
    } catch (e) {
      showAlert(`${t('inbox.answer.failed')}: ${sentenceOf(e, e instanceof Error ? e.message : '')}`, 'error');
    } finally {
      setBusy(false);
    }
  }

  const opened = whenOf(issue.createdAt) || '-';
  const survey = q?.source === 'SURVEY';
  return (
    <>
      <AdminPageHeader left={<StateBadge issue={issue} />} />
      <h1 className="issue-detail__title">
        <span className="issue-no">#{issue.id}</span>
        <span>{issue.title}</span>
      </h1>
      <p className="issue-detail__sub">
        {t(survey ? 'inbox.detail.openedByBot' : 'inbox.detail.opened', { who: survey ? t('inbox.opener.SURVEY') : personOf(issue.createdBy, issue.createdByName), when: opened })}
      </p>

      <div className="issue-detail__grid">
        <div className="issue-detail__main">
          {q != null && (
            <DetailPanel title={t('inbox.question.title')}>
              <QuestionBlock issue={issue} />
              {asking && <AnswerForm issue={issue} branches={branches} draft={draft} onDraft={setDraft} onSubmit={() => void submit()} busy={busy} />}
              {q.answer != null && <AnsweredBox issue={issue} />}
              {!asking && q.answer == null && <QuestionOptions issue={issue} />}
            </DetailPanel>
          )}
          {(q == null || issue.body != null) && (
            <DetailPanel title={t('inbox.detail.description')}>
              {issue.body != null ? <DetailText>{issue.body}</DetailText> : <DetailText empty>{t('inbox.detail.noDescription')}</DetailText>}
            </DetailPanel>
          )}
          <DetailPanel title={t('inbox.detail.activity')}>
            <ol className="voc-thread">
              {(issue.events ?? []).map((e) => <EventRow key={e.id} event={e} />)}
            </ol>
          </DetailPanel>
        </div>
        <aside className="issue-detail__side voc-detail-section">
          <SideRow label={t('inbox.col.assignee')}>
            {issue.assigneeId != null ? personOf(issue.assigneeId, issue.assigneeName) : <span className="issue-muted">{t('inbox.unassigned')}</span>}
          </SideRow>
          <SideRow label={t('inbox.col.due')}>{issue.dueDate ?? <span className="issue-muted">-</span>}</SideRow>
          <SideRow label={t('inbox.col.kind')}><Pill tone={KIND_TONE[issue.kind] ?? 'amber'}>{known('inbox.kind', issue.kind)}</Pill></SideRow>
          <SideRow label={t('inbox.col.linked')}>
            {(issue.links ?? []).length === 0
              ? <span className="issue-muted">{t('inbox.link.none')}</span>
              : <ul className="issue-side__links">{(issue.links ?? []).map((l) => (
                <li key={l.id}><span><span className="issue-muted">{known('inbox.link', l.type)}</span> {l.label ?? l.refId}</span></li>
              ))}</ul>}
          </SideRow>
        </aside>
      </div>
    </>
  );
}

function personOf(id: string | null | undefined, name: string | null | undefined): string {
  return name && name !== id ? name : id ?? '';
}

function SideRow({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="issue-side__row">
      <span className="voc-detail-meta-label">{label}</span>
      <div>{children}</div>
    </div>
  );
}

/** Open is neutral; closed as Completed is the one success; closed as Not planned is neutral. */
function StateBadge({ issue }: { issue: Issue }) {
  if (issue.state === 'OPEN') return <StatusBadge>{t('inbox.state.OPEN')}</StatusBadge>;
  const reason = issue.closeReason ?? 'COMPLETED';
  return <StatusBadge tone={reason === 'COMPLETED' ? 'success' : 'neutral'}>{known('inbox.closeReason', reason)}</StatusBadge>;
}

function EventRow({ event: e }: { event: IssueEvent }) {
  const who = personOf(e.actorId, e.actorName);
  const when = whenOf(e.createdAt);
  const via = e.viaAgent === true && <Pill rounded>{t('inbox.via.agent')}</Pill>;
  if (e.type === 'COMMENTED' || e.type === 'ANSWERED') {
    return (
      <li className="voc-thread-entry voc-thread-entry--operator">
        <div className="voc-thread-entry-head">
          <span>
            <strong>{who}</strong>{' '}
            {e.type === 'ANSWERED' && (e.detail ? t('inbox.event.ANSWERED', { labels: e.detail }) : t('inbox.event.ANSWERED_TEXT'))} {via}
          </span>
          <span>{when}</span>
        </div>
        {e.body != null && <DetailText>{e.body}</DetailText>}
      </li>
    );
  }
  const opened = e.type === 'CREATED' && e.detail?.startsWith('question:') === true;
  const source = opened ? (e.detail ?? '').slice('question:'.length).split(':', 1)[0] : '';
  return (
    <li className="issue-event">
      <strong title={source === 'SURVEY' ? e.actorId ?? undefined : undefined}>{source === 'SURVEY' ? t('inbox.opener.SURVEY') : who}</strong>
      <span>{eventText(e, opened)}</span>
      {via}
      <span className="issue-muted">{when}</span>
    </li>
  );
}

function eventText(e: IssueEvent, opened: boolean): string {
  const [head, ...rest] = (e.detail ?? '').split('\n');
  const tail = rest.join('\n');
  const link = () => { const [type, ...ref] = (e.detail ?? '').split(':'); return `${known('inbox.link', type)} ${ref.join(':')}`; };
  switch (e.type) {
    case 'CREATED': return t(opened ? 'inbox.event.QUESTION_OPENED' : 'inbox.event.CREATED');
    case 'ASSIGNED': return e.detail == null ? t('inbox.event.UNASSIGNED') : t('inbox.event.ASSIGNED', { who: personOf(e.detail, e.detailName) });
    case 'DUE_CHANGED': return e.detail == null ? t('inbox.event.DUE_CLEARED') : t('inbox.event.DUE_CHANGED', { date: e.detail });
    case 'KIND_CHANGED': return t('inbox.event.KIND_CHANGED', { kind: known('inbox.kind', e.detail) });
    case 'TITLE_CHANGED': return t('inbox.event.TITLE_CHANGED', { title: e.detail ?? '' });
    case 'LINKED': return t('inbox.event.LINKED', { link: link() });
    case 'UNLINKED': return t('inbox.event.UNLINKED', { link: link() });
    case 'CLOSED': return t('inbox.event.CLOSED', { reason: known('inbox.closeReason', head) + (tail !== '' ? ` — ${tail}` : '') });
    case 'REOPENED': return t('inbox.event.REOPENED');
    default: return e.type;
  }
}
