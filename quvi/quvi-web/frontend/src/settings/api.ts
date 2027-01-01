import { authFetch } from '../auth/token';
import { keepFirstPaint } from '../firstPaint';
import type { Lang } from '../i18n';
import type { ThemeId } from '../theme';
import type { Tone } from '../voice/tones';
import type { Clock, TimeDisplay } from '../time';

/**
 * The settings screen's calls. Display settings and the admin actions go with the access token; the person's own
 * account goes with the sign-in session cookie only (`/api/auth/account`), so an outside client's token never reaches it.
 * Errors carry the agent's `code`; the screen picks the words.
 */
export class SettingsError extends Error {
  /** `detail` is the agent's own sentence, for a refusal whose reason the screen cannot word beforehand (a value out of range). */
  constructor(readonly code: string, readonly detail?: string) {
    super(code);
  }
}

export type Effort = 'none' | 'low' | 'medium' | 'high';
export interface DisplaySettings {
  language?: Lang;
  theme?: ThemeId;
  timeDisplay?: TimeDisplay;
  clock?: Clock;
  timeZone?: string;
  chatSide?: 'left' | 'right';
  resultPlace?: 'workspace' | 'chat';
  followUps?: 'on' | 'off';
  /** 기본 채팅을 쓰는가 — 고르지 않았으면 쓰지 않는다. */
  defaultChat?: 'on' | 'off';
  /** 로그인하면 열리는 앱의 모양 — 고르지 않았으면 배포의 기본. */
  startAppView?: 'normal' | 'fill' | 'fullscreen';
  /** 새 대화의 기본 Effort Preset — 고르지 않았으면 답하는 모델의 것. */
  effort?: Effort;
  /** 새 대화를 돌릴 것의 기본 — 고르지 않았으면 배포의 기본이다(AGH-C16). */
  orchestrator?: 'native' | 'claude' | 'codex';
  /** 사이드바에 서는 최근 연 앱의 수 — 고르지 않았으면 서버의 기본. */
  recentApps?: '0' | '3' | '5' | '8';
  /** 보이스가 말하는 목소리의 이름 — 고르지 않았으면 배포의 것. */
  voiceName?: string;
  /** 보이스의 말투 — 고르지 않았으면 부른 앱의 것이고, 그것도 없으면 보통이다. */
  voiceTone?: Tone;
  /** 보이스를 부르는 단축키(Ctrl+Shift+Space) 또는 off — 고르지 않았으면 배포의 것이고, 맥의 기본은 화면이 정한다(voice/key.ts). */
  voiceKey?: string;
  /** 꺼진 보이스의 로고가 화면에 서 있는가 — 고르지 않았으면 선다. */
  voiceLogo?: 'shown' | 'hidden';
  /** 보이스가 앱을 짚어 가며 설명하는 동안의 마이크 — 고르지 않았으면 닫혀 있다. */
  voiceWhilePresenting?: 'closed' | 'open';
  /** 보이스가 일을 맡기면서 그렇다고 말하는가 — 이 셋은 고르지 않았으면 배포의 것이고, 대화에서만 바꾼다. */
  voiceTakingOn?: 'said' | 'silent';
  /** 맡긴 일이 이만큼(초) 걸리면 아직이라고 말한다, 또는 off. */
  voiceStillAfter?: string;
  /** 그 뒤로 이만큼(초)마다 다시, 또는 off. */
  voiceStillEvery?: string;
  answerSqlFolded?: boolean;
  /** 미리보기 표의 헤더를 Semantic Layer 라벨로 보이는가. */
  dbColumnLabels?: boolean;
  /** 결과 칸이 열렸을 때 대화 칸의 폭 — 끈 사람만 있다(정수 px, `448px`). */
  chatPaneWidth?: string;
}
export interface SettingsResponse {
  settings: DisplaySettings;
  applied: Required<Omit<DisplaySettings, 'timeZone' | 'effort' | 'chatPaneWidth' | 'orchestrator' | 'voiceTone'>> & { timeZone?: string; effort?: Effort; chatPaneWidth?: string };
}
export interface MyAccount {
  loginId: string;
  name: string;
  passwordSignIn: boolean;
  authenticator: { enabled: boolean; requiredByPolicy: boolean; recoveryCodesLeft: number };
  adminActions: string[];
  /** The person's Universes (through their Groups), smallest first. */
  universeIds?: number[];
  /** The one a conversation stands in when it names none; absent when they have none. */
  defaultUniverseId?: number;
}
export interface ConnectedClient {
  id: string;
  clientName?: string;
  connectedAt?: number;
  lastUsedAt?: number;
}
export interface PermissionView {
  name: string;
  component: string;
  description: string;
}

