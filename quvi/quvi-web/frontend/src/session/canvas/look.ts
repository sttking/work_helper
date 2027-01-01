import { ControlSummary } from '@vendor/chat-js/chat/report-control.js';
import { LookSummary } from '@vendor/chat-js/chat/report-look.js';
import type { ScrollTo } from '../../screen/canvas';
import type { CanvasLookEntry } from '../types';
import { isWhiteboard } from '../document/boardMerge';
import {
  canvasHost, canvasIframeQids, clearCanvasIframe, controlCanvasIframe, postToCanvasIframe, renderCanvasIframe, setCanvasIframeQids,
  type LookHook,
} from './canvas-iframe';
import { FRAME_FOCUSED } from './frameTouched';
import { callMs, callPage, CONTROL_WAIT_MS, listMs, notDone, textOf, type Step } from './pageCalls';

// LookAtCanvas · ControlCanvas 의 화면 쪽 — web_quvi canvas-look.js · canvas-control.js. 문서 안의 측정기가 잰 날것을 부모가 줄여
// 에이전트에 돌려줄 모양으로 다시 세운다(LookSummary · ControlSummary, web_quvi 그대로).

// 답에 싣는 까닭은 에이전트가 고정된 문장으로 바꾸는 이름이다 — 화면의 글을 옮기지 않는다.
export type LookFailure = 'not-shown' | 'nothing-open' | 'other-tab' | 'no-such-tab' | 'unsaved' | 'timeout' | 'could-not-look';
export type LookResult = { ok: true; shape: Record<string, unknown> } | { ok: false; reason: LookFailure };

export interface CanvasChange {
  action?: 'open' | 'close' | 'show_tab' | 'close_tab';
  /** 저장하지 않은 것이 있어도 닫는다. */
  discard?: boolean;
}

/** 화면이 지금 Canvas 에 대해 아는 것 — 부를 때마다 지금 값을 읽는다. */
export interface LookEnv {
  /** 이 대화의 파일을 보이는 탭들, 선 차례대로. */
  tabs: () => { name: string; shown: boolean }[];
  isOpen: () => boolean;
  /** 그 파일의 탭이 서기를 잠깐 기다린다 — 방금 띄운 것은 화면이 아직 세우는 중일 수 있다. */
  arrived: (name: string) => Promise<void>;
  /** Canvas 를 펴고 접거나 탭 하나를 앞에 세우고 닫는다. 화면이 바뀐 뒤에 끝나고, 하지 못했으면 그 까닭이다. */
  change: (step: CanvasChange, name: string | undefined) => Promise<LookFailure | null>;
  /** 앞에 있는 탭의 페이지 이름. 페이지가 아니거나 없으면 null. */
  openPage: () => string | null;
  /** 보이는 Canvas 의 iframe — 판이 닫혀 있거나 아직 그리지 않았으면 null. */
  visibleFrame: () => HTMLIFrameElement | null;
  readPage: (name: string) => Promise<string>;
  /** 작업 공간의 화이트보드 파일. */
  readBoard: (name: string) => Promise<string>;
  sessionId: string;
}

// quvi-data 가 limits 로 보내던 기본값(quvi.orchestrator.canvas-look.* · canvas-control.*). 에이전트는 ControlCanvas 를 기다리는 시간(`waitMs`)만 보내고, 나머지는 화면이 쥔다.
const LOOK_WAIT_MS = 20000;
const WATCH_MS = 1500;
const ANSWER_MARGIN_MS = 6000;
const MIN_SETTLE_MS = 1000;
const CONTROL_SETTLE_MARGIN_MS = 4000;
const SHARED_LIMITS = { textMaxChars: 80, maxElements: 150, maxChars: 900000 };
// 그림은 싣지 않는다 — 에이전트의 답은 글뿐이다(maxImages 0).
export const LOOK_LIMITS = {
  ...SHARED_LIMITS,
  settleMs: Math.max(MIN_SETTLE_MS, LOOK_WAIT_MS - WATCH_MS - ANSWER_MARGIN_MS),
  answerMarginMs: ANSWER_MARGIN_MS,
  watchMs: WATCH_MS,
  maxImages: 0,
  imageMaxBytes: 1048576,
};
// replyMs 가 지나면 페이지는 남은 단계를 하지 않는다 — 에이전트는 이미 답을 받지 못했다고 들었다.
const controlLimits = (waitMs: number, replyMs: number) => (
  { ...SHARED_LIMITS, settleMs: Math.max(MIN_SETTLE_MS, waitMs - CONTROL_SETTLE_MARGIN_MS), replyMs });

