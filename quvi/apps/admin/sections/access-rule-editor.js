/**
 * Access Rule(access rule — 행·열·물리 주소) Editor — Semantic Table 당 규칙 모달 + 테스트.
 *
 * 테이블 카드의 [권한] 버튼에서 열린다. 규칙 1개 = 1행이고 세 축으로 분리된다:
 *   - type        : where (인라인 뷰의 WHERE 를 채움) | column (같은 인라인 뷰의 SELECT 목록을 채움) | relation (테이블을 table(p1,p2) 함수형으로 재작성) | deny (SQL 을 다시 쓰지 않고 거부)
 *   - enforcement : mandatory(필수 — 적용 불가 시 쿼리 거부) | best_effort(선택 — 적용 불가 시 그 규칙만 skip)
 *   - expression  : WHERE 조건문(키워드 없이) | 쉼표 구분 컬럼 목록 | 쉼표 구분 뷰 파라미터({{a}}, {{b}}) | Request Attribute 조건
 *   - condition   : column 에서만 — 있으면 expression 은 막을 열이고 이 조건이 맞는 사람만 그 열을 본다.
 *                   없으면 expression 은 보이는 열 목록(옛 모양, 목록을 밖에서 {{cols}} 로 받는 배포가 쓴다)이다.
 * relation 은 물리 주소라, column 은 못 걸면 제한 컬럼이 그대로 나가므로, deny 는 못 걸면 그냥
 * 열리므로 — 셋 다 항상 mandatory (enforcement 를 필수로 고정·비활성).
 *
 * deny 만 자리가 다르다 — 나머지 셋은 SQL 을 다시 쓰고 이것은 판정만 한다. 그래서 조건에 컬럼을 쓸
 * 수 없고(답이 SQL 을 쓰기 전에 나와야 한다), 테스트 결과의 '적용된 규칙' 에도 오르지 않는다.
 *
 * 테스트는 대상 SQL 을 직접 입력할 수 있다. 비우면 서버가 그 테이블을 참조하는 gold 를 고르는데,
 * 확인하려는 모양(CTE·anti-join·윈도우)이 gold 에 없으면 볼 방법이 없어서다. 어느 쪽이든 셰이핑만
 * 하고 실행하지 않는다 — 행이 돌아오지 않으므로 이 화면은 권한 집행 표면이 아니다.
 *
 * 연결 타입으로 입력 관례·테스트 결과 표시를 분기한다. 그 타입은 <b>이 Semantic Table 이 가리키는 소스</b>에서
 * 나온다 — 화면에 전제된 연결 하나에서 읽으면 소스를 여럿 든 Universe 에서 다른 소스의 관례를 안내한다:
 *   - PROXY: {{변수}} placeholder. 테스트 결과에 호출 JSON {sql, rls:[...]} 블록 표시(rls 는 nl2sql 응답의 배포된 필드 이름).
 *   - JDBC:  실제 리터럴값. 테스트 결과는 기존 SQL / 권한 적용 SQL 까지만 (JSON 미표시).
 *
 * 안내문은 입력 영역과 섞지 않는다 — 상단 안내 블록 1개 + 필드별 tooltip 으로만 노출한다.
 * 모달 body 가 overflow 컨테이너라 밖으로 뜬 tooltip 은 잘린다 — 방향은 body 안쪽으로 고른다
 * (좌측 라벨의 도움말은 bottom, 우측 끝 삭제 버튼은 left).
 *
 * web_quvi 의 사본이다. 다른 것: 앱은 Monaco 를 싣지 않아 규칙 식과 테스트 SQL 이 자동완성 없는 글 칸이고(expression·join 편집
 * 창과 같다), 저장은 EditTable 이다.
 */
import { SG } from '../core/sg-ui.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import { SourceRegistry } from '../core/sl-sources.js';
import { colorizeCode } from '../shared/code-field.js';
import { closeOnBackdrop } from '../shared/modal-close.js';

// 항목 사이는 빈 줄로 띄운다 — tooltip 이 white-space: pre-wrap 이라 \n\n 이 그대로 빈 줄이 된다
// (pre-line 은 연속 개행을 하나로 접어 버려서 이 표기가 안 먹는다).
var TIP_TYPE = I18n.t('semantic_layer.accessRule.tipType');
var TIP_ENF = I18n.t('semantic_layer.accessRule.tipEnf');
var TIP_ENF_LOCKED = I18n.t('semantic_layer.accessRule.tipEnfLocked');
var TIP_ENF_LOCKED_COLUMN = I18n.t('semantic_layer.accessRule.tipEnfLockedColumn');
var TIP_ENF_LOCKED_DENY = I18n.t('semantic_layer.accessRule.tipEnfLockedDeny');
var TIP_RULES = I18n.t('semantic_layer.accessRule.tipRules');
var TIP_SQLS = I18n.t('semantic_layer.accessRule.tipSqls');
var TIP_DESCRIPTION = I18n.t('semantic_layer.accessRule.tipDescription');
var TIP_PROFILE = I18n.t('semantic_layer.accessRule.tipEvalProfile');

export function alertMsg(msg, type) {
    if (window.SemanticUtils) SemanticUtils.showAlert(msg, type);
}

function wherePlaceholder(proxy) {
    if (proxy === null) return '';
    return proxy
        ? 'emp_no = {{emp_no}} AND kri_reg_no = {{kri_reg_no}}'
        : "emp_no = '1000' AND status <> 'X'";
}

function denyPlaceholder() {
    // 연결 타입으로 갈리지 않는다 — 조건은 SQL 에 들어가지 않고 Request Attribute 만 본다.
    return "{{deptCd}} IN ('1000', '2000')";
}

