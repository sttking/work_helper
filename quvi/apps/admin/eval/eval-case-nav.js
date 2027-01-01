/**
 * web_quvi eval/eval/eval-case-nav.js 의 사본 — Eval Cases 목록 위 도구 모음의 분류. 목록과 같은 거르기를 건 Eval Case 전부를
 * 분류 축으로 묶어 분류 메뉴에 보이고, 목록의 각 행에 그 행의 묶음 이름을 단다.
 *
 * 묶음은 분류(ReadEval classify)가 정한다: Models = 쓰는 테이블 집합, Near-duplicates = 리터럴만 다른 SQL, Feature = SQL 기능, Turns = 턴 수,
 * Pass level = Pass 단계. 묶음을 고르면 목록이 그 묶음들의 합집합으로 좁아지고, "이 Branch 가 바꾼 묶음" 은 Branch 의 변경이 닿는
 * Eval Case 로(ReadEval reach), Element 거르기(`table`·`column`)는 gold SQL 이 그 Element 를 딛는 Eval Case 로
 * (ReadEval reach) 좁힌다. 분류 메뉴가 세는 것이 곧 목록의 모집단이다 — page 로 자르지 않을 뿐이다.
 *
 * 분류·좁히기 집합은 영속 cache 가 없다 — 분류는 갱신(refresh) 한 번 안에서만 다시 쓰고, 좁히기 집합은 갱신마다 다시 묻는다.
 * 다른 것: 색인(web_quvi `/case-index`)은 같은 거르기의 목록 읽기(ReadEval cases)이고, Effort Preset 켬(web_quvi `/api/admin/settings`)은
 * ReadVersions 의 설정 영역(area settings)이다. [보이는 것 실행 | ▾ 실행 방식] 은 없다 — 실행은 채팅에서 에이전트가 한다(#10790).
 */
import { classifyAxisOf, casesAddress } from './eval-address.js';
import { indexFilter, indexRow } from './eval-list-filter.js';
import { EvalUIHelpers } from './eval-ui-helpers.js';
import { EvalFilters } from './eval-filters.js';
import { EvalCases } from './eval-cases.js';
import { EvalAPI } from '../core/eval-api.js';

const S = {
    versionId: null,
    index: null,            // [{id, displayNo, inputQuestion, followUps}] — 목록과 같은 거르기
    indexKey: null,
    byId: new Map(),
    classify: {},           // axis → response
    classifiedNow: new Set(), // 이번 갱신 단위에서 이미 물은 축 — 분류는 이 단위 안에서만 다시 쓴다(TI-I13)
    changed: null,          // {names, ids:Set} — 이 Branch 의 변경이 닿는 Eval Case. main 이면 비어 있다
    elementIds: null,       // Set — table·column 의 Element 를 딛는 Eval Case
    elementKey: null,       // elementIds 가 답하는(또는 묻고 있는) Element
    changedFailed: false,   // changed 를 읽지 못했다 — 비워 두어 다음 갱신이 다시 묻는다
    elementFailedKey: null, // 읽지 못한 Element — 위와 같다
    changedSeq: 0,          // 갱신이 겹치면 마지막 물음의 답만 쓴다 — 늦게 온 앞 답은 낡은 참조다
    elementSeq: 0,
    loading: new Map(),     // version:axis → 진행 중인 분류 요청
    classifyFailed: new Set(), // 이번 version 에서 마지막 물음이 실패한 축
    presets: null,          // {versionId, on, stale} — 그 version 이 Effort Preset 을 켰나. 모르면(null) 고르기를 막지 않는다
    seq: 0
};

// 건수를 아직 모를 때 건수 자리에 서는 것
const WAITING = '–';

function F() { return EvalFilters; }
function addr() { return F().getAddress(); }
function esc(s) { return DOMUtils.escapeHtml(s == null ? '' : String(s)); }
function t(key, ...args) { return I18n.t(key, ...args); }
function activeVersionId() {
    const n = parseInt(EvalUIHelpers.getVersionId(), 10);
    return isNaN(n) ? null : n;
}
function isMainActive() {
    const v = EvalUIHelpers.activeVersion();
    return !!v && v.isMain;
}

