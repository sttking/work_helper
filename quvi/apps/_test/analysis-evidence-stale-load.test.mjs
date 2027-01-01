// Purpose: incident — 2026-11-01 코드 리뷰(#2659): 분석 근거 집계 읽기가 겹치면 앞 조건의 늦은 응답이 지금 조건의 표와
// 수를 덮어, 주소와 조건 칸은 새 조건인데 표는 앞 조건을 보였다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 템플릿은 앱의 index.html, 읽기는 REST 대신 호스트의 tools/call 로 흉내 낸다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { curationPage, screenMarkup } from './curation-page.mjs';

/** 테스트가 푸는 집계 읽기들 — 물은 channel 과 함께 쌓인다. */
const pending = [];
host.reads.GetAnalysisEvidenceSummary = args => new Promise((resolve, reject) => pending.push({ channel: args.channel, resolve, reject }));

const doc = await curationPage(screenMarkup('analysis-evidence-content'), '/admin/analysis-evidence?table=orders');
// 이 DOM 에는 replaceChildren 이 없다.
doc.getElementById('aeCounts').replaceChildren = function (...kids) {
    this.childNodes = [];
    kids.forEach(k => this.appendChild(k));
};
const { AnalysisEvidence } = await import('../admin/operations/analysis-evidence.js');
AnalysisEvidence.mount();
AnalysisEvidence.show();
await host.settle();

const summaryOf = (used, total) => ({ table: { name: 'orders', candidates: total, used }, fragments: [], totalElements: total });
const pickChannel = value => { const select = doc.getElementById('aeChannel'); select.value = value; return doc.dispatch('change', select); };

test('조건을 연달아 바꾸면 늦게 온 앞 조건의 집계는 지금 조건의 표와 수를 덮지 않는다', async () => {
    pending.splice(0).forEach(p => p.resolve(summaryOf(0, 0)));
    await host.settle();

    pickChannel('CHAT');
    pickChannel('TRIGGER');
    await host.settle();
    assert.deepEqual(pending.map(p => p.channel), ['CHAT', 'TRIGGER']);

    pending[1].resolve(summaryOf(1, 2));
    await host.settle();
    pending[0].resolve(summaryOf(30, 40));
    await host.settle();

    assert.equal(doc.getElementById('aeTotal').textContent, '2');
    const usedCell = doc.getElementById('aeSummaryBody').querySelectorAll('tr')[0].querySelectorAll('td')[5];
    assert.equal(usedCell.textContent, '1');
});
