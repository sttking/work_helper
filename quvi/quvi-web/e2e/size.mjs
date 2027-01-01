// The letters and what is laid out by them made bigger on the person's words, in a real browser: every screen, an app and the Canvas follow,
// nothing runs out of the window, and it stands so after a reload. jsdom lays nothing out. Not part of the build:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && npm run size
import { calls, check, finish, LOGO, open, out, speaks, step } from './by-voice.mjs';

const size = (page, id, value) => calls(page, id, 'act_on_screen', { action: 'arrange', ref: 'size', value });
const px = (where) => where.evaluate((el) => parseFloat(getComputedStyle(el).fontSize));
/** What of the page is out of the window: the page must never scroll as a whole. */
const over = (page) => page.evaluate(() => [document.documentElement.scrollWidth - innerWidth, document.documentElement.scrollHeight - innerHeight]);
const logoIsIn = (page) => page.locator(LOGO).evaluate((el) => { const r = el.getBoundingClientRect(); return r.left >= 0 && r.top >= 0 && r.right <= innerWidth && r.bottom <= innerHeight; });
/** Buttons and links whose words do not fit into them, by name. */
const cut = (page) => page.evaluate(() => [...document.querySelectorAll('button, a, [role=tab]')].filter((el) => {
  const style = getComputedStyle(el);
  return el.checkVisibility() && el.textContent.trim() && el.scrollHeight > el.clientHeight + 2 && style.display !== 'inline' && style.overflowY !== 'visible';
}).map((el) => el.textContent.trim().slice(0, 30)));

await step('the conversation', async () => {
  const page = await open('/session/s1');
  await page.getByText('캔버스로 보냈습니다').waitFor();
  const answer = page.getByText('두 줄로 적습니다.').last();
  const before = await px(answer);
  const cutBefore = await cut(page);
  await page.screenshot({ path: `${out}/conversation-100.png` });
  await page.click(LOGO);
  await speaks(page);
  const bigger = await size(page, 's1', 'bigger');
  check('one step bigger', bigger?.ok === true && (await px(answer)) / before === 1.1, { bigger, was: before, is: await px(answer) });
  for (const way of ['80%', '125%', '150%']) {
    const did = await size(page, `s${way}`, way);
    await page.waitForTimeout(300);
    const [ratio, out_, newCut] = [(await px(answer)) / before, await over(page), (await cut(page)).filter((name) => !cutBefore.includes(name))];
    check(`${way} is drawn, within the window, and no button cuts its words`, did?.ok === true && Math.abs(ratio * 100 - parseInt(way, 10)) < 0.5 && out_.every((n) => n <= 0) && newCut.length === 0 && await logoIsIn(page), { did, ratio, out_, newCut });
    await page.screenshot({ path: `${out}/conversation-${parseInt(way, 10)}.png` });
  }
  const end = await size(page, 's5', 'bigger');
  check('the end is told', end?.ok === false && /as big/.test(end.error) && end.frame?.size === '150%', end);
  const menu = page.getByTestId('model-chip');
  const b = await menu.boundingBox();
  await menu.click();
  const list = page.locator('[role=menu], [role=listbox], [role=dialog]').last();
  await list.waitFor();
  const l = await list.boundingBox();
  check('a menu opens by its button', l.x >= 0 && l.x + l.width <= page.viewportSize().width + 1 && Math.min(Math.abs(l.y + l.height - b.y), Math.abs(b.y + b.height - l.y)) < 24, { b, l });
  await page.keyboard.press('Escape');
  await page.reload();
  await page.getByText('캔버스로 보냈습니다').waitFor();
  check('it stands so after a reload', (await px(answer)) / before === 1.5);
  await page.keyboard.press('Control+Digit0');
  check('the key for the usual size takes it back', (await px(answer)) === before);
  await page.context().close();
});

await step('an app', async () => {
  const page = await open('/app/sales');
  const frame = page.locator('iframe').first();
  const inside = page.frameLocator('iframe').first();
  await inside.getByText('74억').waitFor();
  // Playwright counts no zoom of a frame, so its places are taken from the frame itself.
  const drawn = async (where) => {
    const [box, zoom] = [await frame.boundingBox(), await frame.evaluate((el) => el.getBoundingClientRect().width / el.offsetWidth)];
    const at = await where.evaluate((el) => { const r = el.getBoundingClientRect(); return { x: r.x, y: r.y, width: r.width, height: r.height }; });
    return { x: box.x + at.x * zoom, y: box.y + at.y * zoom, width: at.width * zoom, height: at.height * zoom };
  };
  const before = await drawn(inside.getByText('74억'));
  await page.click(LOGO);
  await speaks(page);
  const did = await size(page, 'a1', '150%');
  await page.waitForTimeout(400);
  const [after, now] = [await drawn(inside.getByText('74억')), await frame.boundingBox()];
  check('the app is drawn bigger within the window', did?.ok === true && after.height / before.height > 1.4 && now.x + now.width <= page.viewportSize().width + 1 && now.y + now.height <= page.viewportSize().height + 1, { did, before, after, now });
  const field = await drawn(inside.locator('#q'));
  await page.mouse.click(field.x + 20, field.y + field.height / 2);
  // The app is another process: the press has returned a few ms before the browser hands the keyboard over, and letters sent in between
  // go to the console. Nobody types that soon after a press.
  await page.waitForFunction(() => document.activeElement?.tagName === 'IFRAME');
  await page.keyboard.type('서부');
  check('a press goes where it is aimed', await inside.locator('#q').inputValue() === '서부');
  const found = await calls(page, 'a2', 'act_on_screen', { action: 'find', value: '3분기' });
  check('words in it are still found', found?.ok === true && found.where === 'app', found);
  await page.screenshot({ path: `${out}/app-150.png` });
  await page.context().close();
});

await finish();
