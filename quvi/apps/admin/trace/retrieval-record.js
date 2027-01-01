/**
 * 발화 상세의 `retrieval` 기록 — 그 turn 의 Semantic Layer 검색(질의·Version·K·실린 것)을 읽기 좋게 그린다.
 * 기록은 score 와 K 밖 순위를 남기지 않는다.
 * Expression Linking 의 Decision Head·Provider Decision 이 고른 call(`decision.backend` 가 HEAD·PROVIDER)은 다르다 — 순위도 K 도
 * 없으므로, 기록이 남긴 head·Threshold·후보마다의 확률을 그린다.
 * `decision.backend` 가 LEXICAL 이면 판정하지 못하고 lexical 이 고른 것이라 순위로 그리고, 돌아간 까닭을 한 줄 붙인다.
 *
 * web_quvi js/trace/retrieval-record.js 의 사본 — 기록은 같은 판의 원문 칸과 함께 GetWorkflowTrace record view 한 번으로 받는다.
 */

import { fetchLazy } from './trace-viewers.js';

const esc = (t) => DOMUtils.escapeHtml(t);

function t(key, ...args) {
    return I18n.t('trace.retrieval.' + key, ...args);
}

function domainLabel(domain) {
    return domain === 'expression' ? 'Expression' : t('domain.model');
}

function deliveredKey(domain) {
    return domain === 'expression' ? 'expr' : 'name';
}

function kvRow(key, valueHtml) {
    return `<div class="kv-list__row"><div class="kv-list__key">${esc(key)}</div><div class="kv-list__value">${valueHtml}</div></div>`;
}

/** Decision Head 나 Provider Decision 이 고른 call 인가 — 순위·K 가 이 call 에는 뜻이 없다. */
export function decided(call) {
    const backend = call && call.decision && call.decision.backend;
    return backend === 'HEAD' || backend === 'PROVIDER';
}

// 확률의 눈금은 넓다(0.98, 0.023, 0.0076) — 유효 숫자 두 자리로 적어 Decision Training 의 Threshold 와 같은 꼴로 읽힌다.
function prob(p) {
    return typeof p === 'number' ? String(Number(p.toPrecision(2))) : '-';
}

// head 가 고른 것은 묶음 순서대로 실린다 — 순위가 아니므로 번호를 붙이지 않는다.
function decidedHtml(call) {
    const d = call.decision;
    const picked = (call.delivered || []).map(x => `<div><code>${esc(x.expr)}</code></div>`).join('');
    const by = d.backend === 'PROVIDER' ? t('decision.byProvider', prob(d.threshold)) : t('decision.by', d.headId, prob(d.threshold));
    return `<div class="hd-retrieval__muted">${esc(by)}</div>${picked}`;
}

/**
 * head 가 후보마다 낸 p(필요) — 높은 순으로, Threshold 에 닿은 것과 아닌 것 사이에 선을 긋는다. 하나도 닿지 않으면 가장 높은
 * 하나가 실렸으므로 선은 그 아래에 긋는다.
 */
export function decisionRows(decision) {
    const entries = Object.entries((decision && decision.probabilities) || {}).sort((a, b) => b[1] - a[1]);
    const threshold = decision && decision.threshold;
    let picked = entries.filter(([, p]) => p >= threshold).length;
    if (picked === 0 && entries.length) picked = 1;
    return entries.map(([name, p], i) => ({ name, p, picked: i < picked }));
}

function decisionBlock(index, call) {
    const rows = decisionRows(call.decision);
    const picked = rows.filter(r => r.picked).length;
    let html = `<div class="hd-retrieval__replay-head">#${index} ${domainLabel(call.domain)} · ${esc(call.site)}</div>`;
    html += `<div class="hd-retrieval__verdict"><span class="hd-retrieval__muted">${esc(t('decision.title', picked, rows.length))}</span></div>`;
    let body = '';
    let cutDrawn = false;
    for (const r of rows) {
        if (!r.picked && !cutDrawn) {
            body += `<div class="hd-retrieval__cut">${esc(t('decision.below', prob(call.decision.threshold)))}</div>`;
            cutDrawn = true;
        }
        body += `<div class="hd-retrieval__rank-row"><span class="hd-retrieval__rank">${esc(prob(r.p))}</span><div><code>${esc(r.name)}</code></div></div>`;
    }
    return html + `<div class="hd-retrieval__ranks">${body}</div>`;
}

// 판정하기로 한 Expression Linking 이 판정하지 못해 lexical 이 고른 call — 왜 돌아갔는지를 적는다. 까닭의 말은 Agent 의 판정 방식
// 카드와 같은 것을 쓰고, 판정 요청 단계의 까닭만 여기 것이다.
function fellBackHtml(call) {
    const d = call.decision;
    if (!d || d.backend !== 'LEXICAL') return '';
    const own = 'trace.retrieval.decision.reason.' + d.reason;
    const shared = 'agent.dh.reason.' + d.reason;
    const why = I18n.has(own) ? I18n.t(own) : I18n.has(shared) ? I18n.t(shared) : (d.reason || '');
    return `<div class="hd-retrieval__muted">${esc(t('decision.fellBack', why))}</div>`;
}

