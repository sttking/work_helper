// Purpose: invariant — the License screen says what state the deployment's License leaves it in, in words a System Admin acts on:
// a License in force with time to spare draws its values and no line above them; one whose last day is 30 days away or nearer
// draws a warning with the last day, the days left and what to do, and its badge turns to a warning; expired, missing and
// invalid each draw their own refusal with what to do (put a License in QUVI_LICENSE and restart); a development build says it
// serves without one. When the server refuses the read itself, its words are the line, with no "could not load" before them.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { curationPage, screenMarkup } from './curation-page.mjs';

let license = null;
host.tools.ReadResources = () => {
    const value = typeof license === 'function' ? license() : license;
    return value && value.raw ? value : { success: true, data: { view: 'license', body: { ops: [], value } } };
};

const doc = await curationPage(screenMarkup('license-content'), '/admin/license');
await import('../admin/shared/loading.js');
const { License } = await import('../admin/operations/license.js');
License.mount();

async function open(value) {
    license = value;
    await License.open();
    await host.settle();
}

const notice = () => doc.getElementById('licenseNotice');
const alert = () => notice().querySelector('.alert');
const card = () => doc.getElementById('licenseCard');
const badge = () => card().querySelector('.status-badge');
const value = key => {
    const row = doc.querySelectorAll('#licenseFields .kv-list__row').find(r => r.querySelector('.kv-list__key').textContent === key);
    return row.querySelector('.kv-list__value').textContent;
};

const IN_FORCE = { status: 'valid', id: 'id-1', deployment: 'Acme HQ', expires: '2027-12-31', note: 'PoC', daysLeft: 200 };

test('기한이 넉넉한 License 는 값만 그리고 위에 줄이 없다', async () => {
    await open(IN_FORCE);
    assert.equal(notice().hidden, true);
    assert.equal(card().hidden, false);
    assert.equal(badge().className, 'status-badge status-badge--success');
    assert.equal(value('resources.license.field.deployment'), 'Acme HQ');
    assert.equal(value('resources.license.field.expires'), '2027-12-31');
    assert.equal(value('resources.license.field.daysLeft'), 'resources.license.daysLeft.left 200');
    assert.equal(value('resources.license.field.note'), 'PoC');
    assert.equal(value('resources.license.field.id'), 'id-1');
});

test('기한까지 30일 안이면 경고 줄이 기한·남은 날·배포처를 싣고 배지도 경고다 — 31일은 아니다', async () => {
    await open({ ...IN_FORCE, daysLeft: 30 });
    assert.equal(notice().hidden, false);
    assert.ok(alert().classList.contains('alert--warning'));
    assert.equal(alert().textContent, 'resources.license.notice.soon 2027-12-31 30 Acme HQ');
    assert.equal(badge().className, 'status-badge status-badge--warning');

    await open({ ...IN_FORCE, daysLeft: 0 });
    assert.equal(value('resources.license.field.daysLeft'), 'resources.license.daysLeft.lastDay');
    assert.ok(alert().classList.contains('alert--warning'));

    await open({ ...IN_FORCE, daysLeft: 31 });
    assert.equal(notice().hidden, true);
    assert.equal(badge().className, 'status-badge status-badge--success');
});

test('만료·없음·틀림은 저마다의 거절 문장을 오류 줄로 싣고, 개발 빌드는 License 없이 돈다고 말한다', async () => {
    await open({ ...IN_FORCE, status: 'expired', daysLeft: -2 });
    assert.ok(alert().classList.contains('alert--error'));
    assert.equal(alert().textContent, 'resources.license.notice.expired 2027-12-31 Acme HQ');
    assert.equal(value('resources.license.field.daysLeft'), 'resources.license.daysLeft.past 2');
    assert.equal(badge().className, 'status-badge status-badge--error');

    for (const status of ['missing', 'invalid']) {
        await open({ status });
        assert.ok(alert().classList.contains('alert--error'), status);
        assert.equal(alert().textContent, 'resources.license.notice.' + status);
        assert.equal(value('resources.license.field.deployment'), '—', status);
        assert.equal(value('resources.license.field.daysLeft'), '—', status);
    }

    await open({ status: 'development' });
    assert.ok(alert().classList.contains('alert--info'));
    assert.equal(alert().textContent, 'resources.license.notice.development');
    assert.equal(badge().textContent, 'resources.license.status.development');
});

test('서버가 읽기 자체를 거절하면 그 문구가 그대로 줄이 되고, 값 카드는 서지 않는다', async () => {
    const refusal = 'License 가 없습니다 — Daquv 가 발급한 License 를 .env 의 QUVI_LICENSE 에 넣고 재기동하세요.';
    await open(() => host.toolError(refusal));
    assert.ok(alert().classList.contains('alert--error'));
    assert.equal(alert().textContent, refusal);
    assert.equal(card().hidden, true);
});
