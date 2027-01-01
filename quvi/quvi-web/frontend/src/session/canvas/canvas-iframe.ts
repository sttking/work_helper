import { getPersonalPrefs } from '../../personal/prefs';
import { NO_KEY, pressedInApp } from '../../voice/key';
import { REPORT_CONTROL_SCRIPT } from '@vendor/chat-js/chat/report-control.js';
import { REPORT_LAYOUT_COLLECTOR_SCRIPT } from '@vendor/chat-js/chat/report-layout-collector.js';
import { REPORT_LOOK_SCRIPT } from '@vendor/chat-js/chat/report-look.js';
import {
  BRIDGE_HANDSHAKE_TYPE, injectAtDocumentStart, injectAtHeadStart, injectBridge, newBridgeNonce,
} from '@vendor/shared-js/canvas-bridge.js';
import WEBRTC_GUARD from '@vendor/shared-js/report-webrtc-guard.js?raw';
import DRAFT_HOST from '@kit/draft-host.js?raw';
import FINDER from '@reader/finder.js?raw';
import { CANVAS_FILE_TYPES, type AppFile, type SaveOutcome } from '../../host/download';
import { AppHostSession, newNonce, type Theme } from '../../host/session';
import { readContext } from '../../host/ToolFrameView';
import { PageAnswers, type PageAnswer } from '../../host/pageAnswers';
import { pageFilesScript } from '../../host/pageFilesScript';
import { readableScripts } from '../../host/readable';
import { currentLang } from '../../i18n';
import { getTheme } from '../../theme';
import { callFromCanvas, handCanvasFrame } from '../api';
import { FRAME_FILE_DRAG_SCRIPT } from '../chat/frameFileDrag';
import { frameTabKeyScript } from '../workspace/tabKeys';
import { FRAME_TOUCHED, FRAME_TOUCHED_SCRIPT } from './frameTouched';

// web_quvi canvas-iframe.js 의 Canvas 를 그리는 길 — sandbox="allow-scripts" + CSP(문서의 meta 와 agent 가 주소에 싣는 헤더), 부모와는 문서가 만든 MessageChannel 포트로만
// 오간다. web_quvi 의 데이터셋·쓰기·글꼴·단축키·오류 전달은 작업 공간의 페이지에 없는 것이라 옮기지 않았다.
// WebRTC 가드는 web_quvi 가 서버에서 읽어 오던 것을 번들에 싣는다 — 다른 무엇도 기다리지 않고 페이지보다 먼저 서야 한다.

const CSP_META = '<meta http-equiv="Content-Security-Policy" content="' +
  "default-src 'none'; " +
  "script-src 'self' 'unsafe-inline'; " +
  "style-src 'self' 'unsafe-inline'; " +
  "img-src 'self' data:; " +
  "font-src 'self' data:; " +
  "connect-src 'none'" +
  '">';

// DNS 미리 풀기는 CSP 가 가르지 않는다 — 페이지 스크립트가 호스트 이름에 데이터를 실어 풀게 하지 못하도록 문서가 끈다.
export const DNS_PREFETCH_OFF_META = '<meta http-equiv="x-dns-prefetch-control" content="off">';

type Reply = Record<string, unknown> & { requestId?: string; error?: unknown };

/** LookAtCanvas 의 사본이 받을 자리 — 사본의 답은 화면의 것과 섞이지 않는다. */
export interface LookHook {
  onResponse: ((d: Reply) => void) | null;
}

interface Channel {
  nonce: string;
  port: MessagePort | null;
  pending: unknown[];
  look: LookHook | null;
  onTouched?: () => void;
  /** 페이지의 MCP Apps 요청을 받는 호스트 — 저장한 앱의 것과 같은 규약이고, 다리와는 다른 포트다. */
  host: AppHostSession;
  /** 페이지가 이 문서에서 읽은 것 — 파일로 나간 페이지는 물을 곳이 없다. */
  answers: PageAnswers;
  control: { qids: Set<string>; waiting: Map<string, (d: Reply) => void> };
}

const channels = new Map<HTMLIFrameElement, Channel>();
let handshakeListening = false;

/**
 * 측정기(web_quvi report-layout-collector·report-look·report-control)와 다리를 head 앞에, CSP 를 문서 맨 앞에 심는다 — 페이지가
 * 쓴 어떤 script 보다 먼저 서야 그 오류도 세고 정책도 먼저 걸린다.
 */
