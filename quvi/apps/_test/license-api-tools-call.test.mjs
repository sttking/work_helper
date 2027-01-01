// Purpose: boundary — the License screen's one read goes out as the host's `tools/call` of ReadResources with area license alone
// and comes back as that area's value, fields as the server left them (a field without a value is absent). While the license
// refuses service the server's gate answers that call with its refusal as an error result: the read rejects with those words, which
// the screen shows as they are.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';

globalThis.window = globalThis;
await host.connect();
const { LicenseAPI } = await import('../admin/core/license-api.js');

const area = value => ({ success: true, data: { view: 'license', body: { ops: [], editable: false, fields: [], value } } });

test('License 는 ReadResources 를 area license 하나로 불러 그 영역의 값 그대로 받는다', async () => {
    const license = { status: 'valid', id: 'id-1', deployment: 'Acme HQ', expires: '2027-12-31', note: 'PoC', daysLeft: 200 };
    host.tools.ReadResources = () => area(license);
    assert.deepEqual(await LicenseAPI.get(), license);
    host.tools.ReadResources = () => area({ status: 'development' });
    assert.deepEqual(await LicenseAPI.get(), { status: 'development' });
    assert.deepEqual(host.calls.filter(c => c.name === 'ReadResources').map(c => c.arguments), [{ area: 'license' }, { area: 'license' }]);
});

test('관문이 거절하면 그 거절 문구로 reject 한다', async () => {
    const refusal = 'License 가 2027-12-31 에 만료됐습니다(Acme HQ) — 새 License 를 .env 의 QUVI_LICENSE 에 넣고 재기동하세요.';
    host.tools.ReadResources = () => host.toolError(refusal);
    await assert.rejects(LicenseAPI.get(), err => err.message === refusal);
});
