/**
 * Version 화면의 목록 — Main History · Pull Requests · Branches 가 탭이고, 고른 탭 하나가 admin-list 골격으로
 * 화면을 다 쓴다. 탭·검색어·보기·정렬·page·열어 둔 항목은 주소에 산다(version-list-state.js).
 *
 * 행은 링크다 — 누르면 그 항목의 주소로 가고 그 주소가 diff(검토·merge) 창을 연다. 창이 닫히면 주소에서
 * `open` 만 뺀다. 그래서 commit·PR·Branch 하나를 주소로 가리킬 수 있다.
 *
 * web_quvi semantic-layer/version/version-panel.js 의 사본. 다른 것은 넷이다.
 *  - 주소: 브라우저 주소 대신 frame-history 의 주소.
 *  - 사람: 앱은 부른 사람의 userId 를 모른다(역할은 호스트가 말한다, core/roles.js). 내 userId 는 「내 PR」 목록의 이름표에서
 *    읽는다(서버가 그 목록의 제안자를 묻는 사람 자신으로 싣는다) — 내 PR 이 없으면 모르고, 그때 「내 Branch」 보기는 서지 않는다.
 *  - 지금 Branch: 운영자 채널 포인터 대신 version 줄이 아는 연결의 Branch(version/version-bar.js).
 *  - 빠진 손잡이: [전환]·「여기서 Branch」(도구가 없다 — 연결을 옮기지 못하고, CreateBranch 는 main 끝에서만 연다).
 *  - 내보내기: ReadVersions 의 view export 로 읽고, 내려받기는 호스트가 한다(version/export-dialog.js).
 */
import { SG } from '../core/sg-ui.js';
import { SG_ICONS } from '../core/sg-icons.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import { SlModal } from '../core/sl-modal.js';
import { BranchDiffModal, CommitDiffModal, RebasePreviewModal, verdictBadge } from './diff-modal.js';
import { VersionBar } from './version-bar.js';
import { ExportDialog } from './export-dialog.js';
import { bindSort, paginate } from '../shared/table-sort.js';
import { bindRowMenus } from '../shared/row-menu.js';
import { personNameHtml } from '../shared/ops-common.js';
import { frameHistory, frameLocation } from '../core/frame-history.js';
import { canApproveSl, canEditSl } from '../core/roles.js';
import '../shared/time-text.js';
import {
    parseAddress, address, filterHistory, filterPulls, filterBranches, isBehindMain, PAGE_SIZE,
    SORTS, sortOf, sortValue, sortList
} from './version-list-state.js';

var MORE = '<svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true" width="16" height="16"><circle cx="5" cy="12" r="1.8"/>' +
    '<circle cx="12" cy="12" r="1.8"/><circle cx="19" cy="12" r="1.8"/></svg>';

var S = {
    universeId: null, userId: null,
    tab: 'history', q: '', view: '', sort: '', page: 1, open: null,
    history: [], pulls: [], branches: [], closedBranches: [], mine: [], mainVersionId: null,
    // 화면 위 version 줄이 가리키는 Branch(운영자 채널 포인터). main 이거나 못 읽었으면 null.
    activeVersionId: null,
    byId: {}, bound: false, sorter: null, drawn: false,
    // 화면을 가리는 값이지 권한의 근거가 아니다(quvi 가 다시 잰다). Branch 를 만들고 고치는 손잡이는 Editor 에게만, main 되돌리기는
    // Approver·Maintainer 에게만 — init 이 호스트가 말한 역할로 채운다(모르면 다 연다).
    canEdit: true, canRevert: true
};

function t(key, a, b) { return I18n.t(key, a, b); }
function el(id) { return document.getElementById(id); }

function refreshAll(universeId) {
    // 줄이 먼저다 — 목록의 「쓰는 중」 표시가 줄이 다시 읽은 Branch 를 본다. 탐색기는 줄을 듣고 다시 연다(app.js).
    return VersionBar.refresh().catch(function () { return null; }).then(function () { return VersionPanel.render(universeId); });
}

// ===== 주소 =====

function readAddress() {
    var a = parseAddress(frameLocation.search);
    S.tab = a.tab; S.q = a.q; S.view = a.view; S.sort = a.sort; S.page = a.page; S.open = a.open;
}

function go(patch, push) {
    var href = address(S, patch);
    if (push) frameHistory.pushState(null, '', href); else frameHistory.replaceState(null, '', href);
    readAddress();
    draw();
    openFromAddress();
}

// ===== 조각 =====

function iconBtn(cls, id, titleKey, icon, extraAttr, primary) {
    return '<button type="button" class="button button--xs ' + (primary ? 'button--primary' : 'button--dark') + ' ' + cls +
        '" data-version-id="' + id + '"' + (extraAttr || '') + ' title="' + SG.esc(titleKey) + '" aria-label="' + SG.esc(titleKey) + '">' + icon + '</button>';
}

function menuItem(cls, id, label, extraAttr, danger) {
    return '<button type="button" class="menu__item' + (danger ? ' menu__item--danger' : '') + ' ' + cls + '" role="menuitem" data-version-id="' + id + '"' +
        (extraAttr || '') + '>' + SG.esc(label) + '</button>';
}

// 확인 창이 어느 Branch 를 지우는지 말하도록 이름을 단추에 싣는다 — 닫힌 Branch·닫힌 PR 은 byId 에 없다.
function deleteBtn(id, branchName) {
    return iconBtn('sg-close-branch-btn', id, t('semantic_layer.common.delete'), SG_ICONS.trash,
        ' data-branch-name="' + SG.esc(branchName || '') + '"');
}

