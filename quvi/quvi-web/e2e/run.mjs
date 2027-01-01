// Real-browser check of the app host (headless Chromium). Not part of the build.
//
//   mvn -q -pl quvi-web test-compile && mvn -q -pl quvi-web dependency:build-classpath -Dmdep.outputFile=/tmp/cp.txt -Dmdep.includeScope=runtime
//   java -Dserver.port=8032 -cp quvi-web/target/classes:quvi-web/target/test-classes:$(cat /tmp/cp.txt) com.daquv.quviweb.QuringWebApplication   # serves apps/_probe too
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && BASE_URL=http://localhost:8032 npm test
//
// The test classpath is what puts the `_probe` bundle in reach; the packaged jar does not carry it.
import { chromium } from 'playwright';

const base = process.env.BASE_URL ?? 'http://localhost:8032';
const failures = [];
const check = (name, ok, detail = '') => {
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? '  ' + detail : ''}`);
  if (!ok) failures.push(name);
};

const browser = await chromium.launch();
const context = await browser.newContext();
const page = await context.newPage();
const violations = [];
page.on('console', (m) => {
  if (/Content Security Policy|Refused|blocked/i.test(m.text())) violations.push(m.text().slice(0, 160));
});

async function appFrame(p) {
  await p.waitForSelector('iframe');
  const handle = await p.$('iframe');
  return handle.contentFrame();
}

// 1. hello: the app comes up, the handshake finishes, and the host context is on its screen.
await context.addCookies([{ name: 'console_session', value: 'secret-value', url: base }]);
await page.goto(`${base}/a/hello`);
const hello = await appFrame(page);
await hello.waitForFunction(() => !document.body.hidden, null, { timeout: 10000 });
const text = async (id) => hello.textContent(`#${id}`);
check('hello shows after the handshake', (await text('theme')) !== '');
const shown = Object.fromEntries(await Promise.all(['theme', 'lang', 'tz', 'density', 'width'].map(async (k) => [k, await text(k)])));
check('hello got theme, lang, tz, density, width', Object.values(shown).every((v) => v !== ''), JSON.stringify(shown));
check('the host reports the port connected', (await page.textContent('[data-testid=app-state]')) === 'connected');
const sandbox = await page.getAttribute('iframe', 'sandbox');
check('iframe sandbox is exactly allow-scripts', sandbox === 'allow-scripts', sandbox);

// 2. hello follows a theme change from the host.
const before = await text('theme');
await page.click('[data-testid=theme-toggle]');
await hello.waitForFunction((was) => document.getElementById('theme').textContent !== was, before, { timeout: 5000 });
const after = await text('theme');
check('hello reacts to the host theme change', after !== before, `${before} -> ${after}`);
check('hello applied the theme to its own page', (await hello.evaluate(() => document.documentElement.dataset.theme)) === after);

// 3. the probe: what an app must not be able to do is blocked, and the handshake still works from inside.
await page.goto(`${base}/a/_probe`);
const probe = await appFrame(page);
await probe.waitForFunction(() => document.title === 'probe-done', null, { timeout: 15000 });
const results = JSON.parse(await probe.textContent('#results'));
console.log(JSON.stringify(results, null, 2));
check('probe: origin is opaque', results.origin === 'null', results.origin);
for (const key of ['document.cookie', 'parent.document', 'top.location', 'localStorage', 'fetch /health', 'fetch absolute', 'inline script', 'eval', 'worker']) {
  check(`probe: ${key} is blocked`, String(results[key]).startsWith('BLOCKED'), results[key]);
}
check('probe: handshake worked', String(results.handshake).startsWith('OK'));
check('probe: an unknown method is answered -32601', results['unknown method'] === 'code -32601', results['unknown method']);
check('probe: a tool the manifest does not declare is refused -32602', results['tools/call undeclared'] === 'code -32602', results['tools/call undeclared']);
// With no agent behind this server the declared calls end at the host's call (-32603); with one, the read answers and the
// write is put to the person first — the frontend and agent tests hold that.
for (const key of ['tools/call read', 'tools/call write']) {
  check(`probe: ${key} reaches the host's call`, !['code -32601', 'code -32602'].includes(results[key]), results[key]);
}

// 4. opened directly, a bundle is still sandboxed (its own CSP header, not the iframe attribute).
const bundleUrl = (await probe.evaluate(() => location.href)).split('#')[0];
const direct = await context.newPage();
await direct.goto(bundleUrl);
const directFacts = await direct.evaluate(() => {
  let cookie = 'readable';
  try {
    void document.cookie;
  } catch (e) {
    cookie = e.name;
  }
  return { origin: self.origin, cookie };
});
check('direct open: opaque origin, cookie unreadable', directFacts.origin === 'null' && directFacts.cookie === 'SecurityError', JSON.stringify(directFacts));

console.log(`\nCSP/console lines seen: ${violations.length}`);
violations.slice(0, 6).forEach((v) => console.log('  ' + v));
await browser.close();
if (failures.length) {
  console.error(`\n${failures.length} failed: ${failures.join('; ')}`);
  process.exit(1);
}
console.log('\nall passed');
