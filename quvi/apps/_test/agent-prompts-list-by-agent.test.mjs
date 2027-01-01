// Purpose: refactor-safety — Agent 'All prompts' 탭은 By node 와 같은 틀이다. 목록은 거르기 대신 Agent 묶음으로 서고(태그가 없는 prompt 는
// 모든 Agent 묶음에, 여러 Agent 에 걸린 prompt 는 묶음마다), 묶음 안은 이름 소제목 아래 줄마다 설명만 서고 제품 prompt 는 자물쇠로 표시된다.
// 고른 prompt 는 "이름 · 설명" 이름의 탭으로 열려 판에 그 이름·본문·Agent 가 선다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, openAgent, settle } from './agent-page.mjs';

const { doc } = await agentPage({ roles: ['SL_EDITOR'] });
const PROMPTS = [
    { promptId: 1, name: 'sql_agent', description: 'standard', content: 'body one', productOwned: true, agentTypes: ['ASK'] },
    { promptId: 2, name: 'sql_agent', description: 'short', content: 'body two', productOwned: false, agentTypes: ['ASK', 'BOT'] },
    { promptId: 3, name: 'shared', description: 'common', content: 'body three', productOwned: true, agentTypes: [] }
];
serveAgent({ groups: [{ agentType: 'ASK', nodes: [] }, { agentType: 'BOT', nodes: [] }], prompts: PROMPTS });
await openAgent();
doc.dispatch('click', doc.querySelector('[data-tab="prompts"]'));
await settle();

const host = () => doc.getElementById('plPrompts');
const groupOf = label => Array.from(host().querySelectorAll('.framed-nav__section'))
    .find(sec => sec.querySelector('[data-group]').getAttribute('data-group') === label);
const itemsOf = label => Array.from(groupOf(label).querySelectorAll('[data-item]')).map(a => a.getAttribute('data-item'));

test('목록은 Agent 묶음이다 — 태그 없는 prompt 는 모든 Agent 묶음에, 여러 Agent 의 prompt 는 묶음마다 선다', () => {
    assert.deepEqual(itemsOf('agent.agents.all'), ['3']);
    assert.deepEqual(itemsOf('ASK'), ['2', '1'], '묶음 안은 이름 · 설명 순');
    assert.deepEqual(itemsOf('BOT'), ['2']);
    assert.equal(doc.getElementById('plPromptsFilter') !== null, true, '찾기 칸 하나뿐 — 거르기 고르기가 없다');
    assert.equal(host().querySelector('select'), null);
});

test('묶음 안은 이름 소제목 아래 설명만 서고, 제품 prompt 에만 자물쇠가 붙는다', () => {
    const clusters = Array.from(groupOf('ASK').querySelectorAll('[data-cluster]'));
    assert.equal(clusters.length, 1, '같은 이름은 소제목 하나 아래');
    assert.equal(clusters[0].querySelector('.framed-nav__subhead-name').textContent, 'sql_agent');
    assert.equal(clusters[0].querySelector('.framed-nav__subhead-count').textContent, '2');
    const row = id => groupOf('ASK').querySelector(`[data-item="${id}"]`);
    assert.equal(row('2').querySelector('.framed-nav__name').textContent, 'short', '줄에는 이름을 되풀이하지 않는다');
    assert.ok(row('1').querySelector('.framed-nav__lock'), '제품 prompt');
    assert.equal(row('2').querySelector('.framed-nav__lock'), null, '운영자 prompt 는 표시 없음');
    assert.ok(host().querySelector('.framed-nav__legend'), '자물쇠가 무엇인지 목록 맨 위에 적는다');
});

test('거르면 맞는 줄이 없는 소제목은 머리째 숨는다 — 이름으로도 걸린다', () => {
    const filter = doc.getElementById('plPromptsFilter');
    filter.value = 'common';
    doc.dispatch('input', filter);
    const cluster = groupOf('ASK').querySelector('[data-cluster]');
    assert.equal(cluster.hidden, true);
    filter.value = 'sql_agent';
    doc.dispatch('input', filter);
    assert.equal(groupOf('ASK').querySelector('[data-cluster]').hidden, false);
    filter.value = '';
    doc.dispatch('input', filter);
});

test('고른 prompt 는 "이름 · 설명" 탭으로 열리고 판에 본문과 Agent 가 선다', async () => {
    doc.dispatch('click', groupOf('BOT').querySelector('[data-item="2"]'));
    await settle();
    const tab = doc.getElementById('plPromptsTabs').querySelector('[data-ntab="2"].item-tab--active');
    assert.ok(tab);
    assert.match(tab.textContent, /sql_agent · short/);
    const pane = doc.getElementById('plPromptsPane');
    assert.match(pane.innerHTML, /BOT/);
    assert.equal(pane.querySelector('.pl-pane__title').textContent, 'sql_agent · short', '탭에서 잘리는 이름을 판이 다 보인다');
    assert.ok(pane.querySelector('[data-pane-body]'));
    assert.ok(pane.querySelector('[data-save-pane]'), '운영자 prompt 는 판에서 바로 저장한다');
});
