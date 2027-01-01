// A picture someone sent, or an answer made, stands as a thumbnail and opens beside the conversation without a download — in every kind of room
// and in a conversation, the same after a reload. A real browser draws it under the console's own Content-Security-Policy, which
// jsdom does neither. Not part of the build. Serves the built screen with a stand-in agent of its own:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/pictures npm run pictures
//
// DIST: another built screen to measure. CHROMIUM: a browser to use instead of Playwright's.
import { mkdirSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { crc32, deflateSync } from 'node:zlib';
import { chromium } from 'playwright';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-pictures';
mkdirSync(out, { recursive: true });
// ConsoleCspFilter's, so an address the policy refuses fails here too.
const CSP = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' blob: data: https:; media-src 'self' blob:; font-src 'self' data:;"
  + " connect-src 'self'; frame-ancestors 'none'; frame-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'";

// ---- the files
function png(width, height, claim = [width, height]) {
  const chunk = (type, data) => {
    const body = Buffer.concat([Buffer.from(type), data]);
    const head = Buffer.alloc(4);
    head.writeUInt32BE(data.length);
    const tail = Buffer.alloc(4);
    tail.writeUInt32BE(crc32(body));
    return Buffer.concat([head, body, tail]);
  };
  const size = Buffer.alloc(13);
  size.writeUInt32BE(claim[0]);
  size.writeUInt32BE(claim[1], 4);
  size.set([8, 2], 8);
  const rows = Buffer.alloc((width * 3 + 1) * height);
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) rows.set([(x * 255) / width, (y * 255) / height, 160], y * (width * 3 + 1) + 1 + x * 3);
  }
  return Buffer.concat([Buffer.from('\x89PNG\r\n\x1a\n', 'latin1'), chunk('IHDR', size), chunk('IDAT', deflateSync(rows)), chunk('IEND', Buffer.alloc(0))]);
}
const SVG = Buffer.from('<svg xmlns="http://www.w3.org/2000/svg" onload="window.hacked=1"><script>window.hacked=1</script></svg>');
const files = {
  'wide.png': png(1200, 700), 'tall.png': png(500, 1600), 'chart.png': png(800, 500), 'dot.gif': Buffer.from('R0lGODlhAQABAIAAAP8AAAAAACwAAAAAAQABAAACAkQBADs=', 'base64'),
  'huge.png': png(10, 10, [30000, 30000]), 'drawing.svg': SVG, 'disguised.png': SVG, 'sales.csv': Buffer.from('a,b\n1,2\n'),
};
const GONE = 'gone.png';
const sizeOf = (name) => files[name]?.length ?? 1000;

// ---- the stand-in agent
const now = Date.now();
const NAMES = [...Object.keys(files), GONE];
const PICTURES = ['wide.png', 'tall.png', 'chart.png', 'dot.gif'];
const PLAIN = NAMES.filter((n) => !PICTURES.includes(n));
const roomFiles = NAMES.map((name) => ({ id: name.replace('.', '-'), name, size: sizeOf(name) }));
const rooms = ['direct', 'group', 'notice'].map((kind) => ({
  id: kind, kind, name: kind, size: 2, updatedAt: now, unread: 0, canWrite: kind !== 'notice', canInvite: false, canLeave: true, agentsRead: true,
  canChangeAgentAccess: false, ...(kind === 'notice' ? {} : { people: [{ id: 'user1', name: 'user1' }, { id: 'user2', name: 'user2' }] }),
}));
const messages = [
  { id: 'm1', type: 'message', authorId: 'user2', authorName: 'user2', text: 'received', at: now - 2000, files: roomFiles },
  { id: 'm2', type: 'message', authorId: 'user1', authorName: 'user1', mine: true, text: 'sent', at: now - 1000, files: roomFiles.slice(0, 2) },
];
const events = [
  { type: 'workflow.started', workflowId: 'w1' },
  { type: 'message.completed', workflowId: 'w1', message: { type: 'userMessage', id: 'u1', text: 'what is in these?', at: now, attachments: ['wide.png', 'sales.csv', GONE].map((name) => ({ name, size: sizeOf(name) })) } },
  { type: 'node.completed', workflowId: 'w1', node: { type: 'file', id: 'made', name: 'outputs/chart.png', size: sizeOf('chart.png') } },
  { type: 'message.completed', workflowId: 'w1', message: { type: 'agentMessage', id: 'a1', phase: 'final', text: 'Here is the chart.', at: now } },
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
  '/api/sessions': { items: [{ id: 's1', title: 'Pictures', state: 'idle', createdAt: now, updatedAt: now }] },
  '/api/sessions/s1': { id: 's1', title: 'Pictures', state: 'idle', createdAt: now, updatedAt: now, members: [] },
  '/api/sessions/s1/files': { items: ['wide.png', 'sales.csv'].map((name) => ({ name, size: sizeOf(name), attached: true })) },
  '/api/sessions/to-check': { items: [], count: 0 },
  '/api/capabilities': { features: { attachments: true, imageInput: true } },
  '/api/rooms': { rooms: rooms.map(({ size, ...r }) => ({ ...r, people: size })) },
};
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2' };

