/** web_quvi common/ops-common.js 가운데 탐색기와 Analysis Evidence·Version·Query Guard·DB Sources·MCP Server·MCP Gateway·Pipelines 화면이 쓰는 것만. */
import { frameHistory, frameLocation } from '../core/frame-history.js';
import { downloadFile } from '../host.js';
import { canReadPeople } from '../core/roles.js';
import { PeopleAPI } from '../core/curation-api.js';
import { closeOnBackdrop } from './modal-close.js';
import './server-time.js';

/** 응답 봉투의 `data` 를 꺼낸다. `data` 칸이 없는 응답은 그대로, `data` 가 null 이면 null 이다. */
export function unwrap(res) {
    return res && Object.prototype.hasOwnProperty.call(res, 'data') ? res.data : res;
}

export function notify(message, type) {
    if (typeof SemanticUtils !== 'undefined' && SemanticUtils.showAlert) {
        SemanticUtils.showAlert(message, type || 'info');
    } else if (type === 'error') {
        console.error(message);
    }
}

/** 실패는 언제나 사람에게 보인다 — 조용히 삼키면 운영자는 안 눌린 것으로 읽는다. */
export async function guard(fn, failureLabel) {
    try {
        return await fn();
    } catch (e) {
        notify(failureLabel + ': ' + (e && e.message ? e.message : e), 'error');
        // 토스트는 message 한 줄뿐 — 화면 코드의 TypeError 도 stack 을 DevTools 에서 볼 수 있게 남긴다.
        console.error('[guard] ' + failureLabel, e);
        return undefined;
    }
}

export function esc(value) {
    return DOMUtils.escapeHtml(value);
}

export const instantOf = globalThis.QuviServerTime.instantOf;

export function el(id) {
    return document.getElementById(id);
}

/** 발화 상세 주소 — 앱 안의 Trace 화면(trace/trace-detail.js)이다. */
export function traceHref(workflowId) {
    return '/admin/trace/workflows/' + encodeURIComponent(workflowId);
}

/**
 * 새 일을 걸 DB Source 를 고르는 칸에 실을 것 — 활성인 것만. keepId 는 고치는 정의가 이미 가리키는 자리다: 비활성이어도 남겨야
 * 고치는 동안 칸이 다른 소스로 조용히 옮겨 서지 않는다. active 가 실리지 않은 항목은 활성으로 읽는다.
 */
export function pickableSources(sources, keepId) {
    return (sources || []).filter(s => s.active !== false
        || (keepId != null && String(s.universeSourceId) === String(keepId)));
}

/** 주소의 query 를 고친다 — web_quvi 는 브라우저 주소를, 앱은 frame-history 의 주소를. */
export function setQuery(patch) {
    const p = new URLSearchParams(frameLocation.search);
    Object.entries(patch).forEach(([k, v]) => {
        if (v === null || v === undefined || v === '') p.delete(k);
        else p.set(k, String(v));
    });
    // 쉼표는 query 에서 그대로 써도 되는 글자다 — `sort=name,desc` 가 `%2C` 로 읽기 어렵게 남지 않게.
    const qs = p.toString().replace(/%2C/gi, ',');
    frameHistory.replaceState(frameHistory.state, '', frameLocation.pathname + (qs ? '?' + qs : '') + frameLocation.hash);
}

// ── 저장하지 않은 변경 ──

/** 칸의 값 한 벌 — 끝 칸·체크박스·tags 칩까지. 지금 값이 저장된 값과 같은지 견주는 데 쓴다. */
export function fieldsState(...roots) {
    return JSON.stringify(roots.filter(Boolean).map(root => [
        Array.from(root.querySelectorAll('input, select, textarea'))
            .map(f => (f.type === 'checkbox' || f.type === 'radio' ? f.checked : f.value)),
        Array.from(root.querySelectorAll('[data-tag]')).map(n => n.getAttribute('data-tag'))
    ]));
}

/**
 * 글 파일 하나를 내려받는다 — web_quvi 는 blob 링크를 눌렀다. frame 은 파일을 저장하지 못해 호스트에 `ui/download-file` 로 넘긴다
 * (콘솔이 사람에게 묻고 저장한다). 호스트가 거절하거나 사람이 물리면 reject 한다.
 */
export function downloadText(filename, text, mime) {
    return downloadFile(filename, mime, text);
}

/**
 * 탭 줄(`[data-tab]` button 들)에 click·키보드를 걸고, 고른 탭을 주소에 적고 `[data-panel]` 판을 갈아 끼운다. 화면은 판을 채우는
 * 일만 `onActivate(tab)` 로 준다. 주소는 web_quvi 의 브라우저 주소 대신 frame-history 의 것이다.
 *
 * 탭 줄 안에 탭 줄이 서면 안쪽은 `param`(query 키)과 `panelAttr`(판 속성)을 바깥과 달리 준다 — 같으면 서로의 값과 판을 지운다.
 * storage: `'hash'` 는 `#<탭>`, `'query'` 는 `?tab=<탭>`(hash 를 화면이 따로 쓸 때). 첫 탭은 적지 않는다.
 * canActivate(tab): 거짓(또는 거짓으로 풀리는 Promise)이면 아무것도 바꾸지 않는다 — 미저장 확인처럼 옮기기 전에 묻는 자리.
 * fromAddress() 는 주소의 탭이 이 줄에 없으면 null 이다. paint(tab) 는 선택·판만 바꾸고 주소·canActivate·onActivate 는 부르지 않는다.
 */
