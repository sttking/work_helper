// The page loaded anew on the person's words, in a real browser with a microphone of its own: the voice goes on without a press, and so do the
// text not sent, the place in the conversation and the work it handed on. Not part of the build. Serves the built screen with a stand-in agent
// and a stand-in voice of its own, so it needs no running server:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && npm run reload
import { base, calls, check, finish, LOGO, now_, open, out, push, quiet, say, release, sendsNow, speaks, step, until } from './by-voice.mjs';

/** The person asks for it, and the voice says that it does so. */
async function asksToReload(page, id, args = {}) {
  await speaks(page);
  say(page, { op: 'heard', text: '새로고침해 줘' });
  const told = await calls(page, id, 'act_on_screen', { action: 'reload', ...args });
  say(page, { op: 'said', text: '화면을 새로고침할게요.' });
  now_(page).ws.send(quiet);
  say(page, { op: 'turnEnd' });
  return told;
}
const topRow = (page) => page.evaluate(() => {
  const area = document.querySelector('.chat-message-area');
  const { top } = area.getBoundingClientRect();
  const row = [...area.querySelectorAll('[data-row]')].find((el) => el.getBoundingClientRect().bottom > top);
  return [row?.dataset.row, Math.round(row?.getBoundingClientRect().top - top)];
});

