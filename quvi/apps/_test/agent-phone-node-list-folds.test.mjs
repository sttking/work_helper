// Purpose: incident — 2026-11 코드 리뷰(#7013): 폰 폭(390px)에서 Agent 'node 별' 탭이 탭 줄·안내 띠 아래 높이를 4:6 으로
// 나눠 node 목록 138px·상세 206px 두 작은 스크롤 상자로 쪼개져, 고른 node 의 prompt 를 두세 줄씩만 읽을 수 있었다.
// 좁은 화면에서는 높이를 나누지 않고 본문 하나가 스크롤하며, 목록은 접혀 있다가 왼쪽 위 단추로 펼쳐지고, Node 를 고르면 다시 접힌다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { agentPage, serveAgent, openAgent, settle } from './agent-page.mjs';

const { doc } = await agentPage({ roles: ['SL_EDITOR'] });
// 폰 폭이다
globalThis.matchMedia = () => ({ matches: true });

const NODES = ['ORCHESTRATOR', 'PROSPECTOR'];
serveAgent({ groups: [{ agentType: 'ASK', nodes: NODES.map(nodeType => ({ nodeType, enabled: true, toolCalling: false })) }] });
await openAgent();

const nav = () => doc.getElementById('plNav');
const frame = () => doc.getElementById('plNodeFrame');
const toggle = () => doc.getElementById('plNavToggle');
const closed = () => frame().classList.contains('framed-list--closed');

test('목록은 처음에 접혀 있고, 단추를 누르면 펼쳐지며, node 를 고르면 다시 접혀 상세가 위로 온다', async () => {
    assert.equal(closed(), true);
    assert.equal(toggle().getAttribute('aria-expanded'), 'false');

    doc.dispatch('click', toggle());
    assert.equal(closed(), false);
    assert.equal(toggle().getAttribute('aria-expanded'), 'true');

    doc.dispatch('click', nav().querySelector(`[data-node="${NODES[1]}"]`));
    await settle();
    assert.equal(closed(), true);
    assert.equal(toggle().getAttribute('aria-expanded'), 'false');
    assert.ok(nav().querySelector(`[data-node="${NODES[1]}"]`).classList.contains('framed-nav__item--active'));
});

test('좁은 화면에서는 높이를 나누지 않고 목록·상세가 따로 스크롤하지 않으며, 접힌 목록은 자리를 차지하지 않는다', () => {
    const css = fs.readFileSync(new URL('../admin/css/framed-list.css', import.meta.url), 'utf8')
        .replace(/\/\*[\s\S]*?\*\//g, '');
    const at = css.indexOf('@media (max-width: 900px)');
    assert.ok(at >= 0);
    const narrow = css.slice(at);
    assert.doesNotMatch(narrow, /grid-template-rows/);
    assert.match(narrow, /\.framed-list--closed \{[^}]*grid-template-columns: minmax\(0, 1fr\);[^}]*height: auto;/);
    assert.match(narrow, /\.framed-nav \{[^}]*overflow-y: visible;/);
    assert.match(narrow, /\.framed-list__panel \{[^}]*overflow-y: visible;/);
    assert.match(narrow, /\.framed-list--closed \.framed-list__list \{\s*display: none;/);
});
