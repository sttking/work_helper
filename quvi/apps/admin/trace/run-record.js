/**
 * 발화 상세의 실행 기록 판(폭포수 + 상세)과 머리·요약 줄의 손잡이 — web_quvi js/trace/run-record.js 와 UtteranceTrace.js 의 아코디언 사본.
 * 행·상세 판은 trace-detail.js 가 다 그려 두고, 여기서는 고르기·탭만 바꾼다. 상세 본문은 처음 보일 때 받는다(trace-viewers.js).
 *
 * 다른 것: web_quvi 는 페이지마다 document 에 한 번 걸었고, 앱은 화면이 다시 그려질 때마다 새 markup(`.hd-view`)에 건다.
 */
import { renderViewers } from './trace-viewers.js';
import { buildPromptJump } from './generation-fields.js';
import { copyToClipboard } from '../shared/code-copy.js';

function showSection(pane, name) {
    pane.querySelectorAll('[data-dt-tab]').forEach(b => b.classList.toggle('tabs__tab--active', b.dataset.dtTab === name));
    pane.querySelectorAll('[data-dt-section]').forEach(s => { s.hidden = s.dataset.dtSection !== name; });
    const section = pane.querySelector(`[data-dt-section="${name}"]`);
    if (section) renderViewers(section);
}

// 응답 오류로 다시 부른 회차 — 고른 시도의 본문만 보인다.
function pickCall(section, index) {
    section.querySelectorAll('[data-dt-pick]').forEach(b => b.classList.toggle('segmented__option--active', b.dataset.dtPick === index));
    section.querySelectorAll('[data-dt-call]').forEach(c => { c.hidden = c.dataset.dtCall !== index; });
}

// 프롬프트 탭의 필드별 / 전체 — 전체 글은 처음 누를 때 받아 그린다.
async function switchPromptView(button) {
    const callBox = button.closest('[data-dt-call]');
    callBox.querySelectorAll('[data-pf-view]').forEach(b => b.classList.toggle('segmented__option--active', b === button));
    callBox.querySelectorAll('[data-pf-pane]').forEach(p => { p.hidden = p.dataset.pfPane !== button.dataset.pfView; });
    if (button.dataset.pfView !== 'full') return;
    const pane = callBox.querySelector('[data-pf-pane="full"]');
    const viewer = pane.querySelector('.hd-prompt-viewer[data-rendered="deferred"]');
    if (viewer) viewer.removeAttribute('data-rendered');
    await renderViewers(pane);
    buildPromptJump(pane);
}

// tab 이 있으면 그 탭을 연다(답변 줄·실패 띠의 손잡이 — SQL 시도는 그 node 판의 SQL 탭에 있다).
function select(run, id, tab) {
    const row = run.querySelector(`[data-row="${id}"]`);
    if (!row) return;
    if (row.classList.contains('hd-wf__row--record')) {
        const box = run.querySelector('[data-trace-records]');
        if (box && !box.checked) { box.checked = true; run.querySelector('.hd-wf').classList.add('hd-wf--records'); }
    }
    run.querySelectorAll('.hd-wf__row--selected').forEach(r => r.classList.remove('hd-wf__row--selected'));
    row.classList.add('hd-wf__row--selected');
    run.querySelectorAll('[data-pane]').forEach(p => { p.hidden = p.dataset.pane !== id; });
    const pane = run.querySelector(`[data-pane="${id}"]`);
    if (!pane) return;
    const active = (tab && pane.querySelector(`[data-dt-tab="${tab}"]`)) || pane.querySelector('[data-dt-tab].tabs__tab--active');
    if (active) showSection(pane, active.dataset.dtTab);
    else pane.querySelectorAll('[data-dt-section]:not([hidden])').forEach(s => renderViewers(s));
}

// 그 node 가 띄운 하위 발화를 폭포수 안에서 펼치고 접는다 — 접힌 채로 선다.
function toggleSub(run, button) {
    const open = button.getAttribute('aria-expanded') !== 'true';
    button.setAttribute('aria-expanded', String(open));
    button.firstElementChild.textContent = open ? '▾' : '▸';
    run.querySelectorAll(`[data-sub-of="${button.dataset.subFor}"]`).forEach(s => { s.hidden = !open; });
}