const server = createServer((req, res) => {
  const url = new URL(req.url, 'http://x');
  const path = url.pathname;
  const send = (status, type, body) => { res.writeHead(status, { 'Content-Type': type, 'Content-Security-Policy': CSP }); res.end(body); };
  const json = (body, status = 200) => send(status, 'application/json', JSON.stringify(body));
  if (answers[path]) return json(answers[path]);
  if (path.endsWith('/stream')) {
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write(': open\n\n');
    if (path === '/api/sessions/s1/stream') events.forEach((e, i) => res.write(`id: ${i + 1}\ndata: ${JSON.stringify({ seq: i + 1, ...e })}\n\n`));
    return undefined;
  }
  const file = /^\/api\/rooms\/[^/]+\/files\/([^/]+)$/.exec(path)?.[1].replace(/-(?=[a-z]+$)/, '.')
    ?? (path === '/api/sessions/s1/files/content' ? url.searchParams.get('name').replace('outputs/', '') : undefined);
  if (file !== undefined) {
    if (req.headers.authorization !== 'Bearer t') return json({ code: 'auth.required' }, 401);
    if (!files[file]) return json({ code: 'file.notFound' }, 404);
    // As the agent sends it: a download, and a gif with no type of its own.
    res.writeHead(200, { 'Content-Type': 'application/octet-stream', 'Content-Disposition': 'attachment', 'Content-Length': files[file].length, 'X-Content-Type-Options': 'nosniff' });
    return res.end(files[file]);
  }
  const room = /^\/api\/rooms\/([^/]+)(\/messages)?$/.exec(path);
  if (room) {
    const found = rooms.find((r) => r.id === room[1]);
    return found ? json(room[2] ? { messages } : found) : json({ code: 'room.notFound' }, 404);
  }
  if (path.startsWith('/api/')) return json({ items: [] });
  const asset = join(dist, normalize(path));
  if (extname(path) && asset.startsWith(dist) && statSync(asset, { throwIfNoEntry: false })?.isFile()) {
    return send(200, TYPES[extname(path)] ?? 'application/octet-stream', readFileSync(asset));
  }
  return send(200, 'text/html; charset=utf-8', readFileSync(join(dist, 'index.html')));
});
await new Promise((ready) => { server.listen(0, '127.0.0.1', ready); });
const base = `http://127.0.0.1:${server.address().port}`;

// ---- the checks
const failures = [];
let passed = 0;
const check = (name, ok, detail) => {
  if (ok) passed++;
  else { failures.push(name); console.log(`FAIL  ${name}  ${JSON.stringify(detail ?? null)}`); }
};
const browser = await chromium.launch(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM, args: ['--no-sandbox'] } : {});

const inside = (el) => {
  const r = el.getBoundingClientRect();
  return { ok: r.width > 0 && r.left >= 0 && r.right <= window.innerWidth && r.top >= 0 && r.bottom <= window.innerHeight, left: r.left, right: r.right, top: r.top, bottom: r.bottom };
};

