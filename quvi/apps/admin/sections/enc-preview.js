/**
 * 암호화 미리보기 — Semantic Table 카드의 [Encryption] 버튼에서 열린다. web_quvi sections/enc-preview.js 의 사본이다 — 읽기는
 * ListTables 의 area semanticLayer view encryptionPreview(core/sl-api.js)이고, SQL 칸은 편집기를 싣지 않아 글 칸이다(sections/access-rule-editor.js).
 *
 * 이 테이블 컬럼에 적힌 암호화·복호화 정책명이 어떤 SQL 과 게이트웨이 요청 JSON 으로 나가는지 보여준다.
 * 감싸기만 하고 실행하지 않는다. Access Rule 셰이핑도 거치지 않는다 — 런타임은 감싸기를 셰이핑 <b>앞에서</b>
 * 하지만, 여기서 보려는 것은 "정책명이 어느 자리에 어떻게 붙는가" 라 셰이핑이 끼면 그 자리를 찾기 어렵다.
 *
 * SQL 을 비우면 서버가 이 테이블을 참조하는 gold 상위 20건을 고른다 — Access Rule 테스트와 같은 표본이다.
 * 두 화면이 다른 SQL 을 보이면 운영자가 어느 쪽을 믿을지 갈린다.
 *
 * 저장된 정책명 기준이다. Semantic Column 편집 모달의 미저장 값은 반영되지 않는다.
 *
 * 화면 구조·클래스는 Access Rule 테스트(access-rule-editor.js)를 그대로 쓴다 — 운영자가 따로 배울 것이 없게.
 */
import { SG } from '../core/sg-ui.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import {
    attachSqlInput, colorizeResultBlocks, alertMsg, helpIcon, showError, clearError,
    failedCaseHtml, summaryHtml, openTestModal
} from './access-rule-editor.js';


function notice(title, body) {
    return '<div class="access-rule-notice">'
        + '<div class="access-rule-notice__title">' + SG.esc(title) + '</div>'
        + '<div class="access-rule-notice__body">' + SG.esc(body) + '</div>'
        + '</div>';
}

function encPills(encKey, decKey) {
    var html = '';
    if (encKey) {
        html += '<span class="pill pill--amber" title="' + I18n.t('semantic_layer.tables.encConditionTitle') + '">'
            + I18n.t('semantic_layer.tables.encCondition', SG.esc(encKey)) + '</span> ';
    }
    if (decKey) {
        html += '<span class="pill pill--purple" title="' + I18n.t('semantic_layer.tables.encOutputTitle') + '">'
            + I18n.t('semantic_layer.tables.encOutput', SG.esc(decKey)) + '</span>';
    }
    return html;
}

// 정책명이 하나도 없으면 아래 표본은 전부 "변경 없음" 이라, 그 이유를 먼저 말해야 운영자가 표본을 뒤지지 않는다.
function renderColumns(box, columns) {
    if (!columns || !columns.length) {
        box.innerHTML = notice(I18n.t('semantic_layer.encPreview.noKeyNames'),
            I18n.t('semantic_layer.encPreview.noKeyNamesBody'));
        return;
    }
    var html = '<div class="access-rule-test__summary"><span>' + I18n.t('semantic_layer.encPreview.columnsWithKey', columns.length) + '</span></div>';
    for (var i = 0; i < columns.length; i++) {
        var c = columns[i];
        html += '<div class="enc-preview__col">'
            + '<span class="sg__column">' + SG.esc(c.column || c.name || '') + '</span> '
            + encPills(c.encKey, c.decKey)
            + '</div>';
    }
    box.innerHTML = html;
}

// 직접 넣은 SQL 은 한 건뿐이라 번호가 없다 — Access Rule 테스트는 여러 건이라 자리 번호를 단다.
function caseNo(c) {
    return c.evalCaseId != null ? '#' + SG.esc(String(c.evalCaseId)) : I18n.t('semantic_layer.encPreview.enteredSql');
}