function columnPlaceholder(proxy) {
    if (proxy === null) return '';
    return proxy
        ? '{{visible_asset_columns}}'
        : 'asset_code, model_id, status';
}

function columnConditionPlaceholder() {
    return "'quvi-operators' IN ({{groups}})";
}

export function helpIcon(tip) {
    return '<span class="access-rule-help-icon" data-tooltip="' + SG.esc(tip) + '" data-tooltip-pos="bottom"'
        + ' aria-label="' + SG.esc(tip) + '">?</span>';
}

// 안내 항목 — 이 Semantic Table 의 연결 타입 관례 한 벌. note 는 바로 위 항목의 부연이다.
var HELP_COMMON = [
    { text: I18n.t('semantic_layer.accessRule.helpColumnsOnly') }
];
var HELP_PROXY = [
    { text: I18n.t('semantic_layer.accessRule.helpColumnsOnly') },
    { text: I18n.t('semantic_layer.accessRule.helpProxyVar'),
      note: I18n.t('semantic_layer.accessRule.helpProxyVarNote') },
    { text: I18n.t('semantic_layer.accessRule.helpProxyFixed') }
];
var HELP_JDBC = [
    { text: I18n.t('semantic_layer.accessRule.helpColumnsOnly') },
    { text: I18n.t('semantic_layer.accessRule.helpJdbcString'),
      note: I18n.t('semantic_layer.accessRule.helpJdbcStringNote') },
    { text: I18n.t('semantic_layer.accessRule.helpJdbcNumber') }
];

// 연결 타입 이름은 화면에 내지 않는다 — Semantic Table 이 어느 연결인지는 이미 정해져 있고 운영자가 고를 수
// 없어서, 이름을 붙이면 고를 수 있는 것처럼 읽힌다. 해당하는 한 벌만 그대로 보인다.
function helpBody(proxy) {
    var items = proxy === null ? HELP_COMMON : proxy ? HELP_PROXY : HELP_JDBC;
    return '<div class="access-rule-help__body"><ul class="access-rule-help__list">'
        + items.map(function (it) {
            return '<li>' + SG.esc(it.text)
                + (it.note ? '<div class="access-rule-help__note">' + SG.esc(it.note) + '</div>' : '')
                + '</li>';
        }).join('')
        + '</ul></div>';
}

/** web_quvi 는 textarea 를 SQL 편집기로 바꿨다 — 앱은 글 칸 그대로 두고 뗄 편집기가 없다(null). */
export function attachSqlInput() {
    return null;
}

/**
 * 결과의 SQL·JSON 블록({@code [data-code-lang]})에 문법 강조를 입힌다. 블록마다 편집기를 띄우지 않는다 — 표본이 수십 건이라
 * 무겁고, 편집기는 휠을 삼켜 모달 스크롤이 그 위에서 멈춘다.
 */
export function colorizeResultBlocks(box) {
    var blocks = box.querySelectorAll('[data-code-lang]');
    if (!blocks.length) return;
    blocks.forEach(function (pre) {
        colorizeCode(pre, pre.textContent, pre.getAttribute('data-code-lang'));
    });
}