function linkCell(href, inner, extraCls) {
    if (!href) return '<td class="' + (extraCls || '') + '">' + inner + '</td>';
    return '<td class="row-link-cell ' + (extraCls || '') + '"><a class="row-link" href="' + SG.esc(href) + '">' + inner + '</a></td>';
}

/** 행에 실려 온 {@code names}(userId → 이름)로 사람 하나를 그린다. */
function who(names, userId) {
    return personNameHtml(userId, names && names[userId]);
}

// 시각은 서버 시계(KST)로 적고, 머리의 시각 KST 칩이 그 말을 한다.
function dateCell(dateStr) {
    return TimeText.html(dateStr, { zone: globalThis.QuviServerTime.zone });
}

/** 이 commit 이 어느 PR 에서 왔나 — 제안자·판정·merge 한 사람. merge 로 생긴 commit 에만 있다. */
function renderProvenance(p, names) {
    if (!p) return '';
    var pills = [];
    var proposers = (p.proposers || []).map(function (id) { return who(names, id); }).join(', ');
    pills.push(['neutral', t('sl_version.panel.prov.proposed', proposers || '?')]);
    var approved = (p.reviews || []).filter(function (r) { return r.verdict === 'APPROVED'; })
        .map(function (r) { return who(names, r.reviewerId); });
    pills.push(approved.length
        ? ['green', t('sl_version.panel.prov.approved', approved.join(', '))]
        : ['amber', t('sl_version.panel.prov.noApproval')]);
    if (p.mergedBy) pills.push(['neutral', t('sl_version.panel.prov.merged', who(names, p.mergedBy))]);
    // PR 을 열 때 제목 기본값이 branch 이름이라 대개 pill 과 같다 — 같으면 한 번만 보인다
    var showTitle = p.prTitle && p.prTitle !== p.branchName;
    return '<div class="versions__provenance">' +
        '<span class="pill pill--purple">' + SG.esc(p.branchName || 'PR') + '</span>' +
        pills.map(function (x) { return '<span class="pill pill--' + x[0] + '">' + x[1] + '</span>'; }).join('') +
        (showTitle ? '<span class="sg__version-message" title="' + SG.esc(p.prTitle) + '">' + SG.esc(p.prTitle) + '</span>' : '') +
        '</div>';
}

/** merge commit 메시지에서 branch 이름을 뺀다 — provenance 줄이 이미 보인다. provenance 가 비면 원문. */
function messageWithoutBranch(message, provenance) {
    var name = provenance && provenance.branchName;
    if (!name) return message;
    return message.indexOf(name + ' - ') >= 0
        ? message.replace(name + ' - ', '')
        : message.replace(': ' + name, '');
}

// ===== 행 =====

function headHtml() {
    var cfg = SORTS[S.tab];
    var c = function (k, cls) {
        var attr = (cls ? ' class="' + cls + '"' : '') + (cfg.columns.indexOf(k) < 0 ? ''
            : ' data-sort="' + k + '"' + (cfg.descFirst.indexOf(k) >= 0 ? ' data-sort-default="desc"' : ''));
        return '<th' + attr + '>' + SG.esc(t('sl_version.panel.col.' + k)) + '</th>';
    };
    var actions = '<th class="admin-table__actions">' + SG.esc(t('sl_version.panel.col.actions')) + '</th>';
    if (S.tab === 'pulls') return '<tr>' + c('branch') + c('title') + c('by') + c('opened') + actions + '</tr>';
    if (S.tab === 'branches' && S.view === 'closed') {
        return '<tr>' + c('branch') + c('from') + c('closedReason') + c('closedAt') + c('by') + actions + '</tr>';
    }
    if (S.tab === 'branches') return '<tr>' + c('branch') + c('from') + c('by') + c('date') + actions + '</tr>';
    return '<tr>' + c('version') + c('message') + actions + '</tr>';
}

function historyRow(commit, isCurrent, prevCommit) {
    var id = commit.versionId;
    // 첫 version 은 견줄 이전이 없어 열 곳이 없다 — 링크 없이 둔다
    var href = prevCommit ? address(S, { open: id }) : null;
    var author = who(commit.names, commit.createdBy);
    var date = dateCell(commit.createdAt);
    var label = '<b>v' + SG.esc(commit.version || '?') + '</b>' +
        (isCurrent ? ' <span class="pill pill--green pill--uppercase">' + SG.esc(t('sl_version.panel.current')) + '</span>' : '') +
        '<div class="versions__row-meta">' + [author, date].filter(Boolean).join(' · ') + '</div>';
    var text = commit.message ? messageWithoutBranch(commit.message, commit.provenance) : '';
    var msg = (text ? '<span class="sg__version-message versions__message" title="' + SG.esc(text) + '">' + SG.esc(text) + '</span>' : '') +
        renderProvenance(commit.provenance, commit.names);
    var html = '<tr' + (isCurrent ? ' class="highlighted"' : '') + '>';
    html += linkCell(href, label, 'versions__ver');
    html += linkCell(href, msg, 'cell-wrap cell-wrap--min');
    html += '<td class="admin-table__actions"><span class="versions__actions">';
    if (prevCommit) {
        html += iconBtn('sg-commit-diff-btn', id, t('sl_version.panel.diff'), SG_ICONS.diff,
            ' data-from-id="' + prevCommit.versionId + '" data-label="v' + SG.esc(prevCommit.version) + ' → v' + SG.esc(commit.version) + '"');
    }
    html += iconBtn('sg-export-btn', id, t('sl_version.panel.export'), SG_ICONS.download, ' data-version-label="v' + SG.esc(commit.version || '?') + '"');
    if (!isCurrent && S.canRevert) {
        html += iconBtn('sg-revert-btn', id, t('sl_version.panel.revertTo'), SG_ICONS.undo, ' data-version-num="' + SG.esc(commit.version || '?') + '"');
    }
    html += '</span></td></tr>';
    return html;
}

