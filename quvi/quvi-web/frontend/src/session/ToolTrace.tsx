import { memo } from 'react';
import { t } from '../i18n';
import { Icon } from '../components/Icon';
import { sameFields, sameList } from './kept';
import type { Row } from './reducer';
import type { ToolCallEntry } from './types';
import { backgroundText } from './ToolCard';
import { clockOf } from './clock';

const HINT_MAX = 80;
const SQL = /^\s*(select|with|insert|update|delete|merge|create|alter|drop)\b/i;

/** 부른 인자에서 꺼낸 짧은 말 한 마디 — 무엇을 했는지 이름만으로는 모르는 호출에 붙는다. 문장(띄어쓰기가 있는 짧은 한 줄)만이고 SQL 은 아니다. */
export function hintOf(tool: ToolCallEntry): string | undefined {
  if (tool.target) return tool.target;
  if (!tool.input) return undefined;
  try {
    const values = Object.values(JSON.parse(tool.input) as Record<string, unknown>);
    return values.find((v): v is string => typeof v === 'string' && v.length <= HINT_MAX && /\S\s+\S/.test(v) && !v.includes('\n') && !SQL.test(v));
  } catch {
    // 서버가 자른 긴 인자는 JSON 이 아니다.
    return undefined;
  }
}

interface Props {
  rows: Row[];
  /** 이 턴이 도는 중인가. */
  live: boolean;
  now: number;
  /** 오른쪽 판의 작업 기록이 지금 이 턴의 것이다. */
  open: boolean;
  onOpen: (workflowId: string) => void;
}

/** 잇달아 부른 도구들의 흔적 — 옅은 말풍선 한 줄. 무엇을 어떤 인자로 불렀고 어떻게 됐는지는 작업 기록이 보인다. */
export const ToolTrace = memo(function ToolTrace({ rows, live, now, open, onOpen }: Props) {
  const calls = rows.map((r) => r.entry as ToolCallEntry);
  const running = live ? calls.find((c) => c.state === 'run') : undefined;
  const failed = calls.filter((c) => c.state === 'fail' && c.stopReason !== 'person').length;
  const names = [...new Set(calls.map((c) => c.name))];
  // 하나도 되지 않았으면 「사용했어요」가 아니다. 끝을 알리지 않고 턴이 끝난 호출은 결과를 모른다.
  const none = failed === calls.length;
  const lost = !live && calls.some((c) => c.state === 'run');
  const left = running === undefined && calls.some((c) => c.background === 'run');
  const many = names.length > 1;
  const text = running ? t('trace.using', { tool: running.name })
    : t(none ? (many ? 'trace.notUsedMany' : 'trace.notUsed') : many ? 'trace.usedMany' : 'trace.used', { tool: names[0], n: names.length - 1 });
  const hint = running ? hintOf(running) : calls.length === 1 ? hintOf(calls[0]) : undefined;
  return (
    <div className="tool-trace" data-testid="progress" data-running={running !== undefined}>
      {running && <span className="spinner tool-trace__spinner" aria-hidden />}
      <span className="tool-trace__text" role={running ? 'status' : undefined}>
        {text}
        {hint && <span className="tool-trace__hint">{` ${hint}`}</span>}
        {running?.startedAt !== undefined && <span className="tool-trace__time">{` · ${clockOf(now - running.startedAt)}`}</span>}
        {failed > 0 && !none && <span className="tool-trace__failed">{` · ${t('trace.failed', { n: failed })}`}</span>}
        {left && <span className="tool-trace__time">{` · ${t(backgroundText(live))}`}</span>}
        {lost && <span className="tool-trace__failed">{` · ${t('tool.lost')}`}</span>}
      </span>
      <button type="button" className="tool-trace__open" aria-pressed={open} data-testid="open-work-log" onClick={() => onOpen(rows[0].workflowId)}>
        {t('trace.open')}<Icon name="chevronRight" />
      </button>
    </div>
  );
}, (a, b) => sameFields(a, b, (x, y) => Object.is(x, y) || (Array.isArray(x) && Array.isArray(y) && sameList(x, y))));
