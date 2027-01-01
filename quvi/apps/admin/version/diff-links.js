/**
 * diff 항목 → 그 항목의 Semantic Layer 탐색기 주소. DOM 없이 돈다. web_quvi semantic-layer/version/diff-links.js 의 사본 —
 * 주소는 앱 안 화면 이동(core/screens.js)이 받는다.
 *
 * diff 의 이름과 탐색기의 주소는 짚는 법이 다르다. Semantic Table·Semantic Column 항목의 이름은 물리 table(`tableName`,
 * `tableName.column`)이고 탐색기는 Semantic Table 을 이름으로 짚는다 — 그래서 변경 뒤 version 의 Semantic Table 목록에서 그 table 의 Semantic Table
 * 이름을 찾는다.
 * 지워진 항목은 변경 뒤 version 에 page 가 없어 주소가 없다. 하나로 못 좁히면(같은 table 의 Semantic Table 이 여럿 등) 주소를
 * 내지 않는다 — 엉뚱한 것을 여는 링크보다 글자가 낫다.
 */
import { slAddress } from '../explorer/sl-address.js';

export const SL_PAGE = '/admin/semantic-layer';

/** 이 항목의 주소를 내려면 변경 뒤 version 의 Semantic Table 목록이 드는가. */
export function needsTargetIndex(entry) {
    if (!entry || isDeleted(entry)) return false;
    return entry.category === 'table' || entry.category === 'column';
}

function isDeleted(entry) {
    return String(entry.status || '').toUpperCase() === 'DELETED';
}

function lower(s) {
    return s == null ? '' : String(s).toLowerCase();
}

function one(list) {
    return list.length === 1 ? list[0] : null;
}

/** diff 의 table 짚기(소스·table, 여럿이면 schema·database) → 변경 뒤 version 의 Semantic Table 하나. */
function modelOf(entry, tableName, models) {
    var hit = (models || []).filter(function (m) {
        return lower(m.tableName) === lower(tableName)
            && (entry.sourceId == null || m.universeSourceId == null || String(m.universeSourceId) === String(entry.sourceId));
    });
    if (hit.length <= 1) return one(hit);
    // diff 의 schema·database 는 소스 기본값으로 채운 소문자다 — Semantic Table 이 같은 값을 적어 둔 것만 고른다.
    var narrowed = hit.filter(function (m) {
        return (!entry.schemaName || lower(m.schemaName) === entry.schemaName)
            && (!entry.dbName || lower(m.dbName) === entry.dbName);
    });
    return one(narrowed);
}

/**
 * @param target 변경 뒤 version 의 `{ models }`. 못 읽었으면 null — 그때는 Expression·Join 만 주소가 선다.
 * @return 탐색기 주소(경로 포함), 없으면 null
 */
export function explorerHref(entry, target) {
    if (!entry || !entry.name || isDeleted(entry)) return null;
    var name = String(entry.name);
    switch (entry.category) {
        case 'expression':
            return SL_PAGE + slAddress({ tab: 'semantic', expression: name });
        case 'join':
            return SL_PAGE + slAddress({ tab: 'semantic', join: name });
        case 'table': {
            var m = target && modelOf(entry, name, target.models);
            return m ? SL_PAGE + slAddress({ tab: 'semantic', table: m.name }) : null;
        }
        case 'column': {
            var dot = name.indexOf('.');
            if (dot <= 0 || dot === name.length - 1) return null;
            var owner = target && modelOf(entry, name.slice(0, dot), target.models);
            return owner ? SL_PAGE + slAddress({ tab: 'semantic', table: owner.name, column: name.slice(dot + 1) }) : null;
        }
        default:
            return null;
    }
}