/** 한 요청을 해 보고 답할 것을 만든다. 실패도 답이다 — 던지지 않는다. */
export async function performLook(look: CanvasLookEntry, env: LookEnv): Promise<LookResult> {
  try {
    if (look.mode === 'tabs') return await tabs(look, env);
    if (look.mode === 'look' && look.name && isWhiteboard(look.name)) return await drawBoard(look.name, env);
    return look.mode === 'control' ? await control(look, env) : await lookAt(look, env);
  } catch {
    return fail('could-not-look');
  }
}

async function tabs(look: CanvasLookEntry, env: LookEnv): Promise<LookResult> {
  const step = look.actions?.[0] as CanvasChange | undefined;
  if (step) {
    const why = await env.change(step, look.name);
    if (why !== null) return fail(why);
  } else if (look.name) {
    await env.arrived(look.name);
  }
  return { ok: true, shape: { open: env.isOpen(), tabs: env.tabs() } };
}

/** 화이트보드는 도형을 에이전트가 파일에서 읽는다 — 화면은 그림만 보탠다. */
async function drawBoard(name: string, env: LookEnv): Promise<LookResult> {
  const [text, { boardPicture }] = await Promise.all([env.readBoard(name), import('../document/boardPicture')]);
  return { ok: true, shape: { picture: await boardPicture(text) } };
}

function fail(reason: LookFailure): LookResult {
  return { ok: false, reason };
}

function failureOf(error: unknown): LookFailure {
  return error === 'timeout' || error === 'nothing-open' || error === 'not-shown' ? error : 'could-not-look';
}

type Shape = Record<string, unknown> & { actions?: Record<string, unknown>[] };

/**
 * 사본이 아니라 보이는 화면이다 — 다시 그리지 않으므로 사람이 보던 상태가 남는다. 입력이 부르는 qid 는 마지막 스냅샷에 실린 것인지
 * 먼저 확인한다: 본 적 없는 것을 누르면 사람 화면의 엉뚱한 것이 눌린다. 페이지가 알려 준 동작(`call`)은 그 페이지의 함수가 하고,
 * 끝난 뒤의 화면을 다시 읽어 답한다.
 */
