// Purpose: incident — 2026-11 코드 리뷰(#8149): 북마크·Notification 의 Decision Training 주소로 들어오면 오른쪽에는 UTILITY 묶음의
// Node 탭이 열리는데 왼쪽 Node 목록은 맨 위에 머물러 강조된 줄이 보이는 칸 밖에 있었다.
// 목록을 다시 그리면 강조된 줄이 목록 칸 안(위에 붙는 묶음 머리 아래)에 오도록 목록 칸만 스크롤하고, 이미 보이면 움직이지 않는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, openAgent, settle } from './agent-page.mjs';

const { doc } = await agentPage({ roles: ['SL_EDITOR'], address: '/admin/agent?tab=decision-training&node=LABEL_REVIEW' });
const proto = Object.getPrototypeOf(doc.createElement('div'));

const ASK = Array.from({ length: 12 }, (_, i) => 'ASK_NODE_' + i);
serveAgent({ groups: [
    { agentType: 'ASK', nodes: ASK.map(nodeType => ({ nodeType, enabled: true, toolCalling: false })) },
    { agentType: 'UTILITY', nodes: ['LABEL_REVIEW'].map(nodeType => ({ nodeType, enabled: true, toolCalling: false })) }
] });

// 배치를 흉내 낸다 — 목록 칸은 위 100px 에서 200px 높이로 스크롤하고, 묶음 머리 30px·Node 줄 40px 이 차례로 쌓인다.
const NAV_TOP = 100, NAV_HEIGHT = 200, HEAD = 30, ROW = 40;
const nav = () => doc.getElementById('plNav');
nav().scrollTop = 0;
function offsetInNav(target) {
    let y = 0;
    for (const section of nav().querySelectorAll('.framed-nav__section')) {
        for (const e of [section.querySelector('.framed-nav__group'), ...section.querySelectorAll('[data-node]')]) {
            if (e === target) return y;
            if (!e.hidden) y += e.hasAttribute('data-node') ? ROW : HEAD;
        }
    }
    return null;
}
const native = proto.getBoundingClientRect;
proto.getBoundingClientRect = function () {
    if (this === nav()) return { top: NAV_TOP, bottom: NAV_TOP + NAV_HEIGHT, left: 0, right: 0, width: 0, height: NAV_HEIGHT };
    const y = nav() && offsetInNav(this);
    if (y === null || y === undefined) return native.call(this);
    const h = this.hasAttribute('data-node') ? ROW : HEAD;
    const top = NAV_TOP + y - nav().scrollTop;
    return { top, bottom: top + h, left: 0, right: 0, width: 0, height: h };
};

await openAgent();

const row = nodeType => nav().querySelector(`[data-node="${nodeType}"]`);
const visible = a => {
    const r = a.getBoundingClientRect();
    return r.top >= NAV_TOP + HEAD && r.bottom <= NAV_TOP + NAV_HEIGHT;
};

test('Decision Training 주소로 연 Node 의 줄이 목록 아래에 있으면 목록 칸이 내려가 그 줄이 보인다', () => {
    assert.ok(row('LABEL_REVIEW').classList.contains('framed-nav__item--active'));
    assert.ok(nav().scrollTop > 0);
    assert.ok(visible(row('LABEL_REVIEW')), JSON.stringify(row('LABEL_REVIEW').getBoundingClientRect()));
});

test('이미 보이는 줄을 고르면 목록 칸은 움직이지 않는다', async () => {
    const before = nav().scrollTop;
    const shown = ASK.find(n => visible(row(n)));
    assert.ok(shown);
    row(shown).click();
    await settle();
    assert.ok(row(shown).classList.contains('framed-nav__item--active'));
    assert.equal(nav().scrollTop, before);
});

test('강조된 줄이 위로 지나가 있으면 위에 붙는 묶음 머리 아래로 맞춘다', async () => {
    nav().scrollTop = 400;
    row(ASK[3]).click();
    await settle();
    assert.equal(row(ASK[3]).getBoundingClientRect().top, NAV_TOP + HEAD);
});
