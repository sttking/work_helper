// The apps of the sidebar in a real browser: the head of an open app at a desk and on a phone, the pins moved by a mouse and by a
// finger, and the menu of the recent apps. jsdom has no layout, no drag and no touch. Not part of the build. Serves the built screen
// with a stand-in agent that keeps the order it is given, so it needs no running server:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/rail-apps npm run rail-apps
//
// DIST: another built screen. CHROMIUM: a browser to use instead of Playwright's.
import { mkdirSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';
import { FRAMES_TOGETHER } from './frames.mjs';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-rail-apps';
mkdirSync(out, { recursive: true });

const HASH = 'a'.repeat(64);
const app = (id, name, icon, place, pinned = false) => ({ id, name, icon, place, pinned, rail: 'main', bundleHash: HASH, group: 'mine', starred: place === 'first', editable: true, tools: {} });
const FIRST = app('sales', '분기 매출 현황', 'chart', 'first');
const PINS = [app('stock', '재고 알림판', 'table', 'pinned', true), app('visits', '방문 일정', 'calendar', 'pinned', true), app('costs', '비용 정리', 'chart', 'pinned', true)];
const RECENT = [app('notes', '회의 메모', 'table', 'recent'), app('long', '지역별 월간 판매 실적과 재고 회전율 비교', 'chart', 'recent')];
const appPage = `<!doctype html><meta charset="utf-8"><body style="margin:0;padding:24px;font:16px sans-serif"><h1 style="font-size:24px">지어낸 앱</h1>
<div style="display:flex;align-items:flex-end;gap:5%;height:260px">${[62, 74, 58, 91].map((v) => `<div style="flex:1;height:${v * 2.5}px;background:#4a8fe7"></div>`).join('')}</div>
<script>
const p = new URLSearchParams(location.hash.slice(1)); const c = new MessageChannel();
parent.postMessage({ type: 'qp-port', nonce: p.get('nonce') }, p.get('host'), [c.port2]);
const send = (m) => c.port1.postMessage({ jsonrpc: '2.0', ...m });
c.port1.onmessage = (e) => { if (e.data.id === 1) { send({ method: 'ui/notifications/initialized' }); send({ method: 'ui/notifications/size-changed', params: { height: document.body.scrollHeight } }); } };
send({ id: 1, method: 'ui/initialize', params: {} });
</script>`;

let pins = PINS;
let recents = RECENT;
let toCheck = [];
const orders = [];
const all = () => [FIRST, ...pins, ...recents];
const answers = () => ({
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { id: 'user1', name: 'user1', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/settings': { settings: {}, applied: { language: 'ko', theme: 'light', timeDisplay: 'absolute', clock: '24h', defaultChat: 'off', startAppView: 'normal' } },
  '/api/auth/account': { loginId: 'user1', name: 'user1', adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/apps/rail': { items: all(), recentApps: recents.length === 0 ? 0 : 5 },
  '/api/app-stars': { appId: 'sales' },
  '/api/sessions': { items: [] },
  '/api/sessions/to-check': { items: toCheck, count: toCheck.length },
  '/api/capabilities': { features: { voice: true } },
});
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2', '.wasm': 'application/wasm' };
const server = createServer((req, res) => {
  const path = new URL(req.url, 'http://x').pathname;
  const json = (body) => { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(body)); };
  const html = (body) => { res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' }); res.end(body); };
  if (path === `/apps-run/${HASH}/index.html`) return html(appPage);
  if (path === '/api/sessions/stream') {
    // Held open: a stream that ends draws the reconnecting line.
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    return res.write(': open\n\n');
  }
  if (path === '/api/app-pins/order') {
    let body = '';
    req.on('data', (d) => { body += d; });
    return req.on('end', () => {
      const { appIds } = JSON.parse(body);
      orders.push(appIds);
      pins = appIds.map((id) => pins.find((a) => a.id === id));
      json({ appIds });
    });
  }
  const one = /^\/api\/apps\/([a-z]+)$/.exec(path)?.[1];
  const answer = answers()[path] ?? all().find((a) => a.id === one);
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
  args: [FRAMES_TOGETHER, '--no-sandbox', '--disable-dev-shm-usage'],
  // Playwright hides scrollbars, and whether they show is checked here.
  ignoreDefaultArgs: ['--hide-scrollbars'],
});
const PHONE = { viewport: { width: 360, height: 740 }, hasTouch: true, isMobile: true };
async function open(address, options = {}) {
  pins = PINS;
  orders.length = 0;
  const context = await browser.newContext({ viewport: { width: 1280, height: 720 }, locale: 'ko-KR', ...options });
  // The first drawing loads the whole bundle, which a busy machine takes over 8 s for; what a person does after it is held to less.
  context.setDefaultTimeout(30_000);
  const page = await context.newPage();
  await page.goto(base + address);
  await page.locator('.app-head h2').waitFor();
  await page.frameLocator('iframe').locator('h1').waitFor();
  context.setDefaultTimeout(8000);
  return page;
}
const shot = (page, name) => page.screenshot({ path: `${out}/${name}.png` });
const settle = (page) => page.waitForTimeout(300);
async function step(name, run) {
  try { await run(); } catch (e) { check(name, false, String(e).split('\n').slice(0, 3).join(' ')); }
  // A step that failed left its page open, and enough of them bring the browser down for the steps after it.
  for (const left of browser.contexts()) await left.close().catch(() => {});
}

/** Nothing of the head stands on another part of it, on the sidebar's button or outside the screen. */
const headProblems = (page) => page.evaluate(() => {
  const seen = ['#gnbToggle', '.app-head > .app-icon, .app-head > :first-child', '.app-head h2', '[data-testid=app-star]', '.app-head > .menu-wrap, .app-head > .menu', '.app-head-voice', '.app-head-view']
    .map((s) => [s, document.querySelector(s)?.getBoundingClientRect()]).filter(([, r]) => r && r.width > 0);
  const found = [];
  for (const [s, r] of seen) if (r.left < 0 || r.right > innerWidth + 0.5) found.push(`${s} outside ${Math.round(r.left)}-${Math.round(r.right)}`);
  seen.forEach(([a, p], i) => seen.slice(i + 1).forEach(([b, q]) => {
    if (p.left < q.right - 1 && q.left < p.right - 1 && p.top < q.bottom - 1 && q.top < p.bottom - 1) found.push(`${a} on ${b}`);
  }));
  const h2 = document.querySelector('.app-head h2');
  if (h2.getClientRects().length && h2.getBoundingClientRect().height > 40) found.push(`name in ${Math.round(h2.getBoundingClientRect().height)}px`);
  const main = document.querySelector('.app-screen');
  if (main.scrollWidth > main.clientWidth) found.push(`scrolls sideways ${main.scrollWidth}/${main.clientWidth}`);
  return found;
});
for (const [name, address, options] of [
  ['desk', '/app/sales', {}], ['desk-long', '/app/long', {}], ['half', '/app/long', { viewport: { width: 768, height: 720 } }],
  ['phone', '/app/sales', PHONE], ['phone-long', '/app/long', PHONE], ['phone-320', '/app/long', { ...PHONE, viewport: { width: 320, height: 640 } }],
]) {
  await step(`head ${name}`, async () => {
    const page = await open(address, options);
    await settle(page);
    await shot(page, `head-${name}`);
    const found = await headProblems(page);
    check(`the head has room, ${name}`, found.length === 0, found);
    await page.context().close();
  });
}

const row = (page, id) => page.locator(`[data-testid=rail-pinned] a[href="/app/${id}"]`);
const shown = (page) => page.locator('[data-testid=rail-pinned] a').evaluateAll((all) => all.map((a) => a.getAttribute('href').slice(5)));
const middle = async (locator) => { const b = await locator.boundingBox(); return { x: b.x + b.width / 2, y: b.y + b.height / 2, h: b.height }; };

await step('desk rail', async () => {
  const page = await open('/app/sales', { viewport: { width: 1440, height: 900 } });
  await settle(page);
  await shot(page, 'desk-rail');
  const last = await page.locator('[data-testid=rail-menu]').evaluate((menu) => {
    menu.scrollTop = menu.scrollHeight;
    return [...menu.querySelectorAll('a')].at(-1).getBoundingClientRect().bottom - menu.getBoundingClientRect().bottom;
  });
  check('the last app is reached by scrolling', last <= 1, last);
  await page.context().close();
});

/** The menu items a person cannot read or press where they stand: outside the window, cut off or under something else. */
const cutItems = (page) => page.locator('.menu__list:not([hidden]) .menu__item').evaluateAll((items) => items.filter((item) => {
  const r = item.getBoundingClientRect();
  return [0.1, 0.5, 0.9].some((x) => [0.1, 0.5, 0.9].some((y) => !item.contains(document.elementFromPoint(r.left + r.width * x, r.top + r.height * y))));
}).map((item) => item.textContent));
// The menu's trigger stands in the scroll box of the places, at any height of it.
for (const [name, options, recent] of [
  ['desk', { viewport: { width: 1440, height: 900 } }, 1], ['low window', { viewport: { width: 1229, height: 584 } }, 5],
  ['no recent app', { viewport: { width: 1440, height: 900 } }, 0], ['phone', PHONE, 2],
]) {
  await step(`menu of the recent apps, ${name}`, async () => {
    recents = Array.from({ length: recent }, (_, i) => app(`recent${i}`, `지어낸 앱 ${i + 1}`, 'table', 'recent'));
    try {
      const page = await open('/app/sales', options);
      if (options === PHONE) await page.tap('#gnbToggle');
      const trigger = page.locator('[data-testid=rail-recent] .menu__trigger');
      const tip = () => trigger.evaluate((el) => getComputedStyle(el, '::after').visibility);
      if (options !== PHONE) {
        await trigger.hover();
        await settle(page);
        check(`the menu's name shows, ${name}`, await tip() === 'visible');
        await shot(page, `recent-tooltip-${name.replaceAll(' ', '-')}`);
      }
      await trigger.click();
      await page.locator('[data-testid=rail-recent-8]').waitFor();
      await settle(page);
      check(`the menu's name leaves when it opens, ${name}`, await tip() === 'hidden');
      await shot(page, `recent-menu-${name.replaceAll(' ', '-')}`);
      const count = await page.locator('.menu__list:not([hidden]) .menu__item').count();
      const cut = await cutItems(page);
      check(`every item of the recent apps' menu can be pressed, ${name}`, count === 4 && cut.length === 0, { count, cut });
      await page.context().close();
    } finally {
      recents = RECENT;
    }
  });
}

const madeApps = (n) => Array.from({ length: n }, (_, i) => app(`recent${i}`, `지어낸 앱 ${i + 1}`, 'table', 'recent'));
const madeMessages = (n) => Array.from({ length: n }, (_, i) => ({ sessionId: `s${i}`, title: `지어낸 대화 ${i + 1}`, why: 'words', at: 100 - i }));

await step('room of the apps', async () => {
  recents = madeApps(8);
  try {
    const page = await open('/app/sales', { viewport: { width: 1440, height: 900 } });
    await settle(page);
    const look = () => page.evaluate(() => {
      const box = document.querySelector('[data-testid=rail-menu]');
      const at = box.getBoundingClientRect();
      const rows = [...box.querySelectorAll('a')].map((a) => a.getBoundingClientRect());
      return { line: document.querySelector('[data-testid=to-check]').getBoundingClientRect().top, height: at.height, tops: rows.map((r) => r.top).join(),
        half: document.querySelector('.gnb-nav').getBoundingClientRect().height / 2,
        newApp: document.querySelector('[data-testid=rail-new-app]').getBoundingClientRect().bottom };
    });
    const messages = async (n) => {
      toCheck = madeMessages(n);
      await page.evaluate(() => window.dispatchEvent(new Event('quvi:sessions-changed')));
      await page.waitForFunction((want) => document.querySelectorAll('[data-testid=to-check-list] a').length === want, n);
      await settle(page);
      return look();
    };
    await page.mouse.move(900, 500);
    const empty = await look();
    await shot(page, 'room-no-message');
    check('the apps take the room the messages leave', empty.height > empty.half * 1.3, empty);
    await page.mouse.move(120, 300);
    const held = await messages(5);
    check('nothing moves under the pointer when messages come', held.line === empty.line && held.tops === empty.tops, { empty, held });
    await page.mouse.move(900, 500);
    await settle(page);
    const left = await look();
    check('the messages take their room when the pointer has left, and the apps above stay', left.line < empty.line && left.tops === empty.tops, { empty, left });
    const many = await messages(40);
    check('many messages take half, no more', Math.abs(many.line - many.newApp) < 40 && many.height < many.half && many.height > many.half * 0.7, many);
    await page.context().close();
  } finally {
    recents = RECENT;
    toCheck = [];
  }
});

await step('scrollbars of the sidebar', async () => {
  const bars = async (apps, messages) => {
    recents = madeApps(apps);
    toCheck = madeMessages(messages);
    try {
      const page = await open('/app/sales', { viewport: { width: 1440, height: 1400 } });
      await settle(page);
      await shot(page, `scrollbars-${apps}-${messages}`);
      const found = await page.evaluate(() => ['rail-menu', 'to-check-list'].map((id) => {
        const box = document.querySelector(`[data-testid=${id}]`);
        return { overflows: box.scrollHeight > box.clientHeight, bar: box.offsetWidth - box.clientWidth, row: box.querySelector('a').getBoundingClientRect().width,
          thumb: getComputedStyle(box, '::-webkit-scrollbar-thumb').backgroundColor };
      }));
      await page.context().close();
      return found;
    } finally {
      recents = RECENT;
      toCheck = [];
    }
  };
  const few = await bars(1, 1);
  const many = await bars(8, 40);
  check('a part of the sidebar that overflows has a scrollbar', many.every((b) => b.overflows && b.bar >= 6 && b.thumb !== 'rgba(0, 0, 0, 0)'), many);
  check('the rows are as wide with a scrollbar as without', few.every((b, i) => !b.overflows && b.row === many[i].row), { few, many });
});

await step('mouse', async () => {
  const page = await open('/app/sales');
  await row(page, 'stock').dragTo(row(page, 'costs'), { targetPosition: { x: 40, y: 30 } });
  await settle(page);
  check('a mouse moves a pin to the end', orders.at(-1)?.join() === 'visits,costs,stock', orders);
  await page.context().close();
});

async function phoneRail(options = PHONE) {
  const page = await open('/app/sales', options);
  await page.tap('#gnbToggle');
  await row(page, 'stock').waitFor();
  await settle(page);
  const cdp = await page.context().newCDPSession(page);
  const touch = (type, p) => cdp.send('Input.dispatchTouchEvent', { type, touchPoints: p ? [{ x: p.x, y: p.y }] : [] });
  return { page, touch };
}
async function slide(page, touch, from, to, hold, during) {
  await touch('touchStart', from);
  await page.waitForTimeout(hold);
  for (let i = 1; i <= 8; i++) {
    await touch('touchMove', { x: from.x + ((to.x - from.x) * i) / 8, y: from.y + ((to.y - from.y) * i) / 8 });
    await page.waitForTimeout(25);
  }
  if (during) await during();
  await touch('touchEnd');
  await settle(page);
}

await step('finger', async () => {
  const { page, touch } = await phoneRail();
  await shot(page, 'phone-rail');
  // The pins start below the part that shows.
  await row(page, 'costs').scrollIntoViewIfNeeded();
  const from = await middle(row(page, 'stock'));
  const last = await middle(row(page, 'costs'));
  await slide(page, touch, from, { x: last.x, y: last.y + last.h / 4 }, 600, () => shot(page, 'phone-rail-dragging'));
  check('a finger that holds a pin moves it to the end', orders.at(-1)?.join() === 'visits,costs,stock', orders);
  check('the rows stand in the new order', (await shown(page)).join() === 'visits,costs,stock', await shown(page));
  check('moving opens no app', new URL(page.url()).pathname === '/app/sales', page.url());
  await shot(page, 'phone-rail-moved');
  await page.context().close();
});
await step('finger that scrolls', async () => {
  const { page, touch } = await phoneRail({ ...PHONE, viewport: { width: 360, height: 500 } });
  // On a low screen the pins start below the part that shows.
  await row(page, 'stock').scrollIntoViewIfNeeded();
  const top = () => row(page, 'stock').evaluate((el) => { for (let p = el.parentElement; p; p = p.parentElement) if (p.scrollTop > 0) return p.scrollTop; return 0; });
  const before = await top();
  const from = await middle(row(page, 'stock'));
  await slide(page, touch, from, { x: from.x, y: from.y - 120 }, 0);
  const scrolled = await top() - before;
  check('a finger that slides at once scrolls', scrolled > 0 && orders.length === 0, { scrolled, orders });
  await page.context().close();
});
await step('finger that taps', async () => {
  const { page } = await phoneRail();
  await row(page, 'visits').tap();
  await page.waitForURL('**/app/visits');
  check('a tap opens the app and moves nothing', orders.length === 0, orders);
  await page.context().close();
});

await browser.close();
server.close();
console.log(`${passed} passed, ${failures.length} failed; pictures in ${out}`);
process.exit(failures.length ? 1 : 0);
