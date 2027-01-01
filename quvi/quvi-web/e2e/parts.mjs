// Screenshots of every part in the parts gallery, light and dark. Not part of the build.
//
//   cd quvi-web/frontend && npx vite --port 5179 &
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && BASE_URL=http://localhost:5179 OUT=/tmp/parts npm run parts
//
// One PNG per part and theme: <OUT>/<part>-<light|dark>.png. A part that draws nothing fails the run.
import { mkdirSync } from 'node:fs';
import { chromium } from 'playwright';

const base = process.env.BASE_URL ?? 'http://localhost:5179';
const out = process.env.OUT ?? '/tmp/quring-web-parts';
mkdirSync(out, { recursive: true });

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1200, height: 900 }, deviceScaleFactor: 1 });
const empty = [];
for (const theme of ['light', 'dark']) {
  await page.goto(`${base}/parts.html?theme=${theme}`);
  await page.waitForSelector('[data-part]');
  // Loading lines draw nothing for their first 300ms on purpose — wait past that, and for the fonts.
  await page.waitForTimeout(1000);
  const parts = await page.$$eval('[data-part]', (els) => els.map((e) => e.dataset.part));
  for (const part of parts) {
    const section = await page.$(`[data-part="${part}"]`);
    const box = await section.boundingBox();
    if (!box || box.height < 20) empty.push(`${part}-${theme}`);
    await section.screenshot({ path: `${out}/${part}-${theme}.png` });
  }
  console.log(`${theme}: ${parts.length} parts`);
}
await browser.close();
if (empty.length) {
  console.error(`drew nothing: ${empty.join(', ')}`);
  process.exit(1);
}
