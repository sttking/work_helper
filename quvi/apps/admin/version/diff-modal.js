/**
 * Diff Modals for branch-based version management.
 *
 * BranchDiffModal — branch vs main (PR-style, with Merge action + partial selection)
 * CommitDiffModal — main commit history (read-only diff)
 * RebasePreviewModal — main 에서 Branch 로 넘어올 변경(read-only) + rebase 실행
 *
 * web_quvi semantic-layer/version/diff-modal.js 의 사본. 다른 것은 넷이다. 읽기는 ReadVersions 의 view 와 Versions 앱 도구, 쓰기는
 * EditVersions·EditIssues 의 카드(사람이 고른다)로 간다(core/sl-api.js). 앱은 그 사람의 역할을 모른다 — 손잡이는 web_quvi 가
 * Editor 에게 그리던 대로 서고, 못 하는 사람의 쓰기는 서버가 거절해 그 말이 선다. 칠하기는 Monaco 대신 앱의 SQL 토크나이저다.
 * rebase 충돌을 필드마다 고르는 창과 merge 검증 목록이 없다 — 사람이 대화에서 시키고 에이전트가 EditVersions rebaseBranch 의 resolutions 로
 * 하며, merge 카드가 검증 목록을 보인다. 앱은 충돌을 읽기만 보인다.
 */
import { SG } from '../core/sg-ui.js';
import { SG_ICONS } from '../core/sg-icons.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import { SlModal } from '../core/sl-modal.js';
import { colorizeCode, colorizeHtml } from '../shared/code-field.js';
import { closeOnBackdrop, closeOnEscape } from '../shared/modal-close.js';
import { explorerHref, needsTargetIndex } from './diff-links.js';
import { personNameHtml, infoTipHtml } from '../shared/ops-common.js';
import { currentBranch } from '../core/branch-write.js';
import { canEditSl } from '../core/roles.js';

/** 응답에 실려 온 {@code names}(userId → 이름)로 여러 사람을 그린다. */
function whoList(names, userIds) {
    return (userIds || []).map(function (id) { return personNameHtml(id, names && names[id]); }).join(', ');
}

// Branch 에 쓰는 손잡이(PR 만들기·항목 되돌리기·rebase)는 Editor 에게만 선다(core/roles.js). merge·검토는 서버의 review-status 답이
// 따로 가린다.

// 그룹의 표시 순서. 여기 없는 category 도 renderDiff 가 뒤에 이어 그린다 — 등록이 빠졌다는 이유로
// wire 에 실려 온 항목이 화면에서 사라지면 사용자는 요약 pill 만 보고 Merge 를 눌러 그 항목을 잃는다
// (2026-09-22 custom context 의 category 가 빠져 Branch 의 custom context가 머지에서 통째로 버려졌다).
// eval_case 는 맨 뒤 — gold 수정이 SL 변경과 섞이지 않고 한 덩어리로 보이게.
// tool_tuning(Tool Tuning)은 Branch 에서만 사는 덮어쓰기라 main 에 오르지 않는다 — 보이되 고를 수 없다(UNSELECTABLE).
var CATEGORY_ORDER = ['table', 'column', 'expression', 'join', 'rls', 'code_mapping', 'decoding_rule', 'decision_example', 'document_query', 'document_entry', 'prompt', 'tool', 'response_format', 'custom_context', 'agent', 'setting', 'tool_tuning', 'eval_case'];
var UNSELECTABLE = { tool_tuning: true };
// 이름표는 그릴 때 읽는다 — 앱의 언어는 모듈을 읽은 뒤 호스트가 정한다(web_quvi 는 모듈을 읽을 때 읽었다).
var CATEGORY_LABEL_KEYS = {
    table: 'sl_version.diff.catModels', column: 'sl_version.diff.catElements',
    expression: 'sl_version.diff.catExpressions', join: 'sl_version.diff.catJoins',
    rls: 'sl_version.diff.catAccessRules',
    code_mapping: 'sl_version.diff.catCodeMappings',
    decoding_rule: 'sl_version.diff.catDecodingRules',
    decision_example: 'sl_version.diff.catDecisionExamples',
    document_query: 'sl_version.diff.catDocumentQueries',
    document_entry: 'sl_version.diff.catDocumentEntries',
    prompt: 'sl_version.diff.catPrompts', tool: 'sl_version.diff.catTools',
    response_format: 'sl_version.diff.catResponseFormats',
    custom_context: 'sl_version.diff.catCustomContext',
    agent: 'sl_version.diff.catAgent',
    setting: 'sl_version.diff.catSettings',
    tool_tuning: 'sl_version.diff.catToolTuning',
    eval_case: 'sl_version.diff.catEvalCases'
};

// setting 항목의 이름은 설정 키(llmModelName 등)다 — 읽히는 이름을 앞에 세우고 키는 옆에 둔다. 이름표가 없는 키는
// 키 그대로 선다(서버가 항목을 더해도 빈칸이 되지 않는다).
function settingLabel(key) {
    var labelKey = 'sl_version.diff.setting.' + key;
    return I18n.has(labelKey) ? I18n.t(labelKey) : key;
}

// agent 항목의 description 은 배선의 종류(quvi WiringVersioning) — node 하나의 배선이거나 이름 하나의 실릴 자리다.
var AGENT_KIND_LABEL_KEYS = {
    node: 'sl_version.diff.agentNode',
    prompts: 'sl_version.diff.agentPromptTypes',
    formats: 'sl_version.diff.agentFormatTypes',
    customContexts: 'sl_version.diff.agentCustomTypes',
    customContextNodes: 'sl_version.diff.agentCustomNodes'
};

function agentKindLabel(kind) {
    return AGENT_KIND_LABEL_KEYS[kind] ? I18n.t(AGENT_KIND_LABEL_KEYS[kind]) : kind;
}

// FieldChange.field 는 서버의 필드 이름 그대로(camelCase)다. 이름표는 category 의 key → 공통 key → 필드 이름
// 순으로 찾는다 — 서버가 필드를 더해도 빈칸이 아니라 그 이름이 보인다. I18n.t 는 없는 key 에 key 를 돌려주므로
// has 로 먼저 묻는다(안 그러면 'sl_version.diff.field.…' 가 그대로 찍힌다).
function fieldLabel(category, field) {
    if (!field) return '';
    var scoped = 'sl_version.diff.field.' + category + '.' + field;
    if (I18n.has(scoped)) return I18n.t(scoped);
    var common = 'sl_version.diff.field.' + field;
    if (I18n.has(common)) return I18n.t(common);
    return field;
}

function categoryLabel(category) {
    return CATEGORY_LABEL_KEYS[category] ? I18n.t(CATEGORY_LABEL_KEYS[category]) : (category || '');
}

// 값이 SQL 인 필드. JSON 은 필드가 아니라 값으로 가린다(tool 인자 schema·규칙·변형 등 여러 category 에 흩어져 있다).
var SQL_FIELDS = {
    'expression.expr': true,
    'join.expr': true,
    'code_mapping.collectionQuery': true,
    'document_query.sql': true,
    'eval_case.goldSql': true
};

/** 문법 강조할 언어. 산문·이름·짧은 설정값은 null — 글자 그대로 둔다. */
function codeLanguage(category, field, value) {
    if (SQL_FIELDS[category + '.' + field]) return 'sql';
    var t = value == null ? '' : String(value).trim();
    if (t.charAt(0) !== '{' && t.charAt(0) !== '[') return null;
    try {
        JSON.parse(t);
        return 'json';
    } catch (e) {
        return null;
    }
}

function langAttr(lang) {
    return lang ? ' data-code-lang="' + lang + '"' : '';
}

