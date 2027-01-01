/**
 * Semantic Context 탭 — SQL_AGENT 에 실리는 Universe 의 Memory·Skill. 목록·항목 하나의 페이지·편집.
 *
 * 이 층의 존재 이유는 Semantic Layer 와 [[인용]] 으로 묶인다는 것이다 — 본문의 인용은 그 노드의 페이지로 가는 칩이고,
 * 인용의 판정(LIVE·HIDDEN·MISSING)과 거꾸로 가리키는 것(citedBy)은 서버가 이 version 에서 푼 것을 그대로 쓴다.
 * 쓰기는 Semantic Layer 의 쓰기다(sl-api 의 Semantic Context 쓰기) — 이 화면의 다른 편집과 같은 사람이 같은 Branch 에서 한다.
 * web_quvi context-views.js 의 사본 — 쓰기는 operator tool 의 context 도구와 그 탭의 설정 영역으로 간다(core/sl-api.js).
 */
import { SemanticLayerAPI } from '../core/sl-api.js';
import { ExpressionEditor } from '../sections/expression-editor.js';
import { CiteAutocomplete } from '../inputs/cite-autocomplete.js';
import { parseSort, formatSort, sortRows, bindSort } from '../shared/table-sort.js';
import { infoTip, clipCell } from '../shared/ops-common.js';
import { announceSave } from '../shared/citation-warnings.js';

// node 는 Agent 화면의 node 목록과 같은 nodeType 으로 적는다 — 받는 목록의 nodeName(camelCase)으로 적으면 이 탭의 안내를 따라
// Agent 에 가서 그 이름을 찾지 못한다.
var SQL_AGENT = 'SQL_AGENT';
var NL2SQL = 'NL2SQL';
var KINDS = ['MEMORY', 'SKILL'];
var SORT_COLUMNS = ['name', 'cites', 'status'];
var DEFAULT_SORT = { col: 'status', dir: 'asc' };
var TARGET_ORDER = ['TABLE', 'COLUMN', 'EXPRESSION', 'JOIN', 'CONTEXT'];
// 아무것도 가리키지 않는 인용은 targetKind 가 없다 — 어느 종류로도 세우지 않고 따로 모은다.
var CITE_GROUPS = TARGET_ORDER.concat(['MISSING']);
var LEAVE_OWNER = 'sl-context-edit';

function lower(s) { return s == null ? '' : String(s).toLowerCase(); }
function kindKey(kind) { return kind === 'SKILL' ? 'skill' : 'memory'; }
function citesOf(item) { return item.citations || []; }
function withStatus(item, status) { return citesOf(item).filter(function (c) { return c.status === status; }); }

/** 문제가 먼저 — 깨진 인용, 가려진 대상, 켜짐, 꺼짐. */
function statusRank(item) {
    if (withStatus(item, 'MISSING').length) return 0;
    if (withStatus(item, 'HIDDEN').length) return 1;
    return item.active ? 2 : 3;
}

function canWrite(api) {
    return api.state().editable;
}

function itemHref(api, item) { return api.hrefFor({ tab: 'context', item: item.title }); }

function kindPill(api, kind) {
    return '<span class="pill ' + (kind === 'SKILL' ? 'pill--indigo' : 'pill--blue') + '">' + api.esc(api.t('kind.' + kindKey(kind))) + '</span>';
}

function statusBadge(api, item) {
    var missing = withStatus(item, 'MISSING').length, hidden = withStatus(item, 'HIDDEN').length;
    if (missing) return '<span class="status-badge status-badge--error">' + api.esc(api.t('ctx.status.broken', missing)) + '</span>';
    if (hidden) return '<span class="status-badge status-badge--warning">' + api.esc(api.t('ctx.status.hidden', hidden)) + '</span>';
    return onOffBadge(api, item);
}

function onOffBadge(api, item) {
    if (item.active && notLoading(api, item)) {
        return '<span class="status-badge status-badge--warning">' + api.esc(api.t('ctx.onNotLoading')) + '</span>';
    }
    return item.active
        ? '<span class="status-badge status-badge--success">' + api.esc(api.t('ctx.on')) + '</span>'
        : '<span class="status-badge status-badge--neutral">' + api.esc(api.t('ctx.off')) + '</span>';
}

/** 켜도 sqlAgent 에 실리지 않는 까닭 — 'slot'(prompt 에 자리 없음)·'skill'(Skill tool 이 연결 안 됨). 실리거나 모르면 null. */
function notLoading(api, item) {
    var a = api.state().scApplies;
    if (!a) return null;
    if (!a.slot) return 'slot';
    if (item.kind === 'SKILL' && !a.skillLinked) return 'skill';
    return null;
}