// 규칙 1행 DOM 생성. type 변경 시 enforcement(필수 고정)·expression placeholder 를 동기화한다.
// {@code columns} 는 이 Semantic Table 의 열 이름 목록을 주는 Promise — 막을 열 칩을 그린다.
function createRuleRow(rule, proxy, columns) {
    rule = rule || {};
    var row = document.createElement('div');
    row.className = 'access-rule-rule';
    row.innerHTML =
        '<div class="access-rule-rule__head">' +
            '<div class="access-rule-rule__field">' +
                '<label class="access-rule-rule__label">' + I18n.t('semantic_layer.accessRule.target') + helpIcon(TIP_TYPE) + '</label>' +
                '<select class="select--dark access-rule-rule__select access-rule-rule__type">' +
                    '<option value="where">' + I18n.t('semantic_layer.accessRule.typeWhere') + '</option>' +
                    '<option value="column">' + I18n.t('semantic_layer.accessRule.typeColumn') + '</option>' +
                    '<option value="relation">' + I18n.t('semantic_layer.accessRule.typeRelation') + '</option>' +
                    '<option value="deny">' + I18n.t('semantic_layer.accessRule.typeDeny') + '</option>' +
                '</select>' +
            '</div>' +
            '<div class="access-rule-rule__field">' +
                '<label class="access-rule-rule__label">' + I18n.t('semantic_layer.accessRule.enforcement') + '<span class="access-rule-rule__enf-tip">' +
                    helpIcon(TIP_ENF) + '</span></label>' +
                '<select class="select--dark access-rule-rule__select access-rule-rule__enf">' +
                    '<option value="mandatory">' + I18n.t('semantic_layer.accessRule.enfMandatory') + '</option>' +
                    '<option value="best_effort">' + I18n.t('semantic_layer.accessRule.enfBestEffort') + '</option>' +
                '</select>' +
            '</div>' +
            '<button type="button" class="button button--dark button--xs access-rule-rule__del"' +
                ' data-tooltip="' + I18n.t('semantic_layer.accessRule.deleteRule') + '" data-tooltip-pos="left">' + I18n.t('semantic_layer.common.delete') + '</button>' +
        '</div>' +
        '<div class="access-rule-rule__field access-rule-rule__mode-field">' +
            '<div class="segmented segmented--sm" role="group">' +
                '<button type="button" class="segmented__option" data-column-mode="hide">' + I18n.t('semantic_layer.accessRule.columnModeHide') + '</button>' +
                '<button type="button" class="segmented__option" data-column-mode="list">' + I18n.t('semantic_layer.accessRule.columnModeList') + '</button>' +
            '</div>' +
        '</div>' +
        '<div class="access-rule-rule__field access-rule-rule__expr-field">' +
            '<label class="access-rule-rule__label">' + I18n.t('semantic_layer.accessRule.expression') + '</label>' +
            '<textarea class="textarea--dark access-rule-rule__expr" rows="2"></textarea>' +
        '</div>' +
        '<div class="access-rule-rule__field access-rule-rule__hide-field">' +
            '<label class="access-rule-rule__label">' + I18n.t('semantic_layer.accessRule.hiddenColumns') + '</label>' +
            '<div class="form__checklist form__checklist--chips access-rule-rule__cols"></div>' +
            '<div class="access-rule-help__note">' + SG.esc(I18n.t('semantic_layer.accessRule.hiddenColumnsHelp')) + '</div>' +
        '</div>' +
        '<div class="access-rule-rule__field access-rule-rule__cond-field">' +
            '<label class="access-rule-rule__label">' + I18n.t('semantic_layer.accessRule.columnCondition') + '</label>' +
            '<input type="text" class="input--dark access-rule-rule__cond"' +
                ' placeholder="' + SG.esc(columnConditionPlaceholder()) + '">' +
            '<div class="access-rule-help__note">' + SG.esc(I18n.t('semantic_layer.accessRule.columnConditionHelp')) + '</div>' +
        '</div>' +
        '<div class="access-rule-rule__field">' +
            '<label class="access-rule-rule__label">' + I18n.t('semantic_layer.accessRule.description') + helpIcon(TIP_DESCRIPTION) + '</label>' +
            '<input type="text" class="input--dark access-rule-rule__desc" maxlength="500"' +
                ' placeholder="' + SG.esc(I18n.t('semantic_layer.accessRule.descriptionPlaceholder')) + '">' +
        '</div>';

    var typeSel = row.querySelector('.access-rule-rule__type');
    var enfSel = row.querySelector('.access-rule-rule__enf');
    var enfTip = row.querySelector('.access-rule-rule__enf-tip');
    var exprEl = row.querySelector('.access-rule-rule__expr');
    var descEl = row.querySelector('.access-rule-rule__desc');
    var descField = descEl.closest('.access-rule-rule__field');
    var delBtn = row.querySelector('.access-rule-rule__del');
    var modeField = row.querySelector('.access-rule-rule__mode-field');
    var exprField = row.querySelector('.access-rule-rule__expr-field');
    var hideField = row.querySelector('.access-rule-rule__hide-field');
    var condField = row.querySelector('.access-rule-rule__cond-field');
    var colsEl = row.querySelector('.access-rule-rule__cols');
    var condEl = row.querySelector('.access-rule-rule__cond');

    var declaredType = String(rule.type || 'where').toLowerCase();
    typeSel.value = (declaredType === 'relation' || declaredType === 'column' || declaredType === 'deny')
        ? declaredType : 'where';
    enfSel.value = (String(rule.enforcement || 'mandatory').toLowerCase() === 'best_effort')
        ? 'best_effort' : 'mandatory';
    exprEl.value = rule.expression || '';
    descEl.value = rule.description || '';
    condEl.value = rule.condition || '';

    // 열 제한의 모양 — 조건이 있으면 막을 열, 없이 저장된 것은 보이는 열 목록(옛 모양). 새 규칙은 막을 열로 시작한다.
    var hiding = typeSel.value !== 'column' || !!rule.condition || !rule.expression;
    row._columnMode = function () { return hiding ? 'hide' : 'list'; };
    var hidden = hiding && typeSel.value === 'column'
        ? (rule.expression || '').split(',').map(function (c) { return c.trim(); }).filter(Boolean) : [];
    Promise.resolve(columns).then(function (names) {
        renderColumnChips(colsEl, names || [], hidden);
    });
    modeField.querySelectorAll('[data-column-mode]').forEach(function (btn) {
        btn.addEventListener('click', function () {
            hiding = btn.getAttribute('data-column-mode') === 'hide';
            syncType();
        });
    });

    function syncType() {
        // deny 는 SQL 에 들어가지 않고 거부로 끝난다 — 「적용된 권한」 에 오를 일이 없어 설명이 실릴 자리가 없다.
        descField.hidden = typeSel.value === 'deny';
        var column = typeSel.value === 'column';
        modeField.hidden = !column;
        hideField.hidden = !(column && hiding);
        condField.hidden = !(column && hiding);
        exprField.hidden = column && hiding;
        modeField.querySelectorAll('[data-column-mode]').forEach(function (btn) {
            btn.classList.toggle('segmented__option--active',
                (btn.getAttribute('data-column-mode') === 'hide') === hiding);
        });
        if (typeSel.value === 'relation') {
            // 관계형 형태는 물리 주소 → 항상 필수, enforcement 비활성.
            enfSel.value = 'mandatory';
            enfSel.disabled = true;
            enfTip.innerHTML = helpIcon(TIP_ENF_LOCKED);
            exprEl.placeholder = '{{a}}, {{b}}, {{c}}';
        } else if (typeSel.value === 'column') {
            // 열람 컬럼 제한은 못 걸면 제한 컬럼이 그대로 나간다 → best_effort 가 성립하지 않는다.
            enfSel.value = 'mandatory';
            enfSel.disabled = true;
            enfTip.innerHTML = helpIcon(TIP_ENF_LOCKED_COLUMN);
            exprEl.placeholder = columnPlaceholder(proxy);
        } else if (typeSel.value === 'deny') {
            // 못 걸면 그냥 열린다 → best_effort 가 성립하지 않는다.
            enfSel.value = 'mandatory';
            enfSel.disabled = true;
            enfTip.innerHTML = helpIcon(TIP_ENF_LOCKED_DENY);
            exprEl.placeholder = denyPlaceholder();
        } else {
            enfSel.disabled = false;
            enfTip.innerHTML = helpIcon(TIP_ENF);
            exprEl.placeholder = wherePlaceholder(proxy);
        }
    }
    typeSel.addEventListener('change', syncType);
    delBtn.addEventListener('click', function () {
        row.parentNode && row.parentNode.removeChild(row);
    });
    syncType();

    return row;
}