// line diff 한 줄의 type → 그 줄의 modifier 와 앞에 서는 기호. 표에 없는 type 은 바뀌지 않은 줄로 그린다.
var LINE_KINDS = {
    ADDED: { modifier: 'diff__line--added', prefix: '+' },
    REMOVED: { modifier: 'diff__line--removed', prefix: '-' },
    SEPARATOR: { modifier: 'diff__line--separator', prefix: '' }
};
var CONTEXT_LINE = { modifier: '', prefix: ' ' };

// line diff 는 줄마다 따로 칠하면 여러 줄 주석(expression 설명이 블록 주석이다)이 끊긴다 — 한 번에 칠해 줄로 나눈다.
// 줄 수가 어긋나면(값 속 \r 등) 글자 그대로 둔다.
function colorizeLineDiff(box, lang) {
    var spans = box.querySelectorAll('.diff__line-text');
    var text = Array.prototype.map.call(spans, function (s) { return s.textContent; }).join('\n');
    return colorizeHtml(text, lang).then(function (html) {
        var lines = html.split('<br/>');
        if (lines.length && lines[lines.length - 1] === '') lines.pop();
        if (lines.length !== spans.length) return;
        spans.forEach(function (s, i) { s.innerHTML = lines[i]; });
    });
}

/** {@code root} 안의 SQL·JSON 값({@code [data-code-lang]})에 문법 강조를 입힌다. 못 하면 글자 그대로 남는다. */
function colorizeDiffCode(root) {
    var nodes = root.querySelectorAll('[data-code-lang]');
    if (!nodes.length) return;
    nodes.forEach(function (node) {
        var lang = node.getAttribute('data-code-lang');
        if (node.classList.contains('diff__line-diff')) colorizeLineDiff(node, lang).catch(function () {});
        else colorizeCode(node, node.textContent, lang);
    });
}

// ===== Shared diff rendering =====

/**
 * 변경 뒤 version 의 Semantic Table 목록 — 항목 이름을 탐색기 링크로 만들 때만 읽는다. 못 읽으면 null 이고
 * 그 항목들은 글자로 남는다(diff 를 보는 일이 링크 때문에 막히지 않는다).
 * 앱의 읽기 도구는 연결이 선 Version 만 읽는다 — 변경 뒤 version 이 그것이 아니면 읽지 않고 null(Expression·Join 만 링크가 선다).
 */
function loadTargetIndex(result, versionId) {
    var entries = (result && result.entries) || [];
    if (versionId == null || !entries.some(needsTargetIndex)) return Promise.resolve(null);
    if (String(currentBranch().versionId) !== String(versionId)) return Promise.resolve(null);
    return SemanticLayerAPI.getSemanticTables().then(function (models) {
        return { models: models || [] };
    }).catch(function () { return null; });
}

/**
 * @param opts.selectable   true 면 부분 머지용 체크박스를 그린다
 * @param opts.conflictKeys {@code "category:name"} 형식의 키 집합 — 이 형식이 어긋나면 조용히 안 걸린다
 * @param opts.discardable  true 면 항목별 "이 변경 되돌리기" 버튼을 그린다
 * @param opts.target       loadTargetIndex 의 답 — 항목 이름을 그 항목의 탐색기 page 로 잇는다
 */
function renderDiff(result, opts) {
    var selectable = !!opts.selectable;
    if (!result || !result.entries || result.entries.length === 0) {
        return SG.empty(I18n.t('sl_version.diff.noChanges'));
    }

    var html = '';
    var s = result.summary || {};
    html += '<div class="diff__summary">';
    if (selectable) {
        html += '<label class="diff__select-all">' +
            '<input type="checkbox" class="diff__select-all-checkbox" checked> ' +
            '<span class="diff__select-count"></span></label>';
    }
    if (s.added) html += '<span class="pill pill--green">' + I18n.t('sl_version.diff.added', s.added) + '</span>';
    if (s.modified) html += '<span class="pill pill--amber">' + I18n.t('sl_version.diff.modified', s.modified) + '</span>';
    if (s.deleted) html += '<span class="pill pill--red">' + I18n.t('sl_version.diff.deleted', s.deleted) + '</span>';
    html += '</div>';

    var groups = {};
    var order = CATEGORY_ORDER.slice();
    CATEGORY_ORDER.forEach(function (cat) { groups[cat] = []; });
    (result.entries || []).forEach(function (entry) {
        var cat = entry.category || 'column';
        if (!groups[cat]) { groups[cat] = []; order.push(cat); }
        groups[cat].push(entry);
    });

    // 바뀐 분류만 그룹으로 세운다 — 0건 그룹을 순서대로 끼우면 첫 변경까지 '변경 없음' 줄을 여럿 지나야 한다.
    // 0건 분류는 맨 아래 한 줄로 모아, 어느 분류를 보았는지는 남긴다.
    var unchanged = [];
    order.forEach(function (cat) {
        var entries = groups[cat];
        var count = entries.length;
        if (count === 0) {
            unchanged.push(categoryLabel(cat));
            return;
        }

        html += '<div class="diff__group diff__group--open">';
        html += '<div class="diff__group-header" data-diff-toggle>';
        if (selectable && !UNSELECTABLE[cat]) {
            html += '<input type="checkbox" class="diff__group-checkbox" data-category="' + SG.esc(cat) + '" checked style="margin-right:6px;">';
        }
        html += '<span class="diff__group-arrow">' + SG_ICONS.play + '</span>';
        html += '<span class="diff__group-title">' + SG.esc(categoryLabel(cat)) + '</span>';
        html += '<span class="diff__group-count">' + I18n.t(count > 1 ? 'sl_version.diff.changes' : 'sl_version.diff.change', count) + '</span>';
        html += '</div>';
        html += '<div class="diff__group-body">';
        entries.forEach(function (entry) {
            html += renderEntry(entry, opts);
        });
        html += '</div></div>';
    });
    if (unchanged.length > 0) {
        html += '<div class="diff__unchanged">' + SG.esc(I18n.t('sl_version.diff.unchangedGroups', unchanged.join(', '))) + '</div>';
    }

    return html;
}

