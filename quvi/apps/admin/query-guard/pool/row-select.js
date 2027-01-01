// 고르기 — 첫 칸의 체크박스와 그에 딸린 bulkbar. 고른 것이 없으면 bulkbar 자체가 없다.
import { S } from '../core/query-guard-nav.js';
import { selected } from './pool-state.js';

function boxes() {
    return Array.from(document.querySelectorAll('#poolRows input[data-pick]'));
}

/** 고른 건수를 bulkbar·머리 체크박스에 반영한다. 조작은 지금 상태에서 뜻이 있는 것만 보인다. */
export function syncBulkControls() {
    const n = selected.size;
    const bar = document.getElementById('poolBulk');
    if (bar) bar.hidden = n === 0;
    const count = document.getElementById('poolPicked');
    if (count) count.textContent = I18n.t('query_guard.pool.selected', n);
    document.querySelectorAll('#poolBulk [data-bulk]').forEach(function (btn) {
        btn.hidden = (btn.getAttribute('data-states') || '').split(' ').indexOf(S.state) < 0;
        btn.disabled = false;
    });
    const all = document.getElementById('poolAll');
    const list = boxes();
    if (all) {
        all.checked = list.length > 0 && n === list.length;
        all.indeterminate = n > 0 && n < list.length;
    }
}

export function clearSelection() {
    selected.clear();
    boxes().forEach(function (b) { b.checked = false; });
    syncBulkControls();
}

/** 현재 page 전체. 선택은 page 단위다(그 이상은 화면에서 확인할 수 없다). */
export function setAllSelected(on) {
    boxes().forEach(function (b) {
        b.checked = on;
        const id = Number(b.getAttribute('data-pick'));
        if (on) selected.add(id); else selected.delete(id);
    });
    syncBulkControls();
}

export function togglePicked(box) {
    const id = Number(box.getAttribute('data-pick'));
    if (box.checked) selected.add(id); else selected.delete(id);
    syncBulkControls();
}
