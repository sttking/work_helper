// Purpose: incident — web_quvi 의 같은 시험을 화면과 함께 옮겼다(마크업은 index.html, 규칙은 앱의 slow-log.css).
// 2026-11 폰 폭(390px)에서 Slow Log 의 메시지 칸이 nowrap 인 시각·신호 칸에 밀려 두 글자 뒤 … 로 눌리고, 표는 화면에 풀어 쓴
// 범례 아래 화면 아래쪽에서야 시작했다(#5730). 노트북 폭에서도 시각 칸이 메시지 칸의 3분의 2 만큼 넓었고, 행을 펼치면 열 폭이
// 바뀌며 상세가 표 높이를 다 차지했다(#6215). 그 뒤에도 폰 폭의 표는 60rem 최소 폭에 묶여 메시지 칸이 화면 오른쪽 밖에 섰고,
// 노트북 폭의 시각 칸은 밀리초 앞에서 … 로 잘렸다(#7013, #7747). 메시지 칸이 표의 3분의 1 이 안 되고 그 앞부분이 옆 칸의 신호
// 표식·소요 시간이라 원인 문구가 … 뒤로 숨었다(#7982). 칸 폭은 colgroup 이 고정하고 메시지 칸이 나머지를 받으며, 날짜는 오늘이
// 아닌 행에만, 소스는 신호 알약 아래 줄에, 메시지는 표식·소요 시간을 떼어 두 줄까지, 폰 폭에서는 접는 칸을 폭 0 으로 접는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { host } from './fake-host.mjs';
import { traceTools } from './trace-tools.mjs';
import { slowLogPage, settle } from './slow-log-page.mjs';

const now = new Date();
const today = now.getFullYear() + '-' + String(now.getMonth() + 1).padStart(2, '0') + '-' + String(now.getDate()).padStart(2, '0');
const REQUEST_MESSAGE = 'SLOW REQUEST POST /api/nl2sql/ask 4210ms status=200 (db 3120ms/14q max 2890ms, acquire 3ms, async=false)';
// 시각 내림차순이라 오늘 행이 첫 행이다.
const events = [{
    time: today + ' 00:00:01.900', source: 'quvi', kind: 'SLOW REQUEST', elapsedMs: 4210,
    message: REQUEST_MESSAGE, thread: 'http-2', trace: '-', raw: 'raw line 0'
}, {
    time: '2020-11-20 14:22:03.123', source: 'quvi', kind: 'SLOW QUERY', elapsedMs: 3120,
    message: 'select count(*) from orders where created_at >= ?', thread: 'http-1', trace: '-', raw: 'raw line 1'
}];
traceTools.slowEvents(() => ({ events, sources: [{ name: 'quvi', lines: 10, transport: 'SELF' }] }));

const { doc, SlowLog } = await slowLogPage();
await SlowLog.open();
await settle();

const cells = (row = 1) => doc.getElementById('slowTableBody').querySelectorAll('tr')[row].querySelectorAll('td');
const MESSAGE_COL = 4;
const SIGNAL_COL = 2;
const TIME_COL = 1;

