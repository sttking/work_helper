/**
 * Resources Version 시점 보기 — 그 시점의 항목을 종류별로 묶는다. DOM 없이 돈다.
 *
 * 계약: 묶음은 `order` 의 순서, 항목은 받은 순서다. `order` 에 없는 종류는 뒤에 붙고, 항목 없는 종류는 서지 않는다.
 *
 * web_quvi operations/point-view-groups.js 의 사본.
 */

// 이만큼 넘게 긴 값은 한 칸에 담기지 않아 줄 전체 폭을 쓴다.
const WIDE_LENGTH = 40;

export function groupByKind(items, order) {
    const byGroup = new Map();
    items.forEach(p => {
        if (!byGroup.has(p.group)) byGroup.set(p.group, []);
        byGroup.get(p.group).push(p);
    });
    const known = order.filter(g => byGroup.has(g));
    const extra = Array.from(byGroup.keys()).filter(g => !order.includes(g));
    return known.concat(extra).map(group => ({ group, items: byGroup.get(group) }));
}

export function isWide(text) {
    return String(text).length > WIDE_LENGTH;
}
