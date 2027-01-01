// web_quvi chat-js/chat/undeclared-inquiries.js 를 옮긴 것.
//
// 선언 안 된 조회 — 조회한 뒤에 목적을 선언하는 Universe 에서, 아직 목적을 말하지 않은 내 조회를 고르고 목적(과 이용 사유) 하나를
// 한 번에 선언한다. 머리 줄의 단추는 그 Universe 에서만 서고 막지 않는다 — 질문·내려받기는 목적 없이 그대로 간다.
//
// 누구의 조회를 읽고 무엇을 받는지는 quvi 가 정한다 — 이 화면은 받은 키를 그대로 돌려줄 뿐이고, 목록·사유 요구는 quvi 가 본다.
//
// 정책을 읽는 것과 로그인 때·조회마다 고르는 창은 inquiry-purpose.ts 다 — 그쪽이 읽은 정책을 sync 로 넘긴다.
import { t } from '../../i18n';
import { showAlert } from '../../components/Toast';
import { tn } from '../data/breakdown';
import { DataError, screenCall } from './data-api';
import { screenWrite } from './screen-ask';
import { ChatState } from './state';
import { notify } from './store';
import { ROLE } from './tool-roles';

export const PAGE_SIZE = 50;
// quvi 가 한 번의 선언에 받는 키의 상한 — 넘기면 통째로 거절하므로 여기서 먼저 알린다.
export const MAX_KEYS = 500;
const REASON_REQUIRED = 'REQUIRED';
const REASON_NONE = 'NONE';
const AFTER_THE_FACT = 'AFTER_THE_FACT';

export type ReasonNeed = 'REQUIRED' | 'OPTIONAL' | 'NONE';

export interface PurposeOption {
  code: string;
  name: string;
  reason: ReasonNeed;
}

export interface PurposePolicy {
  enabled: boolean;
  allowChange?: boolean;
  attributeName?: string | null;
  options?: PurposeOption[];
  timing?: 'AT_LOGIN' | 'AT_EACH_INQUIRY' | 'AFTER_THE_FACT';
  countOutputs?: boolean;
}

export interface UndeclaredItem {
  key: string;
  kind: 'QUESTION' | 'EXECUTE_SQL' | 'DOWNLOAD' | string;
  workflowId?: string | null;
  /** quvi 의 지역 시각(ISO, 영역 없음). */
  occurredAt?: string | null;
  preview?: string | null;
  fileFormat?: string | null;
}

interface UndeclaredPage {
  content?: UndeclaredItem[];
  totalElements?: number;
}

/** 선언 단추에 달 건수 — 0 이하이면 칸을 감춘다. 넘치게 큰 수는 줄여 적는다. */
export function badgeText(count: number): string {
  if (!(count > 0)) return '';
  return count > 99 ? '99+' : String(count);
}

/** 이 정책이 사후 선언 Universe 의 것인가 — 켜져 있고 시점이 조회한 뒤여야 한다. */
export function isAfterTheFact(policy: PurposePolicy | null | undefined): boolean {
  return !!policy && policy.enabled === true && policy.timing === AFTER_THE_FACT;
}

/** 고를 수 있는 키가 상한을 넘는지 — 넘으면 고른 수만 알려 주고 선언하지 않는다. */
export function overLimit(count: number): boolean {
  return count > MAX_KEYS;
}

function countOf(page: UndeclaredPage | undefined): number {
  if (page && Number.isFinite(page.totalElements)) return page.totalElements!;
  return (page?.content ?? []).length;
}

