// Purpose: incident — 2026-12 변경이 없는 Branch 의 Diff 에서 Pull Request·Merge 단추가 켜져 있어, 누르면 고를 항목이 없는데 "항목을
// 하나 이상 고르세요" 가 떴다. main 에 올릴 항목이 없으면 두 단추는 꺼진 채 이유를 말한다. 변경 내역과 검토 상태는 따로 도착하므로
// 어느 쪽이 먼저 와도 결과가 같고, 변경 내역이 오기 전이나 읽지 못했을 때는 켜지지 않는다.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage } from './versions-page.mjs';

const doc = await versionsPage({ markup: '' });
const { useRoles } = await import('../admin/core/roles.js');
useRoles(['SL_EDITOR']);
const { BranchDiffModal } = await import('../admin/version/diff-modal.js');

const CHANGED = [{ category: 'expression', name: 'net_sales', status: 'ADDED' }];
const TUNING_ONLY = [{ category: 'tool_tuning', name: 'description:ExecuteSql', status: 'ADDED' }];
const REASON = 'sl_version.diff.nothingForMain';

let answer;
host.tools.ReadVersions = (args) => new Promise((resolve, reject) => {
    answer[args.view] = body => (body instanceof Error ? reject(body) : resolve({ success: true, data: { view: args.view, body } }));
});

beforeEach(() => { doc.body.innerHTML = ''; answer = {}; });

// 이 DOM 의 title 속성은 markup 의 title 을 비추지 않는다.
const titleOf = el => el.title ?? el.getAttribute('title');
const diffOf = entries => ({ branchDiff: { summary: {}, entries } });
const REVIEW = { canMerge: true, requiredApprovals: 0, blockers: [], proposers: [], reviews: [] };

/** 두 응답을 {@code order} 순서로 하나씩 보내고, 첫 응답 뒤와 둘째 응답 뒤의 단추를 돌려준다. */
async function openWith({ entries, order, isPR = false, review = REVIEW }) {
    BranchDiffModal.show(5, 'feature-x', () => {}, { isPR });
    const modal = doc.body.children[doc.body.children.length - 1];
    while (!answer.conflicts || !answer.reviewStatus) await new Promise(r => setTimeout(r, 0));
    const bodies = { conflicts: entries instanceof Error ? entries : diffOf(entries), reviewStatus: review };
    const merge = modal.querySelector('.branch-merge-btn');
    const pr = modal.querySelector('.branch-pr-btn');
    answer[order[0]](bodies[order[0]]);
    // 다른 응답이 아직 도는 중이라 settle 이 다 기다리지 않는다 — 몇 차례만 돌린다.
    for (let i = 0; i < 10; i++) await new Promise(r => setTimeout(r, 0));
    const midway = { merge: merge.disabled, pr: pr && pr.disabled };
    answer[order[1]](bodies[order[1]]);
    for (let i = 0; i < 10; i++) await new Promise(r => setTimeout(r, 0));
    return { merge, pr, midway };
}

const ORDERS = [['conflicts', 'reviewStatus'], ['reviewStatus', 'conflicts']];

for (const order of ORDERS) {
    const first = order[0] === 'conflicts' ? '변경 내역' : '검토 상태';

    for (const [what, entries] of [['변경이 없으면', []], ['main 에 오르지 않는 변경뿐이면', TUNING_ONLY]]) {
        test(`${what} Branch 창의 두 단추가 꺼진 채 이유를 말한다 (${first} 먼저)`, async () => {
            const { merge, pr } = await openWith({ entries, order });
            assert.equal(pr.disabled, true);
            assert.equal(merge.disabled, true);
            assert.equal(titleOf(pr), REASON);
            assert.equal(titleOf(merge), REASON);
        });

        test(`${what} Pull Request 창의 Merge 가 꺼진 채 이유를 말한다 (${first} 먼저)`, async () => {
            const { merge } = await openWith({ entries, order, isPR: true });
            assert.equal(merge.disabled, true);
            assert.equal(titleOf(merge), REASON);
        });
    }

    for (const isPR of [false, true]) {
        test(`변경이 있으면 두 응답이 다 온 뒤 켜진다 (${first} 먼저, ${isPR ? 'Pull Request' : 'Branch'} 창)`, async () => {
            const { merge, pr, midway } = await openWith({ entries: CHANGED, order, isPR });
            assert.equal(midway.merge, true, 'one answer is not enough for Merge');
            assert.equal(merge.disabled, false);
            assert.equal(titleOf(merge), 'sl_version.diff.mergeToMain');
            if (pr) {
                assert.equal(pr.disabled, false);
                assert.equal(titleOf(pr), 'sl_version.diff.createPr');
            }
        });
    }

    test(`승인이 모자라면 변경이 있어도 Merge 는 꺼진 채 남은 것을 말한다 (${first} 먼저)`, async () => {
        const { merge } = await openWith({ entries: CHANGED, order, isPR: true,
            review: { ...REVIEW, canMerge: false, blockers: ['approval needed'] } });
        assert.equal(merge.disabled, true);
        assert.equal(titleOf(merge), 'approval needed');
    });

    test(`변경 내역을 읽지 못했으면 켜지지 않는다 (${first} 먼저)`, async () => {
        const { merge } = await openWith({ entries: new Error('no answer'), order, isPR: true });
        assert.equal(merge.disabled, true);
    });
}
