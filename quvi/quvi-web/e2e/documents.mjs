// Any file someone attached, an answer made or a room received opens beside the conversation without a download — a PDF page by
// page, a Hangul document the same way, a workbook sheet by sheet, Markdown, CSV and text as they read, a page shut in a frame, a video or sound played — and one that cannot be shown says
// why and offers the download, which stands in one place for all. A real browser runs
// pdf.js and the workers under the console's own Content-Security-Policy, which jsdom does neither. Not part of the build.
// Serves the built screen with a stand-in agent of its own:
//
//   cd quvi-web/frontend && npm ci && npm run build
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && OUT=/tmp/documents npm run documents
//
// DIST: another built screen to measure. CHROMIUM: a browser to use instead of Playwright's.
import { mkdirSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const dist = process.env.DIST ?? fileURLToPath(new URL('../frontend/dist', import.meta.url));
const out = process.env.OUT ?? '/tmp/quring-web-documents';
mkdirSync(out, { recursive: true });
// ConsoleCspFilter's, so an address the policy refuses fails here too.
const CSP = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' blob: data: https:; media-src 'self' blob:; font-src 'self' data:;"
  + " connect-src 'self'; frame-ancestors 'none'; frame-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'";

// ---- the documents
const PAGES = 30;
/**
 * Hangul in a font the file only names: pdf.js has to fetch the character map for it, the way old Korean PDFs are made. The
 * file also carries a script to run on opening and a link over the whole first page.
 */
function pdf(pages, said = (n) => `분기 보고서 ${n}쪽`) {
  const hex = (text) => [...text].map((c) => c.charCodeAt(0).toString(16).padStart(4, '0')).join('');
  const objects = [
    '<< /Type /Catalog /Pages 2 0 R /OpenAction << /S /JavaScript /JS (app.alert\\(1\\)) >> >>',
    `<< /Type /Pages /Count ${pages} /Kids [${Array.from({ length: pages }, (_, i) => `${6 + i * 2} 0 R`).join(' ')}] >>`,
    '<< /Type /Font /Subtype /Type0 /BaseFont /HYSMyeongJo-Medium /Encoding /UniKS-UCS2-H /DescendantFonts [4 0 R] >>',
    '<< /Type /Font /Subtype /CIDFontType0 /BaseFont /HYSMyeongJo-Medium /CIDSystemInfo << /Registry (Adobe) /Ordering (Korea1) /Supplement 1 >> /FontDescriptor 5 0 R /DW 1000 >>',
    '<< /Type /FontDescriptor /FontName /HYSMyeongJo-Medium /Flags 6 /FontBBox [0 -120 1000 880] /ItalicAngle 0 /Ascent 880 /Descent -120 /CapHeight 700 /StemV 80 >>',
  ];
  for (let i = 0; i < pages; i++) {
    // The Latin line names a font no file is shipped for.
    const drawing = `BT /F 28 Tf 60 740 Td <${hex(said(i + 1))}> Tj ET BT /L 28 Tf 60 360 Td (Quarterly report) Tj ET 0.15 0.4 0.9 rg 60 420 200 260 re f`;
    objects.push(`<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F 3 0 R /L << /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Oblique >> >> >> /Contents ${7 + i * 2} 0 R`
      + `${i === 0 ? ' /Annots [<< /Type /Annot /Subtype /Link /Rect [0 0 595 842] /A << /S /URI /URI (https://example.invalid/) >> >>]' : ''} >>`,
    `<< /Length ${drawing.length} >>\nstream\n${drawing}\nendstream`);
  }
  let text = '%PDF-1.4\n';
  const at = objects.map((o, i) => { const start = text.length; text += `${i + 1} 0 obj\n${o}\nendobj\n`; return start; });
  const xref = text.length;
  text += `xref\n0 ${at.length + 1}\n0000000000 65535 f \n${at.map((n) => `${String(n).padStart(10, '0')} 00000 n \n`).join('')}`
    + `trailer << /Size ${at.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF`;
  return Buffer.from(text, 'latin1');
}
const REPORT = pdf(PAGES);
// The version before: page 2 said something else, and page 20 had words that are gone.
const REPORT_BEFORE = pdf(PAGES, (n) => (n === 2 ? '연간 보고서 2쪽' : n === 20 ? '분기 보고서 초안 20쪽' : `분기 보고서 ${n}쪽`));

/** Hangul documents made here, so none of somebody's is kept in this repository. */
const HANGUL_PAGES = 12;
async function hangul() {
  const library = new URL('../frontend/node_modules/@rhwp/core/', import.meta.url);
  const { default: init, HwpDocument } = await import(new URL('rhwp.js', library));
  globalThis.measureTextWidth = (font, text) => text.length * Number(/([\d.]+)px/.exec(font)?.[1] ?? 10);
  await init({ module_or_path: readFileSync(new URL('rhwp_bg.wasm', library)) });
  const doc = HwpDocument.createEmpty();
  doc.createBlankDocument();
  for (let n = HANGUL_PAGES; n > 0; n--) {
    doc.insertText(0, 0, 0, `한글 문서 ${n}쪽 <img src=x onerror=alert(1)>`);
    if (n > 1) doc.insertPageBreak(0, 0, 0);
  }
  const made = JSON.parse(doc.createTable(0, 0, 0, 3, 3));
  doc.insertTextInCell(0, made.paraIdx, made.controlIdx, 0, 0, 0, '지역별 접수');
  return { hwp: Buffer.from(doc.exportHwp()), hwpx: Buffer.from(doc.exportHwpx()), locked: Buffer.from(doc.exportHwpWithPassword('secret')) };
}
const HANGUL = await hangul();
// As the agent answers for a workbook: what is a default is left out.
const BOOK = {
  kind: 'sheets',
  styles: [{ bold: true, align: 'center', fill: '#ffff00' }, { align: 'right' }],
  sheets: [
    {
      name: '요약', columns: [{ width: 14 }, { at: 1, width: 12 }, { at: 2, hidden: true }, { at: 3, width: 24 }], merges: [[1, 0, 1, 4]], drawings: true,
      rows: [{ n: 1, cells: [{ text: '지역별 실적', style: 0 }] }, { n: 3, cells: [{ text: '서울' }, { at: 1, text: '1,204,000', style: 1 }, { at: 2, text: '숨긴 열' }, { at: 3, text: '신규 거래처' }] }],
    },
    { name: '상세 내역', more: true, rows: Array.from({ length: 1000 }, (_, i) => ({ n: i + 1, cells: Array.from({ length: 12 }, (_, c) => ({ at: c, text: `${i + 1}-${c}` })) })) },
  ],
};
const BOOK_BEFORE = { ...BOOK, sheets: [{ ...BOOK.sheets[0], rows: [BOOK.sheets[0].rows[0], { n: 3, cells: [{ text: '서울' }, { at: 1, text: '980,000', style: 1 }, { at: 3, text: '신규 거래처' }] }, { n: 4, cells: [{ text: '부산' }, { at: 1, text: '10' }] }] }, BOOK.sheets[1]] };
const EARLIER = { 'outputs/earlier versions/발표자료 (1).pptx': REPORT_BEFORE, 'outputs/earlier versions/실적 (3).xlsx': BOOK_BEFORE, 'outputs/earlier versions/결산 (1).pdf': Buffer.from('%PDF-1.4 nothing here') };
const refusal = (status, code, details) => ({ status, body: { code, message: code, details } });
const PREVIEWS = {
  'outputs/묶음.zip': { kind: 'archive', entries: [{ name: '보고/매출.xlsx', size: 2048 }], files: 1, locked: false },
  '보고서.docx': REPORT, 'outputs/발표자료.pptx': REPORT, 'outputs/결산.pdf': REPORT, '계약서.pdf': REPORT, 'outputs/실적.xlsx': BOOK,
  '글만.docx': { kind: 'text', text: '변환기가 없는 서버에서는 글만 보입니다.' }, '암호.docx': refusal(422, 'preview.locked'),
  '깨진.pdf': Buffer.from('%PDF-1.4 nothing here'), '큰.pptx': refusal(413, 'preview.tooLarge', { maxBytes: 20971520 }),
};
/** Half a second of a tone, long enough to have a length to show. */
function tone() {
  const rate = 8000;
  const samples = rate / 2;
  const wav = Buffer.alloc(44 + samples, 128);
  wav.write('RIFF', 0); wav.writeUInt32LE(36 + samples, 4); wav.write('WAVEfmt ', 8); wav.writeUInt32LE(16, 16); wav.writeUInt16LE(1, 20); wav.writeUInt16LE(1, 22);
  wav.writeUInt32LE(rate, 24); wav.writeUInt32LE(rate, 28); wav.writeUInt16LE(1, 32); wav.writeUInt16LE(8, 34); wav.write('data', 36); wav.writeUInt32LE(samples, 40);
  for (let i = 0; i < samples; i++) wav[44 + i] = 128 + Math.round(60 * Math.sin((i * 2 * Math.PI * 440) / rate));
  return wav;
}
/** A video the browser under test records itself, so it is in a format that browser plays. */
async function recorded(browser) {
  const page = await browser.newPage();
  const made = await page.evaluate(async () => {
    const canvas = document.createElement('canvas');
    canvas.width = 320;
    canvas.height = 180;
    const c = canvas.getContext('2d');
    const recorder = new MediaRecorder(canvas.captureStream(10), { mimeType: 'video/webm' });
    const parts = [];
    recorder.ondataavailable = (e) => parts.push(e.data);
    const ended = new Promise((done) => { recorder.onstop = done; });
    recorder.start();
    for (let i = 0; i < 8; i++) {
      c.fillStyle = i % 2 ? '#1a4fd0' : '#d04f1a';
      c.fillRect(0, 0, 320, 180);
      await new Promise((next) => { setTimeout(next, 100); });
    }
    recorder.stop();
    await ended;
    return Array.from(new Uint8Array(await new Blob(parts).arrayBuffer()));
  });
  await page.close();
  return Buffer.from(made);
}
// Files the screen reads as they are.
const HOSTILE = `<!doctype html><meta charset="utf-8"><h1>받은 페이지</h1><p id="said">스크립트가 돌지 않았습니다</p><script>
  const tried = [];
  try { parent.document.title = 'taken'; tried.push('DOM 열림'); } catch { tried.push('DOM 막힘'); }
  try { localStorage.length; tried.push('저장소 열림'); } catch { tried.push('저장소 막힘'); }
  fetch('/api/me').then(() => tried.push('네트워크 열림'), () => tried.push('네트워크 막힘')).then(() => { document.getElementById('said').textContent = tried.join(' · '); });
</script>`;
const PLAIN = {
  'outputs/정리.md': '# 12월 정리\n\n매출은 **1,204,000원**입니다.\n\n| 지역 | 매출 |\n|---|---|\n| 서울 | 1,204 |\n| 부산 | 873 |\n\n![그림](https://outside.example/x.png)\n\n```js\nconst a = 1;\n```\n',
  // As Excel saves it on a Korean PC: EUC-KR.
  'outputs/매출.csv': Buffer.concat([Buffer.from([0xc1, 0xf6, 0xbf, 0xaa]), Buffer.from(',a,"b,1"\r\n'), ...Array.from({ length: 1200 }, (_, i) => Buffer.from(`r${i},${i * 7},"x ${i}"\r\n`))]),
  '서버.log': Buffer.from(Array.from({ length: 40000 }, (_, i) => `2026-12-26 10:00:00 INFO request ${i} done`).join('\n')),
  'config.json': '{\n  "name": "report",\n  "rows": 12\n}\n',
  '깨진한글.hwp': Buffer.from([0xd0, 0xcf, 0x11, 0xe0, 0, 0]),
  '공문.hwp': HANGUL.hwp, 'outputs/서식.hwpx': HANGUL.hwpx, '암호한글.hwp': HANGUL.locked,
  '받은.html': HOSTILE, 'outputs/영상.webm': Buffer.alloc(0), 'outputs/녹음.wav': tone(), 'outputs/가짜.mp4': 'not a video',
};
const NAMES = [...Object.keys(PREVIEWS), ...Object.keys(PLAIN)];
const frames = new Map();
// SessionController's CANVAS_POLICY.
const FRAME_CSP = "sandbox allow-scripts; default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:; font-src data:; connect-src 'none'; form-action 'none'; base-uri 'none'; frame-ancestors 'self'";
// ConfinedWorkers.POLICY.
const WORKER_CSP = "sandbox allow-scripts; default-src 'none'; script-src 'wasm-unsafe-eval'";
const handFrame = (html) => { const token = `t${frames.size}`; frames.set(token, html); return { path: `/api/canvas-frames/${token}` }; };
const SENT = NAMES.filter((n) => !n.startsWith('outputs/'));

// ---- the stand-in agent
const now = Date.now();
const plain = (name) => name.replace('outputs/', '');
const room = {
  id: 'group', kind: 'group', name: 'group', updatedAt: now, unread: 0, canWrite: true, canInvite: false, canLeave: true, agentsRead: true,
  canChangeAgentAccess: false, people: [{ id: 'user1', name: 'user1' }, { id: 'user2', name: 'user2' }],
};
const messages = [{
  id: 'm1', type: 'message', authorId: 'user2', authorName: 'user2', text: 'received', at: now - 2000,
  files: NAMES.map((name, i) => ({ id: `f${i}`, name: plain(name), size: 1000 })),
}];
const events = [
  { type: 'workflow.started', workflowId: 'w1' },
  { type: 'message.completed', workflowId: 'w1', message: { type: 'userMessage', id: 'u1', text: '이 문서들을 봐 줘', at: now, attachments: SENT.map((name) => ({ name, size: 1000 })) } },
  ...NAMES.filter((n) => n.startsWith('outputs/')).map((name, i) => ({ type: 'node.completed', workflowId: 'w1', node: { type: 'file', id: `made${i}`, name, size: 1000 } })),
  { type: 'message.completed', workflowId: 'w1', message: { type: 'agentMessage', id: 'a1', phase: 'final', text: '정리했습니다.', at: now } },
  { type: 'workflow.completed', workflowId: 'w1', status: 'completed' },
  { type: 'session.updated', state: 'idle' },
];
const answers = {
  '/api/ws/config': { transport: 'sse' },
  '/api/auth/token': { accessToken: 't', expiresIn: 3600 },
  '/api/me': { id: 'user1', name: 'user1', roles: ['USER'], universeIds: [1], defaultUniverseId: 1 },
  '/api/settings': { settings: {}, applied: { language: 'ko', theme: 'light', timeDisplay: 'absolute', clock: '24h', defaultChat: 'off' } },
  '/api/auth/account': { loginId: 'user1', name: 'user1', adminActions: [] },
  '/api/apps/host': { origin: '' },
  '/api/app-stars': {},
  '/api/sessions': { items: [{ id: 's1', title: '문서', state: 'idle', createdAt: now, updatedAt: now }] },
  '/api/sessions/s1': { id: 's1', title: '문서', state: 'idle', createdAt: now, updatedAt: now, members: [] },
  '/api/sessions/s1/files': { items: [...SENT.map((name) => ({ name, size: 1000, attached: true })), ...Object.keys(EARLIER).map((name) => ({ name, size: 1000 }))] },
  '/api/sessions/to-check': { items: [], count: 0 },
  '/api/capabilities': { features: { attachments: true, imageInput: true } },
  '/api/rooms': { rooms: [{ ...room, people: 2 }] },
  '/api/rooms/group': room,
  '/api/rooms/group/messages': { messages },
};
const TYPES = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2' };

const server = createServer((req, res) => {
  const url = new URL(req.url, 'http://x');
  const path = decodeURIComponent(url.pathname);
  const send = (status, type, body) => { res.writeHead(status, { 'Content-Type': type, 'Content-Security-Policy': CSP, 'X-Content-Type-Options': 'nosniff' }); res.end(body); };
  const json = (body, status = 200) => send(status, 'application/json', JSON.stringify(body));
  if (answers[path]) return json(answers[path]);
  if (path.endsWith('/stream')) {
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write(': open\n\n');
    if (path === '/api/sessions/s1/stream') events.forEach((e, i) => res.write(`id: ${i + 1}\ndata: ${JSON.stringify({ seq: i + 1, ...e })}\n\n`));
    return undefined;
  }
  const inRoom = /^\/api\/rooms\/group\/files\/f(\d+)\/preview$/.exec(path);
  const name = inRoom ? NAMES[Number(inRoom[1])] : path === '/api/sessions/s1/files/preview' ? url.searchParams.get('name') : undefined;
  if (name !== undefined) {
    if (req.headers.authorization !== 'Bearer t') return json({ code: 'auth.required' }, 401);
    const shown = PREVIEWS[name] ?? EARLIER[name];
    if (shown === undefined) return json({ code: 'file.notFound' }, 404);
    if (Buffer.isBuffer(shown)) return send(200, 'application/pdf', shown);
    return shown.status ? json(shown.body, shown.status) : json(shown);
  }
  const framed = /^\/api\/canvas-frames\/(t\d+)$/.exec(path);
  if (framed) {
    const html = frames.get(framed[1]);
    frames.set(framed[1], undefined);
    if (html === undefined) return json({ code: 'canvas.notFound' }, 404);
    res.writeHead(200, { 'Content-Type': 'text/html;charset=UTF-8', 'Content-Security-Policy': FRAME_CSP });
    return res.end(html);
  }
  if (path === '/api/sessions/s1/canvas-frames') {
    const parts = [];
    req.on('data', (d) => parts.push(d)).on('end', () => json(handFrame(Buffer.concat(parts).toString())));
    return undefined;
  }
  const roomFrame = /^\/api\/rooms\/group\/files\/f(\d+)\/frame$/.exec(path);
  if (roomFrame) return json(handFrame(PLAIN[NAMES[Number(roomFrame[1])]]));
  const roomFile = /^\/api\/rooms\/group\/files\/f(\d+)$/.exec(path);
  const whole = roomFile ? NAMES[Number(roomFile[1])] : path === '/api/sessions/s1/files/content' ? url.searchParams.get('name') : undefined;
  if (path === '/api/sessions/s1/files/page') return send(200, 'text/html; charset=utf-8', PLAIN[url.searchParams.get('name')]);
  if (PLAIN[whole] !== undefined) return send(200, 'application/octet-stream', PLAIN[whole]);
  if (path === '/api/sessions/s1/files/content' || /^\/api\/rooms\/group\/files\/f\d+$/.test(path)) return send(200, 'application/octet-stream', 'x');
  if (path.startsWith('/api/')) return json({ items: [] });
  const asset = join(dist, normalize(path));
  if (extname(path) && asset.startsWith(dist) && statSync(asset, { throwIfNoEntry: false })?.isFile()) {
    if (path.startsWith('/workers/')) {
      res.writeHead(200, { 'Content-Type': 'text/javascript', 'Content-Security-Policy': WORKER_CSP, 'X-Content-Type-Options': 'nosniff' });
      return res.end(readFileSync(asset));
    }
    return send(200, TYPES[extname(path)] ?? 'application/octet-stream', readFileSync(asset));
  }
  return send(200, 'text/html; charset=utf-8', readFileSync(join(dist, 'index.html')));
});
await new Promise((ready) => { server.listen(0, '127.0.0.1', ready); });
const base = `http://127.0.0.1:${server.address().port}`;

// ---- the checks
const failures = [];
let passed = 0;
const check = (name, ok, detail) => {
  if (ok) passed++;
  else { failures.push(name); console.log(`FAIL  ${name}  ${JSON.stringify(detail ?? null)}`); }
};
const browser = await chromium.launch(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM, args: ['--no-sandbox'] } : {});
PLAIN['outputs/영상.webm'] = await recorded(browser);