export function bindTabs(strip, { panels, storage = 'hash', param = 'tab', panelAttr = 'data-panel', canActivate, onActivate }) {
    const buttons = () => Array.from(strip.querySelectorAll('[data-tab]'));
    const first = () => buttons()[0]?.getAttribute('data-tab');

    function fromAddress() {
        const tab = storage === 'query'
            ? new URLSearchParams(frameLocation.search).get(param)
            : decodeURIComponent(frameLocation.hash.replace(/^#/, ''));
        return tab && buttons().some(btn => btn.getAttribute('data-tab') === tab) ? tab : null;
    }

    // 기록을 쌓지 않는다 — 탭을 옮길 때마다 뒤로가기가 한 칸씩 늘면 화면을 떠나는 데 그만큼 눌러야 한다.
    function write(tab) {
        const value = tab === first() ? null : tab;
        if (storage === 'query') setQuery({ [param]: value });
        else frameHistory.replaceState(frameHistory.state, '', frameLocation.pathname + frameLocation.search + (value ? '#' + value : ''));
    }

    function paint(tab, moveFocus) {
        buttons().forEach(btn => {
            const on = btn.getAttribute('data-tab') === tab;
            btn.classList.toggle('tabs__tab--active', on);
            btn.setAttribute('aria-selected', on ? 'true' : 'false');
            // roving tabindex — Tab 한 번이 탭 줄 전체를 지나가고, 줄 안에서는 화살표로 옮긴다.
            btn.tabIndex = on ? 0 : -1;
            if (on && moveFocus) btn.focus();
        });
        panels.querySelectorAll('[' + panelAttr + ']').forEach(panel => {
            panel.hidden = panel.getAttribute(panelAttr) !== tab;
        });
    }

    // canActivate 가 없으면 await 없이 끝까지 간다 — 부른 쪽이 기다리지 않아도 판은 이미 바뀌어 있다.
    async function activate(tab, moveFocus) {
        if (canActivate && !await canActivate(tab)) return;
        write(tab);
        paint(tab, moveFocus);
        if (onActivate) await onActivate(tab);
    }

    function onKeydown(ev) {
        const keys = { ArrowLeft: -1, ArrowRight: 1 };
        const list = buttons();
        const at = list.indexOf(document.activeElement);
        if (at < 0) return;
        let next = null;
        if (ev.key in keys) next = (at + keys[ev.key] + list.length) % list.length;
        else if (ev.key === 'Home') next = 0;
        else if (ev.key === 'End') next = list.length - 1;
        if (next === null) return;
        ev.preventDefault();
        activate(list[next].getAttribute('data-tab'), true);
    }

    buttons().forEach(btn => btn.addEventListener('click', () => activate(btn.getAttribute('data-tab'))));
    strip.addEventListener('keydown', onKeydown);
    return { activate, paint, fromAddress, first };
}

// ── 켬/끔 스위치 ──

/**
 * 켬/끔 스위치의 markup. 부품은 `components/toggle.css` 의 `.toggle__switch` 를 그대로 쓴다 —
 * 이 repo 에 이미 있는 스위치라 여기서 새로 그리지 않는다.
 *
 * `<label>` 로 감싸는 것이 핵심이다: 그러면 <b>JS 없이 스스로 동작한다</b>. 알을 누르면 안의
 * 체크박스가 native 로 토글되고 `change` 가 흐르며, 켠 모양은 CSS 가 `:checked` 에서 직접
 * 그린다. 그래서 이 화면들에는 스위치를 위한 이벤트 코드가 한 줄도 없다.
 *
 * `attr` 은 `data-field`(모달) 또는 `data-key`(설정 화면)다 — 값을 읽는 자리가
 * 그 속성으로 컨트롤을 찾으므로, 체크박스 하나에만 붙인다. 읽는 자리가 없는 스위치(보기만 하는 칸)는 생략한다.
 *
 * `label`(aria-label)은 옆에 `<label for>` 가 없을 때만 준다 — 표 칸처럼 열 머리가 이름인 자리다. 옆에 이름이
 * 서 있으면(격자는 `.form__label`, 목록은 `.settings-switch__label`) 여기서 또 붙이면 같은 말이 두 벌이 된다.
 * `id` 도 그 `<label for>` 가 가리키려는 것이라, 이름이 옆에 없으면 생략해도 된다.
 */
export function switchControl({ id, attr, key, checked, disabled, label }) {
    return `<label class="toggle__switch">
        <input type="checkbox" class="toggle__input"${id ? ` id="${esc(id)}"` : ''}${attr ? ` ${esc(attr)}="${esc(key)}"` : ''}${
            checked ? ' checked' : ''}${disabled ? ' disabled' : ''}${label ? ` aria-label="${esc(label)}"` : ''}>
        <span class="toggle__track"></span>
        <span class="toggle__thumb"></span>
    </label>`;
}

/** 연결 시험 결과 한 줄. 성공에도 메시지가 있다 — 무엇으로 확인했는지가 진단의 값이다. */
export function testResultLine(result) {
    if (!result) return '';
    const ms = result.latencyMs != null ? ' (' + result.latencyMs + 'ms)' : '';
    const msg = result.message ? ' — ' + result.message : '';
    const warning = result.ok && result.warning ? ' — ' + result.warning : '';
    return (result.ok ? I18n.t('ops.test.connected') : I18n.t('ops.test.failed')) + ms + msg + warning;
}

/**
 * 시험 결과를 그 자리에 남긴다.
 *
 * 칩(`status-badge`)이 아니라 인라인 경고(`alert`)인 이유: 이 결과는 "통과/실패" 한 낱말이
 * 아니라 사유가 붙은 문장이다("연결 실패 (2103ms) — ORA-12541: TNS:no listener"). 칩은 한
 * 낱말이 앉는 자리라 문장을 넣으면 줄을 넘겨 뭉개진다. 토스트도 아닌 이유는 진단하는 사람이
 * 값을 고치는 동안 계속 보고 있어야 해서다 — 순간 알림은 그 사이에 사라진다.
 *
 * `note` 는 결과 뒤에 흐리게 붙는 한 줄이다 — 이 결과가 어느 값의 것이고 언제 걷히는지를 말하는 자리.
 */
export function showTestResult(node, result, note) {
    if (!node) return;
    // alert 는 flex 라 글과 덧말이 따로 칸이 되어 덧말이 좁은 칸에서 여러 줄로 꺾인다 — 한 칸에 담아 한 줄로 흐르게 한다.
    const line = document.createElement('span');
    line.textContent = testResultLine(result);
    if (note) {
        const tail = document.createElement('span');
        tail.className = 'alert__note';
        tail.textContent = note;
        line.appendChild(tail);
    }
    node.textContent = '';
    node.appendChild(line);
    // 붙기는 했으나 그대로는 못 쓰는 것이 있으면(warning) 성공이 아니라 경고다 — 초록이면 아무도 끝까지 읽지 않는다.
    const kind = !result || !result.ok ? 'alert--error' : result.warning ? 'alert--warning' : 'alert--success';
    node.className = 'alert alert--compact ' + kind;
    node.hidden = false;
}


// CSS.escape 가 없는 자리(시험의 작은 DOM)에서도 칸 이름으로 찾는다 — 칸 이름은 식별자라 그대로 써도 맞다.
function cssEscape(s) {
    return window.CSS && CSS.escape ? CSS.escape(s) : String(s);
}

// ── 모달 ──

/** 이 개수를 넘으면 넓은 컨테이너로 간다. 좁은 폼에 필드가 쌓이면 라벨만 보이는 기둥이 된다. */
const WIDE_FORM_FIELDS = 6;

const FOCUSABLE = 'a[href], button:not([disabled]), input:not([disabled]),'
    + ' select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';

/**
 * 폼 옆의 읽기 열 — 고르는 중에 그 선택이 무엇을 뜻하는지 보여 주는 자리(node 배선 편집: "이 node 가 받는 것").
 * 값이 바뀔 때마다 다시 그린다. 늦게 온 응답은 버린다 — 빠르게 두 번 바꾸면 앞 응답이 뒤에 도착해 옛 값을 덮는다.
 */
function wireAside(overlay, fields, aside) {
    const target = overlay.querySelector('[data-aside]');
    let seq = 0;
    let timer = null;
    const refresh = async () => {
        // 접힌 열은 그리지 않는다 — 열 때 그 순간의 값으로 그린다(접힌 채 값마다 서버를 부르지 않게).
        // render 가 없는 열은 칸을 담는 열이다(aside.fields) — 그릴 것이 없다.
        if (!aside.render || target.hidden) return;
        const mine = ++seq;
        try {
            const html = await aside.render(readForm(overlay, fields));
            if (mine === seq && document.contains(target)) {
                // 값이 바뀔 때마다 다시 그리므로, 사람이 끌어 둔 높이를 새 상자에 옮긴다 — 안 옮기면 한 글자마다 200px 로 돌아간다.
                const heights = [...target.querySelectorAll('.code-preview--resizable')].map(e => e.style.height);
                target.innerHTML = html;
                target.querySelectorAll('.code-preview--resizable').forEach((e, i) => { if (heights[i]) e.style.height = heights[i]; });
            }
        } catch (e) {
            if (mine === seq && document.contains(target)) {
                target.innerHTML = Loading.failHtml(e && e.message ? e.message : String(e));
            }
        }
    };
    overlay.addEventListener('change', () => {
        clearTimeout(timer);
        timer = setTimeout(refresh, 200);
    });
    if (aside.render) {
        target.innerHTML = Loading.html();
        refresh();
    }
    const toggle = overlay.querySelector('[data-aside-toggle]');
    if (!toggle) return;
    toggle.addEventListener('click', () => {
        const open = target.hidden;
        target.hidden = !open;
        // 열이 하나일 때는 폼 폭으로 — 넓은 모달에 폼만 서면 칸이 반 폭으로 눌린다.
        overlay.querySelector('.modal__columns').classList.toggle('modal__columns--solo', !open);
        const container = overlay.querySelector('.modal__container');
        container.classList.toggle('modal__container--wide', open);
        // 빈 이름은 classList 가 받지 않는다(DOMException) — 접힌 폭이 기본 폭이면 바꿀 것이 없다.
        if (toggle.dataset.closedSize) container.classList.toggle(toggle.dataset.closedSize, !open);
        toggle.setAttribute('aria-expanded', String(open));
        if (open && aside.render) {
            target.innerHTML = Loading.html();
            refresh();
        }
    });
}

/**
 * 필드 명세로 폼 모달을 띄운다. 반환값은 사람이 채운 값이거나, 취소했으면 null.
 *
 * aside: { render(values) → html | Promise<html>, toggle } — 폼 옆에 서는 읽기 열. 값이 바뀔 때마다 다시 그린다.
 * `toggle: { label }` 을 주면 열은 접힌 채 뜨고 머리줄(닫기 옆)의 토글이 열고 닫는다 — 늘 볼 필요는 없는 확인용 열.
 * 바닥에 두지 않는 이유: 바닥은 폼에 거는 조작(시험·저장)의 자리라, 보기를 바꾸는 손잡이가 끼면 같은 종류의 일로 읽힌다.
 * `aside: { fields: true, toggle, open }` 이면 열은 읽기 열이 아니라 칸을 담는 열이다 — `aside: true` 를 단 칸이 폼 대신 이 열에 선다
 * (자주 안 만지는 칸 — Trigger 의 노드 설정). 접힌 열의 칸도 값은 저장에 실린다. `open: true` 면 펼친 채 뜬다(칸에 이미 값이 있을 때 숨겨 두지 않게).
 *
 * notice: 폼 위에 서는 안내 한 줄(예: 이 값을 지금 왜 못 고치는가). 없으면 서지 않는다.
 *
 * submitNote: { text, tip } — 저장 단추 곁에 서는 짧은 글과 그 뒤의 i(저장이 곧 승인인 정의처럼, 누르는 순간 무엇이 되는지).
 * 단추 바로 옆이라야 누르기 전에 읽힌다 — 폼 위 notice 는 긴 폼에서 스크롤 밖이다.
 *
 * check: (values) → null | { error, field } | { warn } — 저장을 누를 때 값을 본다. error 는 모달 안에 알리고 닫지 않는다. field(칸 key)를
 * 주면 그 칸의 테두리를 붉히고 바닥 줄 문구에 그 칸으로 가는 손잡이를 단다. 사유 문장은 바닥 줄 한 곳에만 선다. warn 은 확인을 받고,
 * 취소하면 폼을 그대로 둔다(고치던 값이 날아가지 않게). 모달은 닫기 전에 이것을 거치므로 Enter 로 저장해도 같다.
 *
 * save: async (values) → 무엇이든 — 저장을 모달 안에서 돌린다. 도는 동안 저장 단추가 잠기고, 끝나야 닫히며 resolve 값은 values 다.
 * 던지면 사유를 모달 안에 띄우고 친 값을 든 채 남는다 — `notified` 가 붙은 오류(Branch 대화상자를 닫은 쓰기)는 경고가 이미 떴으니
 * 사유 없이 남는다. false 를 돌려주면 말없이 남는다(부른 쪽이 물은 확인을 사람이 물렸다). 사유 앞에는 failureLabel(없으면 "저장하지
 * 못했습니다")이 선다 — 사유를 받는 함수면 그것이 돌려준 문장이 선다(사유를 문장 가운데 넣는 key). 서버에 쓰는 폼은 이것을 쓴다 —
 * 닫고 나서 쓰면 거절당한 값이 사람 손을 떠난 뒤다.
 *
 * alsoSelect / alsoDeselect: ({ changed, values, value, checked }) → { 칸key: [value…] } — 한 칸의 선택이 다른 multiselect 칸의 값을 끌고 가는
 * 자리(node 를 고르면 그 agent 도 켜고, agent 를 끄면 그 agent 의 node 도 끈다). changed 는 방금 바뀐 칸의 key.
 * alsoSelect 가 돌려준 값은 켜기만, alsoDeselect 가 돌려준 값은 끄기만 한다 — 없는 칸·옵션은 건너뛴다.
 *
 * extraActions: [{ id, label, danger, run(values, message) }] — 바닥 왼쪽 손잡이(시험·삭제). run 이 `{ close: true }` 를 돌려주면 모달을 닫고
 * null 로 풀린다 — 창이 보던 것을 지운 뒤라 버릴지 묻지 않는다. 그 사실은 부른 쪽이 run 안에서 기억한다.
 *
 * fields: [{ key, label, type: 'text'|'password'|'number'|'select'|'multiselect'|'checkbox'|'textarea'|'code'|'sql'|'file'|'choice'|'segmented'|'time'|'picker'|'static'|'pairs'|'rows'|'tags'|'range',
 *            options: [{value,label,disabled}], hint, required, disabled, min, max (number 칸), visibleWhen(values),
 *            adapt(values), suggestions: [{value, note}] (text 칸), fill: {value(values), note} (text·number 칸), keepEmpty (글 칸) }]
 *
 * 비운 글 칸은 null 로 읽힌다 — "안 보냄" 이다. 부분 수정(null 은 그대로)으로 받는 서버에 비워 지우게 하려면 칸에
 * `keepEmpty: true` 를 준다. 그 칸은 비우면 '' 로 읽힌다.
 *
 * adapt 는 다른 칸의 값에 따라 같은 칸의 뜻이 바뀌는 자리(DB 종류마다 Database 칸이 project 가 되는 등)에 쓴다 —
 * `{label, hint, placeholder, required}` 중 바꿀 것만 돌려주면 나머지는 칸의 기본값이다. 값은 그대로 두고 이름표만 바꾼다.
 *
 * static 칸은 `html` 대신 `render(values)` 를 받을 수 있다 — 다른 칸이 바뀔 때마다 다시 그린다(고른 일정의 요약 등). `valueRow` 면 값 하나(긴 key·주소·
 * 여러 줄 명령)가 남는 폭을 쓰고 손잡이(복사 등)는 그 오른쪽 윗줄에 선다. 글 칸의 change 는 칸을 떠나야 흐르므로, 치는 글을 따라 읽는 풀이(규칙 글
 * 풀이 등)는 `onInput: true` 를 주어 글자마다 다시 그린다 — 서버에 묻는 render 는 같은 글이면 다시 묻지 않고 늦춰 묻는 일을 스스로 한다.
 *
 * choice 칸은 하나를 고르는 카드 줄(`.choice-list--row`)이다 — option 이 `{value, label, description}` 를 받는다. 고른 것에
 * 따라 아래 칸이 바뀌는 자리(무엇이 turn 을 시작하는가)에 쓴다. 선택지가 짧은 값 몇 개면 select 다.
 * `lines: true` 면 선택지 하나가 이름과 설명이 나란한 한 줄이다(`.choice-list--lines`) — 선택지가 대여섯이라 카드 줄이 두세 줄로
 * 꺾이는데, 설명을 읽어야 고를 수 있는 자리.
 *
 * 칸에 `panel`(제목)을 주면 같은 panel 을 단 이어진 칸이 제목 아래 한 판(`.form__panel`)으로 묶인다 — 판정할 것과 그 답처럼 함께 읽는
 * 칸을 그 뒤의 맥락 칸과 가른다. 판 안의 칸에 `panelBreak: true` 를 주면 그 칸부터 같은 제목 아래 새 판이다(읽을 것과 고를 것을 가를 때).
 *
 * 이어진 칸에 같은 `fold` 객체 `{title, openLabel, rows(values) → [{label, value}]}` 를 주면 한 상자로 접혀, 지금 값만 이름–값 줄로 서고
 * [openLabel] 을 누르면 그 자리에 칸이 펼쳐진다 — 저절로 채워져 대개 고칠 일이 없는 칸에 쓴다. 접힌 칸의 값도 저장에 실린다.
 *
 * 한 줄 입력(text 등) 칸에 `actions: [{id, label, reads, run({ values, group, result })}]` 를 주면 단추가 입력 곁에, 결과 줄(`result`)이 그 아래에
 * 선다. `reads` 는 결과가 기대는 칸의 key 들이다 — 그중 하나라도 고치면 결과를 걷는다. 옛 값의 「연결됨」이 새 값의 것으로 읽힌다.
 *
 * segmented 칸은 짧은 낱말 몇 개 중 하나를 고르는 `.segmented` 줄이다 — 설명이 없는 choice 이고, 고른 것에 따라 아래 칸이
 * 바뀌는 자리(얼마나 자주)에 쓴다. 값이 없으면 첫 option 이 골라진 채 선다.
 *
 * time 칸은 시·분 select 둘이 한 줄에 서는 하루 중 시각이다. 값은 `HH:MM`, 분은 `minuteStep`(기본 5) 간격이다 — 그 간격에
 * 없는 분이 값으로 오면 그 분도 option 에 넣어 값을 잃지 않는다.
 *
 * range 칸은 정수 눈금 위의 손잡이다 — `min`·`max`·`step` 과 눈금 아래 이름표 `ticks: [{label, danger}]`(min 부터 한 step 에 하나, 손잡이가
 * 서는 자리 바로 아래에 선다)를 받는다. 값은 글자 그대로다. 손잡이를 놓아야 change 가 흐르므로, 끄는 동안의 값을 보이려면 static 칸의 render 를 곁에 둔다.
 *
 * formClass 는 폼에 덧다는 class 다. 한 화면의 창에서만 칸 모양을 바꾸는 자리에 쓴다(그 화면 CSS 가 이 class 아래에서만 칠한다).
 *
 * multiselect 에 `chips: true` 를 주면 항목을 한 줄에 흘리는 알약(`.form__checklist--chips`)으로 그린다 — 요일처럼 짧은
 * 이름 열 개 안팎인 자리.
 *
 * static 칸은 값이 아니라 보여 주는 자리다 — `html`(이미 escape 된 markup)과 그 옆에 서는 `actions: [{id, label, danger, inline,
 * run({ values, group, message })}]` 를 받는다. 읽기에 안 잡힌다. group 은 그 칸의 node 라 run 이 자기 표시를 고칠 수 있다. `inline` 인
 * action 은 단추를 세우지 않는다 — html·render 가 `data-field-action="id"` 단추를 직접 둔다(그려진 것에 따라 단추가 있다 없다 할 때).
 *
 * fill 을 준 text·number 칸은 다른 칸이 바뀔 때마다 `value(values)` 로 채워진다(Endpoint 에서 만든 이름, 탐지기의 기본 상한 등).
 * 사람이 그 칸에 글을 치면 더 채우지 않고, 다 지우면 다시 채운다. 연 때 든 값은 사람이 준 값이라 덮지 않는다 — 다만 그때의 `value(values)`
 * 와 같으면 채운 값과 가를 수 없으니 채운 값으로 본다. 채운 값이 서 있는 동안 라벨 뒤에 `note` 가 선다 — 사람이 친 값이 아니라는 표시다.
 *
 * tags 칸의 `fill: {value(values) → 값 배열}` 도 같다 — 다른 칸이 바뀔 때마다 채운다(고른 탐지기가 적용할 tool 을 정할 때). 사람이 칩을 더하거나 빼면
 * 더 채우지 않고, 다 비우면 다시 채운다. 연 때 든 값은 사람이 준 값이다. 라벨 뒤 `note` 는 text·number 칸만 선다.
 *
 * suggestions 를 준 text 칸은 쉼표로 이어 적는 자동완성이 붙는다 — 쉼표 사이 글자로 후보를 거르고, 고르면 그 조각만 바뀐다.
 *
 * tags 칸은 여러 값을 하나씩 칩으로 감싸 쌓는 칸이다(메일 주소처럼 몇 개일지 모르는 짧은 값). Enter·쉼표·세미콜론이 친 값을 칩으로
 * 만들고, 붙여 넣은 여러 줄은 나뉘어 칩이 되고, 빈 칸에서 Backspace 는 마지막 칩을 지운다. 값은 문자열 배열이다(같은 값은 대소문자를
 * 가리지 않고 한 번) — 칩으로 안 만든 채 남은 글자도 저장에 실린다. `importFile: {label, accept, read(file) → Promise<string[]>}` 를
 * 주면 파일에서 값을 더하는 button 이 선다 — 파일에서 무엇을 값으로 집을지는 부르는 쪽이 정한다.
 *
 * file 칸은 `.upload` 부품(끌어 놓기 포함)이고 `accept`·`title`·`subtitle` 을 받는다. 값은 고른 `File` 하나거나 null 이다.
 *
 * pairs 칸은 이름·값 줄을 더하고 빼는 목록이다(`columns: {name, value, secret, storedPlaceholder}`·`addLabel` 로 이름표를 받는다). 값은
 * `[{name, value, secret}]` 이고 둘 다 빈 줄은 빠진다. `columns.secret` 을 주면 줄마다 비밀 스위치가 서고, 켠 줄의
 * 값 칸은 가려진다. `storedSecrets` 에 이름이 있는 비밀 줄은 값 칸이 `storedPlaceholder` 를 띄운 채 비어 선다 — 저장된 값을 화면에
 * 다시 싣지 않는다. 비밀 값을 어디로 보낼지는 부르는 쪽이 정한다.
 * rows 칸은 다른 칸이 정하는 줄마다 몇 칸을 채우는 작은 표다(조건 SQL 의 `:이름` 마다 종류·설명·기본값). `rowKey` 가 줄의 이름 칸,
 * `rowsFrom(values)` 가 지금 있어야 할 줄의 이름 목록, `columns: [{key, label, type:'text'|'select', options, narrow}]` 가 채울 칸이다(`narrow` 는 짧은 값 칸 — 옆 글 칸에 폭을 내준다).
 * 다른 칸이 바뀌면 줄을 다시 맞추되, 남는 줄의 값은 그대로 둔다. 값은 `[{[rowKey]: 이름, 칸key: 값…}]` 이고 `emptyLabel` 이 줄이
 * 없을 때 선다.
 *
 * multiselect 의 option 에 `group` 이 하나라도 있으면 묶음 체크리스트가 된다 — option 이
 * `{value, label, group, description, note, noteTone, noteTitle, href, disabled}` 을 받고(설명은 이름 아래 흐린 줄, note 는 꼬리표 — 경고색이고
 * `noteTone: 'neutral'` 이면 상태를 말하는 회색, `noteTitle` 은 꼬리표의 툴팁, `href` 를 주면 꼬리표가 새 탭으로 여는 링크,
 * `disabled` 는 고를 수 없는 줄 — 전체 선택·개수에 세지 않는다),
 * 묶음마다 전체 선택과 개수가 붙고, 위에 거르기 칸이 선다. 모달은 넓게 뜬다.
 *
 * picker 칸은 여럿을 찾아 고르는 칸이다 — 고른 것이 입력 안의 칩으로 서고, 글자를 치면 이름·설명·묶음으로 걸러진
 * 후보가 입력 아래 펼쳐진다. option 은 `{value, label, group, description}` 이고(group 은 후보와 칩의 꼬리표),
 * `missing: true` 인 option 은 후보에 안 서고 고른 값일 때만 빼는 칩으로 선다(지워진 대상). `placeholder` 가 빈 입력의 글이다.
 * 후보가 수십 개인데 저마다 고를지 따질 것이 아니라 몇 개를 집어 오는 자리(받는 곳)에 쓴다. 값은 고른 순서의 value 목록이다.
 *
 * 계약: 뜬 동안 포커스는 이 모달 안에 갇힌다. 열기 전에 포커스가 있던 자리로 닫으며 돌려준다 —
 * 키보드로 목록을 훑다 편집을 열었으면 닫은 뒤 그 행으로 돌아와야 한다.
 * 닫기(Esc·X·취소·배경)는 연 때의 값에서 하나라도 바뀌었으면 버릴지 먼저 묻는다. 배경은 누름과 뗌이 둘 다 배경일 때만 닫기다.
 * 저장이나 동작(extraActions·칸 actions)이 끝나기 전의 다음 저장·동작 클릭은 무시한다 — 닫기는 동작이 도는 동안에도 듣는다.
 */
export function formModal({ title, fields, values, submitLabel, submitNote, extraActions, aside, notice, alsoSelect, alsoDeselect, check, save, failureLabel, formClass, tall }) {
    return new Promise(resolve => {
        const restoreTo = document.activeElement;
        const overlay = document.createElement('div');
        overlay.className = 'modal modal--scroll';
        // 옆 열에 서는 칸은 폼의 칸 수에 세지 않는다 — 접힌 동안 폼이 길어 보일 이유가 없다.
        const sideFields = aside && aside.fields ? fields.filter(f => f.aside) : [];
        const mainFields = fields.filter(f => !sideFields.includes(f));
        const formSize = fields.some(isGroupedChecklist) ? ' modal__container--xl'
            // 코드 칸은 줄이 길다(JSON schema·prompt 본문) — 기본 폭이면 접힌 줄이 줄 번호와 어긋나 보인다.
            : fields.some(f => f.type === 'code') ? ' modal__container--xl'
            // 줄마다 여러 칸을 채우는 표(구독 인자의 종류·설명·기본값)는 기본 폭이면 글 칸이 좁아 설명이 잘린다.
            : fields.some(f => f.type === 'rows' && f.columns.length > 1) ? ' modal__container--xl'
            : (mainFields.length > WIDE_FORM_FIELDS ? ' modal__container--lg' : '');
        const hasToggle = !!(aside && aside.toggle);
        const asideClosed = hasToggle && !aside.open;
        // tall: 칸이 보였다 숨는 폼(종류에 따라 칸이 달라지는 규칙)은 높이를 고정해 종류를 바꿔도 머리와 고른 칸이 제자리에 있게 한다.
        const wide = (aside && !asideClosed ? ' modal__container--wide' : formSize) + (tall ? ' modal__container--tall' : '');
        // notice 는 문자열(info)이거나 `{text, type}` — 경고를 담는 자리(이 Universe 에 검토할 사람이 없다 등)는 색이 달라야 읽힌다.
        const note = typeof notice === 'string' ? { text: notice, type: 'info' } : notice;
        // 안내는 두 열 밖에 둔다 — 열 안에 들면 첫 칸을 차지해 폼이 오른쪽으로, 읽기 열이 아랫줄로 밀린다.
        const noteHtml = note && note.text ? `<div class="alert alert--${esc(note.type || 'info')} alert--compact">${esc(note.text)}</div>` : '';
        const form = `<form class="form${formClass ? ' ' + esc(formClass) : ''}" data-form>${fieldsMarkup(mainFields, values || {})}</form>`;
        const sideForm = sideFields.length ? `<div class="form">${sideFields.map(f => fieldMarkup(f, values || {})).join('')}</div>` : '';
        overlay.innerHTML = `
          <div class="modal__container${wide}" role="dialog" aria-modal="true" aria-label="${esc(title)}">
            <div class="modal__header modal__header--bar">
              <h2 class="modal__title">${esc(title)}</h2>
              ${hasToggle ? `<button type="button" class="button button--xs button--ghost modal__header-toggle" data-aside-toggle
                  aria-controls="formModalAside" aria-expanded="${!asideClosed}" data-closed-size="${esc(formSize.trim())}">${esc(aside.toggle.label)}</button>` : ''}
              <button type="button" class="modal__close" data-act="cancel" aria-label="${esc(I18n.t('ops.close'))}">&times;</button>
            </div>
            <div class="modal__body">
              ${noteHtml}${aside ? `<div class="modal__columns${asideClosed ? ' modal__columns--solo' : ''}${sideFields.length ? ' modal__columns--even' : ''}">${form}<aside class="modal__aside" id="formModalAside" data-aside${
                  sideFields.length ? '' : ' aria-live="polite"'}${asideClosed ? ' hidden' : ''}>${sideForm}</aside></div>` : form}
            </div>
            <div class="modal__footer modal__footer--message${(extraActions || []).length ? '' : ' modal__footer--message-inline'}">
              <p data-test-result hidden></p>
              <div class="modal__footer-left">${(extraActions || []).map(a =>
                  `<button type="button" class="button button--sm ${a.danger ? 'button--danger' : 'button--dark'}" data-extra="${esc(a.id)}">${esc(a.label)}</button>`).join('')}</div>
              <div class="modal__footer-right">
                ${submitNote ? `<span class="info-tip-head modal__footer-note">${esc(submitNote.text)}${infoTip(submitNote.tip)}</span>` : ''}
                <button type="button" class="button button--sm button--dark" data-act="cancel">${esc(I18n.t('ops.cancel'))}</button>
                <button type="button" class="button button--sm button--primary" data-act="submit">${esc(submitLabel || I18n.t('ops.save'))}</button>
              </div>
            </div>
          </div>`;
        document.body.appendChild(overlay);
        mountCodeFields(overlay, fields, values || {});
        mountSqlFields(overlay, fields);
        mountSuggestFields(overlay, fields);

        let busy = false;
        // 칸·바닥 동작과 저장은 같은 결과 줄에 쓴다 — 겹쳐 돌면 늦게 끝난 쪽이 먼저 끝난 결과를 덮는다.
        // busy 와 따로 두는 것은 닫기를 막지 않으려서다(연결 시험은 시간 제한까지 기다릴 수 있다).
        let acting = false;
        const runAction = async (button, run) => {
            if (busy || acting) return undefined;
            acting = true;
            rejected = undefined;
            try {
                return await Loading.button(button, Promise.resolve().then(run));
            } finally {
                acting = false;
            }
        };
        let initial = null;
        const close = value => {
            disposeCodeFields(overlay);
            disposeSqlFields(overlay);
            disposeSuggestFields(overlay);
            overlay.remove();
            // 열기 전 자리가 그 사이에 사라졌을 수 있다(목록을 다시 그린 뒤 등).
            if (restoreTo && document.contains(restoreTo)) restoreTo.focus();
            resolve(value);
        };
        const dismiss = async () => {
            if (busy) return;
            if (initial !== null && formSnapshot(overlay, fields) !== initial) {
                busy = true;
                try {
                    if (!await confirmDiscard()) return;
                } finally {
                    busy = false;
                }
            }
            close(null);
        };
        // 사유는 창 바닥 줄에 띄운다 — 본문 끝에 두면 긴 창에서 스크롤 밖이라, 저장을 눌러도 아무 일이 없는 것으로 읽힌다.
        // 바닥 왼쪽 손잡이가 없는 창은 사유가 [취소]·[저장] 과 한 줄에 서서, 줄이 서고 걷혀도 창 높이와 단추 자리가 그대로다.
        // 손잡이가 있는 창은 시험 결과(긴 문장)도 이 줄에 서므로 단추 위 한 줄을 다 쓴다. 칸을 아는 사유는 문장을 되풀이하지 않고
        // 그 칸의 테두리만 붉힌다. 창을 그 칸으로 옮기지는 않는다 — 보던 자리를 지키고 손잡이로 간다.
        const message = overlay.querySelector('[data-test-result]');
        // 바닥 줄이 지금 띄운 거절이 짚은 칸 — 칸을 짚지 않은 거절은 null, 거절이 아니면 undefined(칸·바닥 동작의 결과도 이 줄에 쓴다).
        let rejected;
        const clearFieldErrors = () => overlay.querySelectorAll('.form__group--error').forEach(g => g.classList.remove('form__group--error'));
        const showError = (text, fieldKey) => {
            const f = fieldKey ? fields.find(x => x.key === fieldKey) : null;
            const group = f ? overlay.querySelector(`[data-group="${cssEscape(fieldKey)}"]`) : null;
            message.textContent = text;
            message.className = 'alert alert--compact alert--error';
            message.hidden = false;
            rejected = group ? fieldKey : null;
            if (!group) return;
            group.classList.add('form__group--error');
            if (f.label) {
                const go = document.createElement('button');
                go.type = 'button';
                go.className = 'form__error-go';
                go.setAttribute('data-go-field', fieldKey);
                go.textContent = I18n.t('ops.form.goToField', f.label);
                message.append(' ', go);
            }
        };
        // 고치기 시작한 칸의 표시는 걷는다. 바닥 줄도 그 칸의 사유였으면 함께 걷는다.
        overlay.addEventListener('input', ev => {
            const group = ev.target.closest && ev.target.closest('.form__group--error');
            if (!group) return;
            if (message.querySelector(`[data-go-field="${cssEscape(group.getAttribute('data-group'))}"]`)) {
                message.hidden = true;
                rejected = undefined;
            }
            group.classList.remove('form__group--error');
        });
        // 통로처럼 칸의 구성을 바꾸는 선택이 바뀌면, 칸을 짚지 않은 거절과 숨은 칸을 짚은 거절은 걷는다 — 사라진 칸의 사유일 수
        // 있어, 남기면 새 구성으로도 저장되지 않는 줄 알고 망설인다. 아직 맞는 사유면 다음 [저장] 이 다시 띄운다.
        const dropStaleRejection = () => {
            if (rejected === undefined || message.hidden) return;
            const group = rejected === null ? null : overlay.querySelector(`[data-group="${cssEscape(rejected)}"]`);
            if (group && !group.hidden) return;
            message.hidden = true;
            rejected = undefined;
            if (group) group.classList.remove('form__group--error');
        };
        const shape = () => fields.map(f => {
            const group = overlay.querySelector(`[data-group="${cssEscape(f.key)}"]`);
            return group && group.hidden ? '0' : '1';
        }).join('');
        const submitButton = overlay.querySelector('[data-act="submit"]');
        const submit = async () => {
            if (busy || acting) return;
            const values = readForm(overlay, fields);
            message.hidden = true;
            rejected = undefined;
            clearFieldErrors();
            const verdict = check ? check(values) : null;
            if (verdict && verdict.error) return showError(verdict.error, verdict.field);
            busy = true;
            submitButton.disabled = true;
            try {
                if (verdict && verdict.warn && !await confirmAction(verdict.warn)) return;
                if (save && await Loading.button(submitButton, Promise.resolve().then(() => save(values))) === false) return;
                close(values);
            } catch (e) {
                const reason = e && e.message ? e.message : String(e);
                if (!(e && e.notified)) {
                    showError(typeof failureLabel === 'function' ? failureLabel(reason) : (failureLabel || I18n.t('ops.saveFailed')) + ': ' + reason);
                }
            } finally {
                busy = false;
                submitButton.disabled = false;
            }
        };
        closeOnBackdrop(overlay, dismiss);
        overlay.addEventListener('click', async ev => {
            const act = ev.target.getAttribute && ev.target.getAttribute('data-act');
            if (act === 'cancel') return dismiss();
            if (act === 'submit') return submit();
            const segment = ev.target.closest && ev.target.closest('[data-segment]');
            if (segment) return pickSegment(segment);
            const go = ev.target.closest && ev.target.closest('[data-go-field]');
            if (go) {
                const group = overlay.querySelector(`[data-group="${cssEscape(go.getAttribute('data-go-field'))}"]`);
                if (!group) return;
                group.scrollIntoView({ block: 'center' });
                // 라벨 뒤 i 는 건너뛴다 — 커서는 고칠 칸에 서야 한다.
                const control = visibleFocusables(group).find(n => !n.closest('.info-tip-head'));
                if (control) control.focus({ preventScroll: true });
                return;
            }
            const fieldAction = ev.target.closest && ev.target.closest('[data-field-action]');
            if (fieldAction) {
                const group = fieldAction.closest('[data-group]');
                const f = fields.find(x => x.key === group.getAttribute('data-group'));
                const action = f && (f.actions || []).find(a => a.id === fieldAction.getAttribute('data-field-action'));
                if (!action) return;
                const result = group.querySelector('[data-field-result]');
                const read = () => JSON.stringify((action.reads || []).map(key => readForm(overlay, fields)[key]));
                const before = read();
                await runAction(fieldAction, () => action.run({ values: readForm(overlay, fields), group, result, message }));
                // 도는 동안 값을 고쳤으면 막 온 결과는 이미 옛 값의 것이다.
                if (result && read() !== before) result.hidden = true;
                return;
            }
            const extraId = ev.target.getAttribute && ev.target.getAttribute('data-extra');
            if (extraId) {
                const handler = (extraActions || []).find(a => a.id === extraId);
                if (!handler) return;
                const outcome = await runAction(ev.target, () => handler.run(readForm(overlay, fields), overlay.querySelector('[data-test-result]')));
                if (outcome && outcome.close) close(null);
            }
        });
        overlay.addEventListener('keydown', ev => {
            // 칸이 먼저 먹은 키(자동완성의 고르기·닫기)는 저장·닫기·포커스 이동이 아니다.
            if (ev.defaultPrevented) return;
            if (ev.key === 'Escape') {
                ev.preventDefault();
                return dismiss();
            }
            // 한 줄 입력에서의 Enter 는 저장이다. textarea 는 줄바꿈이 본래 값이라 뺀다. 거르기 칸은
            // 값이 아니라 보기를 좁히는 칸이라, 거기서 Enter 로 저장되면 고르던 중에 모달이 닫힌다.
            if (ev.key === 'Enter' && ev.target.tagName === 'INPUT' && ev.target.type !== 'checkbox'
                    && !ev.target.hasAttribute('data-checklist-filter')) {
                ev.preventDefault();
                return submit();
            }
            if (ev.key === 'Tab') trapTab(overlay, ev);
        });
        // 체크박스가 다른 필드의 표시 여부를 가르는 자리(백엔드 선택 등)를 위한 훅.
        overlay.querySelectorAll('[data-field]').forEach(node => {
            node.addEventListener('change', () => {
                const before = shape();
                applyVisibility(overlay, fields);
                if (shape() !== before) dropStaleRejection();
            });
        });
        applyVisibility(overlay, fields);
        wireStaticRender(overlay, fields);
        overlay.querySelectorAll('.form__range-input').forEach(wireRange);
        overlay.querySelectorAll('[data-upload]').forEach(wireUpload);
        fields.filter(f => f.type === 'pairs').forEach(f => wirePairs(overlay, f));
        fields.filter(f => f.type === 'tags').forEach(f => wireTags(overlay, f));
        overlay.querySelectorAll('.form__checklist--grouped').forEach(wireGroupedChecklist);
        fields.filter(f => f.type === 'picker').forEach(f => wirePicker(overlay, f));
        if (alsoSelect || alsoDeselect) wireAlsoSelect(overlay, fields, alsoSelect, alsoDeselect);
        wireRowsFields(overlay, fields);
        wireFill(overlay, fields);
        wireTagsFill(overlay, fields);
        wireFolds(overlay, fields);
        wireFieldResults(overlay, fields);
        if (aside) wireAside(overlay, fields, aside);

        // 열자마자 첫 칸에 선다 — 안 그러면 키보드 사용자는 Tab 을 몇 번 눌러야 폼에 닿는지
        // 모른 채 시작한다(포커스가 body 에 있어 화면 어디에도 표시가 없다).
        const first = visibleFocusables(overlay).find(n => n.closest('[data-group]'));
        (first || submitButton).focus();
        // 배선이 끝난 뒤에 잰다 — 배선이 다시 그린 칸(rows 의 줄, 시각의 기본값)은 사람이 바꾼 것이 아니다.
        initial = formSnapshot(overlay, fields);
    });
}

// File 은 JSON 에서 {} 가 된다 — 고르기 전(null)과 고른 뒤는 그래도 갈린다.
function formSnapshot(root, fields) {
    return JSON.stringify(readForm(root, fields));
}

export function confirmDiscard() {
    if (typeof ConfirmDialog !== 'undefined' && ConfirmDialog.discard) return ConfirmDialog.discard();
    // 묻지 못했으면 버리지 않는다 — 고친 값이 말없이 사라지는 쪽이 더 나쁘다.
    console.error('confirmDiscard: ConfirmDialog is not loaded — kept the form open');
    return Promise.resolve(false);
}

function wireFill(overlay, fields) {
    const filled = fields.filter(f => f.fill && typeof f.fill.value === 'function');
    if (!filled.length) return;
    const inputOf = f => overlay.querySelector(`input[data-field="${cssEscape(f.key)}"]`);
    const showNote = (f, on) => {
        const note = overlay.querySelector(`[data-group="${cssEscape(f.key)}"] [data-fill-note]`);
        if (note) note.hidden = !on;
    };
    const fillOf = (f, values) => String(f.fill.value(values) ?? '');
    // 연 때 값이 있으면 사람이 준 값이다 — 덮지 않는다. 그때 채울 값과 같으면 손대지 않은 기본값이라 원천 칸을 따라간다.
    const opened = readForm(overlay, fields);
    filled.forEach(f => {
        const input = inputOf(f);
        if (!input || !input.value) return;
        if (input.value === fillOf(f, opened)) showNote(f, true);
        else input.setAttribute('data-typed', '');
    });
    overlay.addEventListener('input', ev => {
        const own = filled.find(f => ev.target === inputOf(f));
        if (own) {
            if (ev.target.value) ev.target.setAttribute('data-typed', '');
            else ev.target.removeAttribute('data-typed');
            showNote(own, false);
            return;
        }
        const values = readForm(overlay, fields);
        filled.forEach(f => {
            const input = inputOf(f);
            if (!input || input.hasAttribute('data-typed')) return;
            const next = fillOf(f, values);
            showNote(f, !!next);
            if (input.value === next) return;
            input.value = next;
            // 채운 값에 기대는 칸(이름에서 만드는 Alias 의 placeholder)이 사람이 친 것과 같이 따라온다.
            input.dispatchEvent(new Event('change', { bubbles: true }));
        });
    });
}

// wireFill 뒤에 건다 — 같은 input 에서 채운 값까지 읽어야 접힌 줄이 한 글자 늦지 않는다.
function wireFolds(overlay, fields) {
    foldsOf(fields).forEach((fold, i) => {
        const box = overlay.querySelector(`[data-fold="${i}"]`);
        if (!box) return;
        const summary = box.querySelector('[data-fold-summary]');
        const refresh = () => {
            if (summary.hidden) return;
            summary.innerHTML = fold.rows(readForm(overlay, fields)).map(r => `<div class="kv-list__row"><span class="kv-list__key">${
                esc(r.label)}</span><span class="kv-list__value">${esc(r.value || '—')}</span></div>`).join('');
        };
        overlay.addEventListener('input', refresh);
        overlay.addEventListener('change', refresh);
        refresh();
        const button = box.querySelector('[data-fold-open]');
        button.addEventListener('click', () => {
            const body = box.querySelector('[data-fold-fields]');
            summary.hidden = true;
            button.hidden = true;
            body.hidden = false;
            // 누른 단추가 사라진다 — 포커스를 옮기지 않으면 body 로 떨어져 Tab 이 창 밖에서 시작한다.
            const control = visibleFocusables(body).find(n => !n.closest('.info-tip-head'));
            if (control) control.focus();
        });
    });
}

function wireFieldResults(overlay, fields) {
    overlay.addEventListener('input', ev => {
        const key = ev.target.getAttribute && ev.target.getAttribute('data-field');
        fields.filter(f => (f.actions || []).some(a => (a.reads || []).includes(key))).forEach(f => {
            const result = overlay.querySelector(`[data-group="${cssEscape(f.key)}"] [data-field-result]`);
            if (result) result.hidden = true;
        });
    });
}

function wireTagsFill(overlay, fields) {
    const filled = fields.filter(f => f.type === 'tags' && f.fill && typeof f.fill.value === 'function');
    if (!filled.length) return;
    const rootOf = f => overlay.querySelector(`[data-field="${cssEscape(f.key)}"]`);
    const wanted = (f, values) => uniqueTags(f.fill.value(values) || []);
    const show = (root, values) => {
        root.querySelectorAll('[data-tag]').forEach(n => n.remove());
        const input = root.querySelector('[data-tags-input]');
        values.forEach(v => input.insertAdjacentHTML('beforebegin', tagMarkup(v)));
    };
    // 연 때 든 칩은 사람이 준 값이다 — 덮지 않는다.
    const opened = readForm(overlay, fields);
    filled.forEach(f => {
        const root = rootOf(f);
        if (!root) return;
        if (readTags(root).length) root.setAttribute('data-typed', '');
        else show(root, wanted(f, opened));
    });
    overlay.addEventListener('change', ev => {
        const own = filled.find(f => rootOf(f)?.contains(ev.target));
        if (own) {
            const root = rootOf(own);
            if (ev.target === root) {
                if (readTags(root).length) root.setAttribute('data-typed', '');
                else root.removeAttribute('data-typed');
            }
            return;
        }
        const values = readForm(overlay, fields);
        filled.forEach(f => {
            const root = rootOf(f);
            if (!root || root.hasAttribute('data-typed')) return;
            const next = wanted(f, values);
            if (JSON.stringify(readTags(root)) !== JSON.stringify(next)) show(root, next);
        });
    });
}

/**
 * 바꾼 칸마다 change 를 올린다 — 묶음 개수·표시 조건·옆 열이 사람이 누른 것과 같이 따라온다.
 * 훅은 사람이 누른 것에만 부른다: 올린 change 에 다시 부르면 훅끼리 서로 켜고 끄며 되돌린다(node → agent → 그 agent 의 node 전부).
 * 훅이 받는 value·checked 는 방금 누른 체크박스의 것이다.
 */
function wireAlsoSelect(overlay, fields, alsoSelect, alsoDeselect) {
    let syncing = false;
    const flip = (extra, checked) => Object.entries(extra || {}).flatMap(([key, list]) => {
        const node = overlay.querySelector(`[data-field="${cssEscape(key)}"]`);
        if (!node) return [];
        const want = new Set((list || []).map(String));
        return Array.from(node.querySelectorAll('input[type="checkbox"]:not([data-checklist-all])'))
            .filter(box => want.has(box.value) && box.checked !== checked);
    });
    overlay.addEventListener('change', ev => {
        const holder = ev.target.closest && ev.target.closest('[data-field]');
        if (!holder || syncing) return;
        const call = { changed: holder.getAttribute('data-field'), values: readForm(overlay, fields),
            value: ev.target.value, checked: ev.target.checked };
        const on = flip(alsoSelect && alsoSelect(call), true);
        const off = flip(alsoDeselect && alsoDeselect(call), false);
        on.forEach(box => { box.checked = true; });
        off.forEach(box => { box.checked = false; });
        syncing = true;
        try {
            on.concat(off).forEach(box => box.dispatchEvent(new Event('change', { bubbles: true })));
        } finally {
            syncing = false;
        }
    });
}

function mountCodeFields(root, fields, values) {
    // 앱은 Monaco 를 싣지 않는다 — code 칸은 처음부터 맨 textarea 다(web_quvi 가 편집기를 못 불러왔을 때의 그 모양, fieldMarkup).
    return;
}

function disposeCodeFields(root) {
    return;
}

/**
 * {@code type: 'sql'} 칸 — textarea 를 Semantic Layer 이름(model·element)이 후보로 뜨는 SQL 편집기로 바꾼다(Eval
 * 의 Gold SQL 과 같은 편집기). 후보는 {@code completionVersionId} 의 것이고, 없으면 SQL 키워드·함수만 뜬다.
 * 편집기가 textarea 에 값을 되써 두므로 읽기는 textarea 칸과 같다 — 못 떠도 textarea 로 입력할 수 있다.
 */
function mountSqlFields(root, fields) {
    // 앱은 Semantic Layer 자동완성 SQL 편집기(web_quvi semantic-layer/sections/expression-expr-editor.js)를 싣지 않는다 — sql 칸은
    // web_quvi 에서 편집기를 못 불러왔을 때처럼 textarea 로 남는다(값을 읽는 길은 같다).
    return;
}

const sqlFieldHeight = f => f.height || 200;

// SQL 편집기는 textarea 에 값을 되써 두기만 하고 change 를 올리지 않는다 — 칸을 떠날 때 올려 옆 열·표시 조건·rows 칸이 따라오게 한다.
function wireSqlChange(root) {
    root.addEventListener('focusout', ev => {
        const group = ev.target.closest && ev.target.closest('[data-group]');
        const area = group && group.querySelector('[data-sql-field]');
        if (!area || area.value === area.dataset.lastValue) return;
        area.dataset.lastValue = area.value;
        area.dispatchEvent(new Event('change', { bubbles: true }));
    });
}

function rowsMarkup(f, rows) {
    if (!rows.length) return `<p class="settings-hint">${esc(f.emptyLabel || I18n.t('ops.form.nothingToChoose'))}</p>`;
    const fill = c => c.type === 'select' ? '' : ` class="settings-table__fill${c.narrow ? ' settings-table__fill--narrow' : ''}"`;
    const head = `<tr><th>${esc(f.rowLabel || f.rowKey)}</th>${f.columns.map(c => `<th${fill(c)}>${esc(c.label)}</th>`).join('')}</tr>`;
    const body = rows.map(r => `<tr data-row="${esc(r[f.rowKey])}"><td><code>${esc(f.rowPrefix || '')}${esc(r[f.rowKey])}</code></td>${
        f.columns.map(c => {
            const v = r[c.key] ?? '';
            if (c.type === 'select') {
                return `<td><select class="settings-input" data-col="${esc(c.key)}" aria-label="${esc(c.label)}">${(c.options || []).map(o =>
                    `<option value="${esc(o.value)}"${String(o.value) === String(v) ? ' selected' : ''}>${esc(o.label ?? o.value)}</option>`).join('')}</select></td>`;
            }
            return `<td${fill(c)}><input type="text" class="settings-input" data-col="${esc(c.key)}" aria-label="${esc(c.label)}" value="${esc(v)}"></td>`;
        }).join('')}</tr>`).join('');
    return `<table class="settings-table settings-table--inputs"><thead>${head}</thead><tbody>${body}</tbody></table>`;
}

function readRows(f, node) {
    return Array.from(node.querySelectorAll('tr[data-row]')).map(tr => {
        const row = { [f.rowKey]: tr.getAttribute('data-row') };
        tr.querySelectorAll('[data-col]').forEach(input => {
            row[input.getAttribute('data-col')] = input.value === '' ? null : input.value;
        });
        return row;
    });
}

/** rows 칸의 줄을 다른 칸에 맞춘다 — 줄 이름이 그대로면 손대지 않는다(입력 중인 칸의 포커스를 지킨다). */
function wireRowsFields(overlay, fields) {
    const rowsFields = fields.filter(f => f.type === 'rows' && typeof f.rowsFrom === 'function');
    if (fields.some(f => f.type === 'sql')) wireSqlChange(overlay);
    if (!rowsFields.length) return;
    const sync = () => {
        const values = readForm(overlay, fields);
        rowsFields.forEach(f => {
            const node = overlay.querySelector(`[data-field="${cssEscape(f.key)}"]`);
            if (!node) return;
            const keys = f.rowsFrom(values) || [];
            const current = readRows(f, node);
            if (keys.join('\n') === current.map(r => r[f.rowKey]).join('\n')) return;
            const byKey = new Map(current.map(r => [r[f.rowKey], r]));
            node.innerHTML = rowsMarkup(f, keys.map(k => byKey.get(k) || { [f.rowKey]: k }));
        });
    };
    overlay.addEventListener('change', ev => {
        if (ev.target.closest && ev.target.closest('[data-rows-field]')) return;
        sync();
    });
    sync();
}

function disposeSqlFields(root) {
    root.querySelectorAll('[data-sql-field]').forEach(node => {
        if (node.sqlEditor) node.sqlEditor.dispose();
    });
}

function mountSuggestFields(root, fields) {
    // 앱은 열 자동완성(web_quvi semantic-layer/inputs/column-autocomplete.js)을 싣지 않는다 — 칸은 맨 입력으로 남는다.
    return;
}

// 드롭다운은 body 에 붙는다 — 떼지 않으면 모달이 닫힌 뒤에도 화면에 남는다.
function disposeSuggestFields(root) {
    root.querySelectorAll('input[data-field]').forEach(node => {
        if (node.suggestDetach) node.suggestDetach();
    });
}

function visibleFocusables(root) {
    return Array.from(root.querySelectorAll(FOCUSABLE)).filter(n => n.offsetParent !== null);
}

/** 뜬 모달 밖으로 Tab 이 새면 뒤에 깔린 화면을 눈에 안 보이는 채로 조작하게 된다. */
export function trapTab(overlay, ev) {
    const nodes = visibleFocusables(overlay);
    if (nodes.length === 0) return;
    const first = nodes[0];
    const last = nodes[nodes.length - 1];
    if (ev.shiftKey && document.activeElement === first) {
        ev.preventDefault();
        last.focus();
    } else if (!ev.shiftKey && document.activeElement === last) {
        ev.preventDefault();
        first.focus();
    }
}

function foldsOf(fields) {
    return [...new Set(fields.map(f => f.fold).filter(Boolean))];
}

function fieldsMarkup(list, values) {
    let html = '';
    const folds = foldsOf(list);
    for (let i = 0; i < list.length;) {
        const fold = list[i].fold;
        if (fold) {
            let last = i + 1;
            while (last < list.length && list[last].fold === fold) last++;
            html += `<section class="form__fold" data-fold="${folds.indexOf(fold)}" aria-label="${esc(fold.title)}">
                <div class="form__fold-head"><h3 class="form__label form__fold-title">${esc(fold.title)}</h3>
                    <button type="button" class="button button--xs button--dark" data-fold-open>${esc(fold.openLabel)}</button></div>
                <div class="kv-list form__fold-summary" data-fold-summary></div>
                <div class="form__fold-fields" data-fold-fields hidden>${list.slice(i, last).map(f => fieldMarkup(f, values)).join('')}</div>
            </section>`;
            i = last;
            continue;
        }
        const panel = list[i].panel;
        let end = i + 1;
        while (panel && end < list.length && list[end].panel === panel) end++;
        if (!panel) {
            html += fieldMarkup(list[i], values);
            i = end;
            continue;
        }
        const boxes = [];
        list.slice(i, end).forEach(f => {
            if (!boxes.length || f.panelBreak) boxes.push([]);
            boxes[boxes.length - 1].push(f);
        });
        // 라벨이 하나도 없는 판은 라벨 열을 두지 않는다 — 빈 열만큼 들여 서면 옆 판과 왼쪽 선이 어긋난다
        const box = fs => `<div class="form__panel${fs.some(f => f.label) ? '' : ' form__panel--plain'}">${fs.map(f => fieldMarkup(f, values)).join('')}</div>`;
        html += `<section class="form__panel-group" aria-label="${esc(panel)}"><h3 class="form__label form__panel-title">${esc(panel)}</h3>${boxes.map(box).join('')}</section>`;
        i = end;
    }
    return html;
}

function fieldMarkup(f, values) {
    const v = values[f.key];
    const id = 'f_' + f.key;
    let control;
    if (f.type === 'select') {
        control = `<select class="settings-input" id="${id}" data-field="${esc(f.key)}"${f.disabled ? ' disabled' : ''}>${
            (f.options || []).map(o => `<option value="${esc(o.value)}"${String(o.value) === String(v ?? '') ? ' selected' : ''}${o.disabled ? ' disabled' : ''}>${esc(o.label ?? o.value)}</option>`).join('')
        }</select>`;
    } else if (f.type === 'picker') {
        control = pickerMarkup(f, id, v);
    } else if (isGroupedChecklist(f)) {
        control = groupedChecklistMarkup(f, id, v);
    } else if (f.type === 'multiselect') {
        // 하나만 고르는 select 로 대신하지 않는다 — 여럿을 묶는 자리에서 그것은 값을 조용히
        // 하나로 깎는다. 그렇게 만들어진 것을 나중에 못 고치는 자리가 실제로 있다(범위 조립).
        const chosen = new Set((Array.isArray(v) ? v : []).map(String));
        const items = (f.options || []).map(o => `<label class="form__checklist-item">
                <input type="checkbox" value="${esc(o.value)}"${chosen.has(String(o.value)) ? ' checked' : ''}>
                <span>${esc(o.label ?? o.value)}</span>
            </label>`).join('');
        control = `<div class="form__checklist${f.chips ? ' form__checklist--chips' : ''}" id="${id}" data-field="${esc(f.key)}">${
            items || `<p class="settings-hint">${esc(I18n.t('ops.form.nothingToChoose'))}</p>`}</div>`;
    } else if (f.type === 'choice') {
        // 카드 전체가 label 이라 어디를 눌러도 고른다. 라디오는 접근성을 위해 남고 모양은 부품이 그린다.
        control = `<div class="choice-list ${f.lines ? 'choice-list--lines' : 'choice-list--row'}" id="${id}" data-field="${esc(f.key)}" role="radiogroup" aria-label="${esc(f.label)}">${
            (f.options || []).map(o => `<label class="choice-list__item">
                <input type="radio" class="choice-list__input" name="${id}" value="${esc(o.value)}"${String(o.value) === String(v ?? '') ? ' checked' : ''}>
                <span class="choice-list__mark"></span>
                <span class="choice-list__text"><span class="choice-list__title">${esc(o.label ?? o.value)}</span>${
                    o.description ? `<span class="choice-list__meta">${esc(o.description)}</span>` : ''}</span>
            </label>`).join('')}</div>`;
    } else if (f.type === 'segmented') {
        // 고른 값은 줄의 data-value 가 쥔다 — 누르면 pickSegment 가 바꾸고 change 를 올린다.
        const options = f.options || [];
        const current = String(v ?? (options[0] ? options[0].value : ''));
        control = `<div class="segmented" id="${id}" data-field="${esc(f.key)}" data-value="${esc(current)}" role="radiogroup" aria-label="${esc(f.label)}">${
            options.map(o => {
                const on = String(o.value) === current;
                return `<button type="button" class="segmented__option${on ? ' segmented__option--active' : ''}" role="radio" aria-checked="${on}" data-segment="${esc(o.value)}">${esc(o.label ?? o.value)}</button>`;
            }).join('')}</div>`;
    } else if (f.type === 'time') {
        control = timeMarkup(f, id, v);
    } else if (f.type === 'range') {
        control = rangeMarkup(f, id, v);
    } else if (f.type === 'static') {
        const body = f.render ? `<div class="form__static-body" data-static-body>${f.render(values)}</div>` : (f.html || '');
        control = `<div class="form__static${f.valueRow ? ' form__static--value' : ''}" id="${id}">${body}${(f.actions || []).filter(a => !a.inline).map(a =>
            `<button type="button" class="button button--xs ${a.danger ? 'button--danger' : 'button--dark'}" data-field-action="${esc(a.id)}">${esc(a.label)}</button>`).join('')}</div>`;
    } else if (f.type === 'checkbox') {
        control = switchControl({ id, attr: 'data-field', key: f.key, checked: v, disabled: f.disabled });
    } else if (f.type === 'file') {
        control = fileMarkup(f, id);
    } else if (f.type === 'textarea') {
        control = `<textarea class="form__textarea" id="${id}" data-field="${esc(f.key)}"${
            f.placeholder ? ` placeholder="${esc(f.placeholder)}"` : ''}>${esc(v ?? '')}</textarea>`;
    } else if (f.type === 'sql') {
        // 편집기는 늦게 뜬다 — textarea 가 처음부터 편집기 상자(높이, 위 margin 없음)로 서야 편집기가 들어올 때 창이 커져 아래 단추가 밀려나지 않는다.
        control = `<textarea class="form__textarea" id="${id}" data-field="${esc(f.key)}" data-sql-field style="height:${sqlFieldHeight(f)}px;margin-top:0">${esc(v ?? '')}</textarea>`;
    } else if (f.type === 'pairs') {
        control = pairsMarkup(f, id, v);
    } else if (f.type === 'tags') {
        control = tagsMarkup(f, id, v);
    } else if (f.type === 'rows') {
        control = `<div id="${id}" data-field="${esc(f.key)}" data-rows-field>${rowsMarkup(f, Array.isArray(v) ? v : [])}</div>`;
    } else if (f.type === 'code') {
        // 앱은 Monaco 를 싣지 않는다 — 코드 칸은 고정폭 textarea 다(mountCodeFields).
        control = `<textarea class="form__textarea form__textarea--code" id="${id}" data-field="${esc(f.key)}" spellcheck="false"${
            f.placeholder ? ` placeholder="${esc(f.placeholder)}"` : ''}${f.disabled ? ' disabled' : ''}>${esc(v ?? '')}</textarea>`;
    } else {
        control = `<input type="${['number', 'password', 'datetime-local', 'date'].includes(f.type) ? f.type : 'text'}"
            class="settings-input" id="${id}" data-field="${esc(f.key)}" value="${esc(v ?? '')}"
            ${f.placeholder ? `placeholder="${esc(f.placeholder)}"` : ''}${f.min != null ? ` min="${esc(f.min)}"` : ''}${
            f.max != null ? ` max="${esc(f.max)}"` : ''}${f.step != null ? ` step="${esc(f.step)}"` : ''}${f.disabled ? ' disabled' : ''}>`;
        if ((f.actions || []).length) {
            control = `<div class="form__beside">${control}${f.actions.map(a =>
                `<button type="button" class="button button--sm button--dark" data-field-action="${esc(a.id)}">${esc(a.label)}</button>`).join('')}</div>
                <div role="status"><p data-field-result hidden></p></div>`;
        }
    }
    // 켬/끔은 라벨과 한 줄에 선다 — 폭을 다 쓸 이유가 없는 컨트롤이다(form.css).
    const groupClass = 'form__group' + (f.type === 'checkbox' ? ' form__group--inline' : '');
    // 라벨 없는 칸은 윗칸에 딸린 표시다(고른 일정의 요약 등) — 빈 라벨을 세우면 그 사이만 한 줄 벌어진다.
    // 힌트는 라벨 뒤 i 로 간다 — 모르고 누르면 틀리는 것(덮어쓰기·삭제)과 지금 상태는 `hintShown` 으로 눈에 남긴다.
    // 라벨이 없는 칸은 i 를 걸 자리가 없어 눈에 남는다.
    const tipped = f.hint && f.label && !f.hintShown;
    return `<div class="${groupClass}" data-group="${esc(f.key)}">
        ${f.label ? `<div class="info-tip-head"><label class="form__label" for="${id}">${esc(f.label)}${f.required ? '<span class="form__required">*</span>' : ''}</label>${tipped ? infoTip(f.hint) : ''}${
            f.fill && f.fill.note ? `<span class="form__label-note" data-fill-note hidden>${esc(f.fill.note)}</span>` : ''}</div>` : ''}
        ${control}
        ${f.hint && !tipped ? `<p class="settings-hint">${esc(f.hint)}</p>` : ''}
    </div>`;
}

// 바의 채움과 눈금은 손잡이 가운데가 서는 자리에 맞춘다. 손잡이는 바 양 끝에서 제 폭의 반만큼 안쪽까지만 가므로(form.css 의
// --range-thumb), 눈금을 바 폭에 고르게 펴면 손잡이와 어긋난다.
function rangeMarkup(f, id, v) {
    const ticks = f.ticks || [];
    const min = Number(f.min ?? 0);
    const step = Number(f.step ?? 1);
    const value = v ?? f.min ?? 0;
    return `<div class="form__range">
        <input type="range" class="form__range-input" id="${id}" data-field="${esc(f.key)}" value="${esc(value)}"${
            f.min != null ? ` min="${esc(f.min)}"` : ''}${f.max != null ? ` max="${esc(f.max)}"` : ''}${
            f.step != null ? ` step="${esc(f.step)}"` : ''}${f.disabled ? ' disabled' : ''} style="--range-ratio:${rangeRatio(value, f.min, f.max)}">
        ${ticks.length ? `<div class="form__range-ticks" aria-hidden="true">${ticks.map((t, i) =>
            `<span class="form__range-tick${t.danger ? ' form__range-tick--danger' : ''}${Number(value) === min + i * step ? ' form__range-tick--current' : ''}"
                   style="--tick-at:${rangeRatio(min + i * step, f.min, f.max)}" data-tick="${min + i * step}">${esc(t.label)}</span>`).join('')}</div>` : ''}
    </div>`;
}

function rangeRatio(value, min, max) {
    const lo = Number(min ?? 0);
    const hi = Number(max ?? 100);
    return hi > lo ? Math.min(1, Math.max(0, (Number(value) - lo) / (hi - lo))) : 0;
}

// change 는 손잡이를 놓아야 흐른다. 끄는 동안에도 채움과 지금 눈금이 손잡이를 따라가게 input 에서 고친다.
function wireRange(input) {
    const ticks = input.parentElement.querySelectorAll('[data-tick]');
    input.addEventListener('input', () => {
        input.style.setProperty('--range-ratio', rangeRatio(input.value, input.min || 0, input.max || 100));
        ticks.forEach(t => t.classList.toggle('form__range-tick--current', t.getAttribute('data-tick') === String(Number(input.value))));
    });
}

// 라벨의 for 는 시 select 를 가리킨다 — 감싼 div 를 가리키면 라벨을 눌러도 아무 데도 서지 않는다.
function timeMarkup(f, id, v) {
    const [h, m] = String(v ?? '').split(':').map(Number);
    const step = f.minuteStep || 5;
    const minutes = Array.from({ length: Math.ceil(60 / step) }, (_, i) => i * step);
    if (Number.isInteger(m) && m >= 0 && m < 60 && !minutes.includes(m)) minutes.push(m);
    minutes.sort((a, b) => a - b);
    const pad = n => String(n).padStart(2, '0');
    const option = (n, current, key) => `<option value="${n}"${n === current ? ' selected' : ''}>${esc(I18n.t(key, pad(n)))}</option>`;
    return `<div class="form__time" data-field="${esc(f.key)}">
        <select class="settings-input" id="${id}" data-time="hour" aria-label="${esc(I18n.t('ops.form.hour'))}">${
            Array.from({ length: 24 }, (_, n) => option(n, h, 'ops.form.hourOption')).join('')}</select>
        <select class="settings-input" data-time="minute" aria-label="${esc(I18n.t('ops.form.minute'))}">${
            minutes.map(n => option(n, m, 'ops.form.minuteOption')).join('')}</select>
    </div>`;
}

/** segmented 칸의 한 칸을 누름 — 고른 값을 옮기고 change 를 올려 표시 조건·옆 열이 따라오게 한다. */
function pickSegment(button) {
    const holder = button.closest('[data-field]');
    const value = button.getAttribute('data-segment');
    if (!holder || holder.getAttribute('data-value') === value) return;
    holder.setAttribute('data-value', value);
    holder.querySelectorAll('[data-segment]').forEach(b => {
        const on = b === button;
        b.classList.toggle('segmented__option--active', on);
        b.setAttribute('aria-checked', String(on));
    });
    holder.dispatchEvent(new Event('change', { bubbles: true }));
}

const UPLOAD_ICON ='<svg class="upload__icon" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">'
    + '<path stroke-linecap="round" stroke-linejoin="round" stroke-width="2"'
    + ' d="M7 16a4 4 0 01-.88-7.903A5 5 0 1115.9 6L16 6a5 5 0 011 9.9M15 13l-3-3m0 0l-3 3m3-3v12"/></svg>';

// 고르는 단추는 label 이 아니라 button 이다 — input 은 숨어 있어 label 로는 Tab 이 닿지 않는다.
function fileMarkup(f, id) {
    return `<div class="upload" data-upload>
        <div class="upload__inner">
          <div class="upload__icon-circle">${UPLOAD_ICON}</div>
          <label class="upload__label" for="${id}">${
              f.title ? `<span class="upload__title">${esc(f.title)}</span>` : ''}${
              f.subtitle ? `<p class="upload__subtitle">${esc(f.subtitle)}</p>` : ''}</label>
          <input type="file" class="upload__input" id="${id}" data-field="${esc(f.key)}"${f.accept ? ` accept="${esc(f.accept)}"` : ''}>
          <button type="button" class="upload__select-btn" data-upload-pick>${esc(I18n.t('ops.form.chooseFile'))}</button>
          <p class="upload__subtitle" data-upload-name hidden></p>
        </div>
      </div>`;
}

/** 고른 파일 이름을 보이고, 끌어 놓은 파일을 input 에 얹는다. 받는 형식은 input 의 accept 가 정본이다. */
function wireUpload(area) {
    const input = area.querySelector('input[type="file"]');
    const name = area.querySelector('[data-upload-name]');
    const show = () => {
        const file = input.files && input.files[0];
        name.textContent = file ? file.name : '';
        name.hidden = !file;
    };
    area.querySelector('[data-upload-pick]').addEventListener('click', () => input.click());
    input.addEventListener('change', show);
    ['dragenter', 'dragover'].forEach(type => area.addEventListener(type, ev => {
        ev.preventDefault();
        area.classList.add('upload--dragover');
    }));
    ['dragleave', 'drop'].forEach(type => area.addEventListener(type, ev => {
        ev.preventDefault();
        area.classList.remove('upload--dragover');
    }));
    area.addEventListener('drop', ev => {
        const file = ev.dataTransfer && ev.dataTransfer.files && ev.dataTransfer.files[0];
        if (!file) return;
        const accepted = (input.accept || '').split(',').map(x => x.trim().toLowerCase()).filter(x => x.startsWith('.'));
        if (accepted.length && !accepted.some(ext => file.name.toLowerCase().endsWith(ext))) {
            notify(I18n.t('ops.form.fileNotAccepted', accepted.join(', ')), 'error');
            return;
        }
        const dt = new DataTransfer();
        dt.items.add(file);
        input.files = dt.files;
        input.dispatchEvent(new Event('change', { bubbles: true }));
    });
}

// ── 이름·값 줄 목록 (pairs) ──

function pairRowMarkup(f, row) {
    const cols = f.columns || {};
    const secret = !!(cols.secret && row.secret);
    const stored = secret && (f.storedSecrets || []).some(n => n.toLowerCase() === String(row.name || '').toLowerCase());
    const value = secret ? '' : (row.value ?? '');
    const placeholder = stored ? (cols.storedPlaceholder || '') : (cols.valuePlaceholder || '');
    return `<div class="form__pairs-row" data-pair>
        <input type="text" class="settings-input" data-pair-name value="${esc(row.name ?? '')}" aria-label="${esc(cols.name || '')}"${
            cols.namePlaceholder ? ` placeholder="${esc(cols.namePlaceholder)}"` : ''}>
        <input type="${secret ? 'password' : 'text'}" class="settings-input" data-pair-value value="${esc(value)}"
               aria-label="${esc(cols.value || '')}" autocomplete="off"${placeholder ? ` placeholder="${esc(placeholder)}"` : ''}>
        ${cols.secret ? `<label class="toggle__switch" title="${esc(cols.secret)}">
            <input type="checkbox" class="toggle__input" data-pair-secret aria-label="${esc(cols.secret)}"${secret ? ' checked' : ''}>
            <span class="toggle__track"></span><span class="toggle__thumb"></span></label>` : ''}
        <button type="button" class="button button--xs button--ghost" data-pair-remove aria-label="${esc(I18n.t('ops.delete'))}">&times;</button>
    </div>`;
}

function pairsMarkup(f, id, value) {
    const cols = f.columns || {};
    const rows = Array.isArray(value) && value.length ? value : [{}];
    return `<div class="form__pairs${cols.secret ? ' form__pairs--secret' : ''}" id="${id}" data-field="${esc(f.key)}">
        <div class="form__pairs-head" aria-hidden="true"><span>${esc(cols.name || '')}</span><span>${esc(cols.value || '')}</span>${
            cols.secret ? `<span>${esc(cols.secret)}</span>` : ''}<span></span></div>
        <div class="form__pairs-rows" data-pair-rows>${rows.map(r => pairRowMarkup(f, r)).join('')}</div>
        <button type="button" class="button button--xs button--dark form__pairs-add" data-pair-add>${esc(f.addLabel || '+')}</button>
    </div>`;
}

/** 줄 더하기·빼기와 비밀 스위치 — 스위치를 켜면 값 칸이 가려지고, 끄면 다시 보인다(친 값은 그대로 둔다). */
function wirePairs(overlay, f) {
    const root = overlay.querySelector(`[data-field="${cssEscape(f.key)}"]`);
    if (!root) return;
    const rows = root.querySelector('[data-pair-rows]');
    const changed = () => root.dispatchEvent(new Event('change', { bubbles: true }));
    root.addEventListener('click', ev => {
        if (ev.target.closest('[data-pair-add]')) {
            rows.insertAdjacentHTML('beforeend', pairRowMarkup(f, {}));
            rows.lastElementChild.querySelector('[data-pair-name]').focus();
            changed();
        } else if (ev.target.closest('[data-pair-remove]')) {
            ev.target.closest('[data-pair]').remove();
            if (!rows.querySelector('[data-pair]')) rows.insertAdjacentHTML('beforeend', pairRowMarkup(f, {}));
            changed();
        }
    });
    root.addEventListener('change', ev => {
        if (!ev.target.hasAttribute('data-pair-secret')) return;
        const input = ev.target.closest('[data-pair]').querySelector('[data-pair-value]');
        input.type = ev.target.checked ? 'password' : 'text';
    });
}

function readPairs(node) {
    return Array.from(node.querySelectorAll('[data-pair]')).map(row => {
        const secret = row.querySelector('[data-pair-secret]');
        return {
            name: row.querySelector('[data-pair-name]').value.trim(),
            value: row.querySelector('[data-pair-value]').value,
            secret: !!(secret && secret.checked)
        };
    }).filter(p => p.name !== '' || p.value !== '');
}

// ── 칩으로 쌓는 값 (tags) ──

const TAG_SPLIT = /[\s,;]+/;

function tagMarkup(value, removable = true) {
    return `<span class="form__tag" data-tag="${esc(value)}"><span class="form__tag-text">${esc(value)}</span>${removable ? `<button type="button"
        class="form__tag-remove" data-tag-remove aria-label="${esc(I18n.t('ops.form.tagRemove', value))}">&times;</button>` : ''}</span>`;
}

// label 의 for 는 안의 input 을 가리킨다 — 라벨을 누르면 칠 자리에 선다.
function tagsMarkup(f, id, value) {
    const tags = Array.isArray(value) ? value : [];
    const importer = f.importFile;
    const off = !!f.disabled;
    return `<div class="form__tags${off ? ' form__tags--disabled' : ''}" data-field="${esc(f.key)}">
        <div class="form__tags-box" data-tags-box>${tags.map(v => tagMarkup(v, !off)).join('')}<input type="text" class="form__tags-input" id="${id}"
            data-tags-input autocomplete="off"${f.placeholder ? ` placeholder="${esc(f.placeholder)}"` : ''}${off ? ' disabled' : ''}></div>${importer ? `
        <div class="form__tags-bar">
            <button type="button" class="button button--xs button--dark" data-tags-import>${esc(importer.label)}</button>
            <input type="file" data-tags-file hidden${importer.accept ? ` accept="${esc(importer.accept)}"` : ''}>
        </div>` : ''}
    </div>`;
}

/**
 * 모달 밖(설정 카드의 줄)에 세우는 tags 칸 — formModal 의 tags 칸과 같은 부품·같은 키 조작이다. markup 을 넣은 뒤
 * {@code tagsControl.wire(root, key)} 로 살리고 {@code tagsControl.read(root, key)} 로 읽는다.
 */
export function tagsControl({ id, key, value, placeholder, disabled }) {
    return tagsMarkup({ key, placeholder, disabled }, id, value);
}
tagsControl.wire = (root, key) => {
    const node = root.querySelector(`[data-field="${cssEscape(key)}"]`);
    if (node && !node.querySelector('[data-tags-input]').disabled) wireTags(root, { key });
};
tagsControl.read = (root, key) => {
    const node = root.querySelector(`[data-field="${cssEscape(key)}"]`);
    return node ? readTags(node) : [];
};

function readTags(node) {
    const values = Array.from(node.querySelectorAll('[data-tag]')).map(t => t.getAttribute('data-tag'));
    const pending = node.querySelector('[data-tags-input]').value.split(TAG_SPLIT).filter(Boolean);
    return uniqueTags(values.concat(pending));
}

function uniqueTags(values) {
    const seen = new Set();
    return values.map(v => String(v).trim()).filter(v => {
        const k = v.toLowerCase();
        if (!v || seen.has(k)) return false;
        seen.add(k);
        return true;
    });
}

function wireTags(overlay, f) {
    const root = overlay.querySelector(`[data-field="${cssEscape(f.key)}"]`);
    if (!root) return;
    const box = root.querySelector('[data-tags-box]');
    const input = root.querySelector('[data-tags-input]');
    const changed = () => root.dispatchEvent(new Event('change', { bubbles: true }));
    const add = values => {
        const have = new Set(Array.from(box.querySelectorAll('[data-tag]')).map(t => t.getAttribute('data-tag').toLowerCase()));
        const fresh = uniqueTags(values).filter(v => !have.has(v.toLowerCase()));
        fresh.forEach(v => input.insertAdjacentHTML('beforebegin', tagMarkup(v)));
        if (fresh.length) changed();
        return fresh.length;
    };
    const commit = () => {
        const parts = input.value.split(TAG_SPLIT).filter(Boolean);
        input.value = '';
        add(parts);
    };
    input.addEventListener('keydown', ev => {
        if (ev.key === 'Enter' && ev.isComposing) {
            // 조합 중의 Enter 는 글자를 확정할 뿐이다 — 모달까지 올라가면 저장된다.
            ev.stopPropagation();
            return;
        }
        if ((ev.key === 'Enter' || ev.key === ',' || ev.key === ';') && input.value.trim() !== '') {
            // 모달은 막힌 Enter 를 저장으로 읽지 않는다. 빈 칸의 Enter 는 그대로 저장이다.
            ev.preventDefault();
            commit();
        } else if (ev.key === 'Backspace' && input.value === '') {
            const last = input.previousElementSibling;
            if (last && last.hasAttribute('data-tag')) {
                last.remove();
                changed();
            }
        }
    });
    input.addEventListener('paste', ev => {
        const text = ev.clipboardData && ev.clipboardData.getData('text');
        if (!text || !TAG_SPLIT.test(text.trim())) return;
        ev.preventDefault();
        add((input.value + text).split(TAG_SPLIT));
        input.value = '';
    });
    input.addEventListener('blur', commit);
    box.addEventListener('click', ev => {
        const remove = ev.target.closest('[data-tag-remove]');
        if (remove) {
            remove.closest('[data-tag]').remove();
            changed();
        }
        input.focus();
    });
    const importer = f.importFile;
    if (!importer) return;
    const file = root.querySelector('[data-tags-file]');
    root.querySelector('[data-tags-import]').addEventListener('click', () => file.click());
    file.addEventListener('change', async () => {
        const picked = file.files && file.files[0];
        file.value = '';
        if (!picked) return;
        const values = await guard(() => importer.read(picked), I18n.t('ops.form.tagsImportFailed'));
        if (values === undefined) return;
        const count = add(values || []);
        notify(count ? I18n.t('ops.form.tagsImported', count) : I18n.t('ops.form.tagsImportedNone'), count ? 'success' : 'warning');
    });
}

function isGroupedChecklist(f) {
    return f.type === 'multiselect' && (f.options || []).some(o => o.group);
}

/** 묶음은 option 이 처음 나온 순서대로 선다 — 순서는 부르는 쪽이 option 을 정렬해 정한다. */
function groupedChecklistMarkup(f, id, value) {
    const chosen = new Set((Array.isArray(value) ? value : []).map(String));
    const groups = new Map();
    (f.options || []).forEach(o => {
        const name = o.group || I18n.t('ops.form.otherGroup');
        if (!groups.has(name)) groups.set(name, []);
        groups.get(name).push(o);
    });
    const sections = Array.from(groups, ([name, options]) => `<section class="form__checklist-group">
            <label class="form__checklist-group-head">
                <input type="checkbox" data-checklist-all>
                <span>${esc(name)}</span>
                <span class="form__checklist-group-count" data-checklist-count></span>
            </label>
            ${options.map(o => checklistItemMarkup(o, chosen)).join('')}
        </section>`).join('');
    return `<div class="form__checklist form__checklist--grouped" id="${id}" data-field="${esc(f.key)}">
            <div class="form__checklist-bar">
                <input type="search" class="settings-input form__checklist-filter" data-checklist-filter
                       placeholder="${esc(I18n.t('ops.form.filterPlaceholder'))}" aria-label="${esc(I18n.t('ops.form.filterLabel', f.label))}">
                <span class="form__checklist-total" data-checklist-total></span>
            </div>
            ${sections}
            <p class="settings-hint form__checklist-none" data-checklist-none hidden>${esc(I18n.t('ops.form.nothingMatches'))}</p>
        </div>`;
}

function checklistItemMarkup(o, chosen) {
    const label = o.label ?? o.value;
    const haystack = (label + ' ' + (o.description || '')).toLowerCase();
    // 설명 전문은 title 로 싣는다 — data-tooltip 은 ::after 라 스크롤하는 목록 상자에 잘린다.
    return `<label class="form__checklist-item" data-checklist-text="${esc(haystack)}">
            <input type="checkbox" value="${esc(o.value)}"${chosen.has(String(o.value)) ? ' checked' : ''}${o.disabled ? ' disabled' : ''}>
            <span class="form__checklist-text">
                <span class="form__checklist-name">${esc(label)}${o.note
                    ? ` <${o.href ? `a href="${esc(o.href)}" target="_blank" rel="noopener"` : 'span'} class="pill pill--${
                        o.noteTone === 'neutral' ? 'neutral' : 'amber'}"${o.noteTitle ? ` title="${esc(o.noteTitle)}"` : ''}>${
                        esc(o.note)}</${o.href ? 'a' : 'span'}>` : ''}</span>
                ${o.description ? `<span class="form__checklist-desc" title="${esc(o.description)}">${
                    esc(o.description)}</span>` : ''}
            </span>
        </label>`;
}