function resetForVersion(versionId) {
    if (S.versionId === versionId) return;
    S.versionId = versionId;
    S.index = null; S.indexKey = null; S.byId = new Map();
    S.classify = {}; S.classifyFailed = new Set(); S.changed = null; S.elementIds = null; S.elementKey = null;
    S.changedFailed = false; S.elementFailedKey = null;
}

// 고른 run 은 서버만 풀 수 있다 — 빼면 목록은 그 run 의 Eval Case 인데 "보이는 것 실행" 은 전부를 센다(indexFilter 가 싣는다).
function indexQuery(a) {
    return S.versionId + ':' + JSON.stringify(indexFilter(a));
}

async function loadIndex(a) {
    const key = indexQuery(a);
    if (S.indexKey === key && S.index) return S.index;
    const seq = ++S.seq;
    const list = await EvalAPI.evalCases(Object.assign(indexFilter(a), { versionId: EvalUIHelpers.viewVersionId() }));
    if (seq !== S.seq) return S.index;
    S.index = (list.tests || []).map(indexRow);
    S.indexKey = key;
    S.byId = new Map(S.index.map(r => [r.id, r]));
    return S.index;
}

async function loadClassify(by) {
    const axis = classifyAxisOf(by);
    if (!axis || S.classifiedNow.has(axis)) return S.classify[axis] || null;
    // 같은 축을 묻는 중이면 그 답을 같이 기다린다 — null 을 돌려주면 부른 쪽(거의 같은 케이스 등)은 다시 그릴 길이 없다
    const key = S.versionId + ':' + axis;
    if (S.loading.has(key)) return S.loading.get(key);
    const pending = fetchClassify(axis).finally(() => S.loading.delete(key));
    S.loading.set(key, pending);
    return pending;
}

async function fetchClassify(axis) {
    const v = S.versionId;
    try {
        const data = await EvalAPI.classify(axis, EvalUIHelpers.viewVersionId());
        if (v === S.versionId) { S.classify[axis] = data; S.classifiedNow.add(axis); S.classifyFailed.delete(axis); }
        return data;
    } catch (e) {
        if (v === S.versionId) S.classifyFailed.add(axis);
        EvalUIHelpers.showAlert(t('eval_main.filter.classificationError', e.message), 'failure');
        return null;
    }
}

/** Effort Preset 을 꺼 둔 version 에서는 Pass 단계가 판정에 걸리지 않는다 — run 이 단계 없이 돈다. */
async function loadPresetSwitch() {
    const v = S.versionId;
    if (S.presets && S.presets.versionId === v && !S.presets.stale) return;
    try {
        const settings = await EvalAPI.versionSettings();
        if (v === S.versionId) S.presets = { versionId: v, on: settings.version.effortPresetEnabled === true };
    } catch (e) {
        // 못 읽으면 칩을 그대로 둔다 — 걸리지 않은 단계는 run 이 경고로 알린다
    }
    syncPassLevelPills();
}

const NOTHING_CHANGED = { names: [], ids: new Set() };

async function loadChanged() {
    const seq = ++S.changedSeq;
    if (isMainActive()) { S.changed = NOTHING_CHANGED; return S.changed; }
    const v = S.versionId;
    const current = () => v === S.versionId && seq === S.changedSeq;
    try {
        const data = await EvalAPI.branchChangeReach();
        if (current()) {
            S.changed = { names: (data && data.matchedOn) || [], ids: new Set((data && data.evalCaseIds) || []) };
            S.changedFailed = false;
        }
    } catch (e) {
        EvalUIHelpers.showAlert(t('eval_explorer.nav.diffFailed', e.message), 'failure');
        // 빈 집합으로 두면 읽지 못한 것이 "바꾼 것이 없다" 로 읽히고, 앞 답을 남기면 낡은 범위가 지금 것으로 읽힌다
        if (current()) { S.changed = null; S.changedFailed = true; }
    }
    return S.changed;
}

function elementKeyOf(a) {
    return a.table && a.column ? (a.table + '.' + a.column).toLowerCase() : null;
}

