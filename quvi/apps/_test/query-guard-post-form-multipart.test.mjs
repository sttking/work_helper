// Purpose: refactor-safety — Query Guard 파일 업로드(postForm)는 fetchJson 을 거치지만 Content-Type 을 보내지 않는다.
// fetchJson 이 기본 Content-Type 을 박게 바뀌면 multipart boundary 가 깨져 서버가 파일을 못 읽는다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 파일은 multipart 로 가지 않는다: frame 이 첫 열을 읽어 호스트의 도구
// (EditResources area queryGuard op inject)에 `sqls` 로 보내고, 그 답의 컨트롤러 data 가 봉투를 벗긴 값이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { queryGuardTools, refuse } from './query-guard-tools.mjs';

globalThis.window = globalThis;
globalThis.I18n = { t: k => k };

let inject = () => ({ injectedIds: [1, 2], skipped: [], created: 2, promoted: 0, alreadySafe: 0, duplicateInFile: 0 });
const host = await queryGuardTools({ ops: { inject: (values) => inject(values) } });

const { postForm } =
    await import('../admin/query-guard/core/query-guard-helpers.js');

function csvForm(text) {
    const form = new FormData();
    form.append('file', new File([text], 'x.csv'));
    form.append('dbConnectionId', '7');
    return form;
}

test('postForm 은 Content-Type 없이 폼 본문을 POST 하고 봉투를 벗긴다', async () => {
    host.calls.length = 0;
    const data = await postForm('/api/query-guard/sql/inject/bulk', csvForm('sql\nselect 1\nselect 2\n'));
    assert.deepEqual(data, { injectedIds: [1, 2], skipped: [], created: 2, promoted: 0, alreadySafe: 0, duplicateInFile: 0 });
    // 폼 본문(파일)은 나가지 않는다 — 첫 열의 SQL 만 도구의 인자로 간다.
    assert.deepEqual(host.calls, [{ name: 'EditResources',
        arguments: { area: 'queryGuard', op: 'inject', values: { dbConnectionId: 7, sqls: ['select 1', 'select 2'] } } }]);
});

test('postForm 실패는 서버가 준 사유를 그대로 던진다', async () => {
    inject = () => { throw refuse('파일이 비었습니다'); };
    await assert.rejects(postForm('/api/query-guard/sql/inject/bulk', csvForm('sql\nselect 1\n')), { message: '파일이 비었습니다' });
    // 사유 없는 실패(봉투의 success false)는 web_quvi 처럼 화면 말의 API 오류다.
    host.tools.EditResources = () => ({ success: false });
    await assert.rejects(postForm('/api/query-guard/sql/inject/bulk', csvForm('sql\nselect 1\n')), { message: 'query_guard.common.apiError' });
});