/** How many of a page's pixels are drawn on — 0 when the page is blank. */
const inked = (canvas, [width, height] = [60, 80]) => {
  const small = document.createElement('canvas');
  small.width = width;
  small.height = height;
  const c = small.getContext('2d');
  c.drawImage(canvas, 0, 0, width, height);
  const data = c.getImageData(0, 0, width, height).data;
  let n = 0;
  for (let i = 0; i < data.length; i += 4) if (data[i + 3] > 0 && data[i] < 200) n++;
  return n;
};

async function look(width, height, place) {
  const name = `${width}x${height} ${place}`;
  const phone = width < 768;
  const context = await browser.newContext({ viewport: { width, height }, isMobile: phone, hasTouch: phone });
  context.setDefaultTimeout(15000);
  const page = await context.newPage();
  const refused = [];
  const outside = [];
  let downloads = 0;
  page.on('console', (m) => { if (/Content Security Policy/i.test(m.text())) refused.push(m.text().slice(0, 200)); });
  page.on('request', (r) => { if (!r.url().startsWith(base) && !/^(blob|data):/.test(r.url())) outside.push(r.url()); });
  page.on('download', () => { downloads++; });
  const shot = (step) => page.screenshot({ path: `${out}/${width}-${place}-${step}.png` });
  const inRoom = place === 'room';
  const press = (file) => (inRoom || file.startsWith('outputs/') ? page.locator('.result-box', { hasText: plain(file) })
    : page.locator('.attachment-chip--button', { hasText: file })).first();
  const close = () => page.locator(inRoom ? '[data-testid=room-page] .cv-turn-head button >> nth=1' : '#workspaceCloseBtn').click();
  const panel = page.locator(inRoom ? '[data-testid=room-page]' : '[data-testid=canvas-view].active');
  const closeTab = async (file) => {
    const tab = page.locator(`[data-testid=canvas-tab][title="${file}"]`);
    await tab.click();
    await tab.getByTestId('canvas-tab-close').click();
  };
  const open = async (file) => {
    // On a phone the open document covers the conversation.
    if (phone && await panel.isVisible().catch(() => false)) await close();
    await press(file).click();
    // The conversation and the document slide past each other on a phone.
    if (phone) await page.evaluate(() => Promise.all(document.getAnimations().filter((a) => a.effect.getComputedTiming().endTime !== Infinity).map((a) => a.finished.catch(() => undefined))));
  };
  try {
    await page.goto(inRoom ? `${base}/messages/group` : `${base}/session/s1`);
    await page.getByText(inRoom ? 'received' : '정리했습니다.').first().waitFor();

    for (const file of ['보고서.docx', 'outputs/발표자료.pptx', '계약서.pdf']) {
      await open(file);
      const canvas = panel.locator('[data-page="1"] canvas');
      await canvas.waitFor();
      check(`${name}: ${file} is drawn`, await canvas.evaluate(inked) > 100);
      check(`${name}: the words of ${file} can be selected`, (await panel.locator('[data-page="1"] .document-page__words').textContent()).includes('분기 보고서'));
      check(`${name}: ${file} says how long it is`, (await panel.getByTestId('document-page').textContent()) === `1 / ${PAGES}쪽`);
      const fits = await panel.locator('.document-pages').evaluate((el) => ({ over: el.scrollWidth - el.clientWidth, wide: document.documentElement.scrollWidth - innerWidth }));
      check(`${name}: a page of ${file} fits the width`, fits.over <= 0 && fits.wide <= 0, fits);
      await shot(plain(file));
    }
    const drawnPages = await panel.locator('.document-page canvas').count();
    check(`${name}: only the pages near the screen are drawn`, drawnPages < 8, drawnPages);
    await panel.locator('.document-pages').evaluate((el) => { el.scrollTop = el.scrollHeight; });
    await panel.locator(`[data-page="${PAGES}"] canvas`).waitFor();
    check(`${name}: the last page is reached`, (await panel.getByTestId('document-page').textContent()) === `${PAGES} / ${PAGES}쪽`);
    await panel.locator('[data-page="1"] canvas').waitFor({ state: 'detached' });
    await panel.getByRole('button', { name: '크게' }).click();
    await page.waitForTimeout(300);
    check(`${name}: zooming keeps the place`, (await panel.getByTestId('document-page').textContent()).startsWith(`${PAGES} /`), await panel.getByTestId('document-page').textContent());
    check(`${name}: a link of the document leads nowhere`, await panel.locator('a').count() === 0);

    if (!inRoom) {
      await open('outputs/발표자료.pptx');
      await page.getByTestId('canvas-changes').click();
      const bar = panel.getByTestId('document-changes');
      const atPlace = (locator) => locator.evaluate((el) => {
        const spot = el.getBoundingClientRect();
        const area = el.closest('.document-pages, .document-sheet').getBoundingClientRect();
        return spot.width > 4 && spot.height > 4 && spot.top >= area.top && spot.bottom <= area.bottom;
      });
      const first = panel.locator('mark[data-change="0"]');
      await first.waitFor();
      await page.waitForTimeout(300);
      check(`${name}: the changed word is marked and shown`, await first.textContent() === '분기' && await atPlace(first), await first.textContent());
      check(`${name}: the changes are counted`, (await bar.textContent()) === '바뀐 곳 1 / 2', await bar.textContent());
      check(`${name}: going to a change moves nothing around the document`, await page.evaluate(() => [...document.querySelectorAll('*')].every((el) => el.scrollTop === 0 || el.closest('.document-pages') || getComputedStyle(el).overflowY !== 'hidden')));
      await shot('changed-page');
      await bar.getByRole('button', { name: '다음 바뀐 곳' }).click();
      const gone = panel.locator('mark[data-change="1"]');
      await gone.waitFor();
      await page.waitForTimeout(400);
      check(`${name}: where words were removed far away is shown`, await atPlace(gone) && (await gone.getAttribute('title')).includes('초안'), await gone.getAttribute('title'));
      await shot('changed-gone');
      const fitsBar = await panel.evaluate(() => document.documentElement.scrollWidth - innerWidth);
      check(`${name}: the changes fit the width`, fitsBar <= 0, fitsBar);
      await open('outputs/실적.xlsx');
      check(`${name}: another file opens without marks`, await bar.count() === 0);
      await page.getByTestId('canvas-changes').click();
      const cell = panel.locator('.document-grid__changed');
      await cell.waitFor();
      check(`${name}: the changed cell is marked, the removed row said`, await cell.textContent() === '1,204,000' && (await bar.textContent()) === '바뀐 곳 1 / 1 · 지운 행 1개: 「부산 · 10」' && (await cell.getAttribute('title')) === '앞 판: 980,000' && await atPlace(cell), await bar.textContent());
      await shot('changed-sheet');
      await open('outputs/결산.pdf');
      await page.getByTestId('canvas-changes').click();
      await panel.getByText('앞 판을 읽지 못해 비교할 수 없습니다.').waitFor();
      await panel.locator('[data-page="1"] canvas').waitFor();
      check(`${name}: an earlier version that cannot be opened is said over the file`, await bar.count() === 0);
      await shot('changed-unread');
    }

    for (const file of ['공문.hwp', 'outputs/서식.hwpx']) {
      await open(file);
      const drawing = panel.locator('[data-page="1"] img');
      await drawing.waitFor();
      check(`${name}: ${file} is drawn`, await drawing.evaluate(inked, [794, 1123]) > 500);
      check(`${name}: the words of ${file} can be selected, and are words`, (await panel.locator('[data-page="1"] .document-page__words').textContent()).includes('한글 문서 1쪽 <img src=x'));
      check(`${name}: a table of ${file} is on the page`, (await panel.locator('[data-page="1"] .document-page__words').textContent()).includes('지역별 접수'));
      check(`${name}: ${file} says how long it is`, (await panel.getByTestId('document-page').textContent()) === `1 / ${HANGUL_PAGES}쪽`, await panel.getByTestId('document-page').textContent());
      check(`${name}: only the near pages of ${file} are drawn`, await panel.locator('.document-page img').count() < 8);
      await shot(plain(file));
    }
    await panel.locator('.document-pages').evaluate((el) => { el.scrollTop = el.scrollHeight; });
    await panel.locator(`[data-page="${HANGUL_PAGES}"] img`).waitFor();
    const confined = await Promise.all(page.workers().filter((w) => w.url().includes('/workers/')).map((w) => w.evaluate(async () => ({
      origin: self.origin, network: await fetch('/api/me').then(() => 'open', () => 'shut'), storage: (() => { try { return indexedDB.open('x') && 'open'; } catch { return 'shut'; } })(),
    }))));
    check(`${name}: what reads a Hangul document reaches nothing`, confined.length === (inRoom ? 1 : 2) && confined.every((c) => c.origin === 'null' && c.network === 'shut' && c.storage === 'shut'), confined);

    // The Canvas keeps the file with its tab.
    if (!inRoom) for (const file of ['공문.hwp', 'outputs/서식.hwpx']) await closeTab(file);
    await open('outputs/실적.xlsx');
    await page.waitForTimeout(200);
    check(`${name}: a Hangul document left behind is let go`, page.workers().filter((w) => w.url().includes('/workers/')).length === 0);
    await panel.getByText('지역별 실적').waitFor();
    check(`${name}: a merged cell spans what is shown`, await panel.locator('td', { hasText: '지역별 실적' }).getAttribute('colspan') === '3');
    check(`${name}: a hidden column stays hidden`, await panel.getByText('숨긴 열').count() === 0);
    await shot('sheet-1');
    await panel.getByRole('tab', { name: '상세 내역' }).click();
    await panel.locator('td', { hasText: /^1000-0$/ }).waitFor({ state: 'attached' });
    check(`${name}: a sheet cut short says so`, (await panel.getByTestId('document-note').textContent()).includes('앞부분만'));
    await panel.locator('.document-sheet').evaluate((el) => { el.scrollTo(300, 3000); });
    const heads = await panel.locator('.document-sheet').evaluate((el) => {
      const box = el.getBoundingClientRect();
      return { top: el.querySelector('thead th:nth-child(5)').getBoundingClientRect().top - box.top, left: el.querySelector('tbody tr:nth-child(200) th').getBoundingClientRect().left - box.left };
    });
    check(`${name}: row and column names stay in sight`, Math.abs(heads.top) < 2 && Math.abs(heads.left) < 2, heads);
    await shot('sheet-2');

    await open('글만.docx');
    await panel.getByTestId('document-text').waitFor();
    for (const [file, why] of [['암호.docx', '암호가 걸린'], ['암호한글.hwp', '암호가 걸린'], ['깨진한글.hwp', '깨졌거나'], ['깨진.pdf', '깨졌거나'], ['큰.pptx', '20.0 MB']]) {
      await open(file);
      const said = panel.getByTestId('document-refused');
      await said.getByText(why).waitFor();
      await shot(file);
    }
    const save = page.locator(inRoom ? '[data-testid=room-page] .cv-turn-head button >> nth=0' : '[data-testid=canvas-download]');
    const places = [];
    const showsWell = async (file, view, words) => {
      await open(file);
      await panel.getByTestId(view).filter({ hasText: words }).first().waitFor();
      const box = await save.boundingBox();
      places.push(`${Math.round(box.x)},${Math.round(box.y)}`);
      check(`${name}: the download of ${file} is on the screen`, box.x >= 0 && box.x + box.width <= width && box.y >= 0 && box.y < 120, box);
      check(`${name}: ${file} does not widen the page`, await page.evaluate(() => document.documentElement.scrollWidth - innerWidth) <= 0);
      await shot(plain(file));
    };
    await showsWell('outputs/정리.md', 'document-markdown', '12월 정리');
    await panel.locator('.document-markdown table').waitFor();
    check(`${name}: Markdown names a picture instead of fetching it`, await panel.locator('.document-markdown img').count() === 0);
    await shot('markdown-drawn');
    await showsWell('outputs/매출.csv', 'document-sheets', '지역');
    check(`${name}: a long CSV says it is the first part`, (await panel.getByTestId('document-note').textContent()).includes('앞부분만'));
    check(`${name}: a separator inside quotes is a value`, await panel.locator('td', { hasText: /^b,1$/ }).count() === 1);
    await showsWell('서버.log', 'document-plain', 'request 0 done');
    check(`${name}: a long log says it is the first part`, (await panel.getByTestId('document-note').textContent()).includes('앞부분만'));
    await showsWell('config.json', 'document-plain', '"rows": 12');
    await showsWell('outputs/묶음.zip', 'document-archive', '매출.xlsx');
    await showsWell('공문.hwp', 'document-pages', '한글 문서 1쪽');
    for (const [file, player] of [['outputs/영상.webm', 'video'], ['outputs/녹음.wav', 'audio']]) {
      await showsWell(file, 'document-media', '');
      const played = await panel.locator(player).evaluate(async (el) => {
        const waited = el.paused;
        el.muted = true;
        await el.play();
        await new Promise((moved) => { el.ontimeupdate = () => { if (el.currentTime > 0) moved(); }; });
        const box = el.getBoundingClientRect();
        const room = el.parentElement.getBoundingClientRect();
        return { waited, inside: box.left >= room.left && box.right <= room.right && box.top >= room.top && box.bottom <= room.bottom, at: el.currentTime };
      });
      check(`${name}: ${file} plays when asked, inside its place`, played.waited && played.inside && played.at > 0, played);
    }
    await showsWell('outputs/가짜.mp4', 'document-refused', '재생하지 못하는');
    await open('받은.html');
    const inner = page.frameLocator('[data-testid=document-frame]').locator('#said');
    await inner.filter({ hasText: '네트워크' }).waitFor();
    check(`${name}: an attached page reaches nothing`, await inner.textContent() === 'DOM 막힘 · 저장소 막힘 · 네트워크 막힘', await inner.textContent());
    await shot('받은.html');
    // The page's own refused request is the policy at work.
    for (let i = refused.length - 1; i >= 0; i--) if (/connect-src|\/api\/me/.test(refused[i])) refused.splice(i, 1);
    check(`${name}: the download stands in one place for every file`, new Set(places).size === 1, places);
    check(`${name}: looking downloaded nothing`, downloads === 0, downloads);
    if (phone) await close();
    await press('outputs/묶음.zip').click();
    const [got] = await Promise.all([page.waitForEvent('download'), save.click()]);
    check(`${name}: two presses download a file`, got.suggestedFilename() === '묶음.zip', got.suggestedFilename());
    downloads = 0;
    await open('큰.pptx');
    await panel.getByTestId('document-refused').getByText('20.0 MB').waitFor();
    await Promise.all([page.waitForEvent('download'), panel.getByTestId('document-refused').getByRole('button').click()]);
    check(`${name}: the page policy refused nothing`, refused.length === 0, refused);
    check(`${name}: nothing outside was asked`, outside.length === 0, outside);
  } catch (e) {
    check(`${name}: ran to its end`, false, String(e.message).slice(0, 400));
    await shot('failed').catch(() => undefined);
  } finally {
    await context.close();
  }
}

