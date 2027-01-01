// Purpose: incident — 2026-12 Join·Expression 편집 창에서 식을 비우고 저장하면 LLM 에게 쓴 영어 도구 문구가 떴고, 이름도 함께 바꿨으면
// 이름만 바뀐 채 "수정했습니다" 가 떴다. 빈 식은 도구를 부르기 전에 그 칸을 짚어 거절하고, 친 값은 창에 남는다.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage, key } from './versions-page.mjs';

const doc = await versionsPage({ markup: '' });
const toasts = [];
globalThis.SemanticUtils = { showAlert: msg => toasts.push(msg) };
const { JoinEditor } = await import('../admin/sections/join-editor.js');
const { ExpressionEditor } = await import('../admin/sections/expression-editor.js');

const TOOLS = ['AddJoin', 'EditJoin', 'AddExpression', 'EditExpression'];
for (const name of TOOLS) host.tools[name] = () => ({ success: true, data: {} });
const writes = () => host.calls.filter(c => TOOLS.includes(c.name));

beforeEach(() => { doc.body.innerHTML = ''; host.calls.length = 0; toasts.length = 0; });

const JOIN = { joinId: 1, name: 'orders_users', expr: 'LEFT JOIN orders ON orders.user_id = users.id' };
const EXPRESSION = { expressionId: 1, name: 'net_sales', expr: 'SUM(orders.amount)', referenceable: false };
const CASES = [
    ['Join 만들기', () => JoinEditor.showCreate(1), 'semantic_layer.joins.exprRequired'],
    ['Join 고치기', () => JoinEditor.showEdit(JOIN), 'semantic_layer.joins.exprRequired'],
    ['Expression 만들기', () => ExpressionEditor.showCreate(1), 'semantic_layer.expressions.exprRequired'],
    ['Expression 고치기', () => ExpressionEditor.showEdit(EXPRESSION), 'semantic_layer.expressions.exprRequired']
];

for (const [name, open, reason] of CASES) {
    for (const blank of ['', '  \n ']) {
        test(`${name} — 식이 ${blank ? '공백뿐이면' : '비면'} 보내지 않고 그 칸을 짚는다`, async () => {
            open();
            const modal = doc.body.children[doc.body.children.length - 1];
            modal.querySelector('[name="name"]').value = 'renamed';
            modal.querySelector('[name="expr"]').value = blank;
            await doc.dispatch('click', modal.querySelector('.gm-save-btn'));
            await host.settle();

            assert.deepEqual(writes(), []);
            assert.deepEqual(toasts, []);
            assert.ok(doc.contains(modal));
            assert.equal(modal.querySelector('.gm-save-error').textContent, key('semantic_layer.modal.error', reason));
            assert.equal(modal.querySelector('[name="expr"]').getAttribute('aria-invalid'), 'true');
            assert.equal(modal.querySelector('[name="name"]').value, 'renamed');
        });
    }
}

test('그 사유는 한국어와 영어로 있다', async () => {
    const { MESSAGES } = await import('../admin/shared/messages.js');
    for (const lang of ['ko', 'en']) {
        for (const k of ['semantic_layer.joins.exprRequired', 'semantic_layer.expressions.exprRequired']) {
            assert.ok(MESSAGES[lang][k], lang + ' ' + k);
        }
    }
});