async function loadElement(a) {
    const key = elementKeyOf(a);
    // 앞 Element 의 집합을 남기면 새 Element 를 받는 동안 앞 것으로 좁힌다
    if (S.elementKey !== key) S.elementIds = null;
    S.elementKey = key;
    const seq = ++S.elementSeq;
    const v = S.versionId;
    const current = () => v === S.versionId && seq === S.elementSeq;
    try {
        const data = await EvalAPI.columnReach(a.table, a.column);
        if (current()) { S.elementIds = new Set((data && data.evalCaseIds) || []); S.elementFailedKey = null; }
    } catch (e) {
        EvalUIHelpers.showAlert(t('eval_explorer.nav.elementFailed', e.message), 'failure');
        if (current()) { S.elementIds = null; S.elementFailedKey = key; }
    }
    return S.elementIds;
}

function touchesBranch(id) {
    return !!S.changed && S.changed.ids.has(id);
}

/** 고른 좁히기의 재료(분류·Branch 변경·Element 참조)가 아직 없다 — 받는 중이거나 받지 못했다. */
function scopePending(a) {
    const axis = classifyAxisOf(a.by);
    return !!((axis && a.groups.length && !S.classify[axis]) || (a.changed && !S.changed) || (a.table && a.column && !S.elementIds));
}

function changedUnread(a) {
    return a.changed && !S.changed && S.changedFailed;
}

function elementUnread(a) {
    const key = elementKeyOf(a);
    return !!key && !S.elementIds && S.elementFailedKey === key;
}

/** 받지 못한 재료를 말하는 문장들. 받는 중이기만 하면 비어 있다. */
function unreadNotes(a) {
    const axis = classifyAxisOf(a.by);
    const notes = [];
    if (axis && a.groups.length && !S.classify[axis] && S.classifyFailed.has(axis)) notes.push(t('eval_explorer.nav.classificationUnavailable'));
    if (changedUnread(a)) notes.push(t('eval_explorer.nav.changedUnavailable'));
    if (elementUnread(a)) notes.push(t('eval_explorer.nav.elementUnavailable'));
    return notes;
}

/** 목록을 좁히는 Eval Case id 집합. 좁히는 것이 없으면 null(거르지 않음), 재료가 아직 없으면 빈 집합. */
function scopeIds() {
    const a = addr();
    const axis = classifyAxisOf(a.by);
    const groups = axis ? a.groups : [];
    const restricts = groups.length > 0 || a.changed || (a.table && a.column);
    if (!restricts || !S.index) return null;
    // 재료가 없다고 거르지 않으면 고른 묶음 밖의 Eval Case 까지 보이고 "보이는 것 실행" 이 그것까지 돌린다
    if (scopePending(a)) return new Set();
    const cls = axis ? S.classify[axis] : null;
    const groupSet = new Set(groups);
    const out = new Set();
    S.index.forEach(r => {
        if (groups.length && !groupSet.has(cls.evalCaseIdToGroupKey ? cls.evalCaseIdToGroupKey[r.id] : null)) return;
        if (a.changed && !touchesBranch(r.id)) return;
        if (a.table && a.column && !S.elementIds.has(r.id)) return;
        out.add(r.id);
    });
    return out;
}

function displayNoOf(id) {
    const r = S.byId.get(id);
    return r ? r.displayNo : null;
}

function groupLabel(key) {
    if (key === 'unclassified') return t('eval_explorer.group.unclassified');
    if (key === 'no-semantic-table') return t('eval_explorer.group.noSemanticTable');
    if (key === 'single-turn') return t('eval_explorer.group.singleTurn');
    if (key === 'level-unset') return t('eval.passLevel.none');
    const level = /^level-(none|low|medium|high)$/.exec(key || '');
    if (level) return t('common.effortPreset.' + level[1]);
    const m = /^multiturn-(\d+)$/.exec(key || '');
    if (m) return t('eval_explorer.group.multiTurn', parseInt(m[1], 10) + 1);
    const axis = classifyAxisOf(addr().by);
    const g = axis && S.classify[axis] ? (S.classify[axis].groups || []).find(x => x.groupKey === key) : null;
    return g ? (g.label || g.groupKey) : key;
}

