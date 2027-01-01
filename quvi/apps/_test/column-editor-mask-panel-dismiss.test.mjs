// Purpose: invariant — Semantic Column 편집 창을 닫을 때 버릴지 묻는 것은 고친 것이 있을 때뿐이다. Masking Format 판(하이픈 처리·자리·
// 정규식 단계·예시)에서 고친 것도 고친 것이고, 저장된 형식을 판이 제 모양으로 여는 것은 고친 것이 아니다.
// Rule: UX-I25
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';

const doc = new MiniDocument();
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' ') };
globalThis.DOMUtils = { escapeHtml: s => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;') };
globalThis.ICONS = new Proxy({}, { get: () => '' });
globalThis.InfoTip = { html: () => '' };
let asked = 0;
globalThis.ConfirmDialog = { discard: async () => { asked++; return false; } };

const { SemanticLayerAPI } = await import('../admin/core/sl-api.js');
const { ColumnEditor } = await import('../admin/sections/column-editor.js');
SemanticLayerAPI.previewMaskFormat = async () => ({ valid: true, results: [] });

const tick = () => new Promise(r => setTimeout(r, 0));
const PRESETS = [{ id: 'LAST4', spec: { type: 'POSITION', mode: 'END', count: 4, separators: 'COUNT' } }];
const POSITION = JSON.stringify({ type: 'POSITION', mode: 'MIDDLE', head: 2, tail: 2, separators: 'STRIP', maskChar: '*' });
const REGEX = JSON.stringify({ type: 'REGEX', steps: [{ find: 'a', replace: 'b' }], separators: 'STRIP' });

async function open(maskFormat, { maskLevel = 'HIDE_ON_SCREENS', formats = async () => PRESETS } = {}) {
    asked = 0;
    SemanticLayerAPI.getMaskFormats = formats;
    await ColumnEditor.showEdit({}, { name: 'phone', visibility: 'INCLUDED', type: 'varchar', maskLevel, maskFormat }, null, {});
    await tick();
    const modal = doc.querySelector('.modal--app');
    const part = key => modal.querySelector(`[data-mf="${key}"]`);
    return {
        modal, part,
        edit: async (el, value, event) => { el.value = value; await doc.dispatch(event, el); },
        // 버릴지 물었으면 true — 물음에는 늘 "계속 고치기" 로 답해 창이 남는다.
        dismiss: async () => {
            await doc.dispatch('click', modal.querySelector('.gm-cancel-btn'));
            const stayed = modal.isConnected;
            modal.remove();
            assert.equal(stayed, asked === 1);
            return stayed;
        }
    };
}

for (const [name, format] of [['없음', null], ['목록', 'LAST4'], ['하이픈 처리를 바꾼 목록', '{"preset":"LAST4","separators":"KEEP"}'],
    ['자리로 지정', POSITION], ['정규식', REGEX]]) {
    test(`손대지 않은 창은 묻지 않고 닫힌다 — 저장된 형식: ${name}`, async () => {
        assert.equal(await (await open(format)).dismiss(), false);
    });
}

test('하이픈 처리만 고쳐도 먼저 묻고, 되돌리면 묻지 않는다', async () => {
    const changed = await open('LAST4');
    await changed.edit(changed.part('separators'), 'STRIP', 'change');
    assert.equal(await changed.dismiss(), true);

    const reverted = await open('LAST4');
    await reverted.edit(reverted.part('separators'), 'STRIP', 'change');
    await reverted.edit(reverted.part('separators'), 'COUNT', 'change');
    assert.equal(await reverted.dismiss(), false);
});

test('자리 숫자만 고쳐도 먼저 묻는다', async () => {
    const d = await open(POSITION);
    await d.edit(d.part('head'), '3', 'input');
    assert.equal(await d.dismiss(), true);
});

test('정규식 단계만 고쳐도 먼저 묻는다', async () => {
    const d = await open(REGEX);
    await d.edit(d.modal.querySelector('[data-step-find]'), 'c', 'input');
    assert.equal(await d.dismiss(), true);
});

test('예시는 방식 목록이 오기 전에 고쳐도 먼저 묻는다', async () => {
    const d = await open('LAST4', { formats: () => new Promise(() => {}) });
    await d.edit(d.modal.querySelector('[data-s="value"]'), '010', 'input');
    assert.equal(await d.dismiss(), true);
});

test('방식 목록이 오기 전이나 가리지 않는 컬럼에서도 손대지 않은 창은 묻지 않는다', async () => {
    assert.equal(await (await open('LAST4', { formats: () => new Promise(() => {}) })).dismiss(), false);
    assert.equal(await (await open(null, { maskLevel: 'NONE' })).dismiss(), false);
});