/** 빠진 것을 이름으로 말한다 — 켬 배지만 보이면 저장은 됐는데 아무것도 안 실리는 상태가 성공처럼 읽힌다. */
function notLoadingAlert(api, items) {
    var why = {};
    items.forEach(function (c) { var w = notLoading(api, c); if (w) why[w] = true; });
    var lines = ['slot', 'skill'].filter(function (w) { return why[w]; })
        .map(function (w) { return api.esc(api.t('ctx.notLoading.' + w)); });
    return problemAlert(api, 'alert--warning', api.t('ctx.notLoading.title'), lines);
}

/** Expression 으로 만들 수 있는 이름인가 — `table.column` 꼴은 Semantic Column 을 가리키려던 것이라 Expression 이 답이 아니다. */
function expressionable(name) { return String(name || '').indexOf('.') < 0; }

function createButton(api, name, label) {
    return '<button type="button" class="button button--dark button--xs" data-act="sc-make-expr" data-name="' + api.esc(name) + '">'
        + api.esc(label || api.t('ctx.makeExpression')) + '</button>';
}

function brokenChip(api, name, status) {
    return '<span class="cite ' + (status === 'MISSING' ? 'cite--broken cite--struck' : 'cite--inactive') + '">' + api.esc(name) + '</span>';
}

// ===== nav =====

function matches(item, q) {
    if (!q) return true;
    return lower(item.title).indexOf(q) >= 0 || lower(item.when).indexOf(q) >= 0
        || citesOf(item).some(function (c) { return lower(c.name).indexOf(q) >= 0; });
}

function renderNav(list, api) {
    var S = api.state(), a = S.address, q = lower(a.q).trim();
    var h = '<a class="explorer__top' + (!a.item ? ' explorer__item--active' : '') + '" href="' + api.esc(api.hrefFor({ tab: 'context' })) + '">'
        + api.kindGlyph('context') + api.esc(api.t('ctx.all')) + '</a>';
    if (!S.sc) {
        list.innerHTML = h + (S.scError ? Loading.failHtml(S.scError) : Loading.html({ center: true }));
        return;
    }
    var write = canWrite(api);
    KINDS.forEach(function (kind) {
        var all = S.sc.filter(function (c) { return c.kind === kind; });
        var shown = all.filter(function (c) { return matches(c, q); });
        var k = kindKey(kind);
        h += '<div class="explorer__group">' + api.kindGlyph(k) + '<span>' + api.esc(api.t('kind.' + k)) + ' · ' + (q ? shown.length + '/' : '') + all.length + '</span>'
            + (write ? '<button type="button" class="button button--ghost button--xs explorer__group-add" data-act="sc-add" data-kind="' + kind + '" data-tooltip="'
                + api.esc(api.t('ctx.add.' + k)) + '" aria-label="' + api.esc(api.t('ctx.add.' + k)) + '">+</button>' : '') + '</div>';
        shown.forEach(function (c) {
            var missing = withStatus(c, 'MISSING').length, hidden = withStatus(c, 'HIDDEN').length;
            var idle = c.active && notLoading(api, c);
            h += api.navItem(k, c.title, itemHref(api, c), {
                active: a.item === c.title, muted: !c.active, title: c.when ? c.title + '\n' + c.when : c.title,
                flag: missing ? 'error' : hidden || idle ? 'warn' : null,
                flagLabel: missing ? api.t('ctx.status.broken', missing) : hidden ? api.t('ctx.status.hidden', hidden)
                    : idle ? api.t('ctx.onNotLoading') : null,
                meta: api.t('ctx.citeCount', citesOf(c).length), metaCount: true });
        });
    });
    list.innerHTML = h;
    list.querySelectorAll('[data-act="sc-add"]').forEach(function (b) {
        b.addEventListener('click', function () {
            afterDiscard(function () { startEdit(api, { mode: 'create', kind: b.getAttribute('data-kind') }); });
        });
    });
}

// ===== detail =====

function renderDetail(box, api) {
    var S = api.state();
    if (S.scEdit) return renderEditor(box, api, S.scEdit);
    if (!S.sc) {
        box.innerHTML = S.scError ? Loading.failHtml(S.scError, { center: true }) : Loading.html({ center: true });
        return;
    }
    if (S.scReading) { Loading.into(box, { center: true }); return; }
    if (!S.address.item) return renderOverview(box, api);
    var item = S.sc.filter(function (c) { return c.title === S.address.item; })[0];
    if (!item) {
        box.innerHTML = '<div class="empty-state"><p>' + api.esc(api.t('notFound', api.t('kind.context'), S.address.item)) + '</p>'
            + '<p><a href="' + api.esc(api.hrefFor({ tab: 'context' })) + '">' + api.esc(api.t('ctx.all')) + '</a></p></div>';
        return;
    }
    renderItem(box, api, item);
}

function problemAlert(api, cls, title, lines) {
    if (!lines.length) return '';
    return '<div class="alert ' + cls + ' sl-issues"><div class="alert__content"><div class="alert__message">'
        + '<strong>' + api.esc(title) + '</strong>' + lines.map(function (l) { return '<div class="sl-sc-line">' + l + '</div>'; }).join('')
        + '</div></div></div>';
}

