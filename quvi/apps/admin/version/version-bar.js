/**
 * 지금 설 Branch 를 말하는 줄 — web_quvi operations/version-bar.js 의 사본이고, 화면이 어느 version 을 여는지(web_quvi
 * semantic-layer.js 의 refreshVersion)도 여기서 정한다. 다른 것은 셋이다.
 *  - 지금 Branch: web_quvi 는 운영자 채널 포인터를 읽었다. 앱은 연결이 선 version(ReadVersions view activeBranch)을 Branch 목록에서
 *    찾는다. 둘 중 하나라도 못 읽으면 지금 Branch 는 모르는 것이다(null) — main 으로 덮지 않고, 줄이 오류와 「다시 시도」를 세운다.
 *  - 고르기: web_quvi 는 운영자 채널 포인터를 REST 로 옮기고 페이지를 다시 읽었다. 앱은 EditVersions switchBranch 로 연결의 Branch 를
 *    옮기고(사람이 직접 한 호출이라 서버가 받는다 — 호스트가 한 번 묻는다) 지금 화면을 다시 연다. 배포가 사람의 호출을 가르지 않으면
 *    서버가 거절하고, 줄은 아직 서 있는 Branch 로 돌아간다.
 *  - 복사 단추는 없다: frame 은 클립보드에 쓸 수 없다. merge·rebase 단추는 web_quvi 처럼 Version 화면과 같은 창을 연다 — merge 는
 *    Approver·Maintainer 에게, rebase 는 Editor 에게만 선다(호스트가 말한 역할, core/roles.js).
 */
import { SemanticLayerAPI } from '../core/sl-api.js';
import { setCurrent } from '../core/branch-write.js';
import { guard, el, esc, infoTip } from '../shared/ops-common.js';
import { BranchDiffModal, RebasePreviewModal } from './diff-modal.js';
import { isBehindMain } from './version-list-state.js';
import { canApproveSl, canEditSl } from '../core/roles.js';
import { Screens } from '../core/screens.js';

var active = null;
var loading = null;
var failed = false;
var mainVersionId = null;
var liveById = {};
var changeListeners = [];

async function load() {
    failed = false;
    var both = await Promise.all([
        guard(function () { return SemanticLayerAPI.listBranches(); }, I18n.t('ops.versionBar.branchesLoadFailed')),
        guard(function () { return SemanticLayerAPI.getActiveVersionId(); }, I18n.t('ops.versionBar.activeLoadFailed'))
    ]);
    var branches = both[0];
    var pinned = both[1];
    var main = branches && branches.main;
    var live = (branches && branches.branches) || [];
    mainVersionId = main ? main.versionId : null;
    liveById = {};
    live.forEach(function (b) { liveById[b.versionId] = b; });
    // guard 는 실패를 undefined 로 돌려준다 — null 은 Version 이 아직 없는 Universe 의 답이다.
    if (!branches || pinned === undefined) {
        failed = true;
        active = null;
        setCurrent({ versionId: null, branchName: null, isMain: false });
        paintFailed(I18n.t(branches ? 'ops.versionBar.activeLoadFailed' : 'ops.versionBar.branchesLoadFailed'));
        return active;
    }
    // PR 이 열린 branch 도 산 version 이다 — 화면은 그것을 읽기 전용으로 연다. merge·close 된 Branch 면(목록에 없음) main 이다.
    var onBranch = pinned != null && live.filter(function (b) { return String(b.versionId) === String(pinned); })[0];
    active = onBranch
        ? { versionId: onBranch.versionId, branchName: onBranch.branchName || ('#' + onBranch.versionId), isMain: false, status: onBranch.status }
        : { versionId: main ? main.versionId : null, branchName: null, isMain: true, status: 'ACTIVE' };
    setCurrent(active);
    paint(live);
    return active;
}

function paintFailed(message) {
    var select = el('versionBarSelect');
    if (!select) return;
    select.innerHTML = '<option value="">' + esc(message) + '</option>';
    select.value = '';
    select.disabled = true;
    select.classList.add('version-bar__select--failed');
    ['versionBarBadge', 'versionBarMerge', 'versionBarRebase'].forEach(function (id) {
        var node = el(id);
        if (node) node.hidden = true;
    });
    var retryBtn = el('versionBarRetry');
    if (retryBtn) retryBtn.hidden = false;
}

