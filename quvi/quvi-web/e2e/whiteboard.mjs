// A whiteboard (.excalidraw) opens beside the conversation, is changed by hand and saved into the conversation, and what the agent changed
// meanwhile is on it too; in a room, on a phone and in an earlier version it is only shown. Everything it draws with comes from this server.
// A real browser draws it under the console's own Content-Security-Policy, which jsdom does neither. Not part of the build.
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/whiteboard npm run whiteboard
//
// DIST: another built screen to look at. CHROMIUM: a browser to use instead of Playwright's.
import { mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { gzipSync } from 'node:zlib';
import { chromium } from 'playwright';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-whiteboard';
mkdirSync(out, { recursive: true });
// ConsoleCspFilter's, so an address the policy refuses fails here too.
const CSP = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' blob: data: https:; media-src 'self' blob:; font-src 'self' data:;"
  + " connect-src 'self'; frame-ancestors 'none'; frame-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'";
// ConfinedWorkers.POLICY.
const WORKER_CSP = "sandbox allow-scripts; default-src 'none'; script-src 'wasm-unsafe-eval'";

// ---- a made-up drawing
const common = { angle: 0, strokeColor: '#1e1e1e', backgroundColor: 'transparent', fillStyle: 'solid', strokeWidth: 2, strokeStyle: 'solid', roughness: 1,
  opacity: 100, groupIds: [], frameId: null, roundness: null, seed: 7, version: 1, versionNonce: 1, isDeleted: false, boundElements: null, updated: 1, link: null, locked: false };
const box = (id, x, y, fill, more = {}) => ({ ...common, id, type: 'rectangle', x, y, width: 180, height: 80, backgroundColor: fill, ...more });
const words = (id, x, y, text, more = {}) => ({ ...common, id, type: 'text', x, y, width: text.length * 18, height: 25, text, originalText: text, fontSize: 20, fontFamily: 5,
  textAlign: 'center', verticalAlign: 'middle', containerId: null, autoResize: true, lineHeight: 1.25, ...more });
const drawing = {
  type: 'excalidraw', version: 2, source: 'made up', madeBy: 'a key this screen does not know',
  elements: [
    box('web', 0, 0, '#a5d8ff', { boundElements: [{ id: 'web-label', type: 'text' }, { id: 'arrow', type: 'arrow' }] }),
    words('web-label', 45, 27, '웹 화면', { containerId: 'web' }),
    box('api', 320, 0, '#b2f2bb', { boundElements: [{ id: 'api-label', type: 'text' }, { id: 'arrow', type: 'arrow' }] }),
    words('api-label', 392, 27, '서버', { containerId: 'api' }),
    { ...common, id: 'arrow', type: 'arrow', x: 185, y: 40, width: 130, height: 0, points: [[0, 0], [130, 0]], lastCommittedPoint: null, startArrowhead: null, endArrowhead: 'arrow',
      startBinding: { elementId: 'web', focus: 0, gap: 5 }, endBinding: { elementId: 'api', focus: 0, gap: 5 }, elbowed: false },
    { ...common, id: 'video', type: 'embeddable', x: 0, y: 160, width: 180, height: 80, link: 'https://www.youtube.com/watch?v=aaaaaaaaaaa' },
  ],
  appState: { viewBackgroundColor: '#ffffff', gridSize: 20, gridStep: 5, gridModeEnabled: false }, files: {},
};
const ATTACHED = '구성도.excalidraw';
const SAVED = `outputs/${ATTACHED}`;
const EARLIER = 'outputs/earlier versions/구성도 (1).excalidraw';

// ---- the stand-in agent
const now = Date.now();
let files;
let streams;
let seq;
const write = (name, body) => { files[name] = { body, version: `${Buffer.byteLength(body)}-${++seq}` }; };
const elements = (name) => Object.fromEntries(JSON.parse(files[name].body).elements.map((e) => [e.id, e]));
/** The agent writes the file; `said` puts it in the answer, as the end of its turn does. */
function agentChanges(name, change, said = true) {
  const board = JSON.parse(files[name].body);
  change(board.elements);
  write(name, JSON.stringify(board));
  if (said) push({ type: 'node.completed', workflowId: 'w1', node: { type: 'file', id: `made${seq}`, name, size: files[name].body.length } });
}
function push(event) {
  events.push(event);
  streams.forEach((res) => res.write(`id: ${events.length}\ndata: ${JSON.stringify({ seq: events.length, ...event })}\n\n`));
}
let events;
let looked;
function begin() {
  files = {};
  streams = [];
  seq = 0;
  write(ATTACHED, JSON.stringify(drawing));
  write(EARLIER, JSON.stringify(drawing));
  events = [
    { type: 'workflow.started', workflowId: 'w1' },
    { type: 'message.completed', workflowId: 'w1', message: { type: 'userMessage', id: 'u1', text: '이 구성도를 봐 줘', at: now, attachments: [{ name: ATTACHED, size: 4000 }] } },
    { type: 'message.completed', workflowId: 'w1', message: { type: 'agentMessage', id: 'a1', phase: 'final', text: '확인했습니다.', at: now } },
    { type: 'workflow.completed', workflowId: 'w1', status: 'completed' },
    { type: 'session.updated', state: 'idle' },
  ];
}
const room = {
  id: 'group', kind: 'group', name: 'group', updatedAt: now, unread: 0, canWrite: true, canInvite: false, canLeave: true, agentsRead: true,
  canChangeAgentAccess: false, people: [{ id: 'user1', name: 'user1' }, { id: 'user2', name: 'user2' }],
};
const answers = {
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { id: 'user1', name: 'user1', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/settings': { settings: {}, applied: { language: 'ko', theme: 'light', timeDisplay: 'absolute', clock: '24h', defaultChat: 'off' } },
  '/api/auth/account': { loginId: 'user1', name: 'user1', adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/app-stars': {},
  '/api/sessions': { items: [{ id: 's1', title: '시스템 구성', state: 'idle', createdAt: now, updatedAt: now }] },
  '/api/sessions/s1': { id: 's1', title: '시스템 구성', state: 'idle', createdAt: now, updatedAt: now, members: [] },
  '/api/sessions/to-check': { items: [], count: 0 },
  '/api/capabilities': { features: { attachments: true, imageInput: true } },
  '/api/rooms': { rooms: [{ ...room, people: 2 }] },
  '/api/rooms/group': room,
  '/api/rooms/group/messages': { messages: [{ id: 'm1', type: 'message', authorId: 'user2', authorName: 'user2', text: 'received', at: now, files: [{ id: 'f0', name: ATTACHED, size: 4000 }] }] },
};
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2' };
let sent = 0;

const server = createServer((req, res) => {
  const url = new URL(req.url, 'http://x');
  const path = decodeURIComponent(url.pathname);
  const send = (status, type, body, more = {}) => { res.writeHead(status, { 'Content-Type': type, 'Content-Security-Policy': CSP, 'X-Content-Type-Options': 'nosniff', ...more }); res.end(body); };
  const json = (body, status = 200, more) => send(status, 'application/json', JSON.stringify(body), more);
  if (answers[path]) return json(answers[path]);
  if (path.endsWith('/stream')) {
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write(': open\n\n');
    if (path === '/api/sessions/s1/stream') {
      events.forEach((e, i) => res.write(`id: ${i + 1}\ndata: ${JSON.stringify({ seq: i + 1, ...e })}\n\n`));
      streams.push(res);
    }
    return undefined;
  }
  const name = path === '/api/rooms/group/files/f0' ? ATTACHED : url.searchParams.get('name');
  if (path === '/api/sessions/s1/files') return json({ items: Object.keys(files).map((n) => ({ name: n, size: 4000, attached: !n.startsWith('outputs/') })) });
  if (path === '/api/sessions/s1/files/content' || path === '/api/rooms/group/files/f0') {
    if (files[name] === undefined) return json({ code: 'file.notFound' }, 404);
    return send(200, 'application/octet-stream', files[name].body, { 'X-Quring-File-Version': files[name].version });
  }
  if (path === '/api/sessions/s1/answers') {
    const parts = [];
    req.on('data', (d) => parts.push(d)).on('end', () => { looked = JSON.parse(JSON.parse(Buffer.concat(parts)).answer); json({}); });
    return undefined;
  }
  if (path === '/api/sessions/s1/files/edited') {
    const parts = [];
    req.on('data', (d) => parts.push(d)).on('end', () => {
      if (files[name]?.version !== url.searchParams.get('version')) return json({ code: 'file.changed', message: 'changed' }, 409);
      const to = name.startsWith('outputs/') ? name : `outputs/${name}`;
      write(to, Buffer.concat(parts).toString());
      return json({ items: [{ name: to, size: 1 }] }, 200, { 'X-Quring-File-Version': files[to].version });
    });
    return undefined;
  }
  if (path.startsWith('/api/')) return json({ items: [] });
  const asset = join(dist, normalize(path));
  if (extname(path) && asset.startsWith(dist) && statSync(asset, { throwIfNoEntry: false })?.isFile()) {
    const body = readFileSync(asset);
    sent += /\.woff2$/.test(path) ? body.length : gzipSync(body).length;
    return send(200, TYPES[extname(path)] ?? 'application/octet-stream', body, path.startsWith('/workers/') ? { 'Content-Security-Policy': WORKER_CSP } : {});
  }
  return extname(path) && path.startsWith('/vendor/') ? send(404, 'text/plain', '') : send(200, 'text/html; charset=utf-8', readFileSync(join(dist, 'index.html')));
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
const colours = (canvas) => {
  const data = canvas.getContext('2d').getImageData(0, 0, canvas.width, canvas.height).data;
  const seen = new Set();
  for (let i = 0; i < data.length; i += 16) if (data[i + 3] > 0) seen.add(`${data[i] >> 4},${data[i + 1] >> 4},${data[i + 2] >> 4}`);
  return seen.size;
};

async function open(width, height, at) {
  const phone = width < 768;
  const context = await browser.newContext({ viewport: { width, height }, isMobile: phone, hasTouch: phone, acceptDownloads: true });
  context.setDefaultTimeout(15000);
  const page = await context.newPage();
  const seen = { refused: [], outside: [], fonts: [], errors: [] };
  page.on('console', (m) => { if (/Content Security Policy/i.test(m.text())) seen.refused.push(m.text().slice(0, 200)); });
  page.on('pageerror', (e) => seen.errors.push(String(e).slice(0, 200)));
  page.on('request', (r) => {
    if (!r.url().startsWith(base) && !/^(blob|data):/.test(r.url())) seen.outside.push(r.url());
    if (/\.woff2/.test(r.url())) seen.fonts.push(new URL(r.url()).pathname);
  });
  await page.goto(`${base}${at}`);
  return { context, page, seen, shot: (step) => page.screenshot({ path: `${out}/${width}-${step}.png` }) };
}
const until = async (what, holds) => {
  for (let i = 0; i < 60; i++) {
    if (await holds()) return check(what, true);
    await new Promise((next) => { setTimeout(next, 100); });
  }
  return check(what, false);
};

async function byHand() {
  begin();
  const { context, page, seen, shot } = await open(1440, 900, '/session/s1');
  // The Canvas keeps a tab for every file opened: the one shown.
  const board = page.getByTestId('document-whiteboard').filter({ visible: true });
  const save = page.getByTestId('whiteboard-save').filter({ visible: true });
  const drawn = board.locator('canvas.static');
  await page.getByText('확인했습니다.').waitFor();
  await page.waitForTimeout(500);
  const before = sent;
  await page.locator('.attachment-chip--button', { hasText: ATTACHED }).click();
  await drawn.waitFor();
  await page.waitForTimeout(1500);
  console.log(`opening the first whiteboard fetched ${Math.round((sent - before) / 1024)} KB (scripts gzipped, fonts as they are)`);
  check('the drawing is drawn', await drawn.evaluate(colours) > 4, await drawn.evaluate(colours));
  check('what was only opened is not said to be changed', await save.isDisabled());
  check('its Korean words come in a font of this server', seen.fonts.some((f) => f.includes('/fonts/Xiaolai/')), seen.fonts);
  await shot('open');

  const area = await board.locator('canvas.interactive').boundingBox();
  const drag = async (from, to) => { await page.mouse.move(...from); await page.mouse.down(); await page.mouse.move(...to, { steps: 5 }); await page.mouse.up(); };
  const at = (x, y) => [area.x + area.width * x, area.y + area.height * y];
  const rectangle = async (from, to) => { await board.locator('canvas.interactive').focus().catch(() => undefined); await page.mouse.click(...at(0.5, 0.9)); await page.keyboard.press('r'); await drag(at(...from), at(...to)); };
  await rectangle([0.2, 0.7], [0.35, 0.8]);
  await until('what is drawn by hand can be saved', () => save.isEnabled());
  await shot('changed');
  await page.keyboard.press('Control+s');
  await until('saving keeps the attachment and puts the change among the results', () => files[SAVED] !== undefined);
  check('the attachment is as it was sent', files[ATTACHED].body === JSON.stringify(drawing));
  const kept = JSON.parse(files[SAVED].body);
  check('every shape and the keys this screen does not know are saved', kept.elements.length === 7 && kept.madeBy === drawing.madeBy && kept.source === 'made up', kept);
  await page.getByTestId('canvas-tab').waitFor();
  await until('the saved file is what stands open', async () => await page.getByTestId('canvas-tab').getAttribute('title') === SAVED && await save.isVisible() && await save.isDisabled());

  // The agent changes the file while a change of the person's is not saved.
  await page.waitForTimeout(500);
  await rectangle([0.45, 0.7], [0.6, 0.8]);
  await until('a second change can be saved', () => save.isEnabled());
  agentChanges(SAVED, (all) => {
    all.find((e) => e.id === 'api').backgroundColor = '#ffc9c9';
    all.push(box('db', 320, 200, '#ffec99', { version: 1 }));
  });
  await page.waitForTimeout(800);
  check('the person\'s change is still theirs to save', await save.isEnabled());
  await shot('merged');
  await save.click();
  await until('both are saved', () => JSON.parse(files[SAVED].body).elements.length === 9);
  check('the agent\'s colour is kept', elements(SAVED).api.backgroundColor === '#ffc9c9' && elements(SAVED).db !== undefined, Object.keys(elements(SAVED)));

  // The agent wrote it, and the screen does not know yet.
  await rectangle([0.7, 0.7], [0.85, 0.8]);
  await until('a third change can be saved', () => save.isEnabled());
  agentChanges(SAVED, (all) => { all.find((e) => e.id === 'web').strokeColor = '#e03131'; }, false);
  await save.click();
  await until('a file changed meanwhile is merged and then saved', () => JSON.parse(files[SAVED].body).elements.length === 10);
  check('nothing the agent wrote is written over', elements(SAVED).web.strokeColor === '#e03131', elements(SAVED).web);

  // Unsaved work outlives the closed panel.
  await rectangle([0.2, 0.85], [0.35, 0.92]);
  await until('a fourth change can be saved', () => save.isEnabled());
  await page.waitForTimeout(300);
  await page.locator('.attachment-chip--button', { hasText: ATTACHED }).click();
  await page.getByRole('button', { name: '고친 파일 열기' }).click();
  await until('what was not saved stands again', () => save.isEnabled());
  await save.click();
  await until('and can be saved', () => JSON.parse(files[SAVED].body).elements.length === 11);

  // The agent looks at the saved file: this browser draws the picture.
  push({ type: 'workflow.started', workflowId: 'w2' });
  push({ type: 'node.started', workflowId: 'w2', node: { type: 'canvasLook', id: 'look1', mode: 'look', name: SAVED, actions: [], state: 'open' } });
  await until('a look of the agent is answered', () => looked !== undefined);
  const png = Buffer.from(looked?.shape?.picture ?? '', 'base64');
  writeFileSync(`${out}/looked.png`, png);
  check('with a picture of the whole drawing', looked?.ok === true && png.subarray(1, 4).toString() === 'PNG' && png.readUInt32BE(16) > 500, looked?.reason);
  check('that fits the answer', JSON.stringify(looked).length < 900000, JSON.stringify(looked).length);
  push({ type: 'workflow.completed', workflowId: 'w2', status: 'completed' });

  // A picture of it, without asking anyone outside.
  await board.locator('.main-menu-trigger').click();
  await shot('menu');
  await page.keyboard.press('Escape');
  check('nothing is asked of another server', seen.outside.length === 0, seen.outside);
  check('nothing meets the policy', seen.refused.length === 0, seen.refused);
  check('no script fails', seen.errors.length === 0, seen.errors);
  await context.close();
}

async function onlyShown(width, height, at, press, what) {
  begin();
  const { context, page, seen, shot } = await open(width, height, at);
  await press(page);
  const board = page.getByTestId('document-whiteboard');
  await board.locator('canvas.static').waitFor();
  await page.waitForTimeout(1200);
  check(`${what}: it is drawn`, await board.locator('canvas.static').evaluate(colours) > 4);
  check(`${what}: there is nothing to change it with`, await page.getByTestId('whiteboard-save').count() === 0 && await board.locator('[data-testid^=toolbar-]').count() === 0);
  const wide = await page.evaluate(() => document.documentElement.scrollWidth - innerWidth);
  check(`${what}: it fits the width`, wide <= 0, wide);
  check(`${what}: nothing is asked of another server`, seen.outside.length === 0 && seen.refused.length === 0, seen);
  await shot(what);
  await context.close();
}

/** Pictures dropped on a board one can draw on go into it; any other file dropped there attaches to the conversation. */
async function dropped() {
  begin();
  const { context, page } = await open(1440, 900, '/session/s1');
  await chip(page);
  await page.getByTestId('document-whiteboard').locator('canvas.static').waitFor();
  await page.waitForTimeout(1500);
  const uploads = [];
  page.on('request', (r) => { if (r.method() === 'POST' && /\/files\?/.test(r.url())) uploads.push(new URL(r.url()).searchParams.get('name')); });
  const cdp = await context.newCDPSession(page);
  const area = await page.locator('canvas.interactive').boundingBox();
  const save = page.getByTestId('whiteboard-save').filter({ visible: true });
  const drop = async (name, body) => {
    writeFileSync(join(out, name), body);
    const send = (type, x) => cdp.send('Input.dispatchDragEvent', { type, x, y: area.y + area.height * 0.8, data: { items: [], files: [join(out, name)], dragOperationsMask: 1 } });
    await send('dragEnter', area.x + 200);
    for (let i = 0; i < 4; i++) { await send('dragOver', area.x + 200 + i); await page.waitForTimeout(40); }
    const offered = await page.getByTestId('file-drop').isVisible();
    await send('drop', area.x + 203);
    return offered;
  };
  check('a table dropped on the board is the conversation\'s', await drop('sales.csv', 'a,b\n'));
  await until('the table goes up', () => uploads.join() === 'sales.csv');
  check('and the board stays as it was', await save.isDisabled());
  const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==', 'base64');
  check('a picture dropped on the board is the board\'s', !(await drop('dot.png', PNG)));
  await until('the picture is on the board', () => save.isEnabled());
  check('and is not attached', uploads.length === 1, uploads);
  await context.close();
}

const chip = (page) => page.locator('.attachment-chip--button', { hasText: ATTACHED }).click();
const received = (page) => page.locator('.result-box', { hasText: ATTACHED }).click();

await byHand().catch((e) => check('the run by hand', false, String(e).slice(0, 600)));
await dropped().catch((e) => check('files dropped on the board', false, String(e).slice(0, 600)));
for (const run of [[390, 844, '/session/s1', chip, 'phone'], [1440, 900, '/messages/group', received, 'room'], [390, 844, '/messages/group', received, 'phone-room']]) {
  await onlyShown(...run).catch((e) => check(run[4], false, String(e).slice(0, 600)));
}
await browser.close();
server.close();
console.log(`${passed} passed, ${failures.length} failed; pictures in ${out}`);
process.exit(failures.length ? 1 : 0);
