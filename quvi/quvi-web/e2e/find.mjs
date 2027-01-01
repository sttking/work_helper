// Words found on the screen on what the person said, in a real browser: marked in the conversation, in an app and in the Canvas, each in
// its own frame, gone to one after the other, and nothing of the page changed. jsdom lays nothing out and has no highlights. Not part of
// the build:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && npm run find
import { calls, check, finish, LOGO, open, out, speaks, step } from './by-voice.mjs';

const marked = (where) => where.evaluate(() => {
  const words = (name) => [...CSS.highlights.get(name) ?? []].map(String);
  const now = [...CSS.highlights.get('quring-found-now') ?? []][0]?.getBoundingClientRect();
  return { all: words('quring-found'), now: words('quring-found-now'), top: now?.top, seen: now !== undefined && now.top >= 0 && now.bottom <= innerHeight };
});
const find = (page, id, args) => calls(page, id, 'act_on_screen', { action: 'find', ...args });

await step('the conversation', async () => {
  const page = await open('/session/s1');
  await page.getByText('캔버스로 보냈습니다').waitFor();
  await page.click(LOGO);
  await speaks(page);
  const words = await page.locator('#messageList').innerText();
  const first = await find(page, 'f1', { value: '7번 답' });
  // 7, 17, 27, 37, 47 and 57.
  check('all are counted, also those the conversation had not drawn', first?.ok === true && first.count === 6 && first.where === 'page', first);
  check('the words around it are told', /7번 답입니다/.test(first?.line ?? ''), first?.line);
  const one = await marked(page);
  check('they are marked, and the one gone to is in view', one.all.length === 5 && one.now.length === 1 && one.seen, one);
  await page.screenshot({ path: `${out}/conversation.png` });
  const next = await find(page, 'f2', { ref: 'next' });
  const two = await marked(page);
  check('the next is another', next?.at === first.at % 6 + 1 && two.seen && two.now.length === 1, { next, two });
  const back = await find(page, 'f3', { ref: 'previous' });
  check('and back', back?.at === first.at, back);
  check('spaces make no difference', (await find(page, 'f4', { value: '7 번답' }))?.count === 6);
  const none = await find(page, 'f5', { value: '없는 말' });
  check('what is not there is told so', none?.ok === false && none.count === 0, none);
  check('no mark stands then', (await marked(page)).all.length === 0 && await page.getByTestId('found-bar').count() === 0);
  await find(page, 'f6', { value: '7번 답' });
  await page.getByRole('button', { name: '다음 찾은 곳' }).click();
  await page.getByTestId('found-bar').getByText('/ 6').waitFor();
  await page.getByRole('button', { name: '찾기 닫기' }).click();
  await page.getByTestId('found-bar').waitFor({ state: 'detached' });
  check('the person ends it by hand', (await marked(page)).all.length === 0);
  check('nothing of the conversation was changed', (await page.locator('#messageList').innerText()).endsWith(words.slice(-200)));
  await page.context().close();
});
await step('where something stood', async () => {
  const page = await open('/session/s1');
  await page.getByText('캔버스로 보냈습니다').waitFor();
  await page.click(LOGO);
  await speaks(page);
  const inView = (text) => page.getByRole('cell', { name: text }).evaluate((el) => { const r = el.getBoundingClientRect(); return r.top >= 0 && r.bottom <= innerHeight; });
  const last = await find(page, 'p1', { ref: 'table' });
  check('the table before what is in view, by what is in it', last?.count === 2 && last.at === 2 && /영업/.test(last.line) && await inView('영업'), last);
  await page.screenshot({ path: `${out}/table.png` });
  // Seen as drawn: an outline may stand in the styles and be cut off.
  const edge = await page.getByRole('cell', { name: '영업' }).evaluate((el) => { const r = el.closest('table').getBoundingClientRect(); return { x: r.left, y: r.top + 4, width: 4, height: 8 }; });
  const pixels = async () => (await page.screenshot({ clip: edge })).toString('base64');
  const outlined = await pixels();
  await page.waitForTimeout(4_200);
  check('it is outlined for a moment', outlined !== await pixels());
  const older = await find(page, 'p2', { ref: 'previous' });
  check('and the one before', older?.at === 1 && await inView('동부'), older);
  const named = await find(page, 'p3', { ref: 'table', value: '부서' });
  check('the one with what they named in it', named?.count === 1 && await inView('영업'), named);
  const mine = await find(page, 'p4', { ref: 'question', value: '30번' });
  check('what they asked', mine?.count === 1 && /30번 질문/.test(mine.line), mine);
  const file = await find(page, 'p5', { ref: 'file' });
  check('a file', file?.ok === true && /매출/.test(file.line), file);
  const none = await find(page, 'p6', { ref: 'code' });
  check('none is told so', none?.ok === false && /no such code/.test(none.error), none);
  check('nothing is left on the page', await page.locator('[data-pointed]').count() === 0);
  await page.context().close();
});
await step('an app', async () => {
  const page = await open('/app/sales');
  await page.frameLocator('iframe').getByText('분기 매출 현황').waitFor();
  await page.click(LOGO);
  await speaks(page);
  const first = await find(page, 'g1', { value: '분기' });
  const frame = page.frames().find((f) => f !== page.mainFrame());
  const one = await marked(frame);
  check('found in the app, and told so', first?.ok === true && first.where === 'app' && one.now.length === 1 && one.all.length === 4 && first.leftOut === undefined, { first, one });
  check('the name at its head is one more', first?.count === 6, first);
  await page.screenshot({ path: `${out}/app.png` });
  check('a row is told whole', /3분기/.test((await find(page, 'g2', { value: '58억' }))?.line ?? ''));
  await find(page, 'g3', { ref: 'end' });
  check('ended, no mark stands in the app', (await marked(frame)).all.length === 0 && (await marked(frame)).now.length === 0);
  await page.context().close();
});
await step('the Canvas beside the conversation', async () => {
  const page = await open('/session/s1');
  await page.locator('[data-testid="canvas-cv0"]').click();
  await page.frameLocator('[data-testid=canvas-frame]').getByText('분기 매출 현황').waitFor();
  await page.click(LOGO);
  await speaks(page);
  const frame = page.frames().find((f) => f.url().includes('canvas-frames'));
  const end = await find(page, 'h1', { value: '끝' });
  const low = await marked(frame);
  check('it goes far down the Canvas', end?.where === 'canvas' && low.seen, { end, low });
  const both = await find(page, 'h2', { value: '매출' });
  check('the Canvas and the conversation are searched as one', both?.where === 'canvas' && both.count > (await marked(frame)).all.length + 1, both);
  await page.screenshot({ path: `${out}/canvas.png` });
  const seen = new Set();
  for (let i = 0; i < both.count; i++) seen.add((await find(page, `n${i}`, { ref: 'next' }))?.at);
  check('next goes through all of them and comes round', seen.size === both.count, [...seen]);
  await page.context().close();
});
await finish();
