// web_quvi chat-js/chat/inquiry-purpose.js 를 옮긴 것.
//
// 조회 목적 — Universe 가 요구하면 고르고, 고른 목적은 agent 가 그 사람의 quvi 토큰에 실어 보낸다. 언제 고르는지는 Universe 의 시점이다.
//   - 로그인할 때 한 번: 접속마다 한 번 고르고 그 접속의 모든 질문에 실린다(닫을 수 없는 창, 머리 줄의 칩).
//   - 조회할 때마다: 질문을 보내기 전(과 내려받기를 조회로 세면 파일을 받기 전)에 창이 열리고, 고른 목적은 그 조회 하나에만 실린다.
//     창은 취소할 수 있고 취소는 그 보내기만 멈춘다.
//   - 조회한 뒤에: 창이 서지 않는다. 쌓인 조회는 머리 줄의 「선언 안 된 조회」 에서 고른다(undeclared-inquiries.ts).
//
// 고르기 전의 질문은 quvi 가 거절한다. 이 화면은 그 전에 고르게 할 뿐 판정하지 않는다 — 목록·사유 요구·길이는 quvi 가 보고, 거절 사유는
// 창 안에 그대로 보인다. 고르는 것은 쓰기라 quvi 가 쓰기 전에 묻고(screen-ask) 사람이 승인했을 때만 고른 것이 된다.
//
// quring에는 428 이 없다 — 목적 없는 조회의 거절은 턴 안의 도구 실패로 온다. 그래서 턴이 실패로 끝나면 정책을 다시 읽어 목적이 없으면
// 연다(afterTurnError).
import { t } from '../../i18n';
import { confirmDialog } from '../../components/ConfirmDialog';
import { DataError, screenCall } from './data-api';
import { screenWrite } from './screen-ask';
import { ChatState } from './state';
import { notify } from './store';
import { UndeclaredInquiries, type PurposeOption, type PurposePolicy } from './undeclared-inquiries';
import { ROLE } from './tool-roles';

const REASON_REQUIRED = 'REQUIRED';
const REASON_NONE = 'NONE';
const AT_LOGIN = 'AT_LOGIN';
const AT_EACH_INQUIRY = 'AT_EACH_INQUIRY';
/** 목적이 없어 quvi 가 거절한 도구 호출에 agent 가 다는 오류 코드. */
export const INQUIRY_PURPOSE_REQUIRED = 'INQUIRY_PURPOSE_REQUIRED';
// 조회마다 고른 목적이 쓰이지 않고 남은 채로 두는 상한 — 고르고도 보내지 못한 채 떠난 목적이 한참 뒤 다른 질문에 실리지 않게.
export const GRANT_MS = 120000;

/** quvi 가 돌려준 고른 목적 — `oneShot` 이면 조회 하나를 위한 것이라 고른 것으로 남지 않는다. */
export interface ChosenPurpose {
  code: string;
  name: string;
  reason?: string | null;
  chosenAt?: string | null;
  oneShot?: boolean;
}

export interface HeldPolicy extends PurposePolicy {
  current?: ChosenPurpose | null;
}

interface Asking {
  onChosen?: () => void;
  onCancel?: () => void;
}

export type AskKind = 'question' | 'output' | 'sql' | 'page';