function pullRow(pr) {
    var id = pr.versionId;
    var href = address(S, { open: id });
    var html = '<tr>';
    html += linkCell(href, '<b>' + SG.esc(pr.branchName || 'branch') + '</b>');
    html += linkCell(href, pr.prTitle ? '<span class="sg__version-message" title="' + SG.esc(pr.prTitle) + '">' + SG.esc(pr.prTitle) + '</span>' : '', 'cell-wrap');
    html += linkCell(href, who(pr.names, pr.createdBy));
    html += linkCell(href, dateCell(pr.prCreatedAt));
    html += '<td class="admin-table__actions"><span class="versions__actions">';
    html += iconBtn('sg-pr-merge-btn', id, t('sl_version.panel.merge'), SG_ICONS.check, '', true);
    // PR 이 열린 branch 도 export 대상 — freeze 는 편집만 막고 읽기는 허용된다.
    html += iconBtn('sg-export-btn', id, t('sl_version.panel.export'), SG_ICONS.download, ' data-version-label="' + SG.esc(pr.branchName || '') + '"');
    if (S.canEdit) html += iconBtn('sg-pr-cancel-btn', id, t('sl_version.panel.cancelPr'), SG_ICONS.x);
    html += '</span></td></tr>';
    return html;
}

/**
 * 내가 제안자인 PR 이 지금 어디 있나 — 사람마다 마지막 판정 전부. 닫은 이유가 맨 앞, 변경 요청·앞선 닫기가 그 의견과
 * 함께 다음, 승인이 뒤다. 아무도 판정하지 않았으면 대기.
 * 제품에는 사람에게 닿는 알림이 없어서 제안자가 답을 아는 자리는 여기다.
 */
function myPrState(pr) {
    var reviews = pr.reviews || [];
    var lines = [];
    if (pr.declined) {
        lines.push(verdictBadge('DECLINED') + ' ' + who(pr.names, pr.declined.reviewerId) + ' — ' + SG.esc(pr.declined.comment || ''));
        // reviews 는 사람마다 마지막 판정이라 닫은 사람의 것은 위의 닫기와 같다 — 두 번 그리지 않는다
        reviews = reviews.filter(function (r) { return !(r.verdict === 'DECLINED' && r.reviewerId === pr.declined.reviewerId); });
    }
    // 다시 열어 올린 PR 의 앞선 닫기도 변경 요청처럼 남아 merge 를 막는다 — 판정한 사람이 더 판정할 수 없게 되면 그 까닭을 붙인다
    reviews.filter(function (r) { return r.verdict === 'CHANGES_REQUESTED' || r.verdict === 'DECLINED'; }).forEach(function (r) {
        lines.push(verdictBadge(r.verdict) + ' ' + who(pr.names, r.reviewerId) + (r.comment ? ' — ' + SG.esc(r.comment) : '') + lapsedNote(r));
    });
    var approved = reviews.filter(function (r) { return r.verdict === 'APPROVED'; }).map(function (r) { return who(pr.names, r.reviewerId) + lapsedNote(r); });
    if (approved.length) lines.push(verdictBadge('APPROVED') + ' ' + approved.join(', '));
    return lines.length
        ? lines.join('<br>')
        : '<span class="status-badge status-badge--neutral">' + SG.esc(t('sl_version.panel.awaitingReview')) + '</span>';
}

function lapsedNote(r) {
    return r.lapsed ? ' <span class="diff__pr-review-lapsed">' + SG.esc(r.lapsed) + '</span>' : '';
}

/** 답이 와서 제안자가 손댈 것이 있는 PR — 닫혔거나 아직 세는 변경 요청·앞선 닫기가 남은 것. */
function needsAttention(pr) {
    return !!pr.declined || (pr.reviews || []).some(function (r) {
        return !r.lapsed && (r.verdict === 'CHANGES_REQUESTED' || r.verdict === 'DECLINED');
    });
}

function myPullRow(pr) {
    var id = pr.versionId;
    // 닫힌 PR 은 열 창이 없다(PR 창은 열린 PR 을 읽는다) — 링크 없이 이유만 보인다
    var href = pr.declined ? null : address(S, { open: id });
    var html = '<tr>';
    html += linkCell(href, '<b>' + SG.esc(pr.branchName || 'branch') + '</b>');
    html += linkCell(href, (pr.prTitle ? '<span class="sg__version-message" title="' + SG.esc(pr.prTitle) + '">' + SG.esc(pr.prTitle) + '</span>' : '')
        + '<div class="versions__provenance">' + myPrState(pr) + '</div>', 'cell-wrap');
    html += linkCell(href, who(pr.names, pr.createdBy));
    html += linkCell(href, dateCell(pr.prCreatedAt));
    html += '<td class="admin-table__actions"><span class="versions__actions">';
    if (pr.declined) {
        // 닫힌 PR 을 치우는 것은 그 branch 를 지우는 것이다 — 지우면 이 목록에서도 빠진다
        if (S.canEdit) html += deleteBtn(id, pr.branchName);
    } else {
        html += iconBtn('sg-pr-merge-btn', id, t('sl_version.panel.merge'), SG_ICONS.check, '', true);
        if (S.canEdit) html += iconBtn('sg-pr-cancel-btn', id, t('sl_version.panel.cancelPr'), SG_ICONS.x);
    }
    html += '</span></td></tr>';
    return html;
}