// 막을 열 칩 — 켠 것이 막을 열이다. 저장된 것인데 지금 Semantic Table 에 없는 열은 점선으로 남겨 운영자가 끄게 한다.
function renderColumnChips(box, names, hidden) {
    var picked = {};
    hidden.forEach(function (c) { picked[c.toLowerCase()] = c; });
    box.replaceChildren();
    function addItem(name, gone) {
        var item = document.createElement('label');
        item.className = 'form__checklist-item' + (gone ? ' form__checklist-item--missing' : '');
        if (gone) item.title = I18n.t('semantic_layer.accessRule.hiddenColumnGone');
        var box2 = document.createElement('input');
        box2.type = 'checkbox';
        box2.value = name;
        box2.checked = !!picked[name.toLowerCase()];
        var text = document.createElement('span');
        text.className = 'form__checklist-name';
        text.textContent = name;
        item.append(box2, text);
        box.append(item);
    }
    var known = {};
    names.forEach(function (n) { known[n.toLowerCase()] = true; addItem(n, false); });
    hidden.forEach(function (c) { if (!known[c.toLowerCase()]) addItem(c, true); });
}

// 테스트 대상 SQL 1행. 규칙과 달리 편집이 아니라 테스트 입력이라 읽기전용 version 에서도 살아 있다.
function createSqlRow(sql) {
    var row = document.createElement('div');
    row.className = 'access-rule-sql';
    row.innerHTML =
        '<textarea class="textarea--dark access-rule-sql__text" rows="4"'
            + ' placeholder="' + I18n.t('semantic_layer.accessRule.sqlPlaceholder') + '"></textarea>'
        + '<button type="button" class="button button--dark button--xs access-rule-sql__del"'
        + ' data-tooltip="' + I18n.t('semantic_layer.accessRule.deleteSql') + '" data-tooltip-pos="left">' + I18n.t('semantic_layer.common.delete') + '</button>';
    row.querySelector('.access-rule-sql__text').value = sql || '';
    row.querySelector('.access-rule-sql__del').addEventListener('click', function () {
        row.parentNode && row.parentNode.removeChild(row);
    });
    return row;
}

function collectSqls(listEl) {
    var sqls = [];
    listEl.querySelectorAll('.access-rule-sql__text').forEach(function (el) {
        var sql = (el.value || '').trim();
        if (sql) sqls.push(sql);
    });
    return sqls;
}

function collectRules(listEl) {
    var rules = [];
    listEl.querySelectorAll('.access-rule-rule').forEach(function (row) {
        var type = row.querySelector('.access-rule-rule__type').value;
        var enf = row.querySelector('.access-rule-rule__enf').value;
        var expr = (row.querySelector('.access-rule-rule__expr').value || '').trim();
        var description = (row.querySelector('.access-rule-rule__desc').value || '').trim();
        var condition = null;
        if (type === 'column' && row._columnMode() === 'hide') {
            expr = Array.prototype.map.call(
                row.querySelectorAll('.access-rule-rule__cols input:checked'),
                function (box) { return box.value; }).join(', ');
            condition = (row.querySelector('.access-rule-rule__cond').value || '').trim();
        }
        if (!expr) return;
        rules.push({
            type: type,
            enforcement: (type === 'relation' || type === 'column' || type === 'deny') ? 'mandatory' : enf,
            expression: expr,
            condition: condition,
            description: (type === 'deny' || !description) ? null : description
        });
    });
    return rules;
}

// 막을 열을 골랐는데 볼 사람 조건이 비었다 — 그대로 보내면 서버는 그 목록을 "보이는 열" 로 읽는다.
function missingColumnCondition(rules) {
    return rules.some(function (r) { return r.condition === ''; });
}

export function showError(box, title, message) {
    box.innerHTML =
        '<div class="access-rule-test__error">' +
            '<span class="access-rule-test__error-icon">⚠</span>' +
            '<div><div class="access-rule-test__error-title">' + SG.esc(title) + '</div>' +
            '<div class="access-rule-test__error-msg">' + SG.esc(message) + '</div></div>' +
        '</div>';
    box.hidden = false;
    box.scrollIntoView({ block: 'nearest' });
}

export function clearError(box) {
    box.innerHTML = '';
    box.hidden = true;
}

// 에러는 결과 영역이 아니라 규칙 입력 바로 아래에 붙인다 — 검증 실패의 원인이 언제나 규칙이라,
// 결과 영역(스크롤 아래)에 두면 고쳐야 할 입력에서 멀어진다.
function showRuleError(box, message) {
    showError(box, I18n.t('semantic_layer.accessRule.checkRules'),
        message || I18n.t('semantic_layer.accessRule.validationFailed'));
}

