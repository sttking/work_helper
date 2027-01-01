/**
 * Resources·Users Version 항목의 화면 이름. 이름이 고정된 항목(Tool Policy 기본값·IdP 역할 매핑·명단 시트)은 quvi-data 가 한국어
 * label 로 저장해 왔으므로 key 로 화면 언어의 문자열을 고르고, 그 밖은 저장된 label 을 그린다.
 *
 * DOM 에 닿지 않는다 — 문구 사전(I18n 의 has·t)은 부르는 쪽이 넘긴다.
 *
 * web_quvi operations/version-item-name.js 의 사본.
 */

// 저장된 label 은 검색(quvi-data 의 label·key 부분 일치)이 쓰므로 그대로 두고, 그리는 이름만 여기서 바꾼다.
const FIXED = [
    [key => key === 'tool-default', 'resources_version.item.toolDefault'],
    [key => key === 'guardrail-mode', 'resources_version.item.guardrailMode'],
    // Universe 층의 모드 — guardrail-mode:<universeId>.
    [key => key.startsWith('guardrail-mode:'), 'resources_version.item.guardrailUniverseMode', key => [key.slice('guardrail-mode:'.length)]],
    [key => key === 'idp-role-mapping', 'resources_version.item.idpRoleMapping'],
    [key => key.startsWith('roster:'), 'resources_version.item.roster']
];

export function itemName(item, i18n) {
    const key = item.key || '';
    const fixed = FIXED.find(([matches]) => matches(key));
    if (fixed && i18n.has(fixed[1])) return i18n.t(fixed[1], ...(fixed[2] ? fixed[2](key) : []));
    return item.label || item.key;
}