export function prepareCanvasDocument(html: string, nonce: string): string {
  const page = neutralizeDeclarativeShadow(html);
  // 저장한 앱에서 되가져온 페이지는 호스트에 말하는 파일을 이미 품고 있다 — 포트는 문서마다 하나만 받는다.
  const hosted = /['"]qp-port['"]/.test(page) ? page : injectAtHeadStart(page, `<script>${DRAFT_HOST}</script>`);
  // 한 번에 얹는다 — 머리가 없는 페이지에 나누어 얹으면, 뒤의 것이 앞서 얹은 script 의 주석에 적힌 머리 태그를 잡아 그 가운데로 들어간다.
  let prepared = injectAtHeadStart(hosted, injectBridge('', nonce) + REPORT_LAYOUT_COLLECTOR_SCRIPT + REPORT_LOOK_SCRIPT + REPORT_CONTROL_SCRIPT + `<script>${FINDER}</script>` + readableScripts() + pageFilesScript() + FRAME_FILE_DRAG_SCRIPT + FRAME_TOUCHED_SCRIPT + frameTabKeyScript());
  // 정책 바로 뒤에 가드, 그 뒤에 DNS 끄기 — 페이지가 쓴 어떤 script 보다 앞이다.
  prepared = injectAtDocumentStart(prepared, DNS_PREFETCH_OFF_META);
  prepared = injectAtDocumentStart(prepared, `<script>${WEBRTC_GUARD}</script>`);
  return injectAtDocumentStart(prepared, CSP_META);
}

/**
 * 이 화면에 아무것도 묻지 못하는 페이지로 — 사람이 올린 HTML 은 누가 썼는지 모르므로, 초안의 페이지가 갖는 도구 부르기·파일 저장의 길을
 * 심지 않는다. 정책과 가드, 그리고 콘솔이 보이는 글을 읽고 단추를 표시하는 script 만 건다.
 */
export function lockedDocument(html: string): string {
  return injectAtDocumentStart(injectAtDocumentStart(injectAtDocumentStart(neutralizeDeclarativeShadow(html), DNS_PREFETCH_OFF_META + readableScripts() + FRAME_FILE_DRAG_SCRIPT + frameTabKeyScript()),
    `<script>${WEBRTC_GUARD}</script>`), CSP_META);
}

// 선언형 shadow root 는 파서가 만들어 가드의 observer 가 그 안을 못 본다 — 페이지 글에서는 속성 이름을 바꿔 평범한 template 으로 둔다.
export function neutralizeDeclarativeShadow(html: string): string {
  return html.replace(/shadowrootmode/gi, 'data-shadowrootmode');
}

/**
 * iframe 에 페이지를 그린다 — 손질한 문서를 agent 에 맡기고 받은 주소를 `src` 로 건다. srcdoc 은 셸의 정책을 물려받아 페이지의
 * script 가 막힌다. 앞서 그린 문서의 포트는 끊긴다 — 늦게 온 옛 문서의 답은 받지 않는다. 주소를 걸 때까지 기다리고, 문서가 다 뜨기를
 * 기다리지는 않는다.
 *
 * @param opts.saveFile 페이지가 저장해 달라고 한 파일을 사람에게 묻고 저장한다. 없으면(LookAtCanvas 의 사본) 페이지는 저장하지 못한다
 * @param opts.onTouched 사람이 페이지에 쓰거나 그렸다
 */
export async function renderCanvasIframe(iframe: HTMLIFrameElement, sessionId: string, html: string,
  opts: { look?: LookHook; saveFile?: (file: AppFile) => Promise<SaveOutcome>; onTouched?: () => void } = {}): Promise<void> {
  ensureHandshakeListener();
  const prev = channels.get(iframe);
  prev?.port?.close();
  prev?.host.teardown();
  const hostNonce = newNonce();
  // 링크 열기는 주지 않는다 — 주소에 읽은 데이터를 실으면 그것이 네트워크로 나가는 길이다.
  const answers = new PageAnswers();
  const host = new AppHostSession({
    nonce: hostNonce, frameWindow: () => iframe.contentWindow, context: () => {
      const { voiceKey } = getPersonalPrefs();
      return { ...readContext(getTheme(), iframe.clientWidth), voiceKey: voiceKey === NO_KEY ? '' : voiceKey };
    },
    onVoiceKey: pressedInApp,
    onResize: () => undefined, callUndeclared: async (name, args) => {
      const result = await callFromCanvas(sessionId, name, args);
      answers.add(name, args, result);
      return result;
    },
    saveFile: opts.saveFile, fileTypes: CANVAS_FILE_TYPES, keepContext: true,
  });
  const state: Channel = {
    nonce: newBridgeNonce(), port: null, pending: [], look: opts.look ?? null, onTouched: opts.onTouched, host, answers,
    control: { qids: new Set(), waiting: new Map() },
  };
  channels.set(iframe, state);
  const { withChartKit } = await import('./chartKit');
  const path = await handCanvasFrame(sessionId, prepareCanvasDocument(withChartKit(html), state.nonce));
  // 맡기는 사이 다시 그렸거나 비웠으면 이 주소는 버린다.
  if (channels.get(iframe) !== state) return;
  // allow-scripts 만 — 안에 도는 것은 에이전트가 쓴 임의의 JS 다. same-origin 을 주면 이 화면의 저장소·DOM 이 열린다.
  iframe.setAttribute('sandbox', 'allow-scripts');
  // display:none 직후 문서를 걸면 부모 layout commit 전에 새 문서가 시작돼 paint 를 놓치는 Blink 회귀 — 읽어서 commit 한다.
  void iframe.offsetHeight;
  iframe.removeAttribute('srcdoc');
  iframe.setAttribute('src', `${path}#${new URLSearchParams({ nonce: hostNonce, host: window.location.origin, lang: currentLang() })}`);
}

export function clearCanvasIframe(iframe: HTMLIFrameElement | null): void {
  if (!iframe) return;
  channels.get(iframe)?.port?.close();
  channels.get(iframe)?.host.teardown();
  channels.delete(iframe);
  iframe.removeAttribute('srcdoc');
  iframe.setAttribute('src', 'about:blank');
}

export function themeChangedInCanvas(iframe: HTMLIFrameElement, theme: Theme): void {
  channels.get(iframe)?.host.contextChanged({ theme });
}

/** 새 문서의 포트가 아직 안 붙었으면 붙을 때 보낸다. 그린 적 없는 iframe 이면 버린다. */
export function postToCanvasIframe(iframe: HTMLIFrameElement, msg: unknown): void {
  const state = channels.get(iframe);
  if (!state) return;
  if (state.port) state.port.postMessage(msg);
  else state.pending.push(msg);
}

/**
 * ControlCanvas — 떠 있는 문서에 입력을 시키고 그 답(`report-control-response`)을 기다린다. 시간 안에 답이 없거나 그 사이 문서가
 * 다시 그려지면 `{error}` 로 끝난다.
 */
export function controlCanvasIframe(iframe: HTMLIFrameElement, msg: { requestId: string } & Record<string, unknown>,
  ms: number): Promise<Reply> {
  const state = channels.get(iframe);
  if (!state || state.look) return Promise.resolve({ error: 'nothing-open' });
  return new Promise((resolve) => {
    const finish = (d: Reply) => {
      clearTimeout(timer);
      state.control.waiting.delete(msg.requestId);
      resolve(d);
    };
    const timer = setTimeout(() => finish({ error: 'timeout' }), ms);
    state.control.waiting.set(msg.requestId, finish);
    postToCanvasIframe(iframe, msg);
  });
}

/** 떠 있는 문서의 MCP Apps 호스트. 그린 적 없는 iframe 이면 null. */
export function canvasHost(iframe: HTMLIFrameElement): AppHostSession | null {
  return channels.get(iframe)?.host ?? null;
}

export function canvasAnswers(iframe: HTMLIFrameElement): PageAnswer[] {
  return channels.get(iframe)?.answers.all() ?? [];
}

/** 이 문서가 마지막으로 읽어 준 스냅샷의 qid. 문서를 다시 그렸으면 비어 있다. */
export function canvasIframeQids(iframe: HTMLIFrameElement): Set<string> {
  return channels.get(iframe)?.control.qids ?? new Set();
}

export function setCanvasIframeQids(iframe: HTMLIFrameElement, qids: Set<string>): void {
  const state = channels.get(iframe);
  if (state) state.control.qids = qids;
}

function ensureHandshakeListener() {
  if (handshakeListening) return;
  handshakeListening = true;
  window.addEventListener('message', (e) => {
    for (const { host } of channels.values()) {
      if (host.handleWindowMessage(e)) return;
    }
    const d = e.data as { type?: string; nonce?: string } | null;
    if (d?.type === FRAME_TOUCHED) {
      for (const [iframe, state] of channels) if (iframe.contentWindow === e.source) state.onTouched?.();
      return;
    }
    if (!d || d.type !== BRIDGE_HANDSHAKE_TYPE || !e.ports || !e.ports[0]) return;
    for (const [iframe, state] of channels) {
      if (iframe.contentWindow !== e.source) continue;
      // 이미 붙었거나 nonce 가 다르면 연달아 다시 그린 사이 늦게 온 옛 문서의 포트다.
      if (!state.port && d.nonce === state.nonce) attachPort(state, e.ports[0]);
      return;
    }
  });
}

function attachPort(state: Channel, port: MessagePort) {
  state.port = port;
  port.onmessage = (ev) => handlePortMessage(state, ev.data as Reply | null);
  const pending = state.pending;
  state.pending = [];
  for (const msg of pending) port.postMessage(msg);
}

function handlePortMessage(state: Channel, d: Reply | null) {
  if (!d) return;
  if (d.type === 'report-look-response') {
    state.look?.onResponse?.(d);
    return;
  }
  if (d.type === 'report-control-response' && typeof d.requestId === 'string') {
    state.control.waiting.get(d.requestId)?.(d);
  }
}
