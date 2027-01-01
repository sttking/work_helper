/**
 * 손으로 등록하는 MCP Server 의 이름·Alias 를 Endpoint 에서 미리 만든다 — 운영자가 가진 것은 대개 URL 하나다.
 *
 * DOM·I18n 에 닿지 않는다. 만든 값은 운영자가 고칠 수 있는 제안일 뿐이고, 판정은 저장 때 quvi-data 가 한다.
 */

// quvi-data 가 저장 때 보는 server.json name 규칙과 같다 — 여기서 만든 이름이 저장에서 거절되면 채운 뜻이 없다.
export const NAME_PATTERN = /^[a-zA-Z0-9.-]+\/[a-zA-Z0-9._-]+$/;
export const ALIAS_MAX = 32;

// Streamable HTTP·SSE 의 관례 경로라 서버를 가르지 못한다 — 이름 뒤에 서면 서버마다 Alias 가 같아져 둘째 등록이 막힌다.
const TRANSPORT_SEGMENTS = new Set(['mcp', 'sse']);

/**
 * 호스트를 뒤집은 이름공간과 경로의 마지막 칸(`mcp.example.com/docs` → `com.example.mcp/docs`). 경로가 비거나 관례 경로뿐이면
 * 호스트의 관례가 아닌 첫 칸을 쓴다. 주소로 읽히지 않으면 빈 문자열이다.
 */
export function nameFromEndpoint(endpoint) {
    const raw = String(endpoint || '').trim();
    if (!raw) return '';
    let url;
    try {
        url = new URL(/^[a-z][a-z0-9+.-]*:\/\//i.test(raw) ? raw : 'https://' + raw);
    } catch (e) {
        return '';
    }
    const labels = url.hostname.split('.').map(l => l.replace(/[^a-zA-Z0-9-]/g, '')).filter(Boolean);
    if (!labels.length) return '';
    const segments = url.pathname.split('/').map(s => s.replace(/[^a-zA-Z0-9._-]/g, '-').replace(/^[-.]+|[-.]+$/g, ''))
        .filter(s => s && !TRANSPORT_SEGMENTS.has(s.toLowerCase()));
    const tail = segments[segments.length - 1]
        || labels.find(l => !TRANSPORT_SEGMENTS.has(l.toLowerCase())) || labels[0];
    return labels.slice().reverse().join('.') + '/' + tail;
}

/** 비운 Alias 를 저장 때 quvi-data 가 이름에서 만드는 값 — 그 칸의 placeholder 로 미리 보인다. */
export function aliasFromName(name) {
    const value = String(name || '').trim();
    if (!value) return '';
    let alias = value.slice(value.indexOf('/') + 1)
        .replace(/[^a-zA-Z0-9_-]/g, '_').replace(/_{2,}/g, '_').replace(/^_+|_+$/g, '');
    if (alias.length > ALIAS_MAX) alias = alias.slice(0, ALIAS_MAX).replace(/_+$/, '');
    return alias || 'mcp';
}
