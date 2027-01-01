// Purpose: incident — 2026-11-26 Semantic Layer 첫 화면의 Masking Exception 표가 1366 폭에서 카드를 넘쳐, 역할 일곱 칸 중
// 오른쪽 세 칸이 머리글 'Appro…' 와 앞머리만 남기고 가려졌다(#7982, UX-1126-16). 역할 머리글과 값은 줄을 바꾼다.
// 2026-11-27 — 칸 안의 값이 '기본 (일', '기본 (' 까지만 보여 기본이 원본인지 가림인지 읽히지 않았다(#8149). 값은 두 글자 낱말로
// 두고, 기본이 무엇인지는 역할 머리글에 적는다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { MESSAGES } from '../admin/shared/messages.js';

const css = fs.readFileSync(new URL('../admin/app.css', import.meta.url), 'utf8')
    .replace(/\/\*[\s\S]*?\*\//g, '');
const rules = [...css.matchAll(/([^{}]*\.sl-mx[^{}]*)\{([^}]*)\}/g)].map(m => ({ sel: m[1].trim(), body: m[2] }));

test('Masking Exception 표의 select 에는 칸 폭을 넘기는 최소 폭이 없다', () => {
    const floors = rules.filter(r => /select/.test(r.sel) && /min-width/.test(r.body));
    assert.deepEqual(floors, []);
});

test('Masking Exception 표의 머리글과 값 칸은 줄을 바꾼다', () => {
    const wrap = rules.find(r => /\.admin-table\.sl-mx th/.test(r.sel) && /\.admin-table\.sl-mx td/.test(r.sel));
    assert.ok(wrap, '.admin-table.sl-mx th, .admin-table.sl-mx td');
    assert.match(wrap.body, /white-space: normal;/);
});

test('Masking Exception 의 세 값(기본·원본·가림)은 좁은 칸에 드는 두 글자다', () => {
    for (const k of ['default', 'original', 'mask']) {
        const v = MESSAGES.ko['semantic_layer.explorer.maskingException.' + k];
        assert.ok(v && v.length <= 2, k + '=' + v);
    }
});