function visibleByStatus(id) {
    return EvalFilters.matchesStatus(id);
}

function hrefFor(patch) {
    const a = Object.assign({}, addr(), patch);
    return casesAddress(F().casesRoot(), a);
}

/** 최신 결과를 아직 받지 못했다 — 이때 store 가 비어 있는 것은 "돌리지 않았다" 가 아니라 "아직 모른다" 다. */
function resultsPending() {
    return EvalCases.resultsPending();
}

/** 지금 분류·거르기에 드는 Eval Case. */
let shownIds = [];

function render() {
    const list = document.getElementById('evalNavList');
    if (!list) return;
    const a = addr();
    renderHead(a);
    const axis = classifyAxisOf(a.by);
    const cls = axis ? S.classify[axis] : null;
    renderRowGroups(axis, cls);
    syncPassLevelPills();
    if (!S.index) {
        Loading.into(list);
        renderStatusCounts(null);
        renderListReading(true);
        return;
    }
    renderListReading(false);
    const scope = scopeIds();
    const inScope = S.index.filter(r => !scope || scope.has(r.id));
    const pending = resultsPending();
    renderStatusCounts(scopePending(a) ? null : inScope, pending);
    const rows = inScope.filter(r => visibleByStatus(r.id));
    shownIds = rows.map(r => r.id);
    // 판정으로 거른 목록은 결과가 와야 정해진다 — 오기 전의 건수는 거짓이다.
    const countKnown = !scopePending(a) && (!pending || a.status === 'all');
    let html = '<button type="button" class="eval__nav-all' + (a.groups.length ? '' : ' eval__nav-all--active') + '" data-group-clear>'
        + esc(t('eval_explorer.nav.all')) + ' <span class="eval__nav-count">' + (countKnown ? rows.length : WAITING) + '</span></button>';
    if (scopePending(a)) {
        const notes = unreadNotes(a);
        html += notes.length ? notes.map(note => '<p class="eval__nav-empty">' + esc(note) + '</p>').join('') : Loading.html();
    } else if (!rows.length) {
        html += '<p class="eval__nav-empty">' + esc(t('eval_explorer.nav.empty')) + '</p>';
    } else if (axis && !cls) {
        html += Loading.html();
    } else if (axis) {
        const byKey = new Map();
        rows.forEach(r => {
            const k = (cls.evalCaseIdToGroupKey && cls.evalCaseIdToGroupKey[r.id]) || 'unclassified';
            if (!byKey.has(k)) byKey.set(k, []);
            byKey.get(k).push(r);
        });
        const selected = new Set(a.groups);
        // 묶음을 고른 동안 나머지 묶음은 흐리게 서서 더 고를 수 있다.
        const order = (cls.groups || []).map(g => g.groupKey).filter(k => byKey.has(k) || selected.has(k));
        byKey.forEach((_, k) => { if (order.indexOf(k) < 0) order.push(k); });
        const all = S.index.filter(r => visibleByStatus(r.id));
        order.forEach(k => {
            const members = byKey.get(k) || [];
            const inGroup = all.filter(r => ((cls.evalCaseIdToGroupKey && cls.evalCaseIdToGroupKey[r.id]) || 'unclassified') === k);
            const picked = selected.has(k);
            const collapsed = selected.size > 0 && !picked;
            if (a.changed && !inGroup.some(r => touchesBranch(r.id)) && !picked) return;
            html += '<label class="form__checklist-item eval__nav-group' + (collapsed ? ' eval__nav-group--muted' : '') + '">'
                + '<input type="checkbox" data-group-key="' + esc(k) + '"' + (picked ? ' checked' : '')
                + ' aria-label="' + esc(t('eval_explorer.nav.pickGroup', groupLabel(k))) + '">'
                + '<span class="eval__nav-group-name" title="' + esc(groupLabel(k)) + '">' + esc(groupLabel(k)) + '</span>'
                + '<span class="eval__nav-count">' + (collapsed ? inGroup.length : members.length) + '</span></label>';
        });
    }
    list.innerHTML = html;
    const crumb = document.getElementById('evalCaseCrumbGroup');
    if (crumb && a.no != null && cls) {
        // 번호가 아니라 연 케이스의 id 로 찾는다 — 다른 곳의 삭제로 번호가 당겨졌으면 그 번호는 다른 케이스다
        const id = crumb.closest('[data-eval-case]').dataset.evalCaseId;
        const r = S.index.find(x => String(x.id) === id);
        const k = r && cls.evalCaseIdToGroupKey ? cls.evalCaseIdToGroupKey[r.id] : null;
        crumb.textContent = k ? ' / ' + groupLabel(k) : '';
    }
}

