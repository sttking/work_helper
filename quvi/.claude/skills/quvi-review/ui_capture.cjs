// 화면 촬영과 측정 — 읽기 전용. GET 이 아닌 요청은 네트워크에서 끊는다. 탭(저장·삭제 같은 말이 없는 것)만 눌러 본다.
// (화면, 뷰포트, 탭)마다 JPEG 한 장과 측정값(스크롤 상자·말줄임·작은 글씨·작은 누름 자리·겹침·화면 밖)을 capture.json 에 남긴다.
// 이것은 판정하지 않는다 — 리뷰 agent 가 스크린샷과 이 값을 보고 판정한다(prompts/ui_review.md).
// 사용: python3 ui_track.py capture … (NODE_PATH·브라우저 경로·쿠키 파일 경로를 거기서 붙인다)
// 이동이 /login 에 닿으면 세션이 거절됐거나 끝난 것이다 — 로그인 화면을 찍지 않고 session-refused.json 을 남기고 멈춘다.
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');
const { loadCookies, onLogin } = require('./ui_helper.cjs');

const cfg = JSON.parse(fs.readFileSync(process.argv[2], 'utf8'));
const OUT = cfg.out;
fs.mkdirSync(path.join(OUT, 'shots'), { recursive: true });
const FREEZE = '*,*::before,*::after{animation:none!important;transition:none!important;caret-color:transparent!important}';
const DANGER = /삭제|delete|remove|저장|save|apply|적용|실행|run|merge|병합|approve|승인|거절|reject|logout|로그아웃|submit|제출|초기화|reset|생성|create|추가|add|import|가져오기|업로드|upload|복원|restore|revert|되돌|닫기|close/i;

function slug(s) { return s.replace(/[^a-z0-9]+/gi, '_').replace(/^_|_$/g, '').slice(0, 60) || 'root'; }

