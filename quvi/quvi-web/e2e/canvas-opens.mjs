// A file the agent opens while the person is in the conversation opens the Canvas beside it, and a page that asks for the focus does not
// take the caret from what the person is writing; a reload leaves the Canvas closed; the next file stands as a tab behind the one being
// viewed; asked to, the agent closes and opens the Canvas and its tabs, but not a page the person drew on; a phone keeps the
// conversation; a field of the page pressed with a finger keeps the focus. A real browser gives a frame the focus and hears a drawing hand
// in it, which jsdom does neither. Not part of the build.
// Serves the built screen with a stand-in agent of its own:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/canvas-opens npm run canvas-opens
//
// DIST: another built screen to measure. CHROMIUM: a browser to use instead of Playwright's.
import { mkdirSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-canvas-opens';
mkdirSync(out, { recursive: true });

// ---- the stand-in agent
const POLICY = "sandbox allow-scripts; default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:; font-src data:;"
  + " connect-src 'none'; form-action 'none'; base-uri 'none'; frame-ancestors 'self'";
const style = '<style>body{font:16px sans-serif;margin:32px;color:#1f2937;background:#fff}td,th{padding:8px 16px;border-bottom:1px solid #ddd;text-align:right}canvas{border:1px solid #bbb}</style>';
const FILES = {
  'outputs/매출.html': `<!doctype html><html><head><meta charset="utf-8">${style}</head><body><h1>월별 매출</h1><table><tr><th>달</th><th>매출</th></tr>`
    + '<tr><td>1월</td><td>120</td></tr><tr><td>2월</td><td>135</td></tr><tr><td>3월</td><td>150</td></tr></table><input id="q" placeholder="찾기" type="search">'
    + '<script>document.getElementById("q").focus(); setTimeout(function () { window.focus(); document.getElementById("q").focus(); }, 300);</script></body></html>',
  'outputs/그림판.html': `<!doctype html><html><head><meta charset="utf-8">${style}</head><body><h1>그림판</h1><canvas id="c" width="420" height="260"></canvas>`
    + '<script>var c=document.getElementById("c"),x=c.getContext("2d");x.lineWidth=4;c.onpointerdown=function(e){x.beginPath();x.moveTo(e.offsetX,e.offsetY)};'
    + 'c.onpointermove=function(e){if(e.buttons){x.lineTo(e.offsetX,e.offsetY);x.stroke()}};</script></body></html>',
  'outputs/양식.html': `<!doctype html><html><head><meta charset="utf-8">${style}</head><body><h1>양식</h1><input id="q" type="text"></body></html>`,
  'outputs/지역.html': `<!doctype html><html><head><meta charset="utf-8">${style}</head><body><h1>지역별 매출</h1><table><tr><th>지역</th><th>매출</th></tr>`
    + '<tr><td>동부</td><td>210</td></tr><tr><td>서부</td><td>195</td></tr></table></body></html>',
  'outputs/정리.md': '# 정리\n\n- 1분기 매출은 405입니다\n- 3월이 가장 높습니다\n',
};
const now = Date.now();
const session = { id: 's1', title: '매출 정리', state: 'idle', createdAt: now, updatedAt: now, members: [] };
const turn = (n, text, name, answer) => [
  { type: 'workflow.started', workflowId: `w${n}` },
  { type: 'message.completed', workflowId: `w${n}`, message: { type: 'userMessage', id: `u${n}`, text, at: now } },
  { type: 'node.completed', workflowId: `w${n}`, node: { type: 'canvas', id: `cv${n}`, name } },
  { type: 'message.completed', workflowId: `w${n}`, message: { type: 'agentMessage', id: `a${n}`, phase: 'final', text: answer, at: now } },
  { type: 'workflow.completed', workflowId: `w${n}`, status: 'completed' },
];
let log; let streams; let told; const words = [];
const reset = (...events) => { streams = []; told = new Map(); log = [...events, { type: 'session.updated', state: 'idle' }]; };
const frame = (e, i) => `id: ${i + 1}\ndata: ${JSON.stringify({ seq: i + 1, ...e })}\n\n`;
const tell = (events) => events.forEach((e) => { log.push(e); streams.forEach((s) => s.write(frame(e, log.length - 1))); });
const answers = {
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { id: 'user1', name: 'user1', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/settings': { settings: {}, applied: { language: 'ko', theme: process.env.THEME ?? 'light', timeDisplay: 'absolute', clock: '24h', defaultChat: 'off' } },
  '/api/auth/account': { loginId: 'user1', name: 'user1', adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/app-stars': {},
  '/api/sessions': { items: [session] },
  '/api/sessions/to-check': { items: [], count: 0 },
  '/api/capabilities': { features: { attachments: true } },
  '/api/rooms': { rooms: [] },
};
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2' };
let page0 = '';
const server = createServer(async (req, res) => {
  const url = new URL(req.url, 'http://x');
  const path = url.pathname;
  const send = (type, body, more = {}) => { res.writeHead(200, { 'Content-Type': type, ...more }); res.end(body); };
  const json = (body) => send('application/json', JSON.stringify(body));
  if (answers[path]) return json(answers[path]);
  if (path === '/api/sessions/s1') return json(session);
  if (path === '/api/sessions/s1/stream') {
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    log.forEach((e, i) => res.write(frame(e, i)));
    streams.push(res);
    return undefined;
  }
  if (path === '/api/sessions/s1/answers') {
    let raw = '';
    for await (const part of req) raw += part;
    const { questionId, answer } = JSON.parse(raw);
    told.set(questionId, JSON.parse(answer));
    return json({});
  }
  if (path === '/api/sessions/s1/messages') {
    let raw = '';
    for await (const part of req) raw += part;
    words.push(JSON.parse(raw));
    return json({ workflowId: 'w9', mode: 'started' });
  }
  if (path === '/api/sessions/s1/canvas') return send('text/html; charset=utf-8', FILES[url.searchParams.get('name')]);
  if (path === '/api/sessions/s1/files/content') return send('application/octet-stream', FILES[url.searchParams.get('name')]);
  if (path === '/api/sessions/s1/canvas-frames') {
    page0 = '';
    for await (const part of req) page0 += part;
    return json({ path: '/api/canvas-frames/made-up' });
  }
  if (path === '/api/canvas-frames/made-up') return send('text/html; charset=utf-8', page0, { 'Content-Security-Policy': POLICY });
  if (path.startsWith('/api/')) return json({ items: [] });
  const asset = join(dist, normalize(path));
  if (extname(path) && asset.startsWith(dist) && statSync(asset, { throwIfNoEntry: false })?.isFile()) return send(TYPES[extname(path)] ?? 'application/octet-stream', readFileSync(asset));
  return send('text/html; charset=utf-8', readFileSync(join(dist, 'index.html')));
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
const browser = await chromium.launch(process.env.CHROMIUM
  ? { executablePath: process.env.CHROMIUM, args: ['--no-sandbox', '--headless=shell', '--disable-gpu', '--disable-dev-shm-usage'] } : {});
const FIRST = [
  { type: 'workflow.started', workflowId: 'w0' },
  { type: 'message.completed', workflowId: 'w0', message: { type: 'userMessage', id: 'u0', text: '1분기 매출을 정리해 줘', at: now } },
  { type: 'message.completed', workflowId: 'w0', message: { type: 'agentMessage', id: 'a0', phase: 'final', text: '정리했습니다. 보여 드릴까요?', at: now } },
  { type: 'workflow.completed', workflowId: 'w0', status: 'completed' },
];
async function open(size) {
  const page = await browser.newPage({ viewport: size });
  await page.goto(`${base}/session/s1`);
  await page.getByText('보여 드릴까요?').waitFor();
  return page;
}
const isOpen = (page) => page.evaluate(() => document.querySelector('.cv').getAttribute('data-workspace-open') === 'true');
const settle = (page) => page.waitForTimeout(800);
const WIDE = { width: 1440, height: 900 };

reset(...FIRST);
let page = await open(WIDE);
await page.screenshot({ path: join(out, '1-before.png') });
await page.locator('textarea').first().click();
await page.keyboard.type('다음에는 ');
tell(turn(1, '매출 표를 캔버스에 띄워 줘', 'outputs/매출.html', '매출 표를 캔버스로 보냈습니다.'));
await page.frameLocator('[data-testid="canvas-frame"]').getByText('월별 매출').waitFor({ timeout: 5000 }).catch(() => undefined);
await settle(page);
await page.keyboard.type('지역별로');
check('a page opens the closed Canvas', await isOpen(page));
check('what the person types stays in the composer though the page asks for the focus',
  await page.locator('textarea').first().inputValue() === '다음에는 지역별로', await page.locator('textarea').first().inputValue());
await page.screenshot({ path: join(out, '2-page-opens.png') });
await page.frameLocator('[data-testid="canvas-frame"]').locator('#q').click();
await settle(page);
await page.keyboard.type('3월');
check('a field of the page the person presses takes what they type',
  await page.frameLocator('[data-testid="canvas-frame"]').locator('#q').inputValue() === '3월');
await page.locator('[aria-label="다시 읽기"]').click();
await settle(page);

await page.locator('#workspaceCloseBtn').click();
tell(turn(2, '정리한 글도 보여 줘', 'outputs/정리.md', '정리한 글을 캔버스로 보냈습니다.'));
await settle(page);
check('a file that is no page opens it too', await isOpen(page) && await page.getByText('1분기 매출은 405입니다').isVisible());
await page.screenshot({ path: join(out, '3-file-opens.png') });

await page.reload();
await page.getByText('정리한 글을 캔버스로 보냈습니다.').waitFor();
await settle(page);
check('a reload leaves the Canvas closed', !await isOpen(page));
await page.screenshot({ path: join(out, '4-reload-stays-closed.png') });

const labels = () => page.locator('[data-testid="canvas-tab"] .db-sql-tab-label').allTextContents();
const front = () => page.locator('[data-testid="canvas-tab"][aria-selected="true"] .db-sql-tab-label').allTextContents();
let asked = 0;
/** What ControlCanvas and LoadFromCanvas ask of the screen, in a turn of its own. */
async function ask(action, name, more = {}) {
  const id = `look${++asked}`;
  const node = { type: 'canvasLook', id, mode: 'tabs', name, actions: action === null ? [] : [{ action, ...more }] };
  tell([{ type: 'workflow.started', workflowId: id }, { type: 'node.started', workflowId: id, node: { ...node, state: 'open' } }]);
  for (let i = 0; i < 50 && !told.has(id); i++) await page.waitForTimeout(100);
  tell([{ type: 'node.completed', workflowId: id, node: { ...node, state: 'answered' } }, { type: 'workflow.completed', workflowId: id, status: 'completed' }]);
  await settle(page);
  return told.get(id);
}

tell(turn(3, '그림판을 만들어 줘', 'outputs/그림판.html', '그림판을 캔버스로 보냈습니다.'));
const drawingBoard = page.frameLocator('[data-testid="canvas-frame"][title="그림판.html"]').locator('canvas');
await drawingBoard.waitFor();
await settle(page);
const box = await drawingBoard.boundingBox();
await page.mouse.move(box.x + 60, box.y + 60);
await page.mouse.down();
await page.mouse.move(box.x + 200, box.y + 160, { steps: 8 });
await page.mouse.move(box.x + 340, box.y + 70, { steps: 8 });
await page.mouse.up();
const drawn = await drawingBoard.evaluate((c) => c.toDataURL());
tell(turn(4, '지역별 표도 띄워 줘', 'outputs/지역.html', '지역별 표를 새 탭으로 띄웠습니다.'));
await settle(page);
check('the next file stands as a new tab and the drawing stays in front', (await labels()).includes('지역.html') && (await front()).join() === '그림판.html'
  && await drawingBoard.isVisible(), [await labels(), await front()]);
check('the new tab can be seen in the row, beside the one in front', await page.evaluate(() => {
  const row = document.querySelector('#dbSqlTabsList').getBoundingClientRect();
  return ['지역', '그림판'].every((n) => {
    const at = document.querySelector(`[data-canvas-tab="s1/outputs/${n}.html"]`).getBoundingClientRect();
    return at.left >= row.left - 1 && at.right <= row.right + 1;
  });
}));
await page.screenshot({ path: join(out, '5-new-tab-behind.png') });

const kept = await ask('close_tab', 'outputs/그림판.html');
check('the agent is refused to close the page drawn on', kept?.reason === 'unsaved' && await drawingBoard.isVisible(), kept);
await ask('close');
check('the agent closes the Canvas', !await isOpen(page));
const shown = await ask('show_tab', 'outputs/지역.html');
check('and brings a tab to the front', await isOpen(page) && (await front()).join() === '지역.html' && shown?.shape.tabs.some((x) => x.shown && x.name === 'outputs/지역.html'), shown);
await page.screenshot({ path: join(out, '6-agent-brings-a-tab.png') });
await page.locator('[data-canvas-tab="s1/outputs/그림판.html"]').click();
// 페이지를 다시 그렸다면 새 페이지가 설 때까지 옛 그림이 보인다.
await page.waitForTimeout(2000);
check('the drawing is still there', await drawingBoard.evaluate((c) => c.toDataURL()) === drawn);
await page.locator('[data-canvas-tab="s1/outputs/그림판.html"] [data-testid="canvas-tab-close"]').click();
await page.locator('.confirm-dialog').waitFor({ timeout: 5000 });
await settle(page);
await page.screenshot({ path: join(out, '7-asks-before-losing.png') });
await page.locator('.confirm-dialog__confirm').click();
await settle(page);
check('the person closes it after being asked', !(await labels()).includes('그림판.html'), await labels());

tell([
  { type: 'workflow.started', workflowId: 'w5' },
  { type: 'message.completed', workflowId: 'w5', message: { type: 'userMessage', id: 'u5', text: '1분기에 어느 달이 가장 좋았어?', at: now } },
  { type: 'node.completed', workflowId: 'w5', node: { type: 'canvas', id: 'cv5', name: '가장 좋았던 달', answer: true } },
  { type: 'message.completed', workflowId: 'w5', message: { type: 'agentMessage', id: 'a5', phase: 'final', at: now,
    text: '**3월**이 가장 좋았습니다.\n\n| 달 | 매출 |\n|---|---|\n| 1월 | 120 |\n| 2월 | 135 |\n| 3월 | 150 |\n\n1월보다 30 많습니다.' } },
  { type: 'workflow.completed', workflowId: 'w5', status: 'completed' },
]);
await settle(page);
const viewed = await front();
check('the answer stands as a tab behind the one in front', (await labels()).includes('가장 좋았던 달') && !viewed.includes('가장 좋았던 달'), [await labels(), viewed]);
await page.locator('[data-canvas-tab="answer:w5"]').click();
for (let n = 6; n < 12; n++) tell([
  { type: 'workflow.started', workflowId: `w${n}` },
  { type: 'message.completed', workflowId: `w${n}`, message: { type: 'agentMessage', id: `a${n}`, phase: 'final', at: now, text: `맡긴 일 ${n - 5}의 소식입니다. 자료를 다 모았고 다음 단계로 갑니다.` } },
  { type: 'workflow.completed', workflowId: `w${n}`, status: 'completed' },
]);
await settle(page);
const answer = page.getByTestId('canvas-answer');
check('and stays, drawn as in the conversation, while the conversation goes on', await answer.locator('table td').count() === 6
  && await answer.locator('strong').first().innerText() === '3월' && !(await answer.innerText()).includes('소식입니다'), await answer.innerText());
await page.screenshot({ path: join(out, '9-answer-tab.png') });
await page.close();

// Two answers come while the person reads further up: only what never stood in view goes along with their next words, and the agent opens it again.
reset(...FIRST, ...Array.from({ length: 6 }, (_, i) => turn(20 + i, `${i + 1}월은?`, 'outputs/정리.md', `${i + 1}월 매출입니다.\n\n- 가\n- 나\n- 다\n- 라`)).flat());
page = await open(WIDE);
await page.waitForTimeout(500);
const asks = (n, text, answer) => turn(n, text, '', answer).filter((e) => e.node === undefined);
tell(asks(30, '7월은?', '7월 매출은 210입니다.'));
await page.getByText('7월 매출은 210입니다.').waitFor();
await page.waitForTimeout(2500);
await page.locator('#messageArea').hover();
await page.mouse.wheel(0, -5000);
await page.waitForTimeout(500);
tell(asks(31, '8월은?', '8월 매출은 225입니다.'));
await page.waitForTimeout(2500);
await page.locator('textarea').first().click();
await page.keyboard.type('고마워');
await page.keyboard.press('Enter');
await page.waitForTimeout(500);
check('the words name the answer that went by, not the one read', JSON.stringify((words.at(-1)?.screen?.passedAnswers ?? []).map((a) => [a.id, a.question])) === '[["w31","8월은?"]]', words.at(-1)?.screen);
tell([{ type: 'workflow.started', workflowId: 'w32' }, { type: 'message.completed', workflowId: 'w32', message: { type: 'userMessage', id: 'u32', text: '고마워', at: now } },
  { type: 'node.completed', workflowId: 'w32', node: { type: 'canvas', id: 'cv32', name: '8월 매출', answer: true, of: 'w31' } },
  { type: 'message.completed', workflowId: 'w32', message: { type: 'agentMessage', id: 'a32', phase: 'final', text: '아까 물으신 8월 매출은 옆에 다시 열어 두었습니다.', at: now } },
  { type: 'workflow.completed', workflowId: 'w32', status: 'completed' }]);
await page.getByTestId('canvas-answer').getByText('8월 매출은 225입니다.').waitFor({ timeout: 5000 }).catch(() => undefined);
check('the agent opens that answer again beside the conversation', (await page.getByTestId('canvas-answer').innerText().catch(() => '')).includes('8월 매출은 225입니다.'));
await settle(page);
await page.screenshot({ path: join(out, '9b-passed-answer.png') });
await page.close();

reset(...FIRST);
page = await open({ width: 390, height: 844 });
tell(turn(1, '매출 표를 캔버스에 띄워 줘', 'outputs/매출.html', '매출 표를 캔버스로 보냈습니다.'));
await page.getByText('매출 표를 캔버스로 보냈습니다.').waitFor();
await settle(page);
check('a phone keeps the conversation', !await isOpen(page));
await page.screenshot({ path: join(out, '8-phone.png') });

// A finger gives the focus when it is lifted, not when it comes down.
for (const [where, viewport] of [['tablet', { width: 1180, height: 820 }], ['phone', { width: 390, height: 844 }]]) {
  for (const held of [40, 120, 250, 400]) {
    reset(...FIRST);
    const context = await browser.newContext({ viewport, hasTouch: true });
    page = await context.newPage();
    await page.goto(`${base}/session/s1`);
    await page.getByText('보여 드릴까요?').waitFor();
    await page.locator('textarea').first().tap();
    tell(turn(1, '양식을 캔버스에 띄워 줘', 'outputs/양식.html', '양식을 캔버스로 보냈습니다.'));
    await page.getByText('양식을 캔버스로 보냈습니다.').waitFor();
    if (where === 'phone') await page.locator('[data-testid="canvas-cv1"]').tap();
    const field = page.frameLocator('[data-testid="canvas-frame"]').locator('#q');
    await field.waitFor();
    await settle(page);
    const at = await field.boundingBox();
    const touch = await context.newCDPSession(page);
    await touch.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x: at.x + 30, y: at.y + at.height / 2 }] });
    await page.waitForTimeout(held);
    await touch.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
    await page.waitForTimeout(400);
    await page.keyboard.type('3월');
    check(`a field pressed with a finger for ${held} ms on a ${where} takes what they type`, await field.inputValue() === '3월', await field.inputValue());
    await context.close();
  }
}

await browser.close();
server.closeAllConnections();
server.close();
console.log(`${passed} passed, ${failures.length} failed — pictures in ${out}`);
process.exit(failures.length === 0 ? 0 : 1);
