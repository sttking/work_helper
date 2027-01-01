import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AdminPageHeader } from '../components/AdminPageHeader';
import { Alert } from '../components/Alert';
import { Button } from '../components/Button';
import { Card } from '../components/Card';
import { EmptyState } from '../components/EmptyState';
import { InfoTip, InfoTipHead } from '../components/InfoTip';
import { LoadFailed, Loading } from '../components/Loading';
import { StatusBadge, type StatusTone } from '../components/StatusBadge';
import { showAlert } from '../components/Toast';
import { t } from '../i18n';
import {
  answerQuestion, isAbsent, listAnswerBranches, listIssueAssignees, listOpenQuestions, sentenceOf,
  type AnswerBody, type AnswerBranch, type Assignee, type Issue, type OpenQuestions,
} from './api';
import { AnswerForm, EMPTY_DRAFT, OpenerName, PICK_KEYS, QuestionBlock, QuestionOptions, hasAnswer, whenOf } from './Question';
import { ForwardModal, WrongModal } from './TriageModals';
import { useUnsentGuard } from './useUnsentGuard';
import './inbox.css';

/**
 * Answering the open Questions — web_quvi's issue-answer page: one card at a time, a dot per question, the keys, and a summary
 * of how each was settled. An answer is not an edit: it records the picks, the free answer and the Branch, and changes nothing in
 * the Semantic Layer. What is a right answer (an option, one pick, an open Branch) is quvi-data's to judge.
 * A person without the answer handle gets the questions listed, not stepped through.
 */
export const ANSWER_PATH = '/admin/inbox/answer';

type Outcome = 'answered' | 'forwarded' | 'wrong' | 'skipped';
type Outcomes = Record<number, Outcome | null>;
type Drafts = Record<number, AnswerBody>;

const BADGE: Record<Outcome, StatusTone> = { answered: 'success', forwarded: 'neutral', wrong: 'neutral', skipped: 'warning' };

/** The card to show after `at`: the next one not yet settled, else the first from the top, else -1 (all handled). */
function nextAfter(issues: Issue[], outcomes: Outcomes, at: number): number {
  const pending = (i: number) => outcomes[issues[i].id] === null;
  for (let i = at + 1; i < issues.length; i++) if (pending(i)) return i;
  for (let i = 0; i < issues.length; i++) if (pending(i)) return i;
  return -1;
}

type Load =
  | { kind: 'loading' }
  | { kind: 'failed'; absent: boolean; said: string }
  | { kind: 'ready'; data: OpenQuestions; branches: AnswerBranch[] };

export function AnswerQueue() {
  const [load, setLoad] = useState<Load>({ kind: 'loading' });
  useEffect(() => {
    let live = true;
    (async () => {
      try {
        const data = await listOpenQuestions();
        // Branches are only for answering; a person who cannot answer does not read them.
        const branches = data.canAnswer && data.issues.length > 0 ? await listAnswerBranches().catch(() => []) : [];
        if (live) setLoad({ kind: 'ready', data, branches });
      } catch (e) {
        if (live) setLoad({ kind: 'failed', absent: isAbsent(e), said: sentenceOf(e, '') });
      }
    })();
    return () => { live = false; };
  }, []);

  return (
    <div className="inbox iq-page" data-testid="inbox-answer">
      {load.kind === 'loading' && <Loading />}
      {load.kind === 'failed' && (
        <EmptyState>{load.absent ? <p>{t('inbox.absent')}</p> : <LoadFailed detail={load.said || t('inbox.loadFailed')} />}</EmptyState>
      )}
      {load.kind === 'ready' && <Queue data={load.data} branches={load.branches} />}
    </div>
  );
}

