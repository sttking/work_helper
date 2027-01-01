/**
 * Semantic Layer 탐색기 — 왼쪽 navigator, 오른쪽 지금 연 것 하나(Model·Element·Expression·Join·Semantic Context 항목). web_quvi
 * 탐색기의 사본이다. 편집 어포던스(Semantic Layer·Semantic Context 의 만들기·고치기·지우기·켜고 끄기·일괄 바꾸기)는 web_quvi
 * 그대로이고 쓰기는 operator tool 로 간다(core/sl-api.js).
 * 무엇을 열었는지는 주소가 정한다(sl-address) — 주소는 브라우저가 아니라 frame-history 에 산다.
 *
 * 그래프를 한 장의 그림으로 그리지 않고 노드마다 페이지를 둔다: 수백 Model 의 Universe 에서 전체 그림은 실뭉치다.
 * 전체 그림은 모양이 뜻을 갖는 Model·Join 하나뿐이다.
 */
import { SG } from '../core/sg-ui.js';
import { SG_ICONS } from '../core/sg-icons.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import { SourceRegistry } from '../core/sl-sources.js';
import { frameHistory, frameLocation } from '../core/frame-history.js';
import { infoTip } from '../shared/ops-common.js';
import { TableEditor } from '../sections/table-editor.js';
import { ColumnEditor } from '../sections/column-editor.js';
import { maskFormatLabel } from '../sections/mask-format-editor.js';
import { ExpressionEditor } from '../sections/expression-editor.js';
import { JoinEditor } from '../sections/join-editor.js';
import { AccessRuleEditor } from '../sections/access-rule-editor.js';
import { EncPreview } from '../sections/enc-preview.js';
import { buildSlIndex, citedNames, resolveIdentifier, searchModels } from './sl-graph.js';
import { joinGraphSvg, neighborhoodSvg, stripeOf, wireGraphHover, wireMap } from './sl-graph-svg.js';
import { parseSlAddress, slAddress, openedKind, openAddress } from './sl-address.js';
import { ContextViews } from './context-views.js';

// 그림이 실뭉치가 되는 지점 — 넘으면 Semantic Table Map 그림 대신 표만 낸다.
var GRAPH_MAX_MODELS = 80;
var NEIGHBOR_MAX = 14;
var VIS_ORDER = { INCLUDED: 1, EXCLUDED: 2, DEPRECATED: 3 };
var SL_PATH = '/admin/semantic-layer';

function t(key) {
    var args = Array.prototype.slice.call(arguments, 1);
    return I18n.t.apply(I18n, ['semantic_layer.explorer.' + key].concat(args));
}
function esc(s) { return SG.esc(s == null ? '' : String(s)); }
function lower(s) { return s == null ? '' : String(s).toLowerCase(); }
function idOf(o, k) { return o == null ? null : (o[k] != null ? o[k] : o.id); }

// 목록 칸과 컬럼 상세 머리가 같은 모양("물리 → 표시")으로 말한다 — 한쪽만 보이면 편집 창을 열어야 값을 안다.
// 탐색기의 삭제는 되돌릴 수 없다 — 첫 확인부터 위험 확인으로 띄운다. 호스트가 그 호출을 다시 묻는 것은 허락이고, 이것은 무엇을
// 지우는지 말하는 화면의 확인이다(web_quvi 그대로).
function deleteConfirmOpts() { return { danger: true, confirmLabel: I18n.t('semantic_layer.common.delete') }; }

export function typeWithDisplay(e) { return esc(e.type || '') + (e.displayType ? ' → ' + esc(e.displayType) : ''); }

var S = {
    root: null, versionId: null, editable: false,
    // 참조 그래프 — 아직 안 왔으면 null. 못 받았으면 graphError 가 까닭이다(null 이면 아직 읽는 중).
    models: [], expressions: [], joins: [], graph: null, graphError: null, index: buildSlIndex({}),
    elements: {}, elementLoads: {}, allElementsLoad: null,
    // 읽기에 실패한 Model(mid → true) — navigator 가 그릴 때마다 같은 요청을 되풀이하지 않게 한다. elementsFailedShown: 실패 알림은 한 번만.
    elementFailed: {}, elementsFailedShown: false,
    // 다시 그릴 때마다 처음부터 찾지 않도록 데이터가 바뀔 때만 채운다 — elementIndex: columnId → {element, mid}.
    elementIndex: {},
    // Semantic Context 항목(이 version) — 못 받았으면 null 이고 scError 가 까닭이다. scEdit 은 열려 있는 편집(주소 밖), scNote 는 켜기로 함께 꺼진 Memory 를 그 항목 상세 위에 남기는 한 줄({ title, text }).
    // scApplies 는 그 version 의 sqlAgent 가 그것을 받는가({ slot, skillLinked }) — 항목이 없거나 못 받았으면 null.
    // branch 는 연 version 의 Branch({ name, isMain }) — 앱은 읽은 행의 versionId 와 Branch 목록으로 안다(version/version-bar.js).
    // scReading 은 방금 쓴 것을 읽어 오는 동안 — 본문이 지난 목록으로 "없다" 를 말하지 않고 기다림을 보인다.
    sc: null, scError: null, scApplies: null, scNodes: null, scEdit: null, scNote: null, scReading: false, branch: null,
    // 색인이 이 version 의 인용 대상을 다 들었는가 — 그때만 풀리지 않는 인용을 깨졌다고 그린다(citeLink). 읽기에 실패한 것이
    // 있으면 멀쩡한 인용이 깨져 보인다.
    citesJudged: false,
    address: parseSlAddress(frameLocation.search),
    // 좁은 화면의 걸음(true 가 상세)과 상세로 들어가기 전 목록의 스크롤 자리 — applyStep.
    step: null, listScroll: 0,
    selected: {}, overviewExprs: false, searchTimer: null, loadSeq: 0,
    // navigator 에서 사람이 펼치고 접은 Model(소문자 이름 → bool). 없으면 지금 연 Model 만 펼친다.
    navOpen: {},
    // 목록 판을 마지막으로 옮겨 보여 준 연 것 — revealActive.
    navRevealed: null,
    // Semantic Table Map 에서 상자를 끌어 옮긴 뒤 모든 상자의 칸(key → {col,row}). 이 화면에 있는 동안만 — 새로고침하면 칸 배치로.
    mapPos: {},
    // 지도의 확대·위치({k,tx,ty}) — 다시 그려도(칸 옮기기·Expression 켜기) 보던 자리에 선다. 비면 처음 자리를 새로 정한다.
    mapView: {},
    mapLabels: false,
    // 첫 화면 맨 아래의 가림 설정 가운데 펼쳐 둔 것({ fallback, exceptions }).
    maskOpen: {}
};

// ===== links =====

// 기본 상태(첫 화면)의 주소는 빈 문자열이다 — 그대로 href 에 넣으면 브라우저가 "지금 page" 로 읽어 연 Model 을 다시 연다.
export function hrefFor(target) { return openAddress(S.address, target) || '?'; }
function modelHref(m, extra) { return hrefFor(Object.assign({ tab: 'semantic', table: m.name }, extra || {})); }
function elementHref(m, el) { return hrefFor({ tab: 'semantic', table: m.name, column: el.name || el.column }); }
function exprHref(x) { return hrefFor({ tab: 'semantic', expression: x.name }); }

