// A server's question that brings a page of its own: the page, the server's words and the choices stand together above the message box,
// on a phone too, and one press answers. A real browser lays it out and runs the page under its policy, which jsdom does not. Not part
// of the build. Serves the built screen with a stand-in agent of its own:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/card-view npm run card-view
//
// DIST: another built screen to measure. VIEW: an HTML file to stand on the card instead of the one below. CHROMIUM: a browser to use
// instead of Playwright's.
import { mkdirSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-card-view';
mkdirSync(out, { recursive: true });

// A page as a server writes one: it says it is ready and how tall it is, by the MCP Apps messages.
const PAGE = `<!doctype html><style>body{margin:0;font:14px sans-serif}div{height:110px;margin-bottom:8px;border:1px solid #999}</style>
<div>now</div><div>then</div><script>
const send = (m) => parent.postMessage({ jsonrpc: '2.0', ...m }, '*');
addEventListener('message', (e) => { if (e.data.id !== 1) return; send({ method: 'ui/notifications/initialized' });
  send({ method: 'ui/notifications/size-changed', params: { height: document.body.scrollHeight } }); });
send({ id: 1, method: 'ui/initialize', params: { protocolVersion: '2026-01-26', appInfo: { name: 'x', version: '1' }, appCapabilities: {} } });
</script>`;
const view = process.env.VIEW ? readFileSync(process.env.VIEW, 'utf8') : PAGE;
// The agent's own CANVAS_POLICY (SessionController).
const POLICY = "sandbox allow-scripts; default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:; font-src data:; "
  + "connect-src 'none'; form-action 'none'; base-uri 'none'; frame-ancestors 'self'";

const now = Date.now();
const card = {
  type: 'confirmation', id: 'conf-form-1', tool: 'pick_ui', state: 'waiting', origin: 'declared', expiresAt: now + 1_800_000,
  summary: ['sofac (sofac.example)', '앱 목록에서 종류·만든 사람 열을 이름 아래 한 줄로 모아 이름에 폭을 돌려준다',
    '[app #12](https://github.com/acme/app/pull/12)'],
  form: {
    properties: {
      pick: { type: 'string', title: '어느 화면이 나은가요?', oneOf: [{ const: 'CURRENT', title: '지금이 낫다' }, { const: 'PROPOSED', title: '제안이 낫다' }] },
      note: { type: 'string', title: '의견 (선택)', maxLength: 2000 },
    },
    required: ['pick'],
  },
  preview: { sessionId: 'home', workflowId: 'w1', callId: 'screen-1' },
};
let log; let streams; let posts; let handed; let theme;
const reset = () => {
  streams = []; posts = []; handed = new Map();
  log = [{ type: 'workflow.started', workflowId: 'w1' },
    { type: 'message.completed', workflowId: 'w1', message: { type: 'userMessage', id: 'u1', text: 'UI 제안 하나 볼게', at: now - 60_000 } },
    { type: 'node.started', workflowId: 'w1', node: card }, { type: 'session.updated', state: 'asking' }];
};
const frame = (e, i) => `id: ${i + 1}\ndata: ${JSON.stringify({ seq: i + 1, ...e })}\n\n`;
const session = { id: 'home', title: '기본 채팅', state: 'idle', createdAt: now, updatedAt: now, members: [], defaultChat: true };
const answers = {
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { id: 'user1', name: 'user1', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/auth/account': { loginId: 'user1', name: 'user1', adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/app-stars': {},
  '/api/sessions': { items: [session], defaultChatId: 'home' },
  '/api/default-chat': { id: 'home' },
  '/api/sessions/to-check': { items: [], count: 0, defaultChatId: 'home' },
  '/api/capabilities': { features: {} },
  '/api/rooms': { rooms: [] },
  '/api/sessions/home': session,
  '/api/sessions/home/answered-cards': { items: [] },
};
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2' };
const server = createServer(async (req, res) => {
  const path = new URL(req.url, 'http://x').pathname;
  const send = (status, type, body, more = {}) => { res.writeHead(status, { 'Content-Type': type, ...more }); res.end(body); };
  const json = (body) => send(200, 'application/json', JSON.stringify(body));
  let raw = '';
  for await (const part of req) raw += part;
  if (path === '/api/settings') return json({ settings: {}, applied: { language: 'ko', theme, timeDisplay: 'absolute', clock: '24h', defaultChat: 'on' } });
  if (answers[path]) return json(answers[path]);
  if (path === '/api/sessions/home/waiting-cards') {
    return json({ items: posts.length ? [] : [{ sessionId: 'home', workflowId: 'w1', about: '기본 채팅', at: now - 30_000, card }] });
  }
  if (path === '/api/sessions/home/stream') {
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write(': open\n\n');
    log.forEach((e, i) => res.write(frame(e, i)));
    streams.push(res);
    return undefined;
  }
  if (path.endsWith('/screen-1/tool-screen')) return json({ server: 'sofac', tool: 'pick_ui', version: 0, input: { number: 12 }, html: view, content: [] });
  if (path.endsWith('/screen-1/tool-screen/frame')) {
    handed.set(`f${handed.size}`, raw);
    return json({ path: `/api/canvas-frames/f${handed.size - 1}` });
  }
  if (path.startsWith('/api/canvas-frames/')) return send(200, 'text/html;charset=UTF-8', handed.get(path.split('/').at(-1)), { 'Content-Security-Policy': POLICY });
  if (path === '/api/sessions/home/decisions') {
    posts.push(JSON.parse(raw));
    const done = { type: 'node.completed', workflowId: 'w1', node: { ...card, state: 'approved', decidedAt: Date.now() } };
    log.push(done);
    streams.forEach((s) => s.write(frame(done, log.length - 1)));
    return json({});
  }
  if (path.startsWith('/api/')) return json({ items: [] });
  const asset = join(dist, normalize(path));
  if (extname(path) && asset.startsWith(dist) && statSync(asset, { throwIfNoEntry: false })?.isFile()) return send(200, TYPES[extname(path)] ?? 'application/octet-stream', readFileSync(asset));
  return send(200, 'text/html; charset=utf-8', readFileSync(join(dist, 'index.html')));
});
await new Promise((ready) => { server.listen(0, '127.0.0.1', ready); });
const base = `http://127.0.0.1:${server.address().port}`;

const failures = [];
let passed = 0;
const check = (name, ok, detail) => {
  if (ok) passed++;
  else { failures.push(name); console.log(`FAIL  ${name}  ${JSON.stringify(detail ?? null)}`); }
};

async function look(width, height, tone) {
  const browser = await chromium.launch(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM, args: ['--no-sandbox'] } : {});
  const name = `${width}x${height} ${tone}`;
  theme = tone;
  reset();
  const phone = width < 768;
  const context = await browser.newContext({ viewport: { width, height }, isMobile: phone, hasTouch: phone, locale: 'ko-KR' });
  context.setDefaultTimeout(15_000);
  const page = await context.newPage();
  const shot = (step) => page.screenshot({ path: `${out}/${width}x${height}-${tone}-${step}.png` });
  const at = (locator) => locator.boundingBox();
  try {
    await page.goto(`${base}/session/home`);
    const dock = page.locator('.waiting');
    const held = page.locator('.waiting iframe');
    const pick = page.getByTestId('confirm-answer-PROPOSED');
    await held.waitFor();
    await page.waitForFunction(() => document.querySelector('.waiting iframe')?.offsetHeight !== 120);
    await page.waitForTimeout(900);
    await shot('1-card');
    check(`${name}: the page said it is ready and is as tall as it asked`, (await at(held)).height > 120, await at(held));
    const links = await dock.locator('.cv-confirm-summary a').evaluateAll((all) => all.map((a) => [a.textContent, a.href, a.target]));
    check(`${name}: the address is a link by its label`, links.length === 1 && links[0][0] === 'app #12' && links[0][1].startsWith('https://github.com/') && links[0][2] === '_blank', links);
    check(`${name}: nothing is wider than the screen`, await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth));
    if (height > 640) {
      const [d, f, p] = [await at(dock), await at(held), await at(pick)];
      check(`${name}: the page and the choices are seen together without scrolling`, f.y >= d.y && p.y - f.y >= 100 && p.y + p.height <= d.y + d.height, { d, f, p });
    }

    await page.getByTestId('confirm-preview-wide').click();
    await page.waitForTimeout(300);
    await shot('2-wide');
    const [w, p] = [await at(page.getByTestId('confirm-conf-form-1')), await at(pick)];
    check(`${name}: widened, the card takes the window and the choice is in it`, w.x === 0 && w.y === 0 && w.width === width && w.height === height && p.y + p.height <= height, { w, p });
    check(`${name}: widening loads the page once`, handed.size === 1, handed.size);
    await page.keyboard.press('Escape');
    check(`${name}: Esc narrows it again`, (await at(page.getByTestId('confirm-conf-form-1'))).x > 0 && posts.length === 0);

    await pick.click();
    await page.waitForFunction(() => !document.querySelector('.waiting'));
    check(`${name}: one press answers`, posts.length === 1 && posts[0].decision === 'approve' && posts[0].content?.pick === 'PROPOSED', posts);
  } catch (e) {
    check(`${name}: ran to its end`, false, String(e.message).slice(0, 400));
    await shot('failed').catch(() => undefined);
  } finally {
    await browser.close();
  }
}

await look(1280, 800, 'light');
await look(390, 780, 'light');
await look(390, 560, 'dark');
server.closeAllConnections();
server.close();
console.log(`${passed} passed, ${failures.length} failed — ${out}`);
process.exit(failures.length ? 1 : 0);
