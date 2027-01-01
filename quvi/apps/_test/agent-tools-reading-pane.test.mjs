// Purpose: refactor-safety — Agent 'All tools' 탭은 By node 와 같은 틀이다. 왼쪽 목록에서 tool 을 고르면 그 tool 이 탭으로 열리고
// 판에 설명 전문·쓰는 Node·인자 표가 한 화면으로 서며(모달을 열고 닫지 않는다), 거르면 맞는 줄이 없는 묶음은 머리째 숨고,
// 고칠 수 있는 tool 에만 [Edit] 이 선다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, openAgent, settle } from './agent-page.mjs';

const { doc } = await agentPage({ roles: ['SL_EDITOR'] });

const SCHEMA = JSON.stringify({ type: 'object', required: ['questions'], properties: {
    questions: { type: 'array', description: '1-4 questions', items: { type: 'object', required: ['text'], properties: {
        text: { type: 'string', description: 'The question' }, multiSelect: { type: 'boolean' } } } } } });
const TOOLS = [
    { id: 1, toolName: 'RunQuery', category: 'Query', description: 'Runs one SELECT.\nSecond line.', productOwned: true, parameters: '{"type":"object","properties":{}}' },
    { id: 2, toolName: 'AskUserQuestion', category: 'Query', description: 'Asks the user.', productOwned: true, parameters: SCHEMA },
    { id: 3, toolName: 'ProposeAddJoin', category: 'Context', description: 'Proposes a join.', productOwned: false, parameters: '{"type":"object","properties":{}}' }
];
serveAgent({
    groups: [{ agentType: 'ASK', nodes: [{ nodeType: 'SQL_AGENT', enabled: true, toolCalling: true, tools: [{ name: 'RunQuery' }, { name: 'AskUserQuestion' }] }] }],
    tools: TOOLS
});
await openAgent();
doc.dispatch('click', doc.querySelector('[data-tab="tools"]'));
await settle();

const host = () => doc.getElementById('plTools');
const pane = () => doc.getElementById('plToolsPane');
const pick = async name => { doc.dispatch('click', host().querySelector(`[data-item="${name}"]`)); await settle(); };
const activeItem = () => host().querySelector('.framed-nav__item--active')?.getAttribute('data-item');

test('처음에는 목록의 첫 tool 이 탭으로 열려 판에 서고, 설명 전문과 쓰는 Node 가 함께 보인다', () => {
    assert.ok(host().querySelector('[data-item]'), host().innerHTML);
    assert.equal(activeItem(), 'AskUserQuestion');
    assert.ok(doc.getElementById('plToolsTabs').querySelector('[data-ntab="AskUserQuestion"].item-tab--active'));
    assert.match(pane().innerHTML, /Asks the user\./);
    assert.match(pane().innerHTML, /SQL_AGENT/);
});

test('목록에서 다른 tool 을 누르면 탭이 하나 더 열리고 판이 바뀌며 인자 표 대신 인자 없음이 선다', async () => {
    await pick('RunQuery');
    assert.match(pane().innerHTML, /Second line\./);
    assert.match(pane().innerHTML, /agent\.tool\.param\.none/);
    assert.equal(host().querySelectorAll('.framed-nav__item--active').length, 1);
    assert.equal(activeItem(), 'RunQuery');
    assert.equal(doc.getElementById('plToolsTabs').querySelectorAll('[data-ntab]').length, 2);
});

test('인자 표는 안쪽 칸을 a[].b 로 풀고 필수를 가른다', async () => {
    await pick('AskUserQuestion');
    const html = pane().innerHTML;
    assert.match(html, />questions</);
    assert.match(html, />questions\[\]\.text</);
    assert.match(html, /questions\[\]\.multiSelect/);
    // 뜻 칸은 읽으려고 연 판의 본문이다 — 한 줄로 잘리면 JSON 보기를 펼쳐야 읽힌다.
    assert.match(html, /<td class="cell-wrap[^"]*">1-4 questions</);
});

test('[Edit] 은 운영자가 만든 tool 에만 선다 — 제품 tool 은 읽기만 한다', async () => {
    assert.equal(pane().querySelector('[data-tool]'), null);
    await pick('ProposeAddJoin');
    assert.ok(pane().querySelector('[data-tool]'));
});

test('거르면 맞는 줄이 없는 묶음 머리는 숨고, 아무것도 안 맞으면 안내가 선다', () => {
    const input = doc.getElementById('plToolsFilter');
    input.value = 'join';
    doc.dispatch('input', input);
    const sections = Array.from(host().querySelectorAll('.framed-nav__section'));
    assert.deepEqual(sections.map(sec => [sec.querySelector('[data-item]').getAttribute('data-item'), !!sec.hidden]),
        [['AskUserQuestion', true], ['ProposeAddJoin', false]]);
    assert.equal(!!host().querySelector('[data-nav-nomatch]').hidden, true);
    input.value = 'zzz';
    doc.dispatch('input', input);
    assert.equal(!!host().querySelector('[data-nav-nomatch]').hidden, false);
});