const PICKER_ICONS = {
    search: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><circle cx="11" cy="11" r="7"/><path d="m20 20-3.5-3.5"/></svg>',
    plus: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M12 5v14M5 12h14"/></svg>',
    check: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" aria-hidden="true"><path d="m5 12 5 5 9-10"/></svg>',
    x: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" aria-hidden="true"><path d="M6 6l12 12M18 6 6 18"/></svg>',
};

// 칩은 wirePicker 가 그린다 — 처음 고른 값은 data-picker-initial 에 싣는다.
function pickerMarkup(f, id, value) {
    const chosen = (Array.isArray(value) ? value : []).map(String);
    const empty = !(f.options || []).some(o => !o.missing);
    return `<div class="form__picker" data-field="${esc(f.key)}" data-picker-initial="${esc(JSON.stringify(chosen))}">
            <div class="form__picker-combo">
                <div class="form__picker-field" data-picker-field>
                    <span class="form__picker-icon">${PICKER_ICONS.search}</span>
                    <input type="text" class="form__picker-input" id="${id}" data-picker-input role="combobox"
                           aria-autocomplete="list" aria-expanded="false" aria-controls="${id}_list" autocomplete="off" spellcheck="false"
                           data-placeholder="${esc(f.placeholder || I18n.t('ops.form.picker.placeholder'))}"${empty ? ' disabled' : ''}>
                </div>
                <ul class="form__picker-list" id="${id}_list" role="listbox" data-picker-list hidden></ul>
            </div>
            <p class="form__picker-count" data-picker-count>${empty ? esc(I18n.t('ops.form.nothingToChoose')) : ''}</p>
        </div>`;
}

