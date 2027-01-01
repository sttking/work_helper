// Purpose: incident — 2026-11-30 코드 리뷰(#8545): MCP Event 구독 탭의 [받는 곳으로 구독] 은 승인되고 켜진 event 조건이 하나도
// 없어도 눌리는 채로 서서, 누르면 오른쪽 위 알림 한 줄로만 거절하고 무엇을 먼저 할지는 어디에도 없었다. 그럴 땐 button 이 꺼지고
// 그 곁에 까닭과 조건 탭으로 가는 길이 서며, 구독할 조건이 생기면 둘 다 거둔다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 읽기는 REST 대신 호스트의 tools/call(ReadQuFeed)로 흉내 내고, 탭을 고르는
// hash 는 브라우저 주소 대신 frame-history 의 주소에 산다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mcpEventsPage, settle } from './mcp-events-page.mjs';
import { frameLocation } from '../admin/core/frame-history.js';

let conditions = [
    { id: 'c1', name: 'pending_one', state: 'PENDING', enabled: true, parameters: [] },
    { id: 'c2', name: 'off_one', state: 'ACTIVE', enabled: false, parameters: [] }
];
const { doc } = await mcpEventsPage({ conditions: () => ({ approvalRequired: true, sources: [], conditions }) },
    '/admin/mcp-events#subscriptions');

const button = () => doc.getElementById('meSubRecipient');
const blocked = () => doc.getElementById('meSubRecipientBlocked');
const panel = name => doc.querySelector(`[data-panel="${name}"]`);

test('승인되고 켜진 조건이 없으면 [받는 곳으로 구독] 은 꺼지고 그 곁에 까닭이 선다', () => {
    assert.equal(panel('subscriptions').hidden, false);
    assert.equal(button().disabled, true);
    assert.equal(blocked().hidden, false);
});

test('까닭 곁의 길은 event 조건 탭을 연다', async () => {
    await doc.getElementById('meSubToConditions').click();
    assert.equal(panel('conditions').hidden, false);
    assert.equal(panel('subscriptions').hidden, true);
    assert.equal(frameLocation.hash, '');
});

test('승인되고 켜진 조건이 생기면 button 이 켜지고 까닭은 걷힌다', async () => {
    conditions = [...conditions, { id: 'c3', name: 'live_one', state: 'ACTIVE', enabled: true, parameters: [] }];
    await doc.getElementById('meCondRefresh').click();
    await settle();
    assert.equal(button().disabled, false);
    assert.equal(blocked().hidden, true);
});
