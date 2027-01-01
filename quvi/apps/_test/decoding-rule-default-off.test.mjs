// Purpose: invariant — 기본 강도(`*` 규칙)의 켬은 혼자 걸리는 켬이 아니라 강도를 비운 규칙에 강도를 대 주는지다. 꺼져 있으면 그 규칙들은
// 보내지지 않으므로(Decoding Rule 의 보내는 판정), 목록은 기본 강도 줄에서 따르는 규칙 수와 꺼짐을 말하고 따르던 줄의 강도 칸은 「기본(n)」을
// 지운다. 끌 때는 따르는 규칙이 있으면 그 이름을 보이고 묻는다 — 취소하면 스위치가 제자리로 가고 아무것도 쓰지 않는다. 켤 때는 묻지 않는다.
// web_quvi decoding-rule-default-off 의 사본 — 문장은 앱의 shared/messages.js, 쓰기는 POST /decoding-rules/{id} 대신 EditDecodingRules 다
// (규칙을 column 으로 겨누고 `*` 를 끄면 따르는 규칙도 멈춘다고 함께 말한다).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MESSAGES } from '../admin/shared/messages.js';
import { panelPage, host, settle } from './agent-panel-page.mjs';

const messages = MESSAGES.ko;
const t = (key, ...args) => {
    const text = messages[key];
    if (text === undefined) return key;
    return args.length ? text.replace(/''/g, "'").replace(/\{(\d+)\}/g, (_, i) => String(args[i])) : text;
};

const BRANCH = 20;
const { doc } = await panelPage({ panel: 'decoding-rules-content', roles: ['SL_EDITOR'], t, branch: { versionId: BRANCH, branchName: 'edit-1' } });

const asked = [];
let answer = false;
globalThis.ConfirmDialog = { show: async (message, opts) => { asked.push({ message, opts }); return answer; } };

const target = column => ({ universeSourceId: 3, dbName: null, schemaName: 'sales', tableName: 'orders', columnName: column });
const rule = (id, targetKey, strength, semanticName) => ({
    id, versionId: BRANCH, nodeType: 'SQL_AGENT', kind: 'VALUE_PENALTY', site: 'VALUE', targetKey, enabled: true,
    target: targetKey === '*' ? null : target(targetKey), semanticName, physicalName: semanticName && 'sales.orders.' + targetKey,
    params: strength == null ? { operator: 'user1', schedule: 'manual' } : { strength, operator: 'user1', schedule: 'manual' }
});
const rules = [rule(1, '*', '8'), rule(2, 'region', null, 'orders.region'), rule(3, 'city', null, 'orders.city'),
    rule(4, 'code', '5', 'orders.code')];

const posts = [];
host.reads.ListDecodingRuleRows = () => ({ rules: rules.map(r => ({ ...r })) });
host.tools.EditDecodingRules = args => {
    posts.push(args);
    const row = rules.find(r => (args.column === '*' ? r.targetKey === '*' : r.semanticName === args.column));
    if ('enabled' in args) row.enabled = args.enabled;
    return { success: true, data: { column: args.column } };
};

const { mountDecodingRules } = await import('../admin/agent/decoding-rules.js');
await mountDecodingRules();
await settle();

const row = id => doc.querySelector(`tr[data-id="${id}"]`);
const cells = id => row(id).querySelectorAll('td');
const off = { op: 'edit', kind: 'VALUE_PENALTY', column: '*', enabled: false, stopFollowers: true };

test('켜진 기본 강도 줄은 따르는 규칙 수를 밑 문장과 스위치 옆에 말한다', () => {
    const text = row(1).textContent;
    assert.ok(text.includes('강도를 비운 규칙 2개가 이 강도를 따릅니다'), text);
    assert.ok(text.includes('따르는 규칙 2개'), text);
    assert.ok(cells(2)[1].textContent.includes('기본(8)'));
    assert.ok(!cells(2)[1].querySelector('s'));
});

test('따르는 규칙이 있는 기본 강도를 끄면 그 이름을 보이고 묻고, 취소하면 스위치가 제자리로 가고 쓰지 않는다', async () => {
    answer = false;
    const toggle = doc.querySelector('[data-toggle="1"]');
    toggle.checked = false;
    await doc.dispatch('change', toggle);
    await settle();

    assert.equal(asked.length, 1);
    const { message, opts } = asked[0];
    assert.equal(opts.title, '기본 강도를 끌까요?');
    assert.equal(opts.danger, true);
    assert.equal(opts.confirmLabel, '끄기');
    assert.ok(message.includes('강도를 비워 둔 규칙 2개가 이 강도를 따르고 있습니다'), message);
    assert.ok(message.includes('orders.region') && message.includes('orders.city'), message);
    assert.ok(!message.includes('orders.code'), '강도를 직접 정한 규칙은 목록에 없다');
    assert.ok(message.includes('강도를 직접 정한 규칙 1개는 영향이 없습니다.'), message);
    assert.equal(doc.querySelector('[data-toggle="1"]').checked, true);
    assert.deepEqual(posts, []);
});

test('끄면 기본 강도 줄은 꺼짐을 말하고 따르던 줄의 강도 칸은 「기본(8)」을 지우고 흐려진다', async () => {
    answer = true;
    asked.length = 0;
    const toggle = doc.querySelector('[data-toggle="1"]');
    toggle.checked = false;
    await doc.dispatch('change', toggle);
    await settle();

    assert.equal(asked.length, 1);
    assert.deepEqual(posts, [off]);
    const text = row(1).textContent;
    assert.equal(row(1).querySelector('.status-badge').textContent, '끔');
    assert.ok(text.includes('꺼져 있어 강도를 비운 규칙 2개를 보내지 않습니다'), text);
    assert.ok(row(1).querySelector('.dr-meter__fill--off'), '기본 강도 막대는 회색');

    for (const id of [2, 3]) {
        const strength = cells(id)[1];
        assert.equal(strength.querySelector('s').textContent, '기본(8)');
        assert.ok(strength.textContent.includes('기본 꺼짐'));
        assert.equal(strength.querySelector('.dr-meter__fill').getAttribute('style'), 'width:0%');
        assert.ok(cells(id)[0].classList.contains('dr-cell--dim') && strength.classList.contains('dr-cell--dim'));
    }
    assert.ok(!cells(4)[0].classList.contains('dr-cell--dim'), '강도를 직접 정한 줄은 그대로');
    assert.ok(!cells(4)[1].textContent.includes('기본 꺼짐'));
});

test('켤 때는 묻지 않는다', async () => {
    asked.length = 0;
    posts.length = 0;
    const toggle = doc.querySelector('[data-toggle="1"]');
    toggle.checked = true;
    await doc.dispatch('change', toggle);
    await settle();

    assert.equal(asked.length, 0);
    assert.deepEqual(posts, [{ op: 'edit', kind: 'VALUE_PENALTY', column: '*', enabled: true }]);
    assert.ok(cells(2)[1].textContent.includes('기본(8)') && !cells(2)[1].querySelector('s'));
});

test('따르는 규칙이 없으면 묻지 않고 끈다', async () => {
    rules.find(r => r.id === 2).params.strength = '3';
    rules.find(r => r.id === 3).enabled = false;
    await doc.dispatch('click', doc.getElementById('drRefresh'));
    await settle();
    asked.length = 0;
    posts.length = 0;
    const toggle = doc.querySelector('[data-toggle="1"]');
    toggle.checked = false;
    await doc.dispatch('change', toggle);
    await settle();

    assert.equal(asked.length, 0);
    assert.deepEqual(posts, [off]);
});
