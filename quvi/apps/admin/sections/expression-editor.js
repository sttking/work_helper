/**
 * Expression Editor — create/edit expression modal. identity = name. 설명은 SQL 안의 블록 주석이다.
 * web_quvi 의 사본 — 저장은 AddExpression·EditExpression·DeleteExpression 도구다. web_quvi 의 SQL 자동완성 편집기(Monaco)는
 * 싣지 않아 본문은 글 칸이다. 지우면 함께 지워지거나 남는 것(부르는 Expression·인용·Eval Case)은 서버가 사람에게 묻는다.
 */
import { SlModal } from '../core/sl-modal.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import { announceSave } from '../shared/citation-warnings.js';

/** 빈 식을 막는다 — 도구의 거절은 LLM 이 읽는 글이고, 고치기에서 빈 식은 「그대로」로 읽혀 다른 칸만 저장된다. */
function requireExpr(formData) {
    if ((formData.expr || '').trim()) return;
    var err = new Error(I18n.t('semantic_layer.expressions.exprRequired'));
    err.field = 'expr';
    throw err;
}

export const ExpressionEditor = {
    /** prefill: 채워 둘 값({ name }) — 깨진 인용을 그 이름의 Expression 으로 만들 때. */
    showCreate: function (versionId, onSuccess, prefill) {
        SlModal.show({
            title: I18n.t('semantic_layer.expressions.addTitle'),
            fields: [
                { name: 'name', label: I18n.t('semantic_layer.expressions.nameLabel'), type: 'text',
                  placeholder: I18n.t('semantic_layer.expressions.namePlaceholder'),
                  hint: I18n.t('semantic_layer.common.nameHint') },
                { name: 'expr', label: I18n.t('semantic_layer.expressions.exprLabel'), type: 'textarea',
                  hint: I18n.t('semantic_layer.common.exprCommentHint') },
                { name: 'referenceable', label: I18n.t('semantic_layer.expressions.referenceableLabel'), type: 'checkbox',
                  hint: I18n.t('semantic_layer.expressions.referenceableHint') }
            ],
            data: prefill || null,
            onSave: async function (formData) {
                requireExpr(formData);
                announceSave(await SemanticLayerAPI.createExpression(formData),
                    I18n.t('semantic_layer.expressions.created'));
                if (onSuccess) onSuccess();
            }
        });
    },

    showEdit: function (expression, onSuccess) {
        SlModal.show({
            title: I18n.t('semantic_layer.expressions.editTitle'),
            fields: [
                { name: 'name', label: I18n.t('semantic_layer.expressions.nameLabel'), type: 'text',
                  placeholder: I18n.t('semantic_layer.expressions.namePlaceholder'),
                  hint: I18n.t('semantic_layer.common.nameHint') },
                { name: 'expr', label: I18n.t('semantic_layer.expressions.exprLabel'), type: 'textarea',
                  hint: I18n.t('semantic_layer.common.exprCommentHint') },
                { name: 'referenceable', label: I18n.t('semantic_layer.expressions.referenceableLabel'), type: 'checkbox',
                  hint: I18n.t('semantic_layer.expressions.referenceableHint') }
            ],
            data: expression,
            onSave: async function (formData) {
                requireExpr(formData);
                announceSave(await SemanticLayerAPI.updateExpression(expression, formData),
                    I18n.t('semantic_layer.expressions.updated'));
                if (onSuccess) onSuccess();
            },
            onDelete: async function () {
                await SemanticLayerAPI.deleteExpression(expression);
                SemanticUtils.showAlert(I18n.t('semantic_layer.expressions.deleted'), 'success');
                if (onSuccess) onSuccess();
            }
        });
    }
};
