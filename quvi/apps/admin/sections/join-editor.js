/**
 * Join Editor — 단일 join expr 입력 modal. web_quvi 의 사본 — 저장은 AddJoin·EditJoin·DeleteJoin 도구이고, SQL 자동완성
 * 편집기(Monaco)는 싣지 않아 본문은 글 칸이다.
 * join expr 은 FROM 절 뒤에 그대로 붙는 한 줄짜리 SQL.
 * 예: "LEFT JOIN orders ON orders.user_id = users.id",
 *     "CROSS JOIN calendar_dim",
 *     "INNER JOIN B USING (id, tenant)",
 *     "LEFT JOIN LATERAL (SELECT ...) AS sub ON true".
 */
import { SlModal } from '../core/sl-modal.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import { announceSave } from '../shared/citation-warnings.js';

// 문장은 창을 열 때 읽는다 — 앱의 언어는 모듈을 읽은 뒤에 호스트가 정한다.
function NAME_FIELD() { return {
    name: 'name',
    label: I18n.t('semantic_layer.joins.nameLabel'),
    type: 'text',
    placeholder: I18n.t('semantic_layer.joins.namePlaceholder'),
    hint: I18n.t('semantic_layer.common.nameHint')
}; }

function EXPR_FIELD() { return {
    name: 'expr',
    label: I18n.t('semantic_layer.joins.exprLabel'),
    type: 'textarea',
    placeholder: I18n.t('semantic_layer.joins.exprPlaceholder'),
    hint: I18n.t('semantic_layer.common.exprCommentHint')
}; }

/** 저장할 값 — 빈 식은 여기서 막는다: 도구의 거절은 LLM 이 읽는 글이고, 고치기에서 빈 식은 「그대로」로 읽혀 다른 칸만 저장된다. */
function joinOf(formData) {
    var expr = (formData.expr || '').trim();
    if (!expr) {
        var err = new Error(I18n.t('semantic_layer.joins.exprRequired'));
        err.field = 'expr';
        throw err;
    }
    return { name: (formData.name || '').trim(), expr: expr };
}

export const JoinEditor = {
    showCreate: function (versionId, onSuccess) {
        SlModal.show({
            title: I18n.t('semantic_layer.joins.addTitle'),
            fields: [
                NAME_FIELD(),
                EXPR_FIELD()
            ],
            onSave: async function (formData) {
                announceSave(await SemanticLayerAPI.createJoin(joinOf(formData)), I18n.t('semantic_layer.joins.created'));
                if (onSuccess) onSuccess();
            }
        });
    },

    showEdit: function (join, onSuccess) {
        var data = {
            name: join.name || '',
            expr: join.expr || ''
        };

        SlModal.show({
            title: I18n.t('semantic_layer.joins.editTitle'),
            fields: [
                NAME_FIELD(),
                EXPR_FIELD()
            ],
            data: data,
            onSave: async function (formData) {
                announceSave(await SemanticLayerAPI.updateJoin(join, joinOf(formData)), I18n.t('semantic_layer.joins.updated'));
                if (onSuccess) onSuccess();
            },
            onDelete: async function () {
                await SemanticLayerAPI.deleteJoin(join);
                SemanticUtils.showAlert(I18n.t('semantic_layer.joins.deleted'), 'success');
                if (onSuccess) onSuccess();
            }
        });
    }
};
