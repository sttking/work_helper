// A page the console shows as a PowerPoint, a PDF and one HTML file, in a real browser: an app made from a report before PDF existed offers
// it in its own Share, another app in the head of its screen, and a draft of the Canvas beside its download, with nothing to share. The
// browser draws the PDF, so what is in it - the app's own stylesheet and font, a long page over several, words to search - can be seen here only. Not part of the build. Serves the
// built screen with a stand-in agent and made-up pages of its own:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/page-files npm run page-files
//
// OUT keeps, beside the pictures, what was sent to be made. DIST: another built screen. CHROMIUM: a browser to use instead of Playwright's.
import { mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';
import { FRAMES_TOGETHER } from './frames.mjs';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-page-files';
mkdirSync(out, { recursive: true });
const from = (path) => readFileSync(fileURLToPath(new URL(path, import.meta.url)), 'utf8');
const kit = (name) => from(`../../apps/_kit/${name}`);
// What PageReader puts ahead of every app's page.
const ahead = [from('../src/main/resources/apps-reader/reader.js'), from('../src/main/resources/apps-reader/finder.js'),
  `(function () { var quviPageFiles = { css: ${JSON.stringify(`${kit('tokens.css')}\n${kit('report-actions.css')}`)}, canvas: false };`,
  kit('page-files.js'), kit('page-pdf.js'), kit('report-layout.js'), kit('report-actions.js'), '})();'].join('\n');

const FONT = readFileSync(fileURLToPath(new URL('../frontend/src/vendor/shared-css/vendor/pretendard/PretendardVariable.woff2', import.meta.url)));

// ---- made-up pages
const words = {
  ko: { title: '가상 상점 매출', trend: '월별 매출', shops: '지점별 실적', shop: '지점', amount: '매출', detail: '상세 보기', long: '아래쪽 내용' },
  en: { title: 'Made-up shop sales', trend: 'Sales by month', shops: 'Results by shop', shop: 'Shop', amount: 'Sales', detail: 'Details', long: 'More below' },
};
const pageOf = (w, script) => `<!doctype html><html><head><meta charset="utf-8"><title>${w.title}</title>${script}
<style>body{margin:0;padding:24px;font-family:sans-serif;background:#fff;color:#222}section{border:1px solid #ddd;border-radius:8px;padding:16px;margin:0 0 16px}
.bars{display:flex;align-items:flex-end;gap:12px;height:160px}.bars div{width:48px${script ? '' : ';background:#3b82f6'}}table{border-collapse:collapse;width:100%}td,th{border-bottom:1px solid #ddd;padding:6px;text-align:left}
#detail{display:none}.tall{height:900px}</style></head><body>
<h1>${w.title}</h1><button id="open">${w.detail}</button>
<div id="main"><section><h2>${w.trend}</h2><div class="bars" id="bars"></div></section>
<section><h2>${w.shops}</h2><table><thead><tr><th>${w.shop}</th><th>${w.amount}</th></tr></thead><tbody id="rows"></tbody></table></section></div>
<section id="detail"><h2>${w.detail}</h2><p id="told"></p></section><section class="tall">${w.long}</section><section>${Array.from({ length: 60 }, (_, i) => `<p>${w.shop} ${i + 1}</p>`).join('')}</section>
<script src="./main.js"></script></body></html>`;
const MAIN = `document.getElementById('open').addEventListener('click', () => { document.getElementById('main').style.display = 'none'; document.getElementById('detail').style.display = 'block'; });
window.quvi.request('tools/call', { name: 'ReadDataEndpoint', arguments: { endpointId: 'ep-shops' } }).then((answer) => {
  const { rows } = JSON.parse(answer.content[0].text);
  document.getElementById('rows').innerHTML = rows.map(([name, amount]) => '<tr><td>' + name + '</td><td>' + amount.toLocaleString('en-US') + '</td></tr>').join('');
  document.getElementById('bars').innerHTML = rows.map(([, amount]) => '<div style="height:' + amount / 12 + 'px"></div>').join('');
  document.getElementById('told').textContent = rows.length + ' rows read';
}, (e) => { document.getElementById('told').textContent = String(e); });`;
const ROWS = [['North', 1500], ['South', 900], ['East', 740]];
// A report's app as it was saved before PDF: its bundle's own bar is an older one, which would stand beside the console's.
const report = JSON.parse(from('../../apps/_test/fixtures/synthetic-report-app.json'));
const OLD_BAR = "var take = window.__qvReportActions; if (typeof take === 'function') { take(); document.documentElement.setAttribute('data-old-bar', '1'); }";
const REPORT_ROWS = { 'endpoint-000000000a01': [{ m: '2026-01', amt: 1200 }, { m: '2026-02', amt: 1500 }], 'endpoint-000000000a02': [{ branch: 'North', amt: 1500 }, { branch: 'South', amt: 900 }] };

let lang = 'ko';
let theme = 'light';
const hashes = { report: 'a'.repeat(64), made: 'b'.repeat(64) };
const appOf = (id) => ({ id, name: words[lang].title, icon: 'chart', rail: 'main', bundleHash: hashes[id], group: 'mine', starred: false, pinned: false, editable: true, shipped: false,
  tools: { 'quvi-data': ['ReadDataEndpoint'] }, dataEndpoints: id === 'made' ? ['ep-shops'] : Object.keys(REPORT_ROWS) });
const bundles = {
  report: (name) => (name === '_kit/report-actions.js' ? OLD_BAR : name.startsWith('_kit/') ? kit(name.slice(5)) : report[name]),
  made: (name) => ({ 'index.html': pageOf(words[lang], '<script src="./draft-host.js"></script><link rel="stylesheet" href="./style.css">'), 'main.js': MAIN,
    'style.css': "@font-face{font-family:Pretendard;src:url('_fonts/pretendard/PretendardVariable.woff2')} h1,h2{font-family:Pretendard} .bars div{background:#3b82f6}", 'draft-host.js': kit('draft-host.js') })[name],
};
const draft = () => pageOf(words[lang], '').replace('<script src="./main.js"></script>', () => `<script>${MAIN}</script>`);

// ---- the stand-in agent
const now = Date.now();
const session = { id: 's1', title: 'Sales', state: 'idle', createdAt: now, updatedAt: now };
const events = [
  { type: 'workflow.started', workflowId: 'w1' },
  { type: 'node.completed', workflowId: 'w1', node: { type: 'canvas', id: 'cv', name: 'outputs/sales.html' } },
  { type: 'message.completed', workflowId: 'w1', message: { type: 'agentMessage', id: 'a', phase: 'final', text: 'Done.', at: now } },
  { type: 'workflow.completed', workflowId: 'w1', status: 'completed' },
  { type: 'session.updated', state: 'idle' },
];
const answersNow = () => ({
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { id: 'user1', name: 'user1', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/settings': { settings: {}, applied: { language: lang, theme, timeDisplay: 'absolute', clock: '24h', defaultChat: 'off', startAppView: 'normal' } },
  '/api/auth/account': { loginId: 'user1', name: 'user1', adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/apps/rail': { items: Object.keys(hashes).map(appOf) },
  '/api/apps/report': appOf('report'), '/api/apps/made': appOf('made'),
  '/api/app-stars': {},
  '/api/sessions': { items: [session] },
  '/api/sessions/s1': { ...session, members: [] },
  '/api/sessions/to-check': { items: [], count: 0 },
  '/api/capabilities': { features: { attachments: true } },
  '/api/page-files/formats': { formats },
});
const APP_POLICY = (origin) => `sandbox allow-scripts; default-src 'none'; script-src ${origin}; style-src ${origin} 'unsafe-inline'; img-src ${origin} data:; font-src ${origin} data:; connect-src 'none'`;
const DRAFT_POLICY = "sandbox allow-scripts; default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:; font-src data:; connect-src 'none'; frame-ancestors 'self'";
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2', '.html': 'text/html; charset=utf-8' };
let formats = ['pptx', 'pdf', 'html'];
let frame = '';
let calls = [];
let saved = null;
function fileAnswer({ name, arguments: args }) {
  if (name === 'PlanReportPptx') {
    // As the server answers, in points; here each part simply stands where the screen had it.
    const { width, height, elements } = args.slide;
    const k = Math.min(960 / width, 540 / height);
    return { success: true, data: { slideWidth: 960, slideHeight: 540, columns: 1,
      placements: elements.map(({ x, y, w, h }, index) => ({ index, x: x * k, y: y * k, w: w * k, h: h * k, scale: k })) } };
  }
  if (name === 'ExportReportHtml') return { success: true, data: { file: { name: `${args.title}.html`, mimeType: 'text/html', text: '<!doctype html><p>made up</p>' } } };
  return { success: true, data: { file: { name: `${args.deck.title}.pptx`, base64: 'UEsDBA==' } } };
}

const server = createServer((req, res) => {
  const path = decodeURIComponent(new URL(req.url, 'http://x').pathname);
  const send = (type, body, more = {}) => { res.writeHead(200, { 'Content-Type': type, ...more }); res.end(body); };
  const json = (body) => send('application/json', JSON.stringify(body));
  const body = (then) => { const parts = []; req.on('data', (d) => parts.push(d)); req.on('end', () => then(Buffer.concat(parts).toString())); };
  const answer = answersNow()[path];
  if (answer) return json(answer);
  if (path.startsWith('/apps-run/')) {
    const [, , hash, ...rest] = path.split('/');
    const name = rest.join('/');
    const app = Object.keys(hashes).find((id) => hashes[id] === hash);
    if (name === '_fonts/pretendard/PretendardVariable.woff2') return send(TYPES['.woff2'], FONT, { 'Access-Control-Allow-Origin': '*' });
    let text = name === '_screen/reader.js' ? ahead : bundles[app](name);
    if (text === undefined) { res.writeHead(404); return res.end(); }
    if (name === 'index.html') text = text.replace(/<head>/, '<head><script src="./_screen/reader.js"></script>');
    return send(TYPES[extname(name)] ?? 'application/octet-stream', text, { 'Content-Security-Policy': APP_POLICY(base), 'Access-Control-Allow-Origin': '*' });
  }
  if (path === '/api/page-files/calls') {
    return body((b) => { const call = JSON.parse(b); calls.push(call); json({ status: 'done', text: '', structured: fileAnswer(call) }); });
  }
  if (path === '/api/sessions/s1/canvas') return send(TYPES['.html'], draft());
  if (path === '/api/sessions/s1/canvas-frames') return body((b) => { frame = b; json({ path: '/api/canvas-frames/t1' }); });
  if (path === '/api/canvas-frames/t1') return send(TYPES['.html'], frame, { 'Content-Security-Policy': DRAFT_POLICY });
  if (path.endsWith('/tool-calls') || /\/api\/apps\/[^/]+\/(tool-)?calls?$/.test(path)) {
    return body((b) => {
      const { arguments: args = {} } = JSON.parse(b || '{}');
      const rows = REPORT_ROWS[args.endpointId];
      json({ status: 'done', text: JSON.stringify(rows ? { columns: Object.keys(rows[0]).map((name) => ({ name })), rowCount: rows.length, truncated: false, rows } : { rows: ROWS }) });
    });
  }
  if (path.endsWith('/stream')) {
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write(': open\n\n');
    if (path !== '/api/sessions/stream') events.forEach((e, i) => res.write(`id: ${i + 1}\ndata: ${JSON.stringify({ seq: i + 1, ...e })}\n\n`));
    return undefined;
  }
  if (path.startsWith('/api/')) return json({ items: [] });
  const file = join(dist, normalize(path));
  if (extname(path) && file.startsWith(dist) && statSync(file, { throwIfNoEntry: false })?.isFile()) return send(TYPES[extname(path)] ?? 'application/octet-stream', readFileSync(file));
  return send(TYPES['.html'], readFileSync(join(dist, 'index.html'), 'utf8').replace(/<html[^>]*>/, `<html lang="${lang}">`), { 'Content-Security-Policy': "frame-src 'self'" });
});
await new Promise((ready) => { server.listen(0, '127.0.0.1', ready); });
const base = `http://127.0.0.1:${server.address().port}`;

// ---- the checks
let passed = 0;
let failed = 0;
const check = (name, ok, detail) => {
  if (ok) passed++;
  else { failed++; console.log(`FAIL  ${name}  ${JSON.stringify(detail) ?? ''}`); }
};
const browser = await chromium.launch({ ...(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : {}), args: [FRAMES_TOGETHER, '--no-sandbox', '--disable-dev-shm-usage'] });

async function open(label, path, size, look) {
  ({ lang, theme } = look);
  calls = [];
  const context = await browser.newContext({ viewport: size, acceptDownloads: true, locale: lang === 'ko' ? 'ko-KR' : 'en-US' });
  context.setDefaultTimeout(15000);
  const page = await context.newPage();
  page.on('pageerror', (e) => check(`${label}: no error`, false, e.message));
  await page.goto(base + path);
  const step = async (name, run) => {
    try { await run(); } catch (e) { check(`${label}: ${name}`, false, String(e).slice(0, 300)); await page.screenshot({ path: `${out}/${label}-failed.png` }); }
  };
  return { page, step, shot: (name) => page.screenshot({ path: `${out}/${label}-${name}.png` }), is: (name, ok, detail) => check(`${label}: ${name}`, ok, detail),
    close: () => { calls.forEach((c, i) => writeFileSync(`${out}/${label}-call-${i}-${c.name}.json`, JSON.stringify(c))); return context.close(); } };
}
/** The bar's root is closed, so it is pressed where it is drawn: the console asks the frame's page for the place, as a hand would see it. */
async function inside(frameAt, id) {
  return frameAt.evaluate((name) => {
    const one = window.__pageFilesRoot?.querySelector(`#${name}`);
    const box = one?.getBoundingClientRect();
    // Disabled while a view is being captured.
    return box && box.width > 0 && !one.disabled ? { x: box.left + box.width / 2, y: box.top + box.height / 2, top: box.top, bottom: box.bottom } : null;
  }, id);
}
const OPEN_ROOT = () => {
  const attach = Element.prototype.attachShadow;
  Element.prototype.attachShadow = function (init) {
    const root = attach.call(this, init);
    if (this.hasAttribute('data-qv-report-actions')) window.__pageFilesRoot = root;
    return root;
  };
};
async function press(page, frameAt, id) {
  let at = null;
  for (let i = 0; i < 150 && !at; i++) { at = await inside(frameAt, id); if (!at) await page.waitForTimeout(100); }
  if (!at) throw new Error(`${id} is not shown`);
  const box = await page.locator('iframe').first().boundingBox();
  const y = box.y + at.y;
  if (y < 0 || y > page.viewportSize().height) throw new Error(`${id} stands outside the window at ${Math.round(y)}`);
  await page.mouse.click(box.x + at.x, y);
}
const saveAnswer = async (page) => {
  const ask = page.getByRole('alertdialog').getByRole('button', { name: /^(내려받기|저장|Save|Download)$/ });
  const [download] = await Promise.all([page.waitForEvent('download'), ask.click({ timeout: 60000 })]);
  saved = readFileSync(await download.path());
  return download.suggestedFilename();
};
/** The pages of a PDF this product wrote: the words over each, and how much of its picture is the blue of the bars. */
async function readPdf(page, bytes) {
  const raw = bytes.toString('latin1');
  const texts = [...raw.matchAll(/BT 3 Tr\n([\s\S]*?)ET/g)].map(([, body]) => [...body.matchAll(/<([0-9a-f]+)> Tj/g)]
    .map(([, hex]) => hex.match(/.{4}/g).map((one) => String.fromCharCode(parseInt(one, 16))).join('')).join(''));
  const pictures = [...raw.matchAll(/\/DCTDecode\/Length (\d+)>>\nstream\n/g)].map((m) => bytes.subarray(m.index + m[0].length, m.index + m[0].length + Number(m[1])).toString('base64'));
  const blue = await page.evaluate((all) => Promise.all(all.map(async (one) => {
    const img = new Image();
    img.src = `data:image/jpeg;base64,${one}`;
    await img.decode();
    const canvas = Object.assign(document.createElement('canvas'), { width: 200, height: 200 });
    const ctx = canvas.getContext('2d');
    ctx.drawImage(img, 0, 0, 200, 200);
    const { data } = ctx.getImageData(0, 0, 200, 200);
    let count = 0;
    for (let i = 0; i < data.length; i += 4) if (Math.abs(data[i] - 59) + Math.abs(data[i + 1] - 130) + Math.abs(data[i + 2] - 246) < 40) count++;
    return count;
  })), pictures);
  return texts.map((text, i) => ({ text, blue: blue[i] }));
}
const frameOf = async (page) => (await page.locator('iframe').first().elementHandle()).contentFrame();

for (const [name, look] of [['ko', { lang: 'ko', theme: 'light' }], ['en-dark', { lang: 'en', theme: 'dark' }]]) {
  // 1. another app: Share in the head of its screen, two views into one PDF
  const made = await open(`made-${name}`, '/', { width: 1280, height: 800 }, look);
  await made.page.addInitScript(OPEN_ROOT);
  await made.step('PDF of two views', async () => {
    const { page } = made;
    await page.goto(`${base}/a/made`);
    const share = page.getByRole('button', { name: look.lang === 'ko' ? '공유하기' : 'Share', exact: true });
    await share.click();
    await made.shot('1-menu');
    await page.getByTestId('page-file-pdf').click();
    const at = await frameOf(page);
    await press(page, at, 'pptxCaptureAdd');
    await at.locator('#open').click();
    await press(page, at, 'pptxCaptureAdd');
    await made.shot('2-picking');
    await press(page, at, 'pptxCapturePreview');
    await page.waitForTimeout(500);
    await made.shot('3-preview');
    await press(page, at, 'pptxExportConfirm');
    await page.getByRole('alertdialog').waitFor();
    await made.shot('4-ask');
    const file = await saveAnswer(page);
    made.is('the file is a PDF', file.endsWith('.pdf'), file);
    writeFileSync(`${out}/made-${name}.pdf`, saved);
    const pages = await readPdf(page, saved);
    const w = words[look.lang];
    made.is('no server made it', calls.length === 0, calls.map((c) => c.name));
    made.is('the long page takes several pages, each line on one', pages.length > 2 && [1, 30, 60].every((n) => pages.filter((p) => new RegExp(`${w.shop} ${n}(?!\\d)`).test(p.text)).length === 2), pages.map((p) => p.text.slice(-60)));
    made.is('the app\'s own stylesheet is in the picture', pages[0].blue > 100, pages.map((p) => p.blue));
    made.is('its words are found', pages[0].text.includes(w.trend) && pages.some((p) => p.text.includes('1,500')), pages[0].text);
    made.is('the second view follows', pages.some((p) => p.text.includes('3 rows read')), pages.map((p) => p.text.slice(0, 60)));
    await share.click();
    await page.getByTestId('page-file-html').click();
    made.is('the HTML is saved', (await saveAnswer(page)).endsWith('.html'));
    const html = calls.find((c) => c.name === 'ExportReportHtml');
    made.is('the HTML carries what the app read, and no document', html.arguments.answers.length === 1 && html.arguments.html === undefined, html.arguments);
  });
  await made.close();

  // 2. an app made from a report before PDF existed: its own Share
  const moved = await open(`report-${name}`, '/', { width: 1280, height: 800 }, look);
  await moved.page.addInitScript(OPEN_ROOT);
  await moved.step('PDF in the app\'s own Share', async () => {
    const { page } = moved;
    await page.goto(`${base}/a/report`);
    await page.locator('iframe').waitFor();
    const at = await frameOf(page);
    await press(page, at, 'qvMore');
    await moved.shot('1-menu');
    moved.is('the older bar of the bundle does not stand', (await at.locator('html').getAttribute('data-old-bar')) === null);
    moved.is('the console adds no second Share', (await page.locator('.app-head, header').getByRole('button', { name: /^(공유하기|Share)$/ }).count()) === 0);
    await press(page, at, 'qvPdfItem');
    await press(page, at, 'pptxCapturePreview');
    await page.waitForTimeout(500);
    await moved.shot('2-preview');
    await press(page, at, 'pptxExportConfirm');
    moved.is('the file is a PDF', (await saveAnswer(page)).endsWith('.pdf'));
    writeFileSync(`${out}/report-${name}.pdf`, saved);
    const pages = await readPdf(page, saved);
    moved.is('it is the report, without the bar', pages.length > 0 && pages[0].text.length > 20 && !/PPT/.test(pages[0].text), pages.map((p) => p.text.slice(0, 80)));
    moved.is('no server made it', !calls.some((c) => /Pdf|Pptx/.test(c.name)), calls.map((c) => c.name));
  });
  await moved.close();

  // 3. a draft in the Canvas: beside its download
  const canvas = await open(`canvas-${name}`, '/', { width: 1400, height: 820 }, look);
  await canvas.page.addInitScript(OPEN_ROOT);
  await canvas.step('files of a draft', async () => {
    const { page } = canvas;
    await page.goto(`${base}/session/s1`);
    await page.locator('[data-testid="canvas-cv"]').click();
    await page.locator('span[data-testid=canvas-download] button').first().click();
    await canvas.shot('1-menu');
    canvas.is('nothing to share', (await page.getByText(/^(공유하기|Share)$/).count()) === 0);
    await page.getByTestId('page-file-pdf').click();
    const at = await frameOf(page);
    await press(page, at, 'pptxCapturePreview');
    await page.waitForTimeout(500);
    await canvas.shot('2-preview');
    await press(page, at, 'pptxExportConfirm');
    canvas.is('the file is a PDF', (await saveAnswer(page)).endsWith('.pdf'));
    writeFileSync(`${out}/canvas-${name}.pdf`, saved);
    const pages = await readPdf(page, saved);
    canvas.is('it is the draft as drawn', pages[0]?.blue > 100 && pages[0].text.includes(words[look.lang].title), pages.map((p) => [p.blue, p.text.slice(0, 40)]));
    await page.locator('span[data-testid=canvas-download] button').first().click();
    await page.getByTestId('page-file-html').click();
    canvas.is('the HTML is saved', (await saveAnswer(page)).endsWith('.html'));
    const { html, answers } = calls.at(-1).arguments;
    canvas.is('the HTML is made for no app', calls.at(-1).app === undefined, calls.at(-1).app);
    canvas.is('the HTML is the draft with what it read', html === draft() && answers.length === 1, answers);
  });
  await canvas.close();
}

// 4. with no format open there is no menu
formats = [];
const closed = await open('closed', '/a/made', { width: 1280, height: 800 }, { lang: 'ko', theme: 'light' });
await closed.step('no menu', async () => {
  await closed.page.locator('iframe').waitFor();
  await closed.page.waitForTimeout(800);
  closed.is('no Share', (await closed.page.getByRole('button', { name: '공유하기', exact: true }).count()) === 0);
});
await closed.close();

await browser.close();
server.closeAllConnections();
server.close();
console.log(`${passed} passed, ${failed} failed (${out})`);
process.exit(failed ? 1 : 0);
