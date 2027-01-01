// The words of an app as the console reads them: in the frame an app really has, on another origin, sandboxed and under the headers of
// /apps-run/. A real browser reads it, because jsdom lays nothing out. Not part of the build. It answers every request itself:
//
//   cd quvi-web/e2e && npm ci && npx playwright install chromium && node page-reader.mjs
//
// CHROMIUM: a browser to use instead of Playwright's.
import { readFileSync } from 'node:fs';
import { chromium } from 'playwright';

const reader = readFileSync(new URL('../src/main/resources/apps-reader/reader.js', import.meta.url), 'utf8');
const CSP = "sandbox allow-scripts; default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'none'; base-uri 'none'; frame-ancestors *";
const page = `<!doctype html><html><head><script src="./_screen/reader.js"></script><style>.off{display:none}.modal{position:fixed;inset:0;background:#fff}.scroll{height:60px;overflow:auto}</style><script src="./app.js"></script></head><body>
<h1>Seminar <span>rounds</span></h1><table><tr><th>Round</th><th>Time</th></tr><tr><td>2</td><td>16:00 <b>today</b></td></tr></table>
<ul class="scroll"><li>one</li><li>two</li><li>three</li><li>four</li><li>five</li><li>six</li><li>seven</li><li>last row</li></ul>
<button aria-pressed="true">All</button><button aria-label="Close"><svg aria-hidden="true"></svg></button>
<label>Search <input value="half a thought"></label><input type="password" aria-label="Password" value="hunter2"><textarea aria-label="Note">my note</textarea><div contenteditable aria-label="Memo">draft words</div><label>Remark <textarea>kept inside</textarea></label>
<select aria-label="Month"><option>Jan</option><option selected>Feb</option></select><label><input type="checkbox" checked>Mine</label>
<p class="off">never drawn</p><svg width="200" height="40"><title>t</title><text x="5" y="20">42%</text></svg><canvas aria-label="Sales by month" width="50" height="20"></canvas><canvas width="50" height="20"></canvas>
<p>See <a href="https://docs.example/guide">the guide</a> first</p><x-part></x-part><div style="height:1200px"></div><p>far below</p></body></html>`;
const app = `window.heard=0; addEventListener('message',function(){window.heard++; document.title='heard';parent.postMessage('heard','*');}); customElements.define('x-part', class extends HTMLElement{connectedCallback(){this.attachShadow({mode:'open'}).innerHTML='<p>in the shadow</p>';}});`;
const b = await chromium.launch(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM, args: ['--no-sandbox'] } : {});
const p = await b.newPage({ viewport: { width: 900, height: 700 } });
await p.route('**/*', (r) => {
  const u = r.request().url(), h = { 'Content-Security-Policy': CSP, 'Access-Control-Allow-Origin': '*' };
  if (u.endsWith('reader.js')) return r.fulfill({ contentType: 'text/javascript', headers: h, body: reader });
  if (u.endsWith('app.js')) return r.fulfill({ contentType: 'text/javascript', headers: h, body: app });
  if (u.includes('/apps-run/')) return r.fulfill({ contentType: 'text/html', headers: h, body: page });
  return r.fulfill({ contentType: 'text/html', body: '<!doctype html><body style="margin:0"></body>' });
});
await p.goto('http://console.test/');
const open = (host, height = 600) => p.evaluate(([host, height]) => new Promise((done) => {
  document.body.innerHTML = ''; window.heard = 0; onmessage = (e) => { if (e.data === 'heard') window.heard++; };
  const f = document.createElement('iframe'); f.setAttribute('sandbox', 'allow-scripts'); f.style.cssText = `width:800px;height:${height}px;border:0`;
  f.src = `http://apps.test/apps-run/h/index.html?read=1#host=${encodeURIComponent(host)}&nonce=n`; f.onload = done; document.body.append(f);
}), [host, height]);
const ask = () => p.evaluate(() => new Promise((done) => {
  const f = document.querySelector('iframe'), at = f.getBoundingClientRect(), c = new MessageChannel(); const t = setTimeout(() => done('silent'), 3000);
  c.port1.onmessage = (e) => { clearTimeout(t); done(e.data); };
  f.contentWindow.postMessage({ type: 'quring-read-page', seen: { left: -at.left, top: -at.top, right: innerWidth - at.left, bottom: innerHeight - at.top } }, '*', [c.port2]);
}));
let bad = 0; const is = (what, ok, got = '') => { if (!ok) bad++; console.log(ok ? 'ok  ' : 'FAIL', what, ok ? '' : JSON.stringify(got)); };
await open('http://console.test');
const got = await ask(); 
const line = (text) => got.lines.find((l) => l[0].includes(text)); const all = JSON.stringify(got);
is('a heading in one line', line('# Seminar rounds')?.[1] === 1); is('a row in one line', !!line('2 | 16:00 today')); is('typed words stay', !/half a thought|hunter2|my note|draft words|kept inside/.test(all) && !!line('[Remark, filled in]'), all);
is('hidden is not told', !all.includes('never drawn')); is('scrolled away in a list', line('last row')?.[1] === 0, line('last row')); is('below the fold', line('far below')?.[1] === 0);
is('picked', !!line('All (picked)')); is('named by its label', !!line('Close')); is('chosen', !!line('Month: Feb')); is('drawing', !!line('Sales by month') && !!line('cannot be read')); is('where a link leads', !!line('See the guide <https://docs.example/guide> first')); is('svg text', !!line('42%')); is('shadow', line('in the shadow')?.[1] === 1, line('in the shadow'));
is('the app heard nothing', await p.evaluate(() => window.heard) === 0);
await open('http://console.test', 1900); const tall = await ask(); is('outside the window of the console', tall.lines.find((l) => l[0] === 'far below')[1] === 0);
await p.evaluate(() => scrollTo(0, 5000)); const low = await ask(); is('once scrolled to', low.lines.find((l) => l[0] === 'far below')[1] === 1 && low.lines[0][1] === 0, low.lines);
await open('http://console.test'); await p.frames().find((f) => f.url().includes('apps-run')).evaluate(() => { const m = document.createElement('div'); m.className = 'modal'; m.innerHTML = '<p>Really?</p>'; document.body.append(m); });
const under = await ask(); is('under a dialog', under.lines.find((l) => l[0] === 'Really?')[1] === 1 && under.lines[0][1] === 0, under.lines);
await p.frames().find((f) => f.url().includes('apps-run')).evaluate(() => { document.body.innerHTML = '<table>' + Array.from({ length: 5000 }, (_, i) => `<tr><td>${i}</td><td>row of a long table</td><td>12,000</td></tr>`).join('') + '</table>'; });
const t0 = Date.now(); const big = await ask(); console.log('5000 rows:', Date.now() - t0, 'ms', big.lines?.length, 'lines'); is('a long table within the wait of the console', big !== 'silent' && Date.now() - t0 < 3000);
await open('http://someone.test'); is('a page that is not its host', await ask() === 'silent');
await b.close(); console.log(bad ? `${bad} FAILED` : 'all passed'); process.exit(bad ? 1 : 0);
