// Purpose: invariant — Version 화면 Branch 줄은 이름 없는 아이콘 단추 여럿을 늘어놓지 않는다. 남는 단추는 글자를 달고
// ([비교 후 반영]), 드문 조작(rebase·이름·설명 편집·삭제)은 「다른 작업」 ⋯ 메뉴 항목으로 접힌다. 메뉴 항목을 눌러도 하던 일은
// 그대로 일어나고 메뉴는 닫힌다.
// web_quvi src/test/js/version-branch-row-menu.test.mjs 에서 옮김 — 흉내만 REST 함수 → 호스트의 tools/call. [전환]은 앱에
// 없어(연결을 옮기는 도구가 없다) 그 줄을 뺐다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage, serveVersions } from './versions-page.mjs';

const doc = await versionsPage({ search: '?tab=branches' });
const asked = [];
globalThis.ConfirmDialog = { show: async message => { asked.push(message); return false; } };
serveVersions({
    history: [{ versionId: 1, version: 3 }],
    branches: [{ versionId: 5, branchName: 'user1-fix', sourceVersionId: 1, status: 'ACTIVE' }]
});

const { VersionPanel } = await import('../admin/version/version-panel.js');
const rows = () => doc.getElementById('vpRows');

test('Branch 줄의 바로 선 단추는 모두 글자가 있고 나머지 조작은 메뉴 항목이다', async () => {
    await VersionPanel.init(null, 'user1');

    const direct = rows().querySelectorAll('.versions__actions > .button');
    assert.ok(direct.length >= 1);
    for (const b of direct) assert.ok(!b.classList.contains('button--square') || b.classList.contains('menu__trigger'));
    assert.ok(rows().innerHTML.includes('>sl_version.panel.diffActions</button>'));
    assert.ok(rows().querySelector('.menu__trigger--icon'));
    for (const cls of ['sg-edit-branch-btn', 'sg-export-btn', 'sg-close-branch-btn']) {
        assert.ok(rows().querySelector('.menu__item.' + cls), cls + ' 은 메뉴 항목이다');
    }
});

test('메뉴 항목의 삭제는 확인 창을 열고 메뉴가 닫힌다', async () => {
    asked.length = 0;
    await VersionPanel.render(null);
    const trigger = rows().querySelector('.menu__trigger');
    trigger.click();
    const list = rows().querySelector('.menu__list');
    assert.equal(list.hidden, false);

    rows().querySelector('.menu__item.sg-close-branch-btn').click();
    await host.settle();

    assert.deepEqual(asked, ['sl_version.panel.deleteBranchConfirm|user1-fix']);
    assert.equal(rows().querySelector('.menu__list').hidden, true);
});