function branchRow(b, sourceVersionNum, stale) {
    var id = b.versionId;
    var href = address(S, { open: id });
    var from = (sourceVersionNum != null ? '<span class="pill pill--purple">' + SG.esc(t('sl_version.panel.fromVersion', sourceVersionNum)) + '</span>' : '') +
        (stale ? ' <span class="pill pill--amber pill--uppercase" title="' + SG.esc(t('sl_version.panel.behindMainTitle')) + '">' + SG.esc(t('sl_version.panel.behindMain')) + '</span>' : '');
    var inUse = id === S.activeVersionId;
    var html = '<tr' + (inUse ? ' class="highlighted"' : '') + '>';
    // 지금 쓰는 표시는 이름 곁에 선다(main 이력의 현재 표시처럼) — 관리 칸에 두면 그 칸이 모든 줄에서 넓어진다.
    // 메시지는 이름 아래 줄이다 — 칸을 따로 두면 nowrap 칸들에 밀려 두세 글자 폭으로 눌린다
    html += linkCell(href, '<b>' + SG.esc(b.branchName || 'branch') + '</b>' +
        (inUse ? ' <span class="pill pill--green pill--uppercase">' + SG.esc(t('sl_version.panel.inUse')) + '</span>' : '') +
        (b.message ? '<div class="sg__version-message" title="' + SG.esc(b.message) + '">' + SG.esc(b.message) + '</div>' : ''), 'cell-wrap cell-wrap--min');
    html += linkCell(href, from);
    html += linkCell(href, who(b.names, b.createdBy));
    html += linkCell(href, dateCell(b.createdAt));
    html += '<td class="admin-table__actions"><span class="versions__actions">';
    // [전환] 은 없다 — 연결을 다른 Branch 로 옮기는 도구가 없다(version 줄의 고르기가 잠긴 것과 같은 까닭).
    html += '<button type="button" class="button button--xs button--primary" data-diff-main data-version-id="' + id + '">' +
        SG.esc(t('sl_version.panel.diffActions')) + '</button>';
    // 드문 손잡이는 메뉴로 접는다 — 이름 없는 아이콘 넷은 무엇이 어느 것인지 올려 보아야 알았다
    var more = SG.esc(t('sl_version.panel.moreActions'));
    html += '<div class="menu"><button type="button" class="button button--xs button--ghost button--square menu__trigger menu__trigger--icon"' +
        ' aria-haspopup="true" aria-expanded="false" aria-label="' + more + '" data-tooltip="' + more + '">' + MORE + '</button>' +
        '<div class="menu__list" role="menu" hidden>';
    if (stale && S.canEdit) html += menuItem('sg-rebase-btn', id, t('sl_version.panel.rebaseTitle'));
    if (S.canEdit) html += menuItem('sg-edit-branch-btn', id, t('sl_version.panel.editNameDesc'));
    html += menuItem('sg-export-btn', id, t('sl_version.panel.export'), ' data-version-label="' + SG.esc(b.branchName || ('v' + (b.version || '?'))) + '"');
    if (S.canEdit) html += menuItem('sg-close-branch-btn', id, t('semantic_layer.common.delete'), ' data-branch-name="' + SG.esc(b.branchName || '') + '"', true);
    html += '</div></div>';
    html += '</span></td></tr>';
    return html;
}

/** 왜 닫혔나(HTML) — 규칙이 닫았으면 그때의 일수, 사람이 닫았으면 그 사람. 이 칸이 생기기 전에 닫힌 것은 비어 있다. */
function closedReason(b) {
    if (b.closedIdleDays != null) return SG.esc(t('sl_version.panel.closedByRule', b.closedIdleDays));
    if (b.closedBy) return t('sl_version.panel.closedByUser', who(b.names, b.closedBy));
    return '';
}

/**
 * 닫힌 Branch — 행은 링크가 아니다(닫힌 사본은 열어 비교하지 않고, 다시 열거나 지운다). 되돌릴 수 있는 "다시 열기"만
 * 바로 서고, 되돌릴 수 없는 영구 삭제는 메뉴 안에 둔다 — 나란히 두면 같은 무게의 두 선택지로 읽힌다.
 */
function closedBranchRow(b, sourceVersionNum) {
    var id = b.versionId;
    var from = sourceVersionNum != null ? '<span class="pill pill--purple">' + SG.esc(t('sl_version.panel.fromVersion', sourceVersionNum)) + '</span>' : '';
    var reason = closedReason(b);
    var html = '<tr>';
    html += linkCell(null, '<b>' + SG.esc(b.branchName || 'branch') + '</b>' +
        (b.message ? '<div class="sg__version-message" title="' + SG.esc(b.message) + '">' + SG.esc(b.message) + '</div>' : ''), 'cell-wrap');
    html += linkCell(null, from);
    html += linkCell(null, reason ? '<span class="pill pill--neutral">' + reason + '</span>' : '');
    html += linkCell(null, dateCell(b.closedAt));
    html += linkCell(null, who(b.names, b.createdBy));
    html += '<td class="admin-table__actions"><span class="versions__actions">';
    if (S.canEdit) {
        html += '<button type="button" class="button button--xs button--primary sg-reopen-branch-btn" data-version-id="' + id + '" title="' +
            SG.esc(t('sl_version.panel.reopenTitle')) + '">' + SG.esc(t('sl_version.panel.reopen')) + '</button>';
        html += deleteBtn(id, b.branchName);
    }
    html += '</span></td></tr>';
    return html;
}

// ===== 그리기 =====

function viewOptions() {
    if (S.tab === 'history') return [['', 'all'], ['30d', 'last30'], ['90d', 'last90']];
    // 내 userId 를 모르면 「내 것」 으로 거를 수 없다 — 빈 목록을 「없다」 로 읽게 두지 않고 칸을 세우지 않는다.
    if (S.tab === 'branches') return [['', 'all']].concat(S.userId ? [['mine', 'mine']] : []).concat([['behind', 'behind'], ['closed', 'closed']]);
    if (S.tab === 'pulls') return [['', 'all'], ['mine', 'mine']];
    return [];
}

