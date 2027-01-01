// The globals the operations screens (Analysis Evidence, Universe, DB Source, MCP Event …) read by bare name, as web_quvi's
// screen tests set them, and the page's markup cut out of the app's index.html. Messages come back as their keys with the arguments after a space — the way the web_quvi
// tests read them — so a test reads which sentence was drawn, not its wording.
import fs from 'node:fs';
import { MiniDocument } from './mini-dom.mjs';
import { host } from './fake-host.mjs';
import '../admin/shared/escape.js';

const INDEX = fs.readFileSync(new URL('../admin/index.html', import.meta.url), 'utf8');

/** The markup of one screen root (`id`) as index.html has it — up to the next screen's opening comment. */
export function screenMarkup(id) {
    const start = INDEX.indexOf(`<div id="${id}"`);
    if (start < 0) throw new Error('no screen ' + id);
    const rest = INDEX.slice(start);
    const next = rest.search(/\n\s*<!-- web_quvi [a-z-]+\/[a-z-]+\.html|\n\s*<\/body>/);
    return next < 0 ? rest : rest.slice(0, next);
}

/** Puts `markup` up as the page, connects the fake host and returns the document. The frame address is `address`. */
export async function curationPage(markup, address = '') {
    const doc = new MiniDocument();
    doc.readyState = 'complete';
    globalThis.document = doc;
    globalThis.window = globalThis;
    window.addEventListener = () => {};
    globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' '), has: () => false };
    globalThis.DOMUtils = {
        escapeHtml: s => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;')
    };
    globalThis.SemanticUtils = { showAlert() {} };
    globalThis.InfoTip = { html: text => `<span class="info-tip">${text}</span>` };
    globalThis.CSS = { escape: s => String(s) };
    doc.body.innerHTML = markup;
    // MiniDocument 의 select 는 options 를 갖지 않는다.
    doc.querySelectorAll('select').forEach(s => { s.options = s.querySelectorAll('option'); });
    const { frameHistory } = await import('../admin/core/frame-history.js');
    frameHistory.replaceState(null, '', address);
    await host.connect();
    return doc;
}
