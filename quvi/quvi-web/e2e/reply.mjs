// Replying by hand on a phone and with a mouse: a long press opens the menu, a drag to the right answers, a drag down
// scrolls, and what is quoted stands in the box and in the bubble. A real browser measures it, because jsdom has no touch.
// Not part of the build. Serves the built screen with a stand-in agent of its own, so it needs no running server:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/reply npm run reply
//
// DIST: another built screen to look at. LOOK_ONLY=1: pictures only, no checks (a screen from before the replies).
import { mkdirSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-reply';
const lookOnly = process.env.LOOK_ONLY === '1';
mkdirSync(out, { recursive: true });

// ---- the stand-in agent. The people and the words are made up.
const now = Date.now();
const minute = 60_000;
const people = [{ id: 'user1', name: '김하나' }, { id: 'user2', name: '이두리' }, { id: 'user3', name: '박세나' }];
const said = (id, who, text, ago, more = {}) => ({
  id, type: 'message', authorId: people[who].id, authorName: people[who].name, mine: who === 0, text, at: now - ago * minute, ...more,
});
const freshRoom = () => [
  said('m1', 1, '내일 발표 순서를 정해야 해요.\n오전과 오후 가운데 어느 쪽이 좋을까요?', 50),
  said('m2', 2, '저는 오전이 좋아요.', 48),
  said('m3', 0, '회의실은 제가 잡아 둘게요.', 40),
  said('m4', 1, '발표 자료 초안입니다.', 30, { files: [{ id: 'f1', name: '발표-초안.pdf', size: 20480 }] }),
  said('m5', 2, '네, 그걸로 부탁해요.', 20, lookOnly ? {} : { replyTo: { id: 'm3', authorName: '김하나', text: '회의실은 제가 잡아 둘게요.' } }),
  said('m6', 1, '그럼 그건 빼고 갈게요.', 10, lookOnly ? {} : { replyTo: { id: 'm0', gone: true } }),
];
let messages = freshRoom();
const room = {
  id: 'r1', kind: 'group', name: '발표 준비', title: '발표 준비', people, size: 3, canWrite: true, canInvite: true, canLeave: true,
  agentsRead: false, canChangeAgentAccess: true, unread: 0,
};
const answer = '지점별 매출을 비교했습니다. **가 지점**이 가장 높고, 다 지점은 지난달보다 줄었습니다.\n\n'
  + '| 지점 | 매출 |\n|---|---|\n| 가 | 120 |\n| 나 | 95 |\n| 다 | 60 |\n\n다 지점은 평일 매출이 특히 낮았습니다.';
let events = [];
const freshTalk = () => {
  events = [];
  const add = (e) => events.push({ seq: events.length + 1, ...e });
  add({ type: 'workflow.started', workflowId: 'w1' });
  add({ type: 'message.completed', workflowId: 'w1', message: { type: 'userMessage', id: 'u1', text: '지점별 매출을 비교해 줘', at: now - 9 * minute } });
  add({ type: 'message.completed', workflowId: 'w1', message: { type: 'agentMessage', id: 'a1', phase: 'final', text: answer, at: now - 8 * minute } });
  add({ type: 'workflow.completed', workflowId: 'w1', status: 'completed' });
  if (!lookOnly) {
    add({ type: 'workflow.started', workflowId: 'w2' });
    add({ type: 'message.completed', workflowId: 'w2', message: { type: 'userMessage', id: 'u2', text: '> 다 지점은 지난달보다 줄었습니다.\n\n얼마나 줄었어?', at: now - 5 * minute } });
    add({ type: 'message.completed', workflowId: 'w2', message: { type: 'agentMessage', id: 'a2', phase: 'final', text: '지난달보다 12 줄었습니다.', at: now - 4 * minute } });
    add({ type: 'workflow.completed', workflowId: 'w2', status: 'completed' });
  }
  add({ type: 'session.updated', state: 'idle' });
};
const talk = { id: 's1', title: '지점별 매출', state: 'idle', createdAt: now - 9 * minute, updatedAt: now };
const answers = {
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { id: 'user1', name: '김하나', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/settings': { settings: {}, applied: { language: 'ko', theme: 'light', timeDisplay: 'absolute', clock: '24h', defaultChat: 'off' } },
  '/api/auth/account': { loginId: 'user1', name: '김하나', adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/app-stars': {},
  '/api/sessions': { items: [talk] },
  '/api/sessions/to-check': { items: [], count: 0 },
  '/api/capabilities': { features: { attachments: true, imageInput: true } },
  '/api/rooms': { rooms: [{ id: 'r1', kind: 'group', name: '발표 준비', people: 3, updatedAt: now, unread: 0, last: { text: '그럼 그건 빼고 갈게요.', at: now } }] },
  '/api/rooms/r1': room,
};
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2' };
let asked;

const server = createServer((req, res) => {
  const path = new URL(req.url, 'http://x').pathname;
  const json = (body) => { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(body)); };
  if (path === '/api/rooms/r1/messages' && req.method === 'POST') {
    let body = '';
    req.on('data', (d) => { body += d; });
    req.on('end', () => {
      asked = JSON.parse(body);
      const of = messages.find((m) => m.id === asked.replyTo);
      const id = `m${messages.length + 1}`;
      messages.push(said(id, 0, asked.text, 0, of && { replyTo: { id: of.id, authorName: of.authorName, text: of.text.split('\n')[0] } }));
      json({ messageId: id });
    });
    return undefined;
  }
  if (path === '/api/rooms/r1/messages') return json({ messages });
  if (answers[path]) return json(answers[path]);
  if (path.endsWith('/stream')) {
    // Held open: a stream that ends draws the reconnecting line.
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write(': open\n\n');
    if (path === '/api/sessions/s1/stream') events.forEach((e) => res.write(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
    return undefined;
  }
  if (path === '/api/sessions/s1') return json({ ...talk, members: [] });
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
  if (ok) passed++;
  else { failures.push(name); console.log(`FAIL  ${name}  ${JSON.stringify(detail) ?? ''}`); }
};
const browser = await chromium.launch(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : {});

/** A finger, as the browser itself takes it: scrolling and the browser's own long press are in play. */
async function finger(page) {
  const cdp = await page.context().newCDPSession(page);
  const send = (type, x, y) => cdp.send('Input.dispatchTouchEvent', { type, touchPoints: type === 'touchEnd' ? [] : [{ x, y }] });
  const middle = async (target) => {
    await target.scrollIntoViewIfNeeded();
    const b = await target.boundingBox();
    return { x: b.x + Math.min(b.width / 2, 60), y: b.y + b.height / 2 };
  };
  return {
    async press(target, ms) {
      const { x, y } = await middle(target);
      await send('touchStart', x, y);
      await page.waitForTimeout(ms);
      await send('touchEnd');
    },
    /** `held` runs before the finger lets go. */
    async drag(target, dx, dy, held) {
      const { x, y } = await middle(target);
      await send('touchStart', x, y);
      for (let i = 1; i <= 10; i++) {
        await send('touchMove', x + (dx * i) / 10, y + (dy * i) / 10);
        await page.waitForTimeout(16);
      }
      await held?.();
      await send('touchEnd');
    },
  };
}

async function look(name, options, path, ready, steps) {
  messages = freshRoom();
  freshTalk();
  const context = await browser.newContext({ locale: 'ko-KR', ...options });
  context.setDefaultTimeout(10000);
  const page = await context.newPage();
  const shot = (step) => page.screenshot({ path: `${out}/${name}-${step}.png` });
  try {
    await page.goto(`${base}${path}`);
    await page.locator(ready).first().waitFor();
    await page.waitForTimeout(400);
    await shot('open');
    if (!lookOnly) await steps(page, shot);
  } catch (e) {
    check(`${name}: ran to its end`, false, String(e.message).slice(0, 400));
    await shot('failed').catch(() => undefined);
  } finally {
    await context.close();
  }
}

const PHONE = { viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, deviceScaleFactor: 2 };
const NARROW = { ...PHONE, viewport: { width: 360, height: 640 } };
const WIDE = { viewport: { width: 1280, height: 800 } };
const bubbleOf = (page, id) => page.locator(`[data-message-id="${id}"] .bubble-touch`).last();
const shift = (bubble) => bubble.evaluate((el) => new DOMMatrix(getComputedStyle(el).transform).m41);
const noSidewaysScroll = (page) => page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth);

for (const [size, options] of [['phone', PHONE], ['narrow', NARROW]]) {
  await look(`${size}-room`, options, '/messages/r1', '[data-message-id="m6"]', async (page, shot) => {
    const touch = await finger(page);
    const bar = page.locator('[data-testid=reply-bar]');
    await touch.press(bubbleOf(page, 'm2'), 700);
    const item = page.getByRole('menuitem', { name: '답장' }).or(page.locator('.ctx-menu').getByText('답장'));
    await item.first().waitFor();
    await shot('press-menu');
    await item.first().tap();
    check(`${size}: a long press and [답장] answer the message`, (await bar.innerText()).includes('저는 오전이 좋아요.'), await bar.innerText());
    await page.locator('[data-testid=reply-cancel]').tap();
    check(`${size}: ✕ lets the reply go`, await bar.count() === 0);

    let followed = 0;
    await touch.drag(bubbleOf(page, 'm4'), 30, 0);
    check(`${size}: a short drag answers nothing`, await bar.count() === 0);
    await touch.drag(bubbleOf(page, 'm4'), 70, 0, async () => { followed = await shift(bubbleOf(page, 'm4')); await shot('drag'); });
    await bar.waitFor();
    check(`${size}: the bubble follows the finger and goes back`, followed > 50 && await shift(bubbleOf(page, 'm4')) === 0, followed);
    await page.fill('#questionInput', '확인했어요. 두 번째 장만 고치면 되겠어요.');
    await shot('reply-bar');
    const barBox = await bar.boundingBox();
    check(`${size}: the bar is on the screen`, barBox.x >= 0 && barBox.x + barBox.width <= options.viewport.width && barBox.y > 0, barBox);
    await page.locator('#questionSubmitBtn').tap();
    await page.locator('[data-message-id="m7"]').waitFor();
    await page.waitForTimeout(300);
    check(`${size}: the reply goes with its original`, asked.replyTo === 'm4', asked);
    check(`${size}: the quote stands in the bubble`, (await bubbleOf(page, 'm7').innerText()).includes('발표 자료 초안입니다.'));
    check(`${size}: nothing scrolls sideways`, await noSidewaysScroll(page));
    await shot('sent');
    await page.locator('[data-message-id="m7"] [data-testid=reply-quote]').tap();
    await page.locator('[data-message-id="m4"].is-found').waitFor();
    await shot('original');

    const list = page.locator('[data-message-id="m4"]');
    const before = (await list.boundingBox()).y;
    await touch.drag(bubbleOf(page, 'm4'), 0, 60);
    check(`${size}: a drag down answers nothing`, await bar.count() === 0, { before, after: (await list.boundingBox()).y });
  });
  await look(`${size}-agent`, options, '/session/s1', '[data-testid=quoted], .message-agent-content', async (page, shot) => {
    const touch = await finger(page);
    const first = page.locator('.message-agent-content').first();
    await touch.press(first.locator('p').first(), 700);
    const item = page.getByRole('menuitem', { name: /답/ }).or(page.locator('.ctx-menu').getByText('답장'));
    await item.first().waitFor();
    await shot('press-menu');
    await page.keyboard.press('Escape');
    await touch.drag(first.locator('p').first(), 70, 0);
    const quoted = page.locator('[data-testid=composer-quote]');
    await quoted.waitFor();
    await shot('quoted-box');
    const words = await quoted.locator('.question-quote__text').innerText();
    check(`${size}: the answer is quoted as text, 200 characters at most`, words.length > 0 && words.length <= 200, words);
    check(`${size}: the box is left for what the person writes`, await page.inputValue('#questionInput') === '');
    const folded = (await quoted.boundingBox()).height;
    check(`${size}: the quote stands on one line`, folded < 45, folded);
    await quoted.locator('button[aria-expanded]').tap();
    await shot('quoted-open');
    check(`${size}: opened, the quote shows its lines`, (await quoted.boundingBox()).height > folded);
    check(`${size}: nothing scrolls sideways with it open`, await noSidewaysScroll(page));
    await page.fill('#questionInput', '얼마나 줄었어?');
    await shot('quoted-written');
    await page.locator('[data-testid=composer-quote-remove]').tap();
    check(`${size}: taken away, the words stay`, await quoted.count() === 0 && await page.inputValue('#questionInput') === '얼마나 줄었어?');
    check(`${size}: nothing scrolls sideways in the conversation`, await noSidewaysScroll(page));
  });
}
await look('wide-room', WIDE, '/messages/r1', '[data-message-id="m6"]', async (page, shot) => {
  await bubbleOf(page, 'm2').click({ button: 'right' });
  await page.waitForTimeout(200);
  await shot('menu');
  await page.keyboard.press('Escape');
  await page.locator('[data-message-id="m3"]').hover();
  await page.locator('[data-message-id="m3"] [data-testid=reply-message]').click();
  await page.locator('[data-testid=reply-bar]').waitFor();
  await shot('reply-bar');
  check('wide: the box takes the focus', await page.evaluate(() => document.activeElement?.id === 'questionInput'));
});
await look('wide-agent', WIDE, '/session/s1', '.message-agent-content', async (page, shot) => {
  await page.locator('.message-agent-content').first().click({ button: 'right' });
  await page.getByRole('menuitem', { name: '답장' }).click();
  const quoted = page.locator('[data-testid=composer-quote]');
  await quoted.waitFor();
  await shot('quoted-box');
  const [box, row, words] = await Promise.all([page.locator('#questionForm'), quoted, page.locator('#questionInput')].map((l) => l.boundingBox()));
  check('wide: the quote stands inside the box, above the words', row.y >= box.y && row.y + row.height <= words.y + 1, { box, row, words });
});
if (!lookOnly) await look('wide-agent-picked', WIDE, '/session/s1', '.message-agent-content', async (page, shot) => {
  const first = page.locator('.message-agent-content').first();
  const menu = page.locator('.ctx-menu:not([hidden])');
  const quoted = page.locator('[data-testid=composer-quote]');
  const answerWith = async (target) => {
    await target.click({ button: 'right' });
    await menu.getByRole('menuitem', { name: '답장' }).click();
    await quoted.waitFor();
    await page.waitForTimeout(100);
    return quoted.locator('.question-quote__text').textContent();
  };
  await first.locator('p').last().click({ clickCount: 3 });
  await first.locator('p').last().click({ button: 'right' });
  await menu.waitFor();
  await shot('picked-menu');
  const names = (await menu.getByRole('menuitem').allInnerTexts()).map((name) => name.trim());
  check('wide: with words selected the menu copies and answers', names.join() === '복사,답장', names);
  await page.keyboard.press('Escape');
  const paragraph = await answerWith(first.locator('p').last());
  check('wide: a paragraph picked with a triple click is quoted alone', paragraph === '다 지점은 평일 매출이 특히 낮았습니다.', paragraph);
  await shot('picked-quoted');
  const cells = first.locator('td');
  const from = await cells.nth(2).boundingBox();
  const to = await cells.nth(5).boundingBox();
  await page.mouse.move(from.x + 4, from.y + from.height / 2);
  await page.mouse.down();
  await page.mouse.move(to.x + to.width - 4, to.y + to.height / 2, { steps: 5 });
  await page.mouse.up();
  const rows = await answerWith(cells.nth(2));
  check('wide: rows picked in a table are quoted a line each', rows === '나 · 95\n다 · 60', rows);
  await first.locator('p').first().click();
  const whole = await answerWith(first.locator('p').first());
  check('wide: with nothing selected the whole answer is quoted', whole.startsWith('지점별 매출을') && whole.includes('특히 낮았습니다.'), whole);
});

await browser.close();
if (!lookOnly) console.log(`${passed} passed, ${failures.length} failed`);
console.log(`pictures in ${out}`);
process.exit(failures.length > 0 ? 1 : 0);
