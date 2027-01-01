// While an answer comes, the list goes down with it, and stops where the first bubble of that answer stands at the top. The person who
// reads above is not moved. Not part of the build: a real browser measures it, because jsdom lays nothing out. Serves the built screen
// with a stand-in agent of its own, so it needs no running server:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/follow-answer npm run follow-answer
//
// DIST: another built screen to measure. LOOK_ONLY=1: what happened only, no checks (a screen from before). ONLY: scenes whose name has it.
// CHROMIUM: a browser to use instead of Playwright's.
import { mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-follow-answer';
const lookOnly = process.env.LOOK_ONLY === '1';
mkdirSync(out, { recursive: true });

// ---- the stand-in agent. The people and the words are made up. A check tells it what to say through /say.
const now = Date.now();
const LINE = '지점별 매출을 정리하면서 확인한 내용입니다. ';
const LONG = Array.from({ length: 30 }, (_, i) => `${i + 1}. ${LINE}`).join('\n');
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2' };
const person = { id: 'user1', name: '김하나' };
const members = [person, { id: 'user2', name: '이두리' }];
const talks = new Map();
function talkOf(id) {
  if (talks.has(id)) return talks.get(id);
  const talk = { events: [], open: new Set(), turns: 0 };
  talks.set(id, talk);
  if (id === 'work') return talk;
  for (let i = 0; i < 12; i++) {
    const w = `w${i}`;
    const report = id === 'home' && i === 11 ? { origin: 'report', reports: [{ sessionId: 'work', title: '맡긴 작업', status: 'completed' }] } : {};
    tell(talk, { type: 'workflow.started', workflowId: w });
    tell(talk, { type: 'message.completed', workflowId: w, message: { type: 'userMessage', id: `u${i}`, text: `${i + 1}번째 질문입니다`, at: now, ...report } });
    tell(talk, { type: 'message.completed', workflowId: w, message: { type: 'agentMessage', id: `a${i}`, phase: 'final', text: `${i + 1}번째 답입니다. ${LINE.repeat(3)}`, at: now } });
    tell(talk, { type: 'workflow.completed', workflowId: w, status: 'completed' });
  }
  tell(talk, { type: 'session.updated', state: 'idle' });
  return talk;
}
function tell(talk, event) {
  const e = { seq: talk.events.length + 1, ...event };
  talk.events.push(e);
  talk.open.forEach((res) => res.write(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
}
function said(talk, text) {
  const running = talk.events.findLast((e) => e.type === 'workflow.started' || e.type === 'workflow.completed');
  if (running.type === 'workflow.started') return { mode: 'joined', workflowId: running.workflowId };
  const workflowId = `s${++talk.turns}`;
  setTimeout(() => {
    tell(talk, { type: 'workflow.started', workflowId });
    tell(talk, { type: 'message.completed', workflowId, message: { type: 'userMessage', id: `u-${workflowId}`, text, at: Date.now() } });
    tell(talk, { type: 'session.updated', state: 'running' });
  }, 40);
  return { mode: 'started', workflowId };
}

const roomSaid = Array.from({ length: 30 }, (_, i) => ({
  id: `m${i}`, type: 'message', authorId: members[i % 2].id, authorName: members[i % 2].name, mine: i % 2 === 0, text: `${i + 1}번째 말입니다`, at: now - (40 - i) * 6e4,
}));
const room = { id: 'r1', kind: 'group', name: '발표 준비', title: '발표 준비', people: members, size: 2, canWrite: true, canInvite: true,
  canLeave: true, agentsRead: false, canChangeAgentAccess: true, unread: 0 };
const answers = {
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { ...person, roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/settings': { settings: {}, applied: { language: 'ko', theme: 'light', timeDisplay: 'absolute', clock: '24h', defaultChat: 'on' } },
  '/api/auth/account': { loginId: 'user1', name: person.name, adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/app-stars': {},
  '/api/sessions': { items: [{ id: 'home', title: '기본 채팅', state: 'idle', defaultChat: true, createdAt: now, updatedAt: now }] },
  '/api/sessions/to-check': { items: [], count: 0 },
  '/api/capabilities': { features: { attachments: true, imageInput: true } },
  '/api/rooms': { rooms: [] },
  '/api/rooms/r1': room,
};

const server = createServer((req, res) => {
  const path = new URL(req.url, 'http://x').pathname;
  const json = (body) => { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(body)); };
  const body = (then) => {
    let text = '';
    req.on('data', (d) => { text += d; });
    req.on('end', () => then(JSON.parse(text)));
  };
  const one = /^\/api\/sessions\/([^/]+)(\/.*)?$/.exec(path);
  if (path === '/api/rooms/r1/messages' && req.method === 'POST') {
    return body(({ text }) => setTimeout(() => {
      roomSaid.push({ ...roomSaid[0], id: `m${roomSaid.length}`, text, at: Date.now() });
      json({ messageId: roomSaid.at(-1).id });
    }, 60));
  }
  if (path === '/api/rooms/r1/messages') return json({ messages: roomSaid });
  if (answers[path]) return json(answers[path]);
  if (path.endsWith('/stream')) {
    // Held open: a stream that ends draws the reconnecting line.
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write(': open\n\n');
    if (one && one[1] !== 'stream') {
      const talk = talkOf(one[1]);
      talk.events.forEach((e) => res.write(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
      talk.open.add(res);
      req.on('close', () => talk.open.delete(res));
    }
    return undefined;
  }
  if (one?.[2] === '/messages' && req.method === 'POST') return body((b) => setTimeout(() => json(said(talkOf(one[1]), b.text ?? b.message)), 30));
  if (one && !one[2]) return json({ id: one[1], title: '지점별 매출', state: 'idle', createdAt: now, updatedAt: now, members: [], defaultChat: one[1] === 'home' });
  if (path.startsWith('/api/')) return json({ items: [] });
  const file = join(dist, normalize(path));
  if (extname(path) && file.startsWith(dist) && statSync(file, { throwIfNoEntry: false })?.isFile()) {
    res.writeHead(200, { 'Content-Type': TYPES[extname(path)] ?? 'application/octet-stream' });
    return res.end(readFileSync(file));
  }
  res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
  return res.end(readFileSync(join(dist, 'index.html')));
});
await new Promise((ready) => { server.listen(0, '127.0.0.1', ready); });
const base = `http://127.0.0.1:${server.address().port}`;

const wait = (ms) => new Promise((done) => { setTimeout(done, ms); });

/** An answer of `text` in the turn that runs, `ms` between pieces of `piece` characters. */
async function answer(talk, text, { id = 'ans', ms = 40, piece = 24, ends = true } = {}) {
  const w = talk.events.findLast((e) => e.type === 'workflow.started').workflowId;
  tell(talk, { type: 'message.started', workflowId: w, message: { type: 'agentMessage', id, text: '', phase: 'final', at: Date.now() } });
  for (let i = 0; i < text.length; i += piece) {
    tell(talk, { type: 'message.delta', workflowId: w, messageId: id, text: text.slice(i, i + piece) });
    await wait(ms);
  }
  tell(talk, { type: 'message.completed', workflowId: w, message: { type: 'agentMessage', id, text, phase: 'final', at: Date.now() } });
  if (ends) end(talk);
}
function begin(talk, w, text) {
  tell(talk, { type: 'workflow.started', workflowId: w });
  tell(talk, { type: 'message.completed', workflowId: w, message: { type: 'userMessage', id: `u-${w}`, text, at: Date.now() } });
  tell(talk, { type: 'session.updated', state: 'running' });
}
function end(talk) {
  const w = talk.events.findLast((e) => e.type === 'workflow.started').workflowId;
  tell(talk, { type: 'workflow.completed', workflowId: w, status: 'completed' });
  tell(talk, { type: 'session.updated', state: 'idle' });
}
const tool = (talk, id) => tell(talk, { type: 'node.completed', workflowId: talk.events.findLast((e) => e.type === 'workflow.started').workflowId,
  node: { type: 'toolCall', id, name: 'ExecuteSql', state: 'done', startedAt: Date.now(), endedAt: Date.now() } });
const SHORT_ANSWER = LINE.repeat(5);
const LONG_ANSWER = Array.from({ length: 24 }, () => LINE.repeat(3)).join('\n\n');
const THREE = [LONG_ANSWER.slice(0, 500), LONG_ANSWER.slice(0, 900), '어느 쪽으로 할까요?'].join('\n\n[[new_bubble]]\n\n');

// ---- the checks
const failures = [];
let passed = 0;
const check = (name, ok, detail) => {
  if (lookOnly) return;
  if (ok) passed++;
  else { failures.push(name); console.log(`FAIL  ${name}  ${JSON.stringify(detail) ?? ''}`); }
};
const browser = await chromium.launch(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM, args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'] } : {});
const report = {};

/** Each frame: time, where the list stands, what is left below, and how far below the list's top the answer `ans` begins. */
const watch = (page) => page.evaluate(() => {
  const el = document.querySelector('.chat-message-area');
  window.stood = [];
  const look = (t) => {
    const row = document.querySelector('[data-row="ans"] .message-agent-content');
    window.stood.push([t, el.scrollTop, el.scrollHeight - el.clientHeight - el.scrollTop, row ? row.getBoundingClientRect().top - el.getBoundingClientRect().top : null]);
    window.looking = requestAnimationFrame(look);
  };
  return new Promise((ready) => { window.looking = requestAnimationFrame((t) => { look(t); ready(); }); });
});
const stands = (page) => page.waitForFunction(() => window.stood.length > 60 && window.stood.slice(-30).every((x) => x[1] === window.stood.at(-1)[1]));
async function watched(page, name) {
  await stands(page);
  const stood = await page.evaluate(() => { cancelAnimationFrame(window.looking); return window.stood; });
  const steps = stood.slice(1).map(([, y], i) => y - stood[i][1]);
  const tops = stood.map((s) => s[3]).filter((y) => y !== null);
  const sum = {
    moved: Math.round(stood.at(-1)[1] - stood[0][1]), most: Math.round(Math.max(0, ...steps)), back: Math.round(Math.min(0, ...steps)),
    left: Math.round(stood.at(-1)[2]), mostLeft: Math.round(Math.max(...stood.map((s) => s[2]))),
    top: tops.length ? Math.round(tops.at(-1)) : null, leastTop: tops.length ? Math.round(Math.min(...tops)) : null,
    button: await page.locator('.chat-scroll-btn.is-shown').count() === 1,
  };
  report[name] = sum;
  console.log(`${name}: ${JSON.stringify(sum)}`);
  return sum;
}
async function scene(name, path, run, { less = false, phone = false } = {}) {
  if (process.env.ONLY && !name.includes(process.env.ONLY)) return;
  const context = await browser.newContext({ viewport: phone ? { width: 390, height: 700 } : { width: 1280, height: 800 },
    isMobile: phone, hasTouch: phone, reducedMotion: less ? 'reduce' : 'no-preference' });
  context.setDefaultTimeout(8000);
  const page = await context.newPage();
  try {
    await page.goto(base + path);
    await page.locator('.message-list').getByText(/번째/).last().waitFor();
    await page.waitForTimeout(400);
    await run(page, name, talkOf(path.split('/').at(-1)));
    await page.screenshot({ path: `${out}/${name.replace(/\W+/g, '-')}.png` });
  } catch (e) {
    failures.push(name);
    console.log(`FAIL  ${name}  ${e}`);
  } finally {
    await context.close();
  }
}
async function send(page, text = '이어서 알려 줘') {
  await page.locator('#questionInput').fill(text);
  await page.locator('#questionInput').press('Enter');
}
const settled = 700;
const followed = (name, s) => check(`${name}: at the bottom with the answer`, s.left <= 1 && !s.button, s);
const stopped = (name, s) => {
  check(`${name}: the answer's beginning stands at the top`, s.top >= 0 && s.top <= 110 && s.leastTop >= 0, s);
  check(`${name}: the rest is below, with the button to it`, s.left > 50 && s.button, s);
};
/** Sends, waits for the list to stand, lets `during` go with the answer, and tells what the list did while it came. */
const asks = (text, { during = async () => {}, before = async () => {}, asked, less, phone, speed } = {}) => [async (page, name, talk) => {
  await send(page, asked);
  await wait(900);
  await before(page, talk);
  await watch(page);
  await Promise.all([answer(talk, text, speed), during(page, talk)]);
  await wait(settled);
  return watched(page, name);
}, { less, phone }];
const wheel = async (page, dy) => { await page.locator('.chat-message-area').hover(); await page.mouse.wheel(0, dy); };

const scenes = [
  ['short answer', ...asks(SHORT_ANSWER), followed],
  ['long answer', ...asks(LONG_ANSWER), stopped],
  ['three bubbles', ...asks(THREE), stopped],
  ['three bubbles at once', ...asks(THREE, { speed: { piece: 1e6 } }), stopped],
  ['three bubbles, phone', ...asks(THREE, { phone: true }), stopped],
  ['less motion', ...asks(THREE, { less: true }), stopped],
  // ---- the ways following was lost
  ['wheel down while the sent words are gone down to', async (page, name, talk) => {
    await page.locator('#questionInput').fill(LONG);
    await page.locator('.chat-message-area').hover();
    await page.locator('#questionInput').press('Enter');
    await wait(130);
    for (let i = 0; i < 4; i++) { await page.mouse.wheel(0, 30); await wait(30); }
    await wait(900);
    await watch(page);
    await answer(talk, SHORT_ANSWER);
    await wait(settled);
    return watched(page, name);
  }, {}, followed],
  ['button down while words come', async (page, name, talk) => {
    await send(page);
    await wait(700);
    await wheel(page, -1500);
    await wait(300);
    await watch(page);
    await Promise.all([answer(talk, SHORT_ANSWER, { id: 'first', ends: false }), wait(200).then(() => page.locator('.chat-scroll-btn').click())]);
    tool(talk, 't1');
    await answer(talk, SHORT_ANSWER);
    await wait(settled);
    return watched(page, name);
  }, {}, followed],
  ['a slow page', ...asks(SHORT_ANSWER, { during: async (page) => {
    for (let i = 0; i < 6; i++) { await page.evaluate(() => { const until = performance.now() + 180; while (performance.now() < until); }); await wait(60); }
  } }), followed],
  ['up on a slow page', async (page, name, talk) => {
    await send(page);
    await wait(900);
    await page.locator('.chat-message-area').hover();
    await watch(page);
    const busy = page.evaluate(() => new Promise((done) => {
      document.querySelector('.chat-message-area').addEventListener('wheel', () => {
        const until = performance.now() + 600;
        while (performance.now() < until);
        done();
      }, { once: true, passive: true });
    }));
    await Promise.all([busy, wheel(page, -600), wait(100).then(() => answer(talk, SHORT_ANSWER))]);
    await wait(settled);
    return watched(page, name);
  }, {}, (name, s) => check(`${name}: stays where the person went`, s.left > 550 && s.button, s)],
  ['reading above', async (page, name, talk) => {
    await send(page);
    await wait(900);
    await wheel(page, -700);
    await wait(400);
    await watch(page);
    await answer(talk, THREE);
    await wait(settled);
    return watched(page, name);
  }, {}, (name, s) => check(`${name}: is not moved`, s.moved === 0 && s.most === 0 && s.back === 0 && s.button, s)],
  ['to the bottom from where it stopped', ...asks(LONG_ANSWER, { during: async (page) => {
    await page.locator('.chat-scroll-btn.is-shown').click();
  } }), followed],
  ['work goes on after words', async (page, name, talk) => {
    await send(page);
    await wait(900);
    await watch(page);
    await answer(talk, LONG_ANSWER, { id: 'said', ends: false, piece: 200 });
    await wait(300);
    tool(talk, 't1');
    // Until the words are typed out and the list stands.
    await stands(page);
    const stood = await page.evaluate(() => window.stood.at(-1)[2]);
    check(`${name}: the work is followed past the words`, stood <= 1, stood);
    await answer(talk, THREE);
    await wait(settled);
    return watched(page, name);
  }, {}, stopped],
  ['a waiting message below', ...asks(THREE, { during: async (page) => {
    await wait(100);
    await send(page, '이것도 봐 줘');
  } }), (name, s) => check(`${name}: the person's words are gone down to`, s.left <= 1, s)],
  ['room', async (page, name) => {
    await watch(page);
    roomSaid.push({ ...roomSaid[1], id: `m${roomSaid.length}`, text: LONG, at: Date.now() });
    await send(page, '네');
    await wait(1500);
    return watched(page, name);
  }, { path: '../messages/r1' }, (name, s) => check(`${name}: at the bottom`, s.left <= 1 && !s.button, s)],
  ['back from a work', async (page, name, talk) => {
    await page.getByText('맡긴 작업').click();
    await page.locator('.cv-back').click();
    await page.locator('[data-row]').last().waitFor();
    await wait(700);
    await watch(page);
    begin(talk, 'news', '다른 기기에서 한 말');
    await answer(talk, SHORT_ANSWER);
    await wait(settled);
    return watched(page, name);
  }, { path: 'home' }, followed],
  ['cards come and go', ...asks(SHORT_ANSWER, { during: async (page, talk) => {
    const card = (state) => tell(talk, { type: 'node.completed', workflowId: 's1', node: { type: 'confirmation', id: 'k', tool: 'send', summary: ['보고서를 보냅니다'], state, origin: 'declared', expiresAt: Date.now() + 36e5 } });
    await wait(150); card('waiting'); await wait(250); card('approved');
  } }), followed],
];
// One at a time: pages drawn side by side take each other's frames.
for (const [i, [name, run, options, expected]] of scenes.entries()) {
  await scene(name, `/session/${options.path ?? `c${i}`}`, async (page, n, talk) => expected?.(n, await run(page, n, talk)), options);
}

writeFileSync(`${out}/report.json`, JSON.stringify(report, null, 1));
await browser.close();
server.closeAllConnections();
server.close();
if (!lookOnly) console.log(`${passed} passed, ${failures.length} failed`);
process.exitCode = failures.length > 0 ? 1 : 0;