function filtered() {
    if (S.tab === 'pulls') return filterPulls(S.view === 'mine' ? S.mine : S.pulls, S.q);
    if (S.tab === 'branches' && S.view === 'closed') return filterBranches(S.closedBranches, S.q, '', { userId: S.userId, mainVersionId: S.mainVersionId });
    if (S.tab === 'branches') return filterBranches(S.branches, S.q, S.view, { userId: S.userId, mainVersionId: S.mainVersionId });
    return filterHistory(S.history, S.q, S.view, Date.now());
}

// 탭 선택과 조건 줄은 자료 없이 주소만으로 선다 — init 이 읽기 전에 먼저 세운다. 읽은 뒤에야 서면 고른 탭 없이
// 기다리게 되고, 늦게 끼어든 보기 칸이 검색칸·[검색]·[초기화]를 오른쪽으로 민다.
function drawChrome() {
    document.querySelectorAll('#versionsTabs [data-tab]').forEach(function (a) {
        var active = a.dataset.tab === S.tab;
        a.classList.toggle('tabs__tab--active', active);
        if (active) a.setAttribute('aria-selected', 'true'); else a.removeAttribute('aria-selected');
    });
    var search = el('vpSearch');
    if (search && search.value !== S.q) search.value = S.q;
    var view = el('vpView');
    if (view) {
        var opts = viewOptions();
        view.hidden = opts.length === 0;
        view.innerHTML = opts.map(function (o) {
            return '<a class="segmented__option' + (S.view === o[0] ? ' segmented__option--active' : '') + '" href="' +
                SG.esc(address(S, { view: o[0], page: 1, open: null })) + '" data-view="' + o[0] + '">' + SG.esc(t('sl_version.panel.filter.' + o[1])) +
                // 읽기 전에는 닫힌 Branch 수를 모른다 — 0 은 "없다" 로 읽히므로 자리만 두고 showLoading 이 원을 넣는다
                (o[0] === 'closed' ? '<span class="tabs__count" data-closed-count>' + (S.drawn ? S.closedBranches.length : '') + '</span>' : '') + '</a>';
        }).join('');
    }
}

function draw() {
    drawChrome();
    var counts = { history: S.history.length, pulls: S.pulls.length, branches: S.branches.length };
    document.querySelectorAll('[data-tab-count]').forEach(function (s) { s.textContent = counts[s.dataset.tabCount]; });
    var attention = S.mine.filter(needsAttention).length;
    var badge = el('vpPullsAttention');
    if (badge) {
        badge.hidden = attention === 0;
        badge.textContent = t('sl_version.panel.needsYou', attention);
    }

    // 목록 — 정렬한 뒤 자른다
    var versionNumById = {};
    S.history.forEach(function (c) { versionNumById[c.versionId] = c.version; });
    var rows = sortList(S.tab, filtered(), S.sort, { versionNumById: versionNumById });
    var pg = paginate(rows, S.page, PAGE_SIZE);
    el('vpCount').textContent = String(pg.total);
    // 좁히지 않은 목록의 건수는 탭 줄이, 닫힌 Branch 의 건수는 그 보기 칸이 이미 말한다.
    var countWrap = el('vpCountWrap');
    if (countWrap) countWrap.hidden = !S.q && (!S.view || S.view === 'closed');
    el('vpHead').innerHTML = headHtml();
    if (S.sorter) S.sorter.set(sortOf(S.tab, S.sort));

    var html = '';
    if (S.tab === 'history') {
        var all = S.history;
        pg.rows.forEach(function (c) {
            var i = all.indexOf(c);
            html += historyRow(c, i === 0, i < all.length - 1 ? all[i + 1] : null);
        });
    } else if (S.tab === 'pulls') {
        pg.rows.forEach(function (pr) { html += S.view === 'mine' ? myPullRow(pr) : pullRow(pr); });
    } else if (S.view === 'closed') {
        pg.rows.forEach(function (b) { html += closedBranchRow(b, versionNumById[b.sourceVersionId]); });
    } else {
        pg.rows.forEach(function (b) {
            html += branchRow(b, versionNumById[b.sourceVersionId], isBehindMain(b, S.mainVersionId));
        });
    }
    el('vpRows').innerHTML = html;

    var empty = pg.total === 0;
    el('vpTableWrap').hidden = empty;
    el('vpEmpty').hidden = !empty;
    if (empty) {
        var closedView = S.tab === 'branches' && S.view === 'closed';
        var myPullsView = S.tab === 'pulls' && S.view === 'mine';
        var total = closedView ? S.closedBranches.length : myPullsView ? S.mine.length : counts[S.tab];
        el('vpEmptyText').textContent = total === 0
            ? t(S.tab === 'pulls' ? (myPullsView ? 'sl_version.panel.noMyPullRequests' : 'sl_version.panel.noPullRequests') : closedView ? 'sl_version.panel.noClosedBranches' : S.tab === 'branches' ? 'sl_version.panel.noBranches' : 'sl_version.panel.noHistory')
            : t('sl_version.panel.noMatch');
    }

    // page 바
    el('vpPageInfo').textContent = t('sl_version.panel.pageInfo', pg.page, pg.pages);
    el('vpPrev').disabled = pg.page <= 1;
    el('vpNext').disabled = pg.page >= pg.pages;
    S.page = pg.page;

    bindRows();
}

// ===== 행 조작 =====

