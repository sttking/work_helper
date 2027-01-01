import { t, type StringKey } from '../i18n';
import { orchestratorName } from './chat/OrchestratorPicker';
import { isOrchestrator } from './api';
import type { NoticeEntry } from './types';

/** 1분 안은 초, 그 위는 분·초. */
export function formatDuration(ms: number): string {
  const total = Math.max(0, Math.floor(ms / 1000));
  if (total < 60) return t('duration.seconds', { n: total });
  const m = Math.floor(total / 60);
  const s = total % 60;
  return s === 0 ? t('duration.minutes', { m }) : t('duration.minutesSeconds', { m, s });
}

/** 데이터 에이전트의 단계 하나가 걸린 시간 — web_quvi progress-handler.js 의 `formatDuration` 그대로(1분 안은 소수 한 자리 초). */
export function formatStepDuration(ms: number): string {
  if (ms < 0) return '';
  const sec = ms / 1000;
  if (sec < 60) return `${sec.toFixed(1)}s`;
  return `${Math.floor(sec / 60)}m ${String(Math.floor(sec % 60)).padStart(2, '0')}s`;
}

const FAILURE_REASONS: Record<string, StringKey> = {
  auth: 'session.failure.auth',
  rate_limit: 'session.failure.rateLimit',
  timeout: 'session.failure.timeout',
  context_overflow: 'session.failure.contextOverflow',
  connection: 'session.failure.connection',
  provider: 'session.failure.provider',
};

/** A `failure.<llm|mcp|turn|orchestrator>.<reason>` or `trigger.<failed|off>` line is said in the page's language from its code; any other notice is its text. */
export function noticeText(n: NoticeEntry): string {
  if (n.code === 'workflow.owner_lost' || n.code === 'workflow.restarted') return t('session.cutOff');
  if (n.code === 'workflow.stopped') return t('session.stopped');
  if (n.code === 'failure.turn.other' && n.source) return t('session.failure.turn', { source: n.source });
  if (n.source && (n.code === 'trigger.failed' || n.code === 'trigger.off')) {
    return t(n.code === 'trigger.off' ? 'session.trigger.off' : 'session.trigger.failed', { name: n.source, reason: n.detail ?? '' });
  }
  if (n.code === 'ask.asked' && n.source) return `${t('ask.asked', { name: n.source })}\n${n.detail ?? ''}`;
  if (n.code === 'failure.orchestrator.moved' && isOrchestrator(n.source) && isOrchestrator(n.detail)) {
    return t('session.failure.moved', { from: orchestratorName(n.source), to: orchestratorName(n.detail) });
  }
  if (n.code === 'failure.sandbox.background_ended') return t('session.failure.backgroundEnded');
  if (n.code === 'failure.sandbox.background_ended_by_reopening') return t('session.failure.backgroundEndedByReopening');
  if (n.code === 'failure.sandbox.started_over') return t('session.failure.startedOver');
  if (n.code === 'failure.sandbox.file_too_large' && n.detail) return t('session.failure.fileTooLarge', { files: n.detail });
  if (n.code === 'failure.sandbox.file_no_room' && n.detail) return t('session.failure.fileNoRoom', { files: n.detail });
  if (n.code === 'failure.sandbox.file_not_kept' && n.detail) return t('session.failure.fileNotKept', { files: n.detail });
  if (n.code === 'failure.sandbox.file_unreadable' && n.detail) return t('session.failure.fileUnreadable', { files: n.detail });
  if (n.code === 'failure.sandbox.file_changed_by_person' && n.detail) return t('session.failure.fileChangedByPerson', { files: n.detail });
  if (n.code === 'failure.sandbox.files_unavailable') return n.detail ? `${t('session.failure.filesUnavailable')} — ${n.detail}` : t('session.failure.filesUnavailable');
  const stopped = /^failure\.orchestrator\.([a-z_]+)$/.exec(n.code ?? '');
  if (stopped && isOrchestrator(n.source)) {
    if (stopped[1] === 'silence') return t('session.failure.silence', { name: orchestratorName(n.source) });
    const why = t(stopped[1] === 'out_of_memory' ? 'session.failure.outOfMemory' : 'session.failure.stopped', { name: orchestratorName(n.source) });
    return n.detail ? `${why} — ${n.detail}` : why;
  }
  const m = /^failure\.(llm|mcp)\.([a-z_]+)$/.exec(n.code ?? '');
  if (!m || !n.source) return n.text;
  const reason = t(FAILURE_REASONS[m[2]] ?? 'session.failure.other');
  const sentence = t(m[1] === 'llm' ? 'session.failure.llm' : 'session.failure.mcp', { reason, source: n.source });
  // The provider's own words are shown as it wrote them — it names what to fix (an output limit past the model's maximum).
  return n.detail ? `${sentence} — ${n.detail}` : sentence;
}
