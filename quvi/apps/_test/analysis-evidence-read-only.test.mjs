// Purpose: invariant — the app's Analysis Evidence screen reads what web_quvi's does from the same address: the address's
// Semantic Table and conditions go to the summary read (the account filter as the tool's askedBy, no Universe), each row's
// records link and the records' back link stay on this screen's path, and the records read carries kind, key, stage, sort and
// page. It draws no handle to a screen outside the app (Audit Log) and writes nothing; each record's Trace handle leads to the
// app's own workflow detail, and stands only for a person Trace opens to (web_quvi's `can.TRACE` on links into Trace).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { curationPage, screenMarkup } from './curation-page.mjs';

host.reads.GetAnalysisEvidenceSummary = () => ({
    table: { name: 'orders', candidates: 9, looked_up: 4, selected: 3, used: 2, users: 2, last_used: '2026-12-15T09:30:00' },
    fragments: [{ kind: 'E', expr: 'paid', description: 'Paid orders', candidates: 5, used: 1, users: 1, last_used: '2026-12-14T08:00:00' }],
    totalElements: 9, scanned: 9, truncated: false });
host.reads.ListAnalysisEvidenceRecords = () => ({
    rows: [{ stage: 'used', used_known: true, rank: 1, reason: 'rank', workflow_id: 'wf-1', at: '2026-12-15T09:30:00', user_id: 'user1',
        channel: 'CHAT', question: 'paid orders last week', version_id: 3, index: 0 }],
    page: 0, size: 50, totalElements: 1, totalPages: 1, sort: null });

const doc = await curationPage(screenMarkup('analysis-evidence-content'),
    '/admin/analysis-evidence?table=orders&userId=user1&exactUser=true&channel=CHAT');
doc.getElementById('aeCounts').replaceChildren = function (...kids) {
    this.childNodes = [];
    kids.forEach(k => this.appendChild(k));
};
const { frameHistory, frameLocation } = await import('../admin/core/frame-history.js');
const { AnalysisEvidence } = await import('../admin/operations/analysis-evidence.js');
AnalysisEvidence.mount();
await AnalysisEvidence.show();
await host.settle();

const last = name => host.readCalls.filter(c => c.name === name).at(-1).arguments;

test('집계는 주소의 Semantic Table 과 조건으로 읽고 — 계정 칸은 askedBy, Universe 는 싣지 않는다', () => {
    assert.deepEqual(last('GetAnalysisEvidenceSummary'), { table: 'orders', askedBy: 'user1', exactUser: true, channel: 'CHAT' });
    assert.equal(doc.getElementById('aeTotal').textContent, '9');
    assert.equal(doc.querySelectorAll('#aeSummaryBody tr').length, 2);
});

test('기록 링크와 돌아가기는 이 화면의 path 에 남고, 앱 밖 화면으로 가는 단추가 없다', () => {
    const links = doc.querySelectorAll('#aeSummaryBody a').map(a => a.getAttribute('href'));
    assert.ok(links.every(h => h.startsWith('/admin/analysis-evidence?')), links.join(' '));
    assert.match(links[1], /kind=E&key=paid/);
    assert.equal(doc.getElementById('aeBack').href, '/admin/semantic-layer?table=orders');
    assert.equal(doc.getElementById('aeAuditLink'), null);
    assert.equal(doc.getElementById('aeUniverse'), null);
});

test('한 항목의 기록은 kind·key·단계·정렬·page 를 싣고, 줄마다 그 답변의 앱 안 Trace 로 가는 단추를 단다', async () => {
    frameHistory.pushState(null, '', '/admin/analysis-evidence?table=orders&kind=E&key=paid&stage=used&sort=user,asc&page=0');
    await AnalysisEvidence.show();
    await host.settle();
    assert.deepEqual(last('ListAnalysisEvidenceRecords'),
        { kind: 'E', key: 'paid', stage: 'used', sort: 'user,asc', page: 0, size: 50 });
    assert.equal(doc.querySelectorAll('#aeRecordsBody tr').length, 1);
    const trace = doc.querySelectorAll('#aeRecordsBody a');
    assert.deepEqual(trace.map(a => [a.getAttribute('href'), a.textContent]), [['/admin/trace/workflows/wf-1', 'analysis_evidence.trace']]);
    assert.equal(doc.getElementById('aeBack').href, '/admin/analysis-evidence?table=orders&stage=used');
    assert.equal(frameLocation.pathname, '/admin/analysis-evidence');
});

test('Trace 가 닫힌 사람에게는 기록 줄의 Trace 단추가 서지 않는다', async () => {
    const { useRoles } = await import('../admin/core/roles.js');
    useRoles(['ACCESS_ADMIN']);
    try {
        await AnalysisEvidence.show();
        await host.settle();
        assert.equal(doc.querySelectorAll('#aeRecordsBody tr').length, 1);
        assert.equal(doc.querySelectorAll('#aeRecordsBody a').length, 0);
    } finally {
        useRoles(null);
    }
});
