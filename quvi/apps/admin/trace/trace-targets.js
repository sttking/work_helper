/**
 * 발화 상세의 대상 요소 칩 — 요소를 골라 보낸 수정 지시를 사용자 화면처럼 칩으로 세운다. 서버는 원문만
 * 내려 주고, 칩의 종류·이름은 여기서 원문을 읽어 붙인다. 칩을 누르면 그 원문이 아래에 펼쳐진다(하나씩).
 * 원문은 지시에 실린 블록(표식이나 옛 원문)이다.
 *
 * web_quvi js/trace/trace-targets.js 의 사본 — 화면이 다시 그려질 때마다 그 뿌리 안에서 init 한다.
 */

import { colorizeCode } from '../shared/code-field.js';

const LABEL_MAX = 24;

// 요소의 종류 판정 — 이름은 운영자 콘솔 규칙대로 영문이다. 앱은 이 모듈을 언어를 고른 뒤 싣지만, 문장은 부를 때 읽는다.
const KINDS = () => [
    ['canvas,svg', I18n.t('trace.target.chart')],
    ['table,thead,tbody,tr,th,td', I18n.t('trace.target.table')],
    ['h1,h2,h3,h4,h5,h6', I18n.t('trace.target.heading')],
    ['img', I18n.t('trace.target.image')],
    ['button,select,input,textarea', I18n.t('trace.target.input')],
];

// 표식 블록(data-qid="q8"). 태그가 없어 종류는 모른다.
// 뒤에 붙은 단서도 받아 둔다 — 같은 브랜치의 앞선 빌드가 남긴 기록. 원문 HTML 블록(이전 기록)은 아래 describe 로 간다.
const MARKED = /^data-qid="([^"]*)"(?:\s+\S+\s+(.+))?$/s;

function describeMarked([, qid, hint]) {
    const label = hint ? `${qid} › ${hint.replace(/^"|"$/g, '')}` : qid;
    return { kind: I18n.t('trace.target.element'), label: label.length > LABEL_MAX ? label.slice(0, LABEL_MAX) + '…' : label };
}

// 소스 조각은 안을 ui/*.js 가 채우는 빈 그릇일 때가 많다 — 글이 없으면 표식으로 이름을 짓는다.
function describe(snippet, qid) {
    const marked = snippet.trim().match(MARKED);
    if (marked) return describeMarked(marked);
    // template 으로 파싱한다 — 스크립트도 이미지 로드도 일으키지 않는다.
    const tpl = document.createElement('template');
    tpl.innerHTML = snippet;
    const root = tpl.content.firstElementChild;
    // chat 은 화면에 보이는 글(innerText)로 이름을 짓는다 — 원문에서는 안 보이는 글을 먼저 걷는다.
    tpl.content.querySelectorAll('script,style').forEach(n => n.remove());
    const plain = (tpl.content.textContent || '').replace(/\s+/g, ' ').trim();
    let kind = I18n.t('trace.target.area');
    if (root) {
        const kinds = KINDS();
        const hit = kinds.find(([sel]) => root.matches(sel))
            || kinds.find(([sel]) => root.querySelector(sel));
        if (hit) kind = hit[1];
        else if (plain) kind = I18n.t('trace.target.text');
    }
    const text = plain || qid || '';
    const label = text.length > LABEL_MAX ? text.slice(0, LABEL_MAX) + '…' : text;
    return { kind, label };
}

// 펼쳐 읽는 원문에서는 data-qid 표식을 걷는다 — 태그마다 붙은 번호는 사람에게 잡음이고, 어느 요소인지는 칩 이름이 말한다.
// 표식 한 줄뿐인 블록(`data-qid="q37"`)은 걷으면 아무것도 안 남으므로 그대로 둔다.
function readable(source) {
    const stripped = source.replace(/\s+data-qid="[^"]*"/g, '');
    return stripped.trim() ? stripped : source;
}

function mount(box) {
    const chips = [...box.querySelectorAll('.hd-target-chip')];
    const source = box.querySelector('[data-trace-target-source]');
    chips.forEach(chip => {
        const snippet = chip.dataset.snippet || '';
        const qid = chip.dataset.qid || null;
        const { kind, label } = describe(snippet, qid);
        chip.querySelector('.hd-target-chip__kind').textContent = kind;
        const labelEl = chip.querySelector('.hd-target-chip__label');
        labelEl.textContent = label;
        labelEl.hidden = !label;
        chip.title = label ? `${kind} · ${label}` : kind;

        chip.addEventListener('click', () => {
            const open = chip.getAttribute('aria-expanded') !== 'true';
            chips.forEach(c => c.setAttribute('aria-expanded', 'false'));
            chip.setAttribute('aria-expanded', String(open));
            // 칩마다 새 그릇에 칠한다 — 앞 칩의 강조가 늦게 끝나도 떼어 낸 그릇에 떨어져 지금 원문을 덮지 않는다.
            const code = document.createElement('code');
            source.replaceChildren(code);
            if (open) colorizeCode(code, readable(snippet), 'html');
            source.hidden = !open;
        });
    });
}

export const TraceTargets = {
    init(root) {
        root.querySelectorAll('[data-trace-targets]').forEach(mount);
    },
};