function on(cls, handler) {
    // `[` 로 시작하면 속성 선택자 — 스타일이 없는 손잡이는 class 대신 속성으로 건다
    document.querySelectorAll('#vpRows ' + (cls.charAt(0) === '[' ? cls : '.' + cls)).forEach(function (btn) {
        btn.addEventListener('click', function (e) {
            // 메뉴 항목의 click 은 표 몸통까지 올라가야 메뉴가 닫힌다
            if (!btn.classList.contains('menu__item')) e.stopPropagation();
            handler(parseInt(btn.dataset.versionId, 10), btn);
        });
    });
}

function bindRows() {
    var universeId = S.universeId;
    var byId = S.byId;

    on('sg-commit-diff-btn', function (id, btn) {
        CommitDiffModal.show(parseInt(btn.dataset.fromId, 10), id, btn.dataset.label || t('sl_version.panel.commitDiff'));
    });
    on('sg-export-btn', function (id, btn) { ExportDialog.show(id, btn.dataset.versionLabel || ''); });
    on('sg-revert-btn', function (id, btn) {
        var vnum = btn.dataset.versionNum;
        SG.confirmAction(t('sl_version.panel.revertConfirm', vnum),
            function () { return SemanticLayerAPI.revertMain(id); },
            t('sl_version.panel.reverted', vnum),
            function () { refreshAll(universeId); });
    });
    on('sg-pr-merge-btn', function (id) { openItem(id, true); });
    on('sg-pr-cancel-btn', function (id) {
        SG.confirmAction(t('sl_version.panel.cancelPrConfirm'),
            function () { return SemanticLayerAPI.cancelPullRequest(id); },
            t('sl_version.panel.prCancelled'),
            function () { refreshAll(universeId); });
    });
    on('[data-diff-main]', function (id) { openItem(id, true); });
    on('sg-edit-branch-btn', function (id) { VersionPanel.editBranch(universeId, byId[id] || { versionId: id }); });
    on('sg-reopen-branch-btn', async function (id) {
        try {
            await SemanticLayerAPI.reopenBranch(id);
            SemanticUtils.showAlert(t('sl_version.panel.branchReopened'), 'success');
            refreshAll(universeId);
        } catch (err) {
            SemanticUtils.showAlert(err.message, 'error');
        }
    });
    on('sg-close-branch-btn', function (id, btn) {
        var message = t('sl_version.panel.deleteBranchConfirm', btn.dataset.branchName || ('#' + id));
        // version 줄의 Branch 를 지우면 포인터가 갈 곳을 잃어 main 으로 돌아간다 — 지우기 전에 말한다
        if (id === S.activeVersionId) message += ' ' + t('sl_version.panel.deleteActiveBranchNote');
        SG.confirmAction(message,
            function () { return SemanticLayerAPI.deleteVersion(id); },
            t('sl_version.panel.branchDeleted'),
            function () { refreshAll(universeId); },
            null,
            { danger: true, confirmLabel: t('semantic_layer.common.delete') });
    });
    on('sg-rebase-btn', function (id) {
        if (!byId[id]) return;
        RebasePreviewModal.show(byId[id], S.mainVersionId, function () { refreshAll(universeId); });
    });
    // 행 링크 — 같은 화면에서 연다. 새 탭·새 창도 frame 밖에 그 화면이 없다(core/screens.js 와 같다).
    document.querySelectorAll('#vpRows a.row-link').forEach(function (a) {
        a.addEventListener('click', function (e) {
            if (e.button !== 0) return;
            e.preventDefault();
            go(parseAddress(a.getAttribute('href')), true);
        });
    });
}

/** 주소의 `open` 이 가리키는 항목의 창을 연다. 창이 닫히면 주소에서 `open` 을 뺀다. */
function openFromAddress() {
    if (S.open == null) return;
    openItem(S.open, false);
}

function openItem(id, pushAddress) {
    var item = S.byId[id];
    if (!item || item._tab !== S.tab) {
        if (!pushAddress) frameHistory.replaceState(null, '', address(S, { open: null }));
        S.open = null;
        return;
    }
    if (pushAddress && S.open !== id) {
        frameHistory.pushState(null, '', address(S, { open: id }));
        S.open = id;
    }
    var universeId = S.universeId;
    var before = document.body.children.length;
    if (S.tab === 'history') {
        var i = S.history.indexOf(item);
        var prev = i >= 0 && i < S.history.length - 1 ? S.history[i + 1] : null;
        if (!prev) { SemanticUtils.showAlert(t('sl_version.panel.noPrevious'), 'info'); S.open = null; frameHistory.replaceState(null, '', address(S)); return; }
        CommitDiffModal.show(prev.versionId, item.versionId, 'v' + prev.version + ' → v' + item.version);
    } else if (S.tab === 'pulls') {
        BranchDiffModal.show(item.versionId, item.branchName || 'PR', function () { refreshAll(universeId); },
            { isPR: true, prTitle: item.prTitle || '', prDescription: item.prDescription || '' });
    } else {
        BranchDiffModal.show(item.versionId, item.branchName || 'branch', function () { refreshAll(universeId); });
    }
    watchClose(before);
}

/** 창은 body 끝에 붙고 닫히면 떨어진다 — 떨어지는 순간 주소의 `open` 을 걷는다. */
function watchClose(countBefore) {
    var modal = document.body.children.length > countBefore ? document.body.lastElementChild : null;
    if (!modal || !modal.classList.contains('modal')) return;
    var obs = new MutationObserver(function () {
        if (document.body.contains(modal)) return;
        obs.disconnect();
        if (S.open != null) {
            S.open = null;
            frameHistory.replaceState(null, '', address(S));
        }
    });
    obs.observe(document.body, { childList: true });
}

