// 리뷰 agent 가 자기 점검 스크립트에서 쓰는 읽기 전용 브라우저 — GET 이 아닌 요청은 네트워크에서 끊는다.
//   const { open } = require('<skill>/ui_helper.cjs');
//   const { browser, page, BASE } = await open({ w: 1366, h: 643 });          // 폰은 { w: 390, h: 664, mobile: true }
//   await page.goto(BASE + '/admin/suggestions', { waitUntil: 'networkidle' });
//   … 탭 전환, 저장·삭제가 아닌 모달 열기, 빈 목록에 브라우저 안에서만 행 주입 …
//   await page.screenshot({ path: '<ux dir>/shots/extra/<group>_<n>.jpg', type: 'jpeg', quality: 70 });
//   await browser.close();
// 실행은 `python3 <skill>/ui_track.py node <script> --ui-url … --ui-cookies … [--ui-user …]` — 주소와 쿠키 파일 경로를 환경으로 붙인다.
// 로그인은 하지 않는다: 쿠키는 이미 로그인된 세션이고, 이 샌드박스는 로그인 문이나 그 열쇠를 갖지 않는다.
const { chromium } = require('playwright');
const fs = require('fs');
const BASE = (process.env.UI_BASE || '').replace(/\/$/, '');
const LOGIN = /^\/login(\/|$)/;
const SESSION_REFUSED = 'session refused or expired: a page landed on /login';

// quvi_ui_session 이 돌려준 쿠키 목록(또는 그 응답 전체)을 담은 파일 — 쿠키 값은 디스크의 config 에 옮기지 않고 이 파일만 읽는다.
function loadCookies(base = BASE) {
  const f = process.env.UI_COOKIES;
  if (!f) throw new Error('UI_COOKIES is not set — run through ui_track.py … --ui-cookies <file>');
  let j = JSON.parse(fs.readFileSync(f, 'utf8'));
  if (j && !Array.isArray(j)) j = j.cookies;
  if (!Array.isArray(j) || !j.length) throw new Error('the cookies file has no cookies');
  return j.map(c => {
    const o = { name: c.name, value: c.value };
    if (c.domain) Object.assign(o, { domain: c.domain, path: c.path || '/' }); else o.url = base;
    for (const k of ['secure', 'httpOnly']) if (typeof c[k] === 'boolean') o[k] = c[k];
    if (typeof c.expires === 'number' && c.expires > 0) o.expires = c.expires;
    if (c.sameSite) o.sameSite = c.sameSite;
    return o;
  });
}

function onLogin(url) {
  try { return LOGIN.test(new URL(url).pathname); } catch { return false; }
}

async function open({ w = 1366, h = 643, mobile = false } = {}) {
  if (!BASE) throw new Error('UI_BASE is not set — run through ui_track.py … --ui-url <address>');
  const browser = await chromium.launch({ args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'] });
  const ctx = await browser.newContext({ viewport: { width: w, height: h }, locale: 'ko-KR', timezoneId: 'Asia/Seoul',
                                         isMobile: mobile, hasTouch: mobile, deviceScaleFactor: 1 });
  await ctx.addCookies(loadCookies());
  await ctx.route('**/*', r => (r.request().method() === 'GET' ? r.continue() : r.abort()));
  const page = await ctx.newPage();
  // 로그인 화면은 지적거리가 아니라 세션이 끝났다는 뜻이다 — 스크립트가 알아채지 못해도 종료 코드 3 과 이 줄로 남는다
  page.on('framenavigated', f => {
    if (f === page.mainFrame() && onLogin(f.url())) { process.stderr.write(SESSION_REFUSED + '\n'); process.exitCode = 3; }
  });
  return { browser, ctx, page, BASE };
}

module.exports = { open, loadCookies, onLogin, BASE, SESSION_REFUSED };
