/**
 * 최근 slow 이벤트 — web_quvi observability/slow-log.js. quvi-data 의 로그 ring 을 읽어 표로 그린다(Trace 의 넷째 탭, System Admin 만).
 *
 * 저장소가 없어서 "조회 = 지금 ring 에 남아 있는 것"이다. 필터(신호/소스)는 서버가 아니라 여기서 건다 — 서버가 이미 최근 N건으로
 * 잘라 주므로, 필터를 서버로 올리면 같은 N 안에서 더 적게 보이는 게 아니라 더 옛날 것까지 보이게 되어 "최근 N건"의 의미가 흔들린다.
 * 예외는 `ERROR 로그` 하나다 — 지연 신호가 아니라 다른 줄이라 서버에 따로 받는다(한 목록에 섞으면 건수 상한 안에서 서로를 밀어낸다).
 *
 * 계약: 화면이 설 때마다(open) 새로 연 페이지처럼 주소의 조건으로 처음부터 읽고, 자동 새로고침은 꺼진 채로 선다. 다른 화면으로 옮겨
 * 이 화면이 숨으면 자동 새로고침이 멎는다 — web_quvi 는 페이지를 떠날 때(beforeunload) 멎었다.
 */
import { frameHistory, frameLocation } from '../core/frame-history.js';
import { TraceAPI } from '../core/trace-api.js';
import { traceWorkflowId } from './slow-trace.js';
import { heldText } from './slow-range.js';
import { relatedOf, toMillis } from './slow-related.js';
import { parseSort, formatSort, sortRows, bindSort } from '../shared/table-sort.js';
import { clipCell, el, esc, infoTip, notify } from '../shared/ops-common.js';
import { traceTabs, zoneNote, workflowHref } from '../trace/trace-cells.js';

const ROOT = 'slow-log-content';
const AUTO_REFRESH_MS = 10000;
const ERROR_KIND = 'ERROR';

/**
 * 화면 라벨은 번역하고, 키는 로그 표식 그대로.
 *
 * why 표식을 번역하지 않는가: 이 문자열은 로그에서 grep 하는 손잡이이자 서버 파서의 분류 키다. 게다가 호스트 로그 파일은 콘솔
 * 인코딩 때문에 한글이 깨져 나온다 — 표식이 한국어면 "로그에서 찾을 수 없는 라벨"이 된다. 그래서 화면에서만 번역하고, 상세 패널에
 * 원래 표식을 함께 보여 로그와 화면이 서로 이어지게 한다. 언어는 앱이 선 뒤에 정해지므로 쓸 때 읽는다.
 */
const KIND_META = {
    'SLOW REQUEST': { label: 'observability.slowLog.kind.request', pill: 'pill--blue', legend: 'observability.slowLog.legend.request' },
    'SLOW QUERY': { label: 'observability.slowLog.kind.query', pill: 'pill--red', legend: 'observability.slowLog.legend.query' },
    'SLOW ACQUIRE': { label: 'observability.slowLog.kind.acquire', pill: 'pill--amber', legend: 'observability.slowLog.legend.acquire' },
    'SLOW DELEGATION': { label: 'observability.slowLog.kind.delegation', pill: 'pill--purple',
        legend: 'observability.slowLog.legend.delegation' },
    'SLOW INTROSPECTION': { label: 'observability.slowLog.kind.introspection', pill: 'pill--red',
        legend: 'observability.slowLog.legend.introspection' },
    'ERROR': { label: 'observability.slowLog.kind.error', pill: 'pill--red', legend: 'observability.slowLog.legend.error' }
};

function errorsSelected() {
    return el('slowKind').value === ERROR_KIND;
}

function kindMeta(kind) {
    const meta = KIND_META[kind];
    return meta ? { label: I18n.t(meta.label), pill: meta.pill, legend: I18n.t(meta.legend) } : { label: kind, pill: 'pill--neutral' };
}