function renderEntry(entry, opts) {
    var selectable = !!opts.selectable;
    var isConflict = !!(opts.conflictKeys && opts.conflictKeys.has(entry.entryKey || (entry.category + ':' + entry.name)));
    var status = (entry.status || 'modified').toLowerCase();
    var statusCls = 'diff__entry--' + status;
    var statusLabel = entry.status || 'MODIFIED';
    var statusPillColor = status === 'added' ? 'green' : (status === 'deleted' ? 'red' : 'amber');
    var entryKey = entry.entryKey || ((entry.category || '') + ':' + (entry.name || ''));
    var conflictCls = isConflict ? ' diff__entry--conflict' : '';
    var html = '<div class="diff__entry ' + statusCls + conflictCls + '">';
    html += '<div class="diff__entry-header">';
    if (selectable && UNSELECTABLE[entry.category]) {
        // 선택 부품(.diff__entry-checkbox)이 아니라서 전체 선택·건수·merge/PR 키 어느 쪽에도 잡히지 않는다.
        html += '<input type="checkbox" data-entry-locked disabled aria-label="' + SG.esc(I18n.t('sl_version.diff.notPromotable')) + '" style="margin-right:6px;">';
    } else if (selectable) {
        var checked = isConflict ? '' : ' checked';
        var disabled = isConflict ? ' disabled' : '';
        html += '<input type="checkbox" class="diff__entry-checkbox" data-entry-key="' + SG.esc(entryKey) + '"' + checked + disabled + ' style="margin-right:6px;">';
    }
    html += '<span class="diff__status-indicator"></span>';
    var isSetting = entry.category === 'setting';
    var nameText = SG.esc(isSetting ? settingLabel(entry.name) : (entry.name || ''));
    // 탐색기는 Branch 를 주소에 들지 않는다 — 링크는 version 줄에서 고른 Branch 에서 그 이름을 연다.
    var href = explorerHref(entry, opts.target);
    html += href
        ? '<a class="diff__entry-name diff__entry-name--link" href="' + SG.esc(href) + '" title="' + SG.esc(I18n.t('sl_version.diff.openInExplorer')) + '">' + nameText + '</a>'
        : '<span class="diff__entry-name">' + nameText + '</span>';
    if (entry.description || isSetting) {
        var desc = isSetting ? entry.name
            : entry.category === 'agent' ? agentKindLabel(entry.description) : entry.description;
        html += '<span class="diff__entry-desc">' + SG.esc(desc) + '</span>';
    }
    html += '<span class="pill pill--' + statusPillColor + ' pill--uppercase">' + SG.esc(statusLabel) + '</span>';
    if (UNSELECTABLE[entry.category]) {
        html += '<span class="diff__entry-desc">' + SG.esc(I18n.t('sl_version.diff.notPromotable')) + '</span>';
    }
    if (isConflict) {
        html += '<span class="diff__conflict-tag">' + I18n.t('sl_version.diff.conflictTag') + '</span>';
    }
    if (opts.discardable) {
        html += '<button type="button" class="button button--sm button--dark diff__entry-discard-btn" ' +
            'data-entry-key="' + SG.esc(entryKey) + '" ' +
            'style="margin-left:auto;flex-shrink:0;" title="' + I18n.t('sl_version.diff.discardTitle') + '">' + SG_ICONS.undo + '</button>';
    }
    html += '</div>';

    if (entry.changes && entry.changes.length > 0) {
        html += '<div class="diff__changes">';
        entry.changes.forEach(function (change) {
            html += '<div class="diff__change">';
            html += '<span class="diff__change-field">' + SG.esc(fieldLabel(entry.category, change.field)) + ':</span>';
            var lang = codeLanguage(entry.category, change.field, change.newValue != null ? change.newValue : change.oldValue);
            if (change.lineDiff && change.lineDiff.length > 0) {
                // Line-by-line diff 렌더
                html += '<div class="diff__line-diff"' + langAttr(lang) + '>';
                change.lineDiff.forEach(function (line) {
                    var kind = LINE_KINDS[line.type] || CONTEXT_LINE;
                    var text = line.type === 'SEPARATOR' ? SG.esc(line.text || '')
                        : '<span class="diff__line-text">' + SG.esc(line.text || '') + '</span>';
                    html += '<div class="diff__line ' + kind.modifier + '">' +
                        (kind.prefix ? '<span class="diff__line-prefix">' + kind.prefix + '</span>' : '') +
                        text + '</div>';
                });
                html += '</div>';
            } else {
                // Fallback: 단순 old/new block
                if (change.oldValue != null && change.oldValue !== '') {
                    html += '<pre class="code-preview code-preview--block code-preview--fill code-preview--diff-old"' + langAttr(lang) + '>' + SG.esc(change.oldValue) + '</pre>';
                }
                if (change.newValue != null && change.newValue !== '') {
                    html += '<pre class="code-preview code-preview--block code-preview--fill code-preview--diff-new"' + langAttr(lang) + '>' + SG.esc(change.newValue) + '</pre>';
                }
            }
            html += '</div>';
        });
        html += '</div>';
    }
    html += '</div>';
    return html;
}

function renderConflictBanner(conflicts) {
    if (!conflicts || conflicts.length === 0) return '';
    var html = '<div class="diff__conflict-banner">';
    html += '<div>';
    html += '<strong>' + I18n.t('sl_version.diff.conflicts', conflicts.length) + '</strong>';
    html += '<div class="diff__conflict-list">';
    conflicts.forEach(function (c) {
        html += '<div>' + SG.esc(categoryLabel(c.category)) + ': ' + SG.esc(c.name);
        if (c.conflictingFields && c.conflictingFields.length > 0) {
            var fields = c.conflictingFields.map(function (f) { return fieldLabel(c.category, f); });
            html += ' <span class="diff__conflict-detail">[' + SG.esc(fields.join(', ')) + ']</span>';
        }
        if (c.bothAdded) {
            html += ' <span class="diff__conflict-detail">— ' + I18n.t('sl_version.diff.bothAdded') + '</span>';
        }
        html += '</div>';
    });
    html += '</div></div>';
    html += '</div>';
    return html;
}

function bindCollapse(container) {
    // 항목 이름의 탐색기 링크는 앱 안 화면 이동이 받는다(core/screens.js) — web_quvi 처럼 페이지가 바뀌지 않으니 창을 닫는다.
    container.querySelectorAll('a.diff__entry-name--link').forEach(function (a) {
        a.addEventListener('click', function () { closeModal(a.closest('.modal')); });
    });
    container.querySelectorAll('[data-diff-toggle]').forEach(function (header) {
        header.addEventListener('click', function (e) {
            // checkbox 클릭 시 collapse 방지
            if (e.target.type === 'checkbox') return;
            var group = this.closest('.diff__group');
            if (group) group.classList.toggle('diff__group--open');
        });
    });
}

// ===== Checkbox helpers =====

function getSelectedEntryKeys(container) {
    var keys = [];
    container.querySelectorAll('.diff__entry-checkbox:checked').forEach(function (cb) {
        keys.push(cb.getAttribute('data-entry-key'));
    });
    return keys;
}

function getTotalEntryCount(container) {
    return container.querySelectorAll('.diff__entry-checkbox').length;
}

function updateSelectCount(container) {
    var selected = getSelectedEntryKeys(container).length;
    var total = getTotalEntryCount(container);
    var countEl = container.querySelector('.diff__select-count');
    if (countEl) {
        countEl.textContent = I18n.t('sl_version.diff.selectedCount', selected, total);
    }
    var selectAllCb = container.querySelector('.diff__select-all-checkbox');
    if (selectAllCb) {
        selectAllCb.checked = selected === total;
        selectAllCb.indeterminate = selected > 0 && selected < total;
    }
}

function updateGroupCheckbox(container, category) {
    var groupCb = container.querySelector('.diff__group-checkbox[data-category="' + category + '"]');
    if (!groupCb) return;
    var entryCbs = container.querySelectorAll('.diff__entry-checkbox[data-entry-key^="' + category + ':"]');
    var checked = 0;
    entryCbs.forEach(function (cb) { if (cb.checked) checked++; });
    groupCb.checked = checked === entryCbs.length;
    groupCb.indeterminate = checked > 0 && checked < entryCbs.length;
}

function bindCheckboxes(container) {
    // Select all
    var selectAllCb = container.querySelector('.diff__select-all-checkbox');
    if (selectAllCb) {
        selectAllCb.addEventListener('change', function () {
            var checked = this.checked;
            container.querySelectorAll('.diff__entry-checkbox:not(:disabled)').forEach(function (cb) {
                cb.checked = checked;
            });
            container.querySelectorAll('.diff__group-checkbox').forEach(function (cb) {
                cb.checked = checked;
            });
            updateSelectCount(container);
        });
    }

    // Group checkboxes
    container.querySelectorAll('.diff__group-checkbox').forEach(function (groupCb) {
        groupCb.addEventListener('change', function (e) {
            e.stopPropagation();
            var cat = this.getAttribute('data-category');
            var checked = this.checked;
            container.querySelectorAll('.diff__entry-checkbox[data-entry-key^="' + cat + ':"]:not(:disabled)').forEach(function (cb) {
                cb.checked = checked;
            });
            updateSelectCount(container);
        });
        // checkbox 클릭 시 collapse toggle 방지
        groupCb.addEventListener('click', function (e) { e.stopPropagation(); });
    });

    // Individual checkboxes
    container.querySelectorAll('.diff__entry-checkbox').forEach(function (cb) {
        cb.addEventListener('change', function () {
            var key = this.getAttribute('data-entry-key');
            var cat = key.split(':')[0];
            updateGroupCheckbox(container, cat);
            updateSelectCount(container);
        });
    });

    updateSelectCount(container);
}