function paint(live) {
    var select = el('versionBarSelect');
    if (!select) return;
    select.classList.remove('version-bar__select--failed');
    var retryBtn = el('versionBarRetry');
    if (retryBtn) retryBtn.hidden = true;
    var options = ['<option value="">main</option>'].concat(live.map(function (b) {
        return '<option value="' + esc(b.versionId) + '" data-status="' + esc(b.status) + '">' + esc(b.branchName || ('#' + b.versionId)) + '</option>';
    }));
    select.innerHTML = options.join('');
    applySelection();
    // 읽기 전에는 잠겨 있다(index.html) — 지금 Branch 를 모른 채 고르면 어디서 옮기는지 모른다.
    select.disabled = false;
    // 이름은 select 가 말한다 — 뱃지는 "지금 main 이 아니다" 라는 경고만 하고, main 에서는 서지 않는다.
    el('versionBarBadge').hidden = active.isMain;
    var merge = el('versionBarMerge');
    if (merge) merge.hidden = active.isMain || !canApproveSl();
    var rebase = el('versionBarRebase');
    if (rebase) rebase.hidden = active.isMain || !canEditSl() || !behind();
}

function applySelection() {
    var select = el('versionBarSelect');
    if (select && active) select.value = active.isMain ? '' : String(active.versionId);
}

async function switchTo(value) {
    var versionId = value ? Number(value) : mainVersionId;
    // 옮긴 뒤 화면을 다시 여니 고치던 것은 사라진다 — 옮기기 전에 묻는다. 옮기고 나서 머물면 화면과 연결의 Branch 가 갈린다.
    if (window.UnsavedGuard && !await window.UnsavedGuard.confirmLeave()) {
        applySelection();
        return;
    }
    var moved = false;
    await guard(function () {
        return SemanticLayerAPI.switchBranch(versionId).then(function () { moved = true; });
    }, I18n.t('ops.versionBar.switchFailed'));
    if (!moved) {
        // 연결은 옮겨지지 않았다 — 이미 고른 칸으로 바뀐 select 를 아직 서 있는 Branch 로 되돌린다.
        applySelection();
        return;
    }
    if (window.UnsavedGuard) window.UnsavedGuard.leaveAgreed();
    loading = load();
    await loading;
    // 지금 화면이 보고 있던 정본이 바뀌었다 — 부분 갱신으로 어긋난 상태를 남기느니 다시 연다.
    await Screens.reopen();
}

// 화면은 Branch 를 모른 채 섰다 — 알게 되면 고르기처럼 다시 연다.
async function retry() {
    if (window.UnsavedGuard && !await window.UnsavedGuard.confirmLeave()) return;
    var button = el('versionBarRetry');
    button.disabled = true;
    loading = load();
    var known = await loading;
    button.disabled = false;
    if (!known) return;
    if (window.UnsavedGuard) window.UnsavedGuard.leaveAgreed();
    await Screens.reopen();
}

/**
 * 지금 branch 를 판 뒤 main 이 더 나아갔는가. PR 이 열린 branch 는 rebase 가 거절하므로(freeze) 묻지 않는다.
 * 목록에 아직 없는 branch(agent 가 방금 연 것)는 지금 main 에서 났으니 뒤처질 수 없다.
 */
function behind() {
    var b = active && liveById[active.versionId];
    return !!b && b.status === 'ACTIVE' && isBehindMain(b, mainVersionId);
}

// rebase 는 main 에서 무엇이 넘어오는지 보고 한다 — Version 화면의 Branch 목록과 같은 창을 연다.
function rebase() {
    var b = active && liveById[active.versionId];
    if (!b) return;
    RebasePreviewModal.show(b, mainVersionId, function () { VersionBar.refresh(); });
}

/**
 * merge 는 diff 를 보고 한다 — Version 화면의 Branch 목록과 같은 창(부분 선택 포함)을 연다. merge 된 Branch 는 죽었다 — 연결은
 * 다음 도구 호출에서 서버가 main 으로 옮기고, 줄은 다시 읽어 그것을 그린다.
 */