let events = [];
// 마지막에 보낸 조회가 ERROR 줄을 물었나 — 신호 필터를 ERROR 와 지연 신호 사이로 옮기면 다시 받아야 한다. 받은 것이 아니라
// 보낸 것과 견준다: 응답 전에 되돌리면 받은 것과는 같아서, 가던 ERROR 응답이 지연 신호 목록으로 그려진다.
let requestedErrors = false;
// 그릴 목록을 받아 두었나 — 빈 목록이 "이벤트 없음"인지 아직 못 받은 것(조회 중·실패)인지를 가른다.
let received = false;
let sources = [];
let tipText = '';
let timer = null;
let failing = false;
// 응답은 보낸 순서대로 오지 않는다 — 이 화면이 보는 것이 느린 quvi-data 다. 마지막에 보낸 조회의 응답만 그리고,
// 주기 조회는 그 조회가 끝나기 전이면 건너뛴다(10초보다 느린 응답 위에 요청을 쌓지 않는다).
let loadSeq = 0;
let loading = false;
/**
 * 펼쳐진 행의 원본 라인. 인덱스가 아니라 내용으로 잡는다 — 자동 새로고침이 목록을 갈아끼워도
 * 같은 이벤트가 계속 펼쳐져 있고, ring 에서 밀려나면 저절로 접힌다.
 */
let expandedRaw = null;

// 조건(신호·소스·건수·정렬)은 주소에 산다 — 새로고침·공유가 같은 보기를 연다. 기본값은 적지 않는다.
const DEFAULT_LIMIT = '200';
// 서버가 주는 순서(최근 것 먼저)와 같다. 정렬은 받아 둔 N건 안에서만 한다 — 더 오래된 것을 불러오지 않는다.
const DEFAULT_SORT = { col: 'time', dir: 'desc' };
const SORT_COLUMNS = ['time', 'signal', 'elapsed'];
const SORT_ACCESSORS = {
    time: e => toMillis(e.time),
    signal: e => kindMeta(e.kind).label,
    elapsed: e => e.elapsedMs
};
let sort = DEFAULT_SORT;
let sorter = null;

function readAddress() {
    const p = new URLSearchParams(frameLocation.search);
    const set = (id, v) => { const node = el(id); if (node && v !== null && [...node.options].some(o => o.value === v)) node.value = v; };
    set('slowKind', p.get('kind'));
    set('slowSource', p.get('source'));
    set('slowLimit', p.get('limit'));
    sort = parseSort(p.get('sort'), { columns: SORT_COLUMNS, defaultSort: DEFAULT_SORT });
    if (sorter) sorter.set(sort);
}

function writeAddress() {
    const p = new URLSearchParams();
    if (el('slowKind').value) p.set('kind', el('slowKind').value);
    if (el('slowSource').value) p.set('source', el('slowSource').value);
    if (el('slowLimit').value !== DEFAULT_LIMIT) p.set('limit', el('slowLimit').value);
    const sortValue = formatSort(sort, DEFAULT_SORT);
    if (sortValue) p.set('sort', sortValue);
    const qs = p.toString().replace(/%2C/gi, ',');
    frameHistory.replaceState(null, '', frameLocation.pathname + (qs ? '?' + qs : ''));
}

// 표 대신 한 줄 — 첫 응답 전의 "불러오는 중" 과 아무것도 못 받은 실패. 이미 그린 목록이 있으면(자동 새로고침)
// 건드리지 않는다 — 10초마다 표가 깜빡이고, 실패해도 마지막으로 본 것이 남아 있는 편이 낫다.
function showState(html) {
    el('slowEmptyText').innerHTML = html;
    el('slowEmpty').hidden = false;
    el('slowTableWrap').hidden = true;
}