function renderOverview(box, api) {
    var S = api.state(), write = canWrite(api);
    var broken = [], hidden = [];
    S.sc.forEach(function (c) {
        var link = '<a href="' + api.esc(itemHref(api, c)) + '">' + api.esc(c.title) + '</a>';
        withStatus(c, 'MISSING').forEach(function (ct) {
            broken.push(api.esc(api.t('ctx.alert.brokenLine', '@@L@@', '@@C@@')).replace('@@L@@', link).replace('@@C@@', brokenChip(api, ct.name, 'MISSING'))
                + (write && expressionable(ct.name) ? ' ' + createButton(api, ct.name) : ''));
        });
        withStatus(c, 'HIDDEN').forEach(function (ct) {
            hidden.push(api.esc(api.t('ctx.alert.hiddenLine', '@@L@@', '@@C@@')).replace('@@L@@', link).replace('@@C@@', brokenChip(api, ct.name, 'HIDDEN')));
        });
    });
    var sort = parseSort(S.address.sort, { columns: SORT_COLUMNS, defaultSort: DEFAULT_SORT });
    var accessors = { name: function (c) { return c.title; }, cites: function (c) { return citesOf(c).length; }, status: statusRank };
    function table(kind) {
        var rows = sortRows(S.sc.filter(function (c) { return c.kind === kind; }), sort, accessors);
        if (!rows.length) return '<div class="admin-table-empty"><p>' + api.esc(api.t('ctx.overview.none.' + kindKey(kind))) + '</p></div>';
        return '<div class="admin-table-scroll"><table class="admin-table" data-sc-table><thead><tr>'
            + '<th data-sort="name">' + api.esc(api.t('ctx.col.name')) + '</th>'
            + '<th>' + api.esc(api.t('ctx.col.when')) + '</th>'
            + '<th class="admin-table__num" data-sort="cites" data-sort-default="desc">' + api.esc(api.t('ctx.col.cites')) + '</th>'
            + '<th data-sort="status">' + api.esc(api.t('ctx.col.status')) + '</th>'
            + '</tr></thead><tbody>' + rows.map(function (c) {
                return '<tr' + (c.active ? '' : ' class="sl-row--inactive"') + '><td class="row-link-cell cell-wrap cell-wrap--min"><a class="row-link" href="' + api.esc(itemHref(api, c)) + '">' + clipCell(c.title) + '</a></td>'
                    + '<td class="cell-wrap">' + (c.when ? clipCell(c.when) : '<span class="sl-muted">—</span>') + '</td>'
                    + '<td class="admin-table__num">' + citesOf(c).length + '</td>'
                    + '<td>' + statusBadge(api, c) + '</td></tr>';
            }).join('') + '</tbody></table></div>';
    }
    var skills = S.sc.filter(function (c) { return c.kind === 'SKILL'; }).length;
    var memories = S.sc.length - skills;
    box.innerHTML = api.crumb([{ label: api.t('tab.context') }])
        + api.pageHead('graph', api.t('tab.context'), '', '')
        + '<p class="sl-sub">' + api.esc(api.t('ctx.overview.sub')) + '</p>'
        + notLoadingAlert(api, S.sc.filter(function (c) { return c.active; }))
        + problemAlert(api, 'alert--error', api.t('ctx.alert.broken', broken.length), broken)
        + problemAlert(api, 'alert--warning', api.t('ctx.alert.hidden', hidden.length), hidden)
        + api.card(api.t('kind.skill'), skills, api.t('ctx.overview.skillHint'), table('SKILL'), { flush: true })
        + api.card(api.t('kind.memory'), memories, api.t('ctx.overview.memoryHint'), table('MEMORY'), { flush: true });
    box.querySelectorAll('table[data-sc-table]').forEach(function (tbl) {
        bindSort(tbl, { sort: sort, defaultSort: DEFAULT_SORT, onChange: function (next) {
            var target = Object.assign({}, S.address, { sort: formatSort(next, DEFAULT_SORT) });
            api.go(api.slAddress(target) || '?', true);
        } });
    });
    bindMakeExpression(box, api);
}

function bindMakeExpression(box, api) {
    box.querySelectorAll('[data-act="sc-make-expr"]').forEach(function (b) {
        b.addEventListener('click', function () {
            ExpressionEditor.showCreate(api.state().versionId, function () { api.reload(); }, { name: b.getAttribute('data-name') });
        });
    });
}

