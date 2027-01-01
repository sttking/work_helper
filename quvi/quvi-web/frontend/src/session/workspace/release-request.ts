// web_quvi chat-js/chat/result-release.js 와 chat-js/chat/my-release-request.js 의 요청 창을 옮긴 것.
//
// 해제 요청 — Masking 으로 가려진 자기 결과의 행을 승인받은 기간 동안 보게 해 달라고 요청한다. 누가 요청할 수 있는지는 quvi 가 호출마다
// 가린다 — 이 화면은 받은 상태를 되비칠 뿐이다. 낸 요청을 보고 거두는 것과 승인할 사람의 결정은 설정 ▸ 내 것의 창이다
// (settings/MineRelease.tsx, 앱 도구 문).
//
// 문은 quvi 의 화면 도구다. 요청은 쓰기라 quvi 가 쓰기 전에 묻고(screen-ask) 사람이 승인했을 때만 쓰인다. 승인하지 않았으면 아무것도
// 쓰이지 않아 창은 친 값을 든다.
//
// 결과 옆 줄의 좌표는 agent 의 것이다 — 답의 Workflow(turn)와 그 안의 도구 호출(node)·표 자리(table). 화면은 quvi 의 Workflow 를
// 모르고 보내지도 않는다: agent 가 그 좌표를 저장된 결과로 옮긴다(표를 다시 읽는 `readTable` 과 같은 보이기 규칙).
import { t } from '../../i18n';
import { confirmDialog } from '../../components/ConfirmDialog';
import { showAlert } from '../../components/Toast';
import { formatDateTime } from '../../time';
import { stampMs } from '../../settings/mineApi';
import { tn } from '../data/breakdown';
import { DataError, screenCall } from './data-api';
import { screenWrite } from './screen-ask';
import { ChatState } from './state';
import { notify } from './store';
import { ROLE } from './tool-roles';

export const DEFAULT_DAYS = 7;
/** quvi 가 받는 일수의 위쪽 끝 — 넘기면 quvi 가 거절한다. 입력 칸이 미리 막아 둘 뿐이다. */
export const MAX_DAYS = 90;

/** 결과 하나의 좌표 — agent 의 Workflow(turn), 그 안의 도구 호출 id, 그 호출 안의 표 자리. */
export interface ReleaseRef {
  workflowId: string;
  node: string;
  table: number;
}

export interface ReleaseView {
  id: number;
  action?: string;
  state: string;
  displayState?: string | null;
  source?: string | null;
  workflowId?: string | null;
  itemIndex?: number | null;
  requestedDays?: number | null;
  reason?: string | null;
  decisionNote?: string | null;
  /** 요청한 사람의 보일 이름 — 이름을 모르면 그 사람의 id. */
  requestedBy?: string | null;
  createdAt?: string | null;
  decidedAt?: string | null;
  decidedBy?: string | null;
  permitUntil?: string | null;
  externalRef?: string | null;
}

export interface ReleaseForResult {
  releasable: boolean;
  refusal?: string | null;
  request?: ReleaseView | null;
}

export interface LineModel {
  text: string;
  action: 'request' | 'again' | null;
  requestId: number | null;
}

/** quvi 의 시각(영역 없는 벽시계는 서버의 것 — 설정 ▸ 내 것과 같이 읽는다)을 문장 안의 시각으로. 읽지 못하면 빈 글. */
export function timeOf(stamp: string | null | undefined): string {
  const ms = stampMs(stamp);
  return ms === undefined ? '' : formatDateTime(ms);
}

/** 화면이 그리는 상태 — 저장된 상태에 만료가 더해진 것이다(quvi 가 가린다). */
export function stateOf(view: ReleaseView | null | undefined): string {
  return (view && (view.displayState || view.state)) || 'PENDING';
}

