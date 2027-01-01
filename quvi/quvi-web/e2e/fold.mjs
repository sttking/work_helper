// What unfolds and folds away, and the order of a table, on what the person says, in a real browser: only what stands in view is
// taken, and jsdom has no view. Not part of the build:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && npm run fold
import { calls, check, finish, LOGO, open, out, push, speaks, step } from './by-voice.mjs';

const items = async (page, id) => (await calls(page, id, 'on_screen', {})).screen.items;
const presses = (page, id, ref, value) => calls(page, id, 'act_on_screen', { action: 'press', ref, ...(value ? { value } : {}) });

await step('what folds', async () => {
  const page = await open('/session/s1');
  await page.getByText('캔버스로 보냈습니다').waitFor();
  await page.click(LOGO);
  await speaks(page);
  const talk = (n) => {
    push({ type: 'workflow.started', workflowId: `f${n}` });
    push({ type: 'message.completed', workflowId: `f${n}`, message: { type: 'voiceTalk', id: `f${n}`, lines: [{ by: 'person', text: `${n}번째 말`, at: Date.now() }, { by: 'voice', text: `${n}번째 대답`, at: Date.now() }] } });
    push({ type: 'message.completed', workflowId: `f${n}`, message: { type: 'agentMessage', id: `fa${n}`, phase: 'final', text: `${n}번째 답입니다.`, at: Date.now() } });
    push({ type: 'workflow.completed', workflowId: `f${n}`, status: 'completed' });
  };
  [1, 2, 3].forEach(talk);
  await page.getByText('3번째 답입니다.').waitFor();
  await page.waitForTimeout(1000);
  await page.screenshot({ path: `${out}/folded.png` });
  const folds = async (id) => (await items(page, id)).filter((i) => i.open !== undefined);
  const seen = await folds('i1');
  check('each is told as folded away', seen.length === 3 && seen.every((i) => i.open === false), seen);
  const third = seen.find((i) => i.name.includes('3번째'));
  check('one unfolds', (await presses(page, 'p1', third.ref, 'open'))?.ok === true && await page.getByText('3번째 대답').isVisible());
  check('asked for it again, it stays unfolded', (await presses(page, 'p2', third.ref, 'open'))?.ok === false && await page.getByText('3번째 대답').isVisible());
  check('all in view unfold', (await presses(page, 'p3', 'all', 'open'))?.ok === true && (await folds('i2')).every((i) => i.open === true), await folds('i3'));
  await page.screenshot({ path: `${out}/unfolded.png` });
  check('all fold away again', (await presses(page, 'p4', 'all', 'closed'))?.ok === true && await page.locator('[data-testid=voice-talk][aria-expanded=true]').count() === 0);
  await page.locator('.chat-message-area').evaluate((el) => { el.scrollTop = 0; });
  await page.waitForTimeout(500);
  await presses(page, 'p5', 'all', 'open');
  check('what is not in view stays as it was', await page.locator('[data-testid=voice-talk][aria-expanded=true]').count() === 0);
  await page.context().close();
});

await step('the order of a table', async () => {
  const page = await open('/session/s1');
  const asked = [];
  const line = { id: 'l1', at: Date.now(), by: 'user1', action: 'APP_CHANGED', kind: 'EDIT', target: 'app:sales', allowed: true, reason: 'update', sessionId: 's1' };
  await page.route('**/api/admin/audit-log**', (route) => {
    asked.push(new URL(route.request().url()).search);
    return route.fulfill({ json: route.request().url().includes('/counts') ? { changes: 1, all: 1, kinds: { EDIT: 1 }, blocked: 0 } : { items: [line], page: 0, size: 50, more: false } });
  });
  await page.goto(page.url().replace('/session/s1', '/audit-log'));
  await page.locator('[data-sort=time]').waitFor();
  await page.click(LOGO);
  await speaks(page);
  const heads = async (id) => (await items(page, id)).filter((i) => i.sorted);
  const [time] = await heads('t1');
  check('it is told which way the table stands', time?.sorted === 'descending', time);
  check('it is turned around', (await presses(page, 't2', time.ref))?.ok === true && (await heads('t3'))[0]?.sorted === 'ascending' && asked.some((a) => a.includes('sort=time%2Casc')), asked);
  await page.screenshot({ path: `${out}/sorted.png` });
  await page.context().close();
});

await finish();