/** 본문 — markdown 을 그린 뒤 글자 속 [[이름]] 을 칩으로 바꾼다(markdown 원문에 HTML 을 섞으면 글자로 보인다). */
function renderBody(api, host, item) {
    var text = item.body || '';
    var html = '';
    if (window.marked && window.QuviMarkdown && window.QuviMarkdown.secure(window.marked)) {
        try { html = window.marked.parse(text); } catch (e) { html = ''; }
    }
    host.innerHTML = html || '<p class="sl-prose__plain">' + api.esc(text) + '</p>';
    var status = {};
    citesOf(item).forEach(function (c) { status[lower(String(c.name).trim())] = c.status; });
    var walker = document.createTreeWalker(host, NodeFilter.SHOW_TEXT, null);
    var nodes = [];
    while (walker.nextNode()) nodes.push(walker.currentNode);
    nodes.forEach(function (n) {
        if (!/\[\[[^\[\]\r\n]+\]\]/.test(n.nodeValue) || (n.parentElement && n.parentElement.closest('pre, code, a'))) return;
        var frag = document.createDocumentFragment(), re = /\[\[([^\[\]\r\n]+)\]\]/g, last = 0, m, holder = document.createElement('span');
        while ((m = re.exec(n.nodeValue))) {
            frag.appendChild(document.createTextNode(n.nodeValue.slice(last, m.index)));
            holder.innerHTML = api.citeChip(m[1].trim(), status[lower(m[1].trim())]);
            frag.appendChild(holder.firstChild);
            last = re.lastIndex;
        }
        frag.appendChild(document.createTextNode(n.nodeValue.slice(last)));
        n.parentNode.replaceChild(frag, n);
    });
}

function targetHref(api, name) {
    var r = api.state().index.resolveCitation(name);
    return r ? api.citationHref(r) : null;
}

function refSection(api, label, rows) {
    if (!rows.length) return '';
    return '<li class="sl-refs__section">' + api.esc(label) + '</li>' + rows.join('');
}

function citationRows(api, item, write) {
    var groups = {};
    citesOf(item).forEach(function (c) {
        var k = TARGET_ORDER.indexOf(c.targetKind) >= 0 ? c.targetKind : 'MISSING';
        (groups[k] = groups[k] || []).push(c);
    });
    var html = CITE_GROUPS.map(function (k) {
        var glyph = { TABLE: 'table', COLUMN: 'column', EXPRESSION: 'expression', JOIN: 'join', CONTEXT: 'context', MISSING: 'expression' }[k];
        return refSection(api, api.t('ctx.target.' + k), (groups[k] || []).map(function (c) {
            var href = c.status === 'MISSING' ? null : targetHref(api, c.name);
            var name = href ? '<a href="' + api.esc(href) + '">' + api.esc(c.name) + '</a>' : '<span' + (c.status === 'MISSING' ? ' class="sl-sc-missing"' : '') + '>' + api.esc(c.name) + '</span>';
            var via = c.status === 'MISSING' ? api.t('ctx.cite.missing') : c.status === 'HIDDEN' ? api.t('ctx.cite.hidden') : '';
            var badge = c.status === 'MISSING'
                ? (write && expressionable(c.name) ? createButton(api, c.name, api.t('ctx.make')) : '<span class="status-badge status-badge--error">' + api.esc(api.t('ctx.cite.missingShort')) + '</span>')
                : c.status === 'HIDDEN' ? '<span class="status-badge status-badge--warning">' + api.esc(api.t('ctx.cite.hiddenShort')) + '</span>' : '';
            return '<li class="sl-refs__item">' + api.kindGlyph(glyph) + '<div class="sl-refs__main">' + name
                + (via ? '<div class="sl-refs__via">' + api.esc(via) + '</div>' : '') + '</div>'
                + (badge ? '<span class="sl-refs__badge">' + badge + '</span>' : '') + '</li>';
        }));
    }).join('');
    return html ? '<ul class="sl-refs">' + html + '</ul>' : '<p class="sl-refs__empty">' + api.esc(api.t('none')) + '</p>';
}

function citedByRows(api, item) {
    var S = api.state(), groups = {};
    (item.citedBy || []).forEach(function (c) {
        var k = c.kind === 'MEMORY' || c.kind === 'SKILL' ? 'CONTEXT' : c.kind;
        (groups[k] = groups[k] || []).push(c);
    });
    var html = TARGET_ORDER.map(function (k) {
        return refSection(api, api.t('ctx.target.' + k), (groups[k] || []).map(function (c) {
            var glyph, href = null;
            if (k === 'CONTEXT') {
                glyph = kindKey(c.kind);
                var other = S.sc.filter(function (x) { return x.title === c.name || String(x.id) === String(c.id); })[0];
                href = other ? itemHref(api, other) : null;
            } else {
                glyph = { TABLE: 'table', COLUMN: 'column', EXPRESSION: 'expression', JOIN: 'join' }[k] || 'table';
                href = targetHref(api, c.name);
            }
            var via = k === 'CONTEXT' ? api.t('ctx.citedBy.body') : k === 'EXPRESSION' || k === 'JOIN' ? api.t('ctx.citedBy.comment') : api.t('ctx.citedBy.description');
            return '<li class="sl-refs__item">' + api.kindGlyph(glyph) + '<div class="sl-refs__main">'
                + (href ? '<a href="' + api.esc(href) + '">' + api.esc(c.name) + '</a>' : '<span>' + api.esc(c.name) + '</span>')
                + '<div class="sl-refs__via">' + api.esc(via) + '</div></div></li>';
        }));
    }).join('');
    return html ? '<ul class="sl-refs">' + html + '</ul>' : '<p class="sl-refs__empty">' + api.esc(api.t('none')) + '</p>';
}