async function read<T>(res: Response): Promise<T> {
  const text = await res.text();
  const json = (text === '' ? {} : JSON.parse(text)) as Record<string, unknown>;
  if (!res.ok) {
    throw new SettingsError(typeof json.code === 'string' ? json.code : `http.${res.status}`,
      typeof json.message === 'string' ? json.message : undefined);
  }
  return json as T;
}

const jsonPost = (body: unknown): RequestInit => ({
  method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
});

/** The settings, and whether this page is to be opened again to be in the person's language (keepFirstPaint). */
export async function openingSettings(): Promise<{ settings: SettingsResponse; repaint: boolean }> {
  const settings = await read<SettingsResponse>(await authFetch('/api/settings'));
  return { settings, repaint: keepFirstPaint(settings.applied) };
}
export const getSettings = async () => kept(await read<SettingsResponse>(await authFetch('/api/settings')));
/** A key set to null goes back to not chosen. */
export const saveSettings = async (changes: { [K in keyof DisplaySettings]?: DisplaySettings[K] | null }) =>
  kept(await read<SettingsResponse>(await authFetch('/api/settings', jsonPost(changes))));

function kept(r: SettingsResponse): SettingsResponse {
  keepFirstPaint(r.applied);
  return r;
}

export const getAccount = async () => read<MyAccount>(await fetch('/api/auth/account'));
/** One of the person's Universes; any other is refused (`universe.notYours`). */
export const chooseDefaultUniverse = async (universeId: number) =>
  read<unknown>(await fetch('/api/auth/account/default-universe', jsonPost({ universeId })));
export const rename = async (name: string) => read<unknown>(await fetch('/api/auth/account/name', jsonPost({ name })));
export const changePassword = async (currentPassword: string, password: string) =>
  read<unknown>(await fetch('/api/auth/account/password', jsonPost({ currentPassword, password })));
export const disableSecondFactor = async (code: string) =>
  read<unknown>(await fetch('/api/auth/account/second-factor/disable', jsonPost({ code })));
export const replaceRecoveryCodes = async (code: string) =>
  read<{ recoveryCodes: string[] }>(await fetch('/api/auth/account/second-factor/recovery-codes', jsonPost({ code })));
export const listClients = async () =>
  read<{ clients: ConnectedClient[] }>(await fetch('/api/auth/account/clients'));
export interface McpSurface {
  url: string;
  reachableFromInternet: boolean;
}
export const mcpConnection = async () =>
  read<{ surfaces: McpSurface[] }>(await fetch('/api/auth/account/mcp-connection'));
export const revokeClient = async (id: string) =>
  read<unknown>(await fetch(`/api/auth/account/clients/${encodeURIComponent(id)}/delete`, jsonPost({})));

export const listPermissions = async () =>
  read<{ items: PermissionView[] }>(await authFetch('/api/admin/permissions'));

// ── LLM ──────────────────────────────────────────────────────────────

