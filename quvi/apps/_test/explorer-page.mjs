// The globals the explorer reads by bare name, as web_quvi's explorer tests set them, and the page's markup. Messages come
// back as their keys (with the arguments after `|`), so a test reads which sentence was drawn, not its wording.
import { MiniDocument } from './mini-dom.mjs';
import { host } from './fake-host.mjs';

export const EXPLORER_MARKUP = '<div id="sl-content"><div id="slTabs"></div><input id="slNavSearch"><div id="slNavKind"></div>'
    + '<div id="slNavList"></div><div id="slDetail"><div id="slDetailInner"></div></div></div>';

/** Puts a page with `markup` up, connects the fake host and returns the document. */
export async function explorerPage(markup = EXPLORER_MARKUP, t = (key, ...args) => [key, ...args].join('|')) {
    const doc = new MiniDocument();
    doc.readyState = 'complete';
    globalThis.document = doc;
    globalThis.window = globalThis;
    window.addEventListener = () => {};
    globalThis.I18n = { t };
    globalThis.DOMUtils = {
        escapeHtml: s => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;')
    };
    globalThis.SemanticUtils = { showAlert() {} };
    globalThis.InfoTip = { html: () => '' };
    doc.body.innerHTML = markup;
    await host.connect();
    return doc;
}