// EXPRESSION('name') 호출 — 화면에 잇기만 한다. 부를 수 있는지·자리가 맞는지는 서버(SQL 분석기)가 판정한다.
var CALL_RE = /(^|[^\w."])EXPRESSION\s*\(\s*'((?:[^']|'')*)'\s*\)/gi;
function callsIn(expr) {
    var text = String(expr || '').replace(/\/\*[\s\S]*?\*\//g, ' '), out = [], m;
    CALL_RE.lastIndex = 0;
    while ((m = CALL_RE.exec(text))) {
        var name = lower(m[2].replace(/''/g, "'"));
        if (out.indexOf(name) < 0) out.push(name);
    }
    return out;
}
function callersOf(name) {
    return S.index.expressions.filter(function (x) { return callsIn(x.expr).indexOf(lower(name)) >= 0; });
}
function callOf(x) { return "EXPRESSION('" + String(x.name).replace(/'/g, "''") + "')"; }
function joinHref(j) { return hrefFor({ tab: 'semantic', join: j.name }); }

// 클래스 이름은 통째로 적는다 — 조각을 이어 붙이면 이름을 바꿀 때 grep 에 안 걸린다(check_css_classes.py).
var KIND_CLASS = { table: 'sl-kind', column: 'sl-kind sl-kind--column', expression: 'sl-kind sl-kind--expression', join: 'sl-kind sl-kind--join',
    context: 'sl-kind sl-kind--context', skill: 'sl-kind sl-kind--skill', memory: 'sl-kind sl-kind--memory',
    graph: 'sl-kind sl-kind--graph', unchecked: 'sl-kind sl-kind--unchecked' };
var LEGEND_CLASS = { join: 'sl-legend__line', ref: 'sl-legend__line sl-legend__line--ref', cite: 'sl-legend__line sl-legend__line--cite',
    hub: 'sl-legend__line sl-legend__line--hub', resolved: 'sl-legend__line sl-legend__line--resolved',
    unchecked: 'sl-legend__line sl-legend__line--unchecked', citation: 'sl-legend__line sl-legend__line--citation',
    hop: 'sl-legend__line sl-legend__line--hop', expression: 'sl-legend__line sl-legend__line--expression' };
var REF_CLASS = ['sl-ref sl-ref--m0', 'sl-ref sl-ref--m1', 'sl-ref sl-ref--m2', 'sl-ref sl-ref--m3', 'sl-ref sl-ref--m4', 'sl-ref sl-ref--m5'];
function kindGlyph(kind) { return '<span class="' + (KIND_CLASS[kind] || KIND_CLASS.table) + '" aria-hidden="true"></span>'; }
function kindPill(kind) {
    var cls = { table: 'pill--green', column: 'pill--blue', expression: 'pill--amber', join: 'pill--purple', context: 'pill--indigo', graph: 'pill--neutral' }[kind];
    return '<span class="pill ' + cls + '">' + esc(t('kind.' + kind)) + '</span>';
}
function chip(kind, label, href, title) {
    return '<a class="sl-chip" href="' + esc(href) + '"' + (title ? ' data-tooltip="' + esc(title) + '"' : '') + '>'
        + kindGlyph(kind) + '<span>' + esc(label) + '</span></a>';
}
function visBadge(vis) {
    var v = (vis || '').toUpperCase();
    if (v === 'DEPRECATED') return '<span class="status-badge status-badge--warning">DEPRECATED</span>';
    return '<span class="pill pill--uppercase ' + (v === 'INCLUDED' ? 'pill--blue' : 'pill--neutral') + '">' + esc(v) + '</span>';
}

// ===== data =====

function ensureElements(model) {
    var mid = idOf(model, 'tableId');
    if (S.elements[mid]) return Promise.resolve(S.elements[mid]);
    if (!S.elementLoads[mid]) {
        S.elementLoads[mid] = SemanticLayerAPI.getSemanticColumns(mid).then(function (list) {
            S.elements[mid] = list || [];
            S.elements[mid].forEach(function (e) { S.elementIndex[idOf(e, 'columnId')] = { element: e, mid: mid }; });
            delete S.elementFailed[mid];
            return S.elements[mid];
        }, function (e) {
            S.elementFailed[mid] = true;
            throw e;
        }).finally(function () { delete S.elementLoads[mid]; });
    }
    return S.elementLoads[mid];
}
// 배경에서 Element 를 받는 호출은 화면이 말할 자리가 없다 — 실패를 한 번만 알리고 삼킨다.
function notifyElementsFailed(e) {
    if (S.elementsFailedShown) return;
    S.elementsFailedShown = true;
    SemanticUtils.showAlert(t('loadFailed', e && e.message), 'error');
}
// Model 마다 읽으면 Model 수만큼 왕복한다 — version 의 Element 를 한 요청으로 받아 Model 별로 나눈다.
function ensureAllElements() {
    if (S.models.every(function (m) { return S.elements[idOf(m, 'tableId')]; })) return Promise.resolve();
    if (!S.allElementsLoad) {
        var seq = S.loadSeq;
        S.allElementsLoad = SemanticLayerAPI.getAllSemanticColumns(S.versionId).then(function (list) {
            if (seq !== S.loadSeq) return;
            var byModel = {};
            S.models.forEach(function (m) { byModel[idOf(m, 'tableId')] = []; });
            (list || []).forEach(function (e) { if (byModel[e.tableId]) byModel[e.tableId].push(e); });
            Object.keys(byModel).forEach(function (mid) {
                if (S.elements[mid]) return;
                S.elements[mid] = byModel[mid];
                byModel[mid].forEach(function (e) { S.elementIndex[idOf(e, 'columnId')] = { element: e, mid: mid }; });
            });
        }).finally(function () { if (seq === S.loadSeq) S.allElementsLoad = null; });
    }
    return S.allElementsLoad;
}
function elementById(id) {
    var hit = S.elementIndex[id];
    return hit ? { element: hit.element, model: S.index.model(Number(hit.mid)) || S.index.model(hit.mid) } : null;
}
function elementNamed(model, name) {
    var list = S.elements[idOf(model, 'tableId')] || [];
    return list.filter(function (e) { return lower(e.name) === lower(name); })[0]
        || list.filter(function (e) { return lower(e.column) === lower(name); })[0] || null;
}

// keep: 쓰기 뒤 같은 화면을 다시 읽을 때 — 보던 본문을 지우지 않는다.
async function load(versionId, editable, info, keep) {
    var seq = ++S.loadSeq;
    S.versionId = versionId;
    S.elements = {}; S.elementLoads = {}; S.allElementsLoad = null; S.elementFailed = {}; S.elementsFailedShown = false; S.elementIndex = {};
    S.editable = !!editable;
    if (info) S.branch = info;
    S.graph = null; S.graphError = null; S.mapPos = {}; S.mapView = {};
    if (!keep) Loading.into(detailInner(), { center: true });
    var res = await Promise.allSettled([
        SemanticLayerAPI.getSemanticTables(versionId),
        SemanticLayerAPI.getExpressions(versionId),
        SemanticLayerAPI.getJoins(versionId),
        SemanticLayerAPI.getSemanticContext(versionId)
    ]);
    if (seq !== S.loadSeq) return;
    S.models = res[0].status === 'fulfilled' ? (res[0].value || []) : [];
    S.expressions = res[1].status === 'fulfilled' ? (res[1].value || []) : [];
    S.joins = res[2].status === 'fulfilled' ? (res[2].value || []) : [];
    S.sc = res[3].status === 'fulfilled' ? ((res[3].value && res[3].value.items) || []) : null;
    S.scError = res[3].status === 'rejected' ? ((res[3].reason && res[3].reason.message) || '') : null;
    S.scApplies = res[3].status === 'fulfilled' ? ((res[3].value && res[3].value.applicability) || null) : null;
    S.citesJudged = res.every(function (r) { return r.status === 'fulfilled'; });
    S.scReading = false;
    // 셋 중 하나만 실패해도 말한다 — 조용히 [] 로 두면 "Expression 0개" 로 읽힌다. Semantic Context 는 그 탭이 말한다.
    res.slice(0, 3).forEach(function (r) {
        if (r.status === 'rejected') SemanticUtils.showAlert(t('loadFailed', r.reason && r.reason.message), 'error');
    });
    reindex();
    render();
    // 참조 그래프는 SQL 분석이라 늦다(1–2s) — 화면은 기다리지 않고, 오면 다시 그린다.
    SemanticLayerAPI.getReferenceGraph(versionId).then(function (g) {
        if (seq !== S.loadSeq) return;
        S.graph = g;
        reindex();
        render();
    }).catch(function (err) {
        // 그래프 없이도 화면은 서지만 참조 칸은 "읽는 중" 으로 남지 않고 못 받았다고 말한다.
        if (seq !== S.loadSeq) return;
        console.warn('[SlExplorer] reference graph load failed:', err);
        S.graphError = (err && err.message) || '';
        render();
    });
}
/** 쓰기 뒤 — 같은 version 을 다시 읽는다. 열어 둔 것의 이름이 바뀌었으면 id 로 찾아 주소를 고친다. */
async function reloadAfterWrite(follow) {
    var a = S.address;
    await load(S.versionId, S.editable, null, a.tab === 'context');
    if (follow && follow.kind && follow.id != null) {
        var item = follow.kind === 'expression' ? S.index.expression(follow.id)
            : follow.kind === 'join' ? S.index.join(follow.id) : S.index.model(follow.id);
        if (item && item.name !== (a[follow.kind] || '')) {
            var target = { tab: 'semantic' }; target[follow.kind] = item.name;
            go(hrefFor(target), true);
        }
    }
}
function reindex() {
    S.index = buildSlIndex({ models: S.models, expressions: S.expressions, joins: S.joins, graph: S.graph, contexts: S.sc || [] });
}

// ===== routing =====

export function go(href, replace, detail) {
    var url = href && href !== '?' ? href : '';
    var state = detail ? { slDetail: true } : null;
    if (replace) frameHistory.replaceState(state, '', url); else frameHistory.pushState(state, '', url);
    S.scEdit = null;
    S.scNote = null;
    setAddress(parseSlAddress(href || ''));
    render();
}

// 다른 Model 로 옮겨 가면 그 Model 은 펼친다 — 전에 접어 두었어도, 연 것의 Element 가 안 보이면 길을 잃는다.
function setAddress(next) {
    if (next.table && lower(next.table) !== lower(S.address.table)) delete S.navOpen[lower(next.table)];
    S.address = next;
}

function isExpanded(m) {
    var k = lower(m.name);
    return Object.prototype.hasOwnProperty.call(S.navOpen, k) ? S.navOpen[k] : lower(S.address.table) === k;
}

function toggleModel(name) {
    var m = S.index.modelNamed(name);
    if (!m) return;
    S.navOpen[lower(m.name)] = !isExpanded(m);
    renderNav();
    var btn = document.querySelector('#slNavList [data-toggle="' + (window.CSS && CSS.escape ? CSS.escape(m.name) : m.name) + '"]');
    if (btn) btn.focus();
}

function onClick(ev) {
    if (ev.defaultPrevented || ev.button !== 0 || ev.metaKey || ev.ctrlKey || ev.shiftKey || ev.altKey) return;
    var a = ev.target.closest && ev.target.closest('a');
    if (!a || !S.root || !S.root.contains(a)) return;
    var href = a.getAttribute('href');
    if (!href || href.charAt(0) !== '?') return;
    ev.preventDefault();
    // 이미 연 Model 을 다시 누르면 같은 주소다 — 그 대신 Element 목록을 접고 편다.
    if (a.hasAttribute('data-branch') && a.classList.contains('explorer__item--active')) {
        toggleModel(a.getAttribute('data-branch'));
        return;
    }
    // 아무것도 안 연 주소는 둘이다(목록 · Semantic Table Map) — 목록 쪽 항목이나 상세 안의 링크로 갔으면 상세 걸음이고,
    // 돌아가기와 목록 머리(탭·거르기)는 아니다. 좁은 화면에서만 뜻이 있다(explorer.css).
    var detail = !a.hasAttribute('data-sl-back') && !!a.closest('.explorer__list, .explorer__detail');
    ContextViews.afterDiscard(function () {
        go(href, false, detail);
        var d = document.getElementById('slDetail');
        if (!d) return;
        d.scrollTop = 0;
        // 좁은 화면에서는 판이 아니라 페이지가 스크롤한다(explorer.css) — 상세를 새로 열었으면 머리로 올린다.
        // 목록으로 돌아간 때는 applyStep 이 보던 자리를 되돌려 놓았다.
        if (detail && S.root) S.root.scrollTop = 0;
    });
}

// ===== render =====

function detailInner() { return document.getElementById('slDetailInner'); }

function render() {
    // 앱의 탭은 Semantic Layer·Semantic Context 둘이다 — 다른 탭(Document·Drift)의 주소로 와도 첫 탭을 그린다.
    if (S.address.tab !== 'semantic' && S.address.tab !== 'context') S.address = parseSlAddress('');
    var a = S.address;
    document.querySelectorAll('#slTabs [data-tab]').forEach(function (tab) {
        var on = tab.getAttribute('data-tab') === a.tab;
        tab.classList.toggle('tabs__tab--active', on);
        tab.setAttribute('aria-selected', on ? 'true' : 'false');
        tab.setAttribute('href', slAddress({ tab: tab.getAttribute('data-tab') }) || '?');
    });
    applyStep();
    renderNavTop();
    // version 을 받기 전에는 그릴 것이 없다 — id 기반 조회(Element 등)는 version 이 있어야 선다.
    if (S.versionId == null) {
        var box = detailInner();
        Loading.into(box, { center: true });
        return;
    }
    renderNav();
    renderDetail();
}

// 좁은 화면에서 탐색기는 목록 → 상세 두 걸음이다(explorer.css). 무엇을 열었으면 상세다. 아무것도 안 연 주소는 목록이기도 하고
// Semantic Table Map 이기도 해 주소가 가르지 못한다 — 그 둘은 history.state 가 말한다.
function detailStep() {
    return openedKind(S.address) !== 'overview' || !!(frameHistory.state && frameHistory.state.slDetail);
}

function applyStep() {
    var explorer = document.getElementById('slExplorer');
    if (!explorer) return;
    var a = S.address;
    var steps = a.tab === 'semantic' || a.tab === 'context';
    var detail = steps && detailStep();
    explorer.classList.toggle('explorer--detail', detail);
    S.root.classList.toggle('sl-page--detail', detail);
    var back = document.getElementById('slBack');
    if (back && steps) {
        back.setAttribute('href', hrefFor({ tab: a.tab }) || '?');
        back.textContent = t('tab.' + a.tab);
    }
    // 목록과 상세가 한 페이지 스크롤을 나눠 쓴다 — 상세로 들어갈 때 목록 자리를 적어 두고, 돌아오면 그 자리에 선다.
    if (S.step != null && S.step !== detail) {
        if (detail) { S.listScroll = S.root.scrollTop; S.root.scrollTop = 0; }
        else S.root.scrollTop = S.listScroll || 0;
    }
    S.step = detail;
}

function renderNavTop() {
    var search = document.getElementById('slNavSearch');
    if (search && document.activeElement !== search) search.value = S.address.q || '';
    if (search) {
        // nav 폭(최대 280px)에 긴 안내가 잘린다 — placeholder 는 짧게, 무엇을 찾는지는 title·aria-label 이 말한다
        var searchHint = S.address.tab === 'context' ? t('ctx.nav.search') : t('nav.search');
        search.placeholder = t('nav.searchPlaceholder');
        search.title = searchHint;
        search.setAttribute('aria-label', searchHint);
    }
    var kinds = document.getElementById('slNavKind');
    if (!kinds) return;
    // Semantic Context 는 검색칸만 — Memory·Skill 은 navigator 의 두 묶음이 이미 가른다.
    kinds.hidden = S.address.tab === 'context';
    if (kinds.hidden) { kinds.innerHTML = ''; return; }
    var opts = [['all', t('nav.all')], ['table', t('kind.tables')], ['expression', t('kind.expressions')], ['join', t('kind.joins')]];
    kinds.innerHTML = opts.map(function (o) {
        var on = S.address.kind === o[0];
        return '<a class="segmented__option' + (on ? ' segmented__option--active' : '') + '" href="'
            + esc(slAddress(Object.assign({}, S.address, { kind: o[0] }))) + '"' + (on ? ' aria-current="true"' : '') + '>' + esc(o[1]) + '</a>';
    }).join('');
}

// 이름(식별자)은 앞이 같고 끝만 다른 것이 흔하다(…_2023/…_2024) — 잘릴 때 가운데를 줄여 끝 몇 글자를 늘 남긴다.
// Semantic Context 제목은 문장이라 끝을 줄이는 보통 말줄임 그대로다.
var NAV_NAME_TAIL = 10;
var NAV_IDENTIFIER_KINDS = { table: true, column: true, expression: true, join: true };
function navName(kind, label) {
    var chars = Array.from(label == null ? '' : String(label));
    if (!NAV_IDENTIFIER_KINDS[kind] || chars.length <= NAV_NAME_TAIL * 2) return '<span class="explorer__item-name">' + esc(label) + '</span>';
    return '<span class="explorer__item-name explorer__item-name--split"><span class="explorer__item-name-head">'
        + esc(chars.slice(0, -NAV_NAME_TAIL).join('')) + '</span><span class="explorer__item-name-tail">'
        + esc(chars.slice(-NAV_NAME_TAIL).join('')) + '</span></span>';
}
function navItem(kind, label, href, opts) {
    opts = opts || {};
    return '<a class="explorer__item' + (opts.active ? ' explorer__item--active' : '') + (opts.child ? ' explorer__item--child' : '')
        + (opts.muted ? ' explorer__item--muted' : '') + '" href="' + esc(href) + '"' + (opts.active ? ' aria-current="page"' : '')
        + (opts.branch != null ? ' data-branch="' + esc(opts.branch) + '" aria-expanded="' + (opts.expanded ? 'true' : 'false') + '"' : '')
        + (opts.title ? ' title="' + esc(opts.title) + '"' : '') + '>'
        + kindGlyph(kind) + navName(kind, label)
        + (opts.flag ? '<span class="explorer__item-flag explorer__item-flag--' + opts.flag + '" aria-label="' + esc(opts.flagLabel || '') + '"></span>' : '')
        + (opts.meta ? '<span class="explorer__item-meta' + (opts.metaCount ? ' explorer__item-meta--count' : '') + '">' + esc(opts.meta) + '</span>' : '') + '</a>';
}
function navGroup(kind, label, count, act) {
    return '<div class="explorer__group">' + kindGlyph(kind) + '<span>' + esc(label) + ' · ' + count + '</span>'
        + (act && S.editable ? '<button type="button" class="button button--ghost button--xs explorer__group-add" data-act="' + act + '" data-tooltip="' + esc(t('add.' + kind)) + '" aria-label="' + esc(t('add.' + kind)) + '">+</button>' : '')
        + '</div>';
}

function renderNav() {
    var list = document.getElementById('slNavList');
    if (!list) return;
    if (S.address.tab === 'context') { ContextViews.renderNav(list, api); return; }
    var a = S.address, q = lower(a.q), hit = function (s) { return !q || lower(s).indexOf(q) >= 0; };
    var kind = openedKind(a);
    var h = '<a class="explorer__top' + (kind === 'overview' ? ' explorer__item--active' : '') + '" href="' + esc(hrefFor({ tab: 'semantic' })) + '">'
        + '<span class="sl-kind sl-kind--graph" aria-hidden="true"></span>' + esc(overviewTitle()) + '</a>';
    if (a.kind === 'all' || a.kind === 'table') {
        var body = '';
        // 옛 전역 검색처럼 라벨·설명도 본다 — 물리 이름을 몰라도 뜻으로 찾는다.
        var found = searchModels(S.index.models, function (m) { return S.elements[idOf(m, 'tableId')]; }, a.q);
        found.forEach(function (f) {
            var m = f.model, els = S.elements[idOf(m, 'tableId')], elHits = f.elHits;
            var open = lower(a.table) === lower(m.name);
            var expanded = isExpanded(m);
            body += '<div class="explorer__branch"><button type="button" class="explorer__toggle" data-toggle="' + esc(m.name) + '"'
                + ' aria-expanded="' + (expanded ? 'true' : 'false') + '" aria-label="' + esc(t(expanded ? 'nav.collapse' : 'nav.expand', m.name)) + '"></button>'
                + navItem('table', m.name, modelHref(m), { active: open && !a.column, muted: f.weak,
                    meta: m.unverified ? 'Unverified' : null,
                    title: f.weak ? tableLabel(m) + ' · ' + t('nav.descriptionHit') : tableLabel(m), branch: m.name, expanded: expanded })
                + '</div>';
            // 검색 중에는 펼침과 상관없이 걸린 Element 만 — 펼친 Model 의 전체 목록을 깔면 걸린 것이 묻힌다.
            var children = q ? elHits : (expanded ? (els || []) : []);
            if (expanded && !els && !S.elementFailed[idOf(m, 'tableId')]) ensureElements(m).then(function () { renderNav(); }).catch(notifyElementsFailed);
            children.forEach(function (e) {
                var vis = (e.visibility || '').toUpperCase();
                body += navItem('column', e.name || e.column, elementHref(m, e), { child: true, muted: vis !== 'INCLUDED', title: e.label || e.description || '',
                    active: open && lower(a.column) === lower(e.name || e.column) });
            });
        });
        h += navGroup('table', t('kind.tables'), q ? found.length + '/' + S.index.models.length : S.index.models.length) + body;
    }
    if (a.kind === 'all' || a.kind === 'expression') {
        var xs = S.index.expressions.filter(function (x) { return hit(x.name) || (a.kind === 'expression' && hit(x.expr)); });
        h += navGroup('expression', t('kind.expressions'), q ? xs.length + '/' + S.index.expressions.length : xs.length, 'add-expression');
        xs.forEach(function (x) {
            h += navItem('expression', x.name, exprHref(x), { active: lower(a.expression) === lower(x.name),
                meta: (x.referenceable ? 'EXPRESSION() · ' : '') + S.index.modelsOf('expression', x).map(function (m) { return m.name; }).join(' · ') });
        });
    }
    if (a.kind === 'all' || a.kind === 'join') {
        var js = S.index.joins.filter(function (j) { return hit(j.name) || (a.kind === 'join' && hit(j.expr)); });
        h += navGroup('join', t('kind.joins'), q ? js.length + '/' + S.index.joins.length : js.length, 'add-join');
        js.forEach(function (j) {
            h += navItem('join', j.name, joinHref(j), { active: lower(a.join) === lower(j.name),
                meta: S.index.modelsOf('join', j).map(function (m) { return m.name; }).join(' · ') });
        });
    }
    list.innerHTML = h;
    list.querySelectorAll('[data-toggle]').forEach(function (b) {
        b.addEventListener('click', function () { toggleModel(b.getAttribute('data-toggle')); });
    });
    var addX = list.querySelector('[data-act="add-expression"]');
    if (addX) addX.addEventListener('click', function () {
        ExpressionEditor.showCreate(S.versionId, function () { reloadAfterWrite(); });
    });
    var addJ = list.querySelector('[data-act="add-join"]');
    if (addJ) addJ.addEventListener('click', function () {
        JoinEditor.showCreate(S.versionId, function () { reloadAfterWrite(); });
    });
    revealActive(list);
}

// 인용·'참조하는 곳'·주소로 건너오면 연 항목이 목록 판 밖에 있다 — 연 것이 바뀐 때만 판을 옮긴다.
// 펼침·검색처럼 같은 것을 연 채 다시 그릴 때 옮기면 사람이 내려 둔 자리를 빼앗는다.
// scrollIntoView 가 아니라 판의 scrollTop 만 — 좁은 화면에서는 페이지가 스크롤하고 그 자리는 applyStep 이 쥔다.
function revealActive(list) {
    var a = S.address;
    var key = [openedKind(a), a.table, a.column, a.expression, a.join].map(lower).join('|');
    if (S.navRevealed === key) return;
    var item = list.querySelector('.explorer__item--active');
    // Semantic Column 을 아직 받지 못해 연 항목이 목록에 없으면 받은 뒤 다시 그릴 때 옮긴다.
    if (!item) return;
    var box = list.getBoundingClientRect();
    // 좁은 화면의 상세 걸음에서는 목록이 숨어 잴 것이 없다 — 목록으로 돌아와 다시 그릴 때 옮긴다.
    if (!box.height) return;
    S.navRevealed = key;
    var r = item.getBoundingClientRect();
    if (r.top < box.top) list.scrollTop += r.top - box.top;
    else if (r.bottom > box.bottom) list.scrollTop += r.bottom - box.bottom;
}

function renderDetail() {
    var box = detailInner();
    if (!box) return;
    var a = S.address, kind = openedKind(a);
    if (a.tab === 'context') { ContextViews.renderDetail(box, api); return; }
    if (kind === 'overview') {
        // navigator 를 Expression·Join 으로 거르면 첫 화면은 그 목록이다 — SQL 본문을 한 번에 훑는 자리(옛 카드의 몫).
        if (a.kind === 'expression' || a.kind === 'join') return renderSqlList(box, a.kind);
        return renderOverview(box);
    }
    if (kind === 'table' || kind === 'column') {
        var m = S.index.modelNamed(a.table);
        if (!m) return notFound(box, t('kind.table'), a.table);
        if (kind === 'table') return renderModel(box, m);
        return renderElement(box, m, a.column);
    }
    if (kind === 'expression') {
        var x = S.index.expressionNamed(a.expression);
        return x ? renderSqlNode(box, 'expression', x) : notFound(box, t('kind.expression'), a.expression);
    }
    var j = S.index.joinNamed(a.join);
    return j ? renderSqlNode(box, 'join', j) : notFound(box, t('kind.join'), a.join);
}

function notFound(box, kindLabel, name) {
    // 다른 Branch 로 옮긴 뒤 그 이름이 없는 주소이거나, 이름이 바뀐 것이다.
    box.innerHTML = '<div class="empty-state"><p>' + esc(t('notFound', kindLabel, name)) + '</p>'
        + '<p><a href="' + esc(hrefFor({ tab: 'semantic' })) + '">' + esc(overviewTitle()) + '</a></p></div>';
}

function crumb(parts) {
    return '<nav class="sl-crumb" aria-label="breadcrumb">' + parts.map(function (p) {
        return p.href ? '<a href="' + esc(p.href) + '">' + esc(p.label) + '</a>' : '<span>' + esc(p.label) + '</span>';
    }).join('<span aria-hidden="true"> / </span>') + '</nav>';
}
function pageHead(kind, title, extraHtml, actionsHtml) {
    return '<div class="sl-page-head">' + kindGlyph(kind) + '<h2 class="sl-page-head__title">' + esc(title) + '</h2>' + (kind === 'graph' ? '' : kindPill(kind))
        + (extraHtml || '') + (actionsHtml ? '<div class="sl-page-head__actions">' + actionsHtml + '</div>' : '') + '</div>';
}
function card(title, count, hint, bodyHtml, opts) {
    opts = opts || {};
    return '<section class="card sl-card' + (opts.cls ? ' ' + opts.cls : '') + '"><div class="card__header card__header--bar">'
        + (hint ? '<div class="info-tip-head"><h3 class="card__title">' + esc(title) + '</h3>' + infoTip(hint) + '</div>' : '<h3 class="card__title">' + esc(title) + '</h3>')
        + (count != null ? '<span class="pill pill--neutral pill--rounded">' + count + '</span>' : '')
        + (opts.actions ? '<div class="card__actions">' + opts.actions + '</div>' : '') + '</div>'
        + (opts.flush ? bodyHtml : '<div class="card__body">' + bodyHtml + '</div>') + (opts.footer ? '<div class="card__footer">' + opts.footer + '</div>' : '') + '</section>';
}
/** item.section 이 바뀌는 자리에 그 묶음의 머리가 선다 — section 없는 것을 앞에, 묶음 있는 것을 뒤에 둔다. */
function refList(items, emptyText) {
    if (!items.length) return '<p class="sl-refs__empty">' + esc(emptyText || t('none')) + '</p>';
    var section = null;
    return '<ul class="sl-refs">' + items.map(function (it) {
        var head = '';
        if (it.section && it.section !== section) { section = it.section; head = '<li class="sl-refs__section">' + esc(section) + '</li>'; }
        return head + '<li class="sl-refs__item">' + kindGlyph(it.kind) + '<div class="sl-refs__main"><a href="' + esc(it.href) + '">' + esc(it.label) + '</a>'
            + (it.via ? '<div class="sl-refs__via">' + esc(it.via) + '</div>' : '') + '</div>'
            + (it.badge ? '<span class="sl-refs__badge">' + it.badge + '</span>' : '') + '</li>';
    }).join('') + '</ul>';
}
/** 본문 속 [[인용]] 을 그 페이지로 가는 링크로 — 설명은 문장이라 SQL 처럼 칠하지 않는다. */
function proseWithCitations(text) {
    if (!text) return '';
    return esc(text).replace(/\[\[([^\[\]\r\n]+)\]\]/g, function (all, name) {
        return citeLink(name.replace(/&amp;/g, '&'), all);
    });
}
var CITE_CLASS = { table: 'cite cite--table', column: 'cite cite--column', expression: 'cite cite--expr', join: 'cite cite--join', context: 'cite cite--context' };
function citationHref(r) {
    if (r.kind === 'column') return hrefFor({ tab: 'semantic', table: r.model.name, column: r.element });
    if (r.kind === 'expression') return exprHref(r.item);
    if (r.kind === 'join') return joinHref(r.item);
    if (r.kind === 'context') return ContextViews.itemHref(api, r.item);
    return modelHref(r.item);
}
/** 가리키는 것이 없는 인용은 링크가 아니라 그어 둔 이름이다 — Semantic Context 본문의 칩(citeChip)과 같은 모양. */
function citeLink(name, shown) {
    var r = S.index.resolveCitation(name);
    var label = shown || ('[[' + esc(name) + ']]');
    if (!r && S.citesJudged) return '<span class="cite cite--broken cite--struck" data-cite="' + esc(name) + '" data-tooltip="' + esc(t('ctx.cite.missing')) + '">' + label + '</span>';
    if (!r) return '<span class="cite" data-cite="' + esc(name) + '">' + label + '</span>';
    return '<a class="' + CITE_CLASS[r.kind] + '" data-cite="' + esc(name) + '" href="' + esc(citationHref(r)) + '">' + label + '</a>';
}
/**
 * Semantic Context 본문의 인용 칩 — 판정은 서버가 준 것(status)이다. 없는 것은 그어 두고 링크를 걸지 않는다.
 * 가려진 것(EXCLUDED 등)은 링크는 살리고 색으로 말한다.
 */
function citeChip(name, status) {
    var r = status === 'MISSING' ? null : S.index.resolveCitation(name);
    var glyph = r ? kindGlyph(r.kind === 'context' ? 'skill' : r.kind) : '';
    if (!r) return '<span class="cite cite--broken cite--struck" data-tooltip="' + esc(t('ctx.cite.missing')) + '">' + esc(name) + '</span>';
    return '<a class="' + CITE_CLASS[r.kind] + (status === 'HIDDEN' ? ' cite--inactive' : '') + '" href="' + esc(citationHref(r)) + '"'
        + (status === 'HIDDEN' ? ' data-tooltip="' + esc(t('ctx.cite.hidden')) + '"' : '') + '>' + glyph + esc(name) + '</a>';
}
function neighborCard(center, neighbors, hint) {
    var more = neighbors.length > NEIGHBOR_MAX ? neighbors.length - NEIGHBOR_MAX : 0;
    var body = neighbors.length
        ? neighborhoodSvg(center, neighbors.slice(0, NEIGHBOR_MAX), t('neighborhood.aria', center.label))
        : '<p class="sl-refs__empty">' + esc(t('neighborhood.empty')) + '</p>';
    return card(t('neighborhood.title'), null, hint || t('neighborhood.hint'), body, { flush: true, cls: 'sl-card--graph',
        footer: legend(['join', 'ref', 'cite'], more ? t('neighborhood.more', more) : null) });
}
/**
 * 함정: 범례 뒤에 잇는 말은 {@code note} 로 넘긴다 — 묶음 밖에 글로 이어 붙이면 묶음의 기준선(빈 선 모양 상자의 바닥, 줄의
 * 가운데쯤)에 맞춰 서서 반 줄 아래로 처진다.
 */
function legend(kinds, note) {
    return '<span class="sl-legend">' + kinds.map(function (k) {
        return '<span class="sl-legend__item"><i class="' + LEGEND_CLASS[k] + '"></i>' + esc(t('legend.' + k)) + '</span>';
    }).join('') + (note ? '<span class="sl-legend__item sl-legend__note">· ' + esc(note) + '</span>' : '') + '</span>';
}
function wireGraphs(box) { box.querySelectorAll('svg.sl-graph').forEach(wireGraphHover); }

// ----- overview -----

function tableLabel(m) {
    var schema = m.schemaName && String(m.schemaName).trim() ? m.schemaName : SourceRegistry.defaultSchemaOfBinding(m.universeSourceId);
    return [schema, m.tableName].filter(Boolean).join('.');
}
/**
 * 실효 스키마.테이블 — 런타임은 Model 의 스키마가 비면 그 소스의 기본 스키마로 푼다. 지정한 값과 물려받은 값을 다른
 * 모양으로 그려야 "merge 로 지정이 날아갔다" 가 보인다(둘을 같은 모양으로 그리면 그 손실이 숨는다).
 */
// DDL 로 만들어 아직 DB 에서 확인되지 않은 Semantic Table — 병합을 막는 상태라 눈에 남긴다(판정 칩).
function unverifiedBadge(m) {
    if (!m.unverified) return '';
    return ' <span class="status-badge status-badge--warning" translate="no">Unverified</span>' + infoTip(t('model.unverifiedHint'));
}

function tablePill(m) {
    var override = !!(m.schemaName && String(m.schemaName).trim());
    var label = tableLabel(m);
    if (!label) return '';
    var inherited = !override && SourceRegistry.defaultSchemaOfBinding(m.universeSourceId);
    return '<span class="pill ' + (override ? 'pill--blue' : 'pill--neutral') + '"'
        + (override || inherited ? ' data-tooltip="' + esc(I18n.t(override ? 'semantic_layer.tables.schemaOverride' : 'semantic_layer.tables.schemaInherited')) + '"' : '')
        + '>' + esc(label) + '</span>';
}

function renderOverview(box) {
    // 지도는 상자 폭을 화면 글꼴로 잰다(sl-graph-svg mapMeasure) — 글꼴 파일이 오기 전에 그리면 임시 글꼴로 재서, 글꼴이
    // 바뀐 뒤 이름이 상자 밖으로 넘친다. 글꼴이 다 오면 첫 화면에 머물러 있을 때만 한 번 다시 그린다.
    if (document.fonts && document.fonts.status !== 'loaded' && !S.fontWait) {
        S.fontWait = true;
        document.fonts.ready.then(function () {
            S.fontWait = false;
            if (S.address.tab === 'semantic' && openedKind(S.address) === 'overview') renderDetail();
        });
    }
    var idx = S.index, models = idx.models;
    var withJoins = models.filter(function (m) { return idx.joinsOfModel(m).length > 0; });
    var graphHtml;
    if (!idx.hasGraph) {
        graphHtml = graphPending();
    } else if (!withJoins.length) {
        graphHtml = '<p class="sl-refs__empty">' + esc(t('overview.noJoins')) + '</p>';
    } else if (withJoins.length > GRAPH_MAX_MODELS) {
        graphHtml = '<p class="sl-refs__empty">' + esc(t('overview.tooMany', withJoins.length, GRAPH_MAX_MODELS)) + '</p>';
    } else {
        var hubMin = Math.max(4, Math.ceil(Math.sqrt(withJoins.length)));
        var nodes = withJoins.map(function (m) {
            var nj = idx.joinsOfModel(m).length;
            return { key: 'table:' + idOf(m, 'tableId'), label: m.name, sub: tableLabel(m), href: modelHref(m), meta: t('overview.joinCount', nj), hub: nj >= hubMin, title: tableLabel(m) };
        });
        var edges = idx.joins.map(function (j) {
            return { key: 'join:' + idOf(j, 'joinId'), label: j.name, href: joinHref(j),
                modelKeys: idx.modelsOf('join', j).map(function (m) { return 'table:' + idOf(m, 'tableId'); }) };
        });
        var extras = S.overviewExprs ? idx.expressions.map(function (x) {
            return { key: 'expression:' + idOf(x, 'expressionId'), label: x.name, href: exprHref(x),
                modelKeys: idx.modelsOf('expression', x).map(function (m) { return 'table:' + idOf(m, 'tableId'); }) };
        }).filter(function (x) { return x.modelKeys.length; }) : [];
        var map = joinGraphSvg(nodes, edges, extras, t('overview.title'), S.mapPos, {
            more: function (names) { return t('overview.moreExpressions', names.length, names.join(', ')); },
            models: function (names) { return t('overview.expressionModels', names.join(', ')); }
        });
        graphHtml = '<div class="sl-map" tabindex="0" style="height: min(70vh, ' + (map.height + 24) + 'px)">' + map.html
            + '<div class="sl-map__zoom" role="group">'
            + '<button type="button" data-zoom="out" title="' + esc(t('overview.zoomOut')) + '" aria-label="' + esc(t('overview.zoomOut')) + '">−</button>'
            + '<button type="button" class="sl-map__pct" data-zoom="reset" title="' + esc(t('overview.zoomReset')) + '">100%</button>'
            + '<button type="button" data-zoom="in" title="' + esc(t('overview.zoomIn')) + '" aria-label="' + esc(t('overview.zoomIn')) + '">+</button>'
            + '<button type="button" class="sl-map__fit" data-zoom="fit" title="' + esc(t('overview.zoomFitHint')) + '">' + esc(t('overview.zoomFit')) + '</button></div>'
            + '<div class="sl-map__mini" hidden><svg viewBox="0 0 ' + map.width + ' ' + map.height + '" preserveAspectRatio="xMidYMid meet" aria-hidden="true">'
            + '<use href="#sl-map-content"/><rect class="sl-map__mini-view"/></svg></div></div>';
    }
    var lonely = idx.hasGraph ? models.length - withJoins.length : 0;
    var toggle = idx.hasGraph && withJoins.length && withJoins.length <= GRAPH_MAX_MODELS
        ? '<div class="segmented segmented--sm" role="group">'
            + '<button type="button" class="segmented__option' + (S.overviewExprs ? '' : ' segmented__option--active') + '" data-ov="0">' + esc(t('overview.modelsJoins')) + '</button>'
            + '<button type="button" class="segmented__option' + (S.overviewExprs ? ' segmented__option--active' : '') + '" data-ov="1">' + esc(t('overview.plusExpressions')) + '</button></div>'
            + '<button type="button" class="button button--ghost button--xs" data-act="map-labels" aria-pressed="' + S.mapLabels + '">' + esc(t('overview.joinNames')) + '</button>'
            + '<button type="button" class="button button--ghost button--xs" data-act="reset-map"' + (Object.keys(S.mapPos).length ? '' : ' hidden') + '>' + esc(t('overview.resetLayout')) + '</button>'
        : '';

    var rows = models.map(function (m) {
        var users = idx.usersOfModel(m).filter(function (u) { return u.kind === 'expression'; });
        // 설명은 가장 긴 칸이라 Model 페이지 머리의 설명처럼 표 폭 전체를 쓰는 다음 줄에 — 한 Model 의 두 줄을 tbody 하나로 묶는다.
        // Semantic Column 표와 같은 규칙 — Physical Table 은 이름을 덮어쓴 Semantic Table 에만 이름 아래에 단다(SemanticNames#physicalTable 처럼 대소문자는 보지 않는다).
        var physical = m.tableName && lower(m.tableName) !== lower(m.name) ? tableLabel(m) : '';
        return '<tbody class="sl-row-group"><tr><td class="row-link-cell"><a class="row-link" href="' + esc(modelHref(m)) + '">' + esc(m.name)
            + (physical ? '<span class="sl-cell-name__physical">' + esc(t('col.table')) + ' <code class="code-preview code-preview--inline">' + esc(physical) + '</code></span>' : '')
            + '</a></td>'
            + '<td>' + (idx.hasGraph ? idx.joinsOfModel(m).length : '—') + '</td>'
            + '<td>' + (idx.hasGraph ? users.length : '—') + '</td></tr>'
            + (m.description ? '<tr class="sl-row-group__desc"><td colspan="3"><div class="sl-desc">' + proseWithCitations(m.description) + '</div></td></tr>' : '')
            + '</tbody>';
    }).join('');
    box.innerHTML = crumb([{ label: t('tab.semantic') }])
        + pageHead('graph', overviewTitle(), '', '')
        + '<p class="sl-sub">' + esc(t('overview.sub', models.length, idx.joins.length, idx.expressions.length)) + '</p>'
        + card(t('overview.title'), null, t('overview.hint'), graphHtml, { flush: true, cls: 'sl-card--graph', actions: toggle,
            footer: legend(S.overviewExprs ? ['join', 'hop', 'hub', 'expression'] : ['join', 'hop', 'hub'], lonely ? t('overview.lonely', lonely) : null) })
        + card(t('kind.tables'), models.length, t('overview.tableHint'),
            models.length
                ? '<div class="admin-table-scroll"><table class="admin-table"><thead><tr><th>' + esc(t('col.model')) + '</th>'
                    + '<th>' + esc(t('kind.joins')) + '</th><th>' + esc(t('col.usedByExpressions')) + '</th></tr></thead>' + rows + '</table></div>'
                : '<div class="empty-state"><p>' + esc(t('overview.noModels')) + '</p></div>', { flush: true })
        + maskSettingsCard();
    box.querySelectorAll('[data-ov]').forEach(function (b) {
        b.addEventListener('click', function () { S.overviewExprs = b.getAttribute('data-ov') === '1'; renderDetail(); });
    });
    wireMaskFolds(box);
    wireMaskFallback(box);
    wireMaskingExceptions(box);
    wireGraphs(box);
    var reset = box.querySelector('[data-act="reset-map"]');
    if (reset) reset.addEventListener('click', function () { S.mapPos = {}; renderDetail(); });
    var labels = box.querySelector('[data-act="map-labels"]'), mapSvg = box.querySelector('svg.sl-graph--map');
    if (mapSvg) mapSvg.classList.toggle('sl-graph--labels', S.mapLabels);
    if (labels) labels.addEventListener('click', function () {
        S.mapLabels = !S.mapLabels;
        labels.setAttribute('aria-pressed', String(S.mapLabels));
        mapSvg.classList.toggle('sl-graph--labels', S.mapLabels);
    });
    // 칸 하나를 옮겨도 선의 차선·교차는 판 전체로 다시 정해진다 — 다시 그린다.
    wireMap(box.querySelector('.sl-map'), S.mapView, function (cells) { S.mapPos = cells; renderDetail(); });
}

// 드물게 고치는 가림 설정 둘은 목록 아래에 접어 두고, 지금 값은 접힌 줄이 말한다. 펼친 것은 S.maskOpen 이 기억한다 — 지도를
// 만질 때마다 이 화면을 통째로 다시 그린다.
function maskSettingsCard() {
    return '<section class="card sl-card"><div class="card__header card__header--bar"><h3 class="card__title">' + esc(t('maskSettings.title')) + '</h3>'
        + '<span class="pill pill--amber">' + esc(t('maskSettings.immediate')) + '</span></div>'
        + maskFold('fallback', t('maskFallback.name'), '<div data-mask-fallback>' + refsLoading() + '</div>')
        + maskFold('exceptions', t('maskingException.title'), '<div data-mask-exceptions>' + refsLoading() + '</div>')
        + '</section>';
}
function maskFold(key, title, bodyHtml) {
    return '<details class="sl-fold" data-mask-fold="' + key + '"' + (S.maskOpen[key] ? ' open' : '') + '><summary class="sl-fold__head">'
        + '<span class="sl-strong">' + esc(title) + '</span><span class="sl-fold__value" data-fold-value>' + Loading.html({ inline: true }) + '</span></summary>'
        + bodyHtml + '</details>';
}
function wireMaskFolds(box) {
    box.querySelectorAll('[data-mask-fold]').forEach(function (d) {
        d.addEventListener('toggle', function () { S.maskOpen[d.getAttribute('data-mask-fold')] = d.open; });
    });
}
// 접힌 줄은 한 줄이라 넘치면 잘린다 — 전문은 title 에 둔다.
function foldValue(holder, text) {
    var value = holder.closest('[data-mask-fold]').querySelector('[data-fold-value]');
    value.textContent = text;
    value.setAttribute('title', text);
}

// Fallback Policy Name — 결과 컬럼 하나에 정책이 다른 컬럼이 섞여 정책명을 하나로 정할 수 없을 때 API 응답에
// 싣는 이름. version 이 아니라 DB Source 자리에 붙어 branch 와 무관하게 저장 즉시 반영된다 — 그래서 main 에서도 고친다.
function wireMaskFallback(box) {
    var holder = box.querySelector('[data-mask-fallback]');
    if (!holder) return;
    var versionId = S.versionId;
    SemanticLayerAPI.getMaskPolicyFallback(versionId).then(function (rows) {
        if (versionId !== S.versionId || !holder.isConnected) return;
        rows = Array.isArray(rows) ? rows : [];
        if (!rows.length) {
            foldValue(holder, t('maskFallback.noSources'));
            holder.innerHTML = '<p class="sl-refs__empty">' + esc(t('maskFallback.noSources')) + '</p>';
            return;
        }
        function labelOf(r) { return r.label || SourceRegistry.labelOfBinding(r.universeSourceId) || ('#' + r.universeSourceId); }
        function paintValue() {
            foldValue(holder, rows.map(function (r) { return labelOf(r) + ': ' + (r.name || t('maskFallback.unset')); }).join(' · '));
        }
        paintValue();
        holder.innerHTML = '<div class="admin-table-scroll"><table class="admin-table"><thead><tr><th>' + esc(t('maskFallback.source'))
            + '</th><th><div class="info-tip-head"><span>' + esc(t('maskFallback.name')) + '</span>' + infoTip(t('maskFallback.hintInfo')) + '</div></th><th></th></tr></thead><tbody>'
            + rows.map(function (r) {
                var label = labelOf(r);
                return '<tr data-binding="' + esc(r.universeSourceId) + '"><td>' + esc(label) + '</td>'
                    + '<td><input class="input--dark" maxlength="200" placeholder="' + esc(t('maskFallback.placeholder')) + '" value="' + esc(r.name || '') + '"></td>'
                    + '<td><button type="button" class="button button--ghost button--xs">' + esc(t('maskFallback.save')) + '</button></td></tr>';
            }).join('') + '</tbody></table></div>';
        holder.querySelectorAll('tr[data-binding]').forEach(function (tr, i) {
            var input = tr.querySelector('input'), save = tr.querySelector('button');
            save.addEventListener('click', function () {
                Loading.button(save, SemanticLayerAPI.saveMaskPolicyFallback(versionId, tr.getAttribute('data-binding'), input.value)).then(function (data) {
                    input.value = rows[i].name = (data && data.name) || '';
                    paintValue();
                    SemanticUtils.showAlert(t('maskFallback.saved'), 'success');
                }).catch(function (err) {
                    SemanticUtils.showAlert(t('maskFallback.saveFailed', err && err.message), 'error');
                });
            });
        });
    }).catch(function () {
        if (!holder.isConnected) return;
        foldValue(holder, I18n.t('common.loadFailed'));
        holder.innerHTML = '<div class="sl-refs__empty">' + Loading.failHtml() + '</div>';
    });
}

// Masking Exception — 관리 화면 묶음 × 역할마다 Masking 대신 원본·가림을 정하는 Universe 의 표 하나. version 이 아니라 Universe 의
// 값이라 Branch 와 무관하게 저장 즉시 반영된다. 묶음과 그 묶음을 여는 역할은 quvi-data 가 싣는다 — 여기에 사본을 두지 않는다.
// 고칠 수 없는 사람에게는 select 대신 글로 보인다: 못 고치는 칸은 거절만 낳는다.
var MX_ROLE_ORDER = ['SYSTEM_ADMIN', 'UNIVERSE_ADMIN', 'SL_MAINTAINER', 'SL_APPROVER', 'SL_EDITOR', 'AUDITOR'];
// 기본이 운영자 판정인 역할 — 나머지 역할의 기본은 고객 판정이다.
var MX_OPERATORS = { SYSTEM_ADMIN: true, UNIVERSE_ADMIN: true };

function mxLabel(kind, code) {
    var key = 'semantic_layer.explorer.maskingException.' + kind + '.' + code;
    return I18n.has(key) ? I18n.t(key) : code;
}
// 기본이 무엇인지는 역할마다 하나라 그 역할의 머리글에 한 번 적고, 칸의 값은 짧은 낱말로 둔다 — 역할 일곱 칸이 노트북 폭에
// 들어야 한다.
function mxValueLabel(value) {
    if (value === 'ORIGINAL') return t('maskingException.original');
    if (value === 'MASK') return t('maskingException.mask');
    return t('maskingException.default');
}
function mxDefaultLabel(role) {
    return t(MX_OPERATORS[role] ? 'maskingException.defaultOperator' : 'maskingException.defaultCustomer');
}

function wireMaskingExceptions(box) {
    var holder = box.querySelector('[data-mask-exceptions]');
    if (!holder) return;

    var last = null;
    function paint(data) {
        last = data;
        var groups = data.groups || [], exceptions = data.exceptions || {}, editable = data.editable === true;
        var seen = {};
        groups.forEach(function (g) { (g.roles || []).forEach(function (r) { seen[r] = true; }); });
        var roles = MX_ROLE_ORDER.filter(function (r) { return seen[r]; })
            .concat(Object.keys(seen).filter(function (r) { return MX_ROLE_ORDER.indexOf(r) < 0; }));
        var set = [];
        var rows = groups.map(function (g) {
            var opens = {};
            (g.roles || []).forEach(function (r) { opens[r] = true; });
            var mine = exceptions[g.group] || {};
            var groupName = mxLabel('group', g.group);
            var places = I18n.has('semantic_layer.explorer.maskingException.places.' + g.group) ? t('maskingException.places.' + g.group) : '';
            return '<tr><th scope="row"><div class="info-tip-head"><span class="sl-strong">' + esc(groupName) + '</span>' + infoTip(places) + '</div></th>'
                + roles.map(function (r) {
                    if (!opens[r]) {
                        return '<td class="sl-mx__none" data-tooltip="' + esc(t('maskingException.notOpened')) + '">—</td>';
                    }
                    var value = mine[r] === 'ORIGINAL' || mine[r] === 'MASK' ? mine[r] : '';
                    if (value) set.push(groupName + ' · ' + mxLabel('role', r) + ' ' + mxValueLabel(value));
                    if (!editable) {
                        return '<td' + (value ? ' class="sl-strong"' : ' class="sl-muted"') + '>' + esc(mxValueLabel(value)) + '</td>';
                    }
                    return '<td><select class="select--dark" data-group="' + esc(g.group) + '" data-role="' + esc(r) + '" aria-label="'
                        + esc(groupName + ' · ' + mxLabel('role', r)) + '">'
                        + ['', 'ORIGINAL', 'MASK'].map(function (v) {
                            return '<option value="' + v + '"' + (v === value ? ' selected' : '') + '>' + esc(mxValueLabel(v)) + '</option>';
                        }).join('') + '</select></td>';
                }).join('') + '</tr>';
        }).join('');
        foldValue(holder, set.length ? t('maskingException.set', set.length, set.join(', ')) : t('maskingException.none'));
        holder.innerHTML = '<div class="admin-table-scroll"><table class="admin-table admin-table--inert-rows sl-mx"><thead><tr><th>'
            + '<div class="info-tip-head"><span>' + esc(t('maskingException.group')) + '</span>' + infoTip(t('maskingException.hintInfo')) + '</div></th>'
            + roles.map(function (r) {
                var full = mxLabel('roleFull', r);
                return '<th' + (full !== r ? ' data-tooltip="' + esc(full) + '"' : '') + '>' + esc(mxLabel('role', r))
                    + '<div class="sl-desc">' + esc(mxDefaultLabel(r)) + '</div></th>';
            }).join('')
            + '</tr></thead><tbody>' + rows + '</tbody></table></div>'
            + '<div class="card__body"><p class="modal__hint">' + esc(t('maskingException.warning')) + '</p></div>';
        if (editable) holder.querySelectorAll('select[data-group]').forEach(function (sel) {
            sel.addEventListener('change', function () { save(sel); });
        });
    }

    // 바꾼 칸 하나를 보낸다. 저장 중에는 다른 칸을 잠근다 — 서버가 표를 읽어 고쳐 쓰므로 겹친 두 저장은 서로를 덮는다.
    function save(changed) {
        var selects = holder.querySelectorAll('select[data-group]');
        selects.forEach(function (sel) { sel.disabled = true; });
        SemanticLayerAPI.saveMaskingException(
            changed.getAttribute('data-group'),
            changed.getAttribute('data-role'),
            changed.value || null
        ).then(function (data) {
            if (!holder.isConnected) return;
            paint(Object.assign({}, data, { editable: true }));
            SemanticUtils.showAlert(t('maskingException.saved'), 'success');
        }).catch(function (err) {
            SemanticUtils.showAlert(t('maskingException.saveFailed', err && err.message), 'error');
            if (holder.isConnected && last) paint(last);
        });
    }

    SemanticLayerAPI.getMaskingExceptions().then(function (data) {
        if (holder.isConnected) paint(data || {});
    }).catch(function () {
        if (!holder.isConnected) return;
        foldValue(holder, I18n.t('common.loadFailed'));
        holder.innerHTML = '<div class="sl-refs__empty">' + Loading.failHtml() + '</div>';
    });
}

function renderSqlList(box, kind) {
    var idx = S.index, q = lower(S.address.q);
    var items = (kind === 'join' ? idx.joins : idx.expressions).filter(function (x) {
        return !q || lower(x.name).indexOf(q) >= 0 || lower(x.expr).indexOf(q) >= 0;
    });
    var title = t(kind === 'join' ? 'kind.joins' : 'kind.expressions');
    // SQL 속 식별자를 Element 로 이으려면 그 Model 의 Element 가 있어야 한다 — 받는 동안 칠하기만 하고, 오면 다시 그린다.
    var missing = {};
    items.forEach(function (x) { idx.modelsOf(kind, x).forEach(function (m) { if (!S.elements[idOf(m, 'tableId')]) missing[idOf(m, 'tableId')] = m; }); });
    var pending = Object.keys(missing).map(function (k) { return missing[k]; });
    if (pending.length) {
        Promise.all(pending.map(ensureElements)).then(function () {
            if (openedKind(S.address) === 'overview' && S.address.kind === kind) renderDetail();
        }).catch(notifyElementsFailed);
    }
    var rows = items.map(function (x) {
        var href = kind === 'join' ? joinHref(x) : exprHref(x);
        return '<li class="sl-sqllist__item"><div class="sl-sqllist__head">' + kindGlyph(kind) + '<a class="sl-strong" href="' + esc(href) + '">' + esc(x.name) + '</a>'
            + '<span class="sl-chips">' + idx.modelsOf(kind, x).map(function (m) { return chip('table', m.name, modelHref(m)); }).join('') + '</span>'
            + '</div><pre class="sg-sql sl-sqllist__sql"><code data-sql="' + esc(idOf(x, kind === 'join' ? 'joinId' : 'expressionId')) + '"></code></pre></li>';
    }).join('');
    var add = S.editable ? '<button type="button" class="button button--primary button--sm" data-act="add-' + kind + '">' + esc(t('add.' + kind)) + '</button>' : '';
    box.innerHTML = crumb([{ label: t('tab.semantic'), href: hrefFor({ tab: 'semantic', kind: 'all' }) }, { label: title }])
        + pageHead(kind === 'join' ? 'join' : 'expression', title, '', add).replace(kindPill(kind === 'join' ? 'join' : 'expression'), '')
        + '<p class="sl-sub">' + esc(t('list.sub', items.length)) + '</p>'
        + card(title, items.length, t('list.hint'), items.length ? '<ul class="sl-sqllist">' + rows + '</ul>' : '<p class="sl-refs__empty">' + esc(t('none')) + '</p>', { flush: true });
    items.forEach(function (x) {
        var code = box.querySelector('[data-sql="' + idOf(x, kind === 'join' ? 'joinId' : 'expressionId') + '"]');
        var refs = idx.refs(kind, x);
        paintSql(code, x.expr, refs.columnIds.map(elementById).filter(Boolean), refs.unchecked);
    });
    on(box, '[data-act="add-expression"]', function () { ExpressionEditor.showCreate(S.versionId, function () { reloadAfterWrite(); }); });
    on(box, '[data-act="add-join"]', function () { JoinEditor.showCreate(S.versionId, function () { reloadAfterWrite(); }); });
}

// ----- model -----

// web_quvi 머리의 단추 가운데 Audit Log 는 앱 밖 화면이라 없다. Analysis Evidence 화면은 앱 안에 있고(core/screens.js 가 이 주소로
// 옮긴다), 같은 역할이 두 화면을 읽으므로(앱 도구의 역할이 같다) web_quvi 의 canReadEvidence 판정은 늘 참이다.
function modelActions(m) {
    var h = '';
    // Access Rule 은 읽기 전용 version 에서도 연다 — 지금 무엇이 걸려 있나는 감사 정보다. 저장 표면은 편집기가 editable 로 정한다.
    h += '<button type="button" class="button button--dark button--sm" data-act="access-rules" data-tooltip="'
        + esc(I18n.t(S.editable ? 'semantic_layer.tables.accessRules' : 'semantic_layer.tables.accessRulesReadOnly')) + '">'
        + esc(I18n.t('semantic_layer.tables.accessBtn')) + '</button>';
    // 소스 목록을 싣지 않는 화면(범위 읽기)에서는 PROXY 판정을 못 하니 단추를 만들지 않는다 — 잠그면 틀린 사유가 선다.
    if (SourceRegistry.isLoaded()) {
        var proxy = SourceRegistry.isProxyBinding(m.universeSourceId);
        h += '<button type="button" class="button button--dark button--sm" data-act="enc"' + (proxy ? '' : ' disabled') + ' data-tooltip="'
            + esc(I18n.t(proxy ? 'semantic_layer.tables.encPreview' : 'semantic_layer.tables.encProxyOnly')) + '">'
            + esc(I18n.t('semantic_layer.tables.encBtn')) + '</button>';
    }
    h += '<a class="button button--dark button--sm" href="/admin/analysis-evidence?table=' + encodeURIComponent(m.name || '') + '" data-tooltip="'
        + esc(I18n.t('semantic_layer.tables.evidenceTitle')) + '">' + esc(I18n.t('semantic_layer.tables.evidenceBtn')) + '</a>';
    if (S.editable) {
        h += '<button type="button" class="button button--dark button--sm" data-act="edit">' + esc(t('edit')) + '</button>';
        h += '<button type="button" class="button button--danger button--sm" data-act="delete">' + esc(t('delete')) + '</button>';
    }
    return h;
}

function bindModelActions(box, m) {
    var mid = idOf(m, 'tableId');
    on(box, '[data-act="access-rules"]', function () { AccessRuleEditor.show(m, S.editable); });
    on(box, '[data-act="enc"]', function () { EncPreview.show(m); });
    on(box, '[data-act="edit"]', function () { TableEditor.showEdit(m, function () { reloadAfterWrite({ kind: 'table', id: mid }); }); });
    on(box, '[data-act="delete"]', function () {
        SG.confirmAction(I18n.t(SemanticLayerAPI.onMain() ? 'semantic_layer.tables.deleteTableConfirmNewBranch' : 'semantic_layer.tables.deleteTableConfirm', m.name || ''),
            function () { return SemanticLayerAPI.deleteSemanticTable(m); },
            I18n.t('semantic_layer.tables.tableDeleted'),
            function () { go(hrefFor({ tab: 'semantic' }), true); reloadAfterWrite(); },
            null,
            deleteConfirmOpts());
    });
}
function on(box, sel, fn) { var el = box.querySelector(sel); if (el) el.addEventListener('click', fn); }

function usedByChips(el) {
    if (!S.index.hasGraph) return '<span class="sl-muted">—</span>';
    var c = S.index.counts(el), out = [];
    if (c.exprCount) out.push('<span class="pill pill--amber pill--rounded">' + esc(t('used.expr', c.exprCount)) + '</span>');
    if (c.testCount) out.push('<span class="pill pill--neutral pill--rounded">' + esc(t('used.test', c.testCount)) + '</span>');
    return out.length ? '<span class="sl-chips">' + out.join('') + '</span>' : '<span class="sl-muted">—</span>';
}
function encBadges(el) {
    var h = '';
    if (el.encKey) h += '<span class="pill pill--amber" title="' + esc(I18n.t('semantic_layer.tables.encConditionTitle')) + '">' + esc(I18n.t('semantic_layer.tables.encCondition', el.encKey)) + '</span>';
    if (el.decKey) h += '<span class="pill pill--purple" title="' + esc(I18n.t('semantic_layer.tables.encOutputTitle')) + '">' + esc(I18n.t('semantic_layer.tables.encOutput', el.decKey)) + '</span>';
    if (el.maskPolicy) h += '<span class="pill pill--purple" title="' + esc(I18n.t('semantic_layer.tables.maskPolicyTitle')) + '">' + esc(I18n.t('semantic_layer.tables.maskPolicy', el.maskPolicy)) + '</span>';
    if (el.maskLevel && el.maskLevel !== 'NONE') {
        // 칩의 이름은 편집 창의 두 칸(누구에게·어디까지)을 그대로 줄여 말한다.
        var kind = el.maskLevel === 'HIDE_FROM_EVERYONE' ? 'Everyone' : el.maskLevel === 'HIDE_ON_SCREENS' ? 'Screens' : 'Users';
        h += '<span class="pill ' + (kind === 'Everyone' ? 'pill--red' : 'pill--amber') + '" title="' + esc(I18n.t('semantic_layer.tables.mask' + kind + 'Title')) + '">'
            + esc(I18n.t('semantic_layer.tables.mask' + kind, maskFormatLabel(el.maskFormat))) + '</span>';
    }
    // .pill-row — 칩이 여럿 서면 칸(300px)을 넘어 끝의 Masking pill 이 잘린다.
    return h ? '<span class="pill-row">' + h + '</span>' : '<span class="sl-muted">—</span>';
}

function renderModel(box, m) {
    var mid = idOf(m, 'tableId');
    var els = S.elements[mid];
    if (!els) {
        Loading.into(box, { center: true });
        ensureElements(m).then(function () { if (openedKind(S.address) === 'table') { renderNav(); renderDetail(); } })
            .catch(function (e) { box.innerHTML = Loading.failHtml(e.message, { center: true }); });
        return;
    }
    var idx = S.index, vis = S.address.vis || 'all';
    var counts = { all: els.length, INCLUDED: 0, EXCLUDED: 0, DEPRECATED: 0 };
    els.forEach(function (e) { var v = (e.visibility || '').toUpperCase(); if (counts[v] != null) counts[v]++; });
    var shown = els.filter(function (e) { return vis === 'all' || (e.visibility || '').toUpperCase() === vis; }).sort(function (a, b) {
        var va = VIS_ORDER[(a.visibility || '').toUpperCase()] || 9, vb = VIS_ORDER[(b.visibility || '').toUpperCase()] || 9;
        if (va !== vb) return va - vb;
        var ca = idx.counts(a), cb = idx.counts(b);
        var ra = ca.exprCount + ca.testCount, rb = cb.exprCount + cb.testCount;
        return rb - ra || lower(a.name).localeCompare(lower(b.name));
    });
    var visFilter = '<div class="segmented segmented--sm" role="group">' + ['all', 'INCLUDED', 'EXCLUDED', 'DEPRECATED'].map(function (v) {
        var onNow = vis === v;
        return '<a class="segmented__option' + (onNow ? ' segmented__option--active' : '') + '" href="' + esc(modelHref(m, { vis: v })) + '">'
            + esc(v === 'all' ? t('nav.all') : v) + ' ' + counts[v] + '</a>';
    }).join('') + '</div>';
    var rows = shown.map(function (e) {
        var eid = idOf(e, 'columnId'), v = (e.visibility || '').toUpperCase();
        var type = typeWithDisplay(e);
        // 설명은 Element 칸 안이 아니라 다음 줄에서 폭 전체를 쓴다 — 표 머리의 Model 설명과 같은 모양.
        var descRow = e.description ? '<tr class="sl-row-group__desc">'
            + '<td colspan="' + (5 + (S.editable ? 1 : 0)) + '"><div class="sl-desc">' + proseWithCitations(e.description) + '</div></td></tr>' : '';
        var shownName = e.name || e.column;
        return '<tbody class="sl-row-group"><tr class="' + (v !== 'INCLUDED' ? 'sl-row--inactive' : '') + '">'
            + '<td class="sl-cell-name"><a href="' + esc(elementHref(m, e)) + '" class="sl-strong">' + esc(shownName) + '</a>'
            + (e.label && e.label !== shownName ? ' <span class="sl-muted">' + esc(e.label) + '</span>' : '')
            // agent 가 읽는 Semantic Layer 와 같은 규칙 — Physical Column 은 이름을 덮어쓴 Semantic Column 에만 단다.
            + (e.column && e.column !== shownName ? '<span class="sl-cell-name__physical">' + esc(t('col.column'))
                + ' <code class="code-preview code-preview--inline">' + esc(e.column) + '</code></span>' : '') + '</td>'
            + '<td>' + type + '</td><td>' + visBadge(v) + '</td>'
            + '<td>' + encBadges(e) + '</td><td>' + usedByChips(e) + '</td>'
            + (S.editable ? '<td class="admin-table__actions"><span class="sl-row-actions">'
                + '<button type="button" class="button button--dark button--xs" data-act="edit-element" data-id="' + eid + '" data-tooltip="' + esc(t('edit')) + '" aria-label="' + esc(t('edit') + ' ' + (e.name || e.column)) + '">' + SG_ICONS.edit + '</button>'
                // 물리 삭제는 DEPRECATED 에서만 — 서버 DeleteColumn 가드와 같다.
                + (v === 'DEPRECATED' ? '<button type="button" class="button button--dark button--xs" data-act="delete-element" data-id="' + eid + '" data-tooltip="' + esc(t('delete')) + '" aria-label="' + esc(t('delete') + ' ' + (e.name || e.column)) + '">' + SG_ICONS.trash + '</button>' : '')
                + '</span></td>' : '')
            + '</tr>' + descRow + '</tbody>';
    }).join('');
    var head = '<tr><th>' + esc(t('col.element'))
        + '</th><th>' + esc(t('col.type')) + '</th><th>' + esc(t('col.visibility')) + '</th><th>' + esc(t('col.protection')) + '</th><th>' + esc(t('col.usedBy')) + '</th>'
        + (S.editable ? '<th class="admin-table__actions"></th>' : '') + '</tr>';
    var joins = idx.joinsOfModel(m);
    var joinItems = joins.map(function (j) {
        return { kind: 'join', label: j.name, href: joinHref(j), via: firstSqlLine(j.expr),
            badge: idx.modelsOf('join', j).filter(function (o) { return idOf(o, 'tableId') !== mid; })
                .map(function (o) { return chip('table', o.name, modelHref(o)); }).join(' ') };
    });
    var users = dedupe(idx.usersOfModel(m).filter(function (u) { return u.kind === 'expression'; }).map(function (u) { return u.item; }));
    var cites = idx.citedBy(function (r) { return r.kind === 'table' && r.item === m; });

    var neighbors = [];
    idx.joinNeighbors(m).forEach(function (n) { neighbors.push({ key: 'table:' + idOf(n.model, 'tableId'), kind: 'table', label: n.model.name, href: modelHref(n.model), edge: 'join', title: n.join.name }); });
    users.forEach(function (x) { neighbors.push({ key: 'expression:' + idOf(x, 'expressionId'), kind: 'expression', label: x.name, href: exprHref(x), edge: 'ref' }); });
    cites.forEach(function (c) { if (c.kind !== 'table') neighbors.push({ key: c.kind + ':' + c.item.name, kind: c.kind, label: c.item.name, href: citationHref(c), edge: 'cite' }); });
    // 이 Model 이나 그 Element 를 본문에서 인용한 Semantic Context 항목
    var scUsers = ContextViews.citersOf(api, function (r) {
        return (r.kind === 'table' && r.item === m) || (r.kind === 'column' && r.model === m);
    });
    scUsers.forEach(function (u) { neighbors.push({ key: 'context:' + u.label, kind: 'context', label: u.label, href: u.href, edge: 'cite' }); });
    neighbors = dedupeKey(neighbors);

    var refItems = users.map(function (x) { return { kind: 'expression', label: x.name, href: exprHref(x), via: firstSqlLine(x.expr) }; })
        .concat(cites.map(function (c) { return { kind: c.kind, label: c.item.name, href: citationHref(c), via: t('cites', '[[' + m.name + ']]') }; }))
        .concat(scUsers);

    var multi = SourceRegistry.isMultiSource() ? '<span class="pill pill--purple">' + esc(SourceRegistry.labelOfBinding(m.universeSourceId)) + '</span>' : '';
    box.innerHTML = crumb([{ label: t('tab.semantic'), href: hrefFor({ tab: 'semantic' }) }, { label: t('kind.tables') }])
        + pageHead('table', m.name, multi, modelActions(m))
        + '<p class="sl-sub">' + tablePill(m) + unverifiedBadge(m) + '</p>'
        + (m.description ? '<p class="sl-desc sl-desc--lead">' + proseWithCitations(m.description) + '</p>' : '')
        + card(t('kind.columns'), els.length, t('model.elementsHint'),
            (shown.length ? '<div class="admin-table-scroll"><table class="admin-table admin-table--inert-rows"><thead>' + head + '</thead>' + rows + '</table></div>'
                : '<div class="admin-table-empty"><p>' + esc(t('model.noElements')) + '</p></div>'),
            { flush: true, actions: visFilter })
        + '<div class="sl-cols"><div class="sl-cols__main">'
        + card(t('kind.joins'), idx.hasGraph ? joins.length : null, null, idx.hasGraph ? refList(joinItems, t('model.noJoins')) : graphPending(), { flush: true })
        + card(t('referencedBy'), refItems.length, t('model.referencedByHint'), refList(refItems), { flush: true })
        + '</div><div class="sl-cols__side">'
        + (idx.hasGraph ? neighborCard({ key: 'table:' + mid, kind: 'table', label: m.name }, neighbors) : '')
        + '</div></div>';
    wireGraphs(box);
    bindModelActions(box, m);
    if (S.editable) bindColumns(box, m);
}
function graphPending() {
    return '<div class="sl-refs__empty">' + (S.graphError != null ? Loading.failHtml(S.graphError) : Loading.html()) + '</div>';
}
function refsLoading() { return '<div class="sl-refs__empty">' + Loading.html() + '</div>'; }
function overviewTitle() { return t('overview.title'); }
function columnOf(mid, id) { return (S.elements[mid] || []).filter(function (e) { return idOf(e, 'columnId') === Number(id); })[0]; }

// 행마다의 편집·지우기. web_quvi 의 여러 컬럼 고르기와 INCLUDED/EXCLUDED 일괄 바꾸기는 없다 — 여러 건을 한꺼번에 바꾸는 일이라 사람이
// 채팅에서 시키고 에이전트가 SetColumnVisibility 로 한다.
function bindColumns(box, m) {
    var mid = idOf(m, 'tableId');
    box.querySelectorAll('[data-act="edit-element"]').forEach(function (b) {
        b.addEventListener('click', function () {
            var el = columnOf(mid, b.dataset.id);
            if (el) openColumnEditor(m, el);
        });
    });
    box.querySelectorAll('[data-act="delete-element"]').forEach(function (b) {
        b.addEventListener('click', function () {
            var el = columnOf(mid, b.dataset.id);
            if (!el) return;
            SG.confirmAction(I18n.t(SemanticLayerAPI.onMain() ? 'semantic_layer.tables.deleteColumnConfirmNewBranch' : 'semantic_layer.tables.deleteColumnConfirm'),
                function () { return SemanticLayerAPI.deleteSemanticColumn(m, el); },
                I18n.t('semantic_layer.tables.columnDeleted'),
                function () { reloadAfterWrite(); },
                null,
                deleteConfirmOpts());
        });
    });
}

function dedupe(items) { var seen = new Set(); return items.filter(function (x) { if (seen.has(x)) return false; seen.add(x); return true; }); }
function dedupeKey(items) { var seen = {}; return items.filter(function (x) { if (seen[x.key]) return false; seen[x.key] = true; return true; }); }
function firstSqlLine(sql) {
    var body = String(sql || '').replace(/\/\*[\s\S]*?\*\//g, ' ').replace(/\s+/g, ' ').trim();
    return body.length > 140 ? body.slice(0, 137) + '…' : body;
}
// ----- element -----

/** 그 컬럼을 읽는 Eval Case 수 — web_quvi 는 Eval 화면의 거른 목록으로 잇지만, 그 화면은 앱 밖이라 글로만 선다. */
function testsLine(count) {
    if (!count) return esc(t('none'));
    return esc(t('element.testsCount', count));
}

function renderElement(box, m, name) {
    var mid = idOf(m, 'tableId');
    if (!S.elements[mid]) {
        Loading.into(box, { center: true });
        ensureElements(m).then(function () { if (openedKind(S.address) === 'column') { renderNav(); renderDetail(); } })
            .catch(function (e) { box.innerHTML = Loading.failHtml(e.message, { center: true }); });
        return;
    }
    var el = elementNamed(m, name);
    if (!el) return notFound(box, t('kind.column'), m.name + '.' + name);
    var idx = S.index, eid = idOf(el, 'columnId'), vis = (el.visibility || '').toUpperCase(), c = idx.counts(el);
    var users = idx.usersOfElement(el);
    var xs = users.filter(function (u) { return u.kind === 'expression'; }).map(function (u) { return u.item; });
    var js = users.filter(function (u) { return u.kind === 'join'; }).map(function (u) { return u.item; });
    var isThis = function (r) {
        return r.kind === 'column' && r.model === m && (lower(r.element) === lower(el.name) || lower(r.element) === lower(el.column));
    };
    var cites = idx.citedBy(isThis);
    var colName = el.column || el.name;
    var scUsers = ContextViews.citersOf(api, isThis);

    var neighbors = [{ key: 'table:' + mid, kind: 'table', label: m.name, href: modelHref(m), edge: 'ref' }]
        .concat(xs.map(function (x) { return { key: 'expression:' + idOf(x, 'expressionId'), kind: 'expression', label: x.name, href: exprHref(x), edge: 'ref' }; }))
        .concat(js.map(function (j) { return { key: 'join:' + idOf(j, 'joinId'), kind: 'join', label: j.name, href: joinHref(j), edge: 'ref' }; }))
        .concat(scUsers.map(function (u) { return { key: 'context:' + u.label, kind: 'context', label: u.label, href: u.href, edge: 'cite' }; }));

    var exprItems = xs.map(function (x) { return { kind: 'expression', label: x.name, href: exprHref(x), via: lineWith(x.expr, colName) }; });
    var joinItems = js.map(function (j) { return { kind: 'join', label: j.name, href: joinHref(j), via: lineWith(j.expr, colName) }; });
    var citeItems = cites.map(function (cc) {
        return { kind: cc.kind, label: cc.item.name, href: citationHref(cc), via: t('cites', '[[' + m.name + '.' + (el.name || el.column) + ']]') };
    }).concat(scUsers);
    var pending = idx.hasGraph ? null : graphPending();
    var actions = '';
    if (S.editable) {
        actions += '<button type="button" class="button button--dark button--sm" data-act="edit">' + esc(t('edit')) + '</button>';
        if (vis === 'DEPRECATED') actions += '<button type="button" class="button button--danger button--sm" data-act="delete">' + esc(t('delete')) + '</button>';
    }
    var impact = '';
    if (S.editable && vis === 'INCLUDED' && idx.hasGraph) {
        var parts = [];
        if (xs.length) parts.push(t('impact.expressions', xs.length, xs.map(function (x) { return x.name; }).join(', ')));
        if (js.length) parts.push(t('impact.joins', js.length, js.map(function (j) { return j.name; }).join(', ')));
        var text = parts.length ? t('impact.removes', parts.join('; ')) : t('impact.nothing');
        // 인용은 걷히지 않는다 — 가려진 대상을 가리키는 채로 남는다.
        if (scUsers.length) text += ' ' + t('impact.contextsKept', scUsers.length);
        if (c.testCount) text += ' ' + t('impact.testsKept', c.testCount);
        impact = card(t('impact.title'), null, null,
            '<div class="alert ' + (parts.length ? 'alert--warning' : 'alert--info') + ' alert--compact"><div class="alert__content"><div class="alert__message">' + esc(text) + '</div></div></div>'
            + '<div class="sl-actions-row"><button type="button" class="button button--danger button--sm" data-act="exclude">' + esc(t('impact.exclude')) + '</button></div>');
    }
    box.innerHTML = crumb([{ label: t('tab.semantic'), href: hrefFor({ tab: 'semantic' }) }, { label: m.name, href: modelHref(m) }, { label: t('kind.columns') }])
        + pageHead('column', el.name || el.column, visBadge(vis), actions)
        + '<p class="sl-sub">' + esc(m.name + '.' + colName) + ' · ' + typeWithDisplay(el) + (el.label ? ' · ' + esc(el.label) : '') + '</p>'
        + (el.description ? '<p class="sl-desc sl-desc--lead">' + proseWithCitations(el.description) + '</p>' : '')
        + '<div class="sl-cols"><div class="sl-cols__main">'
        + card(t('element.expressions'), pending ? null : xs.length, t('element.astHint'), pending || refList(exprItems), { flush: true })
        + card(t('element.joins'), pending ? null : js.length, null, pending || refList(joinItems), { flush: true })
        + (citeItems.length ? card(t('referencedBy'), citeItems.length, t('element.citedHint'), refList(citeItems), { flush: true }) : '')
        + card(t('element.tests'), c.testCount, t('element.testsHint'), '<p class="sl-refs__empty">' + testsLine(c.testCount) + '</p>', { flush: true })
        + impact
        + '</div><div class="sl-cols__side">'
        + (idx.hasGraph ? neighborCard({ key: 'column:' + eid, kind: 'column', label: m.name + '.' + colName }, dedupeKey(neighbors)) : '')
        + '</div></div>';
    wireGraphs(box);
    on(box, '[data-act="edit"]', function () { openColumnEditor(m, el); });
    on(box, '[data-act="delete"]', function () {
        SG.confirmAction(I18n.t(SemanticLayerAPI.onMain() ? 'semantic_layer.tables.deleteColumnConfirmNewBranch' : 'semantic_layer.tables.deleteColumnConfirm'),
            function () { return SemanticLayerAPI.deleteSemanticColumn(m, el); },
            I18n.t('semantic_layer.tables.columnDeleted'),
            function () { go(modelHref(m), true); reloadAfterWrite(); },
            null,
            deleteConfirmOpts());
    });
    on(box, '[data-act="exclude"]', function () { excludeColumn(m, el); });
}
// web_quvi 의 [빼기…] 는 일괄 바꾸기와 같은 확인·문구로 그 한 컬럼을 뺀다 — 보고 있는 한 건이라 앱에 남는다.
async function excludeColumn(m, el) {
    var msg = I18n.t('semantic_layer.tables.bulkConfirm', 1, 'EXCLUDED') + '\n\n' + I18n.t('semantic_layer.tables.bulkExcludeNote');
    if (!await ConfirmDialog.show(msg, { confirmLabel: I18n.t('semantic_layer.tables.bulkApply') })) return;
    try {
        var r = await SemanticLayerAPI.setSemanticColumnVisibility(m, el, 'EXCLUDED');
        SemanticUtils.showAlert(r && r.unchanged
            ? I18n.t('semantic_layer.tables.bulkChangedSome', (r && r.changed) || 0, r.unchanged, 'EXCLUDED')
            : I18n.t('semantic_layer.tables.bulkChanged', (r && r.changed) || 0), 'success');
        await reloadAfterWrite();
    } catch (err) {
        if (!err.notified) SemanticUtils.showAlert(I18n.t('semantic_layer.tables.bulkFailed', err.message), 'error');
    }
}
function openColumnEditor(m, el) {
    function known() {
        var seen = {};
        Object.keys(S.elements).forEach(function (k) { S.elements[k].forEach(function (e) { if (e.encKey) seen[e.encKey] = 1; if (e.decKey) seen[e.decKey] = 1; }); });
        return Object.keys(seen).sort();
    }
    // 이 version 에서 이미 쓰인 마스킹 정책명 — 같은 정책을 컬럼마다 다르게 적지 않게 후보로만 준다.
    function knownPolicies() {
        var seen = {};
        Object.keys(S.elements).forEach(function (k) { S.elements[k].forEach(function (e) { if (e.maskPolicy) seen[e.maskPolicy] = 1; }); });
        return Object.keys(seen).sort();
    }
    function open(maskingAvailable) {
        ColumnEditor.showEdit(m, el, function () { reloadAfterWrite(); }, {
            proxy: SourceRegistry.isProxyBinding(m.universeSourceId), keyChoices: known(), maskingAvailable: maskingAvailable,
            policyChoices: knownPolicies()
        });
    }
    // 조회가 실패해도 편집기는 연다 — Masking 판정의 정본은 저장 경로다.
    SemanticLayerAPI.getMaskingCapability().then(function (cap) { open(!cap || cap.atRestKeyPresent !== false); }).catch(function () { open(true); });
}
function lineWith(sql, col) {
    var lines = String(sql || '').replace(/\/\*[\s\S]*?\*\//g, '').split('\n').map(function (l) { return l.trim(); }).filter(Boolean);
    var hit = lines.filter(function (l) { return lower(l).indexOf(lower(col)) >= 0; })[0];
    var s = hit || lines[0] || '';
    return s.length > 140 ? s.slice(0, 137) + '…' : s;
}
// ----- expression / join -----

function renderSqlNode(box, kind, item) {
    var idx = S.index, id = idOf(item, kind === 'join' ? 'joinId' : 'expressionId');
    var refs = idx.refs(kind, item), models = idx.modelsOf(kind, item);
    var missing = models.filter(function (m) { return !S.elements[idOf(m, 'tableId')]; });
    if (idx.hasGraph && missing.length) {
        // 참조 Element 의 이름을 쓰려면 그 Model 의 Element 가 있어야 한다 — 받는 동안 SQL 만 먼저 그린다.
        Promise.all(missing.map(ensureElements)).then(function () {
            var k = openedKind(S.address);
            if (k === kind) renderDetail();
        }).catch(notifyElementsFailed);
    }
    var resolved = refs.columnIds.map(elementById).filter(Boolean);
    var byModel = {};
    resolved.forEach(function (r) { (byModel[idOf(r.model, 'tableId')] = byModel[idOf(r.model, 'tableId')] || { model: r.model, els: [] }).els.push(r.element); });
    var cites = citedNames(item.expr, true);
    var citedBy = idx.citedBy(function (r) { return r.kind === kind && r.item === item; });
    var scUsers = ContextViews.citersOf(api, function (r) { return r.kind === kind && r.item === item; });

    var neighbors = models.map(function (m) { return { key: 'table:' + idOf(m, 'tableId'), kind: 'table', label: m.name, href: modelHref(m), edge: kind === 'join' ? 'join' : 'ref' }; });
    cites.forEach(function (n) {
        var r = idx.resolveCitation(n);
        if (!r || r.kind === 'column') return;
        var label = r.kind === 'context' ? r.item.title : r.item.name;
        neighbors.push({ key: r.kind + ':' + label, kind: r.kind, label: label, edge: 'cite', href: citationHref(r) });
    });
    citedBy.forEach(function (c) { neighbors.push({ key: c.kind + ':' + c.item.name, kind: c.kind, label: c.item.name, edge: 'cite', href: citationHref(c) }); });
    scUsers.forEach(function (u) { neighbors.push({ key: 'context:' + u.label, kind: 'context', label: u.label, href: u.href, edge: 'cite' }); });
    var callees = kind === 'expression' ? callsIn(item.expr).map(function (n) { return S.index.expressionNamed(n); }).filter(Boolean) : [];
    var callers = kind === 'expression' ? callersOf(item.name) : [];
    callees.concat(callers).forEach(function (x) { neighbors.push({ key: 'expression:' + x.name, kind: 'expression', label: x.name, href: exprHref(x), edge: 'cite' }); });

    var refRows = Object.keys(byModel).map(function (k) {
        var g = byModel[k];
        return '<li class="sl-refs__item">' + kindGlyph('table') + '<div class="sl-refs__main"><a href="' + esc(modelHref(g.model)) + '">' + esc(g.model.name) + '</a>'
            + '<div class="sl-refs__via sl-chips">' + g.els.map(function (e) { return chip('column', e.name || e.column, elementHref(g.model, e), (e.type || '') + ' · ' + (e.visibility || '')); }).join('') + '</div></div></li>';
    }).join('');
    // 참조 Element 를 아직 못 받은 Model(받는 중) — 이름 없이 Model 만 선다.
    models.forEach(function (m) {
        if (byModel[idOf(m, 'tableId')]) return;
        refRows += '<li class="sl-refs__item">' + kindGlyph('table') + '<div class="sl-refs__main"><a href="' + esc(modelHref(m)) + '">' + esc(m.name) + '</a></div></li>';
    });
    refRows += refs.unchecked.map(function (u) {
        return '<li class="sl-refs__item">' + kindGlyph('unchecked') + '<div class="sl-refs__main"><span>' + esc(u) + '</span>'
            + '<div class="sl-refs__via">' + esc(t('sql.uncheckedHint')) + '</div></div><span class="sl-refs__badge"><span class="status-badge status-badge--neutral">' + esc(t('sql.unchecked')) + '</span></span></li>';
    }).join('');
    refRows += cites.map(function (n) {
        var r = idx.resolveCitation(n);
        return '<li class="sl-refs__item">' + kindGlyph(r ? r.kind : 'unchecked') + '<div class="sl-refs__main">' + citeLink(n)
            + '<div class="sl-refs__via">' + esc(t('sql.citation')) + '</div></div></li>';
    }).join('');
    refRows += callees.map(function (x) {
        return '<li class="sl-refs__item">' + kindGlyph('expression') + '<div class="sl-refs__main"><a href="' + esc(exprHref(x)) + '">' + esc(x.name) + '</a>'
            + '<div class="sl-refs__via">' + esc(t('expression.calls', callOf(x))) + '</div></div></li>';
    }).join('');
    var refsBody = idx.hasGraph || cites.length || callees.length ? (refRows ? '<ul class="sl-refs">' + refRows + '</ul>' : '<p class="sl-refs__empty">' + esc(t('none')) + '</p>')
        : graphPending();

    var refByItems = citedBy.map(function (c) { return { kind: c.kind, label: c.item.name, href: citationHref(c), via: t('cites', '[[' + item.name + ']]') }; })
        .concat(callers.map(function (x) { return { kind: 'expression', label: x.name, href: exprHref(x), via: t('expression.callsThis', callOf(item)) }; }))
        .concat(scUsers);

    var sub = kind === 'join'
        ? (models.length ? t('join.connects') + ' ' + models.map(function (m) { return '<a href="' + esc(modelHref(m)) + '">' + esc(m.name) + '</a>'; }).join(' ↔ ') : '')
        : esc(t('expression.sub'));
    var actions = S.editable ? '<button type="button" class="button button--dark button--sm" data-act="edit">' + esc(t('edit')) + '</button>'
        + '<button type="button" class="button button--danger button--sm" data-act="delete">' + esc(t('delete')) + '</button>' : '';
    box.innerHTML = crumb([{ label: t('tab.semantic'), href: hrefFor({ tab: 'semantic' }) }, { label: t(kind === 'join' ? 'kind.joins' : 'kind.expressions') }])
        + pageHead(kind, item.name, (models.length > 1 ? '<span class="pill pill--neutral pill--rounded">' + esc(t('modelsCount', models.length)) + '</span>' : '')
            + (kind === 'expression' && item.referenceable ? '<span class="pill pill--blue pill--rounded">' + esc(t('expression.referenceable')) + '</span>' : ''), actions)
        + '<p class="sl-sub">' + sub + '</p>'
        + '<div class="sl-cols"><div class="sl-cols__main">'
        + (kind === 'expression' && item.referenceable
            ? card(t('expression.howToCall'), null, t('expression.howToCallHint'), '<pre class="sg-sql sl-sql"><code>' + esc(callOf(item)) + '</code></pre>', { flush: true })
            : '')
        + card(t(kind === 'join' ? 'join.condition' : 'kind.expression'), null, idx.hasGraph ? t('sql.hint') : null,
            '<pre class="sg-sql sl-sql"><code data-act="sql"></code></pre>', { flush: true, footer: idx.hasGraph ? legend(['resolved', 'unchecked', 'citation']) : null })
        + card(t('sql.references'), idx.hasGraph ? refs.columnIds.length : null, t('sql.referencesHint'), refsBody, { flush: true })
        + '</div><div class="sl-cols__side">'
        + (idx.hasGraph ? neighborCard({ key: kind + ':' + item.name, kind: kind, label: item.name }, dedupeKey(neighbors)) : '')
        + card(t('referencedBy'), refByItems.length, kind === 'expression' ? t('expression.referencedByHint') : t('join.referencedByHint'), refList(refByItems), { flush: true })
        + '</div></div>';
    paintSql(box.querySelector('[data-act="sql"]'), item.expr, resolved, refs.unchecked);
    wireGraphs(box);
    on(box, '[data-act="edit"]', function () {
        if (kind === 'join') JoinEditor.showEdit(item, function () { reloadAfterWrite({ kind: 'join', id: id }); });
        else ExpressionEditor.showEdit(item, function () { reloadAfterWrite({ kind: 'expression', id: id }); });
    });
    on(box, '[data-act="delete"]', function () {
        var del = kind === 'join' ? SemanticLayerAPI.deleteJoin : SemanticLayerAPI.deleteExpression;
        SG.confirmAction(I18n.t(kind === 'join'
                ? (SemanticLayerAPI.onMain() ? 'semantic_layer.joins.deleteConfirmNewBranch' : 'semantic_layer.joins.deleteConfirm')
                : (SemanticLayerAPI.onMain() ? 'semantic_layer.expressions.deleteConfirmNewBranch' : 'semantic_layer.expressions.deleteConfirm')),
            function () { return del(item); },
            I18n.t(kind === 'join' ? 'semantic_layer.joins.deleted' : 'semantic_layer.expressions.deleted'),
            function () { go(hrefFor({ tab: 'semantic' }), true); reloadAfterWrite(); },
            null,
            deleteConfirmOpts());
    });
}

/**
 * SQL 을 칠하고, 분석기가 푼 Element 에 닿는 식별자를 그 Element 로 가는 링크로 바꾼다. 잇는 것은 분석기가 낸
 * 목록 안에서만이다 — 이름이 같다는 것만으로는 잇지 않는다. 판정하지 않은 식별자는 점선으로 둔다.
 */
function paintSql(code, sql, resolved, unchecked) {
    if (!code) return;
    code.innerHTML = window.SgSqlHighlight ? window.SgSqlHighlight.toHtml(sql || '') : esc(sql || '');
    code.querySelectorAll('.cite[data-cite]').forEach(function (c) {
        var name = c.getAttribute('data-cite');
        var holder = document.createElement('span');
        holder.innerHTML = citeLink(name);
        c.replaceWith(holder.firstChild);
    });
    var uncheckedSet = {};
    (unchecked || []).forEach(function (u) { var col = String(u).split('.').pop(); uncheckedSet[lower(col)] = true; });
    var ids = Array.prototype.slice.call(code.querySelectorAll('.sg-sql-id'));
    ids.forEach(function (span, i) {
        var prev = span.previousSibling, next = span.nextSibling;
        // "a.b" 는 [id a][text .][id b] 로 온다 — b 쪽에서 한정자를 읽는다.
        var qualifier = null;
        if (prev && prev.nodeType === 3 && /\.$/.test(prev.textContent) && prev.previousSibling && prev.previousSibling.classList
                && prev.previousSibling.classList.contains('sg-sql-id')) qualifier = prev.previousSibling.textContent.replace(/"/g, '');
        if (next && next.nodeType === 3 && /^\./.test(next.textContent) && ids[i + 1] === next.nextSibling) return; // 한정자 자신
        var col = span.textContent.replace(/"/g, '');
        var hit = resolveIdentifier(qualifier, col, resolved);
        if (hit) {
            var a = document.createElement('a');
            a.className = REF_CLASS[stripeOf(hit.model.name)];
            a.href = elementHref(hit.model, hit.element);
            a.setAttribute('data-tooltip', hit.model.name + '.' + (hit.element.name || hit.element.column) + ' · ' + (hit.element.type || '') + ' · ' + (hit.element.visibility || ''));
            a.textContent = span.textContent;
            span.replaceWith(a);
        } else if (!qualifier && uncheckedSet[lower(col)]) {
            span.classList.add('sl-ref--unchecked');
            span.setAttribute('data-tooltip', t('sql.uncheckedHint'));
        }
    });
}

// ===== api for the Semantic Context views =====

var api = {
    t: t, esc: esc, lower: lower, idOf: idOf, kindGlyph: kindGlyph, card: card, crumb: crumb, pageHead: pageHead,
    navItem: navItem, citeChip: citeChip, citationHref: citationHref, hrefFor: hrefFor, slAddress: slAddress,
    go: go, ensureAllElements: function () { return ensureAllElements().catch(notifyElementsFailed); },
    state: function () { return S; }, rerender: function () { renderNav(); renderDetail(); },
    reload: function () { return reloadAfterWrite(); }
};

// ===== mount =====

export const SlExplorer = {
    /** 한 번만 부른다. */
    mount: function () {
        S.root = document.getElementById('sl-content') || document.body;
        document.addEventListener('click', onClick);
        var search = document.getElementById('slNavSearch');
        if (search) {
            search.addEventListener('input', function () {
                clearTimeout(S.searchTimer);
                var val = search.value;
                S.searchTimer = setTimeout(function () {
                    S.address = Object.assign({}, S.address, { q: val.trim() });
                    frameHistory.replaceState(null, '', slAddress(S.address) || '');
                    // Element 이름까지 찾으려면 Element 가 있어야 한다 — 두 글자부터 한 번 받는다.
                    if (S.address.tab === 'semantic' && val.trim().length >= 2) ensureAllElements().then(renderNav).catch(notifyElementsFailed);
                    renderNav();
                    if (S.address.tab === 'semantic' && openedKind(S.address) === 'overview' && S.address.kind !== 'all' && S.address.kind !== 'table') renderDetail();
                }, 200);
            });
        }
        if (S.address.tab === 'semantic' && S.address.q && S.address.q.length >= 2) S.pendingSearch = true;
        render();
    },
    /**
     * versionId 는 읽기의 열쇠일 뿐이다 — 도구는 연결이 선 Version 을 읽는다(core/sl-api.js). info: { name, isMain } — 지금 연
     * version 의 Branch(Semantic Context 의 "실리는 곳" 이 말한다).
     */
    load: function (versionId, editable, info) {
        return load(versionId, editable, info).then(function () {
            if (S.pendingSearch) { S.pendingSearch = false; ensureAllElements().then(renderNav).catch(notifyElementsFailed); }
        });
    },
    currentTab: function () { return S.address.tab; },
    reload: function () { return reloadAfterWrite(); },
    /** web_quvi 의 popstate — 주소는 이미 옮겨 갔다. 열린 편집을 두고 머물기를 고르면 떠나온 주소를 다시 얹는다. */
    pop: function () {
        var stay = SL_PATH + (slAddress(S.address) || '');
        ContextViews.afterDiscard(function () {
            S.scEdit = null;
            setAddress(parseSlAddress(frameLocation.search));
            render();
        }, function () { frameHistory.pushState(null, '', stay); });
    }
};