async function control(look: CanvasLookEntry, env: LookEnv): Promise<LookResult> {
  const page = env.openPage();
  if (look.name && page !== look.name) return fail(env.tabs().length === 0 ? 'nothing-open' : 'other-tab');
  if (page === null) return fail('nothing-open');
  const iframe = env.visibleFrame();
  if (iframe === null) return fail('not-shown');
  const r = iframe.getBoundingClientRect();
  if (!(r.width > 0 && r.height > 0)) return fail('not-shown');

  const known = canvasIframeQids(iframe);
  const steps = (look.actions ?? []) as Step[];
  let stopAt = steps.findIndex((s) => s && s.qid && !known.has(String(s.qid)));
  const stale = stopAt >= 0;
  if (!stale) stopAt = steps.length;

  const host = canvasHost(iframe);
  const waitMs = look.waitMs ?? CONTROL_WAIT_MS;
  // 동작 목록을 묻고 답이 가는 몫을 남긴다.
  const until = Date.now() + waitMs - listMs(waitMs);
  const done: Record<string, unknown>[] = [];
  const todo = steps.slice(0, stopAt);
  let shape: Shape | null = null;
  // 요소를 다루는 단계는 이어진 것끼리 한 번에 보내고, 동작은 하나씩 부른다. 뒤에 단계가 남은 묶음(`more`)은 화면을 새로 읽지 않는다 —
  // 읽으면 남은 단계가 부르는 임시 qid 가 바뀐다.
  for (let at = 0, part = 0; at < todo.length || shape === null; part++) {
    if (Date.now() >= until) return fail('timeout');
    if (todo[at]?.action === 'call') {
      const result = await callPage(host, todo[at++], Math.min(callMs(waitMs), until - Date.now()));
      done.push(result);
      if (result.ok) {
        shape = null;
        continue;
      }
      done.push(...todo.slice(at).map(notDone));
      at = todo.length;
      shape = null;
    }
    let end = at;
    while (end < todo.length && todo[end].action !== 'call') end++;
    const more = end < todo.length;
    const left = Math.max(1, until - Date.now());
    const limits = controlLimits(waitMs, left);
    const reply = await controlCanvasIframe(iframe, {
      type: 'report-control', requestId: `${look.id}-${part}`, steps: todo.slice(at, end), limits, more,
    }, left);
    if (reply.error) return fail(failureOf(reply.error));
    const read = ControlSummary.summarize(reply.control ?? {}, limits);
    shape = read.control as Shape;
    const results = shape.actions ?? [];
    const failed = results.some((a) => a.ok !== true);
    if (!more || failed) setCanvasIframeQids(iframe, read.qids);
    done.push(...results);
    at = end;
    if (failed) {
      done.push(...todo.slice(at).map(notDone));
      break;
    }
  }
  const out: Shape = { ...shape, page };
  if (done.length > 0) out.actions = done;
  if (stale) out.stale = true;
  const tools = await host?.tools.list(listMs(waitMs));
  if (tools && tools.length > 0) out.tools = tools;
  if (host?.modelContext) out.context = textOf(host.modelContext);
  return { ok: true, shape: out };
}

let scrolls = 0;

/** 떠 있는 페이지를 사람의 말로 굴린다. 못 굴린 답에는 새 스냅샷이 실려 온다 — 에이전트가 다음에 부를 qid 도 그것으로 바꾼다. */
export async function scrollPage(iframe: HTMLIFrameElement, to: ScrollTo): Promise<'ok' | 'at-end' | 'stayed'> {
  const limits = controlLimits(CONTROL_WAIT_MS, CONTROL_WAIT_MS);
  const reply = await controlCanvasIframe(iframe, {
    type: 'report-control', requestId: `scroll-${++scrolls}`, steps: [{ action: 'scroll', to }], limits, more: true,
  }, CONTROL_WAIT_MS);
  if (reply.error) return 'stayed';
  const { control: { actions }, qids } = ControlSummary.summarize(reply.control ?? {}, limits);
  if (actions[0]?.ok === true) return 'ok';
  setCanvasIframeQids(iframe, qids);
  return actions[0]?.reason === 'not-done' || actions[0]?.reason === 'no-scroll-area' ? 'at-end' : 'stayed';
}

/**
 * 사람의 화면은 건드리지 않는다 — 보이지 않는 사본에 Canvas 크기로 그려 그 안에서만 누르고 스크롤한다. 사본의 오류·답은 화면의 것에
 * 섞이지 않는다.
 */