/** 칩·후보·키보드(↑↓ Enter Esc Backspace)를 건다. 고른 것이 바뀌면 칸에 change 를 올린다 — 표시 조건·옆 열이 따라온다. */
function wirePicker(overlay, f) {
    const root = overlay.querySelector(`.form__picker[data-field="${cssEscape(f.key)}"]`);
    if (!root) return;
    const field = root.querySelector('[data-picker-field]');
    const input = root.querySelector('[data-picker-input]');
    const list = root.querySelector('[data-picker-list]');
    const count = root.querySelector('[data-picker-count]');
    const options = f.options || [];
    const byValue = new Map(options.map(o => [String(o.value), o]));
    const candidates = options.filter(o => !o.missing);
    const chosen = JSON.parse(root.getAttribute('data-picker-initial') || '[]');
    let matches = [];
    let active = -1;

    const changed = () => root.dispatchEvent(new Event('change', { bubbles: true }));
    const renderChips = () => {
        field.querySelectorAll('[data-picker-chip]').forEach(n => n.remove());
        chosen.forEach(value => {
            const o = byValue.get(value) || { value, label: value, missing: true };
            const label = o.label ?? o.value;
            const chip = document.createElement('span');
            chip.className = 'form__picker-chip' + (o.missing ? ' form__picker-chip--missing' : '');
            chip.setAttribute('data-picker-chip', value);
            chip.title = [o.group, label, o.description].filter(Boolean).join(' · ');
            chip.innerHTML = `${o.group ? `<span class="form__picker-chip-group">${esc(o.group)}</span>` : ''}<span class="form__picker-chip-name">${esc(label)}</span>`
                + `<button type="button" class="form__picker-chip-remove" aria-label="${esc(I18n.t('ops.form.picker.remove', label))}">${PICKER_ICONS.x}</button>`;
            chip.querySelector('button').addEventListener('click', ev => {
                ev.stopPropagation();
                chosen.splice(chosen.indexOf(value), 1);
                renderChips();
                changed();
                input.focus();
            });
            field.insertBefore(chip, input);
        });
        input.placeholder = chosen.length ? '' : input.getAttribute('data-placeholder');
        if (candidates.length) count.textContent = chosen.length ? I18n.t('ops.form.picker.count', chosen.length) : '';
    };

    const closeList = () => {
        list.hidden = true;
        input.setAttribute('aria-expanded', 'false');
        input.removeAttribute('aria-activedescendant');
        active = -1;
    };
    const renderList = () => {
        if (document.activeElement !== input) return closeList();
        const q = input.value.trim().toLowerCase();
        // 이미 고른 것도 후보에 남긴다(표시와 함께) — 빼 버리면 찾는 것이 "없다" 로 보인다. 다시 고르면 뺀다.
        matches = candidates.filter(o => !q || [o.label, o.value, o.description, o.group]
            .some(s => String(s ?? '').toLowerCase().includes(q)));
        list.innerHTML = '';
        if (!matches.length) {
            if (!q) return closeList();
            list.innerHTML = `<li class="form__picker-none">${esc(I18n.t('ops.form.nothingMatches'))}</li>`;
        }
        active = Math.min(Math.max(active, matches.length ? 0 : -1), matches.length - 1);
        matches.forEach((o, i) => {
            const added = chosen.includes(String(o.value));
            const li = document.createElement('li');
            li.className = 'form__picker-option' + (i === active ? ' is-active' : '') + (added ? ' is-added' : '');
            li.id = `${input.id}_opt${i}`;
            li.setAttribute('role', 'option');
            li.setAttribute('aria-selected', String(added));
            li.innerHTML = `<span class="form__picker-text">
                    <span class="form__picker-name">${esc(o.label ?? o.value)}${o.group ? ` <span class="pill pill--neutral">${esc(o.group)}</span>` : ''}</span>
                    ${o.description ? `<span class="form__picker-desc" title="${esc(o.description)}">${esc(o.description)}</span>` : ''}
                </span>
                <span class="form__picker-mark">${added ? `${PICKER_ICONS.check}<span>${esc(I18n.t('ops.form.picker.added'))}</span>` : PICKER_ICONS.plus}</span>`;
            // mousedown — click 이면 입력이 먼저 blur 돼 목록이 닫힌 뒤라 누른 것이 사라진다.
            li.addEventListener('mousedown', ev => { ev.preventDefault(); pick(String(o.value)); });
            li.addEventListener('mousemove', () => { if (active !== i) { active = i; renderList(); } });
            list.appendChild(li);
        });
        list.hidden = false;
        input.setAttribute('aria-expanded', 'true');
        if (active >= 0) {
            input.setAttribute('aria-activedescendant', `${input.id}_opt${active}`);
            list.children[active]?.scrollIntoView({ block: 'nearest' });
        }
    };
    // 고르면 목록을 닫는다 — 고른 것은 입력 안의 칩으로 보인다.
    const pick = value => {
        const at = chosen.indexOf(value);
        if (at >= 0) chosen.splice(at, 1);
        else chosen.push(value);
        input.value = '';
        renderChips();
        changed();
        closeList();
    };

    // 포커스만으로는 펼치지 않는다 — Tab 으로 지나가기만 해도 아래 칸을 덮는다. 누르거나 치면 펼친다.
    input.addEventListener('click', renderList);
    field.addEventListener('mousedown', ev => {
        if (ev.target === field && !input.disabled) { ev.preventDefault(); input.focus(); renderList(); }
    });
    input.addEventListener('blur', closeList);
    input.addEventListener('input', () => { active = 0; renderList(); });
    input.addEventListener('keydown', ev => {
        if (ev.key === 'ArrowDown' || ev.key === 'ArrowUp') {
            ev.preventDefault();
            if (list.hidden) return renderList();
            if (!matches.length) return;
            active = (active + (ev.key === 'ArrowDown' ? 1 : -1) + matches.length) % matches.length;
            renderList();
        } else if (ev.key === 'Enter') {
            ev.preventDefault();
            if (!list.hidden && matches[active]) pick(String(matches[active].value));
        } else if (ev.key === 'Escape' && !list.hidden) {
            // 목록만 닫는다 — 모달까지 닫으면 채우던 폼이 통째로 사라진다.
            ev.stopPropagation();
            closeList();
        } else if (ev.key === 'Backspace' && !input.value && chosen.length) {
            chosen.pop();
            renderChips();
            changed();
        }
    });
    renderChips();
}