async function look(width, height, place) {
  const name = `${width}x${height} ${place}`;
  const phone = width < 768;
  const context = await browser.newContext({ viewport: { width, height }, isMobile: phone, hasTouch: phone });
  context.setDefaultTimeout(8000);
  const page = await context.newPage();
  const refused = [];
  let downloads = 0;
  page.on('console', (m) => { if (/Content Security Policy/i.test(m.text())) refused.push(m.text().slice(0, 200)); });
  page.on('download', () => { downloads++; });
  const shot = (step) => page.screenshot({ path: `${out}/${width}-${place}-${step}.png` });
  try {
    const session = place === 'session';
    await page.goto(session ? `${base}/session/s1` : `${base}/messages/${place}`);
    const thumbs = page.locator('.attachment-chip--large .attachment-chip__thumb');
    const wanted = session ? 2 : PICTURES.length + 2;
    for (const time of ['opened', 'reloaded']) {
      if (time === 'reloaded') await page.reload();
      await page.getByText(session ? 'Here is the chart.' : 'received').first().waitFor();
      // Only what comes near the screen is read, so walk the list.
      for (let i = 0; i < 20 && await thumbs.count() < wanted; i++) {
        await page.evaluate((n) => { const a = document.querySelector('.chat-message-area'); a.scrollTop = n % 2 ? a.scrollHeight : 0; }, i);
        await page.waitForTimeout(100);
      }
      const drawn = await thumbs.evaluateAll((all) => all.map((i) => ({ name: i.alt, drawn: i.naturalWidth > 0 })));
      check(`${name}: every picture is a thumbnail when ${time}`, drawn.length === wanted && drawn.every((d) => d.drawn), drawn);
      await shot(time);
    }
    const files = await page.locator('.result-box__title, .attachment-chip--document .attachment-chip__name').allTextContents();
    const plain = session ? ['sales.csv', GONE] : PLAIN;
    check(`${name}: what is no picture, or is gone, stays a named file`, plain.every((p) => files.includes(p)) && files.length === plain.length, files);
    const wide = await page.evaluate(() => { const a = document.querySelector('.chat-message-area'); return a.scrollWidth - a.clientWidth; });
    check(`${name}: the thumbnails do not widen the conversation`, wide <= 0, wide);

    const names = session ? ['wide.png', 'chart.png'] : ['wide.png', 'tall.png'];
    for (const picture of names) {
      await page.locator(`.attachment-chip__open[title="${picture}"]`).first().click();
      // The Canvas keeps a tab for every file opened: the one shown.
      const large = page.locator('.document-picture > img').filter({ visible: true });
      await large.waitFor();
      await page.waitForTimeout(400);
      const box = await large.evaluate(inside);
      const buttons = await page.locator(session ? '[data-testid=canvas-download], #workspaceCloseBtn' : '[data-testid=room-page] .cv-turn-head button')
        .evaluateAll((all) => all.map((b) => { const r = b.getBoundingClientRect(); return r.top >= 0 && r.bottom <= window.innerHeight && r.right <= window.innerWidth; }));
      check(`${name}: ${picture} opens large, whole on the screen`, box.ok && box.right - box.left > 150, box);
      check(`${name}: ${picture} can be closed and downloaded from there`, buttons.length === 2 && buttons.every(Boolean), buttons);
      await shot(`open-${picture}`);
      await page.locator(session ? '#workspaceCloseBtn' : '[data-testid=room-page] .cv-turn-head button >> nth=1').click();
      await page.waitForTimeout(400);
    }
    check(`${name}: looking downloaded nothing`, downloads === 0, downloads);
    check(`${name}: the page policy refused nothing and no script of a file ran`, refused.length === 0 && !(await page.evaluate(() => window.hacked)), refused);
    if (!session) {
      await page.locator('.result-box', { hasText: 'drawing.svg' }).click();
      await page.getByTestId('document-plain').filter({ hasText: 'window.hacked' }).waitFor();
      check(`${name}: an SVG is shown as its text and runs nothing`, downloads === 0 && !(await page.evaluate(() => window.hacked)));
    }
  } catch (e) {
    check(`${name}: ran to its end`, false, String(e.message).slice(0, 300));
    await shot('failed').catch(() => undefined);
  } finally {
    await context.close();
  }
}

const jobs = [[390, 844], [1280, 800]].flatMap(([w, h]) => ['direct', 'group', 'notice', 'session'].map((place) => [w, h, place]));
await Promise.all(Array.from({ length: 2 }, async () => { while (jobs.length > 0) await look(...jobs.shift()); }));
console.log(`${passed} passed, ${failures.length} failed; screenshots in ${out}`);
process.exit(failures.length > 0 ? 1 : 0);