// 거부 건은 접고 사유를 summary 로 끌어올린다 — Access Rule 테스트와 같은 읽기 순서.
function renderRejectedCase(c) {
    var body = '';
    if (c.question) body += '<div class="access-rule-test__question">' + SG.esc(c.question) + '</div>';
    body += '<div class="access-rule-test__label">' + I18n.t('semantic_layer.accessRule.originalSql') + '</div>'
        + '<pre class="access-rule-test__sql" data-code-lang="sql">' + SG.esc(c.originalSql || '') + '</pre>';
    return failedCaseHtml(caseNo(c), 'rejected',
        I18n.t('semantic_layer.encPreview.notExecuted', c.rejection || I18n.t('semantic_layer.accessRule.noReason')), body);
}

function renderCase(c) {
    if (c.rejected) return renderRejectedCase(c);

    var decrypts = Array.isArray(c.decryptColumns) ? c.decryptColumns : [];
    var sites = Array.isArray(c.sites) ? c.sites : [];
    var touched = c.applied || decrypts.length > 0;

    var html = '<div class="access-rule-test__case">'
        + '<div class="access-rule-test__case-head">'
            + '<span class="access-rule-test__case-no">' + caseNo(c) + '</span>'
            + '<span class="status-badge status-badge--' + (touched ? 'success' : 'neutral') + '">'
                + (touched ? I18n.t('semantic_layer.accessRule.stateApplied') : I18n.t('semantic_layer.encPreview.unchanged')) + '</span>'
            + (sites.length ? '<span class="status-badge status-badge--success">'
                + I18n.t('semantic_layer.encPreview.conditionSites', sites.length) + '</span>' : '')
            + (decrypts.length ? '<span class="status-badge status-badge--success">'
                + I18n.t('semantic_layer.encPreview.decryptColumns', decrypts.length) + '</span>' : '')
        + '</div>';
    if (c.question) html += '<div class="access-rule-test__question">' + SG.esc(c.question) + '</div>';

    html += '<div class="access-rule-test__label">' + I18n.t('semantic_layer.accessRule.originalSql') + '</div>';
    html += '<pre class="access-rule-test__sql" data-code-lang="sql">' + SG.esc(c.originalSql || '') + '</pre>';

    if (touched) {
        html += '<div class="access-rule-test__label">' + I18n.t('semantic_layer.encPreview.wrappedSql') + '</div>';
        html += '<pre class="access-rule-test__sql access-rule-test__sql--shaped" data-code-lang="sql">' + SG.esc(c.wrappedSql || '') + '</pre>';
        for (var s = 0; s < sites.length; s++) {
            var site = sites[s] || {};
            html += '<div class="access-rule-test__question">'
                + SG.esc((site.table ? site.table + '.' : '') + (site.column || ''))
                + ' → ' + I18n.t('semantic_layer.encPreview.site', '<b>' + SG.esc(site.encKey || '') + '</b>', SG.esc(String(site.values))) + '</div>';
        }
        // 게이트웨이로 나가는 요청 그대로 — 상대편과 맞춰 보는 자리라 전부 보인다.
        if (c.request) {
            html += '<div class="access-rule-test__label">' + I18n.t('semantic_layer.encPreview.gatewayJson') + '</div>';
            html += '<pre class="access-rule-test__sql access-rule-test__sql--json" data-code-lang="json">'
                + SG.esc(JSON.stringify(c.request, null, 2)) + '</pre>';
        }
    }
    return html + '</div>';
}

