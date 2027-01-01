// Purpose: invariant — 표면 정책이 없는 표면 줄은 tool 이름의 정책으로 잰다. "부를 수 있는 사람" 칸은 그 정책을 그리고, 기본값은
// tool 이름의 정책도 없을 때만 그린다 — 관리자만 부르는 tool 의 표면 줄이 "기본값 — 모두" 로 읽히지 않게.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 모듈은 어드민 앱의 사본(apps/admin/operations)이다. 앱의 모듈은 역할 이름표
// (shared/role-labels.js)를 스스로 싣는다 — 칩은 그 이름(System Admin)으로 읽는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { domUtils } from './query-guard-tools.mjs';

globalThis.window = globalThis;
globalThis.DOMUtils = domUtils();
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' ') };

const { policyWhoHtml } = await import('../admin/operations/tool-policy-who.js');

const ADMINS = { roles: ['SYSTEM_ADMIN'], universeIds: [], users: [], denyMessage: null, hidden: false };

test('표면 정책이 없으면 tool 이름의 정책을 따른다고 그리고, 기본값은 그리지 않는다', () => {
    const html = policyWhoHtml({ name: 'quvi-data:ExecuteSql', policy: null, inheritedFrom: 'ExecuteSql', inherited: ADMINS },
        true, []);
    assert.match(html, /resources\.gateway\.who\.inherited ExecuteSql/);
    assert.match(html, /pill--red">System Admin</);
    assert.doesNotMatch(html, /resources\.gateway\.who\.default/);
});

test('표면 정책이 있으면 그것만 그린다', () => {
    const html = policyWhoHtml({ name: 'quvi-data:ExecuteSql', policy: { roles: [] }, inheritedFrom: 'ExecuteSql',
        inherited: ADMINS }, true, []);
    assert.match(html, /resources\.gateway\.who\.anyone/);
    assert.doesNotMatch(html, /inherited|System Admin/);
});

test('tool 이름의 정책도 없으면 기본값을 그린다', () => {
    const html = policyWhoHtml({ name: 'quvi-data:AskData', policy: null, inheritedFrom: 'AskData', inherited: null },
        false, []);
    assert.match(html, /resources\.gateway\.who\.defaultNone/);
});
