// The Slow Log screen on the test DOM, as web_quvi's slow-log tests stood it up: the screen's markup from index.html, messages
// that read as their keys (the tests compare keys), the app's own escape, clip, loading and server clock, the fake host, and the
// frame address. Each test file gets one screen — the module keeps its state, as the page did.
import { readFileSync } from 'node:fs';
import { MiniDocument } from './mini-dom.mjs';
import { host } from './fake-host.mjs';
import '../admin/shared/escape.js';

export const toasts = [];

/** The `slow-log-content` root of index.html, as the screen's markup. */
export function slowLogMarkup() {
    const html = readFileSync(new URL('../admin/index.html', import.meta.url), 'utf8');
    const start = html.indexOf('<div id="slow-log-content"');
    // 뿌리의 짝인 닫는 div 까지 — 여는·닫는 div 를 세어 찾는다.
    const tag = /<div\b|<\/div>/g;
    tag.lastIndex = start;
    let depth = 0;
    for (let m; (m = tag.exec(html));) {
        depth += m[0] === '</div>' ? -1 : 1;
        if (depth === 0) return html.slice(start, tag.lastIndex).replace(' app-screen" hidden>', ' app-screen">');
    }
    throw new Error('slow-log-content is not closed in index.html');
}

/**
 * Puts the Slow Log screen up at `address` with `roles`, connects the fake host, mounts the screen and returns the document and
 * the screen module (not yet opened).
 */
export async function slowLogPage(address = '/admin/trace/slow-log', { roles = ['SYSTEM_ADMIN'] } = {}) {
    const doc = new MiniDocument();
    doc.readyState = 'complete';
    globalThis.document = doc;
    globalThis.window = globalThis;
    window.addEventListener = () => {};
    globalThis.SemanticUtils = { showAlert: (text, type) => { toasts.push(type); } };
    globalThis.I18n = { t: key => key, has: () => true, lang: 'en' };
    globalThis.InfoTip = { html: text => `<span class="info-tip"><span class="info-tip__pop">${text}</span></span>` };
    await import('../admin/shared/dom-utils.js');
    await import('../admin/shared/server-time.js');
    await import('../admin/shared/loading.js');
    await import('../admin/shared/clip.js');
    const { useRoles } = await import('../admin/core/roles.js');
    useRoles(roles);
    doc.body.innerHTML = slowLogMarkup();
    const { frameHistory } = await import('../admin/core/frame-history.js');
    frameHistory.replaceState(null, '', address);
    await host.connect();
    const { SlowLog } = await import('../admin/observability/slow-log.js');
    SlowLog.mount();
    return { doc, SlowLog };
}

/** A few turns of the event loop — enough for a host answer to reach the screen and the screen to draw. */
export async function settle() {
    for (let i = 0; i < 10; i++) await new Promise(r => setTimeout(r, 0));
}