/**
 * 색인을 받는 동안 서버가 그린 빈 목록은 「없음」이 아니라 「읽는 중」이다 — 건수 칩(–)과 같은 말을 하도록 본문은 읽는 중 줄로,
 * 탭 머리의 0 은 기다림(–)으로 바꾼다. 행이 있는 목록의 건수는 서버가 센 것이라 그대로 둔다. 탭 머리 건수는 여기만 쓴다.
 */
function renderListReading(on) {
    const container = document.getElementById('evalListContainer');
    if (!container) return;
    const empty = container.querySelector('.data-grid__empty:not([data-list-reading])');
    let note = container.querySelector('[data-list-reading]');
    if (on && empty) {
        empty.hidden = true;
        if (!note) empty.insertAdjacentHTML('afterend', '<div class="data-grid__empty" data-list-reading>' + Loading.html({ center: true }) + '</div>');
    } else {
        if (note) note.remove();
        if (empty) empty.hidden = false;
    }
    const count = document.getElementById('evalCasesCount');
    if (!count) return;
    const frag = container.querySelector('.eval__list-fragment');
    const listView = document.getElementById('evalListView');
    if (frag && frag.dataset.totalElements != null) count.textContent = on && empty ? WAITING : frag.dataset.totalElements;
    // 연 Eval Case 에서 목록으로 돌아와 목록을 받는 동안 탭 머리에 남은 것은 앞서 센 수다 — 지운 Eval Case 를 센 채 서 있게 된다.
    else if (!frag && listView && !listView.hidden) count.textContent = WAITING;
}

/**
 * 판정 칩마다 지금 분류·거르기에 드는 Eval Case 의 건수를 단다. 아직 모르면(null) 기다림(–)으로 둔다 — 0 과 「모름」은 다르다.
 * 결과를 아직 받지 못했으면(awaiting) 전체 건수만 적고 판정별 칸은 기다림(–)으로 둔다.
 */
function renderStatusCounts(rows, awaiting) {
    const group = document.getElementById('evalFilterStatusGroup');
    if (!group) return;
    const counts = { all: 0 };
    if (rows) rows.forEach(r => {
        counts.all++;
        const k = F().statusOf(r.id);
        if (k) counts[k] = (counts[k] || 0) + 1;
    });
    group.querySelectorAll('[data-status]').forEach(opt => {
        const slot = opt.querySelector('.segmented__count');
        if (!slot) return;
        if (!rows) slot.textContent = WAITING;
        else if (awaiting && opt.dataset.status !== 'all') slot.textContent = WAITING;
        else slot.textContent = String(counts[opt.dataset.status] || 0);
    });
}

/**
 * Effort Preset 을 꺼 둔 version 에서는 Run 이 단계 없이 돌아 Pass 단계가 판정에 걸리지 않는다 — 단계 색 칩이면 그 단계로
 * 판정되는 줄 안다. 회색 「걸리지 않음」으로 바꾸고, 서버가 그린 색·글은 처음 만질 때 적어 두었다가 켠 version 에서 되돌린다.
 * web_quvi 는 실행 방식 판(그 판은 채팅으로 갔다)과 함께 맞췄다.
 */