/** 묶음 머리의 전체 선택·개수와 거르기를 건다. 거르기는 보기만 좁힌다 — 고른 값은 숨어도 남는다. */
function wireGroupedChecklist(root) {
    const groups = Array.from(root.querySelectorAll('.form__checklist-group'));
    // 고를 수 없는 줄(disabled)은 전체 선택과 개수에 세지 않는다 — 전체 선택이 그 줄을 켜서 저장 값에 섞이면 안 된다.
    const items = group => Array.from(group.querySelectorAll('input:not([data-checklist-all])')).filter(b => !b.disabled);
    const refresh = () => {
        let on = 0;
        let total = 0;
        groups.forEach(group => {
            const boxes = items(group);
            const checked = boxes.filter(b => b.checked).length;
            const all = group.querySelector('[data-checklist-all]');
            all.checked = checked === boxes.length;
            all.indeterminate = checked > 0 && checked < boxes.length;
            group.querySelector('[data-checklist-count]').textContent = checked + '/' + boxes.length;
            on += checked;
            total += boxes.length;
        });
        root.querySelector('[data-checklist-total]').textContent = I18n.t('ops.form.selectedOf', on, total);
    };
    root.addEventListener('change', ev => {
        if (ev.target.hasAttribute('data-checklist-all')) {
            // 거르는 중이면 보이는 것만 — 안 보이는 칸이 함께 바뀌면 사람이 모르는 값이 저장된다.
            const group = ev.target.closest('.form__checklist-group');
            items(group).filter(b => !b.closest('.form__checklist-item').hidden)
                .forEach(b => { b.checked = ev.target.checked; });
        }
        refresh();
    });
    root.querySelector('[data-checklist-filter]').addEventListener('input', ev => {
        // 거르기 전 높이를 붙든다 — 목록이 줄면 가운데에 선 창도 줄며 다시 가운데로 서서, 거르기 칸과 체크박스가 손 아래에서 오르내린다.
        const height = root.getBoundingClientRect().height;
        if (!root.style.minHeight && height) root.style.minHeight = height + 'px';
        const q = ev.target.value.trim().toLowerCase();
        let anyShown = false;
        groups.forEach(group => {
            let shown = 0;
            group.querySelectorAll('.form__checklist-item').forEach(item => {
                item.hidden = q !== '' && !item.getAttribute('data-checklist-text').includes(q);
                if (!item.hidden) shown++;
            });
            group.hidden = shown === 0;
            if (shown) anyShown = true;
        });
        root.querySelector('[data-checklist-none]').hidden = anyShown;
    });
    refresh();
}