// 이번 셰이핑에 실제로 들어간 규칙 — 어느 등록 규칙에서 나왔는지, skip 된 best-effort 가 무엇인지는
// 원본/셰이핑본 diff 로는 보이지 않는다(skip 은 텍스트 흔적을 아예 안 남긴다).
function renderAppliedRules(rules) {
    if (!Array.isArray(rules) || !rules.length) return '';
    var html = '<div class="access-rule-test__label">' + I18n.t('semantic_layer.accessRule.appliedRules') + '</div><ul class="access-rule-test__rules">';
    for (var i = 0; i < rules.length; i++) {
        var r = rules[i] || {};
        html += '<li class="access-rule-test__rule">'
            + '<span class="access-rule-test__rule-type">' + SG.esc(String(r.type || '').toUpperCase()) + '</span>'
            + '<span class="access-rule-test__rule-table">' + SG.esc(r.table || '') + '</span>'
            + '<code class="access-rule-test__rule-expr">' + SG.esc(r.expression || '') + '</code>'
            + '</li>';
    }
    return html + '</ul>';
}

var CASE_STATE = {
    error:    { cls: 'status-badge--error',    label: I18n.t('semantic_layer.accessRule.stateError'),    summary: I18n.t('semantic_layer.accessRule.stateError') },
    rejected: { cls: 'status-badge--warning', label: I18n.t('semantic_layer.accessRule.stateRejected'), summary: I18n.t('semantic_layer.accessRule.stateRejected') },
    applied:  { cls: 'status-badge--success',  label: I18n.t('semantic_layer.accessRule.stateApplied'),  summary: I18n.t('semantic_layer.accessRule.stateApplied') },
    skipped:  { cls: 'status-badge--neutral',  label: I18n.t('semantic_layer.accessRule.stateSkipped'),  summary: I18n.t('semantic_layer.accessRule.stateSkipped') }
};

function caseState(c) {
    if (c.error) return 'error';
    if (c.rejected) return 'rejected';
    return c.applied ? 'applied' : 'skipped';
}

function caseNo(c) {
    return '#' + SG.esc(String(c.evalCaseId != null ? c.evalCaseId : '?'));
}

export function caseBadge(state) {
    return '<span class="status-badge ' + CASE_STATE[state].cls + '">'
        + CASE_STATE[state].label + '</span>';
}

// 실패 건은 접어 둔다 — 훑을 때 필요한 건 "무엇이 왜 실패했나" 하나이고, SQL 본문은 그 다음이다.
// 그래서 사유를 summary 로 끌어올려 접힌 상태에서도 맨 위에 보이게 하고 본문은 펼쳤을 때만 낸다.
// (종전에는 거부 사유가 기존 SQL <pre> 아래에 있어 스크롤해야 원인이 보였다.)
export function failedCaseHtml(caseNoHtml, state, reason, bodyHtml) {
    return '<details class="access-rule-test__case access-rule-test__case--failed">'
        + '<summary class="access-rule-test__case-head access-rule-test__case-head--failed">'
            + '<span class="access-rule-test__case-no">' + caseNoHtml + '</span>'
            + caseBadge(state)
            + '<span class="access-rule-test__case-reason access-rule-test__case-reason--' + state + '">'
                + SG.esc(reason) + '</span>'
        + '</summary>'
        + '<div class="access-rule-test__case-body">' + bodyHtml + '</div>'
        + '</details>';
}

function renderFailedCase(c, state) {
    var reason = (state === 'error')
        ? (c.error || I18n.t('semantic_layer.accessRule.engineFailed'))
        : I18n.t('semantic_layer.accessRule.mandatoryRejected', c.reason || I18n.t('semantic_layer.accessRule.noReason'));

    var body = '';
    if (c.question) body += '<div class="access-rule-test__question">' + SG.esc(c.question) + '</div>';
    if (c.originalSql) {
        body += '<div class="access-rule-test__label">' + I18n.t('semantic_layer.accessRule.originalSql') + '</div>'
            + '<pre class="access-rule-test__sql" data-code-lang="sql">' + SG.esc(c.originalSql) + '</pre>';
    }
    if (!body) body = '<div class="access-rule-rules__empty">' + I18n.t('semantic_layer.accessRule.nothingToShow') + '</div>';

    return failedCaseHtml(caseNo(c), state, reason, body);
}

function renderPassedCase(c, state, proxy) {
    var html = '<div class="access-rule-test__case">'
        + '<div class="access-rule-test__case-head">'
            + '<span class="access-rule-test__case-no">' + caseNo(c) + '</span>'
            + caseBadge(state) + '</div>';
    if (c.question) html += '<div class="access-rule-test__question">' + SG.esc(c.question) + '</div>';

    html += '<div class="access-rule-test__label">' + I18n.t('semantic_layer.accessRule.originalSql') + '</div>';
    html += '<pre class="access-rule-test__sql" data-code-lang="sql">' + SG.esc(c.originalSql || '') + '</pre>';

    // 연초록 강조는 규칙이 실제로 들어간 건에만 — 미적용 건의 셰이핑본은 원본과 같은 문자열이라
    // 같이 칠하면 "적용됨"과 구분이 사라진다(배지 하나만 다른 두 블록이 똑같이 초록이 된다).
    var shapedCls = 'access-rule-test__sql' + (state === 'applied' ? ' access-rule-test__sql--shaped' : '');
    html += '<div class="access-rule-test__label">' + I18n.t('semantic_layer.accessRule.shapedSql') + '</div>';
    html += '<pre class="' + shapedCls + '" data-code-lang="sql">' + SG.esc(c.shapedSql || '') + '</pre>';

    html += renderAppliedRules(c.appliedRules);

    // 호출 JSON 양식 — PROXY 연결에서만 노출 (JDBC 는 실제값이라 JSON 불필요).
    if (proxy) {
        var jsonObj = { sql: c.shapedSql || '', rls: Array.isArray(c.placeholders) ? c.placeholders : [] };
        html += '<div class="access-rule-test__label">' + I18n.t('semantic_layer.accessRule.requestJson') + '</div>';
        html += '<pre class="access-rule-test__sql access-rule-test__sql--json" data-code-lang="json">'
            + SG.esc(JSON.stringify(jsonObj, null, 2)) + '</pre>';
    }

    return html + '</div>';
}