export const UndeclaredInquiries = {
  /** 이 Universe 가 사후 선언이다 — 머리 줄의 단추가 선다. */
  active: false,
  options: [] as PurposeOption[],
  items: [] as UndeclaredItem[],
  total: 0,
  nextPage: 0,
  selected: new Set<string>(),
  loading: false,
  /** 목록 읽기가 겹쳐 시작한다 — 늦게 온 앞 읽기가 지금 목록을 덮지 않게 버린다. */
  readToken: 0,
  open: false,
  listFailed: false,
  picked: null as string | null,
  reason: '',
  error: null as string | null,
  declaring: false,

  /** 정책을 새로 읽었다(inquiry-purpose.ts) — 이 Universe 가 사후 선언이면 단추를 세우고 건수를 읽고, 아니면 거둔다. */
  sync(policy: PurposePolicy | null): void {
    this.active = isAfterTheFact(policy);
    this.options = policy?.options ?? [];
    if (this.active) void this.refreshCount();
    else this.total = 0;
    notify();
  },

  /** 건수만 다시 읽는다 — 한 줄만 달라 해서 totalElements 를 쓴다. 못 읽으면 전의 건수를 둔다. */
  async refreshCount(): Promise<void> {
    const sessionId = ChatState.currentSessionId;
    if (!this.active || !sessionId) return;
    try {
      const page = (await screenCall<UndeclaredPage>(sessionId, ROLE.purposeUndeclared, { page: 0, size: 1 })).result;
      this.total = countOf(page);
      notify();
    } catch (error) {
      console.warn('Failed to read the undeclared inquiry count:', error);
    }
  },

  /** 답이 끝났거나 결과를 내려받았다 — 그 조회가 선언 대기에 쌓였다. */
  afterOutput(): void {
    void this.refreshCount();
  },

  async openModal(): Promise<void> {
    if (!this.active) return;
    this.open = true;
    this.error = null;
    this.picked = null;
    notify();
    await this.reload();
  },

  close(): void {
    this.open = false;
    notify();
  },

  async reload(): Promise<void> {
    this.items = [];
    this.nextPage = 0;
    this.selected = new Set();
    this.listFailed = false;
    // 앞 읽기가 아직 돌고 있어도 처음부터 다시 읽는다 — 그 읽기는 readToken 이 버린다.
    this.loading = false;
    await this.more();
  },

  async more(): Promise<void> {
    const sessionId = ChatState.currentSessionId;
    if (this.loading || !sessionId) return;
    const token = ++this.readToken;
    this.loading = true;
    notify();
    try {
      const page = (await screenCall<UndeclaredPage>(sessionId, ROLE.purposeUndeclared,
        { page: this.nextPage, size: PAGE_SIZE })).result;
      if (token !== this.readToken) return;
      this.items = this.items.concat(page?.content ?? []);
      this.total = countOf(page);
      this.nextPage += 1;
      this.listFailed = false;
    } catch (error) {
      console.warn('Failed to read the undeclared inquiries:', error);
      if (token === this.readToken) this.listFailed = true;
    } finally {
      if (token === this.readToken) {
        this.loading = false;
        notify();
      }
    }
  },

  /** 더 읽을 쪽이 남았는가. */
  hasMore(): boolean {
    return !this.listFailed && this.items.length < this.total;
  },

  toggle(key: string, on: boolean): void {
    if (on) this.selected.add(key);
    else this.selected.delete(key);
    notify();
  },

  selectAll(on: boolean): void {
    this.selected = on ? new Set(this.items.map((i) => i.key)) : new Set();
    notify();
  },

  allSelected(): boolean {
    return this.items.length > 0 && this.selected.size === this.items.length;
  },

  pick(code: string): void {
    this.picked = code;
    notify();
  },

  setReason(text: string): void {
    this.reason = text;
    notify();
  },

  pickedOption(): PurposeOption | null {
    return this.options.find((o) => o.code === this.picked) ?? null;
  },

  /** 고른 목적의 사유 요구 — 고른 것이 없으면 칸이 서지 않는다. */
  reasonNeed(): ReasonNeed {
    return this.pickedOption()?.reason ?? REASON_NONE;
  },

  /**
   * 고른 조회들에 목적 하나를 선언한다 — 쓰기는 quvi 가 묻는 물음에 사람이 승인했을 때만이다. 승인하지 않았으면 아무것도 쓰이지 않아
   * 창은 고른 것과 친 사유를 그대로 든다.
   */
  async declare(): Promise<void> {
    const sessionId = ChatState.currentSessionId;
    if (!sessionId || this.declaring) return;
    const picked = this.pickedOption();
    if (this.selected.size === 0) return this.showError(t('chat_my.inquiryPurpose.undeclared.pickSome'));
    if (overLimit(this.selected.size)) return this.showError(tn('chat_my.inquiryPurpose.undeclared.tooMany', MAX_KEYS));
    if (!picked) return this.showError(t('chat_my.inquiryPurpose.pickOne'));
    const reason = picked.reason === REASON_NONE ? '' : this.reason.trim();
    if (picked.reason === REASON_REQUIRED && !reason) return this.showError(t('chat_my.inquiryPurpose.reasonRequired'));

    const keys = [...this.selected];
    this.declaring = true;
    this.error = null;
    notify();
    let result: { declared?: number } | null;
    try {
      result = await screenWrite<{ declared?: number }>(sessionId, ROLE.purposeDeclare,
        { code: picked.code, reason: reason || undefined, keys });
    } catch (error) {
      this.showError(error instanceof DataError && error.message ? error.message : t('chat_my.inquiryPurpose.undeclared.declareFailed'));
      return;
    } finally {
      this.declaring = false;
      notify();
    }
    if (!result) return;
    showAlert(tn('chat_my.inquiryPurpose.undeclared.declared', result.declared ?? keys.length), 'success');
    this.reason = '';
    // 선언된 줄은 quvi 목록에서 빠졌다 — 그 목록을 처음부터 다시 읽는다.
    await this.reload();
  },

  showError(text: string | null): void {
    this.error = text;
    notify();
  },

  reset(): void {
    this.active = false;
    this.options = [];
    this.items = [];
    this.total = 0;
    this.nextPage = 0;
    this.selected = new Set();
    this.loading = false;
    this.readToken++;
    this.open = false;
    this.listFailed = false;
    this.picked = null;
    this.reason = '';
    this.error = null;
    this.declaring = false;
  },
};