/** 저장된 자격이 무엇인지만 — 값은 돌아오지 않는다. */
export interface LlmCredentials {
  stored: boolean;
  type?: string;
  headers?: string[];
  body?: string[];
}
export interface LlmModel {
  id: string;
  providerId: string;
  name: string;
  modelName: string;
  maxTokens?: number;
  contextWindowTokens?: number;
  /** How the automatic context-window lookup went while the window is blank; absent when never tried or entered. */
  windowFetch?: 'failed' | 'unsupported' | 'fetched';
  temperature?: number;
  topP?: number;
  topK?: number;
  thinkingBudget?: number;
  verbosity?: string;
  effort?: string;
  streaming?: boolean;
}
export interface LlmProvider {
  id: string;
  name: string;
  modelType: string;
  url?: string;
  credentials: LlmCredentials;
  models: LlmModel[];
  updatedBy?: string;
  updatedAt?: string;
}
export interface LlmCallPolicy {
  source: 'default' | 'screen';
  maxConcurrentCalls: number;
  baseDelayMs: number;
  maxDelayMs: number;
  retries: Record<string, number>;
  updatedBy?: string;
  updatedAt?: string;
  defaults?: LlmCallPolicy;
}
/** 루프 조정값 — 빈 칸(없는 키)은 `defaults` 의 제품 기본값이 선다. */
export interface LlmLoopTuning {
  source: 'default' | 'screen';
  maxIterations?: number;
  maxRepeatedFailures?: number;
  maxOverflowRecoveries?: number;
  compactRatio?: number;
  noProgressWarnAfter?: number;
  sameToolWarnAfter?: number;
  finalOnLimit?: boolean;
  maxToolCalls?: number;
  maxSubagents?: number;
  subagentSeconds?: number;
  maxSubSessions?: number;
  maxReportTurns?: number;
  toolTimeoutSeconds?: number;
  compactAhead?: boolean;
  updatedBy?: string;
  updatedAt?: string;
  defaults?: LlmLoopTuning;
}
export interface LlmAdmin {
  providers: LlmProvider[];
  defaultModelId?: string;
  callPolicy: LlmCallPolicy;
  loop?: LlmLoopTuning;
  modelTypes: string[];
  /** 받아쓰기 모델의 이름 — 비면 마이크가 없다. */
  dictationModel?: string;
}
/** 한 공급자의 자격 항목 — 보내지 않으면 저장된 것을 둔다, null 이면 지운다. */
export type LlmCredentialsEntry = Record<string, unknown> | null;
export interface LlmProviderSave {
  name: string;
  modelType: string;
  url?: string;
  credentials?: LlmCredentialsEntry;
}
export interface LlmModelSave {
  providerId?: string;
  name?: string;
  modelName: string;
  maxTokens?: number | null;
  contextWindowTokens?: number | null;
  /** 모델을 통째로 저장한다 — 보내지 않은 호출 칸은 비워지고 제품 기본값을 따른다. */
  temperature?: number | null;
  topP?: number | null;
  topK?: number | null;
  thinkingBudget?: number | null;
  verbosity?: string | null;
  effort?: string | null;
  streaming?: boolean | null;
}
export interface LlmTestResult {
  ok: boolean;
  message?: string;
  latencyMs?: number;
  warning?: string;
}
export interface OfferedModel {
  id: string;
  name: string;
  provider?: string;
}
/** 내게 열린 모델 — `defaultModelId` 는 고르지 않았을 때 답하는 것, `mine` 은 내 계정의 기본. */
export interface OfferedModels {
  models: OfferedModel[];
  defaultModelId?: string;
  mine?: string;
}

/** 서버가 준 거절 문장 — 저장이 받지 않은 까닭을 그대로 보인다. */
export class LlmSettingsError extends SettingsError {
  constructor(code: string, readonly detail?: string) {
    super(code);
  }
}

async function readLlm<T>(res: Response): Promise<T> {
  const text = await res.text();
  const json = (text === '' ? {} : JSON.parse(text)) as Record<string, unknown>;
  if (!res.ok) {
    throw new LlmSettingsError(typeof json.code === 'string' ? json.code : `http.${res.status}`,
      typeof json.message === 'string' ? json.message : undefined);
  }
  return json as T;
}

const enc = encodeURIComponent;
export const getLlm = async () => readLlm<LlmAdmin>(await authFetch('/api/admin/llm'));
export const createLlmProvider = async (body: LlmProviderSave) =>
  readLlm<LlmAdmin>(await authFetch('/api/admin/llm/providers', jsonPost(body)));
export const saveLlmProvider = async (id: string, body: LlmProviderSave) =>
  readLlm<LlmAdmin>(await authFetch(`/api/admin/llm/providers/${enc(id)}`, jsonPost(body)));
export const deleteLlmProvider = async (id: string) =>
  readLlm<LlmAdmin>(await authFetch(`/api/admin/llm/providers/${enc(id)}/delete`, { method: 'POST' }));