// tally 는 HTML 이다 — 부르는 쪽이 상태 이름과 건수로 짓는다.
export function summaryHtml(matched, shown, direct, tally) {
    return '<div class="access-rule-test__summary">'
        + '<span>' + I18n.t(direct ? 'semantic_layer.accessRule.enteredCount' : 'semantic_layer.accessRule.matchedCount', matched)
        + (matched > shown ? ' ' + I18n.t('semantic_layer.accessRule.topShown', shown) : '') + '</span>'
        + '<span class="access-rule-test__tally">' + tally + '</span>'
        + '</div>';
}

/**
 * 이 화면 모양의 모달을 body 에 붙인다. 닫기 손짓(X · {@code closeLabel} 버튼 · 배경 · Esc)은 {@code requestClose} 로 가고,
 * 없으면 바로 닫는다. 닫기는 돌려준 {@code dismiss} 한 곳뿐이다 — {@code onDismiss} 에서 붙인 편집기를 뗀다.
 */
export function openTestModal(opts) {
    var modal = document.createElement('div');
    modal.className = 'modal modal--app';
    modal.innerHTML =
        '<div class="modal__container access-rule-modal">' +
            '<div class="modal__header">' +
                '<h3 class="modal__title">' + opts.titleHtml + '</h3>' +
                '<button type="button" class="modal__close access-rule-close-btn">&times;</button>' +
            '</div>' +
            '<div class="modal__body">' + opts.bodyHtml + '</div>' +
            '<div class="modal__footer">' +
                '<div class="modal__footer-left">' +
                    '<button type="button" class="button button--dark button--sm access-rule-close-btn">' + opts.closeLabel + '</button>' +
                '</div>' +
                '<div class="modal__footer-right">' + opts.footerRightHtml + '</div>' +
            '</div>' +
        '</div>';
    document.body.appendChild(modal);

    // escHandler 는 document 에 걸리므로 DOM 만 떼면 모달을 연 횟수만큼 리스너가 쌓인다 — teardown 을 여기 하나로 모은다.
    function dismiss() {
        document.removeEventListener('keydown', escHandler);
        if (opts.onDismiss) opts.onDismiss();
        if (modal.parentNode) modal.parentNode.removeChild(modal);
    }
    function requestClose() {
        if (opts.requestClose) opts.requestClose();
        else dismiss();
    }
    // 위에 뜬 창(확인·Branch)이나 편집기의 후보 목록이 먼저 먹은 Esc 는 이 창의 것이 아니다.
    var escHandler = function (e) {
        if (e.key !== 'Escape' || e.defaultPrevented) return;
        e.preventDefault();
        requestClose();
    };
    document.addEventListener('keydown', escHandler);

    modal.querySelectorAll('.access-rule-close-btn').forEach(function (btn) {
        btn.addEventListener('click', requestClose);
    });
    closeOnBackdrop(modal, requestClose);

    return { modal: modal, dismiss: dismiss };
}

function renderCases(box, result, proxy, direct) {
    var cases = (result && result.cases) || [];
    var matched = (result && typeof result.matchedCount === 'number') ? result.matchedCount : cases.length;

    if (!cases.length) {
        box.innerHTML = '<div class="access-rule-rules__empty">'
            + (direct ? I18n.t('semantic_layer.accessRule.noSqlToShape') : I18n.t('semantic_layer.accessRule.noMatchingGold')) + '</div>';
        return;
    }

    var states = cases.map(caseState);
    // 실패가 접혀 있으면 목록만 봐서는 몇 건인지 안 보인다 — 요약 줄에 상태별 건수를 함께 낸다.
    var tally = ['applied', 'skipped', 'rejected', 'error'].map(function (st) {
        var n = states.filter(function (s) { return s === st; }).length;
        return n ? CASE_STATE[st].summary + ' ' + n : null;
    }).filter(Boolean).join(' · ');

    var html = summaryHtml(matched, cases.length, direct, tally);

    for (var i = 0; i < cases.length; i++) {
        var st = states[i];
        html += (st === 'error' || st === 'rejected')
            ? renderFailedCase(cases[i], st)
            : renderPassedCase(cases[i], st, proxy);
    }

    box.innerHTML = html;
    colorizeResultBlocks(box);
}

