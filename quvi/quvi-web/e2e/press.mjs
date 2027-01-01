// What a browser lets a page do on the person's press alone, asked in words, in a real browser: the button for it is ready and one Enter does it.
// jsdom has no such rule. Not part of the build:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && npm run press
import { base, calls, check, finish, LOGO, open, out, speaks, step } from './by-voice.mjs';

const does = (page, id, args) => calls(page, id, 'act_on_screen', args);
const covered = (page) => page.evaluate(() => document.fullscreenElement !== null);
/** Their last press is forgotten by then: a browser counts it for five seconds. */
const forgets = (page) => page.waitForTimeout(6_000);
const enter = async (page) => { await page.waitForTimeout(700); await page.keyboard.press('Enter'); await page.getByTestId('press-bar').waitFor({ state: 'detached' }); await page.waitForTimeout(400); };
const talk = async (address, words) => {
  const page = await open(address);
  await words(page).waitFor();
  await page.click(LOGO);
  await speaks(page);
  await forgets(page);
  return page;
};

await step('a conversation', async () => {
  const page = await talk('/session/s1', (p) => p.getByText('캔버스로 보냈습니다'));
  const on = await does(page, 'p1', { action: 'arrange', ref: 'full_screen', value: 'on' });
  check('the full screen waits for a press, and Enter is ready', on?.ok === false && /Enter presses/.test(on.next) && !await covered(page), on);
  await page.screenshot({ path: `${out}/full-screen.png` });
  await enter(page);
  check('one Enter covers the monitor', await covered(page));
  const off = await does(page, 'p2', { action: 'arrange', ref: 'full_screen', value: 'off' });
  check('it is left without a press', off?.ok === true && !await covered(page), off);

  await forgets(page);
  const asked = await does(page, 'p3', { action: 'new_window' });
  check('a new window waits for a press', asked?.ok === false && /not done yet/.test(asked.next) && page.context().pages().length === 1, asked);
  await page.screenshot({ path: `${out}/window.png` });
  const comes = page.context().waitForEvent('page');
  await enter(page);
  const other = await comes;
  await other.waitForURL(`${base}/session/s1`);
  check('one Enter opens the same screen there, and this one stays', page.url() === `${base}/session/s1` && page.context().pages().length === 2);
  await page.context().close();
});

await step('an app', async () => {
  const page = await talk('/app/sales', (p) => p.frameLocator('iframe').getByText('분기 매출 현황').first());
  await does(page, 'a1', { action: 'arrange', ref: 'full_screen', value: 'on' });
  await enter(page);
  check('it stands alone on the monitor', await covered(page) && await page.locator('.app-screen').getAttribute('data-view') === 'fullscreen', await page.locator('.app-screen').getAttribute('data-view'));
  await does(page, 'a2', { action: 'arrange', ref: 'full_screen', value: 'off' });
  check('and goes back to how it stood', !await covered(page) && await page.locator('.app-screen').getAttribute('data-view') === 'normal', await page.locator('.app-screen').getAttribute('data-view'));
  await page.context().close();
});

await finish();
