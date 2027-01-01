import { useMemo, useRef, useState, type KeyboardEvent } from 'react';
import { t, type StringKey } from '../i18n';
import { Button } from '../components/Button';
import { cx } from '../components/cx';
import { Icon } from '../components/Icon';
import { formatDuration, formatStepDuration } from './format';
import { toolElapsedMs, type ToolSignal } from './reducer';
import type { ToolCallEntry, ToolStep } from './types';
import { ToolFrame } from '../host/ToolFrameView';
import { useResultPage } from '../screen/results';
import { ChatState } from './workspace/state';
import { screenToolCaller } from './workspace/tool-screen';

const STOP_TEXT: Record<NonNullable<ToolCallEntry['stopReason']>, StringKey> = {
  person: 'tool.stop.person',
  timeout: 'tool.stop.timeout',
};

interface Props {
  tool: ToolCallEntry;
  /** 이 호출이 지금 도는 중인가 — 턴이 끝났으면 state 가 run 으로 남아 있어도 아니다. */
  live: boolean;
  signal: ToolSignal | undefined;
  /** 맡긴 질문(`AskData`)의 데이터 에이전트가 그새 지난 단계 — 호출 줄 아래에 선다. */
  steps?: ToolStep[];
  now: number;
  stopping: boolean;
  /** 이 호출만 끊는다. 없으면 버튼이 서지 않는다 — 도구 하나를 끊지 못하는 오케스트레이터의 대화다. */
  onStop?: () => void;
}

export type CallStatus = 'running' | 'ended' | 'fail' | 'ok';

const MARK_TEXT: Record<CallStatus, StringKey> = {
  running: 'tool.mark.running', ended: 'tool.mark.ended', fail: 'tool.failed', ok: 'tool.done',
};

/** 호출이 백그라운드에 남긴 일의 지금 — 턴이 끝났으면 끝날 때의 것이다. */
export function backgroundText(live: boolean): StringKey {
  return live ? 'tool.background.run' : 'tool.background.left';
}

/** 호출 하나의 판정. `live` 는 그 턴이 도는 중인가. */
export function callStatus(tool: ToolCallEntry, live: boolean): CallStatus {
  // 호출은 돌아왔고 그 일은 백그라운드에서 돈다 — 턴이 끝난 뒤의 소식은 오지 않아 그때의 상태만 안다.
  if (tool.state === 'run' || tool.background === 'run') return live ? 'running' : 'ended';
  // 사람이 멈춘 호출은 잘못된 것이 아니라 고른 것이다 — 빨간 점이 아니라 끝난 회색 점. 끝을 알리지 않고 끝난 호출도 판정이 없다.
  if (tool.state === 'fail') return tool.stopReason === 'person' ? 'ended' : 'fail';
  return tool.background === 'stopped' ? 'ended' : 'ok';
}

export function CallMark({ status, label = t(MARK_TEXT[status]) }: { status: CallStatus; label?: string }) {
  return (
    <span className="tool-call-mark" role="img" aria-label={label}>
      {status === 'ok' ? <Icon name="check" /> : status === 'fail' ? <Icon name="close" /> : <span className="tool-call-dot" />}
    </span>
  );
}

/** 부른 인자 한 줄 — `이름=값` 을 잇는다. 서버가 자른 긴 인자는 JSON 이 아니라 받은 글 그대로다. */
export function argsText(tool: ToolCallEntry): string {
  if (!tool.input) return tool.target ?? '';
  try {
    const args = JSON.parse(tool.input) as Record<string, unknown>;
    return Object.entries(args).map(([name, value]) => `${name}=${typeof value === 'string' && !/\s/.test(value) ? value : JSON.stringify(value)}`).join(' ');
  } catch {
    return tool.input;
  }
}

/**
 * 작업 기록의 도구 호출 한 줄 — 성공·실패 표시, 이름, 부른 인자, 도는 동안 걸린 시간. 도는 동안의 마지막 신호와 [이 도구만 중지]는 그
 * 줄 아래에 붙는다. 맡긴 질문의 하위 단계(`.tool-call-steps`)는 도는 동안 펼쳐지고 끝나면 접히며, 사람이 줄을 눌러 접고 편 것은 그대로
 * 둔다(web_quvi progress-handler.js). 호출이 낸 데이터 표는 여기 서지 않는다 — 결과 패널의 탭에 선다.
 */
