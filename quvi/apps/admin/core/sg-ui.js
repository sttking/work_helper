/**
 * SG — Semantic Layer shared UI utilities. web_quvi semantic-layer/core/sg-ui.js 의 사본.
 * Eliminates duplication across section renderers.
 * Depends on: dom-utils.js, sg-icons.js, utils.js
 */
import { SG_ICONS } from './sg-icons.js';

function dataAttrs(data) {
    if (!data) return '';
    var s = '';
    for (var k in data) {
        if (data.hasOwnProperty(k)) s += ' data-' + k + '="' + data[k] + '"';
    }
    return s;
}

export const SG = {
    esc: function (str) { return DOMUtils.escapeHtml(str); },

    empty: function (msg) {
        return '<div class="sg__empty">' + DOMUtils.escapeHtml(msg || I18n.t('semantic_layer.common.noData')) + '</div>';
    },

    /**
     * 화면의 [[이름]] 인용에 가리키는 종류의 색을 칠한다 — 이름이 Join 이면 cite--join, Expression 이면 cite--expr.
     * 두 섹션이 따로 그려지므로 렌더가 끝날 때마다 화면 전체를 다시 훑는다(이름이 없는 인용은 기본색).
     */
    paintCites: function () {
        var kinds = {};
        document.querySelectorAll('tr[data-name][data-kind]').forEach(function (row) {
            kinds[row.getAttribute('data-name')] = row.getAttribute('data-kind');
        });
        document.querySelectorAll('.cite[data-cite]').forEach(function (c) {
            var kind = kinds[c.getAttribute('data-cite')];
            c.classList.toggle('cite--join', kind === 'join');
            c.classList.toggle('cite--expr', kind === 'expression');
        });
    },

    /**
     * Build edit + delete icon button pair (inner HTML only, no wrapper).
     * Use when buttons need to live inside an arbitrary container (e.g. floated
     * overlay span inside a SQL highlight block).
     */
    actionButtons: function (editCls, editData, delCls, delData) {
        var html = '<button class="button button--dark button--xs ' + editCls + '"' + dataAttrs(editData) + ' title="' + I18n.t('semantic_layer.common.edit') + '">' + SG_ICONS.edit + '</button> ';
        html += '<button class="button button--dark button--xs ' + delCls + '"' + dataAttrs(delData) + ' title="' + I18n.t('semantic_layer.common.delete') + '">' + SG_ICONS.trash + '</button>';
        return html;
    },

    /**
     * Build action-column <td> with edit + delete icon buttons.
     * @param {string} editCls  CSS class for edit button
     * @param {Object} editData data-* attributes {key: val}
     * @param {string} delCls   CSS class for delete button
     * @param {Object} delData  data-* attributes {key: val}
     */
    actionTd: function (editCls, editData, delCls, delData) {
        return '<td class="sg__actions">' + this.actionButtons(editCls, editData, delCls, delData) + '</td>';
    },

    /** Build an "Add" icon button with tooltip */
    addBtn: function (cls, title, data) {
        return '<button class="button button--sm button--dark-primary ' + cls + '"' +
            dataAttrs(data) + ' title="' + (title || I18n.t('semantic_layer.common.add')) + '">' + SG_ICONS.plus + '</button>';
    },

    /** Wrap buttons in section toolbar div */
    sectionToolbar: function (buttonsHtml) {
        return '<div class="sg__section-toolbar">' + buttonsHtml + '</div>';
    },

    /**
     * Bind delete buttons: confirm → API call → alert → callback.
     * @param {Element}  container
     * @param {string}   selector  e.g. '.sg-delete-join-btn'
     * @param {Object}   opts      { message, apiCall(btn), successMsg, onSuccess(btn) }
     */
    bindDelete: function (container, selector, opts) {
        // Store latest opts so delegation handler always uses current config
        if (!container._sgDeleteOpts) container._sgDeleteOpts = {};
        container._sgDeleteOpts[selector] = opts;

        // Only attach delegation listener once per container
        if (container._sgDeleteBound) return;
        container._sgDeleteBound = true;

        container.addEventListener('click', async function (e) {
            var handlers = container._sgDeleteOpts;
            for (var sel in handlers) {
                if (!handlers.hasOwnProperty(sel)) continue;
                var btn = e.target.closest(sel);
                if (btn && container.contains(btn)) {
                    e.stopPropagation();
                    var o = handlers[sel];
                    if (!await ConfirmDialog.show(o.message || I18n.t('semantic_layer.common.deleteConfirm'), { danger: true })) return;
                    try {
                        var result = await o.apiCall(btn);
                        if (result && result.hasDependencies && o.cascadeApiCall) {
                            var depMsg = SG.dependencyMessage(result);
                            if (!await ConfirmDialog.show(depMsg, { danger: true, confirmLabel: I18n.t('semantic_layer.common.delete') })) return;
                            await o.cascadeApiCall(btn);
                        }
                        SemanticUtils.showAlert(o.successMsg || I18n.t('semantic_layer.common.deleted'), 'success');
                        if (o.onSuccess) o.onSuccess(btn);
                    } catch (err) {
                        if (!err.notified) SemanticUtils.showAlert(I18n.t('semantic_layer.common.deleteFailed', err.message), 'error');
                    }
                    return;
                }
            }
        });
    },

    /**
     * Confirm → async action → alert. For one-off actions (deploy, rollback, Semantic Table delete).
     * Supports cascade preview: if apiCall returns {hasDependencies:true}, shows dependency
     * details and asks for cascade confirmation before calling cascadeApiCall.
     * confirmOpts goes to the first ConfirmDialog as is — an irreversible delete passes { danger: true }.
     */
    confirmAction: async function (message, apiCall, successMsg, onSuccess, cascadeApiCall, confirmOpts) {
        if (!await ConfirmDialog.show(message, confirmOpts)) return;
        try {
            var result = await apiCall();
            if (result && result.hasDependencies && cascadeApiCall) {
                var depMsg = SG.dependencyMessage(result);
                if (!await ConfirmDialog.show(depMsg, { danger: true, confirmLabel: I18n.t('semantic_layer.common.delete') })) return;
                await cascadeApiCall();
            }
            SemanticUtils.showAlert(successMsg, 'success');
            if (onSuccess) onSuccess();
        } catch (err) {
            if (!err.notified) SemanticUtils.showAlert(I18n.t('semantic_layer.common.failed', err.message), 'error');
        }
    },

    /** 확인 단추 — 함께 지워지는 것이 없으면(Access Rule·인용만 남는 경우) 삭제라고 부르지 않는다. */
    dependencyConfirmLabel: function (preview) {
        var deletes = (preview.expressions && preview.expressions.length) || (preview.joins && preview.joins.length);
        return deletes ? I18n.t('semantic_layer.common.delete') : I18n.t('semantic_layer.tables.bulkApply');
    },

    /**
     * Build human-readable dependency message from CascadeDeletePreviewDto.
     * action: 'delete' | 'rename' — 헤더 카피와 톤 결정.
     */
    dependencyMessage: function (preview, action) {
        var parts = [];
        if (preview.expressions && preview.expressions.length > 0) {
            parts.push(I18n.t('semantic_layer.deps.expressions', preview.expressions.length,
                preview.expressions.map(function (e) { return e.name; }).join(', ')));
        }
        if (preview.joins && preview.joins.length > 0) {
            parts.push(I18n.t('semantic_layer.deps.joins', preview.joins.length,
                preview.joins.map(function (j) { return j.name; }).join(', ')));
        }
        var described = '';
        // rename 과 숨김이 한 update 에 오면 다시 쓸 인용이 따로 온다 — 그때 descriptions 는 그대로 남는 나머지다.
        if (preview.rewrittenDescriptions && preview.rewrittenDescriptions.length > 0) {
            var rewritten = preview.rewrittenDescriptions.map(function (d) { return d.kind + ' ' + d.name; }).join(', ');
            described += '\n\n' + I18n.t('semantic_layer.deps.renameCites', preview.rewrittenDescriptions.length, rewritten);
        }
        if (preview.descriptions && preview.descriptions.length > 0) {
            var cited = preview.descriptions.map(function (d) { return d.kind + ' ' + d.name; }).join(', ');
            described += action === 'rename'
                ? '\n\n' + I18n.t('semantic_layer.deps.renameCites', preview.descriptions.length, cited)
                : '\n\n' + I18n.t('semantic_layer.deps.deleteCites', preview.descriptions.length, cited);
        }
        // 내려가는 열을 쓰는 Access Rule — 지우지도 고치지도 않는다. 확인을 받는 이유는 내린 뒤 그 규칙이 결함으로 남는 것이다.
        var ruled = '';
        if (preview.accessRules && preview.accessRules.length > 0) {
            var rules = preview.accessRules.map(function (r) {
                return '· ' + r.type + ' · ' + r.enforcement + ' — ' + (r.description || r.expression);
            }).join('\n');
            ruled = '\n\n' + I18n.t('semantic_layer.deps.accessRules', preview.accessRules.length) + '\n' + rules;
        }
        // 참조를 분석하지 못했는데 대상 이름을 담은 본문 — 지우지도 고치지도 않는다. 참조하는지 모르니 운영자가 보고 고친다.
        var unanalyzed = '';
        if (preview.unanalyzed && preview.unanalyzed.length > 0) {
            var unread = preview.unanalyzed.map(function (d) { return d.kind + ' ' + d.name; }).join(', ');
            unanalyzed = '\n\n' + I18n.t('semantic_layer.deps.unanalyzed', preview.unanalyzed.length, unread);
        }
        var header;
        switch (action) {
            case 'rename':
                header = I18n.t('semantic_layer.deps.renameHeader');
                break;
            case 'delete':
            default:
                header = I18n.t('semantic_layer.deps.deleteHeader');
                break;
        }
        if (parts.length === 0 && !described && !ruled && unanalyzed) {
            header = I18n.t('semantic_layer.deps.onlyUnanalyzed');
        } else if (parts.length === 0) {
            header = action === 'rename' ? I18n.t('semantic_layer.deps.renameOnlyCites')
                : described ? I18n.t('semantic_layer.deps.deleteOnlyCites')
                : ruled ? I18n.t('semantic_layer.deps.onlyAccessRules')
                : I18n.t('semantic_layer.deps.deleteOnlyCites');
        }
        return header + (parts.length ? '\n\n' + parts.join('\n') : '') + described + ruled + unanalyzed
            + '\n\n' + I18n.t('semantic_layer.common.proceed');
    }
};
