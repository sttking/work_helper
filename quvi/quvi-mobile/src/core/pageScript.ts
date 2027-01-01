// What the shell runs inside the server's page, and what the page's side sends back. Hermes keeps no function source, so the
// script is text; test/pageScript.test.ts runs it.
import { type Piece, PIECE_BYTES } from "./incoming";

export type PageMessage =
  | { t: "ready" }
  | { t: "look"; dark: boolean; ground: string | null; lang: string }
  | ({ t: "piece" } & Piece)
  | { t: "fileFailed"; id: string; name: string }
  | { t: "session"; state: string; ok: boolean; status: number }
  /** Whether the server took this phone. `none`: it is from before notifications. */
  | { t: "phone"; took: "yes" | "none"; user: string | null }
  /** Whether ending the app now would lose something written and not sent or saved. A page that cannot tell holds some. */
  | { t: "held"; held: boolean };

const HELD_AGAIN_MS = 30_000;

/**
 * Runs before the page's own scripts, on the server's pages only. `key` is this run's secret between the script and the app: a
 * frame inside the page also reaches the message channel, and does not know it.
 *
 * Saving a file: the console makes a `blob:` address and clicks a link that is not in the document. Android's web view cannot
 * download such an address, and the console's content policy forbids reading one back — so the blob is kept as its address is
 * made, and the click hands its bytes to the app.
 */
export function pageScript(server: string, key: string): string {
  return `
if (window.location.origin !== ${JSON.stringify(server)} || window.top !== window || window.__quringShell) return true;
var key = ${JSON.stringify(key)};
var send = function (m) { m.key = key; window.ReactNativeWebView.postMessage(JSON.stringify(m)); };
var blobs = new Map();
var makeUrl = URL.createObjectURL.bind(URL);
var dropUrl = URL.revokeObjectURL.bind(URL);
URL.createObjectURL = function (o) { var u = makeUrl(o); if (o instanceof Blob) blobs.set(u, o); return u; };
URL.revokeObjectURL = function (u) { blobs.delete(u); dropUrl(u); };
var holds = null;
var askAgain = 0;
var waiting = {};
var files = 0;
var piece = function (blob, id, name, seq, pieces) {
  var r = new FileReader();
  r.onerror = function () { delete waiting[id]; send({ t: 'fileFailed', id: id, name: name }); };
  r.onload = function () {
    var s = String(r.result);
    waiting[id] = function () { piece(blob, id, name, seq + 1, pieces); };
    if (seq + 1 >= pieces) delete waiting[id];
    send({ t: 'piece', id: id, name: name, mime: blob.type, seq: seq, pieces: pieces, data: s.slice(s.indexOf(',') + 1) });
  };
  r.readAsDataURL(blob.slice(seq * ${PIECE_BYTES}, (seq + 1) * ${PIECE_BYTES}));
};
var save = function (a) {
  if (!a.hasAttribute('download') || a.href.indexOf('blob:') !== 0) return false;
  var blob = blobs.get(a.href);
  if (!blob) return false;
  piece(blob, 'f' + (++files), a.download || 'download', 0, Math.max(1, Math.ceil(blob.size / ${PIECE_BYTES})));
  return true;
};
var click = HTMLAnchorElement.prototype.click;
HTMLAnchorElement.prototype.click = function () { if (!save(this)) click.call(this); };
document.addEventListener('click', function (e) {
  var a = e.target && e.target.closest ? e.target.closest('a[download]') : null;
  if (a && save(a)) e.preventDefault();
}, true);
Object.defineProperty(window, '__quringShell', { value: Object.freeze({
  next: function (k, id) { if (k === key && waiting[id]) waiting[id](); },
  session: function (k, state, code, verifier) {
    if (k !== key) return;
    fetch('/native/session', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ code: code, verifier: verifier }) })
      .then(function (r) { send({ t: 'session', state: state, ok: r.ok, status: r.status }); },
        function () { send({ t: 'session', state: state, ok: false, status: 0 }); });
  },
  phone: function (k, body) {
    if (k !== key) return;
    fetch('/api/auth/phone', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: body })
      // Signed out or away: nothing is known, so nothing is said.
      .then(function (r) {
        if (!r.ok) { if (r.status === 404) send({ t: 'phone', took: 'none' }); return; }
        return r.json().catch(function () { return {}; }).then(function (a) { send({ t: 'phone', took: 'yes', user: a && a.user }); });
      })
      .catch(function () {});
  },
  // The page gives what answers whether it holds text not sent or saved (quring-web's desktop/unsent.ts).
  unsent: function (ask) { if (typeof ask === 'function') holds = ask; },
  held: function (k, again) {
    if (k !== key) return;
    clearInterval(askAgain);
    var tell = function () {
      var h = true;
      try { h = holds === null || holds() !== false; } catch (e) {}
      send({ t: 'held', held: h });
      return h;
    };
    // An upload may end while the person is elsewhere.
    if (tell() && again) askAgain = setInterval(function () { if (!tell()) clearInterval(askAgain); }, ${HELD_AGAIN_MS});
  }
}) });
var look = function () {
  var root = document.documentElement;
  send({ t: 'look', dark: root.dataset.theme === 'dark', ground: getComputedStyle(root).getPropertyValue('--fill-ground').trim() || null, lang: root.lang });
};
var watch = function () {
  new MutationObserver(look).observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme', 'data-palette', 'lang'] });
  look();
};
if (document.readyState === 'complete') watch(); else window.addEventListener('load', watch);
send({ t: 'ready' });
return true;
`;
}

