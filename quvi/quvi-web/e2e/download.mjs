// What is saved on what the person says, in a real browser: the file is on the disk with its own name and bytes, without a press of theirs.
// jsdom saves nothing and has no such rule. Not part of the build:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && npm run download
import { readFileSync } from 'node:fs';
import { calls, check, finish, LOGO, open, push, speaks, step } from './by-voice.mjs';

const downloads = (page, id, args) => calls(page, id, 'act_on_screen', { action: 'download', ...args });
const file = (name, i) => push({ type: 'node.completed', workflowId: 'w6', node: { type: 'file', id: `f${i}`, name: `outputs/${name}`, size: 2048 } });

await step('files of the conversation', async () => {
  const page = await open('/session/s1');
  await page.getByText('캔버스로 보냈습니다').waitFor();
  await page.click(LOGO);
  await speaks(page);
  const saved = [];
  page.on('download', (d) => saved.push(d));
  // The browser tells of a file on a way of its own, which can be some milliseconds behind the answer to the call that saved it.
  const bytes = async (at) => {
    for (let i = 0; i < 50 && !saved[at]; i++) await page.waitForTimeout(100);
    const d = saved[at];
    return d && [d.suggestedFilename(), readFileSync(await d.path(), 'utf8')];
  };
  push({ type: 'workflow.started', workflowId: 'w6' });
  ['5월 매출_보고서.xlsx', '재고.csv', '막힌 파일.csv'].forEach(file);
  push({ type: 'workflow.completed', workflowId: 'w6', status: 'completed' });
  await page.getByText('막힌 파일.csv').waitFor();

  const which = await downloads(page, 'd1', {});
  check('several: none is saved and the names are told', which?.ok === false && which.files?.length >= 3 && saved.length === 0, which);
  const said = await downloads(page, 'd2', { value: '5월 매출 보고서' });
  const got = await bytes(0);
  check('by its name as it is said', said?.ok === true && got?.[0] === '5월 매출_보고서.xlsx' && got[1] === 'made up: outputs/5월 매출_보고서.xlsx', { said, got });
  const next = await downloads(page, 'd3', { value: '재고' });
  check('another right after it', next?.ok === true && (await bytes(1))?.[0] === '재고.csv', next);
  const refused = await downloads(page, 'd4', { value: '막힌' });
  check('one that is refused is told so, and why', refused?.ok === false && /받을 수 없습니다/.test(refused.error) && saved.length === 2, refused);
  check('a name that is not there', (await downloads(page, 'd5', { value: '인사 명부' }))?.ok === false && saved.length === 2);
  await page.getByText('재고.csv').first().click();
  await page.getByTestId('canvas-download').waitFor();
  const opened = await downloads(page, 'd6', {});
  check('without a name, the one that is open', opened?.ok === true && (await bytes(2))?.[0] === '재고.csv', opened);
  await page.context().close();
});

await finish();