// 자동 새로고침(`background`)은 실패가 이어지는 동안 첫 번째만 토스트로 알린다 — quvi-data 가 내려가 있으면 10초마다
// 같은 토스트가 쌓인다. 사람이 누른 조회는 매번 알린다.
async function load(options) {
    const background = !!(options && options.background);
    if (background && loading) return;
    const mine = ++loadSeq;
    loading = true;
    const limit = el('slowLimit').value;
    if (!events.length) {
        received = false;
        showState(Loading.html());
    }
    try {
        requestedErrors = errorsSelected();
        const data = await TraceAPI.slowEvents(limit, requestedErrors);
        if (mine !== loadSeq) return;
        received = true;
        events = (data && data.events) ? data.events : [];
        events.forEach(function (e, i) { e.index = i; });
        sources = (data && data.sources) ? data.sources : [];
        render();
        failing = false;
    } catch (e) {
        if (mine !== loadSeq) return;
        const message = I18n.t('observability.slowLog.loadFailed', (e && e.message ? e.message : e));
        if (!background || !failing) notify(message, 'error');
        failing = true;
        if (!events.length) showState(Loading.failHtml(e && e.message ? e.message : String(e)));
    } finally {
        if (mine === loadSeq) loading = false;
    }
}

function filtered() {
    const kind = el('slowKind').value;
    const source = el('slowSource').value;
    return events.filter(function (e) {
        if (kind && e.kind !== kind) return false;
        if (source && e.source !== source) return false;
        return true;
    });
}

// ring 이 빈 소스는 "이벤트 없음"으로 세지 않는다 — 볼 로그가 없는 것이다.
function emptyText() {
    const selected = el('slowSource').value;
    const inView = sources.filter(function (s) { return !selected || s.name === selected; });
    const withLog = inView.filter(function (s) { return s.lines > 0; });
    const errors = errorsSelected();
    if (inView.length && !withLog.length) {
        return I18n.t(errors ? 'observability.slowLog.emptyNoLogErrors' : 'observability.slowLog.emptyNoLog');
    }
    if (withLog.length < inView.length) {
        return I18n.t(errors ? 'observability.slowLog.emptyPartialErrors' : 'observability.slowLog.emptyPartial',
            withLog.map(function (s) { return s.name; }).join(', '));
    }
    return I18n.t(errors ? 'observability.slowLog.emptyErrors' : 'observability.slowLog.empty');
}

function renderSourceGaps() {
    const box = el('slowSourceGaps');
    const gaps = sources.filter(function (s) { return s.lines === 0; });
    const errors = errorsSelected();
    el('slowSourceGapsMsg').textContent = gaps.map(function (s) {
        if (s.transport === 'PUSH') {
            return I18n.t(errors ? 'observability.slowLog.sourceEmpty.push.errors'
                : 'observability.slowLog.sourceEmpty.push', s.name);
        }
        return I18n.t(errors ? 'observability.slowLog.sourceEmpty.self.errors'
            : 'observability.slowLog.sourceEmpty.self', s.name);
    }).join(' ');
    box.hidden = gaps.length === 0;
}

function render() {
    const rows = sortRows(filtered(), sort, SORT_ACCESSORS);
    const body = el('slowTableBody');
    const empty = el('slowEmpty');

    el('slowCount').textContent = String(rows.length);
    body.innerHTML = rows.map(rowHtml).join('');
    el('slowEmptyText').textContent = emptyText();
    empty.hidden = rows.length > 0;
    el('slowTableWrap').hidden = rows.length === 0;
    renderSourceGaps();
    renderTip();
}

function rowHtml(e) {
    const meta = kindMeta(e.kind);
    const open = e.raw === expandedRaw;
    // 파싱이 어긋난 라인은 message 가 raw 와 같다 — 표가 비는 대신 원문이 그대로 보인다.
    const message = e.message || e.raw || '';
    const row = '<tr data-index="' + e.index + '">'
        + '<td><button type="button" class="button button--ghost button--xs slow-log__expand" '
        + 'aria-expanded="' + (open ? 'true' : 'false') + '" aria-label="'
        + esc(I18n.t(open ? 'observability.slowLog.collapse' : 'observability.slowLog.expand')) + '">' + (open ? '▾' : '▸') + '</button></td>'
        + timeCell(e.time, pillHtml(meta, e.kind, 'slow-log__time-pill'))
        + '<td class="slow-log__fold">' + pillHtml(meta, e.kind)
        + '<div class="slow-log__source" title="' + esc(e.source) + '">' + esc(e.source) + '</div></td>'
        + '<td class="admin-table__num slow-log__fold">' + esc(elapsedText(e)) + '</td>'
        + '<td class="cell-wrap">' + clipCell(messageText(e, message), { title: message }) + rowMetaHtml(e) + '</td>'
        + '<td class="slow-log__fold" title="' + esc(e.trace || '') + '">' + traceHtml(e.trace) + '</td>'
        + '</tr>';
    return open ? row + detailHtml(e) : row;
}

