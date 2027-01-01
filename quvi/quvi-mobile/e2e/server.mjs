// A stand-in for quring with the seams the shell meets: a page that finds no sign-in, `/native/login` in the browser, the
// one-time code and its verifier, the cookie as the server sets it (HttpOnly, for /api, no lifetime), the console's content
// policy, a file saved through a blob address, and the phone's notification link. What happened is read back at /events.
import { createHash, randomBytes } from "node:crypto";
import { createServer } from "node:http";

export const FILE = Buffer.alloc(1_000_003, "quring,");

const CSP = "default-src 'self'; script-src 'self'; connect-src 'self'; style-src 'self' 'unsafe-inline'";

const APP_JS = `
const said = (what, more) => fetch('/said', { method: 'POST', body: JSON.stringify({ what, ...more }) });
const at = location.pathname;
fetch('/api/me').then(async (r) => {
  if (r.status === 401) { location.assign('/login?returnTo=' + encodeURIComponent('/session/1')); return; }
  document.getElementById('state').textContent = 'SIGNED IN';
  await said('signedIn', { at });
  if (at !== '/session/1' || sessionStorage.saved) return;
  sessionStorage.saved = '1';
  const url = URL.createObjectURL(await (await fetch('/api/file')).blob());
  const a = document.createElement('a');
  a.href = url; a.download = 'quring-smoke.csv'; a.click();
  setTimeout(() => URL.revokeObjectURL(url), 0);
});
// By a press, as a person goes to another conversation: Chromium's back passes over an entry a page adds by itself.
document.getElementById('move').addEventListener('click', () => { history.pushState(null, '', '/session/2'); said('moved'); });
addEventListener('popstate', () => said('wentBack', { at: location.pathname }));
const before = innerHeight;
addEventListener('resize', () => setTimeout(() => said('keyboard', { before, after: innerHeight, box: document.getElementById('box').getBoundingClientRect().bottom }), 1500));
`;

const PAGE = `<!doctype html><html data-theme="light" style="--fill-ground: #ffffff"><meta name="viewport" content="width=device-width, initial-scale=1">
<body style="display:flex;flex-direction:column;height:100dvh;margin:0"><p id="state" style="flex:1">WAITING</p>
<button id="move" style="height:80px">MOVE ON</button>
<input id="box" aria-label="MESSAGE BOX" style="height:60px"><script src="/app.js"></script></body></html>`;

const events = [];
const codes = new Map();
const sessions = new Set();
let away = false;
// The phone's link. A key given to this script is one already registered. The news not yet answered for, as the server keeps it.
let phoneKey = process.argv[2] ?? null;
let link = null;
let linksRefused = false;
const news = new Map();

function frame(op, data) { return Buffer.concat([Buffer.from([0x80 | op, data.length]), data]); }
const send = (m) => link?.write(frame(1, Buffer.from(JSON.stringify(m))));
const sendNews = () => { for (const [id, n] of news) send({ type: "notice", id, ...n }); };
const cut = (code) => { const b = Buffer.alloc(2); b.writeUInt16BE(code); link?.write(frame(8, b)); };

// What the walk does to the phone. `twice` is a server that did not get the phone's answer.
function phone(u) {
  const q = u.searchParams;
  if (u.pathname === "/phone/ring") {
    const n = { kind: q.get("kind"), path: q.get("path") };
    news.set(q.get("id"), n);
    for (let i = 0; i < (q.has("twice") ? 2 : 1); i++) send({ type: "notice", id: q.get("id"), ...n });
  }
  if (u.pathname === "/phone/refuse") linksRefused = q.get("on") === "1";
  if (u.pathname === "/phone/cut") cut(Number(q.get("code")));
  if (u.pathname === "/phone/drop") link?.destroy();
}