async function lookAt(look: CanvasLookEntry, env: LookEnv): Promise<LookResult> {
  const name = look.name ?? env.openPage();
  if (!name) return fail('nothing-open');
  const html = await env.readPage(name);
  const iframe = document.createElement('iframe');
  iframe.setAttribute('aria-hidden', 'true');
  iframe.tabIndex = -1;
  const size = canvasSize(env.visibleFrame());
  // 화면 밖이 아니라 화면 안의 투명한 자리 — 화면 밖 iframe 은 브라우저가 그리기를 늦춰 차트가 덜 그려진 채 잰다.
  Object.assign(iframe.style, {
    position: 'fixed', left: '0', top: '0', width: `${size.w}px`, height: `${size.h}px`,
    opacity: '0', pointerEvents: 'none', zIndex: '-1', border: '0',
  });
  document.body.appendChild(iframe);
  const release = keepFocusFrom(iframe);
  const hook: LookHook = { onResponse: null };
  try {
    await renderCanvasIframe(iframe, env.sessionId, html, { look: hook });
    const reply = await new Promise<Record<string, unknown>>((resolve) => {
      hook.onResponse = (d) => {
        if (d.requestId === look.id) resolve(d);
      };
      postToCanvasIframe(iframe, { type: 'report-look', requestId: look.id, actions: look.actions ?? [], limits: LOOK_LIMITS });
      // 에이전트가 기다리는 동안 답해야 닿는다 — 데이터를 기다리는 몫과 지켜보는 시간에 여유를 더한 만큼만 기다린다.
      setTimeout(() => resolve({ error: 'timeout' }), LOOK_LIMITS.settleMs + LOOK_LIMITS.watchMs + LOOK_LIMITS.answerMarginMs);
    });
    if (reply.error) return fail(failureOf(reply.error));
    return { ok: true, shape: { ...LookSummary.summarize(reply.look ?? {}, LOOK_LIMITS), page: name } };
  } finally {
    release();
    clearCanvasIframe(iframe);
    iframe.remove();
  }
}

/**
 * 사본이 가져간 포커스를 사람이 있던 자리로 돌려준다 — 사본 안의 누르기도, 뜨면서 입력칸에 포커스를 두는 페이지도 치던 글자를 가져간다.
 * 사람은 사본을 누를 수도 Tab 으로 들어갈 수도 없어, 사본에 간 포커스는 언제나 사람의 것이 아니다.
 *
 * @returns 지키기를 끝낸다. 사본을 떼기 전에 부른다 — 뗀 뒤에는 포커스가 이미 사라졌다
 */
function keepFocusFrom(copy: HTMLIFrameElement): () => void {
  let last = document.activeElement;
  const note = () => {
    if (document.activeElement !== copy) last = document.activeElement;
  };
  const giveBack = () => {
    if (document.activeElement !== copy) return;
    if (last instanceof HTMLElement && last.isConnected && last !== document.body) last.focus({ preventScroll: true });
    else copy.blur();
  };
  const onBlur = () => {
    note();
    giveBack();
  };
  const onMessage = (e: MessageEvent) => {
    note();
    if (e.source !== copy.contentWindow || (e.data as { type?: unknown } | null)?.type !== FRAME_FOCUSED) return;
    if (document.activeElement === copy) giveBack();
    // 화면은 제자리에 있다고 아는데 글자는 사본으로 간다 — 떠났다가 다시 들어가야 돌아온다.
    else if (last instanceof HTMLElement && last !== document.body) {
      last.blur();
      // 사람이 Canvas 의 페이지 안에 있었으면 창을 거치지 않는다 — 창이 포커스를 얻었다 잃으면 그 페이지가 스스로 가져간 것으로 보인다.
      if (!(last instanceof HTMLIFrameElement)) window.focus();
      last.focus({ preventScroll: true });
    }
  };
  document.addEventListener('focusin', note);
  window.addEventListener('blur', onBlur);
  window.addEventListener('message', onMessage);
  return () => {
    giveBack();
    document.removeEventListener('focusin', note);
    window.removeEventListener('blur', onBlur);
    window.removeEventListener('message', onMessage);
  };
}

// 사람이 보는 Canvas 의 크기. Canvas 가 닫혀 있으면 이 창의 크기로 잰다.
function canvasSize(visible: HTMLIFrameElement | null): { w: number; h: number } {
  // 확대되기 전의 크기 — 사본도 iframe 이라 같은 확대를 다시 받는다.
  if (visible && visible.offsetWidth > 0 && visible.offsetHeight > 0) return { w: visible.offsetWidth, h: visible.offsetHeight };
  return { w: window.innerWidth, h: window.innerHeight };
}