function syncPassLevelPills() {
    const off = !!S.presets && S.presets.versionId === S.versionId && !S.presets.on;
    document.querySelectorAll('[data-pass-level-pill]').forEach(p => {
        if (p.dataset.onClass === undefined) {
            p.dataset.onClass = p.className;
            p.dataset.onText = p.textContent;
            p.dataset.onTip = p.dataset.tooltip || '';
        }
        p.className = off ? 'pill pill--neutral' : p.dataset.onClass;
        p.textContent = off ? t('eval.passLevel.caseLabelOff', t('common.effortPreset.' + p.dataset.passLevelPill)) : p.dataset.onText;
        p.dataset.tooltip = off ? t('eval.passLevel.pillTipOff') : p.dataset.onTip;
    });
}

/**
 * 목록의 각 행에 그 행의 묶음 이름을 칩으로 단다. 묶는 기준이 없으면 분류 칸째 접고, 분류를 아직 못 받았으면 기다림(–)을 둔다.
 * 이름이 여럿인 묶음(쓰는 테이블 집합·SQL 기능 집합)은 이름마다 칩이고, 칸에는 첫 이름만 서서 나머지는 +N 으로 접는다.
 */
function renderRowGroups(axis, cls) {
    const container = document.getElementById('evalListContainer');
    if (!container) return;
    container.dataset.grouped = axis ? 'true' : 'false';
    container.querySelectorAll('[id^="eval-group-slot-"]').forEach(slot => {
        const id = parseInt(slot.id.substring('eval-group-slot-'.length), 10);
        const key = cls && cls.evalCaseIdToGroupKey ? (cls.evalCaseIdToGroupKey[id] || 'unclassified') : null;
        if (key == null) {
            slot.textContent = WAITING;
            slot.title = '';
            return;
        }
        const label = groupLabel(key);
        // 여러 이름의 묶음은 key 가 곧 label 이고 쉼표로 이어져 있다
        const names = label === key && key.indexOf(',') >= 0 ? key.split(',') : [label];
        slot.title = names.join(', ');
        slot.innerHTML = '<span class="pill pill--neutral eval__group-pill">' + esc(names[0]) + '</span>'
            + (names.length > 1 ? '<span class="pill pill--neutral eval__group-more">+' + (names.length - 1) + '</span>' : '');
    });
}

function renderHead(a) {
    const axisBox = document.getElementById('evalNavAxis');
    if (axisBox) {
        axisBox.querySelectorAll('[data-axis]').forEach(opt => {
            const on = opt.dataset.axis === a.by;
            opt.classList.toggle('segmented__option--active', on);
            opt.setAttribute('aria-current', on ? 'true' : 'false');
            opt.setAttribute('href', hrefFor({ by: opt.dataset.axis, groups: [], changed: opt.dataset.axis === 'none' ? false : a.changed }));
        });
    }
    const trigger = document.getElementById('evalGroupLabel');
    if (trigger) {
        const what = !a.groups.length ? t('eval_explorer.nav.all')
            : a.groups.length === 1 ? groupLabel(a.groups[0]) : t('eval_explorer.nav.groupsPicked', a.groups.length);
        trigger.textContent = t('eval_explorer.nav.groupLabel', what);
    }
    const changed = document.getElementById('evalNavChanged');
    if (changed) {
        changed.checked = !!a.changed;
        const unavailable = a.by === 'none' || isMainActive();
        changed.disabled = unavailable;
        const wrap = document.getElementById('evalNavChangedWrap');
        if (wrap) wrap.setAttribute('data-tooltip', t(isMainActive()
            ? 'eval_explorer.nav.changed.onMain' : 'eval_explorer.nav.changed.tooltip'));
    }
    const status = document.getElementById('evalNavStatus');
    if (status) {
        const parts = [];
        if (a.groups.length) parts.push(esc(t('eval_main.filter.groupStatus', a.groups.length, scopePending(a) ? WAITING : scopeCount()))
            + ' <button type="button" class="button button--ghost button--xs" data-filter-remove="groups">' + esc(t('eval.filter.groups.none')) + '</button>');
        if (a.changed && S.changed) parts.push(esc(S.changed.names.length
            ? t('eval_explorer.nav.changedTables', S.changed.names.join(', ')) : t('eval_explorer.nav.changedNone')));
        if (changedUnread(a)) parts.push(esc(t('eval_explorer.nav.changedUnavailable')));
        if (elementUnread(a)) parts.push(esc(t('eval_explorer.nav.elementUnavailable')));
        status.innerHTML = parts.join('<br>');
    }
}