function linked(req, socket) {
  const u = new URL(req.url, "http://localhost:8080");
  const good = phoneKey !== null && req.headers.authorization === `Bearer ${phoneKey}`;
  if (u.pathname !== "/native/phone" || away || linksRefused || !good) {
    events.push({ what: "linkRefused", good });
    socket.end(`HTTP/1.1 ${away || linksRefused || good ? "503 Away" : "401 Unauthorized"}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n`);
    return;
  }
  const accept = createHash("sha1").update(`${req.headers["sec-websocket-key"]}258EAFA5-E914-47DA-95CA-C5AB0DC85B11`).digest("base64");
  socket.write(`HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${accept}\r\n\r\n`);
  link = socket;
  events.push({ what: "linked", every: u.searchParams.get("every") });
  sendNews();
  let rest = Buffer.alloc(0);
  socket.on("data", (d) => {
    rest = Buffer.concat([rest, d]);
    while (rest.length >= 6) {
      let size = rest[1] & 0x7f, at = 2;
      if (size === 126) { size = rest.readUInt16BE(2); at = 4; }
      if (rest.length < at + 4 + size) return;
      const mask = rest.subarray(at, at + 4);
      const text = Buffer.from(rest.subarray(at + 4, at + 4 + size).map((b, i) => b ^ mask[i % 4]));
      const op = rest[0] & 15;
      rest = rest.subarray(at + 4 + size);
      if (op === 8) { socket.end(frame(8, text)); return; }
      if (op !== 1) continue;
      const m = JSON.parse(text.toString());
      if (m.type === "received") { news.delete(m.id); events.push({ what: "received", id: m.id, outcome: m.outcome }); }
      if (m.type === "beat") events.push({ what: "beat" });
    }
  });
  const gone = () => { if (link === socket) { link = null; events.push({ what: "unlinked" }); } };
  socket.on("close", gone);
  socket.on("error", gone);
}

const body = async (req) => { let s = ""; for await (const c of req) s += c; return s; };

createServer(async (req, res) => {
  const u = new URL(req.url, "http://localhost:8080");
  const app = /quring-mobile\//.test(req.headers["user-agent"] ?? "");
  const answer = (status, type, text, headers = {}) => { res.writeHead(status, { "Content-Type": type, "Content-Security-Policy": CSP, "Cache-Control": "no-store", "Connection": "close", ...headers }); res.end(text); };
  if (u.pathname === "/events") return answer(200, "application/json", JSON.stringify(events));
  if (u.pathname === "/away") { away = u.searchParams.get("on") === "1"; return answer(200, "text/plain", String(away)); }
  if (u.pathname.startsWith("/phone/")) { phone(u); return answer(200, "text/plain", ""); }
  if (away) { events.push({ what: "refused503" }); return answer(503, "text/html", "updating"); }
  if (u.pathname === "/app.js") return answer(200, "text/javascript", APP_JS);
  if (u.pathname === "/said") { events.push(JSON.parse(await body(req))); return answer(200, "text/plain", ""); }
  if (u.pathname === "/native/login") {
    const code = randomBytes(24).toString("base64url");
    const state = u.searchParams.get("state");
    const good = u.searchParams.get("client") === "desktop" && /^[A-Za-z0-9_-]{16,128}$/.test(state ?? "") && /^[A-Za-z0-9_-]{43}$/.test(u.searchParams.get("challenge") ?? "");
    events.push({ what: "loginPage", inApp: app, good });
    codes.set(code, u.searchParams.get("challenge"));
    return answer(200, "text/html", `<meta name="viewport" content="width=device-width"><a style="display:block;padding:200px 0;font-size:40px;text-align:center" href="quring://auth?code=${code}&state=${state}">OPEN THE APP</a>`);
  }
  if (u.pathname === "/native/session" && req.method === "POST") {
    const { code, verifier } = JSON.parse(await body(req));
    const ok = codes.get(code) === createHash("sha256").update(String(verifier)).digest("base64url") && [undefined, "http://localhost:8080"].includes(req.headers.origin);
    codes.delete(code);
    events.push({ what: "traded", ok });
    if (!ok) return answer(400, "application/json", "{}");
    const id = randomBytes(16).toString("hex");
    sessions.add(id);
    return answer(200, "application/json", "{\"ok\":true}", { "Set-Cookie": `quvi_login=${id}; Path=/api; HttpOnly; SameSite=Lax` });
  }
  if (u.pathname.startsWith("/api/")) {
    const id = /quvi_login=([0-9a-f]+)/.exec(req.headers.cookie ?? "")?.[1];
    if (!sessions.has(id)) return answer(401, "application/json", "{}");
    if (u.pathname === "/api/auth/phone" && req.method === "POST") {
      const p = JSON.parse(await body(req));
      events.push({ what: "registered", platform: p.platform, canShow: p.canShow, sameKey: p.key === phoneKey });
      phoneKey = p.key;
      return answer(200, "application/json", "{}");
    }
    return u.pathname === "/api/file" ? answer(200, "text/csv", FILE) : answer(200, "application/json", "{}");
  }
  if (u.pathname === "/login") events.push({ what: "loginInApp" });
  return answer(200, "text/html", PAGE);
}).on("upgrade", linked).listen(8080);