/** render 를 가진 static 칸 — 다른 칸이 바뀔 때마다 그 값으로 안을 다시 그린다(고른 것에 따라 달라지는 요약·예시). */
function wireStaticRender(overlay, fields) {
    const live = fields.filter(f => f.type === 'static' && typeof f.render === 'function');
    if (!live.length) return;
    const refresh = which => {
        const values = readForm(overlay, fields);
        which.forEach(f => {
            const node = overlay.querySelector(`[data-group="${cssEscape(f.key)}"] [data-static-body]`);
            if (!node) return;
            // 펼쳐 둔 것은 다시 그려도 펼친 채 둔다 — 다른 칸을 만질 때마다 접히면 보던 것을 놓친다.
            const open = Array.from(node.querySelectorAll('details')).map(d => d.open);
            node.innerHTML = f.render(values);
            node.querySelectorAll('details').forEach((d, i) => { if (open[i]) d.open = true; });
        });
    };
    overlay.addEventListener('change', () => refresh(live));
    const typed = live.filter(f => f.onInput);
    if (typed.length) overlay.addEventListener('input', () => refresh(typed));
    // 처음 값도 읽은 값으로 다시 그린다 — 넘겨받은 values 에 없는 칸(시각 select 의 기본값 등)이 폼에는 이미 서 있다.
    refresh(live);
}