function renderItem(box, api, item) {
    var S = api.state(), write = canWrite(api), k = kindKey(item.kind);
    var actions = write
        ? '<button type="button" class="button button--dark button--sm" data-act="sc-toggle">' + api.esc(api.t(item.active ? 'ctx.turnOff' : 'ctx.turnOn')) + '</button>'
            + '<button type="button" class="button button--primary button--sm" data-act="sc-edit">' + api.esc(api.t('edit')) + '</button>'
            + '<button type="button" class="button button--danger button--sm" data-act="sc-delete">' + api.esc(api.t('delete')) + '</button>'
        : '';
    var missing = withStatus(item, 'MISSING'), hidden = withStatus(item, 'HIDDEN');
    var missingLines = missing.map(function (c) {
        return brokenChip(api, c.name, 'MISSING') + ' ' + api.esc(api.t(expressionable(c.name) ? 'ctx.item.missingNote' : 'ctx.item.missingElementNote'))
            + (write && expressionable(c.name) ? ' ' + createButton(api, c.name) : '');
    });
    var hiddenLines = hidden.map(function (c) { return brokenChip(api, c.name, 'HIDDEN') + ' ' + api.esc(api.t('ctx.item.hiddenNote')); });
    var extra = (item.nodes || []).filter(function (n) { return n !== SQL_AGENT; });
    var where = '<dl class="sl-kv">'
        + '<dt>' + api.esc(api.t('ctx.where.owner')) + '</dt><dd>' + api.esc(api.t('ctx.where.universe')) + '</dd>'
        + '<dt>' + api.esc(api.t('ctx.where.node')) + '</dt><dd>' + api.esc(NL2SQL + ' · ' + SQL_AGENT)
            + (extra.length ? '<div class="sl-muted">+ ' + api.esc(extra.join(', ')) + '</div>' : '') + '</dd>'
        + '<dt>' + api.esc(api.t('ctx.where.branch')) + '</dt><dd>' + api.esc(S.branch && S.branch.name ? S.branch.name : '—')
            + (S.branch && !S.branch.isMain ? ' <span class="sl-muted">· ' + api.esc(api.t('ctx.where.branchHint')) + '</span>' : '') + '</dd>'
        + '</dl>';
    var when = item.kind === 'SKILL'
        ? (item.when ? '<div class="sl-when">' + api.esc(item.when) + '</div>' : '<p class="sl-refs__empty">' + api.esc(api.t('ctx.when.none')) + '</p>')
        : '<p class="sl-muted">' + api.esc(api.t('ctx.when.memory')) + '</p>';
    box.innerHTML = api.crumb([{ label: api.t('tab.context'), href: api.hrefFor({ tab: 'context' }) }, { label: api.t('kind.' + k) }])
        + '<div class="sl-page-head">' + api.kindGlyph(k) + '<h2 class="sl-page-head__title">' + api.esc(item.title) + '</h2>'
            + kindPill(api, item.kind) + onOffBadge(api, item)
            + (actions ? '<div class="sl-page-head__actions">' + actions + '</div>' : '') + '</div>'
        + '<p class="sl-sub">' + api.esc(api.t(item.kind === 'SKILL' ? 'ctx.item.subSkill' : 'ctx.item.subMemory')) + '</p>'
        + (S.scNote && S.scNote.title === item.title ? '<div class="alert alert--info sl-issues"><div class="alert__content"><div class="alert__message">' + api.esc(S.scNote.text) + '</div></div></div>' : '')
        + (item.active ? notLoadingAlert(api, [item]) : '')
        + problemAlert(api, 'alert--error', api.t('ctx.alert.broken', missing.length), missingLines)
        + problemAlert(api, 'alert--warning', api.t('ctx.alert.hidden', hidden.length), hiddenLines)
        + '<div class="sl-cols"><div class="sl-cols__main">'
        + api.card(api.t('ctx.when.title'), null, null, when)
        + api.card(api.t('ctx.body.title'), null, api.t(item.kind === 'SKILL' ? 'ctx.body.hintSkill' : 'ctx.body.hintMemory'), '<div class="sl-prose" data-sc-body></div>')
        + '</div><div class="sl-cols__side">'
        + api.card(api.t('ctx.where.title'), null, null, where)
        + api.card(api.t('ctx.cites.title'), citesOf(item).length, null, citationRows(api, item, write), { flush: true })
        // Memory 는 인용이 가리킬 수 없어 이 칸이 늘 빈다 — 세우지 않는다.
        + (item.kind === 'SKILL' ? api.card(api.t('ctx.citedBy.title'), (item.citedBy || []).length, null, citedByRows(api, item), { flush: true }) : '')
        + '</div></div>';
    renderBody(api, box.querySelector('[data-sc-body]'), item);
    bindMakeExpression(box, api);
    var on = function (sel, fn) { var el = box.querySelector(sel); if (el) el.addEventListener('click', fn); };
    on('[data-act="sc-edit"]', function () { startEdit(api, { mode: 'edit', kind: item.kind, item: item }); });
    on('[data-act="sc-toggle"]', function (ev) { toggle(api, item, ev.currentTarget); });
    on('[data-act="sc-delete"]', function () { remove(api, item); });
}

