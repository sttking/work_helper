// The height of an open app's frame in a real browser: at least what the window has left, more when the app tells more, and back
// with the window when the app only told the frame's own height. jsdom has no layout. Not part of the build. Serves the built screen
// with a stand-in agent and made-up apps of its own:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/app-height npm run app-height
//
// DIST: another built screen to measure. CHROMIUM: a browser to use instead of Playwright's.
import { mkdirSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';
import { FRAMES_TOGETHER } from './frames.mjs';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-app-height';
mkdirSync(out, { recursive: true });
const draftHost = readFileSync(fileURLToPath(new URL('../../apps/_kit/draft-host.js', import.meta.url)), 'utf8');

// Each page is held to its host by the product's own draft-host.js, but `zero`, which tells 0 by itself.
const tellsZero = `const p = new URLSearchParams(location.hash.slice(1)); const c = new MessageChannel();
parent.postMessage({ type: 'qp-port', nonce: p.get('nonce') }, p.get('host'), [c.port2]);
const send = (m) => c.port1.postMessage({ jsonrpc: '2.0', ...m });
c.port1.onmessage = (e) => { if (e.data.id === 1) { send({ method: 'ui/notifications/initialized' }); send({ method: 'ui/notifications/size-changed', params: { height: 0 } }); } };
send({ id: 1, method: 'ui/initialize', params: {} });`;
const page = (body, script = draftHost) => `<!doctype html><meta charset="utf-8"><style>body{margin:0;background:#eef}</style><script>${script}</script>${body}`;
const PAGES = {
  short: page('<div style="height:120px">short</div>'),
  long: page('<div style="height:1300px">long</div>'),
  window: page('<div style="height:100vh;background:#cde">window</div>'),
  zero: page('<div style="position:fixed;inset:0;background:#dec">zero</div>', tellsZero),
};
const ids = Object.keys(PAGES);
const hashOf = (id) => String(ids.indexOf(id) + 1).repeat(64);
const appOf = (id) => ({ id, name: id, icon: 'chart', rail: 'main', bundleHash: hashOf(id), group: 'mine', starred: false, pinned: false, editable: false, tools: {} });
const answers = {
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { id: 'user1', name: 'user1', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/settings': { settings: {}, applied: { language: 'ko', theme: 'light', timeDisplay: 'absolute', clock: '24h', defaultChat: 'off', startAppView: 'normal' } },
  '/api/auth/account': { loginId: 'user1', name: 'user1', adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/apps/rail': { items: ids.map(appOf) },
  '/api/app-stars': {},
  '/api/sessions/to-check': { items: [], count: 0 },
  '/api/capabilities': { features: {} },
  ...Object.fromEntries(ids.map((id) => [`/api/apps/${id}`, appOf(id)])),
};
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2', '.wasm': 'application/wasm' };
const server = createServer((req, res) => {
  const path = new URL(req.url, 'http://x').pathname;
  const send = (type, body) => { res.writeHead(200, { 'Content-Type': type }); res.end(body); };
  const app = ids.find((id) => path === `/apps-run/${hashOf(id)}/index.html`);
  if (app) return send('text/html; charset=utf-8', PAGES[app]);
  if (path === '/api/sessions/stream') { res.writeHead(200, { 'Content-Type': 'text/event-stream' }); return res.write(': open\n\n'); }
  if (path.startsWith('/api/')) return send('application/json', JSON.stringify(answers[path] ?? { items: [] }));
  const file = join(dist, normalize(path));
  if (extname(path) && file.startsWith(dist) && statSync(file, { throwIfNoEntry: false })?.isFile()) return send(TYPES[extname(path)] ?? 'application/octet-stream', readFileSync(file));
  return send('text/html; charset=utf-8', readFileSync(join(dist, 'index.html'), 'utf8').replace(/<html[^>]*>/, '<html lang="ko">'));
});
await new Promise((ready) => { server.listen(0, '127.0.0.1', ready); });
const base = `http://127.0.0.1:${server.address().port}`;

let passed = 0;
let failed = 0;
const check = (name, ok, detail) => {
  if (ok) passed++;
  else { failed++; console.log(`FAIL  ${name}  ${JSON.stringify(detail) ?? ''}`); }
};
const measure = (p) => p.evaluate(() => {
  const screen = document.querySelector('.app-screen');
  const frame = screen.querySelector('iframe').getBoundingClientRect();
  const style = getComputedStyle(screen);
  const top = frame.top - screen.getBoundingClientRect().top + screen.scrollTop;
  return { height: Math.round(frame.height), room: Math.round(screen.clientHeight - top - parseFloat(style.paddingBottom)), scrolls: screen.scrollHeight > screen.clientHeight + 1 };
});
// Long enough for a height that feeds itself to show.
async function settled(p) {
  await p.waitForTimeout(500);
  const before = await measure(p);
  await p.waitForTimeout(500);
  const after = await measure(p);
  return { ...after, still: before.height === after.height };
}
const fills = (m) => m.still && Math.abs(m.height - m.room) <= 1 && !m.scrolls;

const browser = await chromium.launch({ ...(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : {}), args: [FRAMES_TOGETHER, '--no-sandbox', '--disable-dev-shm-usage'] });
async function run(id, size, name) {
  const context = await browser.newContext({ viewport: size, locale: 'ko-KR', ...(size.width < 768 ? { isMobile: true, hasTouch: true } : {}) });
  const p = await context.newPage();
  await p.goto(`${base}/app/${id}`);
  await p.locator('[data-testid=app-state][data-state=connected]').waitFor({ state: 'attached' });
  const right = (m) => (id === 'long' ? m.still && m.height === 1300 && m.scrolls : fills(m));
  const at = async (what) => { const m = await settled(p); check(`${id}, ${name}, ${what}`, right(m), m); };
  await at('opened');
  await p.screenshot({ path: `${out}/${id}-${name}.png` });
  if (size.width >= 768) {
    // As a dragged edge does, faster than the app answers.
    for (let h = size.height; h >= 480; h -= 16) await p.setViewportSize({ width: size.width, height: h });
    await at('window made smaller');
    for (let h = 480; h <= 1000; h += 16) await p.setViewportSize({ width: size.width, height: h });
    await at('window made larger');
    await p.click('.app-head-view button');
    await p.click('[data-testid=app-view-fill]');
    await p.waitForTimeout(300);
    await p.keyboard.press('Escape');
    await at('back from filling the window');
  }
  await context.close();
}
await Promise.all(ids.flatMap((id) => [[id, { width: 1280, height: 800 }, 'desk'], [id, { width: 390, height: 780 }, 'phone']]).map((a) => run(...a).catch((e) => check(`${a[0]}, ${a[2]}`, false, String(e).split('\n')[0]))));
await browser.close();
server.close();
console.log(`${passed} passed, ${failed} failed; pictures in ${out}`);
process.exit(failed ? 1 : 0);