// ===== 조건 줄·탭 =====

function bindChrome() {
    if (S.bound) return;
    S.bound = true;
    bindRowMenus(el('vpRows'));
    document.querySelectorAll('#versionsTabs [data-tab]').forEach(function (a) {
        a.addEventListener('click', function (e) {
            if (e.button !== 0) return;
            e.preventDefault();
            // 내 PR 에 답이 왔다는 칩을 누르면 그 PR 들로 곧장 간다
            var mine = e.target.closest('#vpPullsAttention') ? 'mine' : '';
            go({ tab: a.dataset.tab, q: '', view: mine, sort: '', page: 1, open: null }, true);
        });
    });
    var view = el('vpView');
    if (view) {
        view.addEventListener('click', function (e) {
            var a = e.target.closest('a[data-view]');
            if (!a) return;
            e.preventDefault();
            go({ view: a.dataset.view, page: 1, open: null }, true);
        });
    }
    // 머리는 draw 가 탭마다 다시 그리고 그때 set 으로 그 탭의 정렬을 되살린다 — 여기 defaultSort 는 bindSort 의
    // 필수 값일 뿐 쓰이지 않는다(set 에 늘 열을 넘긴다).
    S.sorter = bindSort(el('vpHead'), {
        sort: sortOf(S.tab, S.sort),
        defaultSort: SORTS[S.tab].defaultSort,
        onChange: function (next) { go({ sort: sortValue(S.tab, next), page: 1, open: null }, true); }
    });
    function search() { go({ q: (el('vpSearch').value || '').trim(), page: 1, open: null }, true); }
    el('vpSearchBtn').addEventListener('click', search);
    el('vpSearch').addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); search(); } });
    el('vpResetBtn').addEventListener('click', function () { go({ q: '', view: '', page: 1, open: null }, true); });
    el('vpPrev').addEventListener('click', function () { go({ page: S.page - 1, open: null }, true); });
    el('vpNext').addEventListener('click', function () { go({ page: S.page + 1, open: null }, true); });
}

// ===== 자료 =====

// 조작 뒤 render 가 겹쳐 돌 수 있다 — 가장 나중에 시작한 것만 S 에 쓰고 그린다.
var loadSeq = 0;

/**
 * 내 PR 목록의 이름표에서 나를 찾는다 — 서버는 줄마다 묻는 사람 자신과 판정한 사람들의 이름을 싣는다. 판정한 사람을 빼고 남는 하나가
 * 나다. 내 PR 이 없거나 하나로 좁혀지지 않으면 null.
 */
function meOf(myPulls) {
    var me = null;
    var unsure = false;
    (myPulls || []).forEach(function (pr) {
        var reviewers = {};
        (pr.reviews || []).forEach(function (r) { reviewers[r.reviewerId] = true; });
        if (pr.declined) reviewers[pr.declined.reviewerId] = true;
        var left = Object.keys(pr.names || {}).filter(function (id) { return !reviewers[id]; });
        if (left.length !== 1 || (me && me !== left[0])) unsure = true;
        else me = left[0];
    });
    return unsure ? null : me;
}

async function load(universeId, mine) {
    var results = await Promise.all([
        SemanticLayerAPI.getMainHistory(universeId),
        SemanticLayerAPI.listBranches(universeId, 'ACTIVE'),
        SemanticLayerAPI.listPullRequests(universeId),
        SemanticLayerAPI.listBranches(universeId, 'CLOSED'),
        // 내 PR 의 판정은 덧붙는 것이라 못 읽어도 목록은 선다
        SemanticLayerAPI.listMyPullRequests(universeId).catch(function () { return []; }),
        // 지금 쓰는 줄 표시도 덧붙는 것이다 — 못 읽으면 표시 없이 선다
        VersionBar.load().catch(function () { return null; })
    ]);
    if (mine !== loadSeq) return false;
    S.history = results[0] || [];
    S.branches = (results[1] && results[1].branches) || [];
    S.pulls = results[2] || [];
    S.closedBranches = (results[3] && results[3].branches) || [];
    S.userId = S.userId || meOf(results[4]);
    S.mine = (results[4] || []).map(function (pr) { pr.createdBy = S.userId; return pr; });
    var active = VersionBar.current() || results[5];
    S.activeVersionId = active && !active.isMain && active.versionId ? active.versionId : null;
    // main = history 의 첫 줄(version DESC)
    S.mainVersionId = S.history.length ? S.history[0].versionId : null;
    S.byId = {};
    S.history.forEach(function (c) { c._tab = 'history'; S.byId[c.versionId] = c; });
    S.pulls.forEach(function (p) { p._tab = 'pulls'; S.byId[p.versionId] = p; });
    S.branches.forEach(function (b) { b._tab = 'branches'; S.byId[b.versionId] = b; });
    return true;
}

function showLoading() {
    el('vpHead').innerHTML = '';
    el('vpRows').innerHTML = Loading.rowHtml(6);
    el('vpTableWrap').hidden = false;
    el('vpEmpty').hidden = true;
    // 읽는 동안 건수를 0 으로 두지 않는다 — 0 은 "없다" 로 읽힌다.
    countSpots().forEach(function (n) { Loading.into(n, { inline: true }); });
}

function countSpots() {
    return Array.from(document.querySelectorAll('#vpCount, [data-tab-count], [data-closed-count]'));
}