export const InquiryPurpose = {
  /** quvi 가 준 정책 그대로. 못 읽었으면 null 이고 그때는 질문을 막지 않는다(quvi 가 판정한다). */
  policy: null as HeldPolicy | null,
  /** 창이 열려 있다. */
  open: false,
  /** 조회 하나를 위한 창(취소 길·무엇을 위한 목적인지 한 줄)인가, 접속 내내 드는 목적의 창(로그아웃 길)인가. */
  each: false,
  kind: 'question' as AskKind,
  /** 닫을 수 없는 열림 — 아직 고른 목적이 없다. */
  mandatory: false,
  picked: null as string | null,
  reason: '',
  error: null as string | null,
  saving: false,
  /** 열 때의 고른 목적과 사유 — 닫기 손짓은 이것과 다를 때만 버릴지 묻는다. */
  opening: '',
  /** 조회마다 고르는 창이 열려 있는 동안 그 창이 기다리는 일 — 고르면 onChosen 이 한 번, 취소하면 onCancel 이 한 번 불린다. */
  asking: null as Asking | null,
  /** 조회마다 고른 목적이 아직 쓰이지 않은 시각(없으면 0) — 이 동안 그 조회는 다시 묻지 않고 보낸다. agent 도 같은 목적을 들고 있다. */
  grantedAt: 0,
  /** 정책 읽기가 겹친다 — 대화를 옮긴 뒤 늦게 온 앞 대화의 정책이 창을 열지 않게. */
  token: 0,
  /** 마지막으로 시작한 정책 읽기 — 새 대화의 첫 질문은 이것이 끝난 뒤에 문을 지난다(읽기 전의 문은 막지 않는다). */
  reading: Promise.resolve() as Promise<void>,

  /** 정책을 다시 읽고, 목적이 필요한데 없으면 닫을 수 없게 연다. 「선언 안 된 조회」 단추도 이 정책으로 선다. */
  recheck(): Promise<void> {
    this.reading = this.read();
    return this.reading;
  },

  async read(): Promise<void> {
    const sessionId = ChatState.currentSessionId;
    const token = ++this.token;
    if (!sessionId) return;
    let policy: HeldPolicy | null;
    try {
      policy = (await screenCall<HeldPolicy>(sessionId, ROLE.purposePolicy)).result ?? null;
    } catch (error) {
      // data.notFound — 이 배포의 quvi 에 그 도구가 없다. 묻지 않고 지나간다.
      if (!(error instanceof DataError && error.code === 'data.notFound')) console.warn('Failed to read the inquiry purpose:', error);
      if (token === this.token) UndeclaredInquiries.sync(null);
      return;
    }
    if (token !== this.token) return;
    this.policy = policy;
    UndeclaredInquiries.sync(policy);
    notify();
    if (this.missing()) this.openPicker();
  },

  timing(): string {
    return this.policy?.timing || AT_LOGIN;
  },

  granted(): boolean {
    return this.grantedAt > 0 && Date.now() - this.grantedAt < GRANT_MS;
  },

  missing(): boolean {
    return !!this.policy && this.policy.enabled && this.timing() === AT_LOGIN && !this.policy.current;
  },

  /**
   * 질문을 보내기 전에 부른다 — 고른 목적이 필요한데 없으면 창을 열고 true(보내지 않는다).
   *
   * 조회마다 고르는 Universe 에서는 보낼 때마다 창이 열린다. 고르면 `resume` 이 한 번 불려 같은 보내기를 다시 시작하고, 그 보내기는
   * 이번에 고른 목적으로 한 번 지나간다. 앞쪽 문은 지나가게만 하고, 마지막 문(`final`)이 그 한 번을 쓴다.
   */
  holdsQuestion(resume?: () => void, { final = false }: { final?: boolean } = {}): boolean {
    const policy = this.policy;
    if (!policy || !policy.enabled) return false;
    if (this.timing() === AT_EACH_INQUIRY) {
      if (this.granted()) {
        if (final) this.grantedAt = 0;
        return false;
      }
      this.openEach(resume);
      return true;
    }
    if (!this.missing()) return false;
    this.openPicker();
    return true;
  },

  /** 내려받기 전에 물어야 하는가 — 내려받기를 조회로 세는 Universe 에서만. 묻지 않으면 바로 받는다(창 열기가 막히지 않게). */
  gatesOutput(): boolean {
    const policy = this.policy;
    return !!policy && policy.enabled && !!policy.countOutputs && (this.timing() === AT_EACH_INQUIRY || this.missing());
  },

  /**
   * 결과를 파일로 내려받기 전에 기다린다 — false 면 받지 않는다. 내려받기를 조회로 세는 Universe 에서만 묻는다. 조회마다 고르는
   * 시점이면 창이 열리고 고르면 true, 취소하면 false 다.
   */
  beforeOutput(): Promise<boolean> {
    const policy = this.policy;
    if (!policy || !policy.enabled || !policy.countOutputs) return Promise.resolve(true);
    return this.beforeInquiry('output');
  },

  /** SQL 편집기의 새 문장을 돌리기 전에 물어야 하는가 — 묻지 않으면 기다리지 않고 바로 돌린다(보낸 때의 탭이 결과의 자리다). */
  gatesSql(): boolean {
    const policy = this.policy;
    return !!policy && policy.enabled && (this.timing() === AT_EACH_INQUIRY || this.missing());
  },

  /**
   * SQL 편집기의 새 문장을 돌리기 전에 기다린다 — false 면 돌리지 않는다. quring의 편집기는 quvi 의 ExecuteSql 로 돌아 quvi 가 그것을
   * 조회로 받으므로(목적 없으면 거절), 질문을 보낼 때와 같이 묻는다. 그 결과의 다음 쪽(`page`)도 ExecuteSql 한 번이라 같다.
   */
  beforeSql(kind: 'sql' | 'page' = 'sql'): Promise<boolean> {
    const policy = this.policy;
    if (!policy || !policy.enabled) return Promise.resolve(true);
    return this.beforeInquiry(kind);
  },

  // 조회마다 고른 목적은 그 조회 하나의 것이다 — 고른 뒤 바로 그 조회가 쓰므로 다음 질문에 남기지 않는다.
  beforeInquiry(kind: AskKind): Promise<boolean> {
    if (this.timing() === AT_EACH_INQUIRY) {
      return new Promise((resolve) => this.openEach(() => {
        this.grantedAt = 0;
        resolve(true);
      }, () => resolve(false), kind));
    }
    if (this.missing()) {
      this.openPicker();
      return Promise.resolve(false);
    }
    return Promise.resolve(true);
  },

  /** 내려받기가 끝났다 — 조회한 뒤에 선언하는 Universe 라면 그 내려받기가 선언 대기에 쌓였다. */
  afterOutput(): void {
    UndeclaredInquiries.afterOutput();
  },

  /**
   * 턴이 실패로 끝났다. 그 턴의 도구 호출이 목적이 없어 거절됐으면(`INQUIRY_PURPOSE_REQUIRED` — web_quvi 의 428 자리) 시점이 무엇이든
   * 지금 목적을 버리고 창을 연다. 다른 실패도 운영자가 접속 중에 켰거나 agent 가 들고 있던 목적을 잃은 것일 수 있어 다시 읽는다.
   */
  afterTurnError(purposeRequired = false): Promise<void> {
    if (purposeRequired && this.policy) {
      this.policy.current = null;
      this.grantedAt = 0;
      notify();
      this.openPicker();
    }
    return this.recheck();
  },

  /** 접속 내내 드는 목적의 창 — 처음이면 닫을 수 없다. 조회마다 고르는 Universe 면 조회 하나의 창이다. */
  openPicker(): void {
    if (!this.policy || !this.policy.enabled) return;
    if (this.timing() === AT_EACH_INQUIRY) {
      this.openEach();
      return;
    }
    this.asking = null;
    this.mandatory = !this.policy.current;
    this.each = false;
    this.kind = 'question';
    this.fill();
  },

  /** 조회 하나의 목적을 고르는 창 — 닫을 수 있다. 이미 열려 있으면 앞 일은 취소로 끝내고 새 일을 기다린다. */
  openEach(onChosen?: () => void, onCancel?: () => void, kind: AskKind = 'question'): void {
    if (!this.policy || !this.policy.enabled) return;
    const earlier = this.asking;
    this.asking = { onChosen, onCancel };
    earlier?.onCancel?.();
    this.mandatory = false;
    this.each = true;
    this.kind = kind;
    this.fill();
  },

  /** 다시 열면 지금 목적과 그 사유를 이어서 고친다 — 처음 열 때는 비어 있다. */
  fill(): void {
    const current = this.policy?.current;
    const offered = (this.policy?.options ?? []).some((o) => o.code === current?.code);
    this.picked = offered ? current!.code : null;
    this.reason = current?.reason || '';
    this.opening = this.picks();
    this.error = null;
    this.saving = false;
    this.open = true;
    notify();
  },

  picks(): string {
    return JSON.stringify([this.picked, this.reason]);
  },

  options(): PurposeOption[] {
    return this.policy?.options ?? [];
  },

  pickedOption(): PurposeOption | null {
    return this.options().find((o) => o.code === this.picked) ?? null;
  },

  reasonNeed(): string {
    return this.pickedOption()?.reason ?? REASON_NONE;
  },

  pick(code: string): void {
    this.picked = code;
    notify();
  },

  setReason(text: string): void {
    this.reason = text;
    notify();
  },

  /** 사람의 닫기 손짓(X·배경·Esc) — 고른 목적이나 사유를 바꿨으면 버릴지 묻고, 계속 고치기를 고르면 열어 둔다. */
  async dismiss(): Promise<void> {
    if (this.mandatory || !this.open) return;
    // 조회마다 고르는 창의 닫기는 그 보내기를 접는 것이다 — 고친 것이 없는 한 번짜리 창이라 되묻지 않는다.
    if (this.asking) {
      const cancelled = this.asking;
      this.asking = null;
      this.open = false;
      notify();
      cancelled.onCancel?.();
      return;
    }
    if (this.picks() !== this.opening && !await confirmDialog(t('common.discard.message'),
      { danger: true, confirmLabel: t('common.discard.confirm'), cancelLabel: t('common.discard.keep') })) return;
    this.close();
  },

  /** 묻지 않고 닫는다 — 저장이 끝난 때. */
  close(): void {
    if (this.mandatory) return;
    this.open = false;
    notify();
  },

  /** 로그아웃은 사이드바의 길을 그대로 탄다 — 로그인 세션을 닫는 일과 떠나기 확인이 그쪽에 있다. */
  signOut(): void {
    document.querySelector<HTMLButtonElement>('[data-testid="sign-out"]')?.click();
  },

  /** 고른다 — quvi 가 묻는 물음에 승인했을 때만 고른 것이 된다. 승인하지 않았으면 창이 고른 것과 사유를 그대로 든다. */
  async submit(): Promise<void> {
    const sessionId = ChatState.currentSessionId;
    if (!sessionId || this.saving) return;
    const picked = this.pickedOption();
    if (!picked) return this.showError(t('chat_my.inquiryPurpose.pickOne'));
    const reason = picked.reason === REASON_NONE ? '' : this.reason.trim();
    if (picked.reason === REASON_REQUIRED && !reason) return this.showError(t('chat_my.inquiryPurpose.reasonRequired'));
    this.saving = true;
    this.error = null;
    notify();
    let chosen: ChosenPurpose | null;
    try {
      chosen = await screenWrite<ChosenPurpose>(sessionId, ROLE.purposeChoice, { code: picked.code, reason: reason || undefined });
    } catch (error) {
      this.showError(messageOf(error));
      return;
    } finally {
      this.saving = false;
      notify();
    }
    if (!chosen) return;
    this.mandatory = false;
    if (chosen.oneShot) {
      // 이 조회 하나를 위한 목적이다 — 고른 것으로 남기지 않는다. agent 가 다음 조회 하나에 실어 보낸다.
      const done = this.asking;
      this.asking = null;
      this.grantedAt = Date.now();
      this.open = false;
      notify();
      done?.onChosen?.();
      return;
    }
    if (this.policy) this.policy.current = chosen;
    this.close();
  },

  showError(text: string | null): void {
    this.error = text;
    notify();
  },

  /** 머리 줄의 칩 — 조회마다 고르는 목적은 고른 것으로 남지 않는다. 칩은 접속 내내 드는 목적의 것이다. */
  chip(): { name: string; reason: string; change: boolean } | null {
    const policy = this.policy;
    const current = policy?.enabled && this.timing() === AT_LOGIN ? policy.current : null;
    if (!current) return null;
    return { name: current.name, reason: current.reason || '', change: !!policy!.allowChange };
  },

  /** 대화를 떠난다 — 그 대화의 보내기를 기다리던 조회마다의 창은 취소로 접는다. 접속 내내 드는 목적과 그 창은 남는다. */
  leave(): void {
    if (!this.asking) return;
    const cancelled = this.asking;
    this.asking = null;
    this.open = false;
    notify();
    cancelled.onCancel?.();
  },

  reset(): void {
    this.asking?.onCancel?.();
    this.policy = null;
    this.open = false;
    this.each = false;
    this.kind = 'question';
    this.mandatory = false;
    this.picked = null;
    this.reason = '';
    this.error = null;
    this.saving = false;
    this.opening = '';
    this.asking = null;
    this.grantedAt = 0;
    this.token++;
  },
};

function messageOf(error: unknown): string {
  if (error instanceof DataError && error.code === 'inquiryPurpose.alreadyChosen') return t('error.INQUIRY_PURPOSE_ALREADY_CHOSEN');
  return error instanceof DataError && error.message ? error.message : t('chat_my.inquiryPurpose.saveFailed');
}