// ===== Eval Case cascade section (merge-time) =====

/** @param preview {@code {deletes}} 또는 null — 비면 빈 문자열(섹션 자체를 안 그린다) */
function renderEvalCaseCascadeSection(preview) {
    if (!preview) return '';
    var affected = preview.affected || [];
    if (affected.length === 0) return '';

    // merge 는 Eval Case 를 지우지 않는다 — 지워지는 항목을 참조하는 Eval Case 를 알려 줄 뿐이다.
    // 그 Eval Case 가 merge 뒤에 실패하는 것이 곧 측정값이고, 고칠지는 사람이 Eval Case 화면에서 정한다.
    var html = '<div class="diff__sqltest-cascade" id="evalCaseCascadeSection">';
    html += '<div class="diff__sqltest-cascade-title">';
    html += I18n.t('sl_version.diff.evalCasesAffected');
    html += infoTipHtml(I18n.t('sl_version.diff.evalCasesNote'));
    html += '</div>';
    html += '<div class="diff__sqltest-deletes">';
    html += '<span class="pill pill--amber">' + I18n.t('sl_version.diff.affected', affected.length) + '</span>';
    html += '<ul class="diff__sqltest-list">';
    affected.forEach(function (d) {
        html += '<li>' + SG.esc(I18n.t('sl_version.diff.evalCaseMainNo', d.displayNo)) + ' ' + SG.esc(d.inputQuestion || '') +
            ' <span class="diff__sqltest-reason">— ' + SG.esc(d.reason || '') + '</span>' +
            (d.fixedInBranch
                ? ' <span class="status-badge status-badge--success">' + I18n.t('sl_version.diff.evalCaseFixedInBranch') + '</span>'
                : '') +
            '</li>';
    });
    html += '</ul></div>';
    html += '</div>';
    return html;
}

function debounce(fn, wait) {
    var t = null;
    return function () {
        var args = arguments;
        var ctx = this;
        if (t) clearTimeout(t);
        t = setTimeout(function () { fn.apply(ctx, args); }, wait);
    };
}

/** 한 사람의 판정 칩 — PR 창과 Version 목록의 "내 PR" 이 같이 쓴다. */
export function verdictBadge(v) {
    if (v === 'APPROVED') return '<span class="status-badge status-badge--success">' + I18n.t('sl_version.review.approved') + '</span>';
    if (v === 'DECLINED') return '<span class="status-badge status-badge--error">' + I18n.t('sl_version.review.declined') + '</span>';
    return '<span class="status-badge status-badge--warning">' + I18n.t('sl_version.review.changesRequested') + '</span>';
}

function closeModal(modal) {
    if (!modal) return;
    // 모달이 살아있는 동안 도는 것(polling 등)의 정리 훅. DOM 을 떼기만 하면 타이머가 계속 돈다.
    if (modal._onClose) {
        var cleanup = modal._onClose;
        modal._onClose = null;
        try { cleanup(); } catch (e) { /* 정리 실패가 닫기를 막지 않는다 */ }
    }
    if (modal._offEscape) modal._offEscape();
    if (modal.parentNode) modal.parentNode.removeChild(modal);
}

function bindClose(modal) {
    var close = function () { closeModal(modal); };
    modal.querySelectorAll('.diff-close-btn').forEach(function (btn) {
        btn.addEventListener('click', close);
    });
    closeOnBackdrop(modal, close);
    modal._offEscape = closeOnEscape(modal, close);
}

// ===== Pull Request ↔ Issue =====
// 닫는 연결(merge 되면 그 Issue 가 닫힌다)과 참조(가리키기만 한다)는 GitHub 의 closes·ref 와 같은 둘이다.

// 연결할 Issue 후보. 못 읽으면 null — 부른 쪽이 칸을 뺀다. 도구의 거절에는 HTTP 상태가 없어 Issue 를 못 읽는 역할(web_quvi 의 403)과
// 다른 실패를 가르지 않는다 — 둘 다 콘솔에 남기고 같은 길로 간다.
function loadIssueChoices(branchVersionId) {
    return SemanticLayerAPI.listIssueLinkChoices(branchVersionId).then(function (issues) {
        return (issues || []).map(function (i) {
            return { value: String(i.id), label: '#' + i.id + ' ' + i.title, voc: i.kind === 'VOC' };
        });
    }).catch(function (err) {
        console.warn('[BranchDiffModal] Issue list failed:', err);
        return null;
    });
}

// 신고 Issue 는 merge 로 닫히지 않는다(신고자에게 답하는 것은 사람이다) — 닫는 연결의 후보에서 뺀다.
function closableChoices(choices) {
    return choices.filter(function (c) { return !c.voc; });
}

function idList(csv) {
    return String(csv || '').split(',').map(function (v) { return v.trim(); }).filter(Boolean);
}

// 닫는 연결을 건다 — Issue 마다 카드 하나. 실패한 Issue 번호를 돌려준다. web_quvi 의 참조(ref) 연결은 없다: EditIssues 의 링크가
// 받지 않는다.
async function linkIssues(branchVersionId, closeIds) {
    var failed = [];
    for (var i = 0; i < closeIds.length; i++) {
        try {
            await SemanticLayerAPI.linkIssueToPullRequest(closeIds[i], branchVersionId);
        } catch (e) {
            failed.push('#' + closeIds[i] + ' ' + e.message);
        }
    }
    return failed;
}

function issueRelationPill(type) {
    var closes = type !== 'PULL_REQUEST_REF';
    return '<span class="pill pill--rounded ' + (closes ? 'pill--purple' : 'pill--neutral') + '">'
        + SG.esc(I18n.t(closes ? 'sl_version.issues.closes' : 'sl_version.issues.refs')) + '</span>';
}

// ===== BranchDiffModal — branch vs main (PR-style) =====

