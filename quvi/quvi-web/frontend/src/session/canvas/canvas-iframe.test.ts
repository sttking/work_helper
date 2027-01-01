import { injectAtHeadStart } from '@vendor/shared-js/canvas-bridge.js';
import GUARD from '@vendor/shared-js/report-webrtc-guard.js?raw';
import { afterEach, describe, expect, test, vi } from 'vitest';
import { clearCanvasIframe, prepareCanvasDocument, renderCanvasIframe } from './canvas-iframe';

const POLICY = '<meta http-equiv="Content-Security-Policy"';

// Purpose: invariant — a Canvas page reaches nothing of the network: the policy (connect-src 'none') comes before anything the
// page wrote, even a script ahead of <head> or a <head> inside a comment, and a leading <!DOCTYPE> stays first.
// Ported from web_quvi report-csp-first.test.mjs.
describe('policy first', () => {
  for (const [name, html] of [
    ['a script before head', '<html><script>window.ws=new WebSocket("wss://x")</script><head></head><body></body></html>'],
    ['<head> inside a comment', '<html><!-- <head> --><head></head><body><script>x()</script></body></html>'],
    ['no head', '<html><body><script>x()</script></body></html>'],
  ]) {
    test(`${name} — the policy precedes every script and comment`, () => {
      const doc = prepareCanvasDocument(html, 'n1');
      expect(doc.startsWith(POLICY)).toBe(true);
      expect(doc).toContain("connect-src 'none'");
    });
  }

  // Rule: QAP-C44
  test('what is put ahead of a page without a head stays whole', () => {
    const doc = prepareCanvasDocument('<!doctype html><meta charset="utf-8"><body><p>a page</p>', 'n1');
    const scripts = [...doc.matchAll(/<script>([\s\S]*?)<\/script>/g)].map((m) => m[1]!);
    expect(scripts.some((s) => s.includes('quviPageFiles'))).toBe(true);
    scripts.forEach((s) => expect(() => new Function(s)).not.toThrow());
  });

  test('<!DOCTYPE> stays first and the policy stands right after it', () => {
    expect(prepareCanvasDocument('<!DOCTYPE html><html><head></head><body></body></html>', 'n1').startsWith(`<!DOCTYPE html>${POLICY}`)).toBe(true);
  });

  test('the bridge, then the measurers, stand ahead of the page own scripts so its errors are counted too', () => {
    const doc = prepareCanvasDocument('<html><head><script>page()</script></head></html>', 'n1');
    const bridge = doc.indexOf('__qvBridge={');
    const look = doc.indexOf("'report-look-response'");
    const control = doc.indexOf("'report-control-response'");
    expect(bridge).toBeGreaterThan(0);
    expect(look).toBeGreaterThan(bridge);
    expect(control).toBeGreaterThan(bridge);
    expect(doc.indexOf('page()')).toBeGreaterThan(Math.max(look, control));
  });
});

// incident — 2026-10-15: a report with <header> and no <head> drew no data; the injection took <header> for <head> and put the
// bridge inside body, behind the page scripts. Ported from web_quvi report-head-inject.test.mjs.
describe('head injection', () => {
  const S = '<script>x</script>';

  test('with no head and only <header>, it goes at the front of the document', () => {
    const html = '<!DOCTYPE html><html><body><header>title</header></body></html>';
    expect(injectAtHeadStart(html, S)).toBe(S + html);
  });

  test('with a head, it goes right after the head open tag even with <header> ahead', () => {
    const html = '<html><head lang="ko"></head><body><header>a</header></body></html>';
    expect(injectAtHeadStart(html, S)).toBe('<html><head lang="ko">' + S + '</head><body><header>a</header></body></html>');
  });

  test('takes <HEAD> with no attributes', () => {
    expect(injectAtHeadStart('<HEAD></HEAD><header></header>', S)).toBe('<HEAD>' + S + '</HEAD><header></header>');
  });
});

