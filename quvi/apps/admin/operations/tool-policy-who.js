/**
 * Tool Policy 한 줄의 "부를 수 있는 사람" 칸 — MCP Gateway 와 MCP Server 상세의 tool 탭이 같은 칩으로 읽는다.
 * 판정은 quvi-data 가 한다. 여기서는 걸린 조건을 그리기만 한다.
 *
 * 역할 이름·칩 색은 전역 `QuviRoles`(role-labels.js) 다 — web_quvi 는 화면이 먼저 실었고, 앱은 이 모듈이 싣는다.
 */
import { esc } from '../shared/ops-common.js';
import '../shared/role-labels.js';

/**
 * HTML 이다. `row` 는 quvi-data 가 준 tool 줄이다. 정책이 없는 표면 줄은 tool 이름의 정책(`inherited`)을 따르고, 그것도 없을 때만
 * 기본값을 따른다 — quvi-data 의 표면 판정과 같은 순서다.
 */
export function policyWhoHtml(row, defaultAllow, universes) {
    if (!row.policy && row.inherited) {
        return `<span class="pill-row"><span class="admin-table__muted">${esc(I18n.t('resources.gateway.who.inherited', row.inheritedFrom))}</span>`
            + `${conditionPills(row.inherited, universes).join('')}</span>`;
    }
    if (!row.policy) {
        return `<span class="admin-table__muted">${esc(I18n.t(defaultAllow ? 'resources.gateway.who.defaultAll' : 'resources.gateway.who.defaultNone'))}</span>`;
    }
    // .pill-row — 칸(nowrap·300px)을 넘으면 뒤쪽 조건(Universe 제한·이름 올린 사람)부터 숨어 정책이 넓게 읽힌다.
    return `<span class="pill-row">${conditionPills(row.policy, universes).join('')}</span>`;
}

function conditionPills(policy, universes) {
    const out = (policy.roles && policy.roles.length)
        ? policy.roles.map(code => {
            const role = QuviRoles.ROLES.find(r => r.code === code);
            return `<span class="pill ${role ? role.pill : 'pill--neutral'}">${esc(QuviRoles.label(code))}</span>`;
        })
        : [`<span class="pill pill--neutral">${esc(I18n.t('resources.gateway.who.anyone'))}</span>`];
    if (policy.universeIds && policy.universeIds.length) {
        const names = policy.universeIds.map(id => ((universes || []).find(u => u.universeId === id) || {}).name || ('#' + id));
        out.push(`<span class="pill pill--green">Universe: ${esc(names.join(', '))}</span>`);
    }
    if (policy.users && policy.users.length) {
        out.push(`<span class="pill pill--purple" title="${esc(policy.users.join(', '))}">${esc(I18n.t('resources.gateway.who.users', policy.users.length))}</span>`);
    }
    return out;
}