export const VersionPanel = {
    /** 화면 진입 — 주소를 읽고, 조건 줄·탭을 잇고, 자료를 받아 그린다. */
    init: async function (universeId, userId) {
        S.universeId = universeId;
        S.userId = userId || null;
        S.canEdit = canEditSl();
        S.canRevert = canApproveSl();
        readAddress();
        bindChrome();
        drawChrome();
        await VersionPanel.render(universeId);
        openFromAddress();
    },

    /** 앱의 화면 줄로 다시 들어왔다 — web_quvi 가 페이지를 다시 열 때처럼 주소를 읽고 자료를 다시 받는다. */
    reopen: async function (universeId) {
        readAddress();
        drawChrome();
        await VersionPanel.render(universeId);
        openFromAddress();
    },

    /** 같은 화면 안의 뒤로·앞으로 가기 — web_quvi 의 popstate 그대로, 자료는 다시 받지 않는다. */
    pop: function () {
        readAddress();
        draw();
        openFromAddress();
    },

    /** 자료를 다시 받아 지금 주소 그대로 다시 그린다 (조작 뒤 새로고침). */
    render: async function (universeId) {
        if (!el('vpRows')) return;
        S.universeId = universeId;
        var mine = ++loadSeq;
        if (!S.drawn) showLoading();
        try {
            if (await load(universeId, mine)) { S.drawn = true; draw(); }
        } catch (err) {
            if (mine !== loadSeq) return;
            // 처음 읽기가 실패하면 건수는 모른다는 표시다 — 원을 두면 아직 읽는 줄 안다.
            if (!S.drawn) countSpots().forEach(function (n) { n.textContent = '—'; });
            el('vpHead').innerHTML = '';
            el('vpRows').innerHTML = '<tr><td colspan="6">' + Loading.failHtml(err.message, { center: true }) + '</td></tr>';
        }
    },

    createBranch: function (universeId) {
        return branchForm(universeId, null, null);
    },

    /**
     * 화면 머리의 규칙 표시 — 켜져 있으면 일수, 아니면 "꺼짐". 규칙을 고치는 창은 없다: 규칙은 정리 때마다 여러 Branch 를 한꺼번에
     * 닫는 일이라 사람이 채팅에서 시키고, 에이전트가 EditVersions(area branchAutoClose)의 카드로 닫힐 Branch 를 보이고 묻는다.
     * 규칙을 못 읽으면 아무것도 세우지 않는다.
     */
    showAutoCloseState: async function (universeId) {
        var info = el('vpAutoCloseInfo');
        if (!info) return;
        var rule;
        try {
            rule = await SemanticLayerAPI.getBranchAutoClose(universeId);
        } catch (err) {
            info.hidden = true;
            return;
        }
        var on = rule && rule.idleDays != null;
        info.innerHTML = SG.esc(t('sl_version.panel.autoClose.title')) + ' <span class="pill ' + (on ? 'pill--green' : 'pill--neutral') + '">'
            + SG.esc(on ? t('sl_version.panel.autoClose.stateOn', rule.idleDays) : t('sl_version.panel.autoClose.stateOff')) + '</span>';
        info.hidden = false;
    },

    /**
     * 생성 후 이름·변경 내용 편집. PR 이 열린 branch 는 서버가 거부한다(freeze) — PR 탭에는
     * 이 버튼을 두지 않는다.
     */
    editBranch: function (universeId, branch) {
        SlModal.show({
            title: t('sl_version.panel.editBranch'),
            fields: [
                { name: 'branchName', label: t('sl_version.panel.branchName'), value: branch.branchName || '', placeholder: 'yourname-description' },
                { name: 'message', label: t('sl_version.panel.changes'), type: 'textarea', value: branch.message || '', placeholder: t('sl_version.panel.changesPlaceholder') }
            ],
            onSave: async function (data) {
                await SemanticLayerAPI.updateBranch(branch.versionId, (data.branchName || '').trim(), data.message || '');
                SemanticUtils.showAlert(t('sl_version.panel.branchUpdated'), 'success');
                refreshAll(universeId);
            }
        });
    }
};

/**
 * 새 Branch 폼 — main 끝에서. 이름이 비면 저장하지 않는다. CreateBranch 는 main 끝에서 열고 연결을 그리로 옮긴다 — web_quvi 가 만든
 * 뒤 포인터를 옮기던 것을 한 번에 한다. 연결이 이미 Branch 위면 만들지 않고 그 이름을 말한다(그 말을 창에 띄운다). 과거 commit 에서
 * 여는 길(sourceVersionId)은 도구가 받지 않는다.
 */
function branchForm(universeId, sourceVersionId, versionNum) {
    SlModal.show({
        title: sourceVersionId ? t('sl_version.panel.newBranchFrom', versionNum) : t('sl_version.panel.newBranch'),
        fields: [
            { name: 'branchName', label: t('sl_version.panel.branchName'), value: '', placeholder: 'yourname-description' },
            { name: 'message', label: t('sl_version.panel.branchMessage'), type: 'textarea', value: '', placeholder: t('sl_version.panel.changesPlaceholder') }
        ],
        onSave: async function (data) {
            var name = (data.branchName || '').trim();
            if (!name) {
                var empty = new Error(t('sl_version.fork.nameRequired'));
                empty.field = 'branchName';
                throw empty;
            }
            var created = await SemanticLayerAPI.createBranch(name, data.message || '');
            if (created && created.created === false) throw new Error(created.message || name);
            // 새 Branch 는 거기서 일하려고 만든다 — 도구가 연결을 그리로 옮겼다(머리줄은 refreshAll 이 다시 읽는다).
            var label = (created && created.branch) || name;
            var moved = !!(created && created.created);
            var msg = sourceVersionId ? t('sl_version.panel.branchCreatedFrom', versionNum, label) : t('sl_version.panel.branchCreated', label);
            SemanticUtils.showAlert(moved ? msg + ' ' + t('sl_version.panel.branchNowActive') : msg, 'success');
            refreshAll(universeId);
        }
    });
}
