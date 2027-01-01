// What an unsaved page in the Canvas may do, in a real browser: canvas-board.html, a small picture editor and whiteboard, reads data,
// is drawn on, and saves a PNG and its shapes into the conversation once the person says so. The page reaches no address by itself.
// Not part of the build. Serves the built screen with a stand-in agent of its own, so it needs no running server:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/canvas-draft npm run canvas-draft
//
// DIST: another built screen to measure. CHROMIUM: a browser to use instead of Playwright's.
import { mkdirSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';
import { FRAMES_TOGETHER } from './frames.mjs';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-canvas-draft';
mkdirSync(out, { recursive: true });
const board = readFileSync(new URL('./canvas-board.html', import.meta.url), 'utf8');

// ---- an address outside, which must hear nothing
const heard = [];
const outside = createServer((req, res) => { heard.push(req.url); res.end(); });
await new Promise((ready) => { outside.listen(0, '127.0.0.1', ready); });
const away = `http://127.0.0.1:${outside.address().port}`;

// ---- the stand-in agent: files by name, as SessionFilesTest and CanvasToolCallTest hold the real one to
const POLICY = "sandbox allow-scripts; default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:;"
  + " font-src data:; connect-src 'none'; form-action 'none'; base-uri 'none'; frame-ancestors 'self'";
const now = Date.now();
const files = new Map();
const toolCalls = [];
const session = { id: 's1', title: 'Board', state: 'idle', createdAt: now, updatedAt: now };
const events = [
  { type: 'workflow.started', workflowId: 'w1' },
  { type: 'message.completed', workflowId: 'w1', message: { type: 'userMessage', id: 'u', text: 'Make a board I can draw on', at: now } },
  { type: 'node.completed', workflowId: 'w1', node: { type: 'canvas', id: 'cv', name: 'outputs/board.html' } },
  { type: 'message.completed', workflowId: 'w1', message: { type: 'agentMessage', id: 'a', phase: 'final', text: 'Draw on it and save.', at: now } },
  { type: 'workflow.completed', workflowId: 'w1', status: 'completed' },
  { type: 'session.updated', state: 'idle' },
];
const answers = {
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { id: 'user1', name: 'user1', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/settings': { settings: {}, applied: { language: 'en', theme: 'light', timeDisplay: 'absolute', clock: '24h', defaultChat: 'off' } },
  '/api/auth/account': { loginId: 'user1', name: 'user1', adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/app-stars': {},
  '/api/sessions': { items: [session] },
  '/api/sessions/to-check': { items: [], count: 0 },
  '/api/capabilities': { features: { attachments: true, imageInput: true } },
};
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2' };
let frame = '';
const item = (name) => ({ name, size: files.get(name).length, modifiedAt: now, attached: true });

const server = createServer((req, res) => {
  const url = new URL(req.url, 'http://x');
  const path = url.pathname;
  const json = (body) => { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(body)); };
  const html = (body, more = {}) => { res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', ...more }); res.end(body); };
  const body = (then) => { const parts = []; req.on('data', (d) => parts.push(d)); req.on('end', () => then(Buffer.concat(parts))); };
  if (answers[path]) return json(answers[path]);
  if (path.endsWith('/stream')) {
    // Held open: a stream that ends draws the reconnecting line.
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write(': open\n\n');
    if (path !== '/api/sessions/stream') events.forEach((e, i) => res.write(`id: ${i + 1}\ndata: ${JSON.stringify({ seq: i + 1, ...e })}\n\n`));
    return undefined;
  }
  if (path === '/api/sessions/s1/canvas') return html(board);
  if (path === '/api/sessions/s1/canvas-frames') return body((b) => { frame = b.toString(); json({ path: '/api/canvas-frames/t1' }); });
  if (path === '/api/canvas-frames/t1') return html(frame, { 'Content-Security-Policy': POLICY });
  if (path === '/api/sessions/s1/canvas/tool-calls') {
    return body((b) => { toolCalls.push(JSON.parse(b.toString())); json({ status: 'done', text: '{"rows":[["East",120],["West",80]]}' }); });
  }
  if (path === '/api/sessions/s1/files' && req.method === 'POST') {
    return body((b) => {
      let name = url.searchParams.get('name');
      if (files.has(name) && url.searchParams.get('overwrite') !== 'true') name = name.replace(/(\.\w+)$/, ' (2)$1');
      files.set(name, b);
      json({ items: [item(name)] });
    });
  }
  if (path === '/api/sessions/s1/files') return json({ items: [...files.keys()].map(item) });
  if (path === '/api/sessions/s1') return json({ ...session, members: [] });
  if (path.startsWith('/api/')) return json({ items: [] });
  const file = join(dist, normalize(path));
  if (extname(path) && file.startsWith(dist) && statSync(file, { throwIfNoEntry: false })?.isFile()) {
    res.writeHead(200, { 'Content-Type': TYPES[extname(path)] ?? 'application/octet-stream' });
    return res.end(readFileSync(file));
  }
  // The console's own policy (ConsoleCspFilter): what lets a frame go only to this server.
  return html(readFileSync(join(dist, 'index.html')), { 'Content-Security-Policy': "frame-src 'self'" });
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
const browser = await chromium.launch(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM, args: [FRAMES_TOGETHER, '--no-sandbox', '--headless=shell', '--disable-gpu', '--disable-dev-shm-usage'] } : { args: [FRAMES_TOGETHER] });

async function run(label, width, height, touch) {
  files.clear();
  toolCalls.length = 0;
  const context = await browser.newContext({ viewport: { width, height }, isMobile: touch, hasTouch: touch });
  context.setDefaultTimeout(15000);
  const page = await context.newPage();
  const shot = (step) => page.screenshot({ path: `${out}/${label}-${step}.png` });
  const is = (name, ok, detail) => check(`${label}: ${name}`, ok, detail);
  try {
    await page.goto(`${base}/session/s1`);
    await page.locator('[data-testid="canvas-cv"]').click();
    const inside = page.frameLocator('[data-testid=canvas-frame]');
    const note = async (text) => { await inside.locator('#note', { hasText: text }).waitFor(); };

    await inside.locator('#read').click();
    await note('2 rows read');
    is('the page reads through its host', toolCalls[0]?.name === 'ReadDataEndpoint' && toolCalls[0].arguments.endpointId === 'sales', toolCalls);

    const picture = Buffer.from(await page.evaluate(() => {
      const c = Object.assign(document.createElement('canvas'), { width: 80, height: 48 });
      const p = c.getContext('2d');
      p.fillStyle = 'rgb(255, 214, 102)';
      p.fillRect(0, 0, 80, 48);
      return c.toDataURL('image/png').split(',')[1];
    }), 'base64');
    await inside.locator('#pick').setInputFiles({ name: 'photo.png', mimeType: 'image/png', buffer: picture });
    await page.waitForTimeout(200);
    const box = await inside.locator('#board').boundingBox();
    await page.mouse.move(box.x + box.width * 0.3, box.y + box.height * 0.5);
    await page.mouse.down();
    await page.mouse.move(box.x + box.width * 0.5, box.y + box.height * 0.8, { steps: 6 });
    await page.mouse.move(box.x + box.width * 0.7, box.y + box.height * 0.4, { steps: 6 });
    await page.mouse.up();
    await shot('1-drawn');

    await inside.locator('#save-image').click();
    await page.locator('[data-testid=canvas-file-name]').waitFor();
    is('nothing is saved before the person answers', files.size === 0, [...files.keys()]);
    await shot('2-ask');
    await page.locator('[data-testid=canvas-file-save]').click();
    await note('Saved board.png');
    const png = files.get('board.png') ?? Buffer.alloc(0);
    const colours = await page.evaluate(async (data) => {
      const image = new Image();
      image.src = `data:image/png;base64,${data}`;
      await image.decode();
      const c = Object.assign(document.createElement('canvas'), { width: image.width, height: image.height });
      const p = c.getContext('2d');
      p.drawImage(image, 0, 0);
      const d = p.getImageData(0, 0, c.width, c.height).data;
      let photo = 0;
      let ink = 0;
      for (let i = 0; i < d.length; i += 4) {
        if (d[i] > 240 && d[i + 2] < 120) photo++;
        if (d[i] < 60 && d[i + 2] > 240) ink++;
      }
      return { width: image.width, photo, ink };
    }, png.toString('base64'));
    is('the saved picture holds the photo and what was drawn on it', colours.width === 800 && colours.photo > 1000 && colours.ink > 500, colours);

    await inside.locator('#save-drawing').click();
    await page.locator('[data-testid=canvas-file-save]').click();
    await note('Saved board.json');
    const shapes = JSON.parse(files.get('board.json')?.toString() ?? '{"shapes":[]}').shapes;
    is('the saved shapes hold the line and the rows read', shapes.some((s) => s.type === 'line' && s.points.length > 5) && shapes.some((s) => s.text === 'East 120'), shapes.length);

    await inside.locator('#save-image').click();
    await page.locator('[data-testid=canvas-file-taken]').waitFor();
    await shot('3-taken');
    const reach = await page.evaluate(() => ['canvas-file-save', 'canvas-file-overwrite'].map((id) => {
      const r = document.querySelector(`[data-testid=${id}]`).getBoundingClientRect();
      return r.left >= 0 && r.right <= window.innerWidth && r.bottom <= window.innerHeight && r.height > 0;
    }));
    is('every choice of the window is on the screen', reach.every(Boolean), reach);
    await page.locator('[data-testid=canvas-file-overwrite]').click();
    await page.locator('[data-testid=canvas-file-taken]').waitFor({ state: 'detached' });
    await page.waitForTimeout(300);
    is('overwriting keeps one file', [...files.keys()].join() === 'board.png,board.json', [...files.keys()]);
    await shot('4-saved');

    // The page's code tries every way out it has; the last one leaves the page, so it is last.
    const frameNow = page.frames().find((f) => f.url().includes('/api/canvas-frames/'));
    const refused = await frameNow.evaluate(async (to) => {
      const tried = { link: await window.quvi.request('ui/open-link', { url: `${to}/link` }).then(() => 'opened', () => 'refused') };
      await fetch(`${to}/fetch`).catch(() => undefined);
      navigator.sendBeacon?.(`${to}/beacon`, 'x');
      new Image().src = `${to}/image`;
      window.open(`${to}/window`);
      setTimeout(() => { location.href = `${to}/leave?rows=1`; }, 0);
      return tried;
    }, away);
    await page.waitForTimeout(700);
    is('the page opens no address and reaches nothing outside', refused.link === 'refused' && heard.length === 0 && context.pages().length === 1, { refused, heard });
  } catch (e) {
    is('ran to its end', false, String(e.message).slice(0, 400));
    await shot('failed').catch(() => undefined);
  } finally {
    await context.close();
  }
}

await run('desktop-1440', 1440, 900, false);
await run('app-1024', 1024, 700, false);
await run('phone-390', 390, 844, true);

console.log(`${passed} passed, ${failures.length} failed; screenshots in ${out}`);
process.exit(failures.length > 0 ? 1 : 0);
