// The result panel slides in and out: at every moment it keeps its settled width, the page inside is neither laid out again nor
// loaded again, the conversation takes exactly the room that is left, and nothing jumps when the motion ends. A real browser
// measures it, because jsdom lays nothing out. Not part of the build. Serves the built screen with a stand-in agent of its own:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/canvas-slide node canvas-slide.mjs
//
// DIST: another built screen to measure. CHROMIUM: a browser to use instead of Playwright's.
import { mkdirSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-canvas-slide';
mkdirSync(out, { recursive: true });

// ---- the stand-in agent
const now = Date.now();
const sessions = ['one', 'two', 'live'].map((id, i) => ({ id, title: `Conversation ${id}`, state: 'idle', createdAt: now - i * 36e5, updatedAt: now - i * 36e5 }));
const report = `<!doctype html><meta charset="utf-8"><body style="font:16px sans-serif"><h2>Report</h2><p id="size"></p>${
  Array.from({ length: 60 }, (_, i) => `<p>Row ${i + 1}: branch sales compared with the month before, in a sentence long enough to wrap.</p>`).join('')}`;
const canvasOf = (w, seq) => ({ seq, type: 'node.completed', workflowId: w, node: { type: 'canvas', id: `cv-${w}`, name: `outputs/${w}.html` } });
const events = () => {
  const list = [];
  const add = (e) => list.push({ seq: list.length + 1, ...e });
  for (const w of ['w1', 'w2', 'w3']) {
    add({ type: 'workflow.started', workflowId: w });
    add({ type: 'message.completed', workflowId: w, message: { type: 'userMessage', id: `u-${w}`, text: 'Compare sales by branch', at: now } });
    add({ type: 'node.completed', workflowId: w, node: { type: 'toolCall', id: `t-${w}`, name: 'ExecuteSql', state: 'ok', startedAt: now, endedAt: now } });
    if (w === 'w3') {
      add(canvasOf(w));
      add({ type: 'node.completed', workflowId: w, node: { type: 'file', id: `f-${w}`, name: `outputs/${w}.html`, size: 2048 } });
    }
    add({ type: 'message.completed', workflowId: w, message: { type: 'agentMessage', id: `a-${w}`, phase: 'final', text: 'Branch A sold the most, and branch C fell behind. '.repeat(20), at: now } });
    add({ type: 'workflow.completed', workflowId: w, status: 'completed' });
  }
  add({ type: 'session.updated', state: 'idle' });
  return list;
};
let applied = {};
const answers = {
  '/api/ws/config': () => ({ transport: 'sse' }),
  '/api/auth/token': () => ({ accessToken: 't', expiresIn: 3600 }),
  '/api/me': () => ({ id: 'user1', name: 'user1', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 }),
  '/api/settings': () => ({ settings: {}, applied: { language: 'en', theme: 'light', timeDisplay: 'absolute', clock: '24h', defaultChat: 'off', ...applied } }),
  '/api/auth/account': () => ({ loginId: 'user1', name: 'user1', adminActions: [] }),
  '/api/apps/host': () => ({ origin: '' }),
  '/api/app-stars': () => ({}),
  '/api/sessions': () => ({ items: sessions }),
  '/api/sessions/to-check': () => ({ items: [], count: 0 }),
  '/api/capabilities': () => ({ features: { attachments: true, imageInput: true } }),
};
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2' };
let frame = '';
let framesServed = 0;
let live;
const server = createServer((req, res) => {
  const path = new URL(req.url, 'http://x').pathname;
  const json = (body) => { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(body)); };
  const html = (body) => { res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' }); res.end(body); };
  if (answers[path]) return json(answers[path]());
  const one = /^\/api\/sessions\/([^/]+)(\/.*)?$/.exec(path);
  if (path === '/api/sessions/stream' || one?.[2] === '/stream') {
    // Held open: a stream that ends draws the reconnecting line.
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write(': open\n\n');
    const write = (e) => res.write(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`);
    if (one?.[2]) events().forEach(write);
    if (one?.[1] === 'live') live = write;
    return undefined;
  }
  if (one?.[2] === '/canvas') return html(report);
  if (one?.[2] === '/canvas-frames') {
    let body = '';
    req.on('data', (d) => { body += d; });
    req.on('end', () => { frame = body; json({ path: '/canvas-frame' }); });
    return undefined;
  }
  if (path === '/canvas-frame') { framesServed++; return html(frame); }
  if (one && !one[2]) return json({ ...sessions.find((s) => s.id === one[1]), members: [] });
  if (path.startsWith('/api/')) return json({ items: [] });
  const file = join(dist, normalize(path));
  if (extname(path) && file.startsWith(dist) && statSync(file, { throwIfNoEntry: false })?.isFile()) {
    res.writeHead(200, { 'Content-Type': TYPES[extname(path)] ?? 'application/octet-stream' });
    return res.end(readFileSync(file));
  }
  return html(readFileSync(join(dist, 'index.html')));
});
await new Promise((ready) => { server.listen(0, '127.0.0.1', ready); });
const base = `http://127.0.0.1:${server.address().port}`;

// ---- the checks
const failures = [];
let passed = 0;
const check = (name, ok, detail) => {
  if (ok) passed++;
  else { failures.push(name); console.log(`FAIL  ${name}  ${JSON.stringify(detail)}`); }
};

const browser = await chromium.launch(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM, args: ['--no-sandbox', '--headless=shell', '--disable-gpu', '--disable-dev-shm-usage'] } : {});

/** Presses, then stops the panel's motion and reads the screen at chosen moments of it, so a slow machine measures the same. */
const walk = async (page, press) => page.evaluate(async (selector) => {
  const box = (el) => { const r = el.getBoundingClientRect(); return { left: r.left, right: r.right, top: r.top, width: r.width, height: r.height }; };
  const read = () => ({
    panel: box(document.querySelector('#workspace')), chat: box(document.querySelector('#chatPane')), cv: box(document.querySelector('.cv')),
    frame: document.querySelector('[data-testid=canvas-frame]')?.clientWidth, slot: document.querySelector('.work-pane-slot')?.getBoundingClientRect().width ?? 0,
    text: document.querySelector('#workspace').innerText.slice(0, 200),
  });
  document.querySelector(selector).click();
  await Promise.resolve();
  const motions = document.getAnimations().filter((a) => a.effect?.target?.closest?.('.cv, .work-pane-slot') && a.effect.getTiming().duration === 200
    && !(a instanceof CSSTransition));
  const mine = motions.filter((a) => a.effect.target.id === 'workspace');
  if (mine.length === 0) return { moved: false, end: read() };
  motions.forEach((a) => a.pause());
  const steps = [];
  for (const at of [0, 40, 80, 120, 160, 199.9]) {
    motions.forEach((a) => { a.currentTime = at; });
    steps.push(read());
  }
  motions.forEach((a) => a.play());
  await Promise.all(motions.map((a) => a.finished.catch(() => undefined)));
  await new Promise((r) => { requestAnimationFrame(() => requestAnimationFrame(r)); });
  return { moved: true, easing: mine[0].effect.getTiming().easing, steps, end: read(), left: document.querySelectorAll('[data-folding]').length };
}, press);

const CARD = '.message-list :is([data-testid^="canvas-"], [data-testid^="file-"])';
const CLOSE = '#workspaceCloseBtn';
const near = (a, b) => Math.abs(a - b) <= 1;

async function screenOf(name, { width = 1440, height = 800, settings = {}, reducedMotion = 'no-preference', session = 'one', workPane = false }, body) {
  applied = settings;
  const context = await browser.newContext({ viewport: { width, height }, reducedMotion });
  context.setDefaultTimeout(10000);
  await context.addInitScript((open) => { if (window === top) localStorage.setItem('quvi.workPane', open); }, workPane ? '1' : '0');
  const page = await context.newPage();
  const errors = [];
  page.on('pageerror', (e) => errors.push(String(e)));
  page.on('console', (m) => { if (m.type() === 'error' && /flushSync|Maximum update/.test(m.text())) errors.push(m.text()); });
  try {
    await page.goto(`${base}/session/${session}`);
    await page.waitForSelector(CARD);
    await page.waitForTimeout(300);
    await body(page, (step) => page.screenshot({ path: `${out}/${name.replaceAll(' ', '-')}-${step}.png` }));
    check(`${name}: no error`, errors.length === 0, errors);
  } catch (e) {
    check(`${name}: ran to its end`, false, String(e.message).slice(0, 300));
    await page.screenshot({ path: `${out}/${name.replaceAll(' ', '-')}-failed.png` }).catch(() => undefined);
  } finally {
    await context.close();
  }
}

/** Both ways across a wide screen: the panel's width stands still, the conversation has the rest, the last moment is the settled one. */
function wide(name, seen, opening, right) {
  check(`${name}: it moves`, seen.moved && seen.easing !== undefined && seen.left === 0, seen);
  if (!seen.moved) return;
  const { steps, end } = seen;
  const full = steps[0].panel.width;
  check(`${name}: the panel keeps one width`, steps.every((s) => near(s.panel.width, full)) && full > 300, steps.map((s) => s.panel.width));
  check(`${name}: the page inside keeps one width`, steps.every((s) => s.frame === steps[0].frame), steps.map((s) => s.frame));
  check(`${name}: the conversation has what is left`, steps.every((s) => (right ? near(s.chat.left, s.panel.right) : near(s.chat.right, s.panel.left))),
    steps.map((s) => [s.chat, s.panel]));
  const widths = steps.map((s) => s.chat.width - s.cv.width);
  check(`${name}: the conversation changes steadily`, widths.every((w, i) => i === 0 || (opening ? w <= widths[i - 1] : w >= widths[i - 1]))
    && Math.abs(widths[5] - widths[0]) > 300, widths);
  // 0 while the page is still being read — the first opening of a page.
  check(`${name}: nothing jumps at the end`, near(steps[5].chat.width, end.chat.width) && (!opening || (near(full, end.panel.width) && [0, end.frame].includes(steps[5].frame))),
    { last: steps[5], end });
}

await screenOf('wide', {}, async (page, shot) => {
  await walk(page, CARD);
  await page.waitForFunction(() => document.querySelector('[data-testid=canvas-frame]')?.getAttribute('src'));
  await page.waitForTimeout(300);
  await shot('open');
  const served = framesServed;
  const text = await page.evaluate(() => document.querySelector('#workspace').innerText.slice(0, 200));
  const closing = await walk(page, CLOSE);
  wide('wide closing', closing, false);
  check('wide closing: what it shows stays', closing.steps?.every((s) => s.text === text), closing.steps?.map((s) => s.text));
  wide('wide opening', await walk(page, CARD), true);
  await page.waitForTimeout(300);
  check('wide: the page is not loaded again', framesServed === served, { served, framesServed });

  // Turned back on its way, by the real clock.
  const turned = await page.evaluate(async ([close, card]) => {
    const left = () => document.querySelector('#workspace').getBoundingClientRect().left;
    const at = document.querySelector('#workspace').getAnimations.bind(document.querySelector('#workspace'));
    document.querySelector(close).click();
    await Promise.resolve();
    const [motion] = at();
    motion.pause(); motion.currentTime = 80;
    const before = left();
    motion.play();
    document.querySelector(card).click();
    await Promise.resolve();
    const after = left();
    const same = at()[0] === motion;
    await motion.finished;
    await new Promise((r) => { requestAnimationFrame(() => requestAnimationFrame(r)); });
    return { before, after, same, open: document.querySelector('.cv').dataset.workspaceOpen, inert: document.querySelector('#workspace').inert };
  }, [CLOSE, CARD]);
  check('wide: pressed again it turns back from where it stands', turned.same && Math.abs(turned.before - turned.after) < 60 && turned.open === 'true' && !turned.inert, turned);

  await page.click('#workspaceFullBtn');
  await page.waitForTimeout(100);
  const whole = await page.evaluate(() => document.querySelector('#workspace').getBoundingClientRect().width);
  const fromFull = await walk(page, CLOSE);
  wide('full screen closing', fromFull, false);
  check('full screen closing: it leaves at the whole width', near(fromFull.steps?.[0].panel.width, whole), { whole, first: fromFull.steps?.[0] });

  // The width a person drags to is the width it comes back at.
  await walk(page, CARD);
  const grip = await page.locator('#chatPaneGrip').boundingBox();
  await page.mouse.move(grip.x + 3, 400);
  await page.mouse.down();
  await page.mouse.move(grip.x - 120, 400, { steps: 4 });
  await page.mouse.up();
  const dragged = await page.evaluate(() => document.querySelector('#chatPane').getBoundingClientRect().width);
  await walk(page, CLOSE);
  const again = await walk(page, CARD);
  wide('dragged opening', again, true);
  check('dragged opening: at the width it was given', near(again.end.chat.width, dragged), { dragged, end: again.end });

  // Another conversation: the panel the first one left open is gone at once.
  const swapped = await page.evaluate(async () => {
    let seen = 0;
    const plain = Element.prototype.animate;
    Element.prototype.animate = function animate(...a) { if (this.id === 'workspace') seen++; return plain.apply(this, a); };
    history.pushState(null, '', '/session/two');
    window.dispatchEvent(new PopStateEvent('popstate'));
    await new Promise((r) => { setTimeout(r, 500); });
    Element.prototype.animate = plain;
    return { seen, open: document.querySelector('.cv').dataset.workspaceOpen, path: location.pathname };
  });
  check('wide: another conversation starts without a motion', swapped.seen === 0 && swapped.open === 'false', swapped);
});

await screenOf('chat on the right', { settings: { chatSide: 'right' } }, async (page, shot) => {
  wide('right opening', await walk(page, CARD), true, true);
  await shot('open');
  wide('right closing', await walk(page, CLOSE), false, true);
});

await screenOf('beside the work pane', { width: 1200, workPane: true }, async (page) => {
  const opening = await walk(page, CARD);
  wide('work pane steps aside', opening, true);
  check('work pane steps aside: it does', opening.steps?.[0].slot > 200 && opening.end.slot === 0, [opening.steps?.[0].slot, opening.end.slot]);
  const closing = await walk(page, CLOSE);
  check('work pane comes back as the panel leaves', closing.moved && closing.end.slot > 200 && near(closing.end.chat.width, closing.end.cv.width), closing.end);
});

await screenOf('phone', { width: 390, height: 844 }, async (page, shot) => {
  const opening = await walk(page, CARD);
  check('phone opening: it covers the conversation from the right', opening.moved && near(opening.steps[0].panel.left, 390) && near(opening.steps[5].panel.left, 0)
    && opening.steps.every((s) => s.chat.height === 844), opening.steps?.map((s) => [s.panel.left, s.chat.height]));
  check('phone opening: nothing jumps at the end', near(opening.steps?.[5].panel.height, opening.end.panel.height), opening);
  await shot('open');
  const closing = await walk(page, CLOSE);
  check('phone closing: at the height it had, off to the right', closing.moved && near(closing.steps[0].panel.height, opening.end.panel.height)
    && near(closing.steps[5].panel.left, 390) && closing.end.chat.height === 844, closing);
});

await screenOf('less motion', { reducedMotion: 'reduce' }, async (page) => {
  const opening = await walk(page, CARD);
  check('less motion: it stands at once', !opening.moved && opening.end.panel.width > 300, opening);
  const closing = await walk(page, CLOSE);
  check('less motion: it is gone at once', !closing.moved && near(closing.end.chat.width, closing.end.cv.width), closing);
});

if (process.env.ARRIVES) {
  await screenOf('arrives', { session: 'live' }, async (page) => {
    await page.evaluate(() => {
      window.slides = 0;
      const plain = Element.prototype.animate;
      Element.prototype.animate = function animate(...a) { if (this.id === 'workspace') window.slides++; return plain.apply(this, a); };
    });
    live({ seq: 50, type: 'workflow.started', workflowId: 'w9' });
    live(canvasOf('w9', 51));
    await page.waitForFunction(() => document.querySelector('.cv').dataset.workspaceOpen === 'true');
    await page.waitForTimeout(500);
    const seen = await page.evaluate(() => ({ slides: window.slides, folding: document.querySelectorAll('[data-folding]').length }));
    check('arrives: what the agent opens slides in', seen.slides === 1 && seen.folding === 0, seen);
  });
}

console.log(`${passed} passed, ${failures.length} failed; screenshots in ${out}`);
process.exit(failures.length > 0 ? 1 : 0);
