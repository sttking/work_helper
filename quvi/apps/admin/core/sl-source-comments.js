/**
 * web_quvi semantic-layer/core/sl-source-comments.js 의 사본 — 기록은 ListTables 의 area semanticLayer view sourceComments 로 읽는다.
 *
 * source comment — import-from-db 가 마지막으로 본 DB comment. description 입력칸 아래에 읽기 전용으로 붙는다.
 */
import { SemanticLayerAPI } from './sl-api.js';

/**
 * @param {string} [columnName] 없으면 table comment
 * @returns {Promise<string|undefined>} 기록이 없는 Semantic Table 이거나 조회가 실패하면 undefined — 줄 자체를 내지 않는다
 */
export async function sourceCommentHint(tableId, columnName) {
    if (tableId == null) return undefined;
    var recorded;
    try {
        recorded = await SemanticLayerAPI.getSourceComments(tableId);
    } catch (e) {
        return undefined;
    }
    if (!recorded || !recorded.tracked) return undefined;
    var comment = columnName ? columnCommentOf(recorded.columns, columnName) : recorded.table;
    return comment
        ? I18n.t('semantic_layer.sourceComment.recorded', comment)
        : I18n.t('semantic_layer.sourceComment.none');
}

// 기록의 키는 DB 표기 그대로라 대문자 카탈로그 DB 에서 Semantic Column 의 column 과 표기가 갈릴 수 있다.
function columnCommentOf(columns, columnName) {
    var wanted = String(columnName).toLowerCase();
    var keys = Object.keys(columns || {});
    for (var i = 0; i < keys.length; i++) {
        if (keys[i].toLowerCase() === wanted) return columns[keys[i]];
    }
    return null;
}
