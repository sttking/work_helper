// Purpose: invariant — 어드민 앱의 Eval 화면은 보는 자리다. 실행(실행 방식·보이는 것·고른 것·Eval Case 하나·다시 실행·단계별
// 실행)·Eval Run 중지·삭제·Eval Case 추가·편집·삭제·채점 설정 초기화·일괄 업로드·내보내기·Eval Profile 추가·편집·삭제·전역 설정 저장은
// 채팅에서 에이전트가 operator tool 로 한다. 그래서 세 화면의 markup 과 화면이 그리는 것(Eval Profile 목록·전역 설정 창 포함) 어디에도 그
// 손잡이가 없고, 앱은 EditEval·Suggest*EvalCase 를 부르지 않으며 설정 영역(전역 설정·Eval Profile)에 쓰지 않는다. manifest 의 eval
// 묶음은 앱 코드가 부르는 도구만 싣는다 — 그 손잡이만 쓰던 도구는 없다. web_quvi 의 편집·새 Eval Case·업로드 화면 주소는 그 Eval Case 의
// 페이지·Eval Cases 목록에 선다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { host } from './fake-host.mjs';
import { screenMarkup, RUNS_ROOT, RUN_ROOT } from './eval-page.mjs';
import { casesPage, reopen, evalCase, CASES_ROOT, settle } from './eval-cases-page.mjs';

const ADMIN = fileURLToPath(new URL('../admin/', import.meta.url));
const manifest = JSON.parse(fs.readFileSync(path.join(ADMIN, 'manifest.json'), 'utf8'));

// web_quvi 의 그 손잡이들 — Eval Cases 머리줄·고른 것 줄·안내 카드·⋯ 메뉴·Eval Case 페이지, Eval Run 의 다시 실행.
const CHAT_BOUND_IDS = ['evalRunSplit', 'evalNavRunShown', 'evalRunModeBtn', 'evalEffortPreset', 'evalRunPresetPill',
    'evalRunningNotice', 'evalStopNl2SqlBtn', 'evalRunDone', 'evalRunNl2SqlBtn', 'evalCaseRunBtn',
    'evalAddEvalCaseBtn', 'evalGuideCreate', 'evalGuideUpload', 'evalUploadLink', 'evalResetEvalAllBtn',
    'evalResetEvalSelectedBtn', 'evalDeleteSelectedBtn', 'evalCaseDeleteBtn', 'evalRunAgainAll', 'evalRunAgainPicked',
    'evalRunStop', 'evalRunDelete', 'evalRunsDelete'];