const css = fs.readFileSync(new URL('../admin/css/pages/slow-log.css', import.meta.url), 'utf8')
    .replace(/\/\*[\s\S]*?\*\//g, '');

test('칸 폭은 colgroup 이 고정하고 메시지 칸만 폭이 없어 나머지를 받는다 — 펼친 행이 열 폭을 흔들지 않는다', () => {
    const message = cells()[MESSAGE_COL];
    assert.ok(message.textContent.includes('select count(*)'), message.outerHTML);

    const table = doc.getElementById('slowTableBody').closest('table');
    const cols = table.querySelectorAll('colgroup > col');
    assert.equal(cols.length, cells().length);
    cols.forEach((col, i) => {
        const cls = col.getAttribute('class');
        if (i === MESSAGE_COL) {
            assert.equal(cls, null, col.outerHTML);
        } else {
            assert.match(css, new RegExp('\\.' + cls + ' \\{ width: [\\d.]+rem; \\}'), cls);
        }
    });
    assert.ok(table.classList.contains('slow-log__table'), table.outerHTML);
    assert.match(css, /\.slow-log__table \{[^}]*table-layout: fixed;/);
});

test('넓은 화면의 시각 칸은 밀리초까지 한 줄에 드는 폭이다 — 시각·ms 가 표 글꼴과 칸 안쪽 여백까지 약 7.3rem', () => {
    const wide = css.replace(/@media[^{]*\{[\s\S]*?\n\}/g, '');
    const m = /\.slow-log__col-time \{ width: ([\d.]+)rem; \}/.exec(wide);
    assert.ok(m, 'slow-log__col-time');
    assert.ok(Number(m[1]) >= 8, m[0]);
});

test('날짜는 오늘이 아닌 행에만 시각 아래 줄로 서고, 시각 칸의 title 은 날짜까지 전문이다', () => {
    const todayTime = cells(0)[TIME_COL];
    assert.equal(todayTime.getAttribute('title'), today + ' 00:00:01.900');
    assert.equal(todayTime.querySelector('.slow-log__time-date'), null, todayTime.outerHTML);
    assert.equal(todayTime.textContent.includes(today), false, todayTime.outerHTML);

    const date = cells(1)[TIME_COL].querySelector('.slow-log__time-date');
    assert.ok(date, cells(1)[TIME_COL].outerHTML);
    assert.equal(date.textContent, '2020-11-20');
});

test('소스는 신호 알약 아래 줄에 서고, 메시지 칸은 옆 칸에 있는 신호 표식·소요 시간을 떼어 두 줄까지 보인다 — 전문은 title', () => {
    const signal = cells(0)[SIGNAL_COL];
    assert.ok(signal.querySelector('.pill'), signal.outerHTML);
    assert.equal(signal.querySelector('.slow-log__source').textContent, 'quvi');

    const clip = cells(0)[MESSAGE_COL].querySelector('.clip');
    assert.equal(clip.textContent, 'POST /api/nl2sql/ask status=200 (db 3120ms/14q max 2890ms, acquire 3ms, async=false)');
    assert.equal(clip.getAttribute('title'), REQUEST_MESSAGE);
    // 표식으로 시작하지 않는 줄은 그대로다.
    assert.equal(cells(1)[MESSAGE_COL].querySelector('.clip').textContent, 'select count(*) from orders where created_at >= ?');
});

test('펼친 상세의 원문·관련 신호는 높이가 묶여 제 안에서 스크롤한다', () => {
    for (const sel of ['slow-log__raw', 'slow-log__related-list']) {
        assert.match(css, new RegExp('\\.' + sel + ' \\{[^}]*max-height: [\\d.]+rem;[^}]*overflow: auto;'), sel);
    }
});

test('폰 폭의 시각 칸은 시:분:초만 남고 날짜와 ms 는 감추는 조각에 들며, 전문은 title 이다', () => {
    const time = cells()[TIME_COL];
    assert.equal(time.getAttribute('title'), '2020-11-20 14:22:03.123');
    const extras = time.querySelectorAll('.slow-log__time-extra').map(s => s.textContent);
    assert.deepEqual(extras, ['.123', '2020-11-20']);
    const shown = time.childNodes.filter(n => !(n.nodeType === 1 && (n.classList.contains('slow-log__time-extra') || n.classList.contains('slow-log__time-pill'))))
        .map(n => n.textContent).join('');
    assert.equal(shown, '14:22:03');

    assert.match(css, /@media \(max-width: 767px\) \{\s*\.slow-log__time-extra \{\s*display: none;/);
    // 넓은 화면에서는 날짜·ms 가 그대로 보여야 한다 — media 밖에서 감추지 않는다.
    assert.equal(css.replace(/@media[^{]*\{[^{}]*\{[^}]*\}\s*\}/g, '').includes('slow-log__time-extra'), false);
});

test('범례와 보이는 범위 안내는 화면에 풀어 두지 않고 조건 줄 맨 앞의 i 하나에 든다', () => {
    const filters = doc.getElementById('slowFilters');
    const first = filters.childNodes.find(n => n.nodeType === 1);
    assert.equal(first.getAttribute('id'), 'slowTip', filters.innerHTML);
    const tip = first.querySelector('.info-tip');
    assert.ok(tip, first.innerHTML);
    assert.equal(first.querySelectorAll('.info-tip').length, 1);
    const lines = tip.textContent.split('\n');
    assert.equal(lines[1], 'observability.slowLog.kind.query: observability.slowLog.legend.query');
    // 신호 여섯 줄 뒤에 빈 줄을 두고 범위 안내가 잇는다.
    assert.equal(lines[6], '');
    assert.ok(lines[7].startsWith('observability.slowLog.note'), tip.textContent);
    assert.equal(doc.querySelector('.slow-log__legend'), null);
    assert.equal(doc.getElementById('slowNote'), null);
});

test('폰 폭에서는 최소 폭을 풀고 신호·소스, 소요 시간, Trace ID 칸을 폭 0 으로 접어, 그 값을 메시지 아래 줄로 보인다', () => {
    const ELAPSED_COL = 3, TRACE_COL = 5;
    const folded = cells().map((td, i) => td.classList.contains('slow-log__fold') ? i : -1).filter(i => i >= 0);
    assert.deepEqual(folded, [SIGNAL_COL, ELAPSED_COL, TRACE_COL]);

    const table = doc.getElementById('slowTableBody').closest('table');
    const heads = table.querySelectorAll('thead th');
    assert.deepEqual(heads.map((th, i) => th.classList.contains('slow-log__fold') ? i : -1).filter(i => i >= 0), folded);

    const meta = cells()[MESSAGE_COL].querySelector('.slow-log__row-meta');
    assert.ok(meta, cells()[MESSAGE_COL].outerHTML);
    assert.equal(meta.textContent, 'quvi · 3120ms');

    const phone = css.slice(css.lastIndexOf('@media (max-width: 767px)'));
    assert.match(phone, /\.slow-log__table \{ min-width: 0; \}/);
    for (const col of ['signal', 'elapsed', 'trace']) {
        assert.match(phone, new RegExp('\\.slow-log__col-' + col + '[,\\s][^{]*\\{ width: 0; \\}'), col);
    }
    // display:none 이면 colgroup 의 col 이 자리 순서로 남은 칸에 붙고, colspan 6 인 펼친 행이 칸 없는 열을 만든다.
    assert.match(phone, /\.admin-table \.slow-log__fold \{[^}]*visibility: hidden;/);
    assert.doesNotMatch(phone, /slow-log__fold \{[^}]*display: none/);
    assert.match(phone, /\.slow-log__row-meta \{\s*display: block;/);
    assert.match(css, /^\.slow-log__row-meta \{\s*display: none;/m);
});

test('폰 폭에서는 신호 알약이 시각 칸 아래 줄에 서고, 메시지 칸의 .clip 은 어느 폭에서나 2줄까지 풀며 값 줄은 한 줄이다', () => {
    const phone = css.slice(css.lastIndexOf('@media (max-width: 767px)'));
    const time = cells()[TIME_COL];
    const pill = time.querySelector('.slow-log__time-pill');
    assert.ok(pill, time.outerHTML);
    assert.equal(pill.textContent, 'observability.slowLog.kind.query');
    assert.equal(pill.getAttribute('title'), 'SLOW QUERY');
    assert.match(phone, /\.slow-log__table \.slow-log__time-pill \{\s*display: block;/);
    assert.match(css, /^\.slow-log__table \.slow-log__time-pill \{ display: none; \}/m);
    assert.match(phone, /\.slow-log__row-meta \{[^}]*white-space: nowrap;/);
    const wide = css.replace(/@media[^{]*\{[\s\S]*?\n\}/g, '');
    assert.match(wide, /\.slow-log__table \.clip \{[^}]*-webkit-line-clamp: 2;[^}]*line-clamp: 2;/);
    assert.ok(cells()[MESSAGE_COL].querySelector('.clip'), cells()[MESSAGE_COL].outerHTML);
});

test('앱: 머리 줄은 Trace 의 탭 줄이다 — 켜진 Slow Log 탭이 받아 둔 건수를 달고, 앞 셋은 조건 없이 그 탭으로 간다', () => {
    const active = doc.querySelector('#slowHead .tabs__tab--active');
    assert.equal(active.getAttribute('aria-selected'), 'true');
    assert.equal(active.getAttribute('href'), '/admin/trace/slow-log');
    assert.equal(active.querySelector('#slowCount').textContent, '2');
    const tabs = doc.querySelectorAll('#slowHead .tabs__tab').map(a => a.getAttribute('href'));
    assert.deepEqual(tabs, ['/admin/trace?view=workflow', '/admin/trace?view=session', '/admin/trace?view=stats', '/admin/trace/slow-log']);
    assert.ok(doc.querySelector('#slowHead .pill[translate="no"]'), '시계 표시(KST)');
});