// 눈금은 축 길이로만 골라 놓는다 — 오른쪽 상세 판이 선 좁은 칸에서는 글자가 포개지므로, 앞 글자와 겹치는 글자를 감춘다(0 은 늘
// 남는다). 감춘 글자도 자리는 그대로라 다시 재면 넓어진 칸에서 되살아난다.
const TICK_GAP_PX = 6;

export function fitTicks(axis) {
    const labels = Array.from(axis.children);
    labels.forEach(l => { l.style.visibility = ''; });
    let right = -Infinity;
    labels.forEach(l => {
        const box = l.getBoundingClientRect();
        if (box.left < right + TICK_GAP_PX) l.style.visibility = 'hidden';
        else right = box.right;
    });
}

function initRun(view) {
    const run = view.querySelector('[data-trace-run]');
    if (!run) return;

    run.addEventListener('click', (e) => {
        const sub = e.target.closest('[data-sub-toggle]');
        if (sub) { toggleSub(run, sub); return; }
        const tab = e.target.closest('[data-dt-tab]');
        if (tab) { showSection(tab.closest('[data-pane]'), tab.dataset.dtTab); return; }
        const pfView = e.target.closest('[data-pf-view]');
        if (pfView) { switchPromptView(pfView); return; }
        const pick = e.target.closest('[data-dt-pick]');
        if (pick) { pickCall(pick.closest('[data-dt-section]'), pick.dataset.dtPick); return; }
        const row = e.target.closest('.hd-wf__row');
        if (row && row.dataset.row) select(run, row.dataset.row);
    });
    run.addEventListener('keydown', (e) => {
        if (e.target.closest('[data-sub-toggle]')) return;
        const row = e.target.closest('.hd-wf__row');
        if (!row || !row.dataset.row) return;
        if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); select(run, row.dataset.row); }
    });

    const records = run.querySelector('[data-trace-records]');
    if (records) records.addEventListener('change', () => run.querySelector('.hd-wf').classList.toggle('hd-wf--records', records.checked));

    view.querySelectorAll('[data-trace-jump]').forEach(b => b.addEventListener('click', () => {
        select(run, b.dataset.traceJump, b.dataset.traceTab);
        const row = run.querySelector(`[data-row="${b.dataset.traceJump}"]`);
        if (row && row.scrollIntoView) row.scrollIntoView({ block: 'nearest' });
        const target = b.dataset.traceFocus && run.querySelector(`[data-dt-attempt="${b.dataset.traceFocus}"]`);
        if (target && target.scrollIntoView) target.scrollIntoView({ block: 'nearest' });
    }));

    const ticks = run.querySelector('.hd-wf__ticks');
    if (ticks && window.ResizeObserver) new ResizeObserver(() => fitTicks(ticks)).observe(ticks);
    else if (ticks) fitTicks(ticks);

    if (run.dataset.selected) select(run, run.dataset.selected);
}

function initCopyId(view) {
    view.querySelectorAll('.hd-title__id[data-copy-id]').forEach(b => b.addEventListener('click', () => {
        copyToClipboard(b.dataset.copyId).then(
            () => SemanticUtils.showAlert(I18n.t('trace.detail.copied'), 'success'),
            () => SemanticUtils.showAlert(I18n.t('common.copyFailed'), 'error'));
    }));
}

// 요약 줄의 [상세] — 펼칠 때 그 안의 본문 칸을 그린다.
function initAccordion(view) {
    view.addEventListener('click', (e) => {
        const toggle = e.target.closest('.accordion-panel-toggle');
        if (!toggle) return;
        const content = document.getElementById(toggle.dataset.target);
        const icon = toggle.querySelector('svg');
        if (!content) return;
        if (content.classList.contains('hidden')) {
            content.classList.remove('hidden');
            if (icon) icon.style.transform = 'rotate(180deg)';
            renderViewers(content);
        } else {
            content.classList.add('hidden');
            if (icon) icon.style.transform = 'rotate(0deg)';
        }
    });
}

export const RunRecord = {
    /** 그린 상세(`.hd-view`)에 손잡이를 단다. */
    init(view) {
        initAccordion(view);
        initRun(view);
        initCopyId(view);
    },
};
