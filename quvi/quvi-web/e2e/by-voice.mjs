// The console in a real browser with a microphone of its own, over a stand-in agent, an app and a Canvas page of made-up figures and a
// stand-in voice, which calls the tools a check asks for. No check itself: reload.mjs, find.mjs, download.mjs and press.mjs work it.
//
// Whatever Playwright runs in a page counts as a press there. So after a reload nothing is run in it before the page itself has said how
// its sound stands.
import { mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';
import { spokenWav } from './microphone.mjs';
import { socketOf } from './socket.mjs';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
export const out = process.env.OUT ?? '/tmp/quring-web-by-voice';
mkdirSync(out, { recursive: true });

const HASH = 'a'.repeat(64);
const APP = { id: 'sales', name: '분기 매출 현황', icon: 'chart', rail: 'main', bundleHash: HASH, group: 'mine', starred: true, place: 'pinned', pinned: true, editable: true };
const sheet = '<style>body{margin:0;padding:28px 36px;font:16px sans-serif;color:#222;background:#fff}td,th{padding:10px 22px;border-bottom:1px solid #ddd;text-align:right}</style>'
  + '<h1>분기 매출 현황 (지어낸 숫자)</h1><table><tr><th>분기</th><th>매출</th></tr><tr><td>1분기</td><td>62억</td></tr><tr><td>2분기</td><td>74억</td></tr><tr><td>3분기</td><td>58억</td></tr></table>';
// As the kit does (apps/_kit/draft-host.js): only the voice's key is told to the console.
// Longer than any screen, and slow to scroll by its own wish.
const TALL = '<style>html{scroll-behavior:smooth}</style><div style="height:4000px"></div><p id="end">끝</p>';
const finder = readFileSync(new URL('../src/main/resources/apps-reader/finder.js', import.meta.url), 'utf8');
const appPage = `<!doctype html><meta charset="utf-8"><script>${finder}</script>${sheet}<input id="q" placeholder="찾기"><script>
const p = new URLSearchParams(location.hash.slice(1)); const c = new MessageChannel(); let key = null;
parent.postMessage({ type: 'qp-port', nonce: p.get('nonce') }, p.get('host'), [c.port2]);
const send = (m) => c.port1.postMessage({ jsonrpc: '2.0', ...m });
c.port1.onmessage = (e) => { if (e.data.id === 1) { key = e.data.result.hostContext.voiceKey; send({ method: 'ui/notifications/initialized' }); } };
send({ id: 1, method: 'ui/initialize', params: {} });
for (const type of ['keydown', 'keyup']) addEventListener(type, (e) => {
  if (key === 'Ctrl+Shift+Space' && e.isTrusted && e.code === 'Space' && (type === 'keyup' || (e.ctrlKey && e.shiftKey))) {
    e.preventDefault(); send({ method: 'quvi/notifications/voice-key', params: { down: type === 'keydown' } });
  }
}, true);
</script>`;

const now = Date.now();
const session = { id: 's1', title: '기본 채팅', state: 'idle', defaultChat: true, createdAt: now, updatedAt: now, members: [] };
const TURNS = 60;
const events = [
  ...Array.from({ length: TURNS }, (_, i) => [
    { type: 'workflow.started', workflowId: `t${i}` },
    { type: 'message.completed', workflowId: `t${i}`, message: { type: 'userMessage', id: `tu${i}`, text: `${i}번 질문입니다`, at: now - (TURNS - i) * 60_000 } },
    { type: 'message.completed', workflowId: `t${i}`, message: { type: 'agentMessage', id: `ta${i}`, phase: 'final', text: i === 20 ? '지역별 표입니다.\n\n| 지역 | 매출 |\n|---|---|\n| 동부 | 31억 |\n| 서부 | 27억 |' : i === 40 ? '인원 표입니다.\n\n| 부서 | 인원 |\n|---|---|\n| 영업 | 12 |' : `${i}번 답입니다.\n\n두 줄로 적습니다.`, at: now - (TURNS - i) * 60_000 } },
    { type: 'workflow.completed', workflowId: `t${i}`, status: 'completed' },
  ]).flat(),
  { type: 'workflow.started', workflowId: 'w0' },
  { type: 'message.completed', workflowId: 'w0', message: { type: 'userMessage', id: 'u0', text: '분기 매출을 캔버스에 띄워 줘', at: now } },
  { type: 'node.completed', workflowId: 'w0', node: { type: 'canvas', id: 'cv0', name: 'outputs/매출.html' } },
  { type: 'message.completed', workflowId: 'w0', message: { type: 'agentMessage', id: 'a0', phase: 'final', text: '매출 표를 캔버스로 보냈습니다.', at: now } },
  { type: 'workflow.completed', workflowId: 'w0', status: 'completed' },
  { type: 'session.updated', state: 'idle' },
];
const answers = {
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { id: 'user1', name: 'user1', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/settings': { settings: {}, applied: { language: 'ko', theme: process.env.THEME ?? 'light', timeDisplay: 'absolute', clock: '24h', defaultChat: 'on', startAppView: 'normal', voiceKey: 'Ctrl+Shift+Space' } },
  '/api/auth/account': { loginId: 'user1', name: 'user1', adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/apps/rail': { items: [APP] },
  '/api/apps/sales': APP,
  '/api/apps': { items: [APP, { ...APP, id: 'stock', name: '재고 현황', starred: false }], total: 2, page: 1, size: 20, folders: [], counts: { all: 2, mine: 2 }, openable: 2 },
  '/api/app-stars': {},
  '/api/sessions': { items: [session], defaultChatId: 's1' },
  '/api/sessions/s1': session,
  '/api/sessions/to-check': { items: [], count: 0, defaultChatId: 's1' },
  '/api/capabilities': { features: { voice: true, dictation: {} } },
  '/api/rooms': { rooms: [] },
};
/** The version of the screen the server gives. */
export const release = { now: 1 };
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2', '.wasm': 'application/wasm' };
// Every page handed over has an address of its own, as the server gives it.
const drawn = [];
/** The words that open w5, as the person's conversation shows them. */
let sent = '';
let sends = 0;
export const sendsNow = () => sends;
let seq = 1000;
// Told since, to whoever opens the conversation again.
const told = [];
const streams = new Set();
export const push = (event) => { seq += 1; told.push({ seq, ...event }); for (const to of streams) to.write(`id: ${seq}\ndata: ${JSON.stringify({ seq, ...event })}\n\n`); };
const server = createServer(async (req, res) => {
  const path = new URL(req.url, 'http://x').pathname;
  const send = (type, body) => { res.writeHead(200, { 'Content-Type': type }); res.end(body); };
  const json = (body) => send('application/json', JSON.stringify(body));
  const html = (body) => send('text/html; charset=utf-8', body);
  if (path === `/apps-run/${HASH}/index.html`) return html(appPage);
  if (path === '/api/sessions/stream' || path === '/api/sessions/s1/stream') {
    // Held open: a stream that ends draws the reconnecting line.
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write(': open\n\n');
    if (path.includes('s1')) { streams.add(res); res.on('close', () => streams.delete(res)); }
    if (path.includes('s1')) [...events.map((e, i) => ({ seq: i + 1, ...e })), ...told].forEach((e) => res.write(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
    return undefined;
  }
  if (path === '/api/sessions/s1/canvas') return html(`<!doctype html><html><head><meta charset="utf-8"></head><body>${sheet}${TALL}</body></html>`);
  if (path === '/api/sessions/s1/canvas-frames') {
    let page = '';
    for await (const part of req) page += part;
    return json({ path: `/api/canvas-frames/${drawn.push(page) - 1}` });
  }
  if (path.startsWith('/api/canvas-frames/')) return html(drawn[path.split('/').at(-1)]);
  if (path === '/api/sessions/s1/messages' || path === '/api/sessions/s1/answers') {
    let body = '';
    for await (const part of req) body += part;
    if (path.endsWith('messages')) {
      sends += 1;
      sent = JSON.parse(body).text;
      setTimeout(() => {
        push({ type: 'workflow.started', workflowId: 'w5' });
        push({ type: 'message.completed', workflowId: 'w5', message: { type: 'userMessage', id: 'u5', text: sent, at: Date.now() } });
      }, 50);
    }
    return json({ workflowId: 'w5', mode: 'started' });
  }
  if (path === '/api/sessions/s1/files/content') {
    const name = new URL(req.url, 'http://x').searchParams.get('name');
    if (name.includes('막힌')) { res.writeHead(403, { 'Content-Type': 'application/json' }); return res.end(JSON.stringify({ code: 'file.notYours', message: '이 파일을 받을 수 없습니다.' })); }
    return send('application/octet-stream', `made up: ${name}`);
  }
  if (answers[path]) return json(answers[path]);
  if (path.startsWith('/api/')) return json({ items: [] });
  if (path === '/vendor/made-up-kept.js') {
    // It keeps its name and changes, and the browser holds on to it.
    res.writeHead(200, { 'Content-Type': 'text/javascript', 'Cache-Control': 'max-age=86400' });
    return res.end(`window.kept = ${release.now};`);
  }
  if (path === `/assets/made-up-${release.now}.css`) return send('text/css', '');
  const file = join(dist, normalize(path));
  if (extname(path) && file.startsWith(dist) && statSync(file, { throwIfNoEntry: false })?.isFile()) return send(TYPES[extname(path)] ?? 'application/octet-stream', readFileSync(file));
  if (path.startsWith('/assets/')) {
    // As the server answers for a file of an earlier version.
    res.writeHead(404);
    return res.end();
  }
  return html(readFileSync(join(dist, 'index.html'), 'utf8').replace(/<html[^>]*>/, '<html lang="ko">')
    .replace('</head>', `<link rel="stylesheet" href="/assets/made-up-${release.now}.css"></head>`));
});
const pages = new Map();
server.on('upgrade', (req, socket) => pages.get(/page=(\d+)/.exec(req.headers.cookie)?.[1])?.(socketOf(req, socket)));
await new Promise((ready) => { server.listen(0, '127.0.0.1', ready); });
export const base = `http://127.0.0.1:${server.address().port}`;

const failures = [];
let passed = 0;
export const check = (name, ok, detail) => {
  if (ok) passed++;
  else { failures.push(name); console.log(`FAIL  ${name}  ${JSON.stringify(detail) ?? ''}`); }
};
const only = process.env.ONLY;
// One after the other: sound is heard in real time, and pages side by side keep each other from it.
export const step = async (name, run) => {
  if (only && !name.includes(only)) return;
  try { await run(); } catch (e) { check(name, false, [String(e).split('\n')[0], e.stack?.match(/reload\.mjs:\d+/g)?.at(-2)]); } };
export const until = async (is, ms = 20_000) => {
  for (const end = Date.now() + ms; !is() && Date.now() < end;) await new Promise((r) => { setTimeout(r, 50); });
  if (!is()) throw new Error(`waited in vain: ${is}`);
};

const wav = join(out, 'speaks.wav');
// Said again and again: the first time may be over before the page listens. What is asked of the voice is done in the silence between.
writeFileSync(wav, spokenWav(1.6, 5));
const browser = await chromium.launch({
  ...(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : {}),
  // Without a language that has them, Chromium on Linux gives a file with Korean letters no name of its own.
  env: { ...process.env, LC_ALL: 'C.UTF-8' },
  args: ['--no-sandbox', '--disable-dev-shm-usage', '--use-fake-device-for-media-stream', `--use-file-for-fake-audio-capture=${wav}`],
});
export const LOGO = '[data-testid=voice]';
/** The page says how every sound of it stands. */
const tells = () => {
  if (window !== window.top) return;
  const Real = window.AudioContext;
  window.AudioContext = class extends Real {
    constructor(...with_) {
      super(...with_);
      const tell = () => console.info(`SOUND ${this.state}`);
      this.addEventListener('statechange', tell);
      setTimeout(tell, 1_500);
    }
  };
};
/** Where the conversation stood as the page went, for the page after it: Chromium tells nobody of a console line written that late. */
const stood = () => {
  if (window !== window.top) return;
  addEventListener('pagehide', () => {
    const area = document.querySelector('.chat-message-area');
    if (!area) return;
    const { top } = area.getBoundingClientRect();
    const row = [...area.querySelectorAll('[data-row]')].find((el) => el.getBoundingClientRect().bottom > top);
    sessionStorage.setItem('stood', JSON.stringify([row?.dataset.row, Math.round(row?.getBoundingClientRect().top - top)]));
  });
};
export async function open(address, permissions = ['microphone']) {
  const context = await browser.newContext({ viewport: { width: 1280, height: 720 }, locale: 'ko-KR', permissions });
  context.setDefaultTimeout(10_000);
  const page = await context.newPage();
  await page.addInitScript(tells);
  await page.addInitScript(stood);
  Object.assign(page, { talks: [], answered: [], sound: [] });
  page.on('console', (m) => { if (m.text().startsWith('SOUND')) page.sound.push(m.text()); });
  const name = String(pages.size);
  pages.set(name, (ws) => {
    const talk = { ws, told: [], setup: null, heard: 0 };
    ws.onMessage((m) => {
      if (typeof m !== 'string') { talk.heard += 1; return; }
      const frame = JSON.parse(m);
      if (frame.op === 'start') { talk.setup = frame; page.talks.push(talk); ws.send('{"op":"ready"}'); }
      if (frame.op === 'speechEnd') talk.asked = true;
      if (frame.op === 'toolResult') page.answered.push(frame);
      if (frame.op === 'text') { talk.told.push(frame.text); ws.send('{"op":"turnEnd"}'); }
    });
  });
  await context.addCookies([{ name: 'page', value: name, url: base }]);
  await page.goto(base + address);
  await page.locator(LOGO).waitFor();
  return page;
}
export const now_ = (page) => page.talks.at(-1);
export const say = (page, what) => now_(page).ws.send(JSON.stringify(what));
export const quiet = Buffer.alloc(24_000);
export async function calls(page, id, name, args) {
  say(page, { op: 'toolCall', id, name, args });
  await until(() => page.answered.some((a) => a.id === id));
  return page.answered.find((a) => a.id === id).result;
}
export const speaks = async (page) => {
  await until(() => page.talks.length > 0);
  now_(page).asked = false;
  await until(() => now_(page).asked);
};
export async function finish() {
  await browser.close();
  server.closeAllConnections();
  server.close();
  console.log(`${passed} passed, ${failures.length} failed; pictures in ${out}`);
  process.exit(failures.length ? 1 : 0);
}
