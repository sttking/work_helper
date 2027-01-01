/**
 * MCP Server Version 의 연결 칸(alias·인증) — 상세의 보기·비교가 server.json 옆에 같은 모양으로 붙인다.
 *
 * DOM·I18n 에 닿지 않는다 — 문구(t)와 escape(esc)는 부르는 쪽이 넘긴다.
 */

// OAuth 칸은 인증이 OAUTH 인 쪽이 하나라도 있을 때만 선다 — 무인증끼리 비교에 빈 줄 셋이 서지 않게.
const FIELDS = [
    { key: 'alias', label: 'resources.mcp.alias' },
    { key: 'authMode', label: 'resources.mcp.auth' },
    { key: 'oauthIssuer', label: 'resources.mcp.oauthIssuer', oauth: true },
    { key: 'oauthClientId', label: 'resources.mcp.oauthClientId', oauth: true },
    { key: 'oauthScopes', label: 'resources.mcp.oauthScopes', oauth: true }
];

function valueOf(version, key) {
    const v = version ? version[key] : null;
    return v === undefined || v === '' ? null : v;
}

// before 를 주면 칸마다 그것과 다른지를 단다.
export function connectionRows(version, before) {
    const oauth = valueOf(version, 'authMode') === 'OAUTH' || valueOf(before, 'authMode') === 'OAUTH';
    return FIELDS.filter(f => !f.oauth || oauth).map(f => {
        const value = valueOf(version, f.key);
        const previous = before ? valueOf(before, f.key) : null;
        return { key: f.key, label: f.label, value, previous, changed: !!before && value !== previous };
    });
}

// extra 는 칸 목록 끝에 붙는 이미 escape 된 줄 HTML — Version 에 실리지 않는 칸(비밀의 저장 여부)용.
export function connectionHtml(rows, t, esc, extra = '') {
    return '<div class="kv-list">' + rows.map(r => {
        const marks = r.changed
            ? ` <span class="pill pill--amber">${esc(t('resources.mcp.compare.changed'))}</span>`
              + ` <span class="kv-list__note">${esc(t('resources.mcp.compare.before', r.previous == null ? '—' : r.previous))}</span>`
            : '';
        return `<div class="kv-list__row"><span class="kv-list__key">${esc(t(r.label))}</span>`
            + `<span class="kv-list__value kv-list__value--chips">${esc(r.value == null ? '—' : r.value)}${marks}</span></div>`;
    }).join('') + extra + '</div>';
}