function merge() {
    if (!active || active.isMain || !active.versionId) return;
    BranchDiffModal.show(active.versionId, active.branchName || ('#' + active.versionId), function () { VersionBar.refresh(); });
}

function bindButtons() {
    var mergeBtn = el('versionBarMerge');
    if (mergeBtn && !mergeBtn.dataset.bound) {
        mergeBtn.dataset.bound = 'true';
        var icon = mergeBtn.querySelector('.version-bar__merge-icon');
        if (icon && window.ICONS) icon.innerHTML = window.ICONS.diff;
        mergeBtn.addEventListener('click', merge);
    }
    var select = el('versionBarSelect');
    if (select && !select.dataset.bound) {
        select.dataset.bound = 'true';
        select.addEventListener('change', function (ev) { switchTo(ev.target.value); });
    }
    var rebaseBtn = el('versionBarRebase');
    if (rebaseBtn && !rebaseBtn.dataset.bound) {
        rebaseBtn.dataset.bound = 'true';
        rebaseBtn.addEventListener('click', rebase);
    }
    var retryBtn = el('versionBarRetry');
    if (retryBtn && !retryBtn.dataset.bound) {
        retryBtn.dataset.bound = 'true';
        retryBtn.addEventListener('click', retry);
    }
}

function changed(v) {
    changeListeners.forEach(function (fn) {
        try { fn(v); } catch (err) { console.warn('[VersionBar] listener failed:', err); }
    });
    return v;
}

/**
 * web_quvi semantic-layer.js 의 openVersion — main 도 편집 어포던스를 갖는다(첫 저장이 Branch 를 묻는다). 읽기 전용인 것은 PR 이 열린
 * Branch 와, Semantic Layer Editor 가 아닌 사람의 화면이다(web_quvi `canEditSl`). load(editable, info) 는 탐색기를 여는 쪽이다.
 * v 가 null(지금 Branch 를 모른다)이면 이름 없이 읽기 전용으로 연다 — 까닭은 version 줄이 말한다.
 */
export function openVersion(v, load) {
    if (!v) {
        SemanticLayerAPI.setVersion(null, false);
        if (el('slFrozenNotice')) el('slFrozenNotice').hidden = true;
        return load(false, { name: null, isMain: false });
    }
    SemanticLayerAPI.setVersion(v.versionId, v.isMain);
    var frozen = v.status === 'PR_OPEN';
    // 편집 단추가 없는 까닭을 말한다 — 말없이 단추만 사라지면 고장으로 읽힌다.
    var notice = el('slFrozenNotice');
    if (notice) notice.hidden = !frozen;
    return load(!frozen && canEditSl(), { name: v.isMain ? 'main' : v.branchName, isMain: v.isMain });
}

export const VersionBar = {
    /** 처음 한 번 읽는다 — 다시 부르면 같은 답을 주고, 못 읽었으면 다시 읽는다. → { versionId, branchName, isMain, status }, 못 읽으면 null */
    load: function () {
        bindButtons();
        if (!loading || failed) loading = load();
        return loading;
    },
    /** 쓰기가 Branch 를 열었거나 Version 화면이 Branch 를 바꿨다 — 목록과 지금 Branch 를 다시 읽고 듣는 쪽에 알린다. */
    refresh: function () {
        bindButtons();
        loading = load().then(changed);
        return loading;
    },
    /** refresh 가 다시 읽은 Branch 를 받는다 — 화면이 그 version 으로 다시 연다(app.js). */
    onChange: function (fn) { changeListeners.push(fn); },
    current: function () { return active; },
    /** 고르기 곁의 한 줄 — `help` 는 i 를 눌러 읽는 자세한 말. null 이면 걷는다. 화면이 바뀌면 app.js 가 걷으므로 화면은 설 때마다 적는다. */
    note: function (text, help) {
        var box = el('versionBarNote');
        if (!box) return;
        box.hidden = !text;
        box.innerHTML = text ? '<span class="version-bar__note-text">' + esc(text) + '</span>' + infoTip(help) : '';
    }
};
