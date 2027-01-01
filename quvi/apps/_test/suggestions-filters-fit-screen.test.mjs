// Purpose: incident — 2026-11 (#5730): 폰 폭(390×664)에서 Suggestions 의 [조건] 을 펼치면 조건 줄이 세 줄로 꺾여 상자가 화면
// 위에서 223px 아래에 섰는데, 높이 한도는 조건 줄이 한 줄일 때의 어림(화면 높이 - 10rem)이라 상자 바닥이 첫 화면 밖으로 나갔다.
// 상태·출처·보기 방식을 보려면 화면과 상자 안을 두 번 내려야 했다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 화면은 앱의 markup 그대로이고, 창 높이는 frame 의 것이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { suggestionsPage, reads, openAt, click, windowListeners } from './suggestions-page.mjs';

reads(() => host.toolError('no server'));
const { doc, Suggestions } = await suggestionsPage();
const box = doc.getElementById('sgFilters');
box.style = {};
box.getBoundingClientRect = () => ({ top: 223 });

async function openWith(innerHeight) {
    globalThis.innerHeight = innerHeight;
    await openAt(Suggestions, '/admin/suggestions?q=foo');
}

test('폰 폭에서 꺾인 조건 줄 아래에 펼친 조건 상자는 바닥이 첫 화면 안에 선다', async () => {
    await openWith(664);

    await click(doc, doc.getElementById('sgFilterToggle'));

    assert.equal(box.hidden, false, '[조건] 을 누르면 상자가 펼쳐져야 한다');
    const maxHeight = parseFloat(box.style.maxHeight);
    assert.ok(223 + maxHeight <= 664, `상자 바닥 ${223 + maxHeight}px 가 화면 높이 664px 를 넘는다`);
});

test('펼친 채 창 높이가 바뀌면 상자 높이를 다시 잰다', async () => {
    await openWith(664);
    box.hidden = true;
    await click(doc, doc.getElementById('sgFilterToggle'));

    globalThis.innerHeight = 900;
    windowListeners.resize();

    const maxHeight = parseFloat(box.style.maxHeight);
    assert.ok(223 + maxHeight <= 900 && 223 + maxHeight > 664, `창이 커져도 상자 높이가 ${maxHeight}px 그대로다`);
});