function pillHtml(meta, kind, extraClass) {
    return '<span class="pill ' + [meta.pill, 'pill--rounded', extraClass].filter(Boolean).join(' ') + '" '
        + 'title="' + esc(kind) + '">' + esc(meta.label) + '</span>';
}

// 맨 앞의 신호 표식과 대표 소요 시간은 옆 칸(신호·소요 시간)에 이미 있다 — 메시지 칸에서는 떼어 원인 문구(DB 시간 분해·SQL)에
// 자리를 준다. 로그 표식 그대로의 전문은 칸의 title 과 펼친 행에 있다. 표식으로 시작하지 않는 줄(ERROR·파싱이 어긋난 줄)은 그대로다.
// trap: 떼는 소요 시간은 서버가 elapsedMs 로 읽은 첫 `<숫자>ms` 와 같은 조각이다 — 다른 `ms` 값(db·acquire)을 떼지 않는다.
function messageText(e, message) {
    if (e.kind === ERROR_KIND || !message.startsWith(e.kind)) return message;
    let rest = message.slice(e.kind.length);
    if (e.elapsedMs !== null && e.elapsedMs !== undefined) rest = rest.replace(new RegExp('\\b' + e.elapsedMs + 'ms\\b'), '');
    rest = rest.replace(/^\s*(?:—\s*)?/, '').replace(/\s{2,}/g, ' ').trim();
    return rest || message;
}

// 폰 폭에서 접히는 소스·소요 시간·Trace ID 칸의 값 — 메시지 아래 작은 줄이고, 넓은 폭에서는 숨는다(slow-log.css).
function rowMetaHtml(e) {
    const parts = [esc(e.source)];
    if (e.elapsedMs !== null && e.elapsedMs !== undefined) parts.push(esc(elapsedText(e)));
    if (e.trace && e.trace !== '-') parts.push(traceHtml(e.trace));
    return '<div class="slow-log__row-meta">' + parts.join(' · ') + '</div>';
}

// 시각 칸은 시:분:초.ms 한 줄이고, 날짜는 오늘이 아닌 행에만 그 아래 작은 줄로 선다 — 행마다 같은 날짜가 메시지 칸 몫의 폭을 먹는다.
// 폰 폭에서는 날짜와 ms 도 감춰 시:분:초만 보인다(slow-log.css). 전문은 칸의 title 이다. 형식이 다른 시각은 그대로 둔다.
// 신호 알약은 폰 폭에서 접힌 신호 칸 대신 시각 아래 줄에 선다.
// '오늘'은 브라우저의 날짜다 — 로그 시각은 서버 시간대라 자정 무렵 몇 시간은 어긋날 수 있고, 그때는 날짜가 하나 더 보일 뿐이다.
function timeCell(time, pill) {
    const m = /^(\S+) (\d{2}:\d{2}:\d{2})(\.\d+)$/.exec(time || '');
    if (!m) return '<td>' + esc(time || '-') + pill + '</td>';
    const date = m[1] === todayText() ? ''
        : '<div class="slow-log__time-extra slow-log__time-date">' + esc(m[1]) + '</div>';
    return '<td title="' + esc(time) + '">' + esc(m[2]) + '<span class="slow-log__time-extra">' + esc(m[3]) + '</span>'
        + date + pill + '</td>';
}

function todayText() {
    const d = new Date();
    return d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0') + '-' + String(d.getDate()).padStart(2, '0');
}