/** quvi 가 준 for-result 를 줄의 모양으로 접는다. 줄이 설 것이 없으면 null. */
export function lineModel(data: ReleaseForResult | null | undefined): LineModel | null {
  if (!data) return null;
  const request = data.request || null;
  const state = request ? stateOf(request) : null;
  const text = state ? textOf(request!, state) : '';
  // 거둔 요청은 말할 것이 없다 — 처음과 같이 요청하는 단추만 선다.
  const action = data.releasable ? (text ? 'again' : 'request') : null;
  if (!text && !action) return null;
  return { text, action, requestId: request && text ? request.id : null };
}

function textOf(request: ReleaseView, state: string): string {
  const until = timeOf(request.permitUntil);
  switch (state) {
    case 'PENDING':
      return tn('chat_my.releaseRequest.line.pending', timeOf(request.createdAt));
    case 'APPROVED':
      return tn('chat_my.releaseRequest.line.approved', until);
    case 'REJECTED':
      return request.decisionNote
        ? tn('chat_my.releaseRequest.line.rejectedNote', request.decisionNote)
        : t('chat_my.releaseRequest.line.rejected');
    case 'REVOKED':
      return t('chat_my.releaseRequest.line.revoked');
    case 'EXPIRED':
      // 결정을 못 받고 만료된 요청과 받은 허가가 끝난 것은 다른 사실이다.
      return request.state === 'APPROVED'
        ? tn('chat_my.releaseRequest.line.ended', until)
        : t('chat_my.releaseRequest.line.expiredPending');
    default:
      return '';
  }
}

/** @returns 일수. 비었고 optional 이면 undefined, 1..MAX_DAYS 의 정수가 아니면 null. */
export function readDays(raw: string, { optional }: { optional: boolean }): number | undefined | null {
  const text = raw.trim();
  if (text === '' && optional) return undefined;
  if (!/^\d+$/.test(text)) return null;
  const days = Number(text);
  return days >= 1 && days <= MAX_DAYS ? days : null;
}

function messageOf(error: unknown): string {
  return error instanceof Error ? error.message : '';
}

function discard(): Promise<boolean> {
  return confirmDialog(t('common.discard.message'),
    { danger: true, confirmLabel: t('common.discard.confirm'), cancelLabel: t('common.discard.keep') });
}

/** 이 배포의 quvi 에 해제 요청 도구가 없다 — 그러면 줄도 문도 서지 않는다. */
function absent(error: unknown): boolean {
  return error instanceof DataError && error.code === 'data.notFound';
}

// ─────────────────────────── 결과 옆 줄 ───────────────────────────

/**
 * 결과 표 옆의 해제 요청 줄. 요청할 수 있는지(releasable)와 낸 요청의 상태는 quvi 가 이 사람 몫으로 가려 준다 — 요청할 수 없는
 * 결과(Approval Rule 이 없거나 가려진 것이 없는 결과)에는 줄이 서지 않는다. 권한 고지 줄(dbViewNote)과 따로 서는 것은 이쪽에는 단추가
 * 있어서다.
 */
export const ResultRelease = {
  /** 지금 줄이 가리키는 결과. 줄이 없으면 null. */
  current: null as ReleaseRef | null,
  line: null as LineModel | null,
  /** 늦게 온 응답이 다른 결과 위에 서지 않게 한다. */
  token: 0,
  available: true,

  hide(): void {
    this.token++;
    if (this.current === null && this.line === null) return;
    this.current = null;
    this.line = null;
    notify();
  },

  /** 답의 결과가 본문에 떴다 — 그 결과의 해제 상태를 읽어 줄을 세운다. 못 읽었으면 요청 단추도 세우지 않는다. */
  async show(ref: ReleaseRef | null | undefined): Promise<void> {
    const sessionId = ChatState.currentSessionId;
    if (!ref || !ref.workflowId || !ref.node || ref.table == null || !sessionId || !this.available) {
      this.hide();
      return;
    }
    const token = ++this.token;
    this.current = ref;
    let data: ReleaseForResult | null = null;
    try {
      data = (await screenCall<ReleaseForResult>(sessionId, ROLE.releaseForResult, { node: ref.node, table: ref.table },
        ref.workflowId)).result ?? null;
    } catch (error) {
      // 줄이 못 서는 것이 표를 읽는 일을 막지 않는다.
      if (absent(error)) this.available = false;
      else console.warn('Failed to read the release state of a result:', error);
    }
    if (token !== this.token) return;
    this.line = lineModel(data);
    notify();
  },

  /** 요청을 내거나 거둔 뒤 — 지금 보는 결과의 줄이 새 상태를 읽는다. */
  changed(): void {
    if (this.current) void this.show(this.current);
  },

  reset(): void {
    this.token++;
    this.current = null;
    this.line = null;
    this.available = true;
  },
};