export function ToolCard({ tool, live, signal, steps, now, stopping, onStop }: Props) {
  const running = tool.state === 'run';
  const left = tool.background === 'run';
  const status = callStatus(tool, live);
  const [toggled, setToggled] = useState<boolean | null>(null);
  const expandable = steps !== undefined && steps.length > 0;
  const open = expandable && (toggled ?? status === 'running');
  return (
    <div className={cx('tool-call', `tool-call--${status}`)} data-state={running && !live ? 'lost' : left ? 'background' : tool.state}
      data-testid={`tool-${tool.id}`}>
      <div className={cx('tool-call-row', expandable && 'tool-call-row--toggle')}
        {...(expandable ? {
          role: 'button', tabIndex: 0, 'data-looks': 'keeps', 'aria-expanded': open, 'data-testid': 'tool-toggle',
          onClick: () => setToggled(!open),
          onKeyDown: (e: KeyboardEvent<HTMLDivElement>) => {
            if (e.key !== 'Enter' && e.key !== ' ') return;
            e.preventDefault();
            setToggled(!open);
          },
        } : {})}>
        <CallMark status={status} label={left ? t(backgroundText(live)) : undefined} />
        <span className="tool-call-name">{tool.name}</span>
        <span className="tool-call-arg">{argsText(tool)}</span>
        <span className="tool-call-dur" data-testid="tool-elapsed">
          {(running || left) && live ? formatDuration(toolElapsedMs(tool, signal, now)) : ''}
        </span>
      </div>
      {open && steps && <ToolSteps steps={steps} callStatus={status} />}
      {running && live && (
        <div className="cv-tool-live">
          <span data-testid="last-signal">
            {signal ? t('tool.lastSignal', { elapsed: formatDuration(now - signal.receivedAt) }) : t('tool.noSignal')}
          </span>
          {onStop && <Button variant="danger" size="xs" busy={stopping} onClick={onStop}>{t('tool.stopOne')}</Button>}
        </div>
      )}
      {tool.state === 'fail' && (
        <div className={tool.stopReason === 'person' ? 'cv-tool-note' : 'tool-call-error'} data-testid="tool-fail">
          {tool.stopReason ? t(STOP_TEXT[tool.stopReason]) : t('tool.failed')}
        </div>
      )}
      {running && !live && <div className="cv-tool-note">{t('tool.lost')}</div>}
      {left && <div className="cv-tool-note" data-testid="tool-background">{t(backgroundText(live))}</div>}
      {tool.background === 'stopped' && <div className="cv-tool-note" data-testid="tool-background">{t('tool.background.stopped')}</div>}
    </div>
  );
}

// 맡긴 질문(AskData)의 하위 단계 — 서버가 그새 지난 단계를 통째로 보낸다(GetAnswer 를 받을 때마다). 끝난 호출의 단계는 도는 채로
// 남은 것이 없다: 끝을 못 본 단계도 끝난 것으로 그린다.
function ToolSteps({ steps, callStatus }: { steps: ToolStep[]; callStatus: string }) {
  return (
    <div className="tool-call-steps" data-testid="tool-steps">
      {steps.map((step, i) => {
        const status = step.status === 'completed' ? 'ok' : step.status === 'error' ? 'fail' : 'running';
        const shown = callStatus === 'running' ? status : (status === 'running' ? 'ok' : status);
        return (
          <div key={i} className={`tool-step tool-step--${shown}`} data-testid="tool-step">
            <span className="tool-call-dot" />
            <span className="tool-step-name">{step.tool ? `${step.step} › ${step.tool}` : step.step}</span>
            <span className="tool-call-dur">{step.durationMs != null ? formatStepDuration(step.durationMs) : ''}</span>
          </div>
        );
      })}
    </div>
  );
}

/**
 * 도구가 결과를 그리는 화면(`ui://`)을 밝힌 호출 — 대화 안에 그 화면이 선다. 이 면은 도구 이름을 모른다: 화면은 보는 사람으로 같은
 * 인자로 도구를 다시 부른다.
 */
export function ToolScreen({ tool }: { tool: ToolCallEntry }) {
  const sessionId = ChatState.currentSessionId;
  const callTool = useMemo(() => (sessionId ? screenToolCaller(sessionId) : null), [sessionId]);
  const drawn = useRef<HTMLDivElement>(null);
  useResultPage(tool.name, drawn);
  if (tool.state !== 'ok' || !tool.screen || !sessionId || !callTool) return null;
  return (
    <div ref={drawn} className="tool-call-screen" data-testid="tool-screen">
      <ToolFrame sessionId={sessionId} uri={tool.screen.uri} title={tool.name} toolInput={tool.screen.input}
        callTool={callTool} className="tool-call-frame" />
    </div>
  );
}