export const BranchDiffModal = {
    /**
     * @param onSuccess merge 뒤만이 아니라 PR 열기·되돌리기·decline 뒤에도 불린다(취소·실패에는 안 불린다).
     *                  merge 뒤에만 인자 {@code 'merged'} 가 실린다 — 작업 맥락을 main 으로 옮길지는 이것으로 가른다
     *                  (PR 이 열리거나 되돌려도 branch 는 살아 있고 맥락은 옮기지 않는다)
     * @param opts      {@code {isPR, prTitle, prDescription}} — PR 머지 모드
     */
    show: function (branchVersionId, branchName, onSuccess, opts) {
        var isPR = opts && opts.isPR;
        var prTitle = (opts && opts.prTitle) || '';
        var prDescription = (opts && opts.prDescription) || '';
        var prInfoHtml = '';
        if (isPR && (prTitle || prDescription)) {
            prInfoHtml = '<div class="diff__pr-info">';
            if (prTitle) prInfoHtml += '<div class="diff__pr-title">' + SG.esc(prTitle) + '</div>';
            if (prDescription) prInfoHtml += '<div class="diff__pr-description">' + SG.esc(prDescription) + '</div>';
            prInfoHtml += '</div>';
        }
        var modal = document.createElement('div');
        modal.className = 'modal modal--app';
        modal.innerHTML =
            '<div class="modal__container modal__container--diff">' +
                '<div class="modal__header">' +
                    '<h3 class="modal__title">' + SG.esc(branchName) + ' &rarr; main</h3>' +
                    '<button type="button" class="modal__close diff-close-btn">&times;</button>' +
                '</div>' +
                prInfoHtml +
                (isPR ? '<div id="prReviewPanel" class="diff__pr-review"></div>' : '') +
                (isPR ? '<div id="prIssuePanel" class="diff__pr-review"></div>' : '') +
                '<div id="branchDiffBody" class="modal__body diff__body">' +
                    Loading.html({ center: true }) +
                '</div>' +
                '<div class="modal__footer">' +
                    '<div class="modal__footer-right">' +
                        (isPR || !canEditSl() ? '' : '<button type="button" class="button button--primary button--sm branch-pr-btn" disabled title="' + I18n.t('sl_version.diff.createPr') + '">' + SG_ICONS.pullRequest + ' ' + I18n.t('sl_version.diff.createPr') + '</button>') +
                        // branch 에서는 바로 들일 수 있는 사람(자기 변경을 들이는 Maintainer)에게만 보인다 — 서버가 PR 을 열고 곧장 merge 한다.
                        (isPR ? '<button type="button" class="button button--primary button--sm branch-merge-btn" disabled title="' + I18n.t('sl_version.diff.mergeToMain') + '">' + SG_ICONS.merge + '</button>'
                              : '<button type="button" class="button button--primary button--sm branch-merge-btn" disabled style="display:none" title="' + I18n.t('sl_version.diff.mergeToMain') + '">' + SG_ICONS.merge + ' ' + I18n.t('sl_version.diff.mergeToMain') + '</button>') +
                    '</div>' +
                '</div>' +
            '</div>';

        document.body.appendChild(modal);
        bindClose(modal);

        var body = modal.querySelector('#branchDiffBody');
        var prBtn = modal.querySelector('.branch-pr-btn');
        var mergeBtn = modal.querySelector('.branch-merge-btn');

        // main 에 올릴 수 있는 항목 수. diff 를 읽는 중이거나 읽지 못했으면 null 이다.
        var totalEntries = null;
        // merge 를 켤 수 있는가 — 서버의 review-status 답(canMerge)이다. diff 를 다 읽은 뒤에도 이것이 거짓이면 꺼 둔다.
        var mergeAllowed = false;
        var mergeBlockers = [];
        var merging = false;

        // diff 와 검토 상태는 순서 없이 도착한다 — 두 단추는 늘 둘을 함께 보고 여기서만 켜고 끈다.
        function syncButtons() {
            var nothing = totalEntries === 0 ? I18n.t('sl_version.diff.nothingForMain') : '';
            if (prBtn) {
                prBtn.disabled = !totalEntries;
                prBtn.title = nothing || I18n.t('sl_version.diff.createPr');
            }
            // merge 가 도는 동안의 단추는 Loading 이 쥔다.
            if (!mergeBtn || merging) return;
            mergeBtn.disabled = !totalEntries || !mergeAllowed;
            mergeBtn.title = nothing || mergeBlockers.join(' / ') || I18n.t('sl_version.diff.mergeToMain');
        }

        /**
         * 승인 칸 — 누가 무엇을 판정했나, 무엇이 남았나. merge 버튼은 서버가 merge 할 수 있다고 답할 때만 켠다:
         * 버튼만 켜 두면 눌러 봐야 왜 안 되는지 알게 되고, 그 사이 승인자는 자기 승인이 모자라는지 모른다.
         */
        function loadReview() {
            var panel = modal.querySelector('#prReviewPanel');
            if (!panel) {
                // branch — 바로 들일 수 없는 사람에게는 단추를 내보이지 않는다. 그 사람의 길은 PR 이다.
                SemanticLayerAPI.getReviewStatus(branchVersionId).then(function (st) {
                    mergeAllowed = !!st.canMerge;
                    if (mergeAllowed) mergeBtn.style.display = '';
                    syncButtons();
                }).catch(function () { /* 단추를 안 보이면 PR 길이 그대로 남는다 */ });
                return;
            }
            SemanticLayerAPI.getReviewStatus(branchVersionId).then(function (st) {
                mergeAllowed = !!st.canMerge;
                mergeBlockers = mergeAllowed ? [] : (st.blockers || []);
                syncButtons();
                var verdictPill = verdictBadge;
                var html = '<div class="diff__pr-review-head">' +
                    '<b>' + I18n.t('sl_version.review.title') + '</b> ' +
                    '<span class="status-badge ' + (st.blockers && st.blockers.length ? 'status-badge--warning' : 'status-badge--success') + '">' +
                        (st.requiredApprovals === 0 ? I18n.t('sl_version.review.selfMerge')
                            : I18n.t('sl_version.review.approvals', st.approvals, st.requiredApprovals)) + '</span>' +
                    ' <span class="diff__pr-review-proposers">' + I18n.t('sl_version.review.proposers', whoList(st.names, st.proposers)) + '</span>' +
                    '</div>';
                (st.ownerRequirements || []).forEach(function (o) {
                    // database·schema 가 적힌 오너는 그 테이블 것이다 — 다른 schema 의 같은 이름 테이블과 가른다.
                    var table = [o.dbName, o.schemaName, o.tableName].filter(Boolean).join('.');
                    html += '<div class="diff__pr-review-row">' +
                        '<span class="status-badge ' + (o.satisfied ? 'status-badge--success' : 'status-badge--neutral') + '">' + I18n.t('sl_version.review.owner') + '</span> ' +
                        SG.esc(table) + ' — ' + whoList(st.names, o.owners) + '</div>';
                });
                (st.reviews || []).forEach(function (r) {
                    html += '<div class="diff__pr-review-row">' + verdictPill(r.verdict) + ' ' + personNameHtml(r.reviewerId, st.names && st.names[r.reviewerId]) +
                        (r.comment ? ' — ' + SG.esc(r.comment) : '') +
                        (r.lapsed ? ' <span class="diff__pr-review-lapsed">' + SG.esc(r.lapsed) + '</span>' : '') + '</div>';
                });
                if (st.blockers && st.blockers.length) {
                    html += '<div class="alert alert--warning alert--compact"><div class="alert__content"><div class="alert__message">' +
                        SG.esc(st.blockers.join(' / ')) + '</div></div></div>';
                }
                if (st.canReview || st.canDecline) {
                    html += '<div class="diff__pr-review-actions">' +
                        (st.canReview
                            ? '<button type="button" class="button button--primary button--sm" data-review="APPROVED">' + I18n.t('sl_version.review.approve') + '</button> ' +
                              '<button type="button" class="button button--dark button--sm" data-review="CHANGES_REQUESTED">' + I18n.t('sl_version.review.requestChanges') + '</button> '
                            : '') +
                        // 남의 PR 을 들이지 않고 끝내는 길 — Maintainer 에게만 서버가 canDecline 을 준다.
                        (st.canDecline
                            ? '<button type="button" class="button button--dark button--sm pr-decline-btn">' + I18n.t('sl_version.review.decline') + '</button>'
                            : '') +
                        '</div>';
                }
                panel.innerHTML = html;
                panel.querySelectorAll('[data-review]').forEach(function (btn) {
                    btn.addEventListener('click', function () { submitReview(btn.getAttribute('data-review')); });
                });
                var declineBtn = panel.querySelector('.pr-decline-btn');
                if (declineBtn) declineBtn.addEventListener('click', submitDecline);
            }).catch(function (err) {
                panel.innerHTML = '<div class="alert alert--error alert--compact"><div class="alert__content"><div class="alert__message">' +
                    SG.esc(I18n.t('sl_version.review.loadFailed', err.message)) + '</div></div></div>';
            });
        }

        /**
         * 연결된 Issue 칸 — 이 Pull Request 를 닫는 연결 또는 참조로 가리키는 Issue. Issue 를 못 읽는 역할이면 칸이 서지 않는다.
         * 연결·해제는 Issue 화면의 것과 같은 서버 경로다.
         */
        function loadIssues() {
            var panel = modal.querySelector('#prIssuePanel');
            if (!panel) return;
            SemanticLayerAPI.listLinkedIssues(branchVersionId).then(function (issues) {
                var html = '<div class="diff__pr-review-head"><b>' + SG.esc(I18n.t('sl_version.issues.title')) + '</b>' +
                    (canEditSl() ? ' <button type="button" class="button button--dark button--xs" data-issue-add>'
                        + SG.esc(I18n.t('sl_version.issues.add')) + '</button>' : '') +
                    '</div>';
                (issues || []).forEach(function (i) {
                    var link = (i.links || []).filter(function (l) {
                        return String(l.refId) === String(branchVersionId)
                            && (l.type === 'BRANCH' || l.type === 'PULL_REQUEST' || l.type === 'PULL_REQUEST_REF');
                    });
                    // Branch 와 그 Pull Request 를 둘 다 닫는 연결로 가리키면 둘이다 — 해제는 둘 다 한다.
                    var type = link.some(function (l) { return l.type === 'PULL_REQUEST_REF'; }) ? 'PULL_REQUEST_REF' : 'PULL_REQUEST';
                    html += '<div class="diff__pr-review-row">' + issueRelationPill(type) + ' ' +
                        // Issue 화면은 앱 밖이다 — 번호와 제목을 글로 둔다.
                        '<span>#' + SG.esc(i.id) + ' ' + SG.esc(i.title) + '</span>' +
                        (i.state === 'CLOSED' ? ' <span class="status-badge status-badge--neutral">' + SG.esc(I18n.t('sl_version.issues.closed')) + '</span>' : '') +
                        (canEditSl() ? ' <button type="button" class="button button--ghost button--xs" data-issue-unlink="' + SG.esc(i.id) + '"'
                            + ' data-link-ids="' + SG.esc(link.map(function (l) { return l.id; }).join(',')) + '"'
                            + ' title="' + SG.esc(I18n.t('sl_version.issues.remove')) + '" aria-label="' + SG.esc(I18n.t('sl_version.issues.remove')) + '">&times;</button>' : '') +
                        '</div>';
                });
                if (!issues || !issues.length) {
                    html += '<div class="diff__pr-review-row diff__pr-review-proposers">' + SG.esc(I18n.t('sl_version.issues.none')) + '</div>';
                }
                panel.innerHTML = html;
                var addBtn = panel.querySelector('[data-issue-add]');
                if (addBtn) addBtn.addEventListener('click', addIssue);
                panel.querySelectorAll('[data-issue-unlink]').forEach(function (btn) {
                    btn.addEventListener('click', function () {
                        unlinkIssue(btn.getAttribute('data-issue-unlink'), idList(btn.getAttribute('data-link-ids')));
                    });
                });
            }).catch(function (err) {
                panel.innerHTML = '<div class="alert alert--error alert--compact"><div class="alert__content"><div class="alert__message">' +
                    SG.esc(I18n.t('sl_version.issues.loadFailed', err.message)) + '</div></div></div>';
            });
        }

        async function addIssue() {
            var choices = await loadIssueChoices(branchVersionId);
            if (!choices || !closableChoices(choices).length) {
                SemanticUtils.showAlert(I18n.t('sl_version.issues.noOpen'), 'warning');
                return;
            }
            SlModal.show({
                title: I18n.t('sl_version.issues.add'),
                fields: [
                    { name: 'closes', label: I18n.t('sl_version.issues.closesField'), type: 'selectlist', value: '',
                        options: closableChoices(choices), addLabel: I18n.t('sl_version.issues.addRow') }
                ],
                onSave: async function (data) {
                    var closeIds = idList(data.closes);
                    if (!closeIds.length) throw new Error(I18n.t('sl_version.issues.pickOne'));
                    var failed = await linkIssues(branchVersionId, closeIds);
                    loadIssues();
                    if (failed.length) throw new Error(I18n.t('sl_version.issues.linkFailed', failed.join(' / ')));
                }
            });
        }

        async function unlinkIssue(issueId, linkIds) {
            var ok = await ConfirmDialog.show(I18n.t('sl_version.issues.removeConfirm', '#' + issueId));
            if (!ok) return;
            try {
                await SemanticLayerAPI.unlinkIssue(issueId, linkIds);
            } catch (e) {
                SemanticUtils.showAlert(e.message, 'error');
            }
            loadIssues();
        }

        // 판정의 comment 는 폼으로 받는다 — 변경 요청은 이유가 비면 저장하지 않는다(모달이 열린 채 알린다).
        function submitReview(verdict) {
            var approve = verdict === 'APPROVED';
            SlModal.show({
                title: I18n.t(approve ? 'sl_version.review.approve' : 'sl_version.review.requestChanges'),
                fields: [{ name: 'comment', type: 'textarea', value: '',
                    label: I18n.t(approve ? 'sl_version.review.approveComment' : 'sl_version.review.changesComment') }],
                onSave: async function (data) {
                    var comment = (data.comment || '').trim();
                    if (!approve && comment === '') throw new Error(I18n.t('sl_version.review.reasonRequired'));
                    await SemanticLayerAPI.reviewPullRequest(branchVersionId, verdict, comment);
                    SemanticUtils.showAlert(I18n.t(approve ? 'sl_version.review.approvedDone' : 'sl_version.review.changesDone'), 'success');
                    loadReview();
                }
            });
        }

        // 이유가 비면 닫지 않는다 — 제안자가 왜 들지 않았는지 읽는 것은 이것뿐이다.
        function submitDecline() {
            SlModal.show({
                title: I18n.t('sl_version.review.decline'),
                fields: [{ name: 'reason', type: 'textarea', value: '', label: I18n.t('sl_version.review.declineReason') }],
                onSave: async function (data) {
                    var reason = (data.reason || '').trim();
                    if (reason === '') throw new Error(I18n.t('sl_version.review.declineReasonRequired'));
                    await SemanticLayerAPI.declinePullRequest(branchVersionId, reason);
                    SemanticUtils.showAlert(I18n.t('sl_version.review.declinedDone'), 'success');
                    closeModal(modal);
                    if (onSuccess) onSuccess();
                }
            });
        }

        function updateEvalCaseSection(preview) {
            var existing = body.querySelector('#evalCaseCascadeSection');
            if (existing) existing.remove();
            var html = renderEvalCaseCascadeSection(preview);
            if (html) body.insertAdjacentHTML('beforeend', html);
        }

        // 가장 나중에 물은 미리보기만 칸을 그린다 — debounce 는 요청 간격만 벌릴 뿐, 앞 선택의 늦은 응답이
        // 지금 선택의 칸을 덮으면 merge 버튼 옆 목록이 실제로 보낼 선택과 다른 것을 말한다.
        var previewSeq = 0;
        var refetchPreview = debounce(function () {
            var seq = ++previewSeq;
            var selectedKeys = getSelectedEntryKeys(body);
            if (selectedKeys.length === 0) {
                updateEvalCaseSection(null);
                return;
            }
            SemanticLayerAPI.previewEvalCaseCascade(branchVersionId, selectedKeys)
                .then(function (preview) {
                    if (seq === previewSeq) updateEvalCaseSection(preview);
                })
                .catch(function () {
                    // 실패하면 앞 선택의 목록을 남기지 않고 칸을 거둔다 — merge 는 여전히 가능하다.
                    if (seq === previewSeq) updateEvalCaseSection(null);
                });
        }, 300);

        // Load conflicts + diff. discard 후에도 다시 호출해 diff 를 갱신한다.
        function loadDiff() {
            // 다시 읽은 diff 는 제 미리보기를 싣고 온다 — 그 전에 물은 미리보기는 버린다.
            previewSeq++;
            totalEntries = null;
            syncButtons();
            SemanticLayerAPI.checkConflicts(branchVersionId).then(function (result) {
                return loadTargetIndex(result.branchDiff, branchVersionId).then(function (target) { return [result, target]; });
            }).then(function (loaded) {
                var result = loaded[0], target = loaded[1];
                var html = '';
                var conflictKeys = new Set();

                if (result.hasConflicts) {
                    html += renderConflictBanner(result.conflicts);
                    (result.conflicts || []).forEach(function (c) {
                        conflictKeys.add(c.entryKey || (c.category + ':' + c.name));
                    });
                }

                // 고를 수 없는 category 는 센 모수에서 뺀다 — 전부 골라도 "일부 선택" 으로 갈리지 않게.
                totalEntries = (result.branchDiff && result.branchDiff.entries)
                    ? result.branchDiff.entries.filter(function (e) { return !UNSELECTABLE[e.category]; }).length : 0;
                // PR 이 열린 branch 는 freeze — 되돌리기도 편집이므로 버튼을 내보내지 않는다
                html += renderDiff(result.branchDiff, {
                    selectable: true, conflictKeys: conflictKeys, discardable: !isPR && canEditSl(), target: target
                });
                html += renderEvalCaseCascadeSection(result.evalCaseCascadePreview);
                body.innerHTML = html;
                bindCollapse(body);
                colorizeDiffCode(body);
                bindCheckboxes(body);
                bindDiscardButtons();

                // Checkbox 토글 시 cascade preview 재계산 (선택된 subset 기준)
                body.querySelectorAll('.diff__entry-checkbox, .diff__group-checkbox, .diff__select-all-checkbox').forEach(function (cb) {
                    cb.addEventListener('change', refetchPreview);
                });

                syncButtons();
            }).catch(function (err) {
                totalEntries = null;
                syncButtons();
                body.innerHTML = Loading.failHtml(err.message, { center: true });
            });
        }

        /**
         * 항목 단위 되돌리기 — 그 변경만 branch 에서 base 값으로 복원한다 (merge 아님, commit 생성 없음).
         * expr 수정처럼 diff 가 DELETED+ADDED 두 항목으로 분해되는 경우는 각각 되돌리면 된다.
         */
        function bindDiscardButtons() {
            body.querySelectorAll('.diff__entry-discard-btn').forEach(function (btn) {
                btn.addEventListener('click', async function (e) {
                    e.stopPropagation();
                    var key = this.getAttribute('data-entry-key');
                    // 표시용 이름은 렌더된 텍스트에서 읽는다 (expr 본문에 따옴표가 있어도 안전).
                    // expression/join 은 name 이 expr 본문이라 길다 — 확인창에서만 줄인다.
                    var nameEl = this.parentNode.querySelector('.diff__entry-name');
                    var name = (nameEl ? nameEl.textContent : key) || key;
                    if (name.length > 80) name = name.slice(0, 80) + '…';
                    var ok = await ConfirmDialog.show(
                        I18n.t('sl_version.diff.discardConfirm', name),
                        { danger: true, confirmLabel: I18n.t('sl_version.diff.discard') });
                    if (!ok) return;
                    Loading.button(btn, true);
                    SemanticLayerAPI.discardBranchChanges(branchVersionId, [key]).then(function (r) {
                        // 서버가 준 수를 그대로 쓴다 — 의존 확장 때문에 1보다 클 수 있고, 0 은
                        // "아무것도 안 됐다"는 뜻이라 성공으로 덮으면 반쪽 적용이 그대로 묻힌다.
                        var n = (r && typeof r.discarded === 'number') ? r.discarded : null;
                        if (n === 0) {
                            SemanticUtils.showAlert(I18n.t('sl_version.diff.nothingDiscarded'), 'warning');
                        } else {
                            SemanticUtils.showAlert(n === null ? I18n.t('sl_version.diff.discarded') : I18n.t('sl_version.diff.discardedCount', n), 'success');
                        }
                        loadDiff();
                        if (onSuccess) onSuccess();
                    }).catch(function (err) {
                        Loading.button(btn, false);
                        SemanticUtils.showAlert(I18n.t('sl_version.diff.discardFailed', err.message), 'error');
                    });
                });
            });
        }

        loadDiff();
        loadReview();
        loadIssues();

        // Create PR handler (branch mode only)
        if (prBtn) {
            prBtn.addEventListener('click', async function () {
                var selectedKeys = getSelectedEntryKeys(body);
                if (selectedKeys.length === 0) {
                    SemanticUtils.showAlert(I18n.t('sl_version.diff.selectForPr'), 'warning');
                    return;
                }
                // 연결할 Issue 칸 — Issue 를 못 읽는 역할이면 칸 없이 연다.
                var choices = await loadIssueChoices(branchVersionId);
                var fields = [
                    // 제목 기본값은 branch 이름 — 대개 그대로 두므로 pill 과 같으면 history 에서 한 번만 보인다.
                    { name: 'title', label: I18n.t('sl_version.diff.prTitle'), value: branchName },
                    { name: 'description', label: I18n.t('sl_version.diff.prDescription'), type: 'textarea', value: '' }
                ];
                if (choices && closableChoices(choices).length) {
                    fields.push(
                        { name: 'closes', label: I18n.t('sl_version.issues.closesField'), type: 'selectlist', value: '',
                            options: closableChoices(choices), addLabel: I18n.t('sl_version.issues.addRow') });
                }
                SlModal.show({
                    title: I18n.t('sl_version.diff.createPr'),
                    fields: fields,
                    onSave: async function (data) {
                        var title = (data.title || '').trim();
                        if (!title) throw new Error(I18n.t('sl_version.diff.prTitleRequired'));
                        await SemanticLayerAPI.openPullRequest(branchVersionId, title, data.description || '', selectedKeys);
                        closeModal(modal);
                        // Pull Request 는 이미 열렸다 — 연결이 실패해도 되돌리지 않고, Pull Request 화면에서 다시 잇도록 알린다.
                        var failed = await linkIssues(branchVersionId, idList(data.closes));
                        if (failed.length) {
                            SemanticUtils.showAlert(I18n.t('sl_version.diff.prIssueLinkFailed', failed.join(' / ')), 'warning');
                        } else {
                            SemanticUtils.showAlert(I18n.t('sl_version.diff.prCreated'), 'success');
                        }
                        if (onSuccess) onSuccess();
                    }
                });
            });
        }

        // Merge handler
        if (mergeBtn) mergeBtn.addEventListener('click', async function () {
            var selectedKeys = getSelectedEntryKeys(body);
            if (selectedKeys.length === 0) {
                SemanticUtils.showAlert(I18n.t('sl_version.diff.selectOne'), 'warning');
                return;
            }

            merging = true;
            Loading.button(mergeBtn, true);
            // merge 가 도는 사이 항목을 되돌리면 diff 를 다시 읽는다 — 결과 문장은 누른 때의 수로 말한다.
            var total = totalEntries;
            var isFullMerge = selectedKeys.length >= total;
            var mergePromise;

            if (!isPR) {
                mergePromise = isFullMerge
                    ? SemanticLayerAPI.mergeBranch(branchVersionId)
                    : SemanticLayerAPI.partialMergeBranch(branchVersionId, selectedKeys);
            } else if (isFullMerge) {
                mergePromise = SemanticLayerAPI.mergePullRequest(branchVersionId);
            } else {
                // 부분 선택 → 승인된 선택의 부분집합만 반영
                mergePromise = SemanticLayerAPI.partialMergePullRequest(branchVersionId, selectedKeys);
            }

            mergePromise.then(function () {
                var msg = isFullMerge
                    ? I18n.t('sl_version.diff.merged')
                    : I18n.t('sl_version.diff.mergedPartial', selectedKeys.length, total);
                SemanticUtils.showAlert(msg, 'success');
                if (onSuccess) onSuccess('merged');
                // merge 가 도는 사이 이미 닫혔으면 그대로 둔다. 새 main 의 Retrieval 가중치는 서버가 다시 재고 스스로 적용한다 —
                // 이 창이 기다릴 것이 없다.
                if (modal.parentNode) closeModal(modal);
            }).catch(function (err) {
                merging = false;
                Loading.button(mergeBtn, false);
                syncButtons();
                SemanticUtils.showAlert(I18n.t('sl_version.diff.mergeFailed', err.message), 'error');
            });
        });
    }
};

