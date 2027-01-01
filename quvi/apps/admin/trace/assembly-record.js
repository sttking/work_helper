/**
 * 발화 상세의 조립 기록 — 조립한 Node 와 돌지 않은 Node(까닭)를 원문 JSON 위에 한 줄씩 푼다.
 * Node 는 폭포수 줄·「돌지 않은 Node」 줄과 같은 이름(sqlAgent)으로 적는다.
 *
 * web_quvi js/trace/assembly-record.js 의 사본 — 기록은 같은 판의 원문 칸과 함께 GetWorkflowTrace record view 한 번으로 받는다.
 */

import { fetchLazy } from './trace-viewers.js';

const esc = (t) => DOMUtils.escapeHtml(t);

// quvi `TurnAssemblyRecord` 가 읽을 줄 아는 판과 같다. 모르는 판은 풀지 않는다 — 같은 키가 다른 뜻일 수 있다. quvi-data 가 판을
// 올리고 여기를 잊으면 요약만 빠지고 원문은 그대로 보인다.
const KNOWN_SCHEMAS = [3];

function t(key, ...args) {
    return I18n.t('trace.assembly.' + key, ...args);
}

// node 종류 이름(SQL_AGENT)을 Trace 가 쓰는 node 이름(sqlAgent)으로 — trace-timeline.js 의 camel 과 같다.
function camel(type) {
    return String(type).toLowerCase().replace(/_([a-z0-9])/g, (_, c) => c.toUpperCase());
}

function reasonText(code) {
    const key = 'trace.run.skip.' + code;
    return I18n.has(key) ? I18n.t(key) : String(code);
}

/**
 * 요약할 것 — 풀 수 없는 기록이면 null. `skips` 가 null 이면 기록에 `nodeSkips` 가 없다(turn 이 끝 기록까지 가지 못했다).
 * 빈 배열은 돌지 않은 Node 가 없다는 뜻이라 둘을 가른다.
 */
export function assemblySummary(record) {
    if (!record || !KNOWN_SCHEMAS.includes(record._schema) || !Array.isArray(record.assembledNodes)) return null;
    const nodes = record.assembledNodes.map(n => n && n.type).filter(Boolean).map(camel);
    const raw = record.nodeSkips;
    const skips = raw && typeof raw === 'object'
        ? Object.entries(raw).map(([type, code]) => ({ node: camel(type), code }))
        : null;
    return { nodes, skips };
}

function kvRow(key, valueHtml) {
    return `<div class="kv-list__row"><div class="kv-list__key">${esc(key)}</div><div class="kv-list__value">${valueHtml}</div></div>`;
}

function render(el, summary) {
    const nodes = summary.nodes.map(n => `<code>${esc(n)}</code>`).join(' · ');
    let skipped;
    if (summary.skips === null) {
        skipped = `<span class="hd-retrieval__muted">${esc(t('skipped.absent'))}</span>`;
    } else if (!summary.skips.length) {
        skipped = `<span class="hd-retrieval__muted">${esc(t('skipped.none'))}</span>`;
    } else {
        skipped = summary.skips.map(s => `<code>${esc(s.node)}</code> ${esc(reasonText(s.code))}`).join(' · ');
    }
    el.innerHTML = `<div class="kv-list">${kvRow(t('assembled'), nodes || '-')}${kvRow(t('skipped'), skipped)}</div>`;
}

async function mount(el) {
    try {
        const body = await fetchLazy(el.dataset.lazy);
        // 원문을 읽을 수 없으면 아래 원문 칸이 그 사실을 말한다 — 여기서 한 번 더 말하지 않는다.
        let record = null;
        try { record = JSON.parse(body.data); } catch { /* 요약 없이 원문만 */ }
        const summary = assemblySummary(record);
        if (summary) render(el, summary);
        else el.remove();
    } catch (e) {
        el.innerHTML = `<div class="hd-retrieval__muted">${esc(I18n.t('trace.detail.lazyFailed', e.message))}</div>`;
    }
}

export const AssemblyRecord = {
    init(root) {
        root.querySelectorAll('[data-assembly-record]').forEach(mount);
    },
};