// workflow 가 있는 trace 는 그 Trace 로 간다. 칸의 글자는 로그 그대로다 — 로그에서 grep 하는 손잡이라 바꾸지 않는다.
function traceHtml(trace) {
    const text = esc(trace || '-');
    const workflowId = traceWorkflowId(trace);
    return workflowId
        ? '<a class="slow-log__trace" href="' + esc(workflowHref(workflowId)) + '">' + text + '</a>'
        : text;
}

function elapsedText(e) {
    return (e.elapsedMs === null || e.elapsedMs === undefined) ? '-' : e.elapsedMs + 'ms';
}

/**
 * 펼친 행의 상세. 서버를 다시 부르지 않는다 — 이미 받아 둔 이벤트 목록 안에서 만든다.
 *
 * 보여주는 것은 셋이다: 파싱된 필드 / 원문 한 줄 / **같은 요청 구간의 다른 신호**.
 * 세 번째가 이 패널의 이유다 — "3초 걸렸다"는 표에 이미 있고, 정작 알고 싶은 건
 * "그 3초 동안 무슨 쿼리가 돌았나"다.
 */
function detailHtml(e) {
    const related = e.kind === ERROR_KIND ? [] : relatedOf(e, events);
    const fields = [
        [I18n.t('observability.slowLog.detail.source'), e.source],
        [I18n.t('observability.slowLog.detail.time'), e.time || I18n.t('observability.slowLog.detail.unparsed')],
        // 로그에서 이 이벤트를 찾을 때 쓰는 문자열 — 화면 라벨로는 grep 이 안 되므로 함께 보인다.
        [I18n.t('observability.slowLog.detail.logMarker'), e.kind],
        [I18n.t('observability.slowLog.detail.thread'), e.thread || '-'],
        [I18n.t('observability.slowLog.col.trace'), e.trace, traceHtml]
    ].map(function (f) {
        return '<dt>' + esc(f[0]) + '</dt><dd>' + (f[2] ? f[2](f[1]) : esc(f[1])) + '</dd>';
    }).join('');

    return '<tr class="slow-log__detail"><td colspan="6">'
        + '<dl class="slow-log__fields">' + fields + '</dl>'
        + '<pre class="slow-log__raw" data-copyable>' + esc(e.raw) + '</pre>'
        // ERROR 줄은 신호가 아니라 잇는 구간(소요시간)이 없다 — 같은 요청은 원문의 요청 ID 로 grep 한다.
        + (e.kind === ERROR_KIND ? '' : relatedHtml(e, related))
        + '</td></tr>';
}

function relatedHtml(e, related) {
    const isRequest = e.kind === 'SLOW REQUEST';
    const title = isRequest
        ? I18n.t('observability.slowLog.related.inRequest')
        : I18n.t('observability.slowLog.related.ofSignal');
    const hint = isRequest
        ? I18n.t('observability.slowLog.related.hint.request')
        : I18n.t('observability.slowLog.related.hint.signal');

    const list = related.length
        ? '<ul class="slow-log__related-list">'
            + related.map(function (r) {
                return '<li>' + esc(r.time || '-') + ' · ' + esc(kindMeta(r.kind).label)
                    + ' · ' + esc(elapsedText(r)) + ' — '
                    + esc(r.message || r.raw || '') + '</li>';
            }).join('')
            + '</ul>'
        : '<p class="slow-log__related-none">'
            + (isRequest
                ? I18n.t('observability.slowLog.related.none.request')
                : I18n.t('observability.slowLog.related.none.signal'))
            + '</p>';

    return '<div class="slow-log__related-title">'
        + esc(I18n.t('observability.slowLog.related.title', title, related.length)) + '</div>'
        + list
        + '<p class="slow-log__hint">' + esc(hint) + '</p>';
}

// 지연 신호 ↔ ERROR 줄은 서버에서 받는 줄이 다르다 — 옮길 때는 받아 둔 것을 비우고 다시 받는다.
// 받아 둔 목록이 없으면 "이벤트 없음"으로 그리지 않는다 — 조회 중이면 그 응답이 그리고, 실패했으면 다시 받는다.
function refreshForFilter() {
    if (errorsSelected() !== requestedErrors) {
        events = [];
        expandedRaw = null;
        load();
    } else if (received) {
        render();
    } else if (!loading) {
        load();
    }
}

