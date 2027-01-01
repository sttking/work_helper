// Purpose: refactor-safety — Version 비교 창은 바뀐 분류만 그룹으로 세우고 0건 분류는 맨 아래 한 줄로 모은다.
// 바뀐 본문은 200px 안쪽 스크롤 상자가 아니라 창의 스크롤 하나로 읽힌다.
// web_quvi src/test/js/version-diff-changed-first.test.mjs 에서 옮김 — 흉내만 REST(diffVersions) → 호스트의 tools/call(ReadVersions
// view diff).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage } from './versions-page.mjs';

const doc = await versionsPage({ markup: '', t: (key, ...args) => [key, ...args].join(' ') });
globalThis.ConfirmDialog = { show: async () => true, discard: async () => true };

const { CommitDiffModal } = await import('../admin/version/diff-modal.js');

host.tools.ReadVersions = (args) => ({ success: true, data: { view: args.view, body: {
    summary: { modified: 2 },
    entries: [
        { category: 'eval_case', name: 'q1', status: 'MODIFIED',
            changes: [{ field: 'question', oldValue: 'old question', newValue: 'new question' }] },
        { category: 'expression', name: 'net_sales', status: 'MODIFIED',
            changes: [{ field: 'description', oldValue: 'old\ntext', newValue: 'new\ntext' }] }
    ]
} } });

async function openDiff() {
    doc.body.innerHTML = '';
    CommitDiffModal.show(1, 2, 'v1 → v2');
    const body = doc.querySelector('#commitDiffBody');
    for (let i = 0; i < 20 && !body.querySelector('.diff__group'); i++) await new Promise(r => setTimeout(r, 0));
    return body;
}

test('바뀐 분류만 그룹으로 서고 0건 분류는 맨 아래 한 줄로 모인다', async () => {
    const body = await openDiff();
    const titles = body.querySelectorAll('.diff__group-title').map(e => e.textContent);
    assert.deepEqual(titles, ['sl_version.diff.catExpressions', 'sl_version.diff.catEvalCases'], '바뀐 분류만, 정해진 순서대로');
    assert.equal(body.querySelectorAll('.diff__no-changes').length, 0);
    const unchanged = body.querySelector('.diff__unchanged');
    assert.ok(unchanged, '0건 분류를 모은 줄');
    assert.match(unchanged.textContent, /^sl_version\.diff\.unchangedGroups /);
    assert.match(unchanged.textContent, /sl_version\.diff\.catModels/);
    assert.doesNotMatch(unchanged.textContent, /sl_version\.diff\.catExpressions/);
    assert.deepEqual(host.calls.filter(c => c.name === 'ReadVersions').at(-1).arguments, { view: 'diff', fromVersionId: 1, toVersionId: 2 });
});

test('바뀐 본문은 높이 제한 없이 창의 스크롤로 읽힌다', async () => {
    const body = await openDiff();
    const blocks = body.querySelectorAll('pre.code-preview--block');
    assert.equal(blocks.length, 4);
    blocks.forEach(b => assert.ok(b.classList.contains('code-preview--fill'), b.className));
});
