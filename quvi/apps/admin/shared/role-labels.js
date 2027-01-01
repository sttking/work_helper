/**
 * 역할 이름·칩 색 — web_quvi user-select/role-labels.js 가운데 MCP Server·MCP Gateway 의 Tool Policy 칸이 쓰는 것(ROLES·label)만.
 * 정본은 quvi-data 의 QuviRole 이고 여기는 화면에 그리는 사본이다. 역할 이름은 제품 어휘라 번역하지 않는다(ui_glossary).
 * 칩은 분류(pill)다 — 색은 "어느 쪽 역할인가" 를 말하지 성패를 말하지 않는다.
 */
const ROLES = [
    { code: 'SYSTEM_ADMIN',   label: 'System Admin',             pill: 'pill--red',    deploymentWide: true },
    { code: 'ACCESS_ADMIN',   label: 'Access Admin',             pill: 'pill--red',    deploymentWide: true },
    { code: 'UNIVERSE_ADMIN', label: 'Universe Admin',           pill: 'pill--blue',   deploymentWide: false },
    { code: 'SL_EDITOR',      label: 'Semantic Layer Editor',    pill: 'pill--green',  deploymentWide: false },
    { code: 'SL_APPROVER',    label: 'Semantic Layer Approver',  pill: 'pill--purple', deploymentWide: false },
    { code: 'SL_MAINTAINER',  label: 'Semantic Layer Maintainer', pill: 'pill--purple', deploymentWide: false },
    { code: 'AUDITOR',        label: 'Auditor',                  pill: 'pill--indigo', deploymentWide: false },
];
const BY_CODE = Object.fromEntries(ROLES.map(r => [r.code, r]));

function label(code) {
    return BY_CODE[code]?.label || code;
}

window.QuviRoles = { ROLES, label };
