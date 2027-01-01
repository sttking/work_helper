// An app shown alone in a real browser: it fills the window or the monitor without its document being loaded again, the way back can
// be pressed, a press inside the app opens the full screen an address asked for, and the voice, a dialog and a toast stay on the
// screen. jsdom has no full screen, no frames that take a press and no layout. Not part of the build. Serves the built screen with a
// stand-in agent, an app of made-up figures and a stand-in voice of its own, so it needs no running server:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/app-view npm run app-view
//
// DIST: another built screen (one without the view controls is only photographed). CHROMIUM: a browser to use instead of Playwright's.
import { mkdirSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-app-view';
mkdirSync(out, { recursive: true });

const HASH = 'a'.repeat(64);
const APP = { id: 'sales', name: '분기 매출 현황', icon: 'chart', rail: 'main', bundleHash: HASH, group: 'mine', starred: true, pinned: false, editable: true, tools: { 'quvi-data': ['SaveNote'] } };
const bars = [['1분기', 62], ['2분기', 74], ['3분기', 58], ['4분기', 91]];
const appPage = `<!doctype html><meta charset="utf-8"><style>
body{margin:0;padding:28px 36px;font:16px sans-serif;color:#222;background:#fff}h1{font-size:26px;margin:0 0 18px}
.k{display:grid;grid-template-columns:repeat(4,1fr);gap:14px;margin-bottom:26px}.k div{border:1px solid #ddd;border-radius:10px;padding:14px}.k b{display:block;font-size:26px;margin-top:6px}
.b{display:flex;align-items:flex-end;gap:5%;height:320px;border-bottom:1px solid #bbb}.b div{flex:1;background:#4a8fe7;border-radius:6px 6px 0 0;color:#fff;text-align:center;padding-top:8px;box-sizing:border-box}
</style><h1>분기 매출 현황 (지어낸 숫자)</h1>
<div class="k">${bars.map(([n, v]) => `<div>${n}<b>${v}억</b></div>`).join('')}</div>
<div class="b">${bars.map(([n, v]) => `<div style="height:${v * 3}px">${n}</div>`).join('')}</div>
<p><button id="save">메모 저장</button> <span id="presses">0</span></p>
<script>
const p = new URLSearchParams(location.hash.slice(1)); const c = new MessageChannel(); let n = 0;
parent.postMessage({ type: 'qp-port', nonce: p.get('nonce') }, p.get('host'), [c.port2]);
const send = (m) => c.port1.postMessage({ jsonrpc: '2.0', ...m });
c.port1.onmessage = (e) => { if (e.data.id === 1) { send({ method: 'ui/notifications/initialized' }); send({ method: 'ui/notifications/size-changed', params: { height: document.body.scrollHeight } }); } };
send({ id: 1, method: 'ui/initialize', params: {} });
document.addEventListener('click', () => { document.getElementById('presses').textContent = String(++n); });
document.getElementById('save').addEventListener('click', () => send({ id: 2, method: 'ui/open-link', params: { url: 'https://example.com/report' } }));
</script>`;

let served = 0;
let startAppView = 'normal';
let starred = false;
let waiting = [];
const answers = () => ({
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { id: 'user1', name: 'user1', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/settings': { settings: {}, applied: { language: 'ko', theme: 'light', timeDisplay: 'absolute', clock: '24h', defaultChat: 'off', startAppView } },
  '/api/auth/account': { loginId: 'user1', name: 'user1', adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/apps/rail': { items: [APP] },
  '/api/apps/sales': APP,
  '/api/app-stars': starred ? { appId: 'sales' } : {},
  '/api/sessions': { items: [] },
  '/api/sessions/to-check': { items: waiting, count: waiting.length },
  '/api/capabilities': { features: { voice: true } },
});
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2', '.wasm': 'application/wasm' };
const server = createServer((req, res) => {
  const path = new URL(req.url, 'http://x').pathname;
  const json = (body) => { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(body)); };
  const html = (body) => { res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' }); res.end(body); };
  if (path === `/apps-run/${HASH}/index.html`) { served += 1; return html(appPage); }
  if (path === '/api/sessions/stream') {
    // Held open: a stream that ends draws the reconnecting line.
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    return res.write(': open\n\n');
  }
  const answer = answers()[path];
  if (answer) return json(answer);
  if (path.startsWith('/api/')) return json({ items: [] });
  const file = join(dist, normalize(path));
  if (extname(path) && file.startsWith(dist) && statSync(file, { throwIfNoEntry: false })?.isFile()) {
    res.writeHead(200, { 'Content-Type': TYPES[extname(path)] ?? 'application/octet-stream' });
    return res.end(readFileSync(file));
  }
  return html(readFileSync(join(dist, 'index.html'), 'utf8').replace(/<html[^>]*>/, '<html lang="ko">'));
});
await new Promise((ready) => { server.listen(0, '127.0.0.1', ready); });
const base = `http://127.0.0.1:${server.address().port}`;

const failures = [];
let passed = 0;
const check = (name, ok, detail) => {
  if (ok) passed++;
  else { failures.push(name); console.log(`FAIL  ${name}  ${JSON.stringify(detail) ?? ''}`); }
};

const browser = await chromium.launch({
  ...(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : {}),
  args: ['--no-sandbox', '--disable-dev-shm-usage', '--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'],
});
async function open(address, options = {}) {
  const context = await browser.newContext({ viewport: { width: 1280, height: 720 }, locale: 'ko-KR', permissions: ['microphone'], ...options });
  context.setDefaultTimeout(10_000);
  const page = await context.newPage();
  await page.routeWebSocket(/\/api\/voice$/, (ws) => { ws.onMessage((m) => { if (typeof m === 'string' && JSON.parse(m).op === 'start') ws.send('{"op":"ready"}'); }); });
  await page.goto(base + address);
  await page.frameLocator('iframe').locator('#save').waitFor();
  return page;
}
const shot = (page, name) => page.screenshot({ path: `${out}/${name}.png` });
const view = (page) => page.locator('.app-screen').getAttribute('data-view');
const becomes = async (page, wanted) => {
  await page.waitForFunction((v) => document.querySelector('.app-screen')?.getAttribute('data-view') === v, wanted).catch(() => undefined);
  return (await view(page)) === wanted;
};
const onMonitor = (page) => page.evaluate(() => document.fullscreenElement === document.documentElement);
const voiceIs = async (page, wanted) => {
  const now = () => page.locator('[data-testid=voice]').getAttribute('aria-pressed');
  await page.waitForFunction((v) => document.querySelector('[data-testid=voice]')?.getAttribute('aria-pressed') === v, wanted).catch(() => undefined);
  return (await now()) === wanted;
};
const frameBox = (page) => page.locator('iframe').boundingBox();
/** The control stands on top where it is drawn, so a press there reaches it. */
const pressable = (page, selector) => page.evaluate((s) => {
  const el = document.querySelector(s);
  const r = el?.getBoundingClientRect();
  return !!r && r.width > 0 && r.height > 0 && el.contains(document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2));
}, selector);

async function step(name, run) {
  try { await run(); } catch (e) { check(name, false, String(e).split('\n')[0]); }
}

const first = await open('/app/sales');
await shot(first, '1-normal');
if (await first.locator('.app-head-view').count() === 0) {
  console.log('this build has no view controls; photographed only');
  await browser.close();
  server.close();
  process.exit(0);
}

await step('fill', async () => {
  const page = first;
  const loads = served;
  await page.click('.app-head-view button');
  await shot(page, '2-menu');
  await page.click('[data-testid=app-view-fill]');
  check('fills the window', await becomes(page, 'fill'));
  const box = await frameBox(page);
  check('the app has the whole window', box.x === 0 && box.y === 0 && box.width === 1280 && box.height === 720, box);
  await shot(page, '3-fill-controls');
  await page.mouse.move(640, 600);
  await page.locator('[data-testid=app-view-leave]').waitFor({ state: 'hidden' });
  check('the handle stays and can be pressed', await pressable(page, '[data-testid=app-view-handle]'));
  await shot(page, '4-fill-quiet');
  await page.frameLocator('iframe').locator('h1').click();
  await page.mouse.move(640, 4);
  await page.mouse.click(640, 4);
  check('a press where the handle was presses nothing else', (await page.locator('[data-testid=voice]').getAttribute('aria-pressed')) === 'false');
  await page.click('[data-testid=app-view-monitor]');
  check('full screen from the window', await becomes(page, 'fullscreen') && await onMonitor(page));
  await page.evaluate(() => document.exitFullscreen());
  check('the browser\'s own way out goes back to the window', await becomes(page, 'fill'));
  await page.mouse.move(640, 4);
  await page.click('[data-testid=app-view-leave]');
  check('back beside the sidebar', await becomes(page, 'normal') && await page.locator('.gnb').isVisible());
  check('the app was not loaded again', served === loads, { loads, served });
});

await step('voice, dialog and toast on the monitor', async () => {
  const page = await open('/app/sales');
  await page.click('[data-testid=voice]');
  await page.locator('[data-testid=voice-state]', { hasText: '듣는 중' }).waitFor();
  await page.click('.app-head-view button');
  await page.click('[data-testid=app-view-fullscreen]');
  check('full screen while talking', await becomes(page, 'fullscreen') && await onMonitor(page));
  await page.mouse.move(640, 600);
  await page.locator('[data-testid=app-view-leave]').waitFor({ state: 'hidden' });
  check('the voice went on', (await page.locator('[data-testid=voice-state]').textContent()) === '듣는 중');
  check('the voice can be ended with the controls away', await pressable(page, '[data-testid=voice]'));
  await shot(page, '5-fullscreen-voice');
  await page.frameLocator('iframe').locator('#save').click();
  await page.locator('.confirm-dialog').waitFor();
  check('a dialog stands over the app', await pressable(page, '.confirm-dialog button'));
  await page.waitForTimeout(400); // it fades in
  await shot(page, '6-fullscreen-dialog');
  await page.keyboard.press('Escape');
  await page.locator('.confirm-dialog').waitFor({ state: 'hidden' });
  check('closing the dialog did not end the voice', await voiceIs(page, 'true'));
  await page.click('[data-testid=voice]');
  await page.locator('[data-testid=voice][data-mic=closed]').waitFor();
  check('a second tap closes the microphone and not the voice', await voiceIs(page, 'true'));
  await page.click('[data-testid=voice-end]');
  check('ended from there', await voiceIs(page, 'false'));
  await page.context().close();
});

await step('sign-in', async () => {
  starred = true;
  startAppView = 'fullscreen';
  const page = await open('/');
  check('the full screen chosen for sign-in fills the window first', await view(page) === 'fill' && !await onMonitor(page));
  await page.frameLocator('iframe').locator('h1').click();
  check('a press inside the app opens it', await becomes(page, 'fullscreen') && await onMonitor(page));
  check('that press still reached the app', (await page.frameLocator('iframe').locator('#presses').textContent()) === '1');
  await page.context().close();
  starred = false;
  startAppView = 'normal';
});

await step('phone', async () => {
  waiting = [{ sessionId: 's1', title: '주간 보고', why: 'waiting', at: Date.now() }];
  const page = await open('/app/sales?view=fill', { viewport: { width: 390, height: 780 }, isMobile: true, hasTouch: true });
  const box = await frameBox(page);
  check('a phone\'s app has the whole window', box.x === 0 && box.y === 0 && box.width === 390 && box.height === 780, box);
  await page.locator('[data-testid=app-view-leave]').waitFor({ state: 'hidden' });
  check('what waits is told with the controls away', await pressable(page, '[data-testid=app-view-waits]'));
  await shot(page, '7-phone-quiet');
  await page.tap('[data-testid=app-view-handle]');
  await page.locator('[data-testid=app-view-leave]').waitFor();
  check('a tap on the handle presses nothing else', (await page.locator('[data-testid=voice]').getAttribute('aria-pressed')) === 'false');
  await shot(page, '8-phone-controls');
  await page.tap('[data-testid=app-view-leave]');
  check('a tap leaves', await becomes(page, 'normal'));
  await page.context().close();
});

await browser.close();
server.close();
console.log(`${passed} passed, ${failures.length} failed; pictures in ${out}`);
process.exit(failures.length ? 1 : 0);