export const createLlmModel = async (body: LlmModelSave) =>
  readLlm<LlmAdmin>(await authFetch('/api/admin/llm/models', jsonPost(body)));
export const saveLlmModel = async (id: string, body: LlmModelSave) =>
  readLlm<LlmAdmin>(await authFetch(`/api/admin/llm/models/${enc(id)}`, jsonPost(body)));
export const deleteLlmModel = async (id: string) =>
  readLlm<LlmAdmin>(await authFetch(`/api/admin/llm/models/${enc(id)}/delete`, { method: 'POST' }));
export const setDefaultLlmModel = async (modelId: string) =>
  readLlm<LlmAdmin>(await authFetch('/api/admin/llm/default', jsonPost({ modelId })));
export const testLlm = async (body: { providerId?: string; modelType: string; url?: string; credentials?: LlmCredentialsEntry; modelName: string; maxTokens?: number | null }) =>
  readLlm<LlmTestResult>(await authFetch('/api/admin/llm/test', jsonPost(body)));

// ── Claude accounts ──────────────────────────────────────────────────

export type ClaudeSignIn = 'TOKEN' | 'LOGIN' | 'SIGNED_OUT';
export interface ClaudeAccount {
  name: string;
  email?: string;
  signIn: ClaudeSignIn;
  paused: boolean;
  /** ISO-8601, present while the account is held out for a limit. */
  limitedUntil?: string;
  sessions: number;
  configDir: string;
  /** The account's 7-day window as last read (percent, ISO-8601 reset); absent when not read lately. */
  sevenDayUtil?: number;
  sevenDayReset?: string;
}
/** `why` is SANDBOX_NONE (no container) or SOURCE (the deployment chose another credential source) while `active` is false. */
export interface ClaudePool {
  active: boolean;
  source: string;
  sandboxTier: string;
  why?: 'SANDBOX_NONE' | 'SOURCE';
  rootSet: boolean;
}
export interface ClaudeAccounts {
  pool: ClaudePool;
  accounts: ClaudeAccount[];
}
export type OrchestratorKind = 'claude' | 'codex';
const accountsPath = (kind: OrchestratorKind) => `/api/admin/${kind}-accounts`;
const accountPath = (kind: OrchestratorKind, name: string) => `${accountsPath(kind)}/${encodeURIComponent(name)}`;
export const getClaudeAccounts = async (kind: OrchestratorKind = 'claude') => read<ClaudeAccounts>(await authFetch(accountsPath(kind)));
/** The token is optional, only a Claude account takes one, and it never comes back. */
export const addClaudeAccount = async (kind: OrchestratorKind, name: string, token?: string) =>
  read<ClaudeAccounts>(await authFetch(accountsPath(kind), jsonPost({ name, token: token || undefined })));
export const removeClaudeAccount = async (kind: OrchestratorKind, name: string) =>
  read<ClaudeAccounts>(await authFetch(`${accountPath(kind, name)}/delete`, { method: 'POST' }));
export const pauseClaudeAccount = async (kind: OrchestratorKind, name: string) =>
  read<ClaudeAccounts>(await authFetch(`${accountPath(kind, name)}/pause`, { method: 'POST' }));
export const resumeClaudeAccount = async (kind: OrchestratorKind, name: string) =>
  read<ClaudeAccounts>(await authFetch(`${accountPath(kind, name)}/resume`, { method: 'POST' }));

// ── Sign-in provider (IdP) ───────────────────────────────────────────

// ── Sandbox profiles ─────────────────────────────────────────────────

export interface OrchestratorAdapters {
  items: { id: OrchestratorKind; model?: string | null }[];
}
const adapters = '/api/admin/orchestrator-adapters';
export const getOrchestratorAdapters = async () => read<OrchestratorAdapters>(await authFetch(adapters));
export const saveOrchestratorAdapterModel = async (id: OrchestratorKind, model: string) =>
  read<OrchestratorAdapters>(await authFetch(`${adapters}/${id}`, jsonPost({ model })));
export const restoreOrchestratorAdapter = async (id: OrchestratorKind) =>
  read<OrchestratorAdapters>(await authFetch(`${adapters}/${id}/delete`, { method: 'POST' }));
