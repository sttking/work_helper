// Purpose: refactor-safety — web_quvi eval-result-map 이식(순수 매핑 module 을 그대로 옮겼다). 저장된 결과를 화면 store 로 옮길 때
// 행 수는 서버가 센 전체 행 수다. 상세가 실어 오는 행 배열은 화면 cap 에서 잘려 있어 그 길이를 "N행" 으로 쓰면 잘린 결과가 전체로
// 읽힌다. 브라우저 없이 돈다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mapLatestDto, sqlResultToPreview } from '../admin/eval/eval-result-map.js';

const capped = { columns: [{ name: 'store', type: 'VARCHAR' }, 'net'], rows: [['a', 1], ['b', 2], ['c', 3]] };

test('잘린 행 배열의 preview 는 전체 행 수를 싣고, 행은 받은 만큼 그린다', () => {
    const preview = sqlResultToPreview(capped, 500);
    assert.equal(preview.totalRows, 500);
    assert.deepEqual(preview.head, capped.rows);
    assert.deepEqual(preview.columns, ['store', 'net']);
    assert.equal(sqlResultToPreview(capped, 0).totalRows, 0, '0행도 전체 행 수다');
});

test('행 배열이 아닌 결과는 preview 를 만들지 않는다', () => {
    assert.equal(sqlResultToPreview(null, 5), null);
    assert.equal(sqlResultToPreview({ columns: [] }, 5), null);
});

test('저장된 결과의 행 수는 preview 의 전체 행 수에서 온다', () => {
    const mapped = mapLatestDto({
        id: 7, runId: 3, overallPassed: false,
        goldResultPreview: { totalRows: 500, columns: ['store'], head: [['a']], tail: [] },
        predResultPreview: { totalRows: 499, columns: ['store'], head: [['a']], tail: [] },
    });
    assert.equal(mapped.resultId, 7);
    assert.equal(mapped.evalResult.goldRowCount, 500);
    assert.equal(mapped.evalResult.predRowCount, 499);
    assert.equal(mapped.evalResult.columnMatches, null);

    const listRow = mapLatestDto({ id: 8 });
    assert.equal(listRow.goldResultPreview, null, '목록 경로는 결과를 싣지 않는다');
    assert.equal(listRow.evalResult.goldRowCount, 0);
});
