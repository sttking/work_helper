// Real-browser check of the Users screen (headless Chromium): the bootstrap Access Admin signs in, creates an account
// and gives it a role. Not part of the build: it needs quring-agent and quring-web running together.
//
//   quring-agent with an issuer and a bootstrap admin (QUVI_AGENT_ISSUER_URL=http://localhost:8032,
//     QUVI_AGENT_BOOTSTRAP_ADMIN_USER_ID/_PASSWORD, QUVI_AGENT_LOGIN_SECURE_COOKIE=false, a database and QUVI_AT_REST_KEY)
//   quring-web on :8032 with QUVI_WEB_AGENT_URL pointing at the agent
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && BASE_URL=http://localhost:8032 \
//     ADMIN_ID=admin1 ADMIN_PASSWORD=... npm run people
import { chromium } from 'playwright';

const base = process.env.BASE_URL ?? 'http://localhost:8032';
const adminId = process.env.ADMIN_ID ?? 'admin1';
const adminPassword = process.env.ADMIN_PASSWORD;
const chosen = process.env.ADMIN_NEW_PASSWORD ?? `${adminPassword}-chosen`;
const newId = `e2e-${Date.now().toString(36)}`;
const failures = [];
const check = (name, ok, detail = '') => {
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? '  ' + detail : ''}`);
  if (!ok) failures.push(name);
};

const browser = await chromium.launch();
const page = await browser.newPage();

// 1. sign in; the bootstrap password was set by the deployment, so the first sign-in changes it.
await page.goto(`${base}/login?returnTo=/users`);
await page.fill('input[autocomplete=username]', adminId);
await page.fill('input[type=password]', adminPassword);
await page.press('input[type=password]', 'Enter');
const change = page.locator('input[autocomplete=new-password]');
await page.waitForSelector('input[autocomplete=new-password], [data-testid=rail-people]', { timeout: 15000 });
if (await change.count() > 0) {
  for (const input of await change.all()) await input.fill(chosen);
  await change.last().press('Enter');
}
await page.waitForURL((url) => url.pathname === '/users', { timeout: 15000 });
await page.waitForSelector('[data-testid=rail-people]', { timeout: 10000 }).catch(() => undefined);

// 2. the Users row stands in the rail and the screen draws the accounts.
check('the Users row is in the rail', await page.locator('[data-testid=rail-people]').isVisible());
await page.waitForSelector(`[data-testid="account-${adminId}"]`, { timeout: 10000 });

// 3. create an account with a role from [+ New User]: its password is shown once, and the row carries the role.
await page.click('[data-testid=people-new]');
await page.fill('[data-testid=new-id]', newId);
await page.fill('[data-testid=new-name]', 'E2E Person');
await page.check('[data-testid=role-AUDITOR]');
await page.click('[data-testid=people-modal-submit]');
const password = await page.textContent('[data-testid=people-issued-value]', { timeout: 10000 });
check('the issued password is shown once', (password ?? '').length >= 8);
await page.check('[data-testid=people-issued-taken]');
await page.click('[data-testid=people-issued-close]');
const row = page.locator(`[data-testid="account-${newId}"]`);
await row.waitFor({ timeout: 10000 });
check('the new account carries the role given', (await row.textContent()).includes('Auditor'));

// 4. give it a Semantic Layer level from its [Roles] modal.
await page.click(`[data-testid="roles-${newId}"]`);
await page.check('[data-testid=role-sl-SL_EDITOR]');
await page.click('[data-testid=people-modal-submit]');
await page.waitForFunction((id) => document.querySelector(`[data-testid="account-${id}"]`)?.textContent?.includes('Semantic Layer Editor'),
  newId, { timeout: 10000 });
check('the role given from the row is saved', true);

await browser.close();
if (failures.length > 0) {
  console.error(`\n${failures.length} failed`);
  process.exit(1);
}
console.log('\nall passed');
