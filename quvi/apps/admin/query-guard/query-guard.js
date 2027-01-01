/**
 * Query Guard 화면 entry (ES module) — DB Source 고르기, 주소 → 탭·판 그리기, 연 SQL 한 건의 page.
 * domain 로직은 core/ · tabs/ · pool/ 모듈에 있다.
 *
 * 탭 넷(Pool · Similarity Probe · Verdict Log · Schedule)과 그 조건은 주소에 산다(core/query-guard-address.js).
 * web_quvi 의 Bench 탭·실측(Run Now)·사이클 시작/중지는 앱에 없다 — 오래 도는 일·고객 DB 를 치는 일은 채팅에서 agent 가 MCP 도구로 한다.
 * Rules 탭(Guard Rule 목록과 편집 폼)도 없다 — 규칙은 사람이 대화로 묻고 agent 가 같은 도구로 고친다.
 * 종전의 "개요" 탭은 내용의 대부분이 Pool 의 건수와 Pool 로 가는 링크라 다시 두지 않는다.
 *
 * 앱에서는 화면 고르기(core/screens.js)가 이 모듈을 `mount`(처음 한 번)·`open`(설 때마다)·`pop`(같은 화면 안의 뒤로 가기)으로 몬다 —
 * web_quvi 는 이 파일을 읽는 순간 그렸다.
 */
import { showPool, showProbe, showLog } from './tabs/tab-pool.js';
import { showSchedule } from './tabs/tab-schedule.js';
import { loadPoolSummary } from './pool/summary.js';
import { syncSqlPage } from './pool/sql-page.js';
import { fetchJson } from './core/query-guard-helpers.js';
import { setSelectedDbConnection, getSelectedDbConnectionId } from './core/query-guard-state.js';
import { markConnectionLookupFailed } from './core/query-guard-connection.js';
import { S, go, href, reread, setAddress, onAddressChange, plainClick } from './core/query-guard-nav.js';
import { address } from './core/query-guard-address.js';
import { navigate } from '../core/screens.js';

const SHOW = { pool: showPool, probe: showProbe, log: showLog, schedule: showSchedule };

// 감췄던(display:none) 판의 스크롤 위치를 되살리는지는 브라우저마다 다르다 — 감추기 전에 적어 두고 다시 보일 때 돌린다.
const scrolls = new WeakMap();
function keepScroll(panel) {
    scrolls.set(panel, Array.prototype.map.call(panel.querySelectorAll('.admin-table-scroll'), function (s) { return s.scrollTop; }));
}
function restoreScroll(panel) {
    const kept = scrolls.get(panel);
    if (!kept) return;
    scrolls.delete(panel);
    panel.querySelectorAll('.admin-table-scroll').forEach(function (s, i) { if (kept[i]) s.scrollTop = kept[i]; });
}

// 같은 탭·조건이면 판을 다시 읽지 않는다 — SQL page(sql)를 열고 돌아올 때 목록이 다시 그려지면 고른 것과 스크롤이 날아간다.
let drawnView = null;
// 건수·gate 경고는 탭을 옮길 때마다 다시 읽는다 — 야간 사이클이 옮긴 뒤에도 Pool 로 돌아오면 전 숫자가 남아 있었다.
let drawnTab = null;

function render() {
    document.querySelectorAll('#queryGuardTabs [data-tab]').forEach(function (a) {
        const on = a.getAttribute('data-tab') === S.tab;
        a.classList.toggle('tabs__tab--active', on);
        a.setAttribute('aria-selected', on ? 'true' : 'false');
    });
    // SQL page 는 목록 판 자리에 선다 — 목록 판은 감출 뿐 지우지 않으므로 돌아오면 고른 것이 그대로다.
    const visible = S.sql != null ? 'sql' : S.tab;
    document.querySelectorAll('#query-guard-pool-content > [data-panel]').forEach(function (panel) {
        const on = panel.getAttribute('data-panel') === visible;
        if (!on && !panel.hidden) keepScroll(panel);
        panel.hidden = !on;
        if (on) restoreScroll(panel);
    });
    if (S.tab !== drawnTab) {
        drawnTab = S.tab;
        loadPoolSummary();
    }
    const view = address(S, { sql: null });
    if (view !== drawnView) {
        drawnView = view;
        SHOW[S.tab]();
    }
    syncSqlPage();
}

function bindTabs() {
    document.querySelectorAll('#queryGuardTabs [data-tab]').forEach(function (a) {
        a.addEventListener('click', function (e) {
            if (!plainClick(e)) return;
            e.preventDefault();
            const tab = a.getAttribute('data-tab');
            if (tab === S.tab) {
                // SQL page 에서 지금 탭을 누르면 그 목록으로 — 조건(state·page)은 주소에 그대로 있다.
                if (S.sql != null) go({ sql: null }, true);
                return;
            }
            go({ tab: tab, state: 'safe', verdict: '', page: 1, run: '', sql: null }, true);
        });
    });

    // 한 SQL 의 page 로 가는 링크 — 목록·이웃·판정 로그·다른 SQL 의 page 어디서 눌러도 같은 자리(?sql=<id>)다. 화면 뿌리에서 받는다 —
    // document 에서 받으면 화면 고르기(core/screens.js)가 먼저 그 `/admin/…` 링크를 집어 화면을 다시 연다.
    document.getElementById('query-guard-pool-content').addEventListener('click', function (e) {
        const link = e.target.closest && e.target.closest('a[data-sql-link]');
        if (!link || !plainClick(e)) return;
        e.preventDefault();
        go({ sql: Number(link.getAttribute('data-sql-link')) }, true);
    });
}

