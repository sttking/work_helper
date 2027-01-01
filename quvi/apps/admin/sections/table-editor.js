/**
 * Table Editor — edit Semantic Table modal. web_quvi 의 사본 — 저장은 EditTable 도구다(core/sl-api.js). 이름 바꾸기가 다른 정의를
 * 고쳐 쓰면 그 목록은 서버가 사람에게 묻는다(호스트의 확인 창).
 */
import { SlModal } from '../core/sl-modal.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import { SourceRegistry } from '../core/sl-sources.js';
import { sourceCommentHint } from '../core/sl-source-comments.js';
import { wrappingHint } from '../core/sl-wrapping.js';
import { announceSave } from '../shared/citation-warnings.js';

export const TableEditor = {
    showEdit: async function (table, onSuccess) {
        // 비웠을 때 실제로 어디로 나가는지 — 소스마다 다르므로 이 Semantic Table 의 binding 으로 묻는다.
        var defaultSchema = SourceRegistry.defaultSchemaOfBinding(table.universeSourceId);
        SlModal.show({
            title: I18n.t('semantic_layer.tableEditor.title', table.name || table.tableName || ''),
            fields: [
                { name: 'name', label: I18n.t('semantic_layer.common.name'), type: 'text', placeholder: table.tableName ? I18n.t('semantic_layer.tableEditor.nameDefault', table.tableName) : '',
                  hint: wrappingHint(table.tableName) },
                { name: 'description', label: I18n.t('semantic_layer.common.description'), type: 'textarea', className: 'textarea--desc',
                  hint: await sourceCommentHint(table.tableId), hintShown: true },
                { name: 'schemaName', label: I18n.t('semantic_layer.tableEditor.schema'), type: 'text',
                  placeholder: defaultSchema ? I18n.t('semantic_layer.tableEditor.schemaDefault', defaultSchema) : '',
                  // 비우면 어디로 나가는지가 곧 이 칸의 상태라 i 뒤에 숨기지 않는다.
                  hint: defaultSchema ? '' : SourceRegistry.defaultSchemaWithheldOfBinding(table.universeSourceId), hintShown: true },
                // Database(catalog) 는 schema 와 동일 취급 — Semantic Table 별 override(SemanticTable.dbName).
                // 비우면 연결 기본 catalog 로 fallback(PROXY+3part 한정), 그 외엔 미한정(2-part).
                { name: 'dbName', label: I18n.t('semantic_layer.tableEditor.database'), type: 'text' },
                { name: 'tableName', label: I18n.t('semantic_layer.tableEditor.table'), type: 'text', readonly: true }
            ],
            data: table,
            onSave: async function (formData) {
                // Semantic Table 이름 변경 시 그 wrapper 식별자를 본문에 박은 expression / join / evalCase 가 자동 rewrite 된다 — 그 목록은
                // 서버가 사람에게 묻고, 물리면 아무것도 저장되지 않아 거절로 온다(고친 값을 든 채 열려 있다).
                var result = await SemanticLayerAPI.updateSemanticTable(table, formData);
                announceSave(result, I18n.t('semantic_layer.tableEditor.updated'));
                if (onSuccess) onSuccess();
            }
        });
    }
};