await step('goes on', async () => {
  const page = await open('/session/s1');
  await page.getByText('캔버스로 보냈습니다').waitFor();
  await page.locator('#questionInput').fill('쓰다 만 질문');
  await page.locator('.chat-message-area').evaluate((el) => { el.scrollTop = el.scrollHeight / 2; });
  await page.click(LOGO);
  await speaks(page);
  const handed = await calls(page, 'a1', 'ask_agent', { requests: ['이번 달 매출을 정리해 줘'] });
  check('work is handed on', handed?.handedOn === true, handed);
  await until(() => sendsNow() === 1);
  await page.waitForTimeout(500);
  await page.evaluate(() => { window.sameDocument = true; });
  const soundsBefore = page.sound.length;
  const told = await asksToReload(page, 'r1');
  check('the voice is told that the page goes once it was said', told?.reloads === true, told);
  await until(() => page.talks.length === 2 && now_(page).told.length > 0);
  // Nothing is run in the page until here.
  await until(() => page.sound.slice(soundsBefore).some((s) => s.startsWith('SOUND running')));
  await new Promise((r) => { setTimeout(r, 2_000); });
  const sounds = page.sound.slice(soundsBefore);
  // Whether anybody pressed is no sign here: Chromium carries a press over a reload of the same site.
  check('the sound runs again without a press', sounds.at(-1)?.startsWith('SOUND running'), sounds);
  // Sound is sent while somebody speaks, so this waits for the next words.
  await until(() => now_(page).heard > 20);
  check('the microphone is heard again', true);
  check('it says that the page is loaded anew', now_(page).told[0].includes('loaded anew'), now_(page).told);
  check('it knows what was said before', now_(page).setup.instructions.includes('새로고침해 줘'));
  check('it is another document', await page.evaluate(() => window.sameDocument !== true));
  check('the text not sent is there', await page.locator('#questionInput').inputValue() === '쓰다 만 질문');
  const is = await topRow(page);
  const was = await page.evaluate(() => JSON.parse(sessionStorage.getItem('stood')));
  check('the conversation stands where it was read', is[0] === was[0] && Math.abs(is[1] - was[1]) < 3, { was, is });
  await page.screenshot({ path: `${out}/after.png` });
  push({ type: 'message.completed', workflowId: 'w5', message: { type: 'agentMessage', id: 'a5', phase: 'final', text: '이번 달 매출은 62억입니다.', at: Date.now() } });
  push({ type: 'workflow.completed', workflowId: 'w5', status: 'completed' });
  // Somebody speaks into the new page too, as the microphone begins anew; that is answered first.
  if (now_(page).asked !== undefined) { say(page, { op: 'toolCall', id: 'c1', name: 'carry_on', args: {} }); say(page, { op: 'turnEnd' }); }
  await until(() => now_(page).told.some((t) => t.includes('62억')));
  check('the result of the work handed on before is told once, and nothing is sent again', now_(page).told.filter((t) => t.includes('62억')).length === 1 && sendsNow() === 1, sendsNow());
  await page.context().close();
});
await step('another page of the tab', async () => {
  const page = await open('/session/s1');
  await page.locator('#questionInput').fill('쓰다 만 질문');
  await page.reload();
  await page.locator(LOGO).waitFor();
  await page.waitForTimeout(1_500);
  check('the browser\'s own reload keeps the text and turns no voice on', await page.locator('#questionInput').inputValue() === '쓰다 만 질문' && page.talks.length === 0, page.talks.length);
  await page.goto(`${base}/session/s1?again`);
  await page.locator(LOGO).waitFor();
  check('a page opened in another way is given nothing', await page.locator('#questionInput').inputValue() === '');
  await page.context().close();
});
await step('asks first', async () => {
  const page = await open('/session/s1');
  await page.getByText('캔버스로 보냈습니다').waitFor();
  await page.click(LOGO);
  // A field whose text does not come back.
  await page.evaluate(() => {
    const field = Object.assign(document.createElement('textarea'), { id: 'mine' });
    document.querySelector('main').append(field);
  });
  await page.locator('#mine').fill('다른 칸에 쓴 글');
  const told = await asksToReload(page, 'r2');
  check('it is told that the person is asked', told?.ok === false && /waits for their press/.test(told.next ?? ''), told);
  await page.getByRole('alertdialog').waitFor();
  await page.waitForTimeout(800);
  await page.screenshot({ path: `${out}/asks.png` });
  check('the page stands until they press', page.talks.length === 1 && await page.locator('#mine').inputValue() === '다른 칸에 쓴 글');
  await page.getByRole('alertdialog').getByRole('button').last().click();
  await until(() => page.talks.length === 2);
  check('pressed, it goes, and the voice goes on', true);
  await page.context().close();
});
await step('everything', async () => {
  const page = await open('/session/s1');
  const kept = () => page.evaluate(() => new Promise((done) => {
    const script = Object.assign(document.createElement('script'), { src: '/vendor/made-up-kept.js', onload: () => done(window.kept) });
    document.head.append(script);
  }));
  await kept();
  await page.click(LOGO);
  await asksToReload(page, 'e1');
  await until(() => page.talks.length === 2 && now_(page).told.length > 0);
  release.now = 2;
  check('a plain reload leaves a file that kept its name', await kept() === 1);
  const told = await asksToReload(page, 'e2', { value: 'everything' });
  check('it goes as the plain one does', told?.reloads === true, told);
  await until(() => page.talks.length === 3 && now_(page).told.length > 0);
  check('the voice knows that this is a new version', now_(page).told[0].includes('a new version'), now_(page).told);
  await page.getByText('새 버전으로 바뀌었습니다').waitFor();
  check('the file that kept its name is the new one', await kept() === 2);
  await asksToReload(page, 'e3', { value: 'everything' });
  await until(() => page.talks.length === 4 && now_(page).told.length > 0);
  check('and when it is not', now_(page).told[0].includes('the same version'), now_(page).told);
  await page.context().close();
});
await step('an app alone', async () => {
  const page = await open('/app/sales');
  const inside = page.frameLocator('iframe');
  await inside.locator('#q').fill('안에 쓴 말');
  await page.click(LOGO);
  await page.evaluate(() => { window.sameDocument = true; });
  const told = await asksToReload(page, 'r3', { value: 'app' });
  check('the app alone is loaded anew', told?.ok === true && told.reloads === undefined && await inside.locator('#q').inputValue() === '' && await page.evaluate(() => window.sameDocument === true) && page.talks.length === 1, told);
  const none = await calls(page, 'r4', 'act_on_screen', { action: 'reload', value: 'canvas' });
  check('nobody asked for a second one', none?.ok === false, none);
  await page.context().close();
});
await step('the Canvas alone', async () => {
  const page = await open('/session/s1');
  await page.locator('[data-testid="canvas-cv0"]').click();
  const inside = page.frameLocator('[data-testid=canvas-frame]');
  await inside.getByText('분기 매출 현황').waitFor();
  await inside.locator('body').evaluate((el) => { el.dataset.old = '1'; });
  await page.click(LOGO);
  const told = await asksToReload(page, 'r5', { value: 'canvas' });
  await inside.getByText('분기 매출 현황').waitFor();
  check('the Canvas alone is loaded anew', told?.ok === true && await inside.locator('body').getAttribute('data-old') === null && page.talks.length === 1, told);
  await page.context().close();
});

// The browser alone knows its history: jsdom has none of another site, and a reload is none there.
await step('back and forward, over a reload and past another site', async () => {
  const page = await open('/session/s1');
  await page.click(LOGO);
  await speaks(page);
  const goes = (id, place) => calls(page, id, 'open_screen', { place });
  const path = () => new URL(page.url()).pathname;
  check('nothing lies ahead at first', (await goes('g0', 'forward'))?.moved === false && path() === '/session/s1');
  await goes('g1', 'messages');
  await goes('g2', 'back');
  const ahead = await goes('g3', 'forward');
  check('forward leads where the step back came from', ahead?.moved === true && path() === '/messages', ahead);
  await goes('g4', 'back');
  await page.reload();
  await page.click(LOGO);
  await speaks(page);
  check('also after a reload', (await goes('g5', 'forward'))?.moved === true && path() === '/messages', path());
  await goes('g6', 'back');
  await page.goto(base.replace('127.0.0.1', 'localhost') + '/elsewhere.txt');
  await page.goBack();
  await page.click(LOGO);
  await speaks(page);
  const out = await goes('g7', 'forward');
  check('never out to another site', out?.moved === false && page.url().startsWith(base), { out, url: page.url() });
  await page.context().close();
});

await finish();
