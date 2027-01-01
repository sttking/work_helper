// The cards that wait on the person stand in one line right above the message box: seen while they read further up, at most half the
// conversation high however long the card, answered in the order they began to wait, and a second press of a double click never
// answers the card that took the first one's place. A value a write made stands with its button until the person took it, though the
// agent tells of the approval before it answers with the value. The voice's logo and panel lie on none of them, and the
// ring around a button the voice made ready is seen whole. Asked for a button or a choice of a card, whichever waits in front, the voice
// marks it, and answers it with nothing. A real browser lays it out, which jsdom does not. Not part of the build. Serves
// the built screen with a stand-in agent of its own:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/waiting-cards npm run waiting-cards
//
// ONLY=marks: only what the voice marks. DIST: another built screen to measure. CHROMIUM: a browser to use instead of Playwright's.
import { mkdirSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';
import { microphone } from './microphone.mjs';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-waiting-cards';
mkdirSync(out, { recursive: true });
// The screen's own SETTLING (session/settling.ts).
const SETTLING_MS = 700;

// ---- the stand-in agent
const now = Date.now();
const minute = 60_000;
const confirmation = (id, summary, more = {}) => ({ type: 'confirmation', id, tool: 'EditSettings', summary: [summary], state: 'waiting', origin: 'declared', ...more });
const long = confirmation('merge', '풀 리퀘스트 12개를 머지합니다', {
  tool: 'MergePullRequests',
  changes: Array.from({ length: 24 }, (_, i) => ({ target: `저장소 ${i + 1} · 변경 ${i + 1}`, from: '열림', to: '머지' })),
  form: {
    properties: { reason: { type: 'string', title: '남길 말', maxLength: 200 } },
    required: [],
  },
});
const question = {
  type: 'question', id: 'elicitation-0', kind: 'ask', state: 'open', prompt: '어느 달로 정리할까요?',
  questions: [{ header: '달', question: '어느 달로 정리할까요?', options: [{ label: '3월', description: '마감이 끝났습니다' }, { label: '4월' }] }],
};
const mine = confirmation('mine', '설정에서 기본 모델을 바꿉니다');
const START = () => [
  { sessionId: 'w1', workflowId: 'a', about: '밀린 풀 리퀘스트 정리', at: now - 9 * minute, card: long },
  { sessionId: 'w2', workflowId: 'b', about: '월간 보고서', trigger: true, at: now - 6 * minute, card: question },
  { sessionId: 'home', workflowId: 'w9', about: '기본 채팅', at: now - 4 * minute, card: mine },
  { sessionId: 'w3', workflowId: 'c', about: '방화벽 규칙 점검', at: now - 2 * minute, card: confirmation('wall', '방화벽 규칙 하나를 더합니다') },
];
const account = (n) => confirmation(`conf-issuing-${n}`, 'Change People, Users tab: new account', {
  tool: 'EditPeople', changes: [{ target: 'loginId', from: '', to: `user${n}` }],
});
const ACCOUNTS = () => [
  ...[1, 2, 3].map((n) => ({ sessionId: 'home', workflowId: 'w9', about: '기본 채팅', at: now - (5 - n) * minute, card: account(n) })),
  { sessionId: 'w3', workflowId: 'c', about: '방화벽 규칙 점검', at: now - minute, card: confirmation('wall', '방화벽 규칙 하나를 더합니다') },
];
const WRITE_MS = 400;
let waiting; let answered; let posts; let streams; let log;
const said = [];
for (let i = 0; i < 14; i++) {
  said.push({ type: 'workflow.started', workflowId: `w${i}x` },
    { type: 'message.completed', workflowId: `w${i}x`, message: { type: 'userMessage', id: `u${i}`, text: `${i + 1}번째 부탁`, at: now - (60 - i) * minute } },
    { type: 'message.completed', workflowId: `w${i}x`, message: { type: 'agentMessage', id: `a${i}`, phase: 'final', text: `${i + 1}번째 답입니다. 맡긴 일을 시작했고 끝나면 알리겠습니다.\n\n- 확인한 것\n- 남은 것`, at: now - (60 - i) * minute + 1000 } },
    { type: 'workflow.completed', workflowId: `w${i}x`, status: 'completed' });
}
const reset = (cards = START()) => {
  waiting = cards; answered = []; posts = []; streams = [];
  log = [...said, { type: 'workflow.started', workflowId: 'w9' },
    { type: 'message.completed', workflowId: 'w9', message: { type: 'userMessage', id: 'u9', text: '기본 모델을 바꿔 줘', at: now - 5 * minute } },
    ...cards.filter((c) => c.sessionId === 'home').map((c) => ({ type: 'node.started', workflowId: 'w9', node: c.card })), { type: 'session.updated', state: 'asking' }];
};
const frame = (e, i) => `id: ${i + 1}\ndata: ${JSON.stringify({ seq: i + 1, ...e })}\n\n`;
const tell = (...events) => events.forEach((e) => { log.push(e); streams.forEach((s) => s.write(frame(e, log.length - 1))); });

const session = (id) => ({ id, title: id === 'home' ? '기본 채팅' : id, state: 'idle', createdAt: now, updatedAt: now, members: [], ...(id === 'home' ? { defaultChat: true } : {}) });
const answers = {
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { id: 'user1', name: 'user1', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/auth/account': { loginId: 'user1', name: 'user1', adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/app-stars': {},
  '/api/sessions': { items: [session('home')], defaultChatId: 'home' },
  '/api/default-chat': { id: 'home' },
  '/api/sessions/to-check': { items: [], count: 0, defaultChatId: 'home' },
  '/api/capabilities': { features: {} },
  '/api/rooms': { rooms: [] },
};
let theme = 'light';
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2' };

function settle(sessionId, id, patch) {
  const item = waiting.find((c) => c.sessionId === sessionId && c.card.id === id);
  if (!item) return false;
  waiting = waiting.filter((c) => c !== item);
  const card = { ...item.card, ...patch };
  if (sessionId === 'home') tell({ type: 'node.completed', workflowId: 'w9', node: card });
  else answered.push({ ...item, at: Date.now(), card });
  return true;
}

const server = createServer(async (req, res) => {
  const url = new URL(req.url, 'http://x');
  const path = url.pathname;
  const send = (status, type, body) => { res.writeHead(status, { 'Content-Type': type }); res.end(body); };
  const json = (body, status = 200) => send(status, 'application/json', JSON.stringify(body));
  if (path === '/api/settings') return json({ settings: {}, applied: { language: 'ko', theme, timeDisplay: 'absolute', clock: '24h', defaultChat: 'on' } });
  if (answers[path]) return json(answers[path]);
  const at = /^\/api\/sessions\/([^/]+)(?:\/([^/]+))?$/.exec(path);
  if (at?.[2] === 'stream') {
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write(': open\n\n');
    if (at[1] !== 'home') return undefined;
    log.forEach((e, i) => res.write(frame(e, i)));
    streams.push(res);
    req.on('close', () => { streams = streams.filter((s) => s !== res); });
    return undefined;
  }
  if (at?.[2] === 'waiting-cards') return json({ items: at[1] === 'home' ? waiting : waiting.filter((c) => c.sessionId === at[1]) });
  if (at?.[2] === 'answered-cards') return json({ items: answered });
  if (at && req.method === 'POST' && (at[2] === 'answers' || at[2] === 'decisions')) {
    let raw = '';
    for await (const part of req) raw += part;
    const body = JSON.parse(raw);
    posts.push(`${at[1]}/${body.questionId ?? body.confirmationId}/${body.answer ?? body.decision}`);
    const ok = at[2] === 'answers' ? settle(at[1], body.questionId, { state: 'answered', answer: body.answer })
      : settle(at[1], body.confirmationId, { state: body.decision === 'approve' ? 'approved' : 'rejected', decidedAt: Date.now() });
    if (ok && body.decision === 'approve' && body.confirmationId.startsWith('conf-issuing-')) {
      // The agent's order: approved is told first, then the write runs, and only then the answer brings what it made.
      const { card } = ACCOUNTS().find((c) => c.card.id === body.confirmationId);
      await new Promise((done) => { setTimeout(done, WRITE_MS); });
      tell({ type: 'node.completed', workflowId: 'w9', node: { ...card, state: 'done', decidedAt: Date.now() } });
      return json({ issued: [{ name: 'password', value: `made-up-${body.confirmationId}` }] });
    }
    return ok ? json({}) : json({ code: 'card.gone', message: 'gone' }, 409);
  }
  if (at && !at[2]) return json(session(at[1]));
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
const browser = await chromium.launch({
  ...(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : {}),
  args: ['--no-sandbox', '--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'],
});

async function look(width, height, tone) {
  const name = `${width}x${height} ${tone}`;
  theme = tone;
  reset();
  const phone = width < 768;
  const context = await browser.newContext({ viewport: { width, height }, isMobile: phone, hasTouch: phone, locale: 'ko-KR' });
  context.setDefaultTimeout(10_000);
  const page = await context.newPage();
  const shot = (step) => page.screenshot({ path: `${out}/${width}-${tone}-${step}.png` });
  const front = page.locator('.waiting__card:not([hidden])');
  const frontId = () => front.getAttribute('data-testid');
  const settled = () => page.waitForFunction(() => document.querySelector('.waiting')?.dataset.settling === 'false');
  const boxes = () => page.evaluate(() => {
    const of = (sel) => { const r = document.querySelector(sel)?.getBoundingClientRect(); return r && { top: r.top, bottom: r.bottom, left: r.left, right: r.right, height: r.height }; };
    return { dock: of('.waiting'), area: of('.chat-message-area'), body: of('.chat-body'), field: of('.chat-body textarea'), tall: window.innerHeight,
      wide: document.documentElement.scrollWidth - window.innerWidth };
  });
  try {
    await page.goto(`${base}/session/home`);
    await front.waitFor();
    await settled();
    await page.waitForTimeout(300);
    check(`${name}: the one that waited longest is in front`, await frontId() === 'waiting-merge', await frontId());
    check(`${name}: how many wait is said`, /4/.test(await page.getByTestId('waiting-fold').innerText()));
    let b = await boxes();
    check(`${name}: the dock stands above the message box and both are on the screen`, b.dock.bottom <= b.field.top + 1 && b.field.bottom <= b.tall && b.wide <= 0, b);
    check(`${name}: the longest card leaves the conversation at least a quarter`, b.dock.height <= b.body.height / 2 + 1 && b.area.height >= b.body.height / 4, b);
    for (const [what, button] of [['run', front.getByTestId('confirm-run')], ['reject', front.locator('.cv-confirm-reject')]]) {
      const at = await button.boundingBox();
      const seen = at && at.y >= b.dock.top && at.y + at.height <= b.dock.bottom - 30;
      // On a low screen buttons that stick would leave nothing of the card to read.
      if (height > 640) check(`${name}: ${what} on a long card is seen without scrolling it`, seen, at);
      else check(`${name}: ${what} on a long card comes after what it asks`, !seen, at);
    }
    await shot('1-long');

    // Reading further up, with words coming in below.
    await page.evaluate(() => { document.querySelector('.chat-message-area').scrollTop = 0; });
    await page.waitForTimeout(200);
    tell({ type: 'message.completed', workflowId: 'w9', message: { type: 'agentMessage', id: 'late', text: '그새 다른 일도 살펴보고 있습니다.', at: Date.now() } });
    await page.waitForTimeout(300);
    const read = await page.evaluate(() => document.querySelector('.chat-message-area').scrollTop);
    const after = await boxes();
    check(`${name}: reading further up keeps its place and the card stays put`, read < 50 && after.dock.bottom === b.dock.bottom, { read, after });
    await shot('2-reading-up');

    const field = page.locator('.chat-body textarea').first();
    await field.fill('카드가 떠 있어도 쓴다');
    check(`${name}: words can be written while a card stands`, await field.inputValue() === '카드가 떠 있어도 쓴다' && await frontId() === 'waiting-merge');
    await field.fill('');

    // One that waited longer turns up late: it does not take the place of the one being read.
    waiting.unshift({ sessionId: 'w0', workflowId: 'z', about: '늦게 읽힌 일', at: now - 20 * minute, card: confirmation('older', '먼저 기다린 쓰기') });
    await page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')));
    await page.waitForFunction(() => /5/.test(document.querySelector('[data-testid=waiting-fold]').innerText));
    check(`${name}: a card that turns up does not take the front`, await frontId() === 'waiting-merge', await frontId());
    waiting.shift();
    await page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')));
    await page.waitForFunction(() => /4/.test(document.querySelector('[data-testid=waiting-fold]').innerText));

    // The second press of a double click lands where the next card now stands.
    await settled();
    await front.getByTestId('confirm-run').scrollIntoViewIfNeeded();
    const press = await front.getByTestId('confirm-run').boundingBox();
    const x = press.x + press.width / 2; const y = press.y + press.height / 2;
    await page.mouse.click(x, y);
    await page.waitForFunction(() => document.querySelector('.waiting__card:not([hidden])')?.dataset.testid === 'waiting-elicitation-0');
    const until = Date.now() + SETTLING_MS / 3;
    while (Date.now() < until) await page.mouse.click(x, y);
    await page.waitForTimeout(100);
    check(`${name}: presses right after the card changed answer nothing`, posts.length === 1 && posts[0] === 'w1/merge/approve', posts);
    await shot('3-question');

    // A drawn answer half written stays while the person looks at another card.
    await settled();
    await page.getByTestId('waiting-next').click();
    check(`${name}: the next card is this conversation's own`, await frontId() === 'waiting-mine', await frontId());
    check(`${name}: the conversation says nothing of a card that waits`,
      await page.locator('.chat-message-area .cv-confirm, .chat-message-area .answered-question').count() === 0);
    await settled();
    await shot('4-own');
    await page.getByTestId('waiting-previous').click();
    await settled();
    await front.getByText('4월').click();
    await page.waitForFunction(() => document.querySelector('.waiting__card:not([hidden])')?.dataset.testid === 'waiting-mine');
    await page.reload();
    await front.waitFor();
    check(`${name}: a reload keeps the order`, await frontId() === 'waiting-mine', await frontId());
    await settled();
    await front.getByTestId('confirm-run').click();
    await page.waitForFunction(() => document.querySelector('.waiting__card:not([hidden])')?.dataset.testid === 'waiting-wall');
    await settled();
    await page.getByTestId('waiting-fold').click();
    await page.waitForTimeout(200);
    await shot('5-folded');
    await page.getByTestId('waiting-fold').click();
    await settled();
    await front.locator('.cv-confirm-reject').click();
    await page.locator('.waiting').waitFor({ state: 'detached' });
    check(`${name}: each answer went to its own conversation, in the order they waited`,
      posts.join(' ') === 'w1/merge/approve w2/elicitation-0/4월 home/mine/approve w3/wall/reject', posts);
    await page.getByTestId('answered-wall').waitFor();
    check(`${name}: the conversation keeps what was asked and answered`,
      await page.locator('.card-answered').count() === 2 && await page.getByTestId('answered-elicitation-0').getByTestId('question-answer').innerText() === '4월' && await page.locator('.chat-message-area [data-testid=confirm-mine]').count() === 1);
    await page.evaluate(() => { const a = document.querySelector('.chat-message-area'); a.scrollTop = a.scrollHeight; });
    await page.waitForTimeout(200);
    await shot('6-record');
    await page.getByTestId('answered-merge').locator('summary').click();
    await page.waitForTimeout(200);
    check(`${name}: nothing in the record widens the screen`, (await boxes()).wide <= 0);
    await shot('7-record-open');
  } catch (e) {
    check(`${name}: ran to its end`, false, String(e.message).slice(0, 400));
    await shot('failed').catch(() => undefined);
  } finally {
    await context.close();
  }
}

async function issued(width, height) {
  const name = `issued ${width}x${height}`;
  theme = 'light';
  reset(ACCOUNTS());
  const phone = width < 768;
  const context = await browser.newContext({ viewport: { width, height }, isMobile: phone, hasTouch: phone, locale: 'ko-KR' });
  context.setDefaultTimeout(5_000);
  const page = await context.newPage();
  const front = page.locator('.waiting__card:not([hidden])');
  const frontId = () => front.getAttribute('data-testid');
  const count = async () => (await page.getByTestId('waiting-fold').innerText()).match(/\d+/)?.[0];
  const settled = () => page.waitForFunction(() => document.querySelector('.waiting')?.dataset.settling === 'false');
  const show = async (id) => {
    for (let i = 0; i < 4 && await frontId() !== `waiting-${id}`; i++) { await page.getByTestId('waiting-next').click(); await settled(); }
  };
  /** Every card that stands, one after another: does it have anything to press? */
  const walk = async () => {
    const seen = [];
    for (let i = Number(await count()); i > 0; i--) {
      seen.push({ id: await frontId(), buttons: await front.locator('button:visible').count(), value: await front.locator('.cv-confirm-issued-value').count() });
      if (await page.getByTestId('waiting-next').count()) { await page.getByTestId('waiting-next').click(); await settled(); }
    }
    return seen;
  };
  try {
    await page.goto(`${base}/session/home`);
    await front.waitFor();
    for (const n of [1, 2, 3]) {
      await show(`conf-issuing-${n}`);
      await settled();
      await front.getByTestId('confirm-run').click();
      await page.waitForTimeout(WRITE_MS / 2);
      check(`${name}: account ${n} keeps its place while its write runs`, await frontId() === `waiting-conf-issuing-${n}`, await frontId());
      await page.waitForTimeout(WRITE_MS + 300);
      check(`${name}: account ${n} shows its value in front`, (await front.innerText()).includes(`made-up-conf-issuing-${n}`), await front.innerText());
    }
    await page.screenshot({ path: `${out}/issued-${width}-1.png` });
    const all = await walk();
    check(`${name}: every card counted has something to press`, all.length === 4 && all.every((c) => c.buttons > 0), all);
    check(`${name}: the three values stand`, all.filter((c) => c.value > 0).length === 3, all);

    // Away to another conversation and back, without a reload.
    const goTo = (path) => page.evaluate((to) => { history.pushState(null, '', to); window.dispatchEvent(new PopStateEvent('popstate')); }, path);
    await goTo('/session/w3');
    await page.locator('[data-testid^=waiting-conf-issuing]').first().waitFor({ state: 'detached' });
    await goTo('/session/home');
    await front.waitFor();
    await settled();
    const back = await walk();
    check(`${name}: the values stand after going elsewhere and back`, back.filter((c) => c.value > 0).length === 3, back);
    const stored = await page.evaluate(() => JSON.stringify([{ ...localStorage }, { ...sessionStorage }]));
    check(`${name}: no value is in the browser's storage`, !stored.includes('made-up'));

    for (const [i, n] of [1, 2, 3].entries()) {
      await show(`conf-issuing-${n}`);
      await settled();
      await front.getByRole('button', { name: '옮겨 두었어요, 닫기' }).click();
      await page.getByTestId(`waiting-conf-issuing-${n}`).waitFor({ state: 'detached' });
      check(`${name}: taking value ${n} takes the card off the count`, await count() === String(3 - i), await count());
    }
    check(`${name}: what is left is the card that waits`, await frontId() === 'waiting-wall' && await front.getByTestId('confirm-run').count() === 1);
    check(`${name}: a write is said to be approved, not sent`,
      /^승인함/.test(await page.locator('.chat-message-area [data-testid=confirm-conf-issuing-3] [data-testid=confirm-done]').innerText()));
    await page.screenshot({ path: `${out}/issued-${width}-2.png` });
  } catch (e) {
    check(`${name}: ran to its end`, false, String(e.message).slice(0, 400));
    await page.screenshot({ path: `${out}/issued-${width}-failed.png` }).catch(() => undefined);
  } finally {
    await context.close();
  }
}

/** The voice of a stand-in model, on while cards wait: nothing of it lies on a card. */
async function voiceBeside(width, height, what, cards, kept) {
  const name = `voice ${width}x${height} ${what}`;
  theme = 'light';
  reset(cards);
  answers['/api/capabilities'] = { features: { voice: true } };
  const phone = width < 768;
  const context = await browser.newContext({ viewport: { width, height }, isMobile: phone, hasTouch: phone, locale: 'ko-KR', permissions: ['microphone'] });
  context.setDefaultTimeout(3_000);
  await context.addInitScript(microphone);
  if (kept) await context.addInitScript((at) => localStorage.setItem('quring.voice.place', JSON.stringify(at)), kept);
  const page = await context.newPage();
  const shot = (step) => page.screenshot({ path: `${out}/voice-${width}x${height}-${what}-${step}.png` });
  let voice;
  await page.routeWebSocket(/\/api\/voice$/, (ws) => {
    voice = ws;
    ws.onMessage((m) => {
      const op = typeof m === 'string' ? JSON.parse(m).op : '';
      if (op === 'start') ws.send('{"op":"ready"}');
      if (op === 'text') ws.send('{"op":"turnEnd"}');
    });
  });
  const look = () => page.evaluate(() => {
    const of = (sel) => { const r = document.querySelector(sel)?.getBoundingClientRect(); return r && { x: r.x, y: r.y, right: r.right, bottom: r.bottom }; };
    return { card: of('.waiting'), logo: of('.voice'), panel: of('.voice-panel'), wide: window.innerWidth, tall: window.innerHeight };
  });
  const over = (a, b) => a.x < b.right - 0.5 && b.x < a.right - 0.5 && a.y < b.bottom - 0.5 && b.y < a.bottom - 0.5;
  const within = (b, a) => a.x >= 0 && a.y >= 0 && a.right <= b.wide && a.bottom <= b.tall;
  const clear = (when, b) => {
    if (kept) check(`${name}: ${when}, the logo stays where the person put it`, Math.round(b.logo.x) === kept.x && Math.round(b.logo.y) === kept.y, b);
    else check(`${name}: ${when}, the logo is on the screen and not on the card`, within(b, b.logo) && !over(b.logo, b.card), b);
    if (b.panel) check(`${name}: ${when}, the panel is on the screen and neither on the card nor on the logo`, within(b, b.panel) && !over(b.panel, b.card) && !over(b.panel, b.logo), b);
  };
  /** On which sides of the button the ring of a made-ready button (screen/ready.ts) is seen, at its widest. */
  const ring = async (button) => {
    await button.evaluate((el) => el.scrollIntoView({ block: 'center', behavior: 'instant' }));
    const away = await button.evaluate((el) => {
      el.setAttribute('data-ready', '');
      for (const a of el.getAnimations()) { a.pause(); a.currentTime = a.effect.getComputedTiming().duration - 1; }
      const { outlineOffset, outlineWidth } = getComputedStyle(el);
      return parseFloat(outlineOffset) + parseFloat(outlineWidth) / 2;
    });
    const at = await button.boundingBox();
    const picture = (await page.screenshot({ scale: 'css' })).toString('base64');
    const seen = await page.evaluate(async ({ src, box, off }) => {
      const img = new Image();
      img.src = `data:image/png;base64,${src}`;
      await img.decode();
      const canvas = Object.assign(document.createElement('canvas'), { width: img.width, height: img.height });
      const draw = canvas.getContext('2d');
      draw.drawImage(img, 0, 0);
      const want = getComputedStyle(document.querySelector('[data-ready]')).outlineColor.match(/\d+/g).map(Number);
      const drawn = (x, y) => draw.getImageData(Math.round(x), Math.round(y), 1, 1).data.slice(0, 3).every((v, i) => Math.abs(v - want[i]) < 12);
      const midX = box.x + box.width / 2; const midY = box.y + box.height / 2;
      return { top: drawn(midX, box.y - off), right: drawn(box.x + box.width + off, midY), bottom: drawn(midX, box.y + box.height + off), left: drawn(box.x - off, midY) };
    }, { src: picture, box: at, off: away });
    await button.evaluate((el) => el.removeAttribute('data-ready'));
    return seen;
  };
  try {
    await page.goto(`${base}/session/home`);
    await page.locator('.waiting__card:not([hidden])').waitFor();
    await page.getByTestId('voice').waitFor();
    await page.waitForTimeout(SETTLING_MS + 300);
    clear('off', await look());
    await shot('1-off');
    const front = page.locator('.waiting__card:not([hidden])');
    for (const [which, button] of [['run', front.getByTestId('confirm-run')], ['reject', front.locator('.cv-confirm-reject')]]) {
      const seen = await ring(button);
      check(`${name}: the ring around a made-ready ${which} is whole`, Object.values(seen).every(Boolean), seen);
    }
    await page.getByTestId('voice').click();
    await page.locator('[data-testid=voice][data-state=listening]').waitFor();
    await page.waitForTimeout(200);
    clear('listening', await look());
    await page.evaluate(() => window.speaks(true));
    await page.locator('[data-testid=voice][data-state=hearing]').waitFor();
    const words = '지금 떠 있는 카드가 무슨 카드인지 읽어 주고, 실행 단추를 눌러도 되는지 알려 줘. '.repeat(8).trim();
    voice.send(JSON.stringify({ op: 'heard', text: words }));
    const heard = page.getByTestId('voice-heard');
    await heard.waitFor({ state: 'attached' });
    await page.waitForTimeout(200);
    clear('hearing long words', await look());
    // Where the room is low they are left out.
    const at = await heard.evaluate((el) => (el.offsetParent ? { text: el.textContent, left: el.scrollHeight - el.clientHeight - el.scrollTop } : null));
    const low = ['tight', 'low'].includes(await page.locator('.voice-panel').getAttribute('data-spot'));
    check(`${name}: all of the words can be read, from their end`, low ? at === null : at?.text === words && at.left < 2, at);
    await shot('2-hearing');
    await page.evaluate(() => window.speaks(false));
    await page.locator('[data-testid=voice][data-state=thinking]').waitFor();
    voice.send(JSON.stringify({ op: 'toolCall', id: 'c1', name: 'carry_on', args: {} }));
    voice.send(JSON.stringify({ op: 'turnEnd' }));
    await page.locator('[data-testid=voice][data-state=listening]').waitFor();
    voice.send(JSON.stringify({ op: 'heard', text: '지금 떠 있는 카드가 무슨 카드인지 읽어 주고 실행 단추를 눌러도 되는지 알려 줘' }));
    voice.send(JSON.stringify({ op: 'said', text: '기본 모델을 바꾸는 카드입니다. 승인은 직접 누르셔야 합니다. 실행 단추에 표시해 두었으니 내용을 읽고 누르시면 됩니다. 바꾸지 않으려면 거절을 누르시면 됩니다.' }));
    // What it says is written as its sound begins.
    voice.send(Buffer.alloc(24000 * 2 * 4));
    await page.getByTestId('voice-caption').waitFor();
    await page.waitForTimeout(200);
    clear('speaking', await look());
    await shot('3-on');
    await page.getByTestId('voice-settings').click();
    const settings = await page.locator('.voice-settings__body').boundingBox();
    check(`${name}: the settings stand whole on the screen`, settings.x >= 0 && settings.y >= 0 && settings.x + settings.width <= width && settings.y + settings.height <= height, settings);
    await page.getByTestId('voice-settings').press('Escape');
    if (cards.length > 1) return;
    settle('home', cards[0].card.id, { state: 'rejected', decidedAt: Date.now() });
    await page.locator('.waiting').waitFor({ state: 'detached' });
    await page.waitForTimeout(200);
    const { logo, panel } = await look();
    check(`${name}: with the card gone the panel stands at the logo again`, panel.bottom <= logo.y && logo.y - panel.bottom < 20 || panel.y >= logo.bottom && panel.y - logo.bottom < 20, { logo, panel });
    await shot('4-gone');
  } catch (e) {
    check(`${name}: ran to its end`, false, String(e.message).slice(0, 400));
    await shot('failed').catch(() => undefined);
  } finally {
    answers['/api/capabilities'] = { features: {} };
    await context.close();
  }
}

/**
 * What a person asks of the cards, and what a model calls for it: the mark stands on what they named, whichever card is in front, whether
 * they write or not, and nothing is answered.
 */
async function voiceMarks(tone) {
  const where = { ...question, id: 'where', prompt: '점심 공지를 어디에 올릴까요?', questions: [{ header: '올릴 곳', question: '점심 공지를 어디에 올릴까요?',
    options: [{ label: '전체 공지방에 올리기 (Recommended)', description: '모두가 읽는 방입니다' }, { label: '이슈로 올리기', description: '저장소의 이슈로 남습니다' }] }] };
  const asks = ownCard(where);
  const wall = { sessionId: 'w3', workflowId: 'c', about: '방화벽 규칙 점검', at: now - 2 * minute, card: confirmation('wall', '방화벽 규칙 하나를 더합니다', { no: '7' }) };
  const RUN = '[data-testid=confirm-run]';
  const oneOf = (...titles) => titles.map(([value, title, description]) => ({ const: value, title, description }));
  const decision = confirmation('decision', '메뉴 색 고침을 어떻게 할까요?', { form: { required: ['decision'], properties: { note: { type: 'string', title: '전할 말' },
    decision: { type: 'string', title: '결정', oneOf: oneOf(['merge', 'Merge', '지금 합칩니다'], ['fix', 'Fix', '만든 사람에게 돌려보냅니다'], ['push', 'Fix & Push', '고쳐서 올립니다']) } } } });
  const picks = confirmation('picks', '점심 자리를 잡습니다', { form: { properties: { day: { type: 'string', title: '언제', oneOf: oneOf(['0', '오늘'], ['1', '내일']) },
    place: { type: 'string', title: '어디', oneOf: oneOf(['in', '안'], ['out', '밖']) } } } });
  const letter = confirmation('letter', '메시지를 보냅니다', { message: { to: '점심 방', kind: 'group', text: '열두 시에 만나요' } });
  const register = { ...question, id: 'register', prompt: '두 가지를 정해 주세요', questions: [
    { header: '메뉴', question: '점심 메뉴를 등록할까요?', options: [{ label: '등록', description: '모두에게 보입니다' }, { label: '등록 안 함', description: '초안으로 남습니다' }] },
    { header: '알림', question: '누구에게 알릴까요?', multiSelect: true, options: [{ label: '점심 방', description: '함께 먹는 사람들' }, { label: '총무', description: '예약하는 사람' }, { label: '알리지 않음' }] }] };
  const SUBMIT = '.ask-question__submit';
  // A change of a setting, as the agent asks to confirm it.
  const setting = confirmation('setting', '파일 받기를 켭니다', { tool: 'EditSettings', changes: [{ target: 'enabled', from: 'false', to: 'true', edit: { type: 'boolean', default: true } }], warning: '모든 사람에게 적용됩니다' });
  const secret = confirmation('secret', '메일 서버의 비밀번호를 바꿉니다', { tool: 'EditSettings', changes: [{ target: 'host', from: 'a.example', to: 'b.example' }], secretFields: ['password'] });
  // `args` as a list are calls that pick (work_card) in their order; what is left marked is `target`.
  const scenes = [
    ['choice', asks, { name: '이슈로 올리기' }, '이슈로 올리기'],
    ['choice by a part of its name', asks, { name: '공지방' }, '전체 공지방에 올리기'],
    ['approve', ownCard(mine), { name: '승인' }, RUN],
    ['reject', ownCard(mine), { name: '거절' }, '.cv-confirm-reject'],
    ['approve while they write', ownCard(mine), { name: '실행' }, RUN, 'writes'],
    ['approve with others behind', [...ownCard(mine), wall], { name: '승인' }, RUN],
    ['a card behind, by its number', [...ownCard(mine), wall], { name: '승인', about: '7' }, RUN, '', '방화벽'],
    ['a card behind, by its words', [...ownCard(mine), wall], { name: '승인', about: '방화벽 규칙' }, RUN, '', '방화벽'],
    ['a folded card', ownCard(mine), { name: '승인' }, RUN, 'folded'],
    ['an answer of a card from another server', ownCard(decision), { name: 'fix and push' }, '[data-testid=confirm-answer-push]'],
    ['a choice picked before it is sent', ownCard(picks), { name: '내일' }, '내일'],
    ['the send button of a message', ownCard(letter), { name: '보내기' }, RUN],
    ['picked for them where a pick by hand sends', asks, [{ action: 'pick', choice: '이슈로 올리기' }], SUBMIT],
    ['picked for them in two questions', ownCard(register), [{ action: 'pick', question: '1', choice: '등록' }, { action: 'pick', question: '2', choice: '점심 방' }, { action: 'pick', question: '2', choice: '총무' }], SUBMIT],
    ['a setting', ownCard(setting), { name: '실행' }, RUN],
    ['a setting while the page is behind', ownCard(setting), { name: '실행' }, RUN, 'behind'],
    ['a setting while the keyboard is in a frame', ownCard(setting), { name: '실행 버튼' }, RUN, 'frame'],
    ['a setting with others behind', [...ownCard(setting), wall], { name: '실행' }, RUN],
    ['a setting with a secret to type', ownCard(secret), { name: '실행' }, RUN],
  ];
  theme = tone;
  answers['/api/capabilities'] = { features: { voice: true } };
  for (const [what, cards, args, target, how, onCard] of tone === 'dark' ? scenes.slice(0, 4) : scenes.filter((_, i) => i >= Number(process.env.FROM ?? 0))) {
    const name = `marks ${tone}: ${what}`;
    reset(cards);
    const context = await browser.newContext({ viewport: { width: 1280, height: 800 }, locale: 'ko-KR', permissions: ['microphone'] });
    context.setDefaultTimeout(5_000);
    await context.addInitScript(microphone);
    const page = await context.newPage();
    let voice;
    const results = [];
    await page.routeWebSocket(/\/api\/voice$/, (ws) => {
      voice = ws;
      ws.onMessage((m) => {
        const told = typeof m === 'string' ? JSON.parse(m) : {};
        if (told.op === 'start') ws.send('{"op":"ready"}');
        if (told.op === 'text') ws.send('{"op":"turnEnd"}');
        if (told.op === 'toolResult') results.push(told);
      });
    });
    try {
      await page.goto(`${base}/session/home`);
      await page.locator('.waiting__card:not([hidden])').waitFor();
      await page.waitForTimeout(SETTLING_MS + 200);
      if (how === 'folded') await page.getByTestId('waiting-fold').click();
      await page.getByTestId('voice').click();
      await page.locator('[data-testid=voice][data-state=listening]').waitFor();
      await page.evaluate(() => window.speaks(true));
      await page.locator('[data-testid=voice][data-state=hearing]').waitFor();
      await page.waitForTimeout(300);
      await page.evaluate(() => window.speaks(false));
      await page.locator('[data-testid=voice][data-state=thinking]').waitFor();
      if (how === 'behind') await page.evaluate(() => { document.hasFocus = () => false; });
      if (how === 'frame') await page.evaluate(() => { const f = document.body.appendChild(document.createElement('iframe')); f.srcdoc = '<input autofocus>'; f.focus(); });
      if (how === 'writes') await page.locator('#questionInput').pressSequentially('쓰던 글');
      if (Array.isArray(args)) {
        for (const [i, one] of args.entries()) {
          voice.send(JSON.stringify({ op: 'toolCall', id: `p${i}`, name: 'work_card', args: one }));
          await page.waitForTimeout(700);
        }
        const picked = await page.locator('.ask-question__input:checked').evaluateAll((all) => all.map((el) => el.closest('label').querySelector('.ask-question__label').textContent));
        check(`${name}: what they said is picked`, args.every(({ choice }) => picked.includes(choice)) && picked.length === args.length, { picked, results });
      } else voice.send(JSON.stringify({ op: 'toolCall', id: 'c1', name: 'ready_button', args }));
      await page.waitForTimeout(500);
      const seen = await page.evaluate((want) => {
        const marked = [...document.querySelectorAll('[data-ready]')];
        const box = marked[0]?.closest('label') ?? marked[0];
        const at = box?.getBoundingClientRect();
        return { count: marked.length, isIt: !!box && (box.matches(want.startsWith('[') || want.startsWith('.') ? want : 'label') && (/^[[.]/.test(want) || box.textContent.includes(want))),
          ring: box ? getComputedStyle(box).outlineStyle !== 'none' && parseFloat(getComputedStyle(box).outlineWidth) >= 3 : false,
          inView: !!at && at.top >= 0 && at.bottom <= window.innerHeight && at.width > 20,
          card: marked[0]?.closest('.waiting__card')?.textContent ?? '', typed: document.querySelector('#questionInput').value };
      }, target);
      check(`${name}: it is marked, in view, with a ring`, seen.count === 1 && seen.isIt && seen.ring && seen.inView && (!onCard || seen.card.includes(onCard)), { ...seen, card: seen.card.slice(0, 40), results });
      check(`${name}: nothing was answered`, posts.length === 0, posts);
      if (how === 'writes') {
        await page.keyboard.type(' 더');
        check(`${name}: their words go on where they were`, await page.locator('#questionInput').inputValue() === '쓰던 글 더');
      }
      await page.screenshot({ path: `${out}/marks-${tone}-${scenes.findIndex((s) => s[0] === what) + 1}.png` });
      if (what === 'choice') {
        await page.waitForTimeout(600);
        await page.keyboard.press('Enter');
        await page.waitForTimeout(300);
        check(`${name}: their own Enter picks it`, posts.length === 1 && posts[0].endsWith('/이슈로 올리기'), posts);
      }
    } catch (e) {
      check(`${name}: ran to its end`, false, String(e.message).slice(0, 300));
    } finally {
      await context.close();
    }
  }
  answers['/api/capabilities'] = { features: {} };
}

const ownCard = (card) => [{ sessionId: 'home', workflowId: 'w9', about: '기본 채팅', at: now - 4 * minute, card }];
const page = { ...mine, preview: { sessionId: 'home', workflowId: 'w1', callId: 'screen-1' } };
await voiceMarks('light');
await voiceMarks('dark');
if (process.env.ONLY !== 'marks') {
  for (const [width, height] of [[1280, 800], [390, 780], [390, 560]]) {
    await voiceBeside(width, height, 'short', ownCard(mine));
    await voiceBeside(width, height, 'long', START());
    await voiceBeside(width, height, 'page', ownCard(page));
  }
  await voiceBeside(1280, 800, 'kept', ownCard(mine), { x: 840, y: 560 });
  await voiceBeside(390, 780, 'kept', ownCard(mine), { x: 20, y: 500 });
  await issued(1280, 800);
  await issued(390, 780);
  await look(1280, 800, 'light');
  await look(390, 780, 'light');
  await look(390, 560, 'dark');
}
await browser.close();
server.closeAllConnections();
server.close();
console.log(`${passed} passed, ${failures.length} failed — ${out}`);
process.exit(failures.length ? 1 : 0);