async function metrics(page) {
  return page.evaluate(() => {
    const vw = window.innerWidth, vh = window.innerHeight, de = document.documentElement;
    const sel = el => {
      if (!el || el === document.body) return 'body';
      let s = el.tagName.toLowerCase();
      if (el.id) return s + '#' + el.id;
      if (typeof el.className === 'string' && el.className.trim()) s += '.' + el.className.trim().split(/\s+/).slice(0, 2).join('.');
      return s;
    };
    const rect = el => { const b = el.getBoundingClientRect(); return { x: Math.round(b.left), y: Math.round(b.top), w: Math.round(b.width), h: Math.round(b.height) }; };
    const visible = el => { const cs = getComputedStyle(el); if (cs.display === 'none' || cs.visibility === 'hidden') return false; const b = el.getBoundingClientRect(); return b.width > 0 && b.height > 0; };
    const all = [...document.querySelectorAll('body *')].filter(visible);

    // scroll boxes (vertical)
    const scrollers = [];
    for (const el of all) {
      const cs = getComputedStyle(el);
      if (!/(auto|scroll)/.test(cs.overflowY)) continue;
      const b = el.getBoundingClientRect();
      if (b.height < 20 || b.width < 60) continue;
      const rows = el.querySelectorAll('tbody tr, li, .row, [role=row]').length;
      scrollers.push({ el, sel: sel(el), rect: rect(el), ch: el.clientHeight, sh: el.scrollHeight, cw: el.clientWidth, sw: el.scrollWidth, rows,
                       overflowing: el.scrollHeight > el.clientHeight + 4, hOverflowing: el.scrollWidth > el.clientWidth + 4 });
    }
    for (const s of scrollers) {
      let d = 0, p = s.el.parentElement;
      while (p) { if (scrollers.some(o => o.el === p && o.overflowing)) d++; p = p.parentElement; }
      s.nestDepth = d;
    }
    const main = scrollers.filter(s => s.rect.x < vw && s.rect.y < vh).sort((a, b) => (b.rect.w * b.rect.h) - (a.rect.w * a.rect.h))[0];
    const docScroll = de.scrollHeight > de.clientHeight + 4;

    // fixed / sticky chrome
    let chrome = 0; const chromeEls = [];
    for (const el of all) {
      const cs = getComputedStyle(el);
      if (cs.position !== 'fixed' && cs.position !== 'sticky') continue;
      const b = el.getBoundingClientRect();
      if (b.width < vw * 0.5 || b.height < 8 || b.top > vh) continue;
      chromeEls.push({ sel: sel(el), rect: rect(el), pos: cs.position });
    }

    // truncation
    const trunc = [];
    for (const el of all) {
      const cs = getComputedStyle(el);
      if (cs.textOverflow !== 'ellipsis' && !(cs.webkitLineClamp && cs.webkitLineClamp !== 'none')) continue;
      if (el.scrollWidth > el.clientWidth + 1 || el.scrollHeight > el.clientHeight + 1) {
        const b = el.getBoundingClientRect(); if (b.top > vh || b.bottom < 0) continue;
        trunc.push({ sel: sel(el), rect: rect(el), text: (el.innerText || '').trim().slice(0, 60), hasTitle: !!(el.title || el.closest('[title]') || el.getAttribute('data-tooltip')) });
      }
    }
    // tiny text in viewport
    let tiny = 0; const tinySamples = [];
    for (const el of all) {
      if (el.children.length) continue;
      const t = (el.textContent || '').trim(); if (!t) continue;
      const fs = parseFloat(getComputedStyle(el).fontSize);
      const b = el.getBoundingClientRect(); if (b.top > vh || b.bottom < 0) continue;
      if (fs < 12) { tiny++; if (tinySamples.length < 5) tinySamples.push({ sel: sel(el), fs, text: t.slice(0, 30), rect: rect(el) }); }
    }
    // small tap targets
    const taps = []; let tapSmall = 0;
    for (const el of all) {
      if (!el.matches('button, a[href], [role=button], input[type=checkbox], input[type=radio], select, .btn')) continue;
      const b = el.getBoundingClientRect(); if (b.top > vh || b.bottom < 0) continue;
      if (b.width < 32 || b.height < 32) { tapSmall++; if (taps.length < 6) taps.push({ sel: sel(el), rect: rect(el), text: (el.innerText || el.getAttribute('aria-label') || '').trim().slice(0, 20) }); }
    }
    // overlaps between leaf interactive elements
    const inter = all.filter(el => el.matches('button, a[href], input, select, textarea')).map(el => ({ el, b: el.getBoundingClientRect() })).filter(o => o.b.top < vh && o.b.bottom > 0);
    const overlaps = [];
    for (let i = 0; i < inter.length && overlaps.length < 6; i++) for (let j = i + 1; j < inter.length; j++) {
      const a = inter[i], c = inter[j]; if (a.el.contains(c.el) || c.el.contains(a.el)) continue;
      const ix = Math.min(a.b.right, c.b.right) - Math.max(a.b.left, c.b.left), iy = Math.min(a.b.bottom, c.b.bottom) - Math.max(a.b.top, c.b.top);
      if (ix > 4 && iy > 4) { overlaps.push({ a: sel(a.el), b: sel(c.el), rect: rect(a.el) }); break; }
    }
    // offscreen to the right
    const offscreen = all.filter(el => { const b = el.getBoundingClientRect(); return b.right > vw + 2 && b.left < vw && getComputedStyle(el).position !== 'fixed' && !el.closest('[style*=overflow]'); }).slice(0, 5).map(el => ({ sel: sel(el), rect: rect(el) }));
    // empty states, headings, buttons above fold
    const emptyText = all.filter(el => !el.children.length && /없습니다|없어요|no data|empty|비어|결과가 없|항목이 없/i.test(el.textContent || '')).slice(0, 3).map(el => ({ sel: sel(el), text: el.textContent.trim().slice(0, 60), rect: rect(el) }));
    const buttonsAboveFold = all.filter(el => el.matches('button, .btn, [role=button]') && el.getBoundingClientRect().bottom < vh).length;
    const h1 = (document.querySelector('h1, .page-title, .admin-page__title') || {}).innerText || '';
    const contentTop = main ? main.rect.y : null;
    return {
      vw, vh, title: document.title, h1: h1.trim().slice(0, 80), docScroll, docScrollH: de.scrollHeight,
      main: main ? { sel: main.sel, rect: main.rect, ch: main.ch, sh: main.sh, rows: main.rows, overflowing: main.overflowing, pctOfVh: Math.round(main.ch / vh * 100) } : null,
      scrollers: scrollers.map(({ el, ...s }) => s).filter(s => s.overflowing || s.hOverflowing).slice(0, 12),
      nestedScroll: scrollers.filter(s => s.overflowing && s.nestDepth >= 1).map(({ el, ...s }) => s).slice(0, 6),
      doubleScroll: docScroll && !!main && main.overflowing,
      chromeEls, trunc: trunc.slice(0, 10), truncCount: trunc.length, tiny, tinySamples, tapSmall, taps, overlaps, offscreen,
      hOverflow: de.scrollWidth > de.clientWidth + 1, emptyText, buttonsAboveFold, textLen: (document.body.innerText || '').length,
    };
  });
}

