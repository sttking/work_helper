/**
 * web_quvi common/ops-common.js 의 bindTabs 사본 — 다른 것은 주소의 자리 하나다: 브라우저 주소 대신 frame-history 의 주소를 읽고 쓴다
 * (sandbox 문서는 URL 을 바꿀 수 없다).
 *
 * 탭 줄(`[data-tab]` button 들)에 click·키보드를 걸고, 고른 탭을 주소에 적고 `[data-panel]` 판을 갈아 끼운다. 화면은 판을 채우는 일만
 * `onActivate(tab)` 로 준다. 탭 줄 안에 탭 줄이 서면 안쪽은 `param`(query 키)과 `panelAttr`(판 속성)을 바깥과 달리 준다 — 같으면 서로의
 * 값과 판을 지운다.
 *
 * storage: `'hash'` 는 `#<탭>`, `'query'` 는 `?tab=<탭>`(hash 를 화면이 따로 쓸 때). 첫 탭은 적지 않는다.
 * canActivate(tab): 거짓(또는 거짓으로 풀리는 Promise)이면 아무것도 바꾸지 않는다 — 미저장 확인처럼 옮기기 전에 묻는 자리.
 * fromAddress() 는 주소의 탭이 이 줄에 없으면 null 이다. paint(tab) 는 선택·판만 바꾸고 주소·canActivate·onActivate 는 부르지 않는다.
 */
import { setQuery } from './ops-common.js';
import { frameHistory, frameLocation } from '../core/frame-history.js';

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

    // 화살표·Home·End 로 고른 탭은 그 자리에서 바로 열린다(따라 여는 방식).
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