// 닫힌 Semantic Table 은 K 를 차지한 순위 자리에 그대로 두고, 프롬프트에 안 실렸다고만 붙인다.
function deliveredHtml(call) {
    if (decided(call)) return decidedHtml(call);
    const fellBack = fellBackHtml(call);
    const denied = new Set(call.denied || []);
    if (!call.narrowed) {
        const removed = denied.size
            ? `<div class="hd-retrieval__muted">${esc(t('deniedRemoved', [...denied].join(', ')))}</div>` : '';
        return `${fellBack}<span class="hd-retrieval__muted">${esc(t('allDelivered', call.candidates, call.k))}</span>${removed}`;
    }
    const key = deliveredKey(call.domain);
    return fellBack + (call.delivered || []).map(d => {
        const note = denied.has(d[key]) ? ` <span class="hd-retrieval__muted">${esc(t('denied'))}</span>` : '';
        return d.neighbor_of
            ? `<div class="hd-retrieval__muted">↳ <code>${esc(d[key])}</code> ${esc(t('neighborOf', d.neighbor_of))}${note}</div>`
            : `<div>#${d.rank} <code>${esc(d[key])}</code>${note}</div>`;
    }).join('');
}

function render(el, record) {
    const calls = record.calls || [];
    const queries = [...new Set(calls.map(c => c.query).filter(Boolean))];
    const version = record.version || {};
    const branch = version.branch || '';

    let html = `<div class="kv-list__title">${esc(t('query'))}</div><div class="kv-list">`;
    if (record.context) html += kvRow(t('context'), esc(record.context));
    if (record.requestion) html += kvRow(t('requestion'), esc(record.requestion));
    queries.forEach((q, i) => {
        html += kvRow(queries.length > 1 ? t('queryText') + ' ' + (i + 1) : t('queryText'),
            `<code class="code-preview code-preview--inline">${esc(q)}</code>`);
    });
    html += '</div>';

    html += `<div class="kv-list__title">${esc(t('basis'))}</div><div class="kv-list">`;
    html += kvRow('SL Version', `${esc(version.id)} <span class="pill pill--rounded ${branch === 'main' ? 'pill--neutral' : 'pill--amber'}">${esc(branch || '-')}</span>`);
    html += '</div>';

    html += `<div class="kv-list__title">${esc(t('calls', calls.length))}</div>`;
    // 실린 것은 칸이 아니라 호출 행 아래 줄이다 — 좁은 상세 판에서 일곱째 칸은 판 밖으로 밀리고, 밀어 꺼내도 한두 단어 폭으로
    // 눌린다. 두 줄이 한 호출이라 호출마다 tbody 하나로 묶는다. 남은 여섯 칸도 기본 여백이면 1280 폭의 판에서 좁힘 칩이 오른쪽
    // 끝에서 잘려 compact 로 여백을 줄인다.
    html += `<div class="admin-table-wrapper"><div class="admin-table-scroll"><table class="admin-table admin-table--inert-rows admin-table--compact">
        <thead><tr><th>#</th><th>${esc(t('col.domain'))}</th><th>${esc(t('col.site'))}</th><th>K</th>
        <th>${esc(t('col.candidates'))}</th><th>${esc(t('col.narrowed'))}</th></tr></thead>`;
    calls.forEach((c, i) => {
        const narrowed = c.narrowed
            ? `<span class="pill pill--blue pill--rounded">${esc(t('narrowed.yes'))}</span>`
            : `<span class="pill pill--neutral pill--rounded">${esc(t('narrowed.no'))}</span>`;
        const scope = c.scope && c.scope.length
            ? `<div class="hd-retrieval__muted">${esc(t('scope', c.scope.join(', ')))}</div>` : '';
        html += `<tbody class="hd-retrieval__call"><tr><td>${i + 1}</td><td>${domainLabel(c.domain)}</td><td>${esc(c.site)}</td><td>${decided(c) ? '-' : esc(c.k)}</td>
            <td>${esc(c.candidates)}</td><td>${narrowed}</td></tr>
            <tr class="hd-retrieval__delivered"><td colspan="6"><div class="hd-retrieval__delivered-body">
            <div class="hd-retrieval__delivered-label">${esc(t('col.delivered'))}</div><div>${deliveredHtml(c)}${scope}</div></div></td></tr></tbody>`;
    });
    html += '</table></div></div>';

    const decisions = calls.map((c, i) => decided(c) ? decisionBlock(i + 1, c) : '').join('');
    if (decisions) html += `<div class="kv-list__title">${esc(t('decision.section'))}</div>${decisions}`;

    el.innerHTML = html;
}

async function mount(el) {
    try {
        const body = await fetchLazy(el.dataset.lazy);
        render(el, JSON.parse(body.data));
    } catch (e) {
        el.innerHTML = `<div class="hd-retrieval__muted">${esc(I18n.t('trace.detail.lazyFailed', e.message))}</div>`;
    }
}

export const RetrievalRecord = {
    init(root) {
        root.querySelectorAll('[data-retrieval-record]').forEach(mount);
    },
};
