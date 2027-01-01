/**
 * Pool · Similarity Probe · Verdict Log 세 탭의 배선. 조회 · 검색 · 변경.
 *
 * safe/candidate/blocked 는 API 의 state 와 열만 다르고 목록·page·상세가 같다 — 화면 3벌이 아니라
 * pool/descriptors.js 한 벌 + 공용 렌더러다. 상태는 탭이 아니라 조건 줄의 filter 이고 주소(?state=)에 산다.
 *
 * Similarity Probe 는 조회와 변경 사이의 경첩이다 — 목록을 훑다가 행동하는 게 아니라, SQL 을 날려보고 그
 * 판정 결과에서 등록/제외로 넘어간다. 한 SQL 의 page 에서 "Search with this SQL" 이 SQL 을 실어 이 탭을 연다.
 *
 *   pool/pool-state.js       선택·검증 유효기간 · core/query-guard-nav.js 탭·상태·page(주소)
 *   pool/cell-format.js      셀 렌더러 · verdict-badges.js 판정·상태 배지 · descriptors.js  세 목록의 차이
 *   pool/row-select.js       고르기·bulkbar · list.js     목록·page
 *   pool/sql-page.js         한 SQL 의 page — 이력 전부·판정이 견준 이웃(?sql=<id>)
 *   pool/sql-actions.js      demote/requeue/delete · 일괄 · 직접 등록
 *   pool/probe.js            유사도 검색(판정만 — 실측은 채팅의 MCP 도구) · gate-threshold.js 차단 기준
 *   pool/verdict-log.js      판정 로그 · summary.js      건수·경고
 */
import { registerConnectionReset } from '../core/query-guard-state.js';
import { S, go, plainClick } from '../core/query-guard-nav.js';
import { selected } from '../pool/pool-state.js';
import { syncBulkControls, clearSelection, setAllSelected, togglePicked } from '../pool/row-select.js';
import { loadPool, bindPager } from '../pool/list.js';
import { loadLogs } from '../pool/verdict-log.js';
import { loadPoolSummary } from '../pool/summary.js';
import { probeEl } from '../pool/probe-dom.js';
import { runProbeSearch, hasProbe, clearProbe, prefillProbe, showProbeResult } from '../pool/probe.js';
import { loadOperatingPoint, renderOpState, resetOpToSaved, trialThreshold,
         saveOperatingPoint, clearOperatingPoint, clearSavedOp } from '../pool/gate-threshold.js';
import { runBulk, openInjectForm } from '../pool/sql-actions.js';

let poolBound = false;
let probeBound = false;
let logBound = false;

/** 조건 줄의 링크(상태·판정)를 화면 안에서 받는다. 링크라 새 탭·공유는 그대로 산다. */
function bindFilterLinks(containerId, attr, field) {
    document.getElementById(containerId).addEventListener('click', function (e) {
        const a = e.target.closest('a[' + attr + ']');
        if (!a || !plainClick(e)) return;
        e.preventDefault();
        const patch = { page: 1, sql: null };
        patch[field] = a.getAttribute(attr);
        go(patch, true);
    });
}

function bindPool() {
    if (poolBound) return;
    poolBound = true;
    bindFilterLinks('poolState', 'data-state', 'state');
    bindPager('pool');
    document.getElementById('poolRefresh').addEventListener('click', function () { loadPool(); loadPoolSummary(); });
    document.getElementById('btn-inject-safe').addEventListener('click', openInjectForm);

    // 고르기 — 표는 매번 다시 그려지므로 위임 하나로 받는다. 머리 체크박스도 매번 다시 그려진다.
    document.getElementById('poolTableWrap').addEventListener('change', function (e) {
        const box = e.target;
        if (box.id === 'poolAll') setAllSelected(box.checked);
        else if (box.hasAttribute('data-pick')) togglePicked(box);
    });
    document.querySelectorAll('#poolBulk [data-bulk]').forEach(function (btn) {
        btn.addEventListener('click', function () {
            const kind = btn.getAttribute('data-bulk');
            if (kind === 'none') clearSelection();
            else runBulk(kind);
        });
    });
}

function bindProbe() {
    if (probeBound) return;
    probeBound = true;
    // 검색·상위 K 도 슬라이더의 시험값을 싣는다 — 저장값으로 판정하면 결과 줄이 슬라이더·상태 줄(시험값)과 어긋난다.
    probeEl('probe-search').addEventListener('click', function () { Loading.button(this, runProbeSearch(trialThreshold())); });
    probeEl('probe-clear').addEventListener('click', function () {
        probeEl('probe-sql').value = '';
        showProbeResult(false);
        clearProbe();
    });
    probeEl('probe-k').addEventListener('change', function () { if (hasProbe()) runProbeSearch(trialThreshold()); });

    // input = 라벨·저장버튼만(드래그 중 요청 폭주 방지), change = 손 뗀 시점에 서버 재판정.
    const slider = probeEl('probe-threshold');
    slider.addEventListener('input', function () {
        probeEl('probe-threshold-value').textContent = parseFloat(slider.value).toFixed(2);
        renderOpState();
    });
    slider.addEventListener('change', function () {
        if (hasProbe()) runProbeSearch(parseFloat(slider.value), { keepVerdict: true });
    });
    // 최소 건수는 재판정을 부르지 않는다 — 프로브에 그 override 파라미터를 두지 않았다.
    // 판정 파라미터를 늘리면 "화면이 게이트와 다른 답을 보여줄" 여지만 커진다. 현재 pool 크기는
    // verdict 줄에 safePoolSize/minSafePoolSize 로 이미 나와 있어 눈으로 비교할 수 있다.
    probeEl('probe-min-pool').addEventListener('input', renderOpState);

    probeEl('probe-threshold-reset').addEventListener('click', resetOpToSaved);
    probeEl('probe-op-save').addEventListener('click', function () { saveOperatingPoint(); });
    probeEl('probe-op-clear').addEventListener('click', function () { clearOperatingPoint(); });
}

function bindLog() {
    if (logBound) return;
    logBound = true;
    bindFilterLinks('logVerdict', 'data-verdict', 'verdict');
    bindPager('log');
    document.getElementById('logRefresh').addEventListener('click', loadLogs);
}

export function showPool() {
    bindPool();
    loadPool();
}

export function showProbe() {
    bindProbe();
    loadOperatingPoint();
}

export function showLog() {
    bindLog();
    loadLogs();
}

// 한 SQL 의 page 가 SQL 을 실어 이 탭을 열 때 — 탭이 그려진 뒤에 온다(sql-page.js searchInProbe).
window.addEventListener('query-guard:probe', function (e) {
    bindProbe();
    prefillProbe(e.detail && e.detail.sql);
});

// 연결 전환 시 선택·프로브 결과를 버린다(다른 연결의 판정이 남아 있으면 오독).
registerConnectionReset(function () {
    // 선택도 버린다 — 다른 연결의 id 를 들고 조작을 걸면 화면에 없는 행이 지워진다.
    selected.clear();
    syncBulkControls();
    clearProbe();
    if (document.getElementById('probe-result')) showProbeResult(false);
    // 차단 기준은 연결마다 다르다 — 이전 연결 값을 남겨두면 그 값으로 저장할 수 있다.
    clearSavedOp();
    if (S.tab === 'probe') loadOperatingPoint();
});