// ─────────────────────────── 요청 창 · 내 요청 상세 ───────────────────────────

export interface RequestFlow {
  ref: ReleaseRef;
  reason: string;
  days: string;
  error: string | null;
  sending: boolean;
}

/**
 * 요청 창과, 줄의 [상세] 가 여는 내 해제 요청 하나. 내 요청·결정할 요청의 목록·상세와 거두기·승인·거절·Permit 거두기는 설정 ▸ 내 것의
 * 창이다(settings/MineRelease.tsx) — [상세] 도 그 창을 그 요청의 상세로 연다.
 */
export const ReleaseRequests = {
  flow: null as RequestFlow | null,
  /** [상세] 로 연 내 해제 요청 — 설정 ▸ 내 것의 창이 그 상세로 선다. */
  detailId: null as number | null,

  openMine(id: number): void {
    this.detailId = id;
    notify();
  },

  closeMine(): void {
    this.detailId = null;
    notify();
  },

  // ─────────────────────────── 요청 창 ───────────────────────────

  /** @param ref 가려진 행을 보려는 결과. 요청이 들어가면 결과 옆 줄이 새 상태를 읽는다. */
  openRequestFlow(ref: ReleaseRef): void {
    this.flow = { ref, reason: '', days: String(DEFAULT_DAYS), error: null, sending: false };
    notify();
  },

  setFlow(patch: Partial<Pick<RequestFlow, 'reason' | 'days'>>): void {
    if (!this.flow) return;
    Object.assign(this.flow, patch);
    notify();
  },

  async closeFlow(): Promise<void> {
    if (this.flow && this.flow.reason !== '' && !await discard()) return;
    this.flow = null;
    notify();
  },

  async submitFlow(): Promise<void> {
    const flow = this.flow;
    const sessionId = ChatState.currentSessionId;
    if (!flow || !sessionId || flow.sending) return;
    const reason = flow.reason.trim();
    if (!reason) return this.flowError(t('chat_my.releaseRequest.reasonRequired'));
    const days = readDays(flow.days, { optional: false });
    if (days == null) return this.flowError(tn('chat_my.releaseRequest.daysInvalid', MAX_DAYS));
    Object.assign(flow, { sending: true, error: null });
    notify();
    let sent: ReleaseView | null;
    try {
      sent = await screenWrite<ReleaseView>(sessionId, ROLE.releaseRequest,
        { node: flow.ref.node, table: flow.ref.table, reason, days }, flow.ref.workflowId);
    } catch (error) {
      // 거절 사유는 친 값을 든 채 창 안에 남긴다 — 저절로 사라지는 toast 로는 다시 볼 수 없다.
      flow.error = tn('chat_my.releaseRequest.sendFailed', messageOf(error));
      return;
    } finally {
      flow.sending = false;
      notify();
    }
    if (!sent) return;
    showAlert(t('chat_my.releaseRequest.sent'), 'success');
    if (this.flow === flow) this.flow = null;
    notify();
    ResultRelease.changed();
  },

  flowError(text: string | null): void {
    if (!this.flow) return;
    this.flow.error = text;
    notify();
  },

  reset(): void {
    this.flow = null;
    this.detailId = null;
  },
};
