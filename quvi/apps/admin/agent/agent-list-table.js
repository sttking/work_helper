/** Agent 화면 목록 표의 조각 — 빈 행. 화면의 상태를 읽지 않는다. */
import { esc } from '../shared/ops-common.js';

export function emptyRow(colspan, text, attr) {
    return `<tr${attr ? ' ' + attr : ''}><td colspan="${colspan}" class="admin-table-empty">${esc(text)}</td></tr>`;
}