// ===== writes =====

function failed(api, err) {
    if (!err || !err.notified) SemanticUtils.showAlert(api.t('ctx.saveFailed', err && err.message), 'error');
}

async function toggle(api, item, button) {
    // 읽는 동안 지난 상세가 서 있다 — 단추를 막아 켜짐·꺼짐이 아직 안 바뀐 줄 알고 다시 누르지 않게 한다.
    Loading.button(button, true);
    try {
        var S = api.state(), on = !item.active;
        var res = await SemanticLayerAPI.setSemanticContextActive(item, on);
        var off = (res && res.turnedOff) || [];
        // 응답을 받은 자리에서 목록을 고친다 — 다시 읽는 동안 목록이 옛 모습이면 함께 꺼진 Memory 가 켜진 채로 보인다.
        item.active = on;
        (S.sc || []).forEach(function (c) { if (c.kind === 'MEMORY' && off.indexOf(c.title) >= 0) c.active = false; });
        // 함께 꺼진 것은 토스트로 흘리지 않고 이 항목 상세 위에 남긴다 — 사람이 그것을 읽고 나서 다음 일을 한다.
        S.scNote = off.length ? { title: item.title, text: api.t('ctx.turnedOnOthersOff', off.join(', ')) } : null;
        if (!off.length) SemanticUtils.showAlert(api.t(on ? 'ctx.turnedOn' : 'ctx.turnedOff'), 'success');
        api.rerender();
        await api.reload();
    } catch (err) { failed(api, err); } finally { Loading.button(button, false); }
}

async function remove(api, item) {
    if (!await ConfirmDialog.show(api.t(SemanticLayerAPI.onMain() ? 'ctx.delete.confirmNewBranch' : 'ctx.delete.confirm', item.title), { danger: true, confirmLabel: api.t('delete') })) return;
    try {
        await SemanticLayerAPI.deleteSemanticContext(item);
        SemanticUtils.showAlert(api.t('ctx.deleted', item.title), 'success');
        api.go(api.hrefFor({ tab: 'context' }), true);
        await api.reload();
    } catch (err) { failed(api, err); }
}

/**
 * 열린 편집이 그 항목(새 항목이면 빈 폼)과 다른가. 자리는 고를 수 있게 내놓은 node 안에서만 견준다 — 폼은 그 밖의 자리를
 * 그리지 않아 draft 에 없다.
 */
function editDirty(api) {
    var S = api.state(), edit = S.scEdit;
    if (!edit || !edit.draft) return false;
    var item = edit.item, d = edit.draft;
    var offered = (S.scNodes || []).map(function (o) { return o.nodeType; });
    var nodes = (item ? item.nodes || [] : []).filter(function (n) { return n !== SQL_AGENT && offered.indexOf(n) >= 0; });
    return d.title !== (item ? item.title : '')
        || (edit.kind === 'SKILL' && d.when !== (item ? item.when || '' : ''))
        || d.body !== (item ? item.body || '' : '')
        || !sameSet(d.nodes, nodes);
}

function editLabel(api) {
    var edit = api.state().scEdit, kind = api.t('kind.' + kindKey(edit.kind));
    return edit.item ? api.t('ctx.leave.named', kind, edit.item.title) : api.t('ctx.leave.new', kind);
}

/** 열린 편집을 버리는 이동 — 버릴 것이 있으면 먼저 묻고, 없으면 곧바로 간다. 머물기를 고르면 {@code stay}. */
function afterDiscard(go, stay) {
    var guard = window.UnsavedGuard;
    if (!guard || !guard.any(LEAVE_OWNER)) { go(); return; }
    guard.confirmLeave(LEAVE_OWNER).then(function (ok) {
        if (ok) go();
        else if (stay) stay();
    });
}

function startEdit(api, edit) {
    var S = api.state();
    if (window.UnsavedGuard) {
        window.UnsavedGuard.register(LEAVE_OWNER, function () { return editDirty(api); }, function () { return editLabel(api); });
    }
    if (S.address.tab !== 'context') api.go(api.hrefFor({ tab: 'context', item: edit.item ? edit.item.title : '' }));
    S.scEdit = edit;
    // [[ 후보에 Semantic Column 을 싣는다 — 아직 받지 않은 Semantic Table 의 것은 받는 대로 후보가 는다.
    api.ensureAllElements();
    if (!S.scNodes) {
        SemanticLayerAPI.getSemanticContextNodes().then(function (list) {
            S.scNodes = list || [];
            if (S.scEdit === edit) api.rerender();
        }).catch(function (err) {
            // 비워 두지 않는다 — null 이어야 저장이 "자리를 못 받았다" 와 "고를 자리가 없다" 를 가른다.
            SemanticUtils.showAlert(api.t('loadFailed', err && err.message), 'error');
        });
    }
    api.rerender();
}