/** What reaches the clipboard. Every page of a browser shares one, so this runs by itself. */
async function copying() {
  const context = await browser.newContext({ viewport: { width: 1280, height: 800 }, permissions: ['clipboard-read', 'clipboard-write'] });
  context.setDefaultTimeout(15000);
  const page = await context.newPage();
  const panel = page.locator('[data-testid=canvas-view].active');
  const clip = () => page.evaluate(() => navigator.clipboard.readText());
  /** Opens a file, chooses all of it from inside and copies it. */
  const takeAll = async (file, spot) => {
    await (file.startsWith('outputs/') ? page.locator('.result-box', { hasText: plain(file) }) : page.locator('.attachment-chip--button', { hasText: file })).first().click();
    await panel.locator(spot).first().click();
    await page.keyboard.press('Control+a');
    await page.keyboard.press('Control+c');
    return clip();
  };
  const copyButton = panel.getByTestId('document-copy').getByRole('button');
  try {
    await page.goto(`${base}/session/s1`);
    await page.getByText('정리했습니다.').first().waitFor();
    const drawn = await takeAll('outputs/정리.md', '.document-markdown p');
    check('copy: choosing all takes the file alone', drawn.startsWith('12월 정리') && drawn.endsWith('const a = 1;'), drawn);
    await copyButton.click();
    check('copy: the button takes Markdown as it is written', await clip() === PLAIN['outputs/정리.md'], await clip());
    await panel.locator('.message-codeblock__copy').click();
    check('copy: a code box in it is copied by itself', await clip() === 'const a = 1;', await clip());
    const table = await takeAll('outputs/실적.xlsx', '.document-grid td');
    check('copy: cells come without the row numbers and column letters', table === '지역별 실적\n서울\t1,204,000\t신규 거래처', table);
    const rows = await page.evaluate(async () => {
      const [item] = await navigator.clipboard.read();
      const page = new DOMParser().parseFromString(await (await item.getType('text/html')).text(), 'text/html');
      return [...page.querySelectorAll('tr')].map((tr) => [...tr.cells].map((c) => c.textContent));
    });
    check('copy: a spreadsheet gets every cell in its place, an empty row too', JSON.stringify(rows) === JSON.stringify([['지역별 실적'], ['', '', ''], ['서울', '1,204,000', '신규 거래처']]), rows);
    await takeAll('서버.log', '.document-text');
    await copyButton.click();
    await page.getByText('보이는 앞부분만 복사했습니다.').waitFor();
    check('copy: a long file gives what is shown, and says so', (await clip()).startsWith('2026-12-26 10:00:00 INFO request 0 done') && !(await clip()).includes('request 39999 '));
    const pages = await takeAll('계약서.pdf', '[data-page="1"] .document-page__words span');
    check('copy: of a long document the pages near the screen are taken, and it says so', pages.startsWith('분기 보고서 1쪽') && !pages.includes(`${PAGES}쪽`) && await page.getByText(`전체 ${PAGES}쪽은`).isVisible(), pages.slice(0, 60));
  } catch (e) {
    check('copy: ran to its end', false, String(e.message).slice(0, 400));
    await page.screenshot({ path: `${out}/copy-failed.png` }).catch(() => undefined);
  } finally {
    await context.close();
  }
}

await Promise.all([[390, 844], [1280, 800]].flatMap(([w, h]) => ['session', 'room'].map((place) => look(w, h, place))));
await copying();
console.log(`${passed} passed, ${failures.length} failed; screenshots in ${out}`);
process.exit(failures.length > 0 ? 1 : 0);
