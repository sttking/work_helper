import { useCallback, useEffect, useRef, useState } from 'react';
import { t, type StringKey } from '../i18n';
import { Button } from '../components/Button';
import { Card } from '../components/Card';
import { confirmDialog } from '../components/ConfirmDialog';
import { EmptyState } from '../components/EmptyState';
import { Folded } from '../components/Folded';
import { Icon } from '../components/Icon';
import { Loading, LoadFailed } from '../components/Loading';
import { showAlert } from '../components/Toast';
import { getBackgroundWork, stopBackgroundWork, type BackgroundTask, type BackgroundWork } from './api';
import { describeFailure } from './failure';
import { formatDuration } from './format';
import { useNow } from './useSession';
import { useEscToClose } from './WorkLog';

const KINDS: Readonly<Record<string, { name: StringKey; lost: StringKey }>> = {
  command: { name: 'background.kind.command', lost: 'background.lost.command' },
  local_bash: { name: 'background.kind.shell', lost: 'background.lost.shell' },
  local_agent: { name: 'background.kind.agent', lost: 'background.lost.agent' },
  remote_agent: { name: 'background.kind.agent', lost: 'background.lost.agent' },
};
const OTHER = { name: 'background.kind.other', lost: 'background.lost.other' } as const;
const kindOf = (task: BackgroundTask) => KINDS[task.kind] ?? OTHER;
const titleOf = (task: BackgroundTask) => task.title ?? t(kindOf(task).name);

const DETAIL_CHARS = 200;
const DETAIL_ROWS = 4;

interface Props {
  sessionId: string;
  /** 바뀌면 다시 읽는다 — 대화의 상태가 바뀔 때마다 오르는 수. */
  revision: number;
  /** 읽은 때 아무것도 돌지 않았으면 false. 읽지 못하면 부르지 않는다. */
  onRead: (running: boolean) => void;
  onClose: () => void;
}

/** 오른쪽 판의 「백그라운드 작업」 — 턴이 끝난 뒤에도 도는 작업마다 카드 하나와 그 하나를 멈추는 단추. */
export function BackgroundPanel({ sessionId, revision, onRead, onClose }: Props) {
  const [work, setWork] = useState<BackgroundWork | null>(null);
  const [failed, setFailed] = useState('');
  const [reading, setReading] = useState(false);
  const [stopping, setStopping] = useState<ReadonlySet<string>>(new Set());
  const now = useNow(work !== null && work.tasks.some((task) => task.startedAt !== undefined));
  const told = useRef(onRead);
  told.current = onRead;
  // 늦게 온 앞선 답이 뒤의 답을 덮지 않는다.
  const asked = useRef(0);
  useEscToClose(onClose);

  const read = useCallback(async () => {
    const mine = ++asked.current;
    setReading(true);
    try {
      const next = await getBackgroundWork(sessionId);
      if (mine !== asked.current) return;
      setWork(next);
      setFailed('');
      told.current(next.tasks.length > 0 || (next.unlisted ?? 0) > 0);
    } catch (e) {
      if (mine === asked.current) setFailed(describeFailure(e));
    } finally {
      if (mine === asked.current) setReading(false);
    }
  }, [sessionId]);
  useEffect(() => {
    void read();
    return () => { asked.current += 1; };
  }, [read, revision]);

  async function stop(tasks: BackgroundTask[], message: string, title: string, confirmLabel: string) {
    if (!await confirmDialog(message, { title, confirmLabel, danger: true })) return;
    const ids = tasks.map((task) => task.id);
    setStopping((was) => new Set([...was, ...ids]));
    try {
      const done = await stopBackgroundWork(sessionId, ids);
      if (done.failed.length > 0) showAlert(t('background.stop.failed', { count: done.failed.length }), 'error');
      else if (done.stopped.length === 0) showAlert(t('background.stop.ended'), 'info');
    } catch (e) {
      showAlert(describeFailure(e), 'error');
    }
    await read();
    setStopping((was) => new Set([...was].filter((one) => !ids.includes(one))));
  }

  const tasks = work?.tasks ?? [];
  const unlisted = work?.unlisted ?? 0;
  const lostByAll = [...new Set(tasks.map((task) => t(kindOf(task).lost)))].join('\n');
  return (
    <aside className="cv-turn cv-background" aria-label={t('background.title')} data-testid="background-panel">
      <header className="cv-turn-head">
        <b className="cv-turn-title">{t('background.title')}</b>
        {tasks.length > 1 && (
          <Button variant="secondary" size="sm" disabled={stopping.size > 0} data-testid="stop-all-background"
            onClick={() => stop(tasks, `${t('background.stopAll.ask', { count: tasks.length })}\n${lostByAll}`, t('background.stopAll'), t('background.stopAll'))}>
            {t('background.stopAll')}
          </Button>
        )}
        <Button variant="ghost" size="sm" square busy={reading} onClick={() => read()} aria-label={t('background.refresh')}
          data-tooltip={t('background.refresh')} data-tooltip-pos="left"><Icon name="refresh" /></Button>
        <Button variant="ghost" size="sm" square data-looks="keeps" onClick={onClose} aria-label={t('background.close')}
          data-tooltip={t('background.close')} data-tooltip-pos="left"><Icon name="close" /></Button>
      </header>
      <div className="cv-turn-items cv-background__items">
        {failed !== '' && <LoadFailed detail={failed} />}
        {work === null && failed === '' && <Loading />}
        {tasks.map((task) => (
          <Card key={task.id} title={t(kindOf(task).name)} subtitle={task.workflow ?? task.agent} data-testid={`background-${task.id}`}
            actions={(
              <Button variant="secondary" size="sm" busy={stopping.has(task.id)} aria-label={t('background.stop.label', { title: titleOf(task) })}
                onClick={() => stop([task], `${titleOf(task)}\n${t(kindOf(task).lost)}`, t('background.stop.title'), t('background.stop'))}>
                {t('background.stop')}
              </Button>
            )}>
            {task.title !== undefined && <p className="cv-background__title">{task.title}</p>}
            <p className="cv-background__facts">{factsOf(task, now).join(' · ')}</p>
            {task.summary !== undefined && <p className="cv-background__said">{task.summary}</p>}
            {task.detail !== undefined && (
              <p className="cv-background__detail"><Folded text={task.detail} chars={DETAIL_CHARS} rows={DETAIL_ROWS} /></p>
            )}
          </Card>
        ))}
        {unlisted > 0 && <p className="cv-background__facts" data-testid="background-unlisted">{t('background.unlisted', { count: unlisted })}</p>}
        {work !== null && failed === '' && tasks.length === 0 && unlisted === 0 && <EmptyState>{t('background.none')}</EmptyState>}
      </div>
    </aside>
  );
}

function factsOf(task: BackgroundTask, now: number): string[] {
  return [
    ...(task.startedAt === undefined ? [] : [t('background.elapsed', { time: formatDuration(now - task.startedAt) })]),
    ...(task.tokens === undefined ? [] : [t('background.tokens', { count: task.tokens.toLocaleString() })]),
    ...(task.toolCalls === undefined ? [] : [t('task.calls', { count: task.toolCalls })]),
    ...(task.lastTool === undefined ? [] : [t('task.lastTool', { tool: task.lastTool })]),
  ];
}