// ===== CommitDiffModal — main commit history (read-only) =====

export const CommitDiffModal = {
    /**
     * read-only 조회 — {@code from} 이 옛 main, {@code to} 가 새 main 이다(순서를 바꾸면 diff 가 뒤집힌다).
     * {@code introHtml} 은 diff 위에 서는 호출자의 안내다(스크롤하지 않는다) — 호출자가 이스케이프를 책임진다.
     */
    show: function (fromVersionId, toVersionId, label, introHtml) {
        renderVersionDiff(openCommitDiff(label, introHtml), fromVersionId, toVersionId);
    },
    /** 부른 화면이 이미 읽은 diff 를 그대로 그린다 — 덜어 낸 항목이 있는 diff 를 version 으로 다시 읽으면 덜어 낸 것이 보인다. */
    showResult: function (result, toVersionId, label, introHtml) {
        renderDiffResult(openCommitDiff(label, introHtml), Promise.resolve(result), toVersionId);
    }
};

/** 창을 세우고 diff 를 그릴 body 를 준다. */
function openCommitDiff(label, introHtml) {
    var modal = document.createElement('div');
    modal.className = 'modal modal--app';
    modal.innerHTML =
        '<div class="modal__container modal__container--diff">' +
            '<div class="modal__header">' +
                '<h3 class="modal__title">' + SG.esc(label || I18n.t('sl_version.panel.commitDiff')) + '</h3>' +
                '<button type="button" class="modal__close diff-close-btn">&times;</button>' +
            '</div>' +
            (introHtml ? '<div class="diff__intro">' + introHtml + '</div>' : '') +
            '<div id="commitDiffBody" class="modal__body diff__body">' +
                Loading.html({ center: true }) +
            '</div>' +
        '</div>';

    document.body.appendChild(modal);
    bindClose(modal);

    return modal.querySelector('#commitDiffBody');
}

