// What was sent is gone down to smoothly, frame by frame: a long and a short message, an answer that begins on the way, a wheel turned
// up on the way, words sent into a running answer, a room of people, a phone; and at once where a conversation opens or less motion is
// asked for. A real browser measures it, because jsdom lays nothing out. Not part of the build. Serves the built screen with a stand-in
// agent of its own, so it needs no running server:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/smooth-send npm run smooth-send
//
// DIST: another built screen to measure. LOOK_ONLY=1: the distances only, no checks (a screen from before the glide).
// CHROMIUM: a browser to use instead of Playwright's.
import { mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-smooth-send';
const lookOnly = process.env.LOOK_ONLY === '1';
mkdirSync(out, { recursive: true });

// ---- the stand-in agent. The people and the words are made up.
const now = Date.now();
const LONG = Array.from({ length: 30 }, (_, i) => `${i + 1}. 지점별 매출을 정리하면서 확인할 내용입니다.`).join('\n');
const SHORT = '고마워요';
const ANSWER = '지점별 매출을 비교했습니다. 가 지점이 가장 높습니다.\n\n'.repeat(12);
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2' };
const person = { id: 'user1', name: '김하나' };
const members = [person, { id: 'user2', name: '이두리' }];

/** Each conversation is one check's own: `answerAfter` ms after a send its answer comes in pieces; `busy` has an answer running. */
const talks = new Map();
function talkOf(id) {
  if (talks.has(id)) return talks.get(id);
  const talk = { events: [], open: new Set(), answerAfter: id.startsWith('early') ? 120 : null, busy: id.startsWith('busy'), turns: 0 };
  talks.set(id, talk);
  for (let i = 0; i < 12; i++) {
    const w = `w${i}`;
    tell(talk, { type: 'workflow.started', workflowId: w });
    tell(talk, { type: 'message.completed', workflowId: w, message: { type: 'userMessage', id: `u${i}`, text: `${i + 1}번째 질문입니다`, at: now } });
    tell(talk, { type: 'message.completed', workflowId: w, message: { type: 'agentMessage', id: `a${i}`, phase: 'final', text: ANSWER.slice(0, 160), at: now } });
    if (i === 11 && id.startsWith('chips')) {
      tell(talk, { type: 'node.completed', workflowId: w, node: { type: 'followUps', id: 'fu', questions: ['다 지점은 왜 줄었어?', '지난해와 비교해 줘', '표로 보여 줘'] } });
    }
    tell(talk, { type: 'workflow.completed', workflowId: w, status: 'completed' });
  }
  if (talk.busy) {
    tell(talk, { type: 'workflow.started', workflowId: 'running' });
    tell(talk, { type: 'message.completed', workflowId: 'running', message: { type: 'userMessage', id: 'ur', text: '오래 걸리는 질문', at: now } });
  }
  tell(talk, { type: 'session.updated', state: talk.busy ? 'running' : 'idle' });
  return talk;
}
function tell(talk, event) {
  const e = { seq: talk.events.length + 1, ...event };
  talk.events.push(e);
  talk.open.forEach((res) => res.write(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
}
function said(talk, text) {
  if (talk.busy) return { mode: 'joined', workflowId: 'running' };
  const workflowId = `s${++talk.turns}`;
  setTimeout(() => {
    tell(talk, { type: 'workflow.started', workflowId });
    tell(talk, { type: 'message.completed', workflowId, message: { type: 'userMessage', id: `u-${workflowId}`, text, at: Date.now() } });
  }, 40);
  if (talk.answerAfter !== null) {
    for (let i = 0; i < 12; i++) {
      setTimeout(() => tell(talk, { type: 'message.completed', workflowId,
        message: { type: 'agentMessage', id: `p-${workflowId}-${i}`, phase: 'commentary', text: `${i + 1}번째로 확인한 내용입니다.`, at: Date.now() } }), talk.answerAfter + i * 50);
    }
  }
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
  '/api/settings': { settings: {}, applied: { language: 'ko', theme: 'light', timeDisplay: 'absolute', clock: '24h', defaultChat: 'off' } },
  '/api/auth/account': { loginId: 'user1', name: person.name, adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/app-stars': {},
  '/api/sessions': { items: [] },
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
  if (one && !one[2]) return json({ id: one[1], title: '지점별 매출', state: 'idle', createdAt: now, updatedAt: now, members: [] });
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

/**
 * In the page: each frame is told that no more than a 60th of a second went by since the one before, so the list goes down as it does on a
 * machine that draws every frame, and its way is counted in frames. On a machine whose processors others are using frames come 100 to
 * 400 ms apart though the page works for a tenth of that; a glide counted by the clock on the wall is then late or cut short whatever the
 * page does. What a late frame does to the glide is glide.test.ts's; a frame that the page itself holds up is `STALL_MS`'s.
 */
const paced = () => {
  const real = window.requestAnimationFrame.bind(window);
  let last = null;
  let told = 0;
  window.requestAnimationFrame = (then) => real((now) => {
    if (now !== last) told = last === null ? now : told + Math.min(now - last, 1000 / 60);
    last = now;
    then(told);
  });
};
// The stand-in agent has said all it says after a send.
const SAID_MS = 1300;
// More than a glide waits for the message to be drawn (glide.ts WAIT_MS), in frames.
const REST_FRAMES = 15;
// Six frames. While the list goes down the page's tasks take 5 to 30 ms of the processor each,
const STALL_MS = 100;
// and together a tenth to a half of the time it goes down. A page that needs twice that time draws every third frame at best.
const BUSY = 2;

/**
 * What the page's main thread does from now until `read()` while the list is seen moving, by the time its tasks had the processor
 * (`tdur`), which waiting for a processor that others are using is no part of: the longest task (`stall`) and all of them (`busy`), in
 * ms. `waited` is what the clock on the wall adds to the longest.
 */
async function work() {
  const cdp = await browser.newBrowserCDPSession();
  const events = [];
  cdp.on('Tracing.dataCollected', (e) => events.push(...e.value));
  await cdp.send('Tracing.start', { transferMode: 'ReportEvents', traceConfig: { includedCategories: ['toplevel', 'blink.user_timing'] } });
  return async () => {
    const ended = new Promise((done) => cdp.once('Tracing.tracingComplete', done));
    await cdp.send('Tracing.end');
    await ended;
    await cdp.detach();
    const moved = events.filter((e) => e.name === 'moved');
    const tasks = moved.length === 0 ? [] : events.filter((e) => e.ph === 'X' && e.pid === moved[0].pid && e.tid === moved[0].tid
      && e.name.endsWith('RunTask') && e.ts + e.dur > moved[0].ts && e.ts < moved.at(-1).ts);
    const longest = tasks.reduce((most, task) => ((task.tdur ?? 0) > (most?.tdur ?? -1) ? task : most), null);
    const ms = (us) => Math.round(us / 1000);
    return { stall: ms(longest?.tdur ?? 0), busy: ms(tasks.reduce((sum, task) => sum + (task.tdur ?? 0), 0)),
      waited: ms((longest?.dur ?? 0) - (longest?.tdur ?? 0)) };
  };
}

/** Where the list stands at each frame, from now until `watched()`. */
const reads = new WeakMap();
const watch = async (page) => {
  reads.set(page, await work());
  await page.evaluate(() => {
    const el = document.querySelector('.chat-message-area');
    window.stood = [];
    const look = (t) => {
      if (window.stood.length > 0 && el.scrollTop !== window.stood.at(-1)[1]) performance.mark('moved');
      window.stood.push([t, el.scrollTop, el.scrollHeight - el.clientHeight]);
      window.looking = requestAnimationFrame(look);
    };
    // The first look is before what the check does next.
    return new Promise((ready) => { window.looking = requestAnimationFrame((t) => { look(t); ready(); }); });
  });
};
/** Once the list has come to rest, however long the frames take. A list that never rests is told by the checks. */
const watched = async (page) => {
  await page.waitForTimeout(SAID_MS);
  await page.waitForFunction((rest) => {
    const { stood } = window;
    return stood.length > rest && stood.slice(-rest).every(([, y, b]) => y === stood.at(-1)[1] && b === stood.at(-1)[2]);
  }, REST_FRAMES).catch(() => {});
  const stood = await page.evaluate(() => { cancelAnimationFrame(window.looking); return window.stood; });
  return Object.assign(stood, { work: await reads.get(page)() });
};
function told(name, stood) {
  const steps = stood.slice(1).map(([, y], i) => Math.round((y - stood[i][1]) * 10) / 10);
  const moving = steps.map((s, i) => (s === 0 ? -1 : i)).filter((i) => i >= 0);
  const first = moving[0] ?? 0;
  const last = moving.at(-1) ?? 0;
  const sum = {
    distance: Math.round(stood.at(-1)[1] - stood[0][1]), frames: moving.length, most: Math.max(0, ...steps), back: Math.min(0, ...steps),
    ms: moving.length ? Math.round(stood[last + 1][0] - stood[first][0]) : 0, left: Math.round(stood.at(-1)[2] - stood.at(-1)[1]),
    steps: moving.length ? steps.slice(first, last + 1) : [], ...stood.work,
  };
  report[name] = sum;
  console.log(`${name}: ${JSON.stringify({ ...sum, steps: undefined })}\n    ${sum.steps.join(' ')}`);
  return sum;
}

async function scene(name, path, run, { less = false, phone = false } = {}) {
  const context = await browser.newContext({ viewport: phone ? { width: 390, height: 844 } : { width: 1280, height: 800 },
    isMobile: phone, hasTouch: phone, reducedMotion: less ? 'reduce' : 'no-preference' });
  context.setDefaultTimeout(15000);
  const page = await context.newPage();
  await page.addInitScript(paced);
  try {
    await page.goto(base + path);
    await page.locator('.message-list').getByText(/번째/).last().waitFor();
    await page.waitForTimeout(500);
    await run(page, name);
  } catch (e) {
    failures.push(name);
    console.log(`FAIL  ${name}  ${e}`);
  } finally {
    await context.close();
  }
}
async function send(page, text, during = async () => {}) {
  await page.locator('#questionInput').fill(text);
  await page.waitForTimeout(300);
  await watch(page);
  await page.locator('#questionInput').press('Enter');
  await during();
  return watched(page);
}
const smooth = (name, s, share = 4) => {
  check(`${name}: goes down in many frames`, s.frames >= 8, s);
  check(`${name}: no frame takes a leap`, s.most <= Math.max(60, s.distance / share), s);
  check(`${name}: never goes back`, s.back >= -1, s);
  check(`${name}: ends at the bottom`, s.left <= 1, s);
  check(`${name}: the page holds no frame up`, s.stall <= STALL_MS && s.busy <= BUSY * s.ms, s);
};

// One at a time: pages drawn side by side take each other's frames.
for (const next of [
  () => scene('long', '/session/long', async (page, name) => {
    const s = told(name, await send(page, LONG));
    smooth(name, s);
    check(`${name}: within 0.6 s`, s.ms <= 600, s);
    await page.screenshot({ path: `${out}/long.png` });
  }),
  () => scene('short', '/session/short', async (page, name) => {
    const s = told(name, await send(page, SHORT));
    check(`${name}: ends at the bottom, not back`, s.left <= 1 && s.back >= -1, s);
  }),
  () => scene('from far above', '/session/far', async (page, name) => {
    await page.locator('.chat-message-area').hover();
    await page.mouse.wheel(0, -1500);
    await page.waitForTimeout(500);
    smooth(name, told(name, await send(page, LONG)));
  }),
  () => scene('answer on the way', '/session/early', async (page, name) => {
    smooth(name, told(name, await send(page, LONG)));
  }),
  () => scene('wheel up on the way', '/session/early-wheel', async (page, name) => {
    await page.locator('.chat-message-area').hover();
    const stood = await send(page, LONG, async () => {
      await page.waitForFunction(() => window.stood.length > 4 && window.stood.at(-1)[1] - window.stood[0][1] > 60);
      await page.mouse.wheel(0, -200);
    });
    const s = told(name, stood);
    const top = Math.max(...stood.map(([, y]) => y));
    check(`${name}: stays where the person went`, s.left > 100 && stood.at(-1)[1] < top, s);
    const after = stood.slice(stood.findIndex(([, y]) => y === top));
    check(`${name}: is not pulled down`, after.every(([, y], i) => i === 0 || y <= after[i - 1][1] + 1), s);
    check(`${name}: the button back to the bottom shows`, await page.locator('#scrollToBottomBtn.is-shown').count() === 1);
  }),
  () => scene('into a running answer', '/session/busy', async (page, name) => {
    smooth(name, told(name, await send(page, LONG)));
    check(`${name}: stands as waiting`, await page.getByTestId('waiting-message').count() === 1);
  }),
  // The follow-up questions stand in the room the list keeps at its end: the sent message takes their place and their going moves nothing.
  ...[['long', LONG], ['short', SHORT]].map(([kind, text]) => () => scene(`follow-ups leave, ${kind}`, `/session/chips-${kind}`, async (page, name) => {
    const chips = page.getByText('지난해와 비교해 줘');
    check(`${name}: they stand before`, await chips.count() === 1);
    const stood = await send(page, text);
    const s = told(name, stood);
    const bottoms = stood.map(([, , b]) => b);
    console.log(`    bottom: ${bottoms.filter((b, i) => i === 0 || b !== bottoms[i - 1]).join(' ')}`);
    check(`${name}: they are gone`, await chips.count() === 0);
    check(`${name}: never goes back, ends at the bottom`, s.back >= -1 && s.left <= 1, s);
    check(`${name}: no frame takes a leap`, s.most <= Math.max(60, s.distance / 4), s);
  })),
  () => scene('less motion', '/session/less', async (page, name) => {
    const s = told(name, await send(page, LONG));
    check(`${name}: at once`, s.frames <= 3 && s.left <= 1, s);
  }, { less: true }),
  () => scene('room', '/messages/r1', async (page, name) => {
    smooth(name, told(name, await send(page, LONG)));
  }),
  () => scene('phone, keyboard open', '/session/phone', async (page, name) => {
    await page.locator('#questionInput').tap();
    // A keyboard takes its height from the page (interactive-widget=resizes-content), and here it stays open.
    await page.setViewportSize({ width: 390, height: 480 });
    await page.waitForTimeout(300);
    const text = LONG;
    await page.locator('#questionInput').fill(text);
    await page.waitForTimeout(300);
    await watch(page);
    await page.locator('#questionInput').evaluate((el) => el.closest('.chat-input-area')?.querySelector('#questionSubmitBtn')?.click());
    smooth(name, told(name, await watched(page)));
    await page.screenshot({ path: `${out}/phone.png` });
  }, { phone: true }),
  async () => {
    // Where the list stood at every frame since the first message was drawn: it opens at the bottom and stays.
    const context = await browser.newContext({ viewport: { width: 1280, height: 800 } });
    const page = await context.newPage();
    await page.addInitScript(() => {
      window.opened = [];
      const look = () => {
        const el = document.querySelector('.chat-message-area');
        if (el?.querySelector('[data-row]')) window.opened.push(Math.round(el.scrollHeight - el.clientHeight - el.scrollTop));
        requestAnimationFrame(look);
      };
      requestAnimationFrame(look);
    });
    for (const name of ['opening', 'reload']) {
      if (name === 'opening') await page.goto(`${base}/session/open`);
      else await page.reload();
      await page.locator('[data-row]').last().waitFor();
      await page.waitForTimeout(700);
      const left = await page.evaluate(() => window.opened);
      report[name] = { mostLeft: Math.max(...left), framesOff: left.filter((n) => n > 1).length };
      console.log(`${name}: ${JSON.stringify(report[name])}`);
      check(`${name}: stands at the bottom at once`, left.length > 0 && report[name].framesOff <= 1, left);
    }
    await context.close();
  },
]) await next();

writeFileSync(`${out}/distances.json`, JSON.stringify(report, null, 1));
await browser.close();
server.closeAllConnections();
server.close();
if (!lookOnly) console.log(`${passed} passed, ${failures.length} failed`);
process.exitCode = failures.length > 0 ? 1 : 0;