function citeSource(api, self) {
    var S = api.state(), idx = S.index, out = [];
    idx.models.forEach(function (m) {
        out.push({ name: m.name, kind: 'table', badge: I18n.t('semantic_layer.explorer.kind.table') });
        (S.elements[api.idOf(m, 'tableId')] || []).forEach(function (e) {
            if ((e.visibility || '').toUpperCase() !== 'INCLUDED') return;
            out.push({ name: m.name + '.' + (e.name || e.column), kind: 'column', badge: I18n.t('semantic_layer.explorer.kind.column') + (e.label ? ' · ' + e.label : '') });
        });
    });
    idx.expressions.forEach(function (x) { out.push({ name: x.name, kind: 'expression', badge: 'Expression' }); });
    idx.joins.forEach(function (j) { out.push({ name: j.name, kind: 'join', badge: 'Join' }); });
    // Memory 는 인용이 가리킬 수 없다 — 후보에 Skill 만 싣는다.
    (S.sc || []).forEach(function (c) {
        if (c.kind === 'SKILL' && (!self || c.title !== self.title)) out.push({ name: c.title, kind: 'context', badge: api.t('kind.skill') });
    });
    return out;
}

function renderEditor(box, api, edit) {
    var S = api.state(), item = edit.item || null, kind = edit.kind, k = kindKey(kind);
    var options = (S.scNodes || []).filter(function (o) { return o.nodeType !== SQL_AGENT; });
    var chosen = edit.draft ? edit.draft.nodes : (item ? (item.nodes || []) : []);
    var draft = edit.draft || { title: item ? item.title : '', when: item ? item.when || '' : '', body: item ? item.body || '' : '' };
    var nodeChips = '<label class="form__checklist-item form__checklist-item--missing"><input type="checkbox" checked disabled>'
        + '<span class="form__checklist-name">' + api.esc(NL2SQL + ' · ' + SQL_AGENT + ' ' + api.t('ctx.edit.fixed')) + '</span></label>'
        + options.map(function (o) {
            return '<label class="form__checklist-item"><input type="checkbox" data-sc-node="' + api.esc(o.nodeType) + '" data-sc-agent="' + api.esc(o.agentType) + '"'
                + (chosen.indexOf(o.nodeType) >= 0 ? ' checked' : '') + '><span class="form__checklist-name">'
                + api.esc(o.agentType + ' · ' + o.nodeType) + '</span></label>';
        }).join('');
    var title = item ? item.title : api.t('ctx.add.' + k);
    box.innerHTML = api.crumb([{ label: api.t('tab.context'), href: api.hrefFor({ tab: 'context' }) }, { label: api.t('kind.' + k) }])
        + '<div class="sl-page-head">' + api.kindGlyph(k) + '<h2 class="sl-page-head__title">' + api.esc(title) + '</h2>' + kindPill(api, kind)
        + '<div class="sl-page-head__actions"><button type="button" class="button button--dark button--sm" data-act="sc-cancel">' + api.esc(api.t('ctx.edit.cancel')) + '</button>'
        + '<button type="button" class="button button--primary button--sm" data-act="sc-save">' + api.esc(api.t('ctx.edit.save')) + '</button></div></div>'
        + '<section class="card sl-card sl-sc-editor"><div class="card__body"><div class="form">'
        + '<div class="form__group"><label class="form__label" for="scTitle">' + api.esc(api.t('ctx.col.name')) + '<span class="form__required">*</span></label>'
        + '<input type="text" id="scTitle" class="form__input" autocomplete="off" value="' + api.esc(draft.title) + '"></div>'
        + (kind === 'SKILL' ? '<div class="form__group"><div class="info-tip-head"><label class="form__label" for="scWhen">' + api.esc(api.t('ctx.col.when')) + '</label>'
            + infoTip(api.t('ctx.edit.whenHint')) + '</div>'
            + '<textarea id="scWhen" class="form__textarea" rows="2">' + api.esc(draft.when) + '</textarea></div>' : '')
        + '<div class="form__group"><div class="info-tip-head"><span class="form__label">' + api.esc(api.t('ctx.where.title')) + '</span>'
        + infoTip(api.t('ctx.edit.whereHint')) + '</div>'
        + '<div class="form__checklist form__checklist--chips">' + nodeChips + '</div></div>'
        + '<div class="form__group"><div class="info-tip-head"><label class="form__label" for="scBody">' + api.esc(api.t('ctx.body.title')) + '</label>'
        + infoTip(api.t('ctx.edit.bodyHint')) + '</div>'
        + '<textarea id="scBody" class="form__textarea sl-sc-editor__body" rows="18" spellcheck="false">' + api.esc(draft.body) + '</textarea></div>'
        + '</div></div></section>';
    var body = box.querySelector('#scBody');
    CiteAutocomplete.attach(body, function () { return citeSource(api, item); });
    // 다시 그려도(node 후보가 늦게 오면) 친 것을 잃지 않는다.
    function keep() {
        edit.draft = {
            title: box.querySelector('#scTitle').value,
            when: box.querySelector('#scWhen') ? box.querySelector('#scWhen').value : '',
            body: body.value,
            nodes: Array.prototype.slice.call(box.querySelectorAll('[data-sc-node]:checked')).map(function (c) { return c.getAttribute('data-sc-node'); })
        };
    }
    box.querySelectorAll('input, textarea').forEach(function (el) { el.addEventListener('input', keep); el.addEventListener('change', keep); });
    box.querySelector('[data-act="sc-cancel"]').addEventListener('click', function () {
        afterDiscard(function () {
            CiteAutocomplete.detach(body);
            S.scEdit = null;
            api.rerender();
        });
    });
    box.querySelector('[data-act="sc-save"]').addEventListener('click', function (ev) {
        keep();
        save(api, edit, ev.currentTarget);
    });
    box.querySelector('#scTitle').focus();
}

