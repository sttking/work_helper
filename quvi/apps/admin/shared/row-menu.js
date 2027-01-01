// web_quvi common/row-menu.js 의 사본.
/**
 * 표 마지막 칸(`admin-table__actions`)의 행 메뉴(`components/menu.css`)를 여닫는다 — trigger 를 누르면 열고,
 * 항목·바깥·Esc 면 닫는다. 한 번에 하나만 열린다. 항목이 하는 일은 화면이 자기 click 리스너에서 가른다.
 *
 * `body` 는 행을 다시 그려도 남는 요소(tbody)여야 한다 — 리스너를 거기 위임한다. 마지막 칸 밖의 메뉴(목록 폴더의 손잡이·폴더 머리)는
 * 제 손으로 여닫으므로 건드리지 않는다 — 둘이 함께 잡으면 연 것을 곧바로 닫는다.
 */
const ROW_MENU = '.admin-table__actions .menu';

export function bindRowMenus(body) {
    const closeAll = except => body.querySelectorAll(ROW_MENU + ' .menu__list:not([hidden])').forEach(list => {
        if (list === except) return;
        list.hidden = true;
        list.parentNode.querySelector('.menu__trigger').setAttribute('aria-expanded', 'false');
    });
    const toggle = trigger => {
        const list = trigger.parentNode.querySelector('.menu__list');
        const open = list.hidden;
        closeAll(list);
        list.hidden = !open;
        trigger.setAttribute('aria-expanded', String(open));
        if (!open) return;
        // 아래쪽 행의 목록은 표의 스크롤 상자 밑으로 빠져 잘린다 — 아래가 모자라고 위에 들어가면 위로 편다.
        list.classList.remove('menu__list--up');
        const box = trigger.closest('.admin-table-scroll').getBoundingClientRect();
        const height = list.getBoundingClientRect().height;
        const at = trigger.getBoundingClientRect();
        if (at.bottom + height > box.bottom && at.top - height >= box.top) list.classList.add('menu__list--up');
        const first = list.querySelector('.menu__item:not([disabled])');
        if (first) first.focus();
    };
    body.addEventListener('click', ev => {
        const trigger = ev.target.closest(ROW_MENU + ' .menu__trigger');
        if (trigger) return toggle(trigger);
        if (ev.target.closest(ROW_MENU + ' .menu__item:not([disabled])')) closeAll(null);
    });
    document.addEventListener('click', ev => { if (!body.contains(ev.target) || !ev.target.closest(ROW_MENU)) closeAll(null); });
    document.addEventListener('keydown', ev => {
        if (ev.key !== 'Escape') return;
        const open = body.querySelector(ROW_MENU + ' .menu__list:not([hidden])');
        if (!open) return;
        closeAll(null);
        open.parentNode.querySelector('.menu__trigger').focus();
    });
}
