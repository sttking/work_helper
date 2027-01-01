// On a phone, nothing of the conversation covers the work pane or the result panel, and the composer is never cut off. A real
// browser measures it, because jsdom lays nothing out. Not part of the build. Serves the built screen with a stand-in agent of
// its own, so it needs no running server:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/phone-panes npm run phone-panes
//
// DIST: another built screen to measure. CHROMIUM: a browser to use instead of Playwright's.
import { mkdirSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-phone-panes';
mkdirSync(out, { recursive: true });

// ---- the stand-in agent
const now = Date.now();
const STATES = ['idle', 'running', 'asking', 'followups'];
const sessions = Array.from({ length: 24 }, (_, i) => ({
  id: STATES[i] ?? `s${i}`, title: `Conversation ${i + 1}`, state: i === 1 ? 'running' : 'idle', createdAt: now - i * 36e5, updatedAt: now - i * 36e5,
}));
const report = `<!doctype html><meta charset="utf-8"><body style="font:16px sans-serif"><h2>Report</h2>${
  Array.from({ length: 40 }, (_, i) => `<p>Row ${i + 1}</p>`).join('')}`;

function eventsOf(kind) {
  const events = [];
  const add = (e) => events.push({ seq: events.length + 1, ...e });
  const ask = (w) => {
    add({ type: 'workflow.started', workflowId: w });
    add({ type: 'message.completed', workflowId: w, message: { type: 'userMessage', id: `u-${w}`, text: 'Compare sales by branch', at: now } });
  };
  ask('w1');
  add({ type: 'node.completed', workflowId: 'w1', node: { type: 'canvas', id: 'cv', name: 'outputs/report.html' } });
  add({ type: 'node.completed', workflowId: 'w1', node: { type: 'file', id: 'f', name: 'outputs/report.html', size: 2048 } });
  add({ type: 'message.completed', workflowId: 'w1', message: { type: 'agentMessage', id: 'a', phase: 'final', text: 'Branch A sold the most. '.repeat(12), at: now } });
  if (kind === 'followups') {
    add({ type: 'node.completed', workflowId: 'w1', node: { type: 'followUps', id: 'fu', questions: ['Why did branch C fall?', 'Compare with last year'] } });
  }
  add({ type: 'workflow.completed', workflowId: 'w1', status: 'completed' });
  if (kind === 'running' || kind === 'asking') {
    ask('w2');
    add(kind === 'running'
      ? { type: 'node.started', workflowId: 'w2', node: { type: 'toolCall', id: 't', name: 'ExecuteSql', state: 'run', startedAt: now } }
      : { type: 'node.completed', workflowId: 'w2', node: { type: 'confirmation', id: 'k', tool: 'send', summary: ['Send the report'], state: 'waiting', origin: 'declared', expiresAt: now + 36e5 } });
    add({ type: 'session.updated', state: kind });
  } else {
    add({ type: 'session.updated', state: 'idle' });
  }
  return events;
}

const answers = {
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { id: 'user1', name: 'user1', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/settings': { settings: {}, applied: { language: 'en', theme: 'light', timeDisplay: 'absolute', clock: '24h', defaultChat: 'off' } },
  '/api/auth/account': { loginId: 'user1', name: 'user1', adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/app-stars': {},
  '/api/sessions': { items: sessions },
  '/api/sessions/to-check': { items: [], count: 0 },
  '/api/capabilities': { features: { attachments: true, imageInput: true } },
};
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2' };
let frame = '';

const server = createServer((req, res) => {
  const path = new URL(req.url, 'http://x').pathname;
  const json = (body) => { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(body)); };
  const html = (body) => { res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' }); res.end(body); };
  if (answers[path]) return json(answers[path]);
  const one = /^\/api\/sessions\/([^/]+)(\/.*)?$/.exec(path);
  if (path === '/api/sessions/stream' || one?.[2] === '/stream') {
    // Held open: a stream that ends draws the reconnecting line.
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write(': open\n\n');
    if (one[2]) eventsOf(one[1]).forEach((e) => res.write(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
    return undefined;
  }
  if (one?.[2] === '/canvas') return html(report);
  if (one?.[2] === '/canvas-frames') {
    let body = '';
    req.on('data', (d) => { body += d; });
    req.on('end', () => { frame = body; json({ path: '/canvas-frame' }); });
    return undefined;
  }
  if (path === '/canvas-frame') return html(frame);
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

/** What stands over `selector`, point by point. The rail's fold button lies on the head row, which leaves it room, and a wide
 * screen's width grip on the seam. */
const covering = (selector) => {
  const el = document.querySelector(selector);
  const r = el.getBoundingClientRect();
  const over = {};
  for (let y = r.top + 2; y < r.bottom; y += 8) {
    for (let x = r.left + 2; x < r.right; x += 8) {
      const top = document.elementFromPoint(x, y);
      if (top && (el.contains(top) || top.closest('.gnb, .chat-pane-grip'))) continue;
      const name = top ? top.id || String(top.className) || top.tagName : 'outside the screen';
      over[name] = (over[name] ?? 0) + 1;
    }
  }
  return { top: r.top, bottom: r.bottom, over };
};
const pressable = (selector) => {
  const el = document.querySelector(selector);
  const r = el.getBoundingClientRect();
  const top = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
  return { ok: r.height > 0 && r.top >= 0 && r.bottom <= window.innerHeight && el.contains(top), top: r.top, bottom: r.bottom };
};

/** A pane that still slides in or out (frontend/src/shell/fold.ts) is not yet where it is to be measured. */
const settled = (page) => page.waitForFunction(() => !document.querySelector('[data-folding]'));

const browser = await chromium.launch(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM, args: ['--no-sandbox', '--headless=shell', '--disable-gpu', '--disable-dev-shm-usage'] } : {});

async function measure(width, height, state) {
  const name = `${width}x${height} ${state}`;
  const shot = (step) => page.screenshot({ path: `${out}/${width}x${height}-${state}-${step}.png` });
  const context = await browser.newContext({ viewport: { width, height }, isMobile: true, hasTouch: true });
  context.setDefaultTimeout(15000);
  const page = await context.newPage();
  try {
    await page.goto(`${base}/session/${state}`);
    const card = page.locator('.message-list [data-testid^="canvas-"], .message-list [data-testid^="file-"]').first();
    await card.waitFor();
    const phone = width < 768;

    if (phone) {
      await page.tap('#questionInput');
      await page.tap('[data-testid=open-work-pane]');
      await page.waitForSelector('[data-testid=work-pane]');
      await settled(page);
      const work = await page.evaluate(covering, '.work-pane');
      check(`${name}: nothing covers the work pane`, Object.keys(work.over).length === 0 && work.bottom === height, work);
      check(`${name}: the composer keeps no focus under the work pane`, await page.evaluate(() => document.activeElement?.id !== 'questionInput'));
      await page.evaluate(() => { const list = document.querySelector('.work-pane__body'); list.scrollTop = list.scrollHeight; });
      const last = await page.evaluate(pressable, '.work-row:last-child .work-row__title');
      check(`${name}: the last conversation of the work pane can be pressed`, last.ok, last);
      await shot('work-pane');
      await page.tap('[data-testid=work-pane-close]');
    }

    await card.scrollIntoViewIfNeeded();
    await card.tap();
    await page.waitForSelector('[data-testid=canvas-frame]');
    await page.waitForTimeout(300);
    await settled(page);
    const panel = await page.evaluate(covering, '#workspace');
    check(`${name}: nothing covers the result panel`, Object.keys(panel.over).length === 0, panel);
    await shot('result-panel');
    if (!phone) {
      const box = await page.locator('#chatPane').boundingBox();
      check(`${name}: on a wide screen the conversation stands beside the panel`, box.height === height && box.width > 0 && panel.bottom === height, { box, panel });
      check(`${name}: on a wide screen there is no strip`, !(await page.locator('[data-testid=chat-dock-expand]').isVisible()));
      return;
    }
    check(`${name}: the conversation leaves the result panel all but one row`, height - panel.bottom <= 48, panel);

    const ask = page.locator('[data-testid=chat-dock-ask]');
    if (await ask.count() > 0) {
      await ask.tap();
      await page.waitForTimeout(150);
    }
    const send = await page.evaluate(pressable, '#questionSubmitBtn');
    check(`${name}: the whole composer is on the screen`, send.ok, send);
    const beside = await page.evaluate(covering, '#workspace');
    check(`${name}: the result panel keeps half the screen beside the composer`, beside.bottom >= height / 2 && Object.keys(beside.over).length === 0, beside);
    await shot('composer');
    const waits = page.locator('[data-testid=dock-waiting]');
    check(`${name}: the strip says that something waits only while it does`, await waits.count() === (state === 'asking' ? 1 : 0));
    if (state === 'asking') {
      await waits.tap();
      await page.waitForTimeout(900);
      const run = page.locator('[data-testid=confirm-run]');
      await run.scrollIntoViewIfNeeded();
      const open = await page.evaluate(pressable, '[data-testid=confirm-run]');
      check(`${name}: the waiting card opens from the strip and can be answered`, open.ok, open);
      await shot('card');
    }

    await page.tap('[data-testid=chat-dock-expand]');
    await page.waitForTimeout(150);
    await settled(page);
    const chat = await page.evaluate(covering, '#chatPane');
    check(`${name}: expanding brings the whole conversation back`, chat.top === 0 && chat.bottom === height && !(await ask.isVisible()), chat);
  } catch (e) {
    check(`${name}: ran to its end`, false, String(e.message).slice(0, 300));
    await shot('failed').catch(() => undefined);
  } finally {
    await context.close();
  }
}

// Upright, upright with the keyboard up, on its side, and one wide screen.
const SIZES = [[360, 740], [390, 844], [430, 932], [360, 400], [390, 460], [667, 375], [1024, 700]];
const jobs = SIZES.flatMap(([w, h]) => STATES.map((s) => [w, h, s]));
await Promise.all(Array.from({ length: 2 }, async () => { while (jobs.length > 0) await measure(...jobs.shift()); }));

console.log(`${passed} passed, ${failures.length} failed; screenshots in ${out}`);
process.exit(failures.length > 0 ? 1 : 0);