function applyVisibility(root, fields) {
    const current = readForm(root, fields);
    fields.forEach(f => {
        const group = root.querySelector(`[data-group="${cssEscape(f.key)}"]`);
        if (!group) return;
        if (typeof f.visibleWhen === 'function') group.hidden = !f.visibleWhen(current);
        if (typeof f.adapt === 'function') adaptField(group, f, f.adapt(current) || {});
    });
}

/** 라벨·i·placeholder 를 지금 값의 뜻으로 바꾼다. 같으면 손대지 않는다 — 열어 둔 i 가 칸을 만질 때마다 닫힌다. */
function adaptField(group, f, over) {
    const label = over.label ?? f.label;
    const hint = over.hint ?? f.hint;
    const placeholder = over.placeholder ?? f.placeholder;
    const required = !!(over.required ?? f.required);
    const key = JSON.stringify([label, hint, placeholder, required]);
    if (group.dataset.adapted === key) return;
    group.dataset.adapted = key;
    const labelNode = group.querySelector('.info-tip-head > .form__label');
    // 라벨의 첫 글 node 만 — 뒤에 필수 표시(`form__required`)가 붙어 있을 수 있다.
    const text = labelNode && labelNode.childNodes[0];
    if (text && text.nodeType === 3) text.textContent = label || '';
    // hintShown 칸의 눈에 남긴 힌트는 바꾸지 않는다 — adapt 는 i 로 접는 힌트만 다룬다.
    if (labelNode && !f.hintShown) {
        const head = labelNode.parentElement;
        head.querySelector('.info-tip')?.remove();
        if (hint) head.insertAdjacentHTML('beforeend', infoTip(hint));
    }
    const mark = labelNode && labelNode.querySelector('.form__required');
    if (labelNode && required && !mark) labelNode.insertAdjacentHTML('beforeend', '<span class="form__required">*</span>');
    else if (!required && mark) mark.remove();
    const input = group.querySelector(`input[data-field="${cssEscape(f.key)}"], textarea[data-field="${cssEscape(f.key)}"], [data-field="${cssEscape(f.key)}"] [data-tags-input]`);
    if (input) {
        if (placeholder) input.setAttribute('placeholder', placeholder);
        else input.removeAttribute('placeholder');
    }
}

function readForm(root, fields) {
    const out = {};
    fields.forEach(f => {
        const node = root.querySelector(`[data-field="${cssEscape(f.key)}"]`);
        if (!node) return;
        if (f.type === 'multiselect') {
            // 묶음 머리의 전체 선택은 값이 아니다.
            out[f.key] = Array.from(node.querySelectorAll('input:checked:not([data-checklist-all])'))
                .map(n => n.value);
        } else if (f.type === 'checkbox') out[f.key] = node.checked;
        else if (f.type === 'choice') {
            const chosen = node.querySelector('input:checked');
            out[f.key] = chosen ? chosen.value : null;
        }
        else if (f.type === 'segmented') out[f.key] = node.getAttribute('data-value') || null;
        else if (f.type === 'picker') out[f.key] = Array.from(node.querySelectorAll('[data-picker-chip]'), n => n.getAttribute('data-picker-chip'));
        else if (f.type === 'time') {
            const part = name => String(node.querySelector(`[data-time="${name}"]`).value).padStart(2, '0');
            out[f.key] = part('hour') + ':' + part('minute');
        }
        else if (f.type === 'pairs') out[f.key] = readPairs(node);
        else if (f.type === 'tags') out[f.key] = readTags(node);
        else if (f.type === 'file') out[f.key] = node.files && node.files[0] ? node.files[0] : null;
        else if (f.type === 'code') out[f.key] = node.value === '' ? null : node.value;
        else if (f.type === 'number') out[f.key] = node.value === '' ? null : Number(node.value);
        else if (f.type === 'rows') out[f.key] = readRows(f, node);
        else out[f.key] = node.value === '' && !f.keepEmpty ? null : node.value;
    });
    return out;
}

