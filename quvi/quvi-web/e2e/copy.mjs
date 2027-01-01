// What is copied on what the person says, in a real browser: the clipboard holds what their own hand would have copied, and where the
// browser wants a press of theirs, one Enter does it. jsdom has no clipboard and no such rule. Not part of the build:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && npm run copy
import { base, calls, check, finish, LOGO, open, out, speaks, step } from './by-voice.mjs';

const copies = (page, id, args) => calls(page, id, 'act_on_screen', { action: 'copy', ...args });
const talk = async (permissions) => {
  const page = await open('/session/s1', permissions);
  await page.getByText('캔버스로 보냈습니다').waitFor();
  await page.click(LOGO);
  await speaks(page);
  return page;
};

await step('it is on the clipboard', async () => {
  const page = await talk(['microphone', 'clipboard-read', 'clipboard-write']);
  const clip = () => page.evaluate(() => navigator.clipboard.readText());
  const answer = await copies(page, 'c1', {});
  check('the last answer', answer?.ok === true && await clip() === '매출 표를 캔버스로 보냈습니다.', { answer, clip: await clip() });
  check('what the person said', (await copies(page, 'c2', { ref: 'question' }))?.ok === true && await clip() === '분기 매출을 캔버스에 띄워 줘', await clip());
  check('one that is told by its words, far above', (await copies(page, 'c3', { value: '55번 답' }))?.ok === true && (await clip()).startsWith('55번 답입니다.'), await clip());
  check('the address', (await copies(page, 'c4', { ref: 'address' }))?.ok === true && await clip() === `${base}/session/s1`, await clip());
  check('nothing is said to be copied when nothing is marked', (await copies(page, 'c5', { ref: 'selection' }))?.ok === false);
  await page.getByText('매출 표를 캔버스로 보냈습니다.').selectText();
  check('what is marked', (await copies(page, 'c6', { ref: 'selection' }))?.ok === true && (await clip()).trim() === '매출 표를 캔버스로 보냈습니다.', await clip());
  await page.context().close();
});

await step('where a press is wanted', async () => {
  const page = await talk(['microphone']);
  // As a browser does that lets no page copy without a press: Playwright's own calls count as one.
  await page.evaluate(() => {
    const { clipboard } = navigator;
    let pressed = false;
    window.got = [];
    addEventListener('keydown', (e) => { pressed = e.isTrusted; }, true);
    addEventListener('click', (e) => { pressed ||= e.isTrusted; }, true);
    clipboard.writeText = (text) => { if (!pressed) return Promise.reject(new DOMException('no press', 'NotAllowedError')); window.got.push(text); return Promise.resolve(); };
  });
  const did = await copies(page, 'p1', {});
  const bar = page.getByTestId('copy-press');
  check('it is told as not copied yet, and Enter is ready', did?.ok === false && /Enter presses/.test(did.next) && await bar.isVisible(), did);
  await page.screenshot({ path: `${out}/press.png` });
  await page.waitForTimeout(700);
  await page.keyboard.press('Enter');
  await bar.waitFor({ state: 'detached' });
  check('one Enter copies it', await page.evaluate(() => window.got.join()) === '매출 표를 캔버스로 보냈습니다.');
  await page.context().close();
});

await finish();
