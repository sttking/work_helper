// src/vendor 에 복사해 둔 web_quvi 의 ES 모듈 중 화면이 그대로 읽는 것 — 타입만 여기서 밝힌다.
declare module '@vendor/chat-js/chat/icons.js' {
  export const ICONS: Record<string, string>;
}
declare module '@vendor/lucide/icons.js' {
  export const LUCIDE: Record<string, string>;
}
declare module '@vendor/shared-js/canvas-bridge.js' {
  export const BRIDGE_HANDSHAKE_TYPE: string;
  export function newBridgeNonce(): string;
  export function injectBridge(html: string, nonce: string): string;
  export function injectAtHeadStart(html: string, snippet: string): string;
  export function injectAtDocumentStart(html: string, snippet: string): string;
}
declare module '@vendor/chat-js/chat/report-layout-collector.js' {
  export const REPORT_LAYOUT_COLLECTOR_SCRIPT: string;
}
declare module '@vendor/chat-js/chat/report-look.js' {
  export const REPORT_LOOK_SCRIPT: string;
  export const LookSummary: {
    cut(text: unknown, max: number): string;
    fold(entries: unknown[], textMax: number): Record<string, unknown>[];
    // eslint-disable-next-line @typescript-eslint/no-explicit-any -- the shape is web_quvi's, read field by field by its tests
    summarize(raw: unknown, limits: Record<string, number>): Record<string, any>;
  };
}
declare module '@vendor/chat-js/chat/report-control.js' {
  export const REPORT_CONTROL_SCRIPT: string;
  export const ControlSummary: {
    // eslint-disable-next-line @typescript-eslint/no-explicit-any -- the shape is web_quvi's, read field by field by its tests
    summarize(raw: unknown, limits: Record<string, number>): { control: Record<string, any>; qids: Set<string> };
  };
}
