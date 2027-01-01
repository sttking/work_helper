// The one logo of the voice, in a real browser: at the same place in a conversation, in an app, beside the Canvas, over an app shown
// alone and on a phone; going from one to another ends nothing. The shortcut works from the page and from inside an app. Pictures of it
// off, listening, thinking and speaking are left. What the person says is shown whole in the panel. Not part of the build. Serves the built screen with a stand-in agent and a stand-in
// voice of its own, so it needs no running server:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/voice-logo npm run voice-logo
//
// CHROMIUM: a browser to use instead of Playwright's.
import { mkdirSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';
import { microphone } from './microphone.mjs';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-voice-logo';
mkdirSync(out, { recursive: true });

const HASH = 'a'.repeat(64);
const APP = { id: 'sales', name: '분기 매출 현황', icon: 'chart', rail: 'main', bundleHash: HASH, group: 'mine', starred: true, place: 'pinned', pinned: true, editable: true };
const sheet = '<style>body{margin:0;padding:28px 36px;font:16px sans-serif;color:#222;background:#fff}td,th{padding:10px 22px;border-bottom:1px solid #ddd;text-align:right}</style>'
  + '<h1>분기 매출 현황 (지어낸 숫자)</h1><table><tr><th>분기</th><th>매출</th></tr><tr><td>1분기</td><td>62억</td></tr><tr><td>2분기</td><td>74억</td></tr><tr><td>3분기</td><td>58억</td></tr></table>';
// As the kit does (apps/_kit/draft-host.js): only the voice's key is told to the console.
// Longer than any screen, and slow to scroll by its own wish.
const TALL = '<style>html{scroll-behavior:smooth}</style><div style="height:4000px"></div><p id="end">끝</p>';
const appPage = `<!doctype html><meta charset="utf-8">${sheet}<input id="q" placeholder="찾기"><script>
const p = new URLSearchParams(location.hash.slice(1)); const c = new MessageChannel(); let key = null;
parent.postMessage({ type: 'qp-port', nonce: p.get('nonce') }, p.get('host'), [c.port2]);
const send = (m) => c.port1.postMessage({ jsonrpc: '2.0', ...m });
c.port1.onmessage = (e) => { if (e.data.id === 1) { key = e.data.result.hostContext.voiceKey; send({ method: 'ui/notifications/initialized' }); } };
send({ id: 1, method: 'ui/initialize', params: {} });
for (const type of ['keydown', 'keyup']) addEventListener(type, (e) => {
  if (key === 'Ctrl+Shift+Space' && e.isTrusted && e.code === 'Space' && (type === 'keyup' || (e.ctrlKey && e.shiftKey))) {
    e.preventDefault(); send({ method: 'quvi/notifications/voice-key', params: { down: type === 'keydown' } });
  }
}, true);
</script>`;

const now = Date.now();
const session = { id: 's1', title: '매출 정리', state: 'idle', createdAt: now, updatedAt: now, members: [] };
const events = [
  { type: 'workflow.started', workflowId: 'w0' },
  { type: 'message.completed', workflowId: 'w0', message: { type: 'userMessage', id: 'u0', text: '분기 매출을 캔버스에 띄워 줘', at: now } },
  { type: 'node.completed', workflowId: 'w0', node: { type: 'canvas', id: 'cv0', name: 'outputs/매출.html' } },
  { type: 'message.completed', workflowId: 'w0', message: { type: 'agentMessage', id: 'a0', phase: 'final', text: '매출 표를 캔버스로 보냈습니다.', at: now } },
  { type: 'workflow.completed', workflowId: 'w0', status: 'completed' },
  { type: 'session.updated', state: 'idle' },
];
const answers = {
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { id: 'user1', name: 'user1', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/settings': { settings: {}, applied: { language: 'ko', theme: 'light', timeDisplay: 'absolute', clock: '24h', defaultChat: 'off', startAppView: 'normal', voiceKey: 'Ctrl+Shift+Space' } },
  '/api/auth/account': { loginId: 'user1', name: 'user1', adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/apps/rail': { items: [APP] },
  '/api/apps/sales': APP,
  '/api/apps': { items: [APP, { ...APP, id: 'stock', name: '재고 현황', starred: false }], total: 2, page: 1, size: 20, folders: [], counts: { all: 2, mine: 2 }, openable: 2 },
  '/api/app-stars': {},
  '/api/sessions': { items: [session] },
  '/api/sessions/s1': session,
  '/api/sessions/to-check': { items: [], count: 0 },
  '/api/capabilities': { features: { voice: true, dictation: {} } },
  '/api/rooms': { rooms: [] },
};
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2', '.wasm': 'application/wasm' };
let drawn = '';
let stream = null;
const looked = [];
let seq = 100;
// Told since, to whoever opens the conversation again.
const told = [];
const push = (event) => { seq += 1; told.push({ seq, ...event }); stream.write(`id: ${seq}\ndata: ${JSON.stringify({ seq, ...event })}\n\n`); };
const server = createServer(async (req, res) => {
  const path = new URL(req.url, 'http://x').pathname;
  const send = (type, body) => { res.writeHead(200, { 'Content-Type': type }); res.end(body); };
  const json = (body) => send('application/json', JSON.stringify(body));
  const html = (body) => send('text/html; charset=utf-8', body);
  if (path === `/apps-run/${HASH}/index.html`) return html(appPage);
  if (path === '/api/sessions/stream' || path === '/api/sessions/s1/stream') {
    // Held open: a stream that ends draws the reconnecting line.
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write(': open\n\n');
    if (path.includes('s1')) stream = res;
    if (path.includes('s1')) [...events.map((e, i) => ({ seq: i + 1, ...e })), ...told].forEach((e) => res.write(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
    return undefined;
  }
  if (path === '/api/sessions/s1/canvas') return html(`<!doctype html><html><head><meta charset="utf-8"></head><body>${sheet}${TALL}</body></html>`);
  if (path === '/api/sessions/s1/canvas-frames') {
    drawn = '';
    for await (const part of req) drawn += part;
    return json({ path: '/api/canvas-frames/made-up' });
  }
  if (path === '/api/canvas-frames/made-up') return html(drawn);
  if (path === '/api/sessions/s1/messages' || path === '/api/sessions/s1/answers') {
    let body = '';
    for await (const part of req) body += part;
    if (path.endsWith('answers')) looked.push(JSON.parse(body));
    return json({ workflowId: 'w5', mode: 'started' });
  }
  if (answers[path]) return json(answers[path]);
  if (path.startsWith('/api/')) return json({ items: [] });
  const file = join(dist, normalize(path));
  if (extname(path) && file.startsWith(dist) && statSync(file, { throwIfNoEntry: false })?.isFile()) return send(TYPES[extname(path)] ?? 'application/octet-stream', readFileSync(file));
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
const step = async (name, run) => { try { await run(); } catch (e) { check(name, false, String(e).split('\n')[0]); } };

const browser = await chromium.launch({
  ...(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : {}),
  args: ['--no-sandbox', '--disable-dev-shm-usage', '--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'],
});
const LOGO = '[data-testid=voice]';
async function open(address, options = {}, script = null) {
  const context = await browser.newContext({ viewport: { width: 1280, height: 720 }, locale: 'ko-KR', permissions: ['microphone'], ...options });
  context.setDefaultTimeout(8_000);
  const page = await context.newPage();
  if (script) await page.addInitScript(script);
  page.opened = 0;
  page.answered = [];
  await page.routeWebSocket(/\/api\/voice$/, (ws) => {
    page.voice = ws;
    ws.onMessage((m) => {
      const op = typeof m === 'string' ? JSON.parse(m).op : '';
      if (op === 'start') { page.opened += 1; setTimeout(() => ws.send('{"op":"ready"}'), page.readyAfter ?? 0); }
      // It greets with nothing, and is silent about what it is told.
      if (op === 'toolResult') page.answered.push(JSON.parse(m));
      if (op === 'text') ws.send('{"op":"turnEnd"}');
    });
  });
  await page.goto(base + address);
  await page.locator(LOGO).waitFor();
  return page;
}
const inState = (page, state) => page.locator(`${LOGO}[data-state=${state}]`).waitFor();
const shot = (page, name) => page.screenshot({ path: `${out}/${name}.png` });
const place = async (page) => {
  const b = await page.locator(LOGO).evaluate((e) => { const r = e.parentElement.getBoundingClientRect(); return [r.x, r.y]; });
  return b.map(Math.round).join();
};
const pressable = (page) => page.evaluate((s) => {
  const el = document.querySelector(s);
  const r = el.getBoundingClientRect();
  return el.contains(document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2));
}, LOGO);
const say = (page, what) => page.voice.send(JSON.stringify(what));
/** Six seconds of a tone, as the voice's own sound: 16 bits, 24 kHz. */
const tone = Buffer.alloc(24000 * 2 * 6);
for (let i = 0; i < tone.length / 2; i++) tone.writeInt16LE(Math.round(9000 * Math.sin(i / 9) * Math.abs(Math.sin(i / 2600))), i * 2);

/** Every state of the logo on one screen, photographed. */
async function states(name, page, tap = (s) => page.click(s)) {
  await inState(page, 'off');
  check(`${name}: the logo can be pressed`, await pressable(page));
  await shot(page, `${name}-1-off`);
  await tap(LOGO);
  await inState(page, 'listening');
  await page.waitForTimeout(300);
  await shot(page, `${name}-2-listening`);
  say(page, { op: 'toolCall', id: 't1', name: 'on_screen', args: {} });
  await inState(page, 'thinking');
  await page.waitForTimeout(300);
  await shot(page, `${name}-3-thinking`);
  say(page, { op: 'said', text: '3분기 매출은 58억이고, 2분기보다 16억 줄었습니다.' });
  page.voice.send(tone);
  await inState(page, 'speaking');
  await page.waitForTimeout(500);
  await shot(page, `${name}-4-speaking`);
  say(page, { op: 'turnEnd' });
}

const places = {};
await step('chat', async () => {
  const page = await open('/session/s1');
  await page.getByText('캔버스로 보냈습니다').waitFor();
  places.chat = await place(page);
  check('no other microphone or voice button stands in the composer', await page.locator('[data-testid=dictation-start], .question-mic-btn, .app-voice').count() === 0);
  await states('chat', page);
  // Going to an app ends nothing.
  await page.locator('a[href="/app/sales"]').first().click();
  await page.frameLocator('iframe').locator('#q').waitFor();
  check('the voice goes on on another screen', page.opened === 1 && await page.locator(LOGO).getAttribute('aria-pressed') === 'true', page.opened);
  await page.keyboard.press('Escape');
  await inState(page, 'off');
  check('Esc ends it', true);
  await page.context().close();
});
await step('app', async () => {
  const page = await open('/app/sales');
  const inside = page.frameLocator('iframe');
  await inside.locator('#q').waitFor();
  places.app = await place(page);
  await states('app', page);
  await page.click('[data-testid=voice-end]');
  await inState(page, 'off');
  await inside.locator('#q').click();
  await page.keyboard.press('Control+Shift+Space');
  await inState(page, 'listening');
  check('the key pressed inside an app turns the voice on', true);
  check('the key writes nothing into the app', await inside.locator('#q').inputValue() === '');
  await page.context().close();
});
await step('canvas', async () => {
  const page = await open('/session/s1');
  await page.locator('[data-testid="canvas-cv0"]').click();
  await page.frameLocator('[data-testid=canvas-frame]').getByText('분기 매출 현황').waitFor();
  await page.waitForTimeout(600);
  places.canvas = await place(page);
  await states('canvas', page);
  await page.context().close();
});
await step('full screen', async () => {
  const page = await open('/app/sales?view=fill');
  await page.frameLocator('iframe').locator('#q').waitFor();
  await page.mouse.move(640, 600);
  await page.locator('[data-testid=app-view-leave]').waitFor({ state: 'hidden' });
  places.full = await place(page);
  await states('full', page);
  await page.context().close();
});
await step('phone', async () => {
  const page = await open('/session/s1', { viewport: { width: 390, height: 780 }, isMobile: true, hasTouch: true });
  await page.getByText('캔버스로 보냈습니다').waitFor();
  await states('phone', page, (s) => page.tap(s));
  check('the phone\'s way to end it can be seen', await page.locator('[data-testid=voice-end]').isVisible());
  const over = await page.evaluate((s) => {
    const a = document.querySelector(s).getBoundingClientRect();
    const b = document.querySelector('textarea').getBoundingClientRect();
    return a.bottom <= b.top;
  }, LOGO);
  check('the logo covers no part of the phone\'s composer', over);
  await page.context().close();
});
for (const [name, options] of [['desk', {}], ['phone', { viewport: { width: 390, height: 780 }, isMobile: true, hasTouch: true }]]) {
  await step(`${name}: the sound's settings`, async () => {
    const page = await open('/session/s1', options);
    await page.click(LOGO);
    await inState(page, 'listening');
    await page.click('[data-testid=voice-settings]');
    const used = page.locator('[data-testid=voice-mic-used]');
    const first = await used.textContent();
    // The stand-in microphone beeps now and then.
    await page.waitForFunction(() => Number(/scaleX\((.*)\)/.exec(document.querySelector('[data-testid=voice-meter] span').style.transform)?.[1]) > 0.1);
    await page.locator('[data-testid=voice-mic] option').nth(2).waitFor({ state: 'attached' });
    await shot(page, `sound-${name}`);
    const box = await page.locator('.voice-settings__body').boundingBox();
    check(`${name}: the settings stand whole on the screen`, box.x >= 0 && box.y >= 0 && box.x + box.width <= page.viewportSize().width, box);
    await page.selectOption('[data-testid=voice-mic]', { index: 2 });
    await page.waitForFunction((was) => document.querySelector('[data-testid=voice-mic-used]').textContent !== was, first);
    // Its first beep is sometimes taken for speech, and the voice listens again only when no answer has come for three seconds.
    await inState(page, 'listening');
    check(`${name}: another microphone is in use in the same talk`, page.opened === 1, page.opened);
    await page.locator('[data-testid=voice-volume]').fill('0');
    await page.keyboard.press('Escape');
    await page.locator('[data-testid=voice-unsilence]').click();
    const kept = await page.evaluate(() => JSON.parse(localStorage.getItem('quring.voice.sound')));
    check(`${name}: the choice is kept, without a device's name`, kept.volume === 100 && kept.mic !== '' && !/Fake/.test(JSON.stringify(kept)), kept);
    await page.context().close();
  });
}
for (const [name, options, tap] of [['desk', {}, 'click'], ['phone', { viewport: { width: 390, height: 780 }, isMobile: true, hasTouch: true }, 'tap']]) {
  await step(`moves (${name})`, async () => {
    const page = await open('/session/s1', options);
    await page.getByText('캔버스로 보냈습니다').waitFor();
    await page.evaluate(() => { window.sameDocument = true; });
    await page.locator('#questionInput').fill('쓰다 만 질문');
    await page[tap](LOGO);
    await inState(page, 'listening');
    const asks = async (id, args) => {
      say(page, { op: 'toolCall', id, name: 'open_screen', args });
      for (let i = 0; i < 80 && !page.answered.some((a) => a.id === id); i++) await page.waitForTimeout(100);
      const { result } = page.answered.find((a) => a.id === id) ?? {};
      say(page, { op: 'said', text: '열었습니다.' });
      say(page, { op: 'turnEnd' });
      return result;
    };
    const listed = await asks('m1', { place: 'explore' });
    await page.locator('[data-testid=apps-list]').getByText('재고 현황').waitFor();
    check(`${name}: it is told what the screen it came to lists`, listed?.moved === true && listed.lists?.names.includes('재고 현황'), listed);
    await shot(page, `${name}-6-explore`);
    const app = await asks('m2', { place: 'app', name: '분기매출현황' });
    await page.frameLocator('iframe').locator('#q').waitFor();
    check(`${name}: it opens an app by its name`, app?.app !== undefined, app);
    await asks('m3', { place: 'conversation', id: 's1' });
    await page.getByText('캔버스로 보냈습니다').waitFor();
    check(`${name}: what was written is there on coming back`, await page.locator('#questionInput').inputValue() === '쓰다 만 질문');
    check(`${name}: the talk goes on, in the same page`, page.opened === 1 && await page.evaluate(() => window.sameDocument === true), page.opened);
    await page.context().close();
  });
}
await step('closed and held', async () => {
  const page = await open('/session/s1');
  // The model answers late, so that the hold that calls the voice is seen while it connects.
  page.readyAfter = 600;
  const near = async (name) => {
    const b = await page.locator('.voice').boundingBox();
    await page.screenshot({ path: `${out}/${name}.png`, clip: { x: b.x - 400, y: b.y - 200, width: 480, height: 290 } });
  };
  const signs = () => page.evaluate((s) => {
    const logo = document.querySelector(s);
    return { mic: logo.dataset.mic, badge: !!logo.querySelector('.voice-logo__mic'), orb: logo.querySelector('.voice-orb')?.className ?? '', words: document.querySelector('[data-testid=voice-state]')?.textContent };
  }, LOGO);
  const hold = async () => { await page.keyboard.down('Control'); await page.keyboard.down('Shift'); await page.keyboard.down('Space'); };
  const letGo = async () => { for (const key of ['Space', 'Shift', 'Control']) await page.keyboard.up(key); };
  // Also what is drawn for a moment only.
  await page.evaluate((s) => {
    window.saidClosed = [];
    const look = () => {
      const logo = document.querySelector(s);
      const words = document.querySelector('[data-testid=voice-state]')?.textContent ?? '';
      if (logo.querySelector('.voice-logo__mic, .voice-orb--muted') || words === '마이크 닫힘') window.saidClosed.push(`${logo.dataset.state}: ${words}`);
    };
    new MutationObserver(look).observe(document.querySelector('.voice'), { subtree: true, childList: true, attributes: true, characterData: true });
  }, LOGO);
  await hold();
  await inState(page, 'hearing');
  await page.waitForTimeout(300);
  check('a hold that calls the voice never says that the microphone is closed', (await page.evaluate(() => window.saidClosed)).length === 0, await page.evaluate(() => window.saidClosed));
  await letGo();
  await page.locator(`${LOGO}[data-mic=closed]`).waitFor();
  await page.waitForTimeout(300);
  await near('closed-1-rest');
  const rest = await signs();
  check('at rest one sign says that the microphone is closed', rest.orb.includes('muted') && !rest.badge, rest);
  await hold();
  await inState(page, 'hearing');
  await page.waitForTimeout(300);
  await near('closed-2-held');
  const held = await signs();
  check('nothing says so while the key is held', held.mic === 'open' && !held.badge && !held.orb.includes('muted'), held);
  await letGo();
  await page.locator(`${LOGO}[data-mic=closed]`).waitFor();
  const after = await signs();
  check('let go, it is closed as before', after.orb.includes('muted') && !after.badge, after);
  page.voice.send(JSON.stringify({ op: 'said', text: '3분기 매출은 58억입니다.' }));
  page.voice.send(tone);
  await inState(page, 'speaking');
  await page.waitForTimeout(300);
  await near('closed-3-speaking');
  const speaking = await signs();
  check('while it speaks, the badge alone says so', speaking.badge && !speaking.orb.includes('muted'), speaking);
  await page.context().close();
});
for (const [name, options] of [['desk', {}], ['phone', { viewport: { width: 390, height: 780 }, isMobile: true, hasTouch: true }]]) {
  await step(`writes (${name})`, async () => {
    const page = await open('/session/s1', options);
    await page.getByText('캔버스로 보냈습니다').waitFor();
    await page.locator('#questionInput').fill('먼저 쓴 글.');
    const { x, y, width, height } = await page.locator(LOGO).boundingBox();
    await page.mouse.move(x + width / 2, y + height / 2);
    await page.mouse.down();
    await inState(page, 'hearing');
    await page.mouse.up();
    await page.waitForTimeout(400);
    check(`${name}: held, it calls the voice and records into no box`, page.opened === 1 && await page.locator('#questionInput').inputValue() === '먼저 쓴 글.');
    const text = '다음 주 회의는 화요일 세 시로 옮깁니다. 자료는 월요일까지 올려 주세요.';
    const answer = async (id, tool, args) => {
      say(page, { op: 'toolCall', id, name: tool, args });
      for (let i = 0; i < 60 && !page.answered.some((a) => a.id === id); i++) await page.waitForTimeout(100);
      say(page, { op: 'turnEnd' });
      return page.answered.find((a) => a.id === id)?.result;
    };
    const written = await answer('w1', 'write_down', { text, asking: '이렇게 적어 줘' });
    check(`${name}: what is said is written behind what was typed`, written?.ok === true && await page.locator('#questionInput').inputValue() === `먼저 쓴 글. ${text}`, written);
    const seen = await answer('w2', 'on_screen', {});
    check(`${name}: it is told of the field, not of what stands in it`, seen?.screen?.fields?.length === 1 && !JSON.stringify(seen.screen.fields).includes('회의'), seen?.screen?.fields);
    check(`${name}: nothing was sent`, await page.getByText('화요일 세 시').count() === 0 || await page.locator('#questionInput').inputValue() !== '');
    await shot(page, `${name}-7-written`);
    await page.context().close();
  });
}
for (const [name, options] of [['desk', {}], ['phone', { viewport: { width: 390, height: 780 }, isMobile: true, hasTouch: true }]]) {
  await step(`works the screen (${name})`, async () => {
    const page = await open('/session/s1', options);
    await page.getByText('캔버스로 보냈습니다').waitFor();
    await page[name === 'phone' ? 'tap' : 'click'](LOGO);
    await inState(page, 'listening');
    let n = 0;
    const answer = async (tool, args) => {
      const id = `h${n += 1}`;
      say(page, { op: 'toolCall', id, name: tool, args });
      for (let i = 0; i < 80 && !page.answered.some((a) => a.id === id); i++) await page.waitForTimeout(100);
      say(page, { op: 'said', text: '네.' });
      say(page, { op: 'turnEnd' });
      return page.answered.find((a) => a.id === id)?.result;
    };
    const items = (await answer('open_screen', { place: 'explore' }))?.screen?.items ?? [];
    const search = items.find((i) => i.kind === 'type');
    const order = items.find((i) => i.kind === 'choose');
    const apps = items.filter((i) => i.kind === 'link').map((i) => i.name);
    check(`${name}: it is told the list in its order, with its search and filters`, search && order?.options.length > 1 && apps.join() === '분기 매출 현황,재고 현황', items);
    check(`${name}: no button that writes is told of`, !items.some((i) => /가져오기|새 폴더|고정|첫 화면/.test(i.name)), items.map((i) => i.name));
    if (name === 'desk') {
      await page.locator('[data-testid=apps-row-stock] td').nth(1).hover();
      const { screen } = await answer('on_screen', {});
      check('desk: "this" is the row the mouse is on', screen.items.find((i) => i.ref === screen.pointed)?.name === '재고 현황', screen.pointed);
    }
    const second = items.filter((i) => i.kind === 'link')[1];
    await answer('act_on_screen', { action: 'point', ref: second?.ref });
    check(`${name}: it marks what it speaks of`, await page.locator('[data-testid=apps-row-stock] [data-pointed]').count() === 1);
    await shot(page, `${name}-8-pointed`);
    const chosen = await answer('act_on_screen', { action: 'choose', ref: order?.ref, value: order?.options.at(-1) });
    check(`${name}: it picks an order`, chosen?.screen?.items.find((i) => i.ref === order.ref)?.value === order.options.at(-1), chosen);
    const asked = page.waitForRequest((r) => new URL(r.url()).searchParams.get('q') === '재고');
    const typed = await answer('act_on_screen', { action: 'type', ref: search?.ref, value: '재고' });
    await asked;
    check(`${name}: it searches, and is not told the words that stand there`, typed?.ok === true && !JSON.stringify(typed.screen.items.find((i) => i.ref === search.ref)).includes('재고'), typed);
    const target = typed.screen.items.filter((i) => i.kind === 'link').find((i) => i.name === '분기 매출 현황');
    const opened = await answer('act_on_screen', { action: 'press', ref: target?.ref });
    check(`${name}: it opens an item, and is told of the app`, opened?.app !== undefined && new URL(page.url()).pathname === '/app/sales', opened);
    const gone = await answer('act_on_screen', { action: 'press', ref: target?.ref });
    check(`${name}: what is gone is not pressed`, gone?.ok === false, gone);
    check(`${name}: the talk went on`, page.opened === 1);
    await page.context().close();
  });
}
await step('scrolls the page in the Canvas', async () => {
  const page = await open('/session/s1');
  await page.locator('[data-testid="canvas-cv0"]').click();
  const inside = page.frameLocator('[data-testid=canvas-frame]');
  await inside.locator('#end').waitFor();
  await page.click(LOGO);
  await inState(page, 'listening');
  let n = 0;
  const scroll = async (to) => {
    const id = `c${n += 1}`;
    say(page, { op: 'toolCall', id, name: 'work_canvas', args: { action: 'scroll', to } });
    for (let i = 0; i < 120 && !page.answered.some((a) => a.id === id); i++) await page.waitForTimeout(100);
    say(page, { op: 'turnEnd' });
    return { told: page.answered.find((a) => a.id === id)?.result, at: await inside.locator('html').evaluate((el) => el.scrollTop) };
  };
  const down = await scroll('down');
  check('down moves the page in the Canvas by about a screen', down.told?.done === true && down.at > 100 && down.at < 1000, down);
  const bottom = await scroll('bottom');
  check('bottom shows its end', bottom.told?.done === true && bottom.at > 3000, bottom);
  await shot(page, 'canvas-scrolled');
  const again = await scroll('down');
  check('at the end it is told that nothing moved', again.told?.done === false && again.at === bottom.at, again);
  const top = await scroll('top');
  check('top goes back', top.told?.done === true && top.at === 0, top);
  await page.context().close();
});
await step('the agent works the screen', async () => {
  const page = await open('/session/s1');
  await page.getByText('캔버스로 보냈습니다').waitFor();
  await page.locator('#questionInput').fill('둘러보기에서 앱을 골라 보자');
  await Promise.all([page.waitForResponse((r) => r.url().endsWith('/s1/messages')), page.locator('#questionInput').press('Enter')]);
  push({ type: 'workflow.started', workflowId: 'w5' });
  push({ type: 'message.completed', workflowId: 'w5', message: { type: 'userMessage', id: 'u5', text: '둘러보기에서 앱을 골라 보자', at: Date.now() } });
  const asks = async (id, action) => {
    push({ type: 'node.started', workflowId: 'w5', node: { type: 'canvasLook', id, mode: 'screen', actions: [action], state: 'open' } });
    for (let i = 0; i < 80 && !looked.some((a) => a.questionId === id); i++) await page.waitForTimeout(100);
    const given = looked.filter((a) => a.questionId === id);
    return given.length === 1 ? JSON.parse(given[0].answer).shape : given;
  };
  const listed = await asks('k1', { action: 'go', place: 'explore' });
  check('the agent: it takes the person there and is told what stands there', listed.did?.ok === true && listed.items?.some((i) => i.name === '재고 현황'), listed);
  await page.waitForTimeout(1_500);
  const app = listed.items?.find((i) => i.name === '분기 매출 현황');
  const opened = await asks('k2', { action: 'press', ref: app?.ref });
  check('the agent: it opens an item after the conversation was left', opened.did?.ok === true && new URL(page.url()).pathname === '/app/sales', opened);
  await page.context().close();
});
const FIRST = '지난 분기 매출을 지역별로 나눠서 보여 주고,';
const REST = '그중에서 제일 많이 늘어난 지역이 어디인지 알려 줘. 줄어든 지역이 있으면 왜 줄었는지도 같이 정리해서, 다음 주 회의에서 쓸 수 있게 짧은 문장 세 개로 만들어 줘.';
const LONG = Array.from({ length: 12 }, (_, i) => `${i + 1}번째로 볼 것은 지난달과 견준 지역별 매출입니다.`).join(' ');
const HEARD = '[data-testid=voice-heard]';
for (const [name, address, options] of [
  ['desk', '/session/s1', {}], ['phone', '/session/s1', { viewport: { width: 390, height: 780 }, isMobile: true, hasTouch: true }],
  ['low', '/session/s1', { viewport: { width: 780, height: 390 } }], ['alone', '/app/sales?view=fill', {}],
]) {
  await step(`what the person said (${name})`, async () => {
    const page = await open(address, options, microphone);
    await page.click(LOGO);
    await inState(page, 'listening');
    const speaks = async (text) => {
      await page.evaluate(() => window.speaks(true));
      await inState(page, 'hearing');
      say(page, { op: 'heard', text });
      await page.waitForFunction(([at, end]) => document.querySelector(at)?.textContent.endsWith(end), [HEARD, text]);
    };
    const pauses = async () => {
      await page.evaluate(() => window.speaks(false));
      await inState(page, 'thinking');
    };
    const heard = () => page.locator(HEARD).evaluate((el) => ({
      text: el.textContent, unsure: el.hasAttribute('data-unsure'), top: el.scrollTop, left: el.scrollHeight - el.clientHeight - el.scrollTop, lines: el.clientHeight / parseFloat(getComputedStyle(el).lineHeight),
    }));
    const whole = async (when) => {
      const box = await page.locator('.voice-panel').boundingBox();
      const size = page.viewportSize();
      check(`${name}: the panel stands whole on the screen ${when}`, box.x >= 0 && box.y >= 0 && box.x + box.width <= size.width && box.y + box.height <= size.height, box);
    };
    await speaks(FIRST);
    check(`${name}: words stand there before they are answered, set apart`, (await heard()).unsure, await heard());
    await pauses();
    await speaks(REST);
    check(`${name}: what was said before a pause stays`, (await heard()).text === `${FIRST} ${REST}`, await heard());
    await shot(page, `${name}-9-heard`);
    await pauses();
    say(page, { op: 'said', text: '제일 많이 늘어난 곳은 남부입니다.' });
    page.voice.send(tone.subarray(0, 24000 * 2 * 2));
    await inState(page, 'speaking');
    await page.getByTestId('voice-caption').waitFor();
    const answered = await heard();
    check(`${name}: answered, they are all there and no longer set apart`, answered.text === `${FIRST} ${REST}` && !answered.unsure, answered);
    await shot(page, `${name}-10-answered`);
    await whole('with an answer');
    say(page, { op: 'turnEnd' });
    await inState(page, 'listening');

    await speaks(LONG);
    const long = await heard();
    check(`${name}: long words stand at their end, in a few lines`, long.top > 0 && long.left < 2 && long.lines <= 6.1, long);
    await whole('with long words');
    await shot(page, `${name}-11-long`);
    await page.locator(HEARD).evaluate((el) => { el.scrollTop = 0; });
    say(page, { op: 'heard', text: ' 그리고 하나 더 있습니다.' });
    await page.waitForFunction((at) => document.querySelector(at).textContent.endsWith('더 있습니다.'), HEARD);
    check(`${name}: read from their beginning, they are not pulled down by new ones`, (await heard()).top === 0, await heard());
    await pauses();
    say(page, { op: 'toolCall', id: 'c1', name: 'carry_on', args: {} });
    say(page, { op: 'turnEnd' });
    await inState(page, 'listening');
    check(`${name}: not meant for the voice, they are gone and those before stand again`, (await heard()).text === `${FIRST} ${REST}`, await heard());
    await page.context().close();
  });
}
check('the logo stands at the same place on every screen', new Set(Object.values(places)).size === 1, places);

await browser.close();
server.closeAllConnections();
server.close();
console.log(`${passed} passed, ${failures.length} failed; pictures in ${out}`);
process.exit(failures.length ? 1 : 0);