function scopeCount() {
    const s = scopeIds();
    return s ? s.size : 0;
}

/** 거르기·축이 바뀌면 재료를 맞추고 다시 그린다. */
async function refresh() {
    const v = activeVersionId();
    if (!v) { render(); return; }
    resetForVersion(v);
    // 분류와 좁히기 집합은 부르는 그때의 Semantic Layer·Eval Case 를 따른다 — 갱신마다 새로 묻는다. 그사이 그리는 동안은 앞 답을 쓴다.
    S.classifiedNow = new Set();
    const a = addr();
    const presets = loadPresetSwitch();
    try {
        await loadIndex(a);
    } catch (e) {
        EvalUIHelpers.showAlert(t('eval_explorer.nav.indexFailed', e.message), 'failure');
        S.index = S.index || [];
    }
    render();
    const needs = [presets];
    if (classifyAxisOf(a.by)) needs.push(loadClassify(a.by));
    if (a.changed) needs.push(loadChanged());
    if (a.table && a.column) needs.push(loadElement(a));
    await Promise.all(needs);
    render();
}

// 거르기가 같아도 Eval Case 가 늘거나 줄면 색인이 낡는다 — 색인만 다시 받는다(분류는 refresh 가 늘 다시 묻는다)
function reload() {
    S.indexKey = null;
    // 받는 동안 낡은 색인으로 건수를 세우지 않는다 — 지운 Eval Case 가 몇 초 더 센 채 남는다
    S.index = null;
    render();
    return refresh();
}

function invalidate() {
    S.versionId = null;
    resetForVersion(activeVersionId());
}

function onClick(e) {
    const pick = e.target.closest('input[data-group-key]');
    if (pick) {
        const a = addr();
        const key = pick.dataset.groupKey;
        const groups = pick.checked ? a.groups.concat([key]) : a.groups.filter(g => g !== key);
        F().setAddress({ groups: Array.from(new Set(groups)), no: null });
        return;
    }
    if (e.target.closest('[data-group-clear]')) {
        F().setAddress({ groups: [], no: null });
        return;
    }
    const axis = e.target.closest('#evalNavAxis [data-axis]');
    if (axis && !e.metaKey && !e.ctrlKey && e.button === 0) {
        e.preventDefault();
        const by = axis.dataset.axis;
        F().setAddress({ by: by, groups: [], changed: by === 'none' ? false : addr().changed });
        return;
    }

}

function onChange(e) {
    if (e.target.id === 'evalNavChanged') F().setAddress({ changed: e.target.checked, no: null });
}

// 다시 보이면(다른 탭에서 Eval Case·Semantic Layer·Settings 를 고치고 돌아옴) 색인·묶음과 Effort Preset 켬이 낡았다 — 화면이 부른다.
function onVisible() {
    // 받는 동안은 앞 색인으로 그려 둔다 — 비우면 돌아올 때마다 건수가 – 로 깜빡인다
    S.indexKey = null;
    if (S.presets) S.presets.stale = true;
    return refresh();
}

/** 화면이 처음 설 때 한 번 — 손잡이는 화면 뿌리에. version 줄이 다시 읽으면 화면이 refresh 를 부른다. */
function init(root) {
    root.addEventListener('click', onClick);
    root.addEventListener('change', onChange);
    F().subscribe((state, kind) => { if (kind !== 'open') refresh(); else render(); });
}

export const EvalCaseNav = {
    init, onVisible, scopeIds, displayNoOf, groupLabel, invalidate, render, refresh, reload,
    ensureLoaded: () => refresh(),
    shownIds: () => shownIds.slice(),
    // 묶음으로 케이스를 고르는 자리는 그때 다시 묻는다
    classification: (by) => { const axis = classifyAxisOf(by); if (axis) S.classifiedNow.delete(axis); return loadClassify(by); },
    indexRow: (displayNo) => (S.index || []).find(r => r.displayNo === displayNo) || null
};