// ===== DB Source =====
// pool 은 DB Source 마다 따로다 — Universe 가 묶은 소스 중 주소(?db=)가 고른 것, 없으면 기본 소스를 상태에 심는다.
// 기본 소스 규칙은 여기 한 곳이다 — 탭은 resolveDbConnectionId() 로 여기서 심은 값만 읽고, null 이면 자기 자리에서 안내한다.
async function initConnection() {
    let failed = false;
    const [conn, sources] = await Promise.all([
        fetchJson('/api/query-guard/current-connection').catch(function (e) {
            console.error('[Query Guard] current-connection lookup failed', e);
            failed = true;
            return null;
        }),
        fetchJson('/api/query-guard/connections').catch(function (e) {
            console.error('[Query Guard] DB Source list lookup failed', e);
            failed = true;
            return [];
        }),
    ]);
    const list = (Array.isArray(sources) ? sources : []).filter(function (s) { return s && s.dbConnectionId != null; });
    const defaultId = conn && conn.id != null ? conn.id : (list.length ? list[0].dbConnectionId : null);
    return { list: list, defaultId: defaultId, failed: failed };
}

// 주소가 고른 소스 — 이 Universe 가 묶지 않은 소스(풀린 소스·남의 링크)면 기본 소스다.
function pickOf(sources) {
    return S.db != null && sources.list.some(function (s) { return s.dbConnectionId === S.db; }) ? S.db : sources.defaultId;
}

function applyConnection(sources) {
    const picked = pickOf(sources);
    // 이 Universe 가 묶지 않은 소스(풀린 소스·남의 링크)나 기본 소스를 가리키는 주소는 비워 적는다 — 기본값은 적지 않는다.
    if (S.db != null && (S.db !== picked || S.db === sources.defaultId)) setAddress({ db: null });
    if (picked != null) setSelectedDbConnection(picked);
    // 한쪽 조회만 실패해도 다른 쪽이 소스를 골랐으면 쓸 수 있다 — 못 골랐을 때만 "미매핑"이 아니라 "조회 실패"다.
    markConnectionLookupFailed(picked == null && sources.failed);
    drawSourcePicker(sources.list, picked, sources.defaultId);
}

let pickerBound = false;
let defaultOfPicker = null;

function drawSourcePicker(list, picked, defaultId) {
    const box = document.getElementById('queryGuardSourcePicker');
    const select = document.getElementById('queryGuardSource');
    if (!box || !select || list.length < 2) return;
    defaultOfPicker = defaultId;
    select.replaceChildren.apply(select, list.map(function (s) {
        const o = document.createElement('option');
        o.value = String(s.dbConnectionId);
        o.textContent = s.label || ('db=' + s.dbConnectionId);
        o.selected = s.dbConnectionId === picked;
        return o;
    }));
    if (!pickerBound) {
        pickerBound = true;
        select.addEventListener('change', function () {
            const id = Number(select.value);
            // 제자리에서 갈아 끼우지 않고 다시 연다 — 고른 행·프로브 판정·차단 기준처럼 앞 소스에 묶인 상태가 탭마다 있어,
            // 하나라도 남으면 다른 소스의 SQL 을 이 소스에 대고 조작한다. 앱은 문서를 다시 열 수 없어 새 주소로 옮기고
            // open() 이 처음 선 화면처럼 다시 세운다(start).
            navigate(href({ db: id === defaultOfPicker ? null : id, sql: null, page: 1 }));
        });
    }
    box.hidden = false;
}

// 처음 섰을 때와 DB Source 가 바뀌었을 때 — web_quvi 가 page 를 새로 연 것처럼 연결을 다시 정하고, 앞 소스에 묶인 탭마다의 상태를
// 비운 뒤(setSelectedDbConnection 의 reset) 모든 판을 처음부터 그린다. 늦게 끝난 앞 시작은 버린다.
let sources = null;
let starting = null;
let startSeq = 0;

function start() {
    const mine = ++startSeq;
    // 연결이 정해진 뒤라야 건수·목록을 부를 수 있다. 주소 변화도 그 뒤에야 받는다 — 먼저 받으면 그사이 누른 탭이 빈 연결로
    // 그려지고, 같은 주소라 다시 그리지 않는다.
    onAddressChange(null);
    starting = initConnection().then(function (found) {
        if (mine !== startSeq) return;
        sources = found;
        applyConnection(found);
        drawnTab = null;
        drawnView = null;
        onAddressChange(render);
        render();
    });
    return starting;
}

function sourceMoved() {
    return !!sources && pickOf(sources) !== getSelectedDbConnectionId();
}

export const QueryGuard = {
    mount: function () {
        bindTabs();
    },
    // 화면이 설 때마다 — 처음이면 시작하고, 주소가 다른 DB Source 를 가리키면(고르기·Schedule 의 DB Source 링크) 처음부터 다시
    // 세운다. 다른 화면에서 돌아왔으면 web_quvi 가 page 를 다시 읽던 것처럼 지금 탭을 다시 읽는다.
    open: function () {
        reread();
        if (!sources || sourceMoved()) return start();
        drawnTab = null;
        drawnView = null;
        render();
        return starting;
    },
    // 같은 화면 안의 뒤로·앞으로 가기 — web_quvi 의 popstate. DB Source 를 넘나드는 뒤로 가기는 web_quvi 에서 page 를 새로 열었다.
    pop: function () {
        reread();
        if (!sources) return starting;
        if (sourceMoved()) return start();
        render();
    }
};