function setAutoRefresh(on) {
    if (timer) {
        clearInterval(timer);
        timer = null;
    }
    if (on) {
        timer = setInterval(tick, AUTO_REFRESH_MS);
    }
}

// 다른 화면으로 옮겨 이 화면이 숨었으면 멎는다 — 돌아와 화면이 다시 서면(open) 꺼진 채로 선다.
function tick() {
    const root = el(ROOT);
    if (!root || root.hidden) {
        setAutoRefresh(false);
        el('slowAuto').checked = false;
        return;
    }
    load({ background: true });
}

// 신호 이름만으로는 무엇을 잰 시간인지 알 수 없다 — 신호마다 한 줄씩 화면 머리의 i 에 담고, 그 뒤에 보이는 범위 안내를 잇는다.
function renderTip() {
    const lines = Object.keys(KIND_META).map(function (kind) {
        const m = kindMeta(kind);
        return m.label + ': ' + m.legend;
    });
    // ring 잔량을 명시한다 — 이 화면이 "전부"가 아니라는 게 유일하게 오해할 지점이다.
    const text = sources.length
        ? lines.join('\n') + '\n\n' + I18n.t('observability.slowLog.note', heldText(sources))
        : lines.join('\n');
    // 자동 새로고침마다 다시 그리면 열어 둔 i 가 닫힌다 — 글이 바뀔 때만 바꾼다.
    if (text === tipText) return;
    tipText = text;
    el('slowTip').innerHTML = infoTip(text);
}

// 머리 줄 — Trace 의 탭 줄(앞 셋은 그 화면으로 가는 링크, 조건 없이)과 시계. 이 화면이 서면 그 사람은 Slow Log 를 연다.
function renderHead() {
    el('slowHead').innerHTML = traceTabs({ active: 'slowLog', tabHref: view => '/admin/trace?view=' + view, count: null, slowLog: true })
        + zoneNote();
}

export const SlowLog = {
    /** 처음 설 때 한 번 — 손잡이를 단다. */
    mount() {
        el('slowSignalHead').textContent = I18n.t('observability.slowLog.col.signal') + ' · ' + I18n.t('observability.slowLog.col.source');

        el('slowTableBody').addEventListener('click', function (ev) {
            // 행 안의 링크(Trace)는 링크 그대로 — 행을 펼치지 않는다.
            if (ev.target.closest('a[href]')) return;
            const row = ev.target.closest('tr[data-index]');
            if (!row) return;
            const clicked = events[Number(row.dataset.index)];
            if (!clicked) return;
            expandedRaw = (expandedRaw === clicked.raw) ? null : clicked.raw;
            render();
        });

        sorter = bindSort(el('slowTableBody').closest('table'), {
            sort, defaultSort: DEFAULT_SORT,
            onChange(next) { sort = next; writeAddress(); render(); }
        });

        el('slowRefresh').addEventListener('click', function () { load(); });
        el('slowLimit').addEventListener('change', function () { writeAddress(); load(); });
        el('slowKind').addEventListener('change', function () { writeAddress(); refreshForFilter(); });
        el('slowSource').addEventListener('change', function () { writeAddress(); refreshForFilter(); });
        el('slowAuto').addEventListener('change', function (ev) {
            setAutoRefresh(ev.target.checked);
        });
    },
    /** 화면이 설 때마다 — 새로 연 페이지처럼: 조건은 주소에서, 받아 둔 것·펼친 행·자동 새로고침은 처음으로. */
    open() {
        setAutoRefresh(false);
        el('slowAuto').checked = false;
        events = [];
        sources = [];
        expandedRaw = null;
        failing = false;
        tipText = '';
        el('slowKind').value = '';
        el('slowSource').value = '';
        el('slowLimit').value = DEFAULT_LIMIT;
        renderHead();
        renderTip();
        readAddress();
        return load();
    },
    /** 같은 화면 안의 뒤로·앞으로 가기 — web_quvi 의 popstate. */
    pop() {
        readAddress();
        refreshForFilter();
    }
};