function renderCases(box, result, direct) {
    // PROXY 가 아니면 서버가 감싸지 않고 사유만 준다 — 런타임과 같은 판정.
    if (result.disabledReason) {
        box.innerHTML = notice(I18n.t('semantic_layer.encPreview.notWrapped'), result.disabledReason);
        return;
    }
    var cases = result.cases || [];
    if (!cases.length) {
        box.innerHTML = '<div class="access-rule-rules__empty">'
            + (direct ? I18n.t('semantic_layer.encPreview.noSqlToWrap') : I18n.t('semantic_layer.encPreview.noMatchingGold')) + '</div>';
        return;
    }
    var matched = typeof result.matchedCount === 'number' ? result.matchedCount : cases.length;
    var rejected = typeof result.rejectedCount === 'number' ? result.rejectedCount : 0;
    var tally = [I18n.t('semantic_layer.accessRule.stateApplied') + ' ' + (result.appliedCount || 0)];
    if (rejected) tally.push(I18n.t('semantic_layer.accessRule.stateRejected') + ' ' + rejected);

    var html = summaryHtml(matched, cases.length, direct, tally.join(' · '));
    for (var i = 0; i < cases.length; i++) html += renderCase(cases[i]);
    box.innerHTML = html;
    colorizeResultBlocks(box);
}

export const EncPreview = {
    show: function (model) {
        if (!model || model.tableId == null) {
            alertMsg(I18n.t('semantic_layer.accessRule.noModel'), 'error');
            return;
        }
        var tableId = model.tableId;
        var tableName = model.name || model.tableName || ('model#' + tableId);

        var sqlEditor = null;
        var modal = openTestModal({
            titleHtml: I18n.t('semantic_layer.encPreview.title', SG.esc(tableName)),
            closeLabel: I18n.t('semantic_layer.common.close'),
            bodyHtml:
                '<section class="access-rule-section">' +
                    '<div class="access-rule-section__head">' +
                        '<h4 class="access-rule-section__title">' + I18n.t('semantic_layer.encPreview.keyNames') + '</h4>' +
                    '</div>' +
                    '<div id="encColumns">' + Loading.html({ center: true }) + '</div>' +
                '</section>' +
                '<section class="access-rule-section">' +
                    '<div class="access-rule-section__head">' +
                        '<h4 class="access-rule-section__title">' + I18n.t('semantic_layer.accessRule.testSql') + helpIcon(I18n.t('semantic_layer.encPreview.tipSql')) + '</h4>' +
                    '</div>' +
                    '<div class="access-rule-sql">' +
                        '<textarea id="encSqlInput" class="textarea--dark access-rule-sql__text" rows="4" placeholder="' +
                            SG.esc("SELECT enc_acct_no FROM " + tableName + " WHERE enc_acct_no = '110-234'") + '"></textarea>' +
                    '</div>' +
                    '<div id="encError" class="access-rule-error" hidden></div>' +
                '</section>' +
                '<div id="encResult" class="access-rule-test__result"></div>',
            footerRightHtml:
                '<button type="button" class="button button--primary button--sm enc-run-btn">' + I18n.t('semantic_layer.encPreview.run') + '</button>',
            onDismiss: function () {
                if (sqlEditor) sqlEditor.dispose();
            }
        }).modal;

        var sqlInput = modal.querySelector('#encSqlInput');
        var columnsBox = modal.querySelector('#encColumns');
        var errorBox = modal.querySelector('#encError');
        var resultBox = modal.querySelector('#encResult');
        var runBtn = modal.querySelector('.enc-run-btn');

        sqlEditor = attachSqlInput(sqlInput, { height: 96 });

        function run(initial) {
            var sql = (sqlInput.value || '').trim();
            clearError(errorBox);
            Loading.into(resultBox, { running: true });
            Loading.button(runBtn, SemanticLayerAPI.previewEnc(tableId, { sql: sql })).then(function (res) {
                res = res || {};
                renderColumns(columnsBox, res.columns);
                renderCases(resultBox, res, sql.length > 0);
            }).catch(function (err) {
                if (initial) columnsBox.innerHTML = '';
                resultBox.innerHTML = '';
                showError(errorBox, I18n.t('semantic_layer.encPreview.buildFailed'),
                    err.message || I18n.t('semantic_layer.encPreview.failed'));
            });
        }

        runBtn.addEventListener('click', function () { run(false); });
        // 열자마자 gold 표본으로 한 번 보여준다 — 눌러야만 뭔가 보이는 빈 모달은 뭘 해야 하는지 말하지 않는다.
        run(true);
    }
};