(async () => {
  const browser = await chromium.launch({ args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'] });
  const results = [];
  const ready = async () => { const r = await fetch(cfg.base + '/health/ready').catch(() => null); return !!r && r.status === 200; };
  let lost = null, refused = null;
  for (const vp of cfg.viewports) {
    if (refused) break;
    if (!(await ready())) { lost = vp.name; break; }        // quvi 가 멈추면 그 뒤 화면은 전부 오류 화면이다 — 재지 않고 멈춘다
    const ctx = await browser.newContext({ viewport: { width: vp.w, height: vp.h }, locale: 'ko-KR', timezoneId: 'Asia/Seoul', reducedMotion: 'reduce', colorScheme: 'light', deviceScaleFactor: 1, isMobile: !!vp.mobile, hasTouch: !!vp.mobile });
    await ctx.addCookies(loadCookies(cfg.base));
    await ctx.route('**/*', r => (r.request().method() === 'GET' ? r.continue() : r.abort()));
    const page = await ctx.newPage();
    const queue = cfg.routes.map(r => ({ route: r, from: null }));
    const seen = new Set();
    while (queue.length) {
      const { route, from } = queue.shift();
      if (seen.has(route)) continue; seen.add(route);
      const errs = [];
      const onErr = e => errs.push(String(e.message || e).slice(0, 160));
      const onCon = m => { if (m.type() === 'error') errs.push('console: ' + m.text().slice(0, 160)); };
      page.on('pageerror', onErr); page.on('console', onCon);
      const states = [];
      try {
        const resp = await page.goto(cfg.base + route, { waitUntil: 'networkidle', timeout: 30000 });
        if (onLogin(page.url())) { refused = { route, viewport: vp.name, at: 'initial' }; break; }
        await page.addStyleTag({ content: FREEZE }).catch(() => {});
        await page.waitForTimeout(400);
        const id = slug(route) + '__' + vp.name;
        await page.screenshot({ path: path.join(OUT, 'shots', id + '.jpg'), type: 'jpeg', quality: 70 });
        states.push({ state: 'initial', shot: id + '.jpg', status: resp ? resp.status() : null, finalPath: new URL(page.url()).pathname, m: await metrics(page) });
        // tabs
        if (cfg.tabs) {
          const tabs = await page.$$('[role=tab], .tabs button, .tab-nav button, .admin-tabs button, nav[class*=tab] button, [class*=tab-btn], [class*=tabs__item]');
          let n = 0;
          for (const t of tabs) {
            if (n >= 8) break;
            const label = ((await t.innerText().catch(() => '')) || '').trim().slice(0, 30);
            if (!label || DANGER.test(label)) continue;
            if (!(await t.isVisible().catch(() => false))) continue;
            const already = await t.evaluate(e => e.getAttribute('aria-selected') === 'true' || /active|selected|is-active/.test(e.className)).catch(() => true);
            if (already) continue;
            await t.click({ timeout: 3000 }).catch(() => {});
            await page.waitForLoadState('networkidle').catch(() => {});
            await page.waitForTimeout(400);
            if (onLogin(page.url())) { refused = { route, viewport: vp.name, at: 'tab: ' + label }; break; }
            if (new URL(page.url()).pathname !== new URL(cfg.base + route).pathname) { await page.goBack().catch(() => {}); continue; }
            const tid = id + '__tab_' + slug(label);
            await page.screenshot({ path: path.join(OUT, 'shots', tid + '.jpg'), type: 'jpeg', quality: 70 });
            states.push({ state: 'tab: ' + label, shot: tid + '.jpg', m: await metrics(page) });
            n++;
          }
        }
        // discover one detail page from list pages (first viewport only)
        if (cfg.details && !from && !refused && vp === cfg.viewports[0]) {
          const base = new URL(cfg.base).origin;
          const hrefs = await page.$$eval('main a[href], .admin-content a[href], table a[href], .content a[href]', as => as.map(a => a.getAttribute('href')));
          const pref = route.replace(/\/$/, '');
          const cand = [...new Set(hrefs.filter(h => h && h.startsWith(pref + '/') && !/delete|export|download|logout|\?.*action=/i.test(h)))].slice(0, 1);
          for (const h of cand) queue.push({ route: h.replace(base, ''), from: route });
        }
      } catch (e) { states.push({ state: 'error', error: String(e.message || e).slice(0, 200) }); }
      page.off('pageerror', onErr); page.off('console', onCon);
      if (refused) break;
      results.push({ route, from, viewport: vp.name, vw: vp.w, vh: vp.h, errors: errs.slice(0, 8), states });
      process.stdout.write(`${vp.name} ${route} states=${states.length}\n`);
    }
    // detail pages discovered on the first viewport get measured on the others too
    if (vp === cfg.viewports[0]) cfg.routes = [...new Set([...cfg.routes, ...results.filter(r => r.from).map(r => r.route)])];
    await ctx.close();
  }
  if (refused) fs.writeFileSync(path.join(OUT, 'session-refused.json'), JSON.stringify(refused));
  if (!refused && !lost && !(await ready())) lost = 'end';
  if (lost && !refused) fs.writeFileSync(path.join(OUT, 'ready-lost.json'), JSON.stringify({ before: lost }));
  fs.writeFileSync(path.join(OUT, 'capture.json'), JSON.stringify(results, null, 1));
  await browser.close();
})();