function agentsOf(api, nodes) {
    var opts = api.state().scNodes || [], agents = [NL2SQL];
    nodes.forEach(function (n) {
        var o = opts.filter(function (x) { return x.nodeType === n; })[0];
        if (o && agents.indexOf(o.agentType) < 0) agents.push(o.agentType);
    });
    return agents;
}

function sameSet(a, b) {
    var x = (a || []).slice().sort(), y = (b || []).slice().sort();
    return x.length === y.length && x.every(function (v, i) { return v === y[i]; });
}

async function save(api, edit, button) {
    var S = api.state(), d = edit.draft, item = edit.item;
    var title = (d.title || '').trim();
    if (!title) { SemanticUtils.showAlert(api.t('ctx.edit.titleRequired'), 'error'); return; }
    var nodes = [SQL_AGENT].concat((d.nodes || []).filter(function (n) { return n !== SQL_AGENT; }));
    var when = edit.kind === 'SKILL' ? (d.when || '').trim() || null : null;
    Loading.button(button, true);
    try {
        if (!item) {
            announceSave(await SemanticLayerAPI.createSemanticContext({ kind: edit.kind, title: title, description: when,
                body: d.body, agentTypes: agentsOf(api, nodes), nodes: nodes }), api.t('ctx.created', title));
        } else {
            var change = { title: title, description: when, body: d.body };
            // 자리는 바뀌었을 때만 보낸다 — agent 는 고른 node 에서 다시 셈한 값이라, 안 바뀐 자리를 보내도 적혀 있던 agent 가 줄 수 있다.
            // node 후보를 받지 못했으면 폼이 자리를 그리지 못해 draft 에 없다 — 그때 보내면 적혀 있던 자리가 지워진다.
            if (S.scNodes && !sameSet(item.nodes, nodes)) Object.assign(change, { agentTypes: agentsOf(api, nodes), nodes: nodes });
            announceSave(await SemanticLayerAPI.updateSemanticContext(item, change), api.t('ctx.saved', title));
        }
        S.scEdit = null;
        // 쓴 것은 아직 이 화면의 목록에 없다 — 읽어 오는 동안 "없다" 가 서지 않게 본문은 기다림을 말한다.
        S.scReading = true;
        api.go(api.hrefFor({ tab: 'context', item: title }), true);
        await api.reload();
    } catch (err) {
        failed(api, err);
    } finally {
        Loading.button(button, false);
        // 읽기가 끝내 못 돌아왔으면 기다림에 갇히지 않게 푼다 — 돌아왔으면 load 가 이미 풀고 그렸다.
        if (S.scReading) { S.scReading = false; api.rerender(); }
    }
}

/**
 * SL 노드 페이지의 "이것을 가리키는 것" 에 서는 줄 — 이 노드를 본문에서 인용한 Semantic Context 항목.
 * `test(resolved)` 는 인용 하나를 푼 것이 이 노드인지 답한다.
 */
function citersOf(api, test) {
    return api.state().index.contextsCiting(test).map(function (hit) {
        var c = hit.item;
        return { kind: kindKey(c.kind), label: c.title, href: itemHref(api, c), section: api.t('kind.context'),
            via: api.t('ctx.citedVia', api.t('kind.' + kindKey(c.kind)), '[[' + hit.citation.name + ']]'), badge: onOffBadge(api, c) };
    });
}

export const ContextViews = {
    afterDiscard: afterDiscard,
    renderNav: renderNav,
    renderDetail: renderDetail,
    citersOf: citersOf,
    itemHref: itemHref
};
