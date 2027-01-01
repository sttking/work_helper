// Purpose: incident — 2026-11-25 긴 편집 창에서 저장 검사가 거절한 사유가 본문 맨 아래에만 떠서, 창 위쪽을 보던 사람에게는
// 저장을 눌러도 반응이 없는 것처럼 보였다(#7749). 사유는 스크롤하지 않는 창 바닥 줄에 한 번만 뜬다.
// 2026-12 Approval Rule 편집 창에서 사유 줄이 단추 위에 끼어들어 창이 22px 올라가고 [저장] 이 23px 내려갔다 — 바닥 왼쪽 손잡이가 없는 창은 사유가 단추와 한 줄에 선다.
// web_quvi src/test/js/form-modal-error-visible.test.mjs 에서 옮김 — 앱의 formModal 이 갖는 것만: 칸을 짚는 거절·바닥 왼쪽 손잡이·
// 칸의 구성을 바꾸는 선택(choice)은 앱에 아직 쓰는 창이 없어 옮기지 않았다. 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';

const doc = new MiniDocument();
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.CSS = { escape: s => String(s) };
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' ') };
globalThis.InfoTip = { html: () => '' };
await import('../admin/shared/escape.js');
await import('../admin/shared/dom-utils.js');
await import('../admin/shared/loading.js');

const { formModal } = await import('../admin/shared/ops-common.js');

const FIELDS = [{ key: 'target', label: 'Target', type: 'text' }, { key: 'body', label: 'Body', type: 'textarea' }];
const tick = () => new Promise(r => setTimeout(r, 0));

function open(check, save) {
    formModal({ title: 'Edit', fields: FIELDS, values: { target: 'no_names', body: 'x' }, check, save });
    return doc.body.children[doc.body.children.length - 1];
}

const submit = async overlay => { await doc.dispatch('click', overlay.querySelector('[data-act="submit"]')); await tick(); };

test('저장 검사의 거절은 창 바닥 줄에만 뜬다 — 본문에 되풀이하지 않는다', async () => {
    const overlay = open(() => ({ error: 'refused' }));
    await submit(overlay);

    const message = overlay.querySelector('[data-test-result]');
    assert.ok(!message.hidden);
    assert.ok(message.closest('.modal__footer'), 'the reason sits on the footer, which does not scroll');
    assert.equal(message.textContent, 'refused');
    assert.equal(overlay.querySelector('.modal__body [data-test-result]'), null);
});

test('저장이 거절한 사유도 같은 바닥 줄에 실패 이름표와 함께 뜬다', async () => {
    formModal({ title: 'Edit', fields: FIELDS, values: {}, save: () => { throw new Error('Nothing was written.'); }, failureLabel: 'Save failed' });
    const overlay = doc.body.children[doc.body.children.length - 1];
    await submit(overlay);
    assert.equal(overlay.querySelector('[data-test-result]').textContent, 'Save failed: Nothing was written.');
});

test('바닥 왼쪽 손잡이가 없는 창은 사유가 단추와 한 줄에 선다', () => {
    const plain = open(() => ({ error: 'refused' }));
    assert.ok(plain.querySelector('.modal__footer').classList.contains('modal__footer--message-inline'));
});