// Purpose: invariant — the WebRTC guard (WebRTC is blocked by no CSP directive) stands right after the policy, ahead of any script
// the page wrote, and a declarative shadow root in the page becomes a plain template the guard can see into.
// Ported from web_quvi report-webrtc-guard-first.test.mjs.
describe('WebRTC guard', () => {
  test('stands right after the policy, ahead of every page script', () => {
    const doc = prepareCanvasDocument('<!DOCTYPE html><html><script>a()</script><head></head><body><script>b()</script></body></html>', 'n1');
    const policyEnd = doc.indexOf('>', doc.indexOf(POLICY)) + 1;
    expect(doc.startsWith(`<script>${GUARD}</script>`, policyEnd)).toBe(true);
    expect(doc.indexOf('a()')).toBeGreaterThan(policyEnd + GUARD.length);
  });

  test('a declarative shadow root in the page becomes a plain template', () => {
    const doc = prepareCanvasDocument('<html><body><div><template shadowRootMode="closed"><p>x</p></template></div></body></html>', 'n1');
    expect(doc.replace(GUARD, '')).not.toMatch(/\sshadowrootmode=/i);
    expect(doc).toMatch(/data-shadowrootmode="closed"/);
  });

  test('the DNS prefetch off meta comes before any page script', () => {
    const doc = prepareCanvasDocument('<html><script>a()</script><head></head><body></body></html>', 'n1');
    const meta = '<meta http-equiv="x-dns-prefetch-control" content="off">';
    expect(doc.indexOf(meta)).toBeGreaterThan(-1);
    expect(doc.indexOf(meta)).toBeLessThan(doc.indexOf('a()'));
  });
});

// Purpose: invariant — a page reaches its host through one port: the product's host file stands ahead of the page's own scripts, and a
// page that already carries one (a saved app opened again) gets no second, which would take the port from the first. Rule: QAP-I17
describe('the host a page asks', () => {
  test('stands after the policy and before the page own scripts', () => {
    const doc = prepareCanvasDocument('<html><head><script>page()</script></head></html>', 'n1');
    expect(doc.indexOf("type: 'qp-port'")).toBeGreaterThan(doc.indexOf(POLICY));
    expect(doc.indexOf("type: 'qp-port'")).toBeLessThan(doc.indexOf('page()'));
  });

  test('is not added to a page that brings its own', () => {
    const doc = prepareCanvasDocument("<html><head><script>parent.postMessage({ type: 'qp-port' }, h, [p])</script></head></html>", 'n1');
    expect(doc.match(/'qp-port'/g)).toHaveLength(1);
  });
});

// Purpose: invariant — every page drawn in the Canvas, the hidden copy of a look included, carries Chart.js and the chart kit ahead of
// its own scripts, and the kit's words are in the console's language, which the frame's address carries. Rule: CR-I31
describe('the chart kit', () => {
  const lang = document.documentElement.lang;
  afterEach(() => {
    document.documentElement.lang = lang;
    vi.unstubAllGlobals();
  });

  test('stands after the policy and before the page own scripts, with the language in the address', async () => {
    let sent = '';
    vi.stubGlobal('fetch', vi.fn(async (_: string, init?: RequestInit) => {
      sent = String(init?.body);
      return Response.json({ path: '/api/canvas-frames/tok1' });
    }));
    document.documentElement.lang = 'ko';
    const iframe = document.createElement('iframe');
    await renderCanvasIframe(iframe, 'c1', '<html><head><script>quvi.chart.kpi(el, {})</script></head><body></body></html>',
      { look: { onResponse: null } });

    const at = [POLICY, 'Chart.js v', 'window.__qvKitWords = ', '{ chart: chart, format: format }', 'quvi.chart.kpi(el, {})']
      .map((mark) => sent.indexOf(mark));
    expect(at[0]).toBeGreaterThan(-1);
    expect(at).toEqual([...at].sort((a, b) => a - b));
    expect(new URLSearchParams(iframe.getAttribute('src')?.split('#')[1]).get('lang')).toBe('ko');
    clearCanvasIframe(iframe);
  });
});