function Queue({ data, branches }: { data: OpenQuestions; branches: AnswerBranch[] }) {
  const { issues, total, canAnswer } = data;
  const [outcomes, setOutcomes] = useState<Outcomes>(() => Object.fromEntries(issues.map((i) => [i.id, null])));
  const [drafts, setDrafts] = useState<Drafts>({});
  const [at, setAt] = useState(issues.length > 0 ? 0 : -1);
  const [busy, setBusy] = useState(false);
  const [modal, setModal] = useState<{ kind: 'forward'; id: number; people: Assignee[] } | { kind: 'wrong'; id: number } | null>(null);
  const textRef = useRef<HTMLTextAreaElement | null>(null);

  const draftOf = useCallback((id: number) => drafts[id] ?? EMPTY_DRAFT, [drafts]);
  const current = canAnswer && at >= 0 ? issues[at] : null;

  // The key handler and the leave guard read the latest state when they fire, not what was drawn when they were set up.
  const live = useRef({ outcomes, drafts, current, busy, modal });
  live.current = { outcomes, drafts, current, busy, modal };
  // A card with a pick or a word not yet sent — answered, handed over and closed ones are not, a skipped one still is.
  useUnsentGuard(() => issues
    .filter((i) => {
      const done = live.current.outcomes[i.id];
      return done !== 'answered' && done !== 'forwarded' && done !== 'wrong' && hasAnswer(live.current.drafts[i.id] ?? EMPTY_DRAFT);
    })
    .map((i) => i.id));

  const settle = useCallback((id: number, state: Outcome) => {
    const next = { ...live.current.outcomes, [id]: state };
    setOutcomes(next);
    setAt(nextAfter(issues, next, issues.findIndex((i) => i.id === id)));
  }, [issues]);

  const run = useCallback(async (id: number, state: Outcome, fn: () => Promise<boolean>) => {
    if (live.current.busy) return;
    setBusy(true);
    live.current.busy = true;
    try {
      if (await fn()) settle(id, state);
    } catch (e) {
      showAlert(`${t('inbox.answer.failed')}: ${sentenceOf(e, e instanceof Error ? e.message : '')}`, 'error');
    } finally {
      setBusy(false);
      live.current.busy = false;
    }
  }, [settle]);

  const submit = useCallback((issue: Issue) => run(issue.id, 'answered', async () => {
    const done = await answerQuestion(issue.id, live.current.drafts[issue.id] ?? EMPTY_DRAFT);
    if (done) showAlert(t('inbox.answer.sent'), 'success');
    return done;
  }), [run]);

  const forward = useCallback(async (issue: Issue) => {
    if (live.current.busy) return;
    let people: Assignee[];
    try {
      // The candidates are those of the question's own Universe — a System Admin handing over another Universe's question gets its people.
      people = await listIssueAssignees(issue.id);
    } catch (e) {
      showAlert(`${t('inbox.answer.failed')}: ${sentenceOf(e, e instanceof Error ? e.message : '')}`, 'error');
      return;
    }
    setModal({ kind: 'forward', id: issue.id, people });
  }, []);

  const pickByKey = useCallback((issue: Issue, index: number): boolean => {
    const options = issue.question?.options ?? [];
    if (index >= PICK_KEYS || index >= options.length) return false;
    const label = options[index].label;
    const draft = live.current.drafts[issue.id] ?? EMPTY_DRAFT;
    const on = draft.labels.includes(label);
    // A single pick is undone by pressing its number again — a radio cannot unset itself, and a wrong pick would leave no way to answer in words alone.
    const labels = issue.question?.multiSelect === true ? (on ? draft.labels.filter((l) => l !== label) : [...draft.labels, label]) : on ? [] : [label];
    setDrafts((d) => ({ ...d, [issue.id]: { ...(d[issue.id] ?? EMPTY_DRAFT), labels } }));
    return true;
  }, []);

  useEffect(() => {
    if (!canAnswer) return;
    const onKey = (ev: KeyboardEvent) => {
      const { current: card, busy: working, drafts: all } = live.current;
      if (!card || working || ev.defaultPrevented || ev.altKey || ev.isComposing) return;
      // A modal or confirm dialog on screen owns the keys.
      if (document.querySelector('body > .modal, .confirm-dialog')) return;
      const target = ev.target as HTMLElement;
      const typing = target.matches?.('textarea, select, input[type="text"], input[type="search"]') === true;
      if (ev.key === 'Enter') {
        // Enter inside the free answer is a line break — answering from there takes Ctrl/⌘+Enter.
        if (target.tagName === 'TEXTAREA' && !(ev.ctrlKey || ev.metaKey)) return;
        if (target.tagName === 'SELECT' || target.closest?.('button, a')) return;
        ev.preventDefault();
        if (hasAnswer(all[card.id] ?? EMPTY_DRAFT)) void submit(card);
        return;
      }
      if (typing || ev.ctrlKey || ev.metaKey) return;
      const key = ev.key.toLowerCase();
      if (/^[1-9]$/.test(key)) {
        if (pickByKey(card, Number(key) - 1)) ev.preventDefault();
      } else if (key === 't') {
        ev.preventDefault();
        textRef.current?.focus();
      } else if (key === 's') {
        ev.preventDefault();
        settle(card.id, 'skipped');
      }
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, [canAnswer, submit, pickByKey, settle]);

  const handled = useMemo(() => issues.filter((i) => outcomes[i.id] !== null && outcomes[i.id] !== 'skipped').length, [issues, outcomes]);
  const counts = useMemo(() => {
    const c: Record<Outcome, number> = { answered: 0, forwarded: 0, wrong: 0, skipped: 0 };
    for (const i of issues) { const o = outcomes[i.id]; if (o) c[o] += 1; }
    return c;
  }, [issues, outcomes]);

  function revisit() {
    const next: Outcomes = {};
    for (const i of issues) next[i.id] = outcomes[i.id] === 'skipped' ? null : outcomes[i.id];
    setOutcomes(next);
    setAt(nextAfter(issues, next, -1));
  }

  const done = canAnswer && issues.length > 0 && at === -1;
  return (
    <>
      <AdminPageHeader
        left={<span className="admin-filter-count">{t('inbox.answerPage.scope', { n: total })}</span>}
        right={<span className="admin-filter-count" aria-live="polite">{current ? `#${current.id} · ${at + 1} / ${issues.length}` : ''}</span>} />

      {total > issues.length && <Alert tone="info" compact>{t('inbox.answerPage.batch', { loaded: issues.length, total })}</Alert>}

      {issues.length === 0 && <EmptyState><p>{t('inbox.answerPage.none')}</p></EmptyState>}

      {issues.length > 0 && !canAnswer && issues.map((issue) => (
        <Card key={issue.id} className="iq-card">
          <CardMeta issue={issue} />
          <QuestionBlock issue={issue} />
          <QuestionOptions issue={issue} />
        </Card>
      ))}

      {issues.length > 0 && canAnswer && (
        <>
          <div className="iq-progress">
            <ol className="iq-progress__dots" aria-label={t('inbox.answerPage.progress')}>
              {issues.map((issue, i) => (
                <li key={issue.id} title={`#${issue.id}`} data-issue-id={issue.id} data-state={outcomes[issue.id] ?? 'pending'}
                  className={['iq-progress__dot', outcomes[issue.id] ? `iq-progress__dot--${outcomes[issue.id]}` : '', current && i === at ? 'iq-progress__dot--now' : ''].filter(Boolean).join(' ')} />
              ))}
            </ol>
            <span className="admin-filter-count">{t('inbox.answerPage.progressText', { handled, total: issues.length })}</span>
          </div>

          {current && (
            <Card key={current.id} className="iq-card" data-testid="iq-card">
              <CardMeta issue={current} />
              <QuestionBlock issue={current} />
              <AnswerForm issue={current} branches={branches} draft={draftOf(current.id)} busy={busy} textRef={textRef}
                onDraft={(next) => setDrafts((d) => ({ ...d, [current.id]: next }))}
                onSubmit={() => void submit(current)}
                triage={{
                  onSkip: () => settle(current.id, 'skipped'),
                  onForward: () => void forward(current),
                  onWrong: () => setModal({ kind: 'wrong', id: current.id }),
                }} />
            </Card>
          )}

          {done && (
            <Card className="iq-card" data-testid="iq-done">
              <InfoTipHead><h2 className="iq-done__title">{t('inbox.answerPage.done')}</h2><InfoTip text={t('inbox.answerPage.doneHint')} /></InfoTipHead>
              <p className="issue-muted">
                {t('inbox.answerPage.doneCounts', { answered: counts.answered, forwarded: counts.forwarded, wrong: counts.wrong, skipped: counts.skipped })}
              </p>
              <ul className="iq-done__list">
                {issues.map((issue) => {
                  const state = outcomes[issue.id] ?? 'skipped';
                  return (
                    <li key={issue.id}>
                      <StatusBadge tone={BADGE[state]}>{t(`inbox.answerPage.outcome.${state}`)}</StatusBadge>{' '}
                      <a href={`/admin/inbox/${issue.id}`}><span className="issue-no">#{issue.id}</span>{issue.title}</a>
                    </li>
                  );
                })}
              </ul>
              <div className="iq-done__actions">
                {counts.skipped > 0 && <Button variant="secondary" size="sm" onClick={revisit}>{t('inbox.answerPage.revisit')}</Button>}
              </div>
            </Card>
          )}

          <p className="iq-hints">{t('inbox.answerPage.keys')}</p>
        </>
      )}

      {modal?.kind === 'forward' && (
        <ForwardModal id={modal.id} people={modal.people}
          onDone={(settled) => { setModal(null); if (settled) settle(modal.id, 'forwarded'); }} />
      )}
      {modal?.kind === 'wrong' && (
        <WrongModal id={modal.id} onDone={(settled) => { setModal(null); if (settled) settle(modal.id, 'wrong'); }} />
      )}
    </>
  );
}

function CardMeta({ issue }: { issue: Issue }) {
  const when = whenOf(issue.createdAt);
  return (
    <div className="iq-card__meta">
      <a className="issue-no" href={`/admin/inbox/${issue.id}`}>#{issue.id}</a>
      <span className="issue-muted"><OpenerName issue={issue} />{when !== '' && ` · ${when}`}</span>
    </div>
  );
}