const CHAT_BOUND_MARKS = /eval-edit-btn|data-run-preset|data-export-format|\/eval\/cases\/new|\/eval\/cases\/upload|\/edit["']/;
const SUGGEST_CASE = /Suggest(Add|Edit|Delete)EvalCase/;
// 설정 영역에 쓰는 인자 — 읽기(ReadVersions·ReadEval 의 area)에는 op 가 없다.
const SETTING_WRITE = /area:\s*['"](settings|evalProfiles)['"]\s*,\s*op\s*:/;

function sources(dir = ADMIN) {
    return fs.readdirSync(dir, { withFileTypes: true }).flatMap(e => {
        const p = path.join(dir, e.name);
        if (e.isDirectory()) return sources(p);
        return e.name.endsWith('.js') ? [[path.relative(ADMIN, p), fs.readFileSync(p, 'utf8')]] : [];
    });
}

let cases = [evalCase(11, 1), evalCase(12, 2)];
const { doc, EvalCases } = await casesPage({ roles: ['SYSTEM_ADMIN', 'SL_EDITOR'], tests: () => cases,
    profiles: [{ name: 'p1', attributes: { dept: '01' } }], settings: { effortPresetEnabled: true } });

test('세 화면의 markup 에 채팅으로 간 손잡이가 없다', () => {
    const markup = [RUNS_ROOT, RUN_ROOT, CASES_ROOT].map(screenMarkup).join('\n');
    for (const id of CHAT_BOUND_IDS) assert.doesNotMatch(markup, new RegExp('id="' + id + '"'), id);
    assert.doesNotMatch(markup, CHAT_BOUND_MARKS);
});

test('Eval Cases 목록·Eval Case 페이지가 그린 것에도 없다 — 쓰기와 실행을 다 가진 사람에게도', async () => {
    assert.ok(doc.querySelector('#evalListContainer .data-grid__row'), '목록이 섰다');
    for (const id of CHAT_BOUND_IDS) assert.equal(doc.getElementById(id), null, id);
    assert.doesNotMatch(doc.body.innerHTML, CHAT_BOUND_MARKS);

    await reopen(EvalCases, '/admin/eval/cases/1');
    assert.equal(doc.getElementById('evalCaseView').hidden, false, 'Eval Case 페이지가 섰다');
    assert.equal(doc.querySelector('#evalCaseView .eval__page-actions').children.length, 0, '[편집]·[실행] 이 없다');
    for (const id of CHAT_BOUND_IDS) assert.equal(doc.getElementById(id), null, id);
    assert.doesNotMatch(doc.body.innerHTML, CHAT_BOUND_MARKS);
});

test('Eval Profile 목록과 전역 설정 창에도 쓰는 손잡이가 없다 — 쓰기를 다 가진 사람에게도', async () => {
    await doc.dispatch('click', doc.getElementById('evalProfilesBtn'));
    await settle();
    const profiles = doc.querySelector('.modal');
    assert.ok(profiles.querySelector('.pill--purple'), '목록이 섰다');
    assert.deepEqual(profiles.querySelectorAll('button').map(b => b.getAttribute('data-act')), ['close', 'close']);
    profiles.querySelector('[data-act="close"]').click();

    await doc.dispatch('click', doc.getElementById('evalDefaultsBtn'));
    await settle();
    const defaults = doc.querySelector('.modal');
    assert.equal(defaults.querySelectorAll('[data-field]').filter(f => !f.disabled).length, 0, '칸이 모두 잠겼다');
    assert.equal(defaults.querySelector('[data-act="submit"]').textContent, 'ops.close');
    await doc.dispatch('click', defaults.querySelector('[data-act="submit"]'));
    await settle();
    assert.equal(doc.querySelector('.modal'), null);
});

test('Eval Case 가 없을 때의 안내 카드는 만들기·올리기 단추 없이 선다', async () => {
    cases = [];
    await reopen(EvalCases, '/admin/eval/cases');
    const guide = doc.getElementById('evalEmptyGuide');
    assert.equal(guide.hidden, false);
    assert.equal(guide.querySelector('a, button'), null);
    cases = [evalCase(11, 1), evalCase(12, 2)];
});

test('옛 편집 주소는 그 Eval Case 의 페이지에, 새 Eval Case·업로드 주소는 Eval Cases 목록에 선다', async () => {
    const { BUNDLES } = await import('../admin/registry.js');
    const { Screens, navigate } = await import('../admin/core/screens.js');
    const { frameLocation } = await import('../admin/core/frame-history.js');
    const entry = BUNDLES.find(b => b.id === 'eval').screens.find(s => s.root === CASES_ROOT);
    await Screens.start({
        screens: [{ gate: 'G', root: CASES_ROOT, match: entry.match, load: () => Promise.resolve({ open: () => EvalCases.open() }) }],
        opens: () => true, gateRoles: () => [], landing: () => '/admin/eval/cases'
    });
    await settle();

    await navigate('/admin/eval/cases/2/edit');
    await settle();
    assert.equal(frameLocation.pathname, '/admin/eval/cases/2');
    assert.equal(doc.getElementById('evalCaseView').hidden, false);
    assert.match(doc.querySelector('#evalCaseView [data-case-title]').textContent, /question 2/);

    for (const old of ['/admin/eval/cases/new', '/admin/eval/cases/upload']) {
        await navigate(old);
        await settle();
        assert.equal(frameLocation.pathname, '/admin/eval/cases', old);
        assert.equal(doc.getElementById('evalListView').hidden, false, old);
    }
});

test('앱은 EditEval·Suggest*EvalCase 를 부르지 않고 설정 영역(전역 설정·Eval Profile)에 쓰지 않는다', () => {
    assert.equal(host.calls.filter(c => SUGGEST_CASE.test(c.name) || c.name === 'EditEval' || c.name === 'EditVersions').length, 0);
    for (const [file, src] of sources()) {
        assert.doesNotMatch(src, SUGGEST_CASE, file);
        assert.doesNotMatch(src, /['"]EditEval['"]/, file);
        assert.doesNotMatch(src, SETTING_WRITE, file);
    }
});

test('manifest 의 eval 묶음은 앱 코드가 부르는 도구만 싣는다 — EditEval·Suggest*EvalCase 는 없다', async () => {
    const { BUNDLES } = await import('../admin/registry.js');
    const code = sources().filter(([file]) => file !== 'registry.js').map(([, src]) => src).join('\n');
    for (const name of BUNDLES.find(b => b.id === 'eval').tools['quvi-data']) {
        assert.match(code, new RegExp("['\"]" + name + "['\"]"), name + ' 를 부르는 앱 코드가 없다');
    }
    assert.equal(manifest.tools['quvi-data'].filter(n => SUGGEST_CASE.test(n) || n === 'EditEval').length, 0);
});
