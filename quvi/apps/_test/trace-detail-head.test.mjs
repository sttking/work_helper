// Purpose: incident — the head of the workflow detail, as web_quvi's TraceDetailHeadFitsTest, TraceDetailNamesItsClockTest and
// TraceDetailShowsTheTurnsOriginTest lock it. 2026-12 (#9860): a long question pushed the Workflow ID onto four lines, cut the
// client IP chip and pushed the status badge off the panel — the head rows wrap, and the ID shows its first 8 characters with the
// whole kept for the title and the copy. Trace writes server-clock (KST) times while chat writes the browser's, and the detail did
// not say which clock (#9424) — the head names it. The head names the client IP and channel the turn was opened from, in both
// languages, and nothing for a turn with none. The VOCs on the turn stand as marks, not links — the Issue screen is not on the
// app — and the back link takes only addresses inside Trace.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { openDetail, wire } from './trace-detail-page.mjs';

const LONG_ID = '0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0';

test('긴 ID 는 앞 8자만 보이고 전체는 제목과 복사로 남는다 — 짧은 ID 는 그대로', async () => {
    let { root } = await openDetail({ workflow: wire({ workflowId: LONG_ID }) }, { address: '/admin/trace/workflows/' + LONG_ID });
    const id = root.querySelector('.hd-title__id');
    assert.equal(id.textContent, '0f1e2d3c…');
    assert.equal(id.getAttribute('data-copy-id'), LONG_ID);
    assert.equal(id.getAttribute('title'), LONG_ID + ' · 눌러서 복사');
    ({ root } = await openDetail({ workflow: wire() }));
    assert.equal(root.querySelector('.hd-title__id').textContent, 'wf-1');
});

test('머리 두 줄(.hd-header·.hd-header__meta)은 꺾인다 — 안 꺾이면 긴 질문이 상태 배지를 판 밖으로 민다', () => {
    const css = fs.readFileSync(new URL('../admin/css/pages/trace.css', import.meta.url), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
    for (const row of ['.hd-header', '.hd-header__meta']) {
        const wraps = [...css.matchAll(/([^{}]+)\{([^{}]*)\}/g)].some(m => /(^|[;\s])flex-wrap:\s*wrap\s*(;|$)/.test(m[2].trim())
            && m[1].split(',').some(s => s.trim() === row));
        assert.ok(wraps, row);
    }
});

test('머리는 시각이 KST 라고 말한다 — 두 언어로', async () => {
    let { root } = await openDetail({ workflow: wire() });
    assert.match(root.querySelector('.hd-header').textContent, /시각 KST/);
    ({ root } = await openDetail({ workflow: wire() }, { lang: 'en' }));
    assert.match(root.querySelector('.hd-header').textContent, /Times in KST/);
});

test('머리는 그 turn 을 연 접속 IP·채널을 두 언어로 말하고, 채널이 없으면 IP 만, 둘 다 없으면 아무것도 말하지 않는다', async () => {
    let { root } = await openDetail({ workflow: wire({ clientIp: '203.0.113.7', channel: 'web' }) });
    assert.match(root.innerHTML, /접속 IP · 203\.0\.113\.7 · web/);
    ({ root } = await openDetail({ workflow: wire({ clientIp: '203.0.113.7', channel: 'web' }) }, { lang: 'en' }));
    assert.match(root.innerHTML, /Client IP · 203\.0\.113\.7 · web/);
    ({ root } = await openDetail({ workflow: wire({ clientIp: '203.0.113.7' }) }, { lang: 'en' }));
    assert.match(root.innerHTML, /Client IP · 203\.0\.113\.7</);
    assert.doesNotMatch(root.innerHTML, /203\.0\.113\.7 ·/);
    ({ root } = await openDetail({ workflow: wire() }));
    assert.doesNotMatch(root.innerHTML, /접속 IP/);
});

test('제목은 질문이고(요소를 골라 보낸 지시면 친 말만), 질문이 없는 turn 에만 화면 이름이 선다', async () => {
    let { root } = await openDetail({ workflow: wire({ inputQuestion: 'REPORT_REFINE: [대상 요소 1]\ndata-qid="q8"\n\n[지시]\n색을 파랑으로' }) });
    assert.equal(root.querySelector('.hd-title__text').textContent, 'REPORT_REFINE: 색을 파랑으로');
    ({ root } = await openDetail({ workflow: wire({ inputQuestion: '  ' }) }));
    assert.equal(root.querySelector('.hd-title').textContent.trim(), 'Workflow 상세');
});

test('이 발화의 신고는 표시로 서고(Issue 화면은 앱에 없어 링크가 아니다), 답한 신고는 그 말을 단다', async () => {
    const vocs = () => ({ vocs: [
        { id: 1, content: '숫자가 이상해요', status: 'ANSWERED', issueId: 7 }, { id: 2, content: '느려요', status: 'OPEN', issueId: null }] });
    const { root } = await openDetail({ workflow: wire(), vocs });
    const marks = root.querySelectorAll('.hd-header__meta .status-badge--voc')
        .map(m => [m.localName, m.textContent, m.getAttribute('title'), m.getAttribute('href')]);
    assert.deepEqual(marks, [['span', 'VOC 답변됨', '숫자가 이상해요', null], ['span', 'VOC', '느려요', null]]);
});

test('chat 이 없는 배포(신고 도구 없음)에서는 신고 표시가 없고 상세는 그대로 뜬다', async () => {
    const { root } = await openDetail({ workflow: wire(), vocs: null });
    assert.equal(root.querySelectorAll('.status-badge--voc').length, 0);
    assert.ok(root.querySelector('.hd-header__meta'));
});

test('단계를 고른 turn 은 단계 이름과 node 마다의 생각 수준을 머리에 달고, 그 단계를 정한 node 가 없으면 그렇다고 말한다', async () => {
    let { root } = await openDetail({ workflow: wire({ effortPreset: 'high',
        nodeEfforts: [{ node: 'sqlAgent', effort: 'high', byPreset: true }, { node: 'respondent', effort: null, byPreset: false }] }) });
    const pill = root.querySelectorAll('.hd-header__meta .pill').find(p => p.textContent === 'Effort Preset · 높음');
    assert.ok(pill, root.querySelector('.hd-header__meta').innerHTML);
    assert.match(pill.getAttribute('title'), /sqlAgent: high · respondent: 모델 기본값 \(자기 effort\)/);
    assert.equal(root.querySelectorAll('.hd-header__meta .status-badge--warning').length, 0);
    ({ root } = await openDetail({ workflow: wire({ effortPreset: 'high', nodeEfforts: [{ node: 'sqlAgent', effort: 'low', byPreset: false }] }) }));
    assert.equal(root.querySelectorAll('.hd-header__meta .status-badge--warning').length, 1);
});

test('목록으로는 실려 온 Trace 안 주소(목록·Session 상세)로 가고, 밖으로 가는 값은 받지 않아 Workflow 목록이다', async () => {
    const back = '/admin/trace/sessions/s-1?highlight=wf-1&back=%2Fadmin%2Ftrace%3Fview%3Dsession';
    let { root } = await openDetail({ workflow: wire() }, { address: '/admin/trace/workflows/wf-1?back=' + encodeURIComponent(back) });
    assert.equal(root.querySelector('.hd-header > a').getAttribute('href'), back);
    ({ root } = await openDetail({ workflow: wire() }, { address: '/admin/trace/workflows/wf-1?back=' + encodeURIComponent('https://example.com/') }));
    assert.equal(root.querySelector('.hd-header > a').getAttribute('href'), '/admin/trace?view=workflow');
});