/** Trades the code inside the page, so that the session cookie is set in the web view's own store and never passes through the app. */
export function sessionCall(key: string, state: string, code: string, verifier: string): string {
  return `window.__quringShell && window.__quringShell.session(${[key, state, code, verifier].map((s) => JSON.stringify(s)).join(", ")}); true;`;
}

/** Registers the phone inside the page, whose sign-in cookie the app never sees. */
export function phoneCall(key: string, phone: { key: string; name: string; canShow: boolean }): string {
  return `window.__quringShell && window.__quringShell.phone(${JSON.stringify(key)}, ${JSON.stringify(JSON.stringify({ platform: "android", ...phone }))}); true;`;
}

/** Asks the page what it holds. `again`: until it holds nothing, for an app that has gone behind another. */
export function heldCall(key: string, again: boolean): string {
  return `window.__quringShell && window.__quringShell.held(${JSON.stringify(key)}, ${again}); true;`;
}

export function nextPieceCall(key: string, id: string): string {
  return `window.__quringShell && window.__quringShell.next(${JSON.stringify(key)}, ${JSON.stringify(id)}); true;`;
}

export function goCall(path: string): string {
  return `window.location.replace(${JSON.stringify(path)}); true;`;
}

/** Leaves the page the person was on behind it, for the back button. */
export function openCall(path: string): string {
  return `if (window.location.pathname !== ${JSON.stringify(path)}) window.location.assign(${JSON.stringify(path)}); true;`;
}

const COLOUR = /^(#[0-9a-f]{3,8}|rgba?\([0-9., %/]+\))$/i;

/** A message of this run's script, or null for anything else. */
export function readMessage(raw: string, key: string): PageMessage | null {
  let m: Record<string, unknown>;
  try {
    m = JSON.parse(raw) as Record<string, unknown>;
  } catch {
    return null;
  }
  if (m === null || typeof m !== "object" || m.key !== key) return null;
  const str = (v: unknown) => (typeof v === "string" ? v : "");
  const int = (v: unknown) => (Number.isSafeInteger(v) ? (v as number) : -1);
  switch (m.t) {
    case "ready":
      return { t: "ready" };
    case "look":
      return { t: "look", dark: m.dark === true, ground: COLOUR.test(str(m.ground)) ? str(m.ground) : null, lang: str(m.lang) };
    case "piece":
      return { t: "piece", id: str(m.id), name: str(m.name), mime: str(m.mime), seq: int(m.seq), pieces: int(m.pieces), data: str(m.data) };
    case "fileFailed":
      return { t: "fileFailed", id: str(m.id), name: str(m.name) };
    case "session":
      return { t: "session", state: str(m.state), ok: m.ok === true, status: int(m.status) };
    case "phone":
      return m.took === "yes" || m.took === "none" ? { t: "phone", took: m.took, user: str(m.user) || null } : null;
    case "held":
      return { t: "held", held: m.held !== false };
    default:
      return null;
  }
}