/** 되돌릴 수 없는 조작 앞에는 언제나 확인이 선다. 지우는 조작은 opts 에 `{ danger: true, confirmLabel }` 를 싣는다. */
export async function confirmAction(message, opts) {
    if (typeof ConfirmDialog !== 'undefined' && ConfirmDialog.show) {
        return await ConfirmDialog.show(message, opts);
    }
    // 묻지 못했으면 승인한 것이 아니다 — 조용히 true 를 주면 되돌릴 수 없는 조작이 그대로 나간다.
    console.error('confirmAction: ConfirmDialog is not loaded — action cancelled');
    return false;
}

/**
 * 읽기만 하는 결과를 띄운다 (검색 시험 결과처럼).
 *
 * 폼 모달로 대신하지 않는 이유: 결과를 `textarea` 에 담으면 고칠 수 있는 것처럼 보이고, 확인
 * 버튼이 폼의 "저장" 자리에 서서 무엇을 저장하는 것처럼 읽힌다. 여기에는 저장할 것이 없다.
 *
 * actions: [{ id, label, title, danger, run({ close }) }] — 읽은 것에 걸리는 조작(한 건의 상세에서 상태 바꾸기·지우기).
 * 바닥 왼쪽에 서고, 닫을지는 run 이 정한다 — 확인을 취소하면 상세가 그대로 남아야 한다.
 *
 * untilTaken: 한 번만 보이는 결과일 때 바닥에 세울 "옮겨 두었다" 확인 글. 주면 그 확인을 고르거나 본문이 `markTaken` 을
 * 부르기 전까지 ESC·배경 click 이 아무것도 하지 않고 X 는 없으며 [닫기] 가 잠긴다. 본문의 `[data-takes]`(복사 같은 가져가는
 * 단추)는 처음 focus 를 받을 뿐이다 — 누른 것만으로는 가져간 것이 아니다.
 */
export function textModal({ title, text, language, sections, actions, untilTaken }) {
    // 여러 칸(설명·schema 처럼 종류가 다른 것)은 칸마다 이름표와 자기 언어로 — 한 편집기에 이어 붙이면 둘 다 안 읽힌다.
    // 칸의 html 은 이미 escape 된 markup 이어야 한다 — 편집기 대신 그대로 꽂힌다.
    const parts = sections || (language ? [{ text, language }] : null);
    return new Promise(resolve => {
        const restoreTo = document.activeElement;
        const overlay = document.createElement('div');
        overlay.className = 'modal modal--scroll';
        overlay.innerHTML = `
          <div class="modal__container ${parts ? 'modal__container--xl' : 'modal__container--lg'}" role="dialog" aria-modal="true"
               aria-label="${esc(title)}">
            <div class="modal__header modal__header--bar">
              <h2 class="modal__title">${esc(title)}</h2>
              ${untilTaken ? '' : `<button type="button" class="modal__close" data-act="close" aria-label="${esc(I18n.t('ops.close'))}">&times;</button>`}
            </div>
            <div class="modal__body">
              ${parts ? '<div class="form">' + parts.map((part, i) => `<div class="form__group">${part.label
                      ? `<label class="form__label">${esc(part.label)}</label>` : ''}${part.html != null
                      ? part.html : `<div data-code-view="${i}"></div>`}</div>`).join('') + '</div>'
                  : `<pre class="code-preview code-preview--block code-preview--fill">${esc(text)}</pre>`}
            </div>
            <div class="modal__footer">
              <div class="modal__footer-left">${untilTaken ? `<label class="form__checklist-item">
                  <input type="checkbox" data-act="taken"><span>${esc(untilTaken)}</span></label>` : ''}${(actions || []).map(a =>
                  `<button type="button" class="button button--sm ${a.danger ? 'button--danger' : 'button--dark'}" data-action="${esc(a.id)}"${
                      a.title ? ` title="${esc(a.title)}"` : ''}>${esc(a.label)}</button>`).join('')}</div>
              <div class="modal__footer-right">
                <button type="button" class="button button--sm button--primary" data-act="close"${untilTaken ? ' disabled' : ''}>${esc(I18n.t('ops.close'))}</button>
              </div>
            </div>
          </div>`;
        document.body.appendChild(overlay);
        // 읽기 전용 코드 보기 — 문법 강조와 줄 번호를 같은 편집기로(고칠 수는 없다).
        const views = [];
        if (parts) {
            import('./code-field.js').then(({ mountCode }) => {
                parts.forEach((part, i) => {
                    const host = overlay.querySelector(`[data-code-view="${i}"]`);
                    if (host && document.contains(host)) {
                        views.push(mountCode(host, { value: part.text || '', language: part.language, readOnly: true }));
                    }
                });
            }).catch(() => {
                // 편집기 모듈을 못 불러오면 강조 없이 글자만이라도 — 보기만 하는 창이 빈 칸으로 남지 않게.
                parts.forEach((part, i) => {
                    const host = overlay.querySelector(`[data-code-view="${i}"]`);
                    if (host) host.innerHTML = `<pre class="code-preview code-preview--block">${esc(part.text || '')}</pre>`;
                });
            });
        }

        const close = () => {
            views.forEach(v => v.dispose());
            overlay.remove();
            if (restoreTo && document.contains(restoreTo)) restoreTo.focus();
            resolve();
        };
        let held = !!untilTaken;
        const taken = () => {
            held = false;
            overlay.querySelector('.modal__footer-right [data-act="close"]').disabled = false;
        };
        const dismiss = () => (held ? undefined : close());
        closeOnBackdrop(overlay, dismiss);
        overlay.addEventListener('change', ev => {
            if (ev.target.getAttribute && ev.target.getAttribute('data-act') === 'taken' && ev.target.checked) taken();
        });
        overlay.addEventListener(TAKEN_EVENT, () => { if (held) taken(); });
        overlay.addEventListener('click', ev => {
            const act = ev.target.getAttribute && ev.target.getAttribute('data-act');
            if (act === 'close') return dismiss();
            const actionId = ev.target.getAttribute && ev.target.getAttribute('data-action');
            const action = actionId && (actions || []).find(a => a.id === actionId);
            if (action) Loading.button(ev.target, Promise.resolve().then(() => action.run({ close })));
        });
        overlay.addEventListener('keydown', ev => {
            if (ev.key === 'Escape' && !ev.defaultPrevented) {
                // 쥐고 있어도 ESC 는 이 창이 먹는다 — 아래 화면으로 새면 안 된다.
                ev.preventDefault();
                return dismiss();
            }
            if (ev.key === 'Tab') trapTab(overlay, ev);
        });
        // 잠긴 [닫기] 는 focus 를 받지 못한다 — 쥐고 있으면 첫 가져가는 단추(없으면 확인)에 둔다.
        overlay.querySelector(held ? '[data-takes], [data-act="taken"]' : '[data-act="close"]').focus();
    });
}

const TAKEN_EVENT = 'text-modal:taken';

/**
 * 한 번만 보이는 결과를 실제로 가져갔다(복사가 성공했다)고 그 결과를 든 textModal 에 알린다. node 는 그 창 안의 요소다.
 * 복사가 실패한 자리에서는 부르지 않는다 — 그때 풀어 주면 빗나간 ESC 하나에 다시 볼 길이 없는 값이 사라진다.
 */
export function markTaken(node) {
    node.dispatchEvent(new CustomEvent(TAKEN_EVENT, { bubbles: true }));
}

/**
 * 줄마다 즉시 반영되는 목록 편집 모달 (추가·순서·노출·삭제).
 *
 * formModal 과 다른 점: 한 번 채워 보내는 폼이 아니다. 누를 때마다 서버에 가고, 본문은 그 결과를
 * 다시 읽어 그린다 — 화면이 자기 추측으로 줄을 고치지 않으므로 "반영 안 된 값이 반영된 것처럼
 * 보이는" 자리가 없다.
 *
 * render: 본문 HTML 을 돌려준다(async 가능). 그 안의 `[data-act]` 를 누르면
 * `onAction(act, id)` 가 불리고(id 는 가장 가까운 `[data-id]`), 끝나면 본문을 다시 그린다.
 * 그래서 목록을 고치는 단추도 본문 안에 둔다 — 바닥에 두면 개수에 따라 갈리는 모양(상한에 닿았을
 * 때의 잠김)이 다시 안 그려진다.
 *
 * `onAction` 의 셋째 인자는 `{ close }` 다 — 고르는 순간 닫혀야 하는 목록(무엇을 가져올지 고르는
 * 자리)이 쓴다. 닫고 나면 본문은 다시 그리지 않는다.
 *
 * 폭은 기본이 `--xl` 이다: 여기 서는 줄은 값 하나가 아니라 <b>사람이 쓴 문장</b>이라(gold
 * 발화) 좁은 폼 모달 폭에서는 읽는 일이 스크롤이 된다. 문장 칸에는 `cell-wrap` 을 준다. 칸이 서넛뿐인 목록은 `narrow` 로
 * 기본 폭에 세운다 — 넓은 폭에서는 남는 자리가 칸 사이 빈 틈이 된다.
 *
 * `footer` 는 `{ note, action: { act, label } }` — 목록을 끝까지 내려 고른 뒤 누르는 동작(고른 것 가져오기)을 바닥 줄에 고정한다.
 * `note` 는 바닥 왼쪽 글(고른 수)이고, 부르는 쪽이 `[data-list-note]` 의 글을 바꿔 맞춘다 — 본문을 다시 그리지 않고.
 * `action` 은 [닫기] 옆 주 버튼이고 누르면 본문 안의 같은 `data-act` 처럼 `onAction` 으로 간다.
 *
 * 계약: 닫힐 때 resolve 된다. 무엇을 바꿨는지는 알려주지 않는다 — 부르는 쪽은 닫은 뒤 자기 목록을
 * 다시 읽는다. 한 동작이 끝나기 전의 다음 클릭은 무시한다(연속으로 누르면 순서 이동이 엇갈린다).
 */
export function listModal({ title, help = '', render, onAction, footer, narrow }) {
    return new Promise(resolve => {
        const restoreTo = document.activeElement;
        const overlay = document.createElement('div');
        overlay.className = 'modal modal--scroll';
        overlay.innerHTML = `
          <div class="modal__container${narrow ? '' : ' modal__container--xl'}" role="dialog" aria-modal="true"
               aria-label="${esc(title)}">
            <div class="modal__header modal__header--bar">
              ${help ? `<div class="info-tip-head"><h2 class="modal__title">${esc(title)}</h2>${infoTip(help)}</div>`
                  : `<h2 class="modal__title">${esc(title)}</h2>`}
              <button type="button" class="modal__close" data-act="close" aria-label="${esc(I18n.t('ops.close'))}">&times;</button>
            </div>
            <div class="modal__body" data-list>${Loading.html()}</div>
            <div class="modal__footer">
              ${footer ? `<div class="modal__footer-left"><span class="modal__footer-note" data-list-note>${esc(footer.note || '')}</span></div>` : ''}
              <div class="modal__footer-right">
                <button type="button" class="button button--sm ${footer && footer.action ? 'button--dark' : 'button--primary'}" data-act="close">${esc(I18n.t('ops.close'))}</button>
                ${footer && footer.action ? `<button type="button" class="button button--sm button--primary" data-act="${esc(footer.action.act)}">${esc(footer.action.label)}</button>` : ''}
              </div>
            </div>
          </div>`;
        document.body.appendChild(overlay);

        const list = overlay.querySelector('[data-list]');
        let busy = false;
        let closed = false;

        const refresh = async () => {
            const html = await render();
            if (!closed) list.innerHTML = html;
        };
        const close = () => {
            if (closed) return;
            closed = true;
            overlay.remove();
            if (restoreTo && document.contains(restoreTo)) restoreTo.focus();
            resolve();
        };

        closeOnBackdrop(overlay, close);
        overlay.addEventListener('click', async ev => {
            const trigger = ev.target.closest ? ev.target.closest('[data-act]') : null;
            if (!trigger) return;
            const act = trigger.getAttribute('data-act');
            if (act === 'close') return close();
            if (busy) return;
            busy = true;
            try {
                const holder = trigger.closest('[data-id]');
                // 본문의 [data-act] 는 체크박스·줄일 때도 있다 — 돌기는 단추에만 건다.
                await Loading.button(trigger.tagName === 'BUTTON' ? trigger : null, (async () => {
                    await onAction(act, holder ? holder.getAttribute('data-id') : null, { close });
                    if (!closed) await refresh();
                })());
            } finally {
                busy = false;
            }
        });
        overlay.addEventListener('keydown', ev => {
            if (ev.key === 'Escape' && !ev.defaultPrevented) {
                ev.preventDefault();
                return close();
            }
            if (ev.key === 'Tab') trapTab(overlay, ev);
        });

        refresh().then(() => overlay.querySelector('[data-act="close"]').focus());
    });
}

export function infoTip(text) {
    return text ? window.InfoTip.html(text) : '';
}

/** 번역 파일에서 온 신뢰된 markup(`<code>` 따위)을 담은 본문용 — 사용자 입력을 넣지 않는다. */
export function infoTipHtml(markup) {
    return markup ? window.InfoTip.htmlRaw(markup) : '';
}

export function personNameHtml(userId, name) {
    return window.DOMUtils.personHtml(userId, name);
}

/**
 * userId → 이름. 사람 목록을 못 읽는 사람이거나 읽기가 실패하면 빈 Map 이고 화면은 id 를 그대로 그린다. web_quvi 는 페이지마다 한 번
 * 읽었다 — 앱은 한 문서라 화면이 설 때마다 부른다(사이에 바뀐 이름을 놓치지 않게).
 */
export function userNames() {
    if (!canReadPeople()) return Promise.resolve(new Map());
    return PeopleAPI.names().catch(() => new Map());
}

/** 이름이 있으면 이름을 그리고 마우스를 올리면 id 를 보인다. */
export function personHtml(names, userId) {
    if (!userId) return '-';
    return personNameHtml(userId, names && names.get(userId));
}

/**
 * 길이가 정해지지 않은 글(질문·이름·사유·경로)을 표 칸에 한 줄로 넣는다 — 이스케이프·자르는 클래스·전문 `title` 을 한 번에 만든다.
 * `td.cell-wrap` 안쪽에 두고(td 자체에 걸면 칸이 무너진다), 칩·짧은 값처럼 펼쳐도 되는 칸만 `cell-wrap` 에 글을 그대로 둔다.
 */
export function clipCell(text, opts) {
    return window.Clip ? window.Clip.html(text, opts) : window.DOMUtils.escapeHtml(text);
}

/** 조건 줄의 메뉴(`components/menu.css`) — 누르면 열고, 항목을 누르거나 밖을 누르거나 Esc 면 닫는다. */
export function bindMenu(trigger) {
    const list = trigger.parentNode.querySelector('.menu__list');
    const setOpen = open => {
        list.hidden = !open;
        trigger.setAttribute('aria-expanded', String(open));
    };
    trigger.addEventListener('click', ev => {
        ev.stopPropagation();
        setOpen(list.hidden);
    });
    list.addEventListener('click', () => setOpen(false));
    document.addEventListener('click', ev => { if (!list.hidden && !list.contains(ev.target)) setOpen(false); });
    document.addEventListener('keydown', ev => { if (ev.key === 'Escape' && !list.hidden) setOpen(false); });
}
