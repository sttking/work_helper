// Purpose: incident — 2026-11-20 Universe 화면의 DB Source 칸이 소스 이름을 ', ' 로 이어 한 줄에 말줄임표로 잘라, 첫 소스 주소
// 중간부터와 둘째 소스부터는 볼 길이 없었다(#5730). 소스마다 한 줄로 서고, 잘린 이름은 전문을 title 로 보인다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 범위와 소스는 fetch 대신 호스트의 도구(ReadUniverses view universes·sources)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { universesPage } from './universes-page.mjs';

const longLabel = 'warehouse (jdbc:postgresql://warehouse-primary.internal.example:5432/analytics)';
const sources = {
    1: [{ label: longLabel }, { label: 'crm (jdbc:mysql://crm.example:3306/crm)' }],
    2: []
};
const doc = await universesPage({
    own: 99,
    views: {
        universes: [{ universeId: 1, name: 'Sales' }, { universeId: 2, name: 'Empty' }],
        sources: a => sources[a.universeId],
        assignmentConditions: {}
    }
});

const sourceCell = id => doc.querySelectorAll(`tr[data-id="${id}"] td`)[1];

test('소스마다 한 줄로 서고, 잘린 이름의 전문은 title 로 보인다', () => {
    const lines = sourceCell('1').querySelectorAll('.clip');
    assert.deepEqual(lines.map(n => n.textContent), [longLabel, 'crm (jdbc:mysql://crm.example:3306/crm)'],
        'every source has its own line — none hides behind the first');
    assert.deepEqual(lines.map(n => n.getAttribute('title')), [longLabel, 'crm (jdbc:mysql://crm.example:3306/crm)']);
    assert.ok(sourceCell('1').className.includes('cell-wrap'), 'the cell lets the lines stack instead of one nowrap line');
});

test('소스가 없는 범위는 없음으로 선다', () => {
    assert.equal(sourceCell('2').querySelectorAll('.clip').length, 0);
    assert.equal(sourceCell('2').textContent.trim(), 'resources.none');
});