export const AccessRuleEditor = {
    /**
     * @param model    대상 Semantic Table
     * @param editable 편집 가능 여부(기본 true). Access Rule 도 version 관리 대상이라 active main 에서는 서버가
     *                 편집을 거부하므로, 읽기전용 version 에서는 조회만 허용한다 —
     *                 버튼을 숨기지 않는 이유는 "현재 어떤 Access Rule 이 걸려 있나" 자체가 감사 정보라서다.
     */
    show: function (model, editable) {
        if (!model || model.tableId == null) {
            alertMsg(I18n.t('semantic_layer.accessRule.noModel'), 'error');
            return;
        }
        var canEdit = editable !== false;
        var tableId = model.tableId;
        var tableName = model.name || model.tableName || ('model#' + tableId);
        // 소스 목록이 없는 화면(범위 읽기·목록 실패)에서는 연결 타입을 모른다 — null 이면 어느 한 벌로 단정하지 않는다.
        var proxy = SourceRegistry.isLoaded() ? SourceRegistry.isProxyBinding(model.universeSourceId) : null;

        var opened = openTestModal({
            titleHtml: I18n.t('semantic_layer.accessRule.title', SG.esc(tableName)),
            closeLabel: I18n.t('semantic_layer.common.cancel'),
            bodyHtml:
                '<div class="access-rule-help">' +
                    '<div class="access-rule-help__title">' + I18n.t('semantic_layer.accessRule.inputGuide') + '</div>' +
                    helpBody(proxy) +
                '</div>' +
                (canEdit ? '' :
                    '<div class="access-rule-notice">' +
                        '<div class="access-rule-notice__title">' + I18n.t('semantic_layer.accessRule.readOnly') + '</div>' +
                        '<div class="access-rule-notice__body">' + I18n.t('semantic_layer.accessRule.readOnlyBody') + '</div>' +
                    '</div>') +
                '<section class="access-rule-section">' +
                    '<div class="access-rule-section__head">' +
                        '<h4 class="access-rule-section__title">' + I18n.t('semantic_layer.tables.accessRules') + helpIcon(TIP_RULES) + '</h4>' +
                        (canEdit
                            ? '<button type="button" class="button button--dark button--sm access-rule-rules__add">' +
                              I18n.t('semantic_layer.accessRule.addRule') + '</button>'
                            : '') +
                    '</div>' +
                    '<div id="accessRulesList" class="access-rule-rules"></div>' +
                    '<div id="accessRuleError" class="access-rule-error" hidden></div>' +
                '</section>' +
                '<section class="access-rule-section">' +
                    '<div class="access-rule-section__head">' +
                        '<h4 class="access-rule-section__title">' + I18n.t('semantic_layer.accessRule.testSql') + helpIcon(TIP_SQLS) + '</h4>' +
                        '<label class="access-rule-test__profile" hidden>' +
                            '<span class="access-rule-rule__label">' + I18n.t('semantic_layer.accessRule.evalProfile') + helpIcon(TIP_PROFILE) + '</span>' +
                            '<select class="select--dark access-rule-rule__select access-rule-test__profile-select">' +
                                '<option value="">' + SG.esc(I18n.t('semantic_layer.accessRule.evalProfileNone')) + '</option>' +
                            '</select>' +
                        '</label>' +
                        '<button type="button" class="button button--dark button--sm access-rule-sqls__add">' +
                            I18n.t('semantic_layer.accessRule.addTestSql') + '</button>' +
                    '</div>' +
                    '<div class="access-rule-help__note access-rule-test__profile-attrs" hidden></div>' +
                    '<div id="accessRuleSqlList" class="access-rule-sqls"></div>' +
                '</section>' +
                '<div id="accessRuleTestResult" class="access-rule-test__result"></div>',
            footerRightHtml:
                '<button type="button" class="button button--dark button--sm access-rule-test-btn">' + I18n.t('semantic_layer.accessRule.runTest') + '</button>' +
                (canEdit ? '<button type="button" class="button button--primary button--sm access-rule-save-btn">' + I18n.t('semantic_layer.common.save') + '</button>' : ''),
            requestClose: askThenDismiss
        });
        var modal = opened.modal;
        var dismiss = opened.dismiss;

        var listEl = modal.querySelector('#accessRulesList');
        var sqlListEl = modal.querySelector('#accessRuleSqlList');
        var errorBox = modal.querySelector('#accessRuleError');
        var resultBox = modal.querySelector('#accessRuleTestResult');
        var addBtn = modal.querySelector('.access-rule-rules__add');
        var addSqlBtn = modal.querySelector('.access-rule-sqls__add');
        var testBtn = modal.querySelector('.access-rule-test-btn');
        var saveBtn = modal.querySelector('.access-rule-save-btn');
        var profileField = modal.querySelector('.access-rule-test__profile');
        var profileSel = modal.querySelector('.access-rule-test__profile-select');
        var profileAttrs = modal.querySelector('.access-rule-test__profile-attrs');

        // Eval Profile — 이 Universe 에 등록된 것이 있을 때만 칸이 선다. 못 읽으면 칸을 안 세운다: 미리보기는 종전처럼
        // Request Attribute 없이 돈다.
        var profiles = [];
        SemanticLayerAPI.listEvalProfiles().then(function (list) {
            profiles = Array.isArray(list) ? list : [];
            if (!profiles.length) return;
            profiles.forEach(function (p) {
                var opt = document.createElement('option');
                opt.value = p.name;
                opt.textContent = p.name;
                profileSel.appendChild(opt);
            });
            profileField.hidden = false;
        }).catch(function () { /* 칸 없이 그대로 */ });
        profileSel.addEventListener('change', function () {
            var picked = profiles.find(function (p) { return p.name === profileSel.value; });
            profileAttrs.hidden = !picked;
            profileAttrs.textContent = picked ? JSON.stringify(picked.attributes || {}) : '';
        });

        // 막을 열 칩은 이 테이블의 물리 컬럼 이름이다(EXCLUDED 포함) — 규칙 식은 Semantic Column 이름을 받지 않는다.
        var columnNames = SemanticLayerAPI.getSemanticColumns(tableId).then(function (els) {
            return (els || []).filter(function (el) { return el && el.column; }).map(function (el) { return el.column; });
        }).catch(function () { return []; });

        function addRow(rule) {
            var row = createRuleRow(rule, proxy, columnNames.then(function (names) {
                // 칩이 늦게 그려진다 — 읽기 전용이면 그 칩도 잠근다.
                if (!canEdit) setTimeout(lockRowsIfReadOnly);
                return names;
            }));
            listEl.appendChild(row);
        }

        function addSqlRow(sql) {
            sqlListEl.appendChild(createSqlRow(sql));
        }

        // 읽기전용이면 행의 입력·삭제까지 잠근다 (조회는 허용, 편집 표면만 제거).
        function lockRowsIfReadOnly() {
            if (canEdit) return;
            listEl.querySelectorAll('input, select, textarea, button').forEach(function (el) {
                el.disabled = true;
            });
        }

        if (addBtn) addBtn.addEventListener('click', function () { addRow(null); });
        addSqlBtn.addEventListener('click', function () { addSqlRow(''); });

        // 고친 것은 규칙만 센다 — 시험 SQL 은 저장되지 않는 칸이라 버려도 잃는 것이 없다.
        var initialRules = null;
        // 저장·버릴지 묻는 동안은 닫지 않는다 — 도는 저장을 두고 닫으면 거절 사유를 쓸 자리가 없다.
        var busy = false;
        async function askThenDismiss() {
            if (busy) return;
            if (canEdit && initialRules !== null && JSON.stringify(collectRules(listEl)) !== initialRules) {
                busy = true;
                try {
                    if (!await ConfirmDialog.discard()) return;
                } finally {
                    busy = false;
                }
            }
            dismiss();
        }

        // prefill existing rules
        var loaded = false;
        SemanticLayerAPI.getAccessRuleConfig(tableId).then(function (cfg) {
            loaded = true;
            var rules = (cfg && Array.isArray(cfg.rules)) ? cfg.rules : [];
            if (!rules.length) {
                addRow(null); // 빈 규칙 1행으로 시작.
            } else {
                rules.forEach(function (r) { addRow(r); });
            }
            lockRowsIfReadOnly();
            // 칸 고르기 칩은 컬럼 목록이 온 뒤에 그려진다 — 그것까지 선 다음에 잰다.
            return columnNames.then(function () {
                setTimeout(function () { initialRules = JSON.stringify(collectRules(listEl)); });
            });
        }).catch(function (err) {
            // 저장은 전체 교체다 — 못 읽은 채 빈 폼으로 저장하면 저장돼 있던 규칙이 전부 지워진다. 저장 표면을 닫는다.
            if (saveBtn) saveBtn.disabled = true;
            if (addBtn) addBtn.disabled = true;
            showRuleError(errorBox, I18n.t('semantic_layer.accessRule.loadFailed', err.message));
        });

        // test (preview)
        testBtn.addEventListener('click', function () {
            // sqls 가 비면 서버가 gold 를 고른다(종전 동작).
            var sqls = collectSqls(sqlListEl);
            var rules = collectRules(listEl);
            clearError(errorBox);

            // 규칙 0건이면 서버는 셰이핑 없이 빈 cases 를 돌려주는데, 그 빈 결과는 "매칭 SQL 이 없다"와
            // 구분이 안 돼 원인을 SQL 쪽으로 잘못 지목한다. 폼이 늘 빈 규칙 1행으로 시작하는 탓에
            // 운영자 눈에는 규칙이 있어 보이므로, 보내기 전에 여기서 갈라 말한다.
            if (!rules.length) {
                resultBox.innerHTML = '';
                showRuleError(errorBox, I18n.t('semantic_layer.accessRule.noExpression'));
                return;
            }
            if (missingColumnCondition(rules)) {
                resultBox.innerHTML = '';
                showRuleError(errorBox, I18n.t('semantic_layer.accessRule.columnConditionMissing'));
                return;
            }

            var payload = { rules: rules, sqls: sqls, evalProfile: profileSel.value || null };
            Loading.into(resultBox, { running: true });
            Loading.button(testBtn, SemanticLayerAPI.previewAccessRules(tableId, payload)).then(function (res) {
                if (res && res.valid === false) {
                    resultBox.innerHTML = '';
                    showRuleError(errorBox, res.error || (res.invalidColumns || []).join(', '));
                } else {
                    renderCases(resultBox, res || {}, proxy, sqls.length > 0);
                }
            }).catch(function (err) {
                resultBox.innerHTML = '';
                showRuleError(errorBox, err.message);
            });
        });

        // save (full-replace; 빈 리스트면 전체 삭제) — 읽기전용이면 버튼 자체가 없다.
        if (saveBtn) saveBtn.addEventListener('click', function () {
            if (!loaded || busy) return;
            var payload = { rules: collectRules(listEl) };
            clearError(errorBox);
            if (missingColumnCondition(payload.rules)) {
                showRuleError(errorBox, I18n.t('semantic_layer.accessRule.columnConditionMissing'));
                return;
            }
            busy = true;
            Loading.button(saveBtn, true);
            SemanticLayerAPI.saveAccessRuleConfig(model, payload).then(function () {
                alertMsg(I18n.t('semantic_layer.accessRule.saved'), 'success');
                dismiss();
            }).catch(function (err) {
                busy = false;
                Loading.button(saveBtn, false);
                // 분기 대화상자를 닫았다 — 경고는 분기 흐름이 띄웠고 고칠 입력도 없다. 모달은 고친 값을 든 채 남는다.
                if (err.notified) return;
                // 컬럼 검증 실패 등 — 모달 유지, 입력값 보존, 에러 표시.
                // 사유는 에러 박스 한 곳에만 쓴다. toast 는 몇 초 뒤 사라지고 고쳐야 할 입력에서도
                // 멀어서, 같은 문장을 두 곳에 띄우면 어디를 읽어야 하는지만 갈린다 — toast 는
                // 성패 통지와 사유가 있는 자리 안내까지만 맡는다.
                showRuleError(errorBox, err.message);
                alertMsg(I18n.t('semantic_layer.accessRule.saveFailed'), 'error');
            });
        });
    }
};
