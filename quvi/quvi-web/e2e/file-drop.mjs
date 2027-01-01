// A file dropped anywhere on the conversation screen attaches — over the page in the Canvas too, which hears a drag instead of the
// screen — and one dropped where nothing takes it is not opened by the browser. A real browser drags real files, because jsdom has
// no frames, no layout and no default action for a drop. Not part of the build. Serves the built screen with a stand-in agent of
// its own, so it needs no running server:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/file-drop npm run file-drop
//
// DIST: another built screen to check. CHROMIUM: a browser to use instead of Playwright's. UI_LANG, THEME: of the screenshots (`ko`, `dark`).
import { mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { basename, extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';
import { FRAMES_TOGETHER } from './frames.mjs';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-file-drop';
mkdirSync(out, { recursive: true });
const made = (name, body) => { const path = join(out, name); writeFileSync(path, body); return path; };
const CSV = made('sales.csv', 'region,sales\nA,1\n');
const NOTES = made('notes.txt', 'notes');
const BLOCKED = made('setup.exe', 'MZ');
const LARGE = made('large.txt', 'x'.repeat(3000));

// ---- the stand-in agent
const now = Date.now();
const LANG = process.env.UI_LANG ?? 'en';
const THEME = process.env.THEME ?? 'light';
const report = `<!doctype html><meta charset="utf-8"><body style="font:16px sans-serif"><h2>Report</h2>${
  Array.from({ length: 40 }, (_, i) => `<p>Row ${i + 1}</p>`).join('')}`;
const events = [
  { type: 'workflow.started', workflowId: 'w1' },
  { type: 'message.completed', workflowId: 'w1', message: { type: 'userMessage', id: 'u', text: 'Compare sales by branch', at: now } },
  { type: 'node.completed', workflowId: 'w1', node: { type: 'canvas', id: 'cv', name: 'outputs/report.html' } },
  { type: 'message.completed', workflowId: 'w1', message: { type: 'agentMessage', id: 'a', phase: 'final', text: 'Branch A sold the most. '.repeat(12), at: now } },
  { type: 'workflow.completed', workflowId: 'w1', status: 'completed' },
];
const asking = [
  ...events.slice(0, 4),
  { type: 'node.completed', workflowId: 'w1', node: {
    type: 'confirmation', id: 'k', tool: 'EditSettings', summary: ['Change the logo'], state: 'waiting', origin: 'declared', expiresAt: now + 36e5,
    changes: [{ target: 'favicon', from: '(none)', to: '(pick)', picture: { field: 'favicon', pick: 'wanted' } }] } },
];
const room = (id, canWrite) => ({
  id, kind: 'group', name: 'Sales', people: [{ id: 'user1', name: 'user1' }, { id: 'user2', name: 'user2' }], size: 2, canWrite, canInvite: true,
  canLeave: true, agentsRead: false, canChangeAgentAccess: true,
});
const answers = {
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { id: 'user1', name: 'user1', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/settings': { settings: {}, applied: {
    language: LANG, theme: THEME, timeDisplay: 'absolute', clock: '24h', defaultChat: 'off' } },
  '/api/auth/account': { loginId: 'user1', name: 'user1', adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/app-stars': {},
  '/api/sessions/to-check': { items: [], count: 0 },
  '/api/rooms/open': room('open', true),
  '/api/rooms/closed': room('closed', false),
};
const session = (id) => ({ id, title: 'Sales by branch', state: 'idle', createdAt: now, updatedAt: now, members: [] });
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2' };
let frame = '';

const server = createServer((req, res) => {
  const url = new URL(req.url, 'http://x');
  const path = url.pathname;
  const json = (body) => { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(body)); };
  const html = (body) => { res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' }); res.end(body); };
  if (answers[path]) return json(answers[path]);
  if (path === '/api/capabilities') {
    return json({ features: { attachments: !(req.headers.referer ?? '').includes('no-files'), imageInput: true,
      attachmentLimits: { maxFiles: 20, maxFileBytes: 2048, blockedExtensions: ['exe'] } } });
  }
  if (path === '/api/sessions' && req.method === 'POST') return json(session('fresh'));
  if (path === '/api/sessions') return json({ items: [session('idle')] });
  if (/^\/api\/rooms\/[^/]+\/messages$/.test(path)) {
    return json({ messages: [{ id: 'm', type: 'message', authorId: 'user2', authorName: 'user2', text: 'The figures are in.', at: now }] });
  }
  if (req.method === 'POST' && /\/files$/.test(path)) {
    const name = url.searchParams.get('name');
    req.resume();
    return json(path.startsWith('/api/rooms/') ? { id: name, name, size: 5 } : { items: [{ name, size: 5, attached: true }] });
  }
  const one = /^\/api\/sessions\/([^/]+)(\/.*)?$/.exec(path);
  if (path === '/api/sessions/stream' || one?.[2] === '/stream') {
    // Held open: a stream that ends draws the reconnecting line.
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write(': open\n\n');
    if (one[2] && one[1] !== 'fresh') {
      [...(one[1] === 'asking' ? asking : events), { type: 'session.updated', state: one[1] === 'asking' ? 'asking' : 'idle' }]
        .forEach((e, i) => res.write(`id: ${i + 1}\ndata: ${JSON.stringify({ seq: i + 1, ...e })}\n\n`));
    }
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
  if (one && !one[2]) return json(session(one[1]));
  if (path.startsWith('/api/')) return json({ items: [] });
  const file = join(dist, normalize(path));
  if (extname(path) && file.startsWith(dist) && statSync(file, { throwIfNoEntry: false })?.isFile()) {
    res.writeHead(200, { 'Content-Type': TYPES[extname(path)] ?? 'application/octet-stream' });
    return res.end(readFileSync(file));
  }
  // The server bakes the person's language and theme into the page.
  return html(readFileSync(join(dist, 'index.html'), 'utf8').replace(/<html[^>]*>/, `<html lang="${LANG}" data-theme="${THEME}">`));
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
const launch = () => chromium.launch(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM, args: [FRAMES_TOGETHER, '--no-sandbox', '--headless=shell', '--disable-gpu', '--disable-dev-shm-usage'] } : { args: [FRAMES_TOGETHER] });

/** Opens `path`, runs `body` with what drags and looks, and reports what went wrong under `name`. */
async function scene(name, path, body, size = { width: 1280, height: 800 }) {
  const browser = await launch();
  const context = await browser.newContext({ viewport: size });
  context.setDefaultTimeout(8000);
  const page = await context.newPage();
  const uploads = [];
  page.on('request', (r) => {
    if (r.method() === 'POST' && /\/files\?/.test(r.url())) uploads.push(new URL(r.url()).searchParams.get('name'));
  });
  const cdp = await context.newCDPSession(page);
  const send = (type, [x, y], data) => cdp.send('Input.dispatchDragEvent', { type, x, y, data: { items: [], files: [], dragOperationsMask: 1, ...data } });
  const middle = async (where) => {
    if (Array.isArray(where)) return where;
    const b = await page.locator(where).first().boundingBox();
    return [Math.round(b.x + b.width / 2), Math.round(b.y + b.height / 2)];
  };
  const held = { files: [CSV] };
  const on = {
    page, uploads, at: (what) => `${name}: ${what}`,
    shot: (step) => page.screenshot({ path: join(out, `${name}-${step}.png`) }),
    marked: () => page.locator('[data-testid=file-drop]').isVisible(),
    /** The drag comes in from outside the window straight to `where`, then moves on through the rest, a step at a time. */
    drag: async (places, data = held) => {
      let first = true;
      for (const where of [places].flat(Array.isArray(places) && typeof places[0] === 'number' ? 0 : 1)) {
        const p = await middle(where);
        if (first) await send('dragEnter', p, data);
        first = false;
        for (let i = 0; i < 4; i++) { await send('dragOver', [p[0] + i, p[1]], data); await page.waitForTimeout(40); }
      }
    },
    drop: async (where, data = held) => {
      const p = await middle(where);
      // As Chromium on Linux does with a real mouse: the pointer moves once more right before the drop.
      await page.mouse.move(p[0] + 3, p[1]);
      await send('drop', [p[0] + 3, p[1]], data);
      await page.waitForTimeout(400);
    },
    openCanvas: async () => {
      await page.locator('.message-list [data-testid^="canvas-"]').first().click();
      await page.waitForSelector('[data-testid=canvas-frame]');
      await page.waitForTimeout(500);
    },
    /** One file let go at `where` attaches: the screen said so, the file went up, the mark is gone and no tab opened. */
    attaches: async (what, where, via = []) => {
      const before = uploads.length;
      await on.drag([...via, where]);
      check(on.at(`${what} says it can be dropped`), await on.marked());
      // On the empty screen the conversation is made first.
      const up = page.waitForRequest((r) => r.method() === 'POST' && /\/files\?/.test(r.url())).catch(() => undefined);
      await on.drop(where);
      await up;
      check(on.at(`${what} attaches`), uploads.length === before + 1 && uploads.at(-1) === basename(CSV), uploads);
      check(on.at(`${what} leaves no mark and no tab`), !(await on.marked()) && context.pages().length === 1, context.pages().map((p) => p.url()));
    },
    /** Let go at `where` nothing attaches and nothing opens, and the screen never offered it. */
    refuses: async (what, where, data = held) => {
      const before = uploads.length;
      await on.drag([where], data);
      check(on.at(`${what} offers nothing`), !(await on.marked()));
      await on.drop(where, data);
      check(on.at(`${what} takes nothing and opens nothing`), uploads.length === before && context.pages().length === 1,
        { uploads, tabs: context.pages().map((p) => p.url()) });
    },
  };
  try {
    await page.goto(`${base}${path}`);
    await page.waitForSelector('.cv');
    await page.waitForTimeout(600);
    await body(on);
  } catch (e) {
    check(on.at('ran to its end'), false, String(e.message).slice(0, 300));
    await on.shot('failed').catch(() => undefined);
  } finally {
    await browser.close();
  }
}

const RAIL = '.gnb';
const FRAME = '[data-testid=canvas-frame]';
const scenes = [
  ['conversation', '/session/idle', async (on) => {
    await on.drag(['#messageArea']);
    await on.shot('over');
    await on.attaches('the messages', '#messageArea');
    await on.attaches('the head', '.chat-pane-header');
    await on.attaches('the input', '#questionInput');
    await on.shot('dropped');
    await on.drag(['#messageArea', RAIL]);
    check(on.at('the mark goes on the rail'), !(await on.marked()));
    await on.refuses('the rail', RAIL);
    await on.refuses('dragged text', '#messageArea', { files: [], items: [{ mimeType: 'text/plain', data: 'words' }] });
  }],
  ...['#questionInput', '#messageArea'].map((where) => [`same-gate-${where.slice(1)}`, '/session/idle', async (on) => {
    const files = { files: [CSV, NOTES, BLOCKED, LARGE] };
    await on.drag([where], files);
    await on.drop(where, files);
    check(on.at('takes the two it may'), on.uploads.join() === 'sales.csv,notes.txt', on.uploads);
    const said = (await on.page.locator('.toast').allInnerTexts()).join(' ');
    check(on.at('names the two refused'), said.includes('setup.exe') && said.includes('large.txt'), said);
  }]),
  ['canvas', '/session/idle', async (on) => {
    await on.openCanvas();
    await on.drag([FRAME]);
    await on.shot('over');
    await on.attaches('the page, come in right over it', FRAME);
    await on.attaches('the page, come in over the messages', FRAME, ['#messageArea']);
    await on.attaches("the panel's tab row", '.workspace-topbar');
    await on.page.mouse.move(700, 300);
    check(on.at('the page takes the pointer again'), await on.page.locator(FRAME).evaluate((f) => getComputedStyle(f).pointerEvents) === 'auto');
  }],
  ['canvas-full', '/session/idle', async (on) => {
    await on.openCanvas();
    await on.page.locator('#workspaceFullBtn, [data-testid=workspace-full]').first().click();
    await on.page.waitForTimeout(300);
    await on.attaches('the page over the whole screen', FRAME);
    check(on.at('the input with the file comes back'), await on.page.locator('[data-testid=attached]').isVisible()
      && await on.page.evaluate(() => document.querySelector('#chatPane').getBoundingClientRect().width > 300 && !document.querySelector('#questionInput').closest('[inert]')));
    await on.shot('dropped');
  }],
  ['narrow-canvas', '/session/idle', async (on) => {
    await on.openCanvas();
    await on.attaches('the page over a folded conversation', FRAME);
    check(on.at('the input with the file comes back'), await on.page.locator('[data-testid=attached]').isVisible());
  }, { width: 600, height: 800 }],
  ['card', '/session/asking', async (on) => {
    const spot = '[data-testid=confirm-picture-new-favicon]';
    await on.page.locator(spot).scrollIntoViewIfNeeded();
    let pictures = 0;
    on.page.on('request', (r) => { if (r.method() === 'POST' && r.url().includes('/confirmations/')) pictures++; });
    await on.drag(['#messageArea', spot]);
    check(on.at('the picture spot is shown, not covered'), !(await on.marked()) && await on.page.locator(`${spot}.is-over`).count() === 1);
    await on.drop(spot);
    check(on.at('the picture goes to the card'), pictures === 1 && on.uploads.length === 0, { pictures, uploads: on.uploads });
  }],
  ['new', '/', async (on) => {
    await on.drag(['#messageArea']);
    await on.shot('over');
    await on.attaches('the empty screen', '#messageArea');
  }],
  ['no-files', '/session/no-files', (on) => on.refuses('a conversation that takes no files', '#messageArea')],
  ['room', '/messages/open', async (on) => {
    await on.drag(['.chat-message-area']);
    await on.shot('over');
    await on.attaches('the messages', '.chat-message-area');
    await on.refuses('the rail', RAIL);
  }],
  ['room-read-only', '/messages/closed', (on) => on.refuses('a room one may only read', '.chat-message-area')],
];
await Promise.all(Array.from({ length: 4 }, async () => { while (scenes.length > 0) await scene(...scenes.shift()); }));

console.log(`${passed} passed, ${failures.length} failed; screenshots in ${out}`);
process.exit(failures.length > 0 ? 1 : 0);