/** read-only diff 를 body 에 그린다. 그리는 데 성공했을 때만 resolve 한다. */
function renderVersionDiff(body, fromVersionId, toVersionId) {
    return renderDiffResult(body, SemanticLayerAPI.diffVersions(fromVersionId, toVersionId), toVersionId);
}

function renderDiffResult(body, reading, toVersionId) {
    return reading.then(function (result) {
        return loadTargetIndex(result, toVersionId).then(function (target) { return [result, target]; });
    }).then(function (loaded) {
        body.innerHTML = renderDiff(loaded[0], { target: loaded[1] });
        bindCollapse(body);
        colorizeDiffCode(body);
    }, function (err) {
        body.innerHTML = Loading.failHtml(err.message, { center: true });
        throw err;
    });
}

// ===== RebasePreviewModal — rebase 로 main 에서 넘어올 변경을 먼저 보이고 실행한다 =====

export const RebasePreviewModal = {
    /**
     * @param branch    {@code {versionId, branchName, sourceVersionId}} — Branch 목록 행 그대로
     * @param onSuccess rebase 가 끝났을 때만 불린다
     */
    show: function (branch, mainVersionId, onSuccess) {
        var branchVersionId = branch.versionId;
        var name = branch.branchName || ('#' + branchVersionId);
        var modal = document.createElement('div');
        modal.className = 'modal modal--app';
        modal.innerHTML =
            '<div class="modal__container modal__container--diff">' +
                '<div class="modal__header">' +
                    '<div class="info-tip-head"><h3 class="modal__title">' + SG.esc(I18n.t('sl_version.diff.rebasePreviewTitle', name)) + '</h3>' +
                        infoTipHtml(I18n.t('sl_version.diff.rebasePreviewIntro')) + '</div>' +
                    '<button type="button" class="modal__close diff-close-btn">&times;</button>' +
                '</div>' +
                '<div class="modal__body diff__body">' +
                    '<div class="rpm-diff">' + Loading.html({ center: true }) + '</div>' +
                '</div>' +
                '<div class="modal__footer">' +
                    '<div class="modal__footer-right">' +
                        '<button type="button" class="button button--dark button--sm rpm-cancel-btn" title="' + I18n.t('semantic_layer.common.cancel') + '">' + SG_ICONS.x + '</button>' +
                        '<button type="button" class="button button--primary button--sm rpm-apply-btn" title="' + I18n.t('sl_version.diff.applyRebase') + '" disabled>' + SG_ICONS.rebase + ' ' + I18n.t('sl_version.diff.applyRebase') + '</button>' +
                    '</div>' +
                '</div>' +
            '</div>';

        document.body.appendChild(modal);
        bindClose(modal);
        modal.querySelector('.rpm-cancel-btn').addEventListener('click', function () { closeModal(modal); });

        var applyBtn = modal.querySelector('.rpm-apply-btn');
        var diffEl = modal.querySelector('.rpm-diff');
        // 무엇이 넘어오는지 보인 뒤에만 실행할 수 있다 — diff 를 못 읽었으면 단추는 계속 잠긴다.
        renderVersionDiff(diffEl, branch.sourceVersionId, mainVersionId)
            .then(function () { applyBtn.disabled = false; }, function () { /* 본문에 실패를 그렸다 */ });

        applyBtn.addEventListener('click', function () {
            Loading.button(applyBtn, true);
            SemanticLayerAPI.rebaseBranch(branchVersionId).then(function (result) {
                if (result && result.status === 'applied') {
                    closeModal(modal);
                    SemanticUtils.showAlert(I18n.t('sl_version.panel.rebased'), 'success');
                    onSuccess();
                } else if (result && result.status === 'needs_resolution') {
                    // 충돌은 읽기만 보인다. 같은 rebase 를 다시 보내도 같은 충돌이 오므로 단추는 잠근다.
                    Loading.button(applyBtn, false);
                    applyBtn.disabled = true;
                    diffEl.insertAdjacentHTML('beforebegin', renderConflictBanner(result.conflicts));
                } else {
                    Loading.button(applyBtn, false);
                    SemanticUtils.showAlert(I18n.t('sl_version.panel.unexpected'), 'error');
                }
            }).catch(function (err) {
                Loading.button(applyBtn, false);
                SemanticUtils.showAlert(I18n.t('sl_version.panel.rebaseFailed', err.message), 'error');
            });
        });
    }
};
