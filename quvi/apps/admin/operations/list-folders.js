/**
 * 운영 목록의 폴더 — 표 안에서 행을 폴더별로 묶어 그리고, 행을 끌어 폴더에 넣고 뺀다. 폴더는 그 Universe 의 운영자 모두가 같은 것을
 * 보고, 목록을 정리할 뿐 항목의 정의는 바꾸지 않는다. 판정(이름 겹침·상한·없는 항목)은 quvi-data 가 한다.
 *
 * 쓰는 화면은 목록을 그릴 때 `html()` 로 tbody 내용을 받고, 그린 뒤 `wire(tbody)` 를 부른다. 폴더가 하나도 없으면 `html()` 은 행만
 * 그리고 끌 수 있는 것도 없다. 옮기기는 두 길이다: 행을 끌어 폴더 머리나 그 폴더의 행에 놓기, 또는 행 왼쪽의 손잡이를 눌러 폴더를 고르기
 * (키보드로 옮기는 길이다). 옮긴 것은 바로 그려 보이고 저장이 거절되면 되돌린다.
 *
 * web_quvi operations/list-folders.js 의 사본. 다른 것은 폴더 API 하나다: web_quvi 는 주소(`base`)를 받아 REST 를 불렀고, 앱은 그 주소의
 * 모양(`get('')`·`post('/assign')`…)을 받아 도구로 보내는 `api` 를 받는다(core/*-api.js 의 createApi).
 */
import { guard, notify, esc, formModal, confirmAction } from '../shared/ops-common.js';
import { NO_FOLDER, createFolderState } from '../shared/list-folder-core.js';
/** 접힌 폴더 위에 끌고 머무르면 펼친다 — 접힌 폴더 안의 자리에 놓을 수 있어야 한다. */
const SPRING_OPEN_MS = 600;
const LEAVE_MS = 140;
const FLIP_MS = 260;

const svg = (body, cls) => `<svg class="${cls || ''}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75"`
    + ` stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${body}</svg>`;
const ICON = {
    chevron: svg('<polyline points="9 18 15 12 9 6" stroke-width="2.5"/>', 'list-folder__chevron'),
    folder: cls => svg('<path d="M3 7a2 2 0 0 1 2-2h4.17a2 2 0 0 1 1.42.59L12 7h7a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/>', cls),
    folderOpen: cls => svg('<path d="M3 17V7a2 2 0 0 1 2-2h4.17a2 2 0 0 1 1.42.59L12 7h6a2 2 0 0 1 2 2v1"/>'
        + '<path d="M3 17l2.3-5.76A2 2 0 0 1 7.16 10H20a1 1 0 0 1 .95 1.3l-2 6.24A2 2 0 0 1 17.05 19H5a2 2 0 0 1-2-2z"/>', cls),
    none: cls => svg('<path d="M3 13h5l1.5 2.5h5L16 13h5"/><path d="M5.6 5.6A2 2 0 0 1 7.4 5h9.2a2 2 0 0 1 1.8 1.1L21 13v5a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-5z"/>', cls),
    folderPlus: svg('<path d="M3 7a2 2 0 0 1 2-2h4.17a2 2 0 0 1 1.42.59L12 7h7a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/><path d="M12 11v5M9.5 13.5h5"/>'),
    grip: '<svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><circle cx="9" cy="6" r="1.6"/><circle cx="15" cy="6" r="1.6"/>'
        + '<circle cx="9" cy="12" r="1.6"/><circle cx="15" cy="12" r="1.6"/><circle cx="9" cy="18" r="1.6"/><circle cx="15" cy="18" r="1.6"/></svg>',
    more: '<svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true" width="16" height="16"><circle cx="5" cy="12" r="1.8"/><circle cx="12" cy="12" r="1.8"/><circle cx="19" cy="12" r="1.8"/></svg>'
};
const reducedMotion = () => window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;

/**
 * @param api         폴더 API — web_quvi 폴더 주소 아래의 `get(path)`·`post(path, body)`(예: core/mcp-event-api.js 의 createApi)
 * @param collapseKey 접힌 폴더를 남기는 브라우저 저장 이름 — 목록마다 다르다
 * @param colspan     표의 열 수 — 머리 줄이 표 폭을 채운다
 * @param rowSelector 폴더에 넣는 행 — 한 항목이 여러 행인 목록(받는 곳과 그 조건)은 그 첫 행만 고른다
 * @param rowId       행(딸린 행 포함)이 속한 항목의 id
 * @param nameOf      항목 id → 끄는 동안 보이는 이름
 * @param onChange    폴더가 바뀌거나 접고 폈을 때 목록을 다시 그린다
 * @param hintKey     폴더 이름 칸의 i 설명 — 폴더가 누구의 것인지가 목록마다 다르다(Universe·배포)
 * @param readOnly    폴더를 고칠 수 없는 사람 — 묶어 보이고 접고 펴기만 한다(손잡이·끌기·⋯ 이 없다)
 */
export function listFolders({ api, collapseKey, colspan, rowSelector, rowId, nameOf, onChange, hintKey = 'ops.folder.hint',
                              readOnly = false }) {
    const fs = createFolderState(collapseKey);
    const { adopt, folderOf, placeOf, collapsed, setCollapsed } = fs;
    let body = null;
    /** 다음 그리기에 걸 움직임 — 그린 뒤 `wire()` 가 쓰고 비운다. */
    let pending = {};
    let drag = null;
    let docWired = false;
    let createButton = null;
    // 못 읽은 폴더 칸에는 쓰기도 거절된다 — 그동안은 [새 폴더] 를 내밀지 않는다.
    let unreadable = false;

    /** 폴더를 못 읽은 것으로 목록을 막지 않는다 — 폴더 없이 그리고 그렇다고 알린다. */
    async function load() {
        try {
            adopt(await api.get(''));
            unreadable = false;
        } catch (e) {
            adopt(null);
            unreadable = true;
            notify(I18n.t('ops.folder.loadFailed'), 'warning');
        }
        if (createButton) createButton.hidden = unreadable;
    }

    // ── 그리기 ──────────────────────────────────────────────────────────────

    function headHtml(g, open) {
        const icon = g.id === NO_FOLDER ? ICON.none('list-folder__icon list-folder__icon--none')
            : ICON.folder('list-folder__icon list-folder__icon--closed') + ICON.folderOpen('list-folder__icon list-folder__icon--open');
        const more = g.id === NO_FOLDER || readOnly ? '' : `<div class="menu list-folder__more">
                <button type="button" class="button button--xs button--ghost menu__trigger menu__trigger--icon button--square" aria-haspopup="true" aria-expanded="false"
                        aria-label="${esc(I18n.t('ops.folder.actions', g.name))}" data-tooltip="${esc(I18n.t('ops.folder.actions', g.name))}">${ICON.more}</button>
                <div class="menu__list" role="menu" hidden>
                    <button type="button" class="menu__item" role="menuitem" data-lf-rename="${esc(g.id)}">${esc(I18n.t('ops.folder.rename'))}</button>
                    <button type="button" class="menu__item menu__item--danger" role="menuitem" data-lf-delete="${esc(g.id)}">${esc(I18n.t('ops.delete'))}</button>
                </div>
            </div>`;
        return `<tr class="list-folder__head" data-folder-head="${esc(g.id)}"><th colspan="${colspan}" scope="colgroup">
            <div class="list-folder__head-inner">
                <button type="button" class="list-folder__toggle" data-lf-toggle="${esc(g.id)}" aria-expanded="${open}">
                    ${ICON.chevron}${icon}<span class="list-folder__name">${esc(g.name)}</span><span class="list-folder__count">${g.count}</span>
                </button>${more}
            </div></th></tr>`;
    }

    const placeholderHtml = g => `<tr class="list-folder__placeholder" data-folder-group="${esc(g.id)}"><td colspan="${colspan}">
        <div class="list-folder__placeholder-box">${esc(I18n.t(g.id === NO_FOLDER ? 'ops.folder.dropOut' : 'ops.folder.dropHere'))}</div></td></tr>`;

    /**
     * tbody 의 내용. 폴더가 없으면 행만 그린다. {@code rowsHtml} 은 행 묶음 하나의 html — 한 항목이 여러 행이어도 그대로 묶인다.
     * 필터를 걸었으면 걸린 것이 없는 폴더는 세우지 않는다. 필터 없이 목록이 비었을 때도 부른다 — 빈 폴더의 머리가 그 폴더 이름을
     * 바꾸고 지우는 유일한 자리라, 마지막 항목이 지워졌다고 폴더까지 사라지면 다시 항목이 생길 때까지 손댈 수 없다.
     *
     * @param all   쪽으로 나뉜 목록이면 쪽을 자르기 전의 목록 전체 — 건수는 그것으로 세고, 이 쪽에 행이 없는 폴더는 세우지 않는다.
     *              쪽을 자르기 전에 {@link arrange} 로 늘어세워야 묶음이 쪽 사이에서 흩어지지 않는다
     * @param first 쪽으로 나뉜 목록의 첫 쪽인가 — 빈 폴더는 첫 쪽에 선다(어느 쪽에도 행이 없어 그대로 두면 끌어 넣을 자리가 없다)
     */
    // 접힌 폴더의 행도 그려 두고 `wire()` 가 접는다 — 행이 빠지면 표가 열 폭을 다시 재 열이 흔들린다(`--collapsed` 는 폭을 남긴다).
    function html(list, { idOf, filtered, rowsHtml, all, first }) {
        if (!fs.folders().length) return rowsHtml(list);
        const shut = collapsed();
        const counts = all ? fs.countAll(all, idOf) : null;
        // 빈 묶음이 서는 자리: 필터가 없고, 쪽으로 나뉘지 않았거나 첫 쪽이다. "폴더 없음" 머리는 늘 선다.
        const emptyStands = g => !filtered && (!all || (first && !counts[g.id]));
        return fs.groups(list, idOf, false, I18n.t('ops.folder.none'), counts)
            .filter(g => g.rows.length > 0 || g.id === NO_FOLDER || emptyStands(g))
            .map(g => headHtml(g, !shut.has(g.id))
                + (g.rows.length ? rowsHtml(g.rows) : (emptyStands(g) && !readOnly ? placeholderHtml(g) : ''))).join('');
    }

    function gripHtml(id) {
        const current = placeOf(id);
        const item = (folderId, name, icon) => `<button type="button" class="menu__item" role="menuitemradio" aria-checked="${current === folderId}"
                data-lf-move="${esc(id)}" data-lf-to="${esc(folderId)}">${icon}<span>${esc(name)}</span></button>`;
        return `<div class="menu list-folder__menu">
            <button type="button" class="list-folder__grip menu__trigger" aria-haspopup="true" aria-expanded="false"
                    aria-label="${esc(I18n.t('ops.folder.moveTitle', nameOf(id) || ''))}" title="${esc(I18n.t('ops.folder.gripHint'))}">${ICON.grip}</button>
            <div class="menu__list" role="menu" hidden>
                <div class="list-folder__menu-title">${esc(I18n.t('ops.folder.moveTo'))}</div>
                ${fs.folders().map(f => item(f.id, f.name, ICON.folder())).join('')}
                ${item(NO_FOLDER, I18n.t('ops.folder.none'), ICON.none())}
            </div>
        </div>`;
    }

    /** 그린 tbody 에 손잡이를 달고, 걸어 둔 움직임을 건다. tbody 가 다시 그려져도 리스너는 한 번만 단다. */
    function wire(tbody) {
        body = tbody;
        const table = body.closest('table');
        // 손잡이 자리만큼 첫 열이 들어간다 — 손잡이가 없는 읽기 전용은 들이지 않는다.
        if (table) table.classList.toggle('list-folder-table', !readOnly && fs.folders().length > 0);
        if (!body.dataset.lfWired) {
            body.dataset.lfWired = '1';
            body.addEventListener('click', onClick);
            body.addEventListener('dragstart', onDragStart);
            body.addEventListener('dragover', onDragOver);
            body.addEventListener('dragleave', onDragLeave);
            body.addEventListener('drop', onDrop);
            body.addEventListener('dragend', endDrag);
        }
        // 표를 통째로 다시 그리는 화면은 tbody 가 매번 새것이다 — 문서에 거는 것은 한 번만.
        if (!docWired) {
            docWired = true;
            document.addEventListener('click', ev => { if (body && !body.contains(ev.target)) closeMenus(); });
            document.addEventListener('keydown', ev => { if (ev.key === 'Escape') closeMenus(true); });
        }
        if (!fs.folders().length) return;
        const shut = collapsed();
        let group = NO_FOLDER;
        Array.from(body.children).forEach(tr => {
            if (tr.classList.contains('list-folder__head')) {
                group = tr.dataset.folderHead;
                return;
            }
            tr.dataset.folderGroup = group;
            tr.classList.toggle('list-folder--collapsed', shut.has(group));
            if (readOnly || !tr.matches(rowSelector)) return;
            const id = rowId(tr);
            tr.classList.add('list-folder__row');
            tr.draggable = true;
            const first = tr.firstElementChild;
            if (first && !first.querySelector('.list-folder__menu')) first.insertAdjacentHTML('afterbegin', gripHtml(id));
        });
        if (drag && drag.target !== null) markDrop(drag.target);
        play();
    }

    // ── 움직임 ──────────────────────────────────────────────────────────────

    /** 행의 화면 위 자리 — 다시 그리기 전에 재 두면, 그린 뒤 옛 자리에서 새 자리로 미끄러지게 한다(FLIP). */
    function measure() {
        const at = new Map();
        if (!body) return at;
        body.querySelectorAll(rowSelector).forEach(tr => at.set(rowId(tr), tr.getBoundingClientRect().top));
        return at;
    }

    function play() {
        const { flip, enter, moved, bump } = pending;
        pending = {};
        if (reducedMotion()) return;
        if (enter !== undefined) {
            let i = 0;
            Array.from(body.children).forEach(tr => {
                if (tr.dataset.folderGroup !== enter) return;
                tr.classList.add(tr.classList.contains('list-folder__placeholder') ? 'list-folder__placeholder--enter' : 'list-folder__row--enter');
                tr.style.animationDelay = Math.min(i++, 10) * 18 + 'ms';
                tr.addEventListener('animationend', () => {
                    tr.classList.remove('list-folder__row--enter', 'list-folder__placeholder--enter');
                    tr.style.animationDelay = '';
                }, { once: true });
            });
        }
        if (flip) {
            body.querySelectorAll(rowSelector).forEach(tr => {
                const before = flip.get(rowId(tr));
                if (before === undefined) return;
                const dy = before - tr.getBoundingClientRect().top;
                if (Math.abs(dy) < 1) return;
                tr.style.transition = 'none';
                tr.style.transform = `translateY(${dy}px)`;
                tr.getBoundingClientRect();
                tr.style.transition = `transform ${FLIP_MS}ms cubic-bezier(0.2, 0, 0, 1)`;
                tr.style.transform = '';
                tr.addEventListener('transitionend', () => { tr.style.transition = ''; }, { once: true });
            });
        }
        if (moved !== undefined) {
            body.querySelectorAll(rowSelector).forEach(tr => {
                if (rowId(tr) !== moved) return;
                tr.classList.add('list-folder__row--moved');
                tr.addEventListener('animationend', () => tr.classList.remove('list-folder__row--moved'), { once: true });
            });
        }
        if (bump !== undefined) {
            const count = body.querySelector(`[data-folder-head="${CSS.escape(bump)}"] .list-folder__count`);
            if (count) {
                count.classList.add('list-folder__count--bump');
                count.addEventListener('animationend', () => count.classList.remove('list-folder__count--bump'), { once: true });
            }
        }
    }

    const rowsOf = folderId => Array.from(body.children).filter(tr => tr.dataset.folderGroup === folderId);
    const setExpanded = (folderId, value) => {
        const toggle = body.querySelector(`[data-lf-toggle="${CSS.escape(folderId)}"]`);
        if (toggle) toggle.setAttribute('aria-expanded', String(value));
    };

    /** 다시 그리지 않고 그 폴더의 행만 펼친다 — 행이 위에서부터 차례로 내려앉는다. */
    function open(folderId) {
        if (!collapsed().has(folderId)) return;
        setCollapsed(folderId, false);
        setExpanded(folderId, true);
        rowsOf(folderId).forEach(tr => tr.classList.remove('list-folder--collapsed'));
        pending.enter = folderId;
        play();
    }

    /** 접을 때는 안의 행이 먼저 사라지고 나서 접는다 — 한 번에 빠지면 아래 행이 튄다. */
    function close(folderId) {
        const rows = rowsOf(folderId);
        setCollapsed(folderId, true);
        setExpanded(folderId, false);
        const fold = () => rows.forEach(tr => {
            tr.classList.remove('list-folder__row--leave', 'list-folder__placeholder--leave');
            tr.classList.add('list-folder--collapsed');
        });
        if (!rows.length || reducedMotion()) {
            fold();
            return;
        }
        rows.forEach(tr => tr.classList.add(tr.classList.contains('list-folder__placeholder') ? 'list-folder__placeholder--leave' : 'list-folder__row--leave'));
        setTimeout(fold, LEAVE_MS);
    }

    /** 바로 옮겨 그리고 저장한다. 저장이 거절되면 원래 자리로 되돌려 그린다. */
    async function moveTo(id, folderId) {
        const before = placeOf(id);
        if (before === folderId) return;
        const apply = to => {
            pending.flip = measure();
            fs.place(id, to);
            if (collapsed().has(to)) {
                setCollapsed(to, false);
                pending.enter = to;
            }
            pending.moved = id;
            pending.bump = to;
            onChange();
        };
        apply(folderId);
        try {
            const saved = await api.post('/assign', { itemId: id, folderId: folderId || null });
            if (saved && saved.folders) adopt(saved);
        } catch (e) {
            notify(I18n.t('ops.folder.saveFailed') + ': ' + (e && e.message ? e.message : e), 'error');
            apply(before);
        }
    }

    // ── 메뉴 ────────────────────────────────────────────────────────────────

    function closeMenus(refocus) {
        if (!body) return;
        const open = body.querySelectorAll('.list-folder__menu .menu__list:not([hidden]), .list-folder__more .menu__list:not([hidden])');
        if (!open.length) return;
        window.removeEventListener('scroll', onScrollClose, true);
        open.forEach(list => {
            list.hidden = true;
            const trigger = list.parentNode.querySelector('.menu__trigger');
            trigger.setAttribute('aria-expanded', 'false');
            if (refocus) trigger.focus();
        });
    }

    function toggleMenu(trigger) {
        const list = trigger.parentNode.querySelector('.menu__list');
        const opening = list.hidden;
        closeMenus();
        if (!opening) return;
        list.hidden = false;
        trigger.setAttribute('aria-expanded', 'true');
        // 칸이 넘치는 글을 자르므로(overflow) 목록을 칸 안에 두면 잘린다 — 화면 위에 띄워 손잡이 옆에 붙인다. 아래가 모자라면 위로 편다.
        list.classList.add('list-folder__floating');
        const at = trigger.getBoundingClientRect();
        const width = list.offsetWidth, height = list.offsetHeight;
        const below = at.bottom + 4 + height <= window.innerHeight || at.top - 4 - height < 0;
        list.style.top = (below ? at.bottom + 4 : at.top - 4 - height) + 'px';
        list.style.left = Math.min(trigger.closest('.list-folder__more') ? at.right - width : at.left, window.innerWidth - width - 8) + 'px';
        const first = list.querySelector('.menu__item[aria-checked="true"]') || list.querySelector('.menu__item');
        // focus 가 상자를 스크롤하면 아래 스크롤 닫기가 막 연 목록을 닫는다 — 스크롤 없이 준다.
        if (first) first.focus({ preventScroll: true });
        // 띄운 목록은 표와 함께 스크롤되지 않는다 — 스크롤하면 닫는다.
        requestAnimationFrame(() => window.addEventListener('scroll', onScrollClose, true));
    }

    function onScrollClose(ev) {
        if (ev.target && ev.target.closest && ev.target.closest('.menu__list')) return;
        closeMenus();
    }

    function onClick(ev) {
        const toggle = ev.target.closest('[data-lf-toggle]');
        if (toggle) {
            const id = toggle.getAttribute('data-lf-toggle');
            if (toggle.getAttribute('aria-expanded') === 'true') close(id); else open(id);
            return;
        }
        const trigger = ev.target.closest('.list-folder__menu .menu__trigger, .list-folder__more .menu__trigger');
        if (trigger) {
            ev.stopPropagation();
            toggleMenu(trigger);
            return;
        }
        const move = ev.target.closest('[data-lf-move]');
        if (move) {
            closeMenus();
            moveTo(move.getAttribute('data-lf-move'), move.getAttribute('data-lf-to'));
            return;
        }
        const rename = ev.target.closest('[data-lf-rename]');
        if (rename) {
            closeMenus();
            renameFolder(folderOf(rename.getAttribute('data-lf-rename')));
            return;
        }
        const del = ev.target.closest('[data-lf-delete]');
        if (del) {
            closeMenus();
            deleteFolder(folderOf(del.getAttribute('data-lf-delete')));
        }
    }

    // ── 끌기 ────────────────────────────────────────────────────────────────

    /** 끄는 곳이 아닌 것(스위치·입력·다른 button)에서 시작한 끌기는 행을 끌지 않는다. 링크는 행의 일부라 거기서 끌어도 행이 움직인다. */
    const startsOnControl = target => !!target.closest('input, select, textarea, label, .toggle, button:not(.list-folder__grip)');

    function onDragStart(ev) {
        const tr = ev.target.closest && ev.target.closest('.list-folder__row');
        if (!tr) return;
        if (startsOnControl(ev.target) && ev.target !== tr) {
            ev.preventDefault();
            return;
        }
        closeMenus();
        const id = rowId(tr);
        drag = { id, from: placeOf(id), target: null, timer: null, timerFor: null, ghost: null };
        ev.dataTransfer.effectAllowed = 'move';
        // 링크에서 시작한 끌기는 브라우저가 링크 주소를 실어 둔다 — 비우지 않으면 행이 아니라 주소가 놓인다.
        if (ev.dataTransfer.clearData) ev.dataTransfer.clearData();
        ev.dataTransfer.setData('text/plain', nameOf(id) || id);
        const ghost = document.createElement('div');
        ghost.className = 'list-folder__ghost';
        ghost.innerHTML = `${ICON.grip}<span>${esc(nameOf(id) || '')}</span>`;
        document.body.appendChild(ghost);
        drag.ghost = ghost;
        ev.dataTransfer.setDragImage(ghost, 14, 16);
        // 행을 바로 흐리게 하면 브라우저가 흐린 모습을 끄는 그림으로 잡는다 — 한 박자 뒤에 건다.
        requestAnimationFrame(() => body.querySelectorAll('tr').forEach(row => {
            if (rowId(row) === id && row.dataset.folderGroup !== undefined) row.classList.add('list-folder__row--dragging');
        }));
    }

    /** 끄는 손이 가리키는 묶음 — 폴더 머리면 그 폴더, 행·안내 줄이면 그 행이 든 폴더. */
    function groupAt(target) {
        const tr = target.closest && target.closest('tr');
        if (!tr || !body.contains(tr)) return null;
        if (tr.classList.contains('list-folder__head')) return tr.dataset.folderHead;
        return tr.dataset.folderGroup === undefined ? null : tr.dataset.folderGroup;
    }

    function markDrop(group) {
        body.querySelectorAll('.list-folder__head--drop, .list-folder__row--drop, .list-folder__placeholder--drop').forEach(tr =>
            tr.classList.remove('list-folder__head--drop', 'list-folder__row--drop', 'list-folder__placeholder--drop'));
        if (group === null || !drag || group === drag.from) return;
        Array.from(body.children).forEach(tr => {
            if (tr.dataset.folderHead === group) tr.classList.add('list-folder__head--drop');
            else if (tr.dataset.folderGroup === group) {
                tr.classList.add(tr.classList.contains('list-folder__placeholder') ? 'list-folder__placeholder--drop' : 'list-folder__row--drop');
            }
        });
    }

    function onDragOver(ev) {
        if (!drag) return;
        const group = groupAt(ev.target);
        if (group === null) return;
        ev.preventDefault();
        clearTimeout(drag.leaveTimer);
        ev.dataTransfer.dropEffect = group === drag.from ? 'none' : 'move';
        if (drag.target !== group) {
            drag.target = group;
            markDrop(group);
        }
        // 접힌 폴더의 머리 위에 머무르면 펼친다.
        const onHead = ev.target.closest('.list-folder__head');
        if (onHead && collapsed().has(group)) {
            if (drag.timerFor !== group) {
                clearTimeout(drag.timer);
                drag.timerFor = group;
                drag.timer = setTimeout(() => { if (drag && drag.target === group) open(group); }, SPRING_OPEN_MS);
            }
        } else if (drag.timerFor !== null) {
            clearTimeout(drag.timer);
            drag.timerFor = null;
        }
    }

    // 끄는 손이 한 줄 안의 글자·아이콘을 지날 때마다 떠남이 오고, 그때 relatedTarget 이 비어 있기도 하다 — 바로 지우면 강조가 깜박인다.
    // 잠깐 뒤에 지우고, 그 사이 다시 들어오면(dragover) 지우지 않는다.
    function onDragLeave(ev) {
        if (!drag || (ev.relatedTarget && body.contains(ev.relatedTarget))) return;
        clearTimeout(drag.leaveTimer);
        drag.leaveTimer = setTimeout(() => {
            if (!drag) return;
            drag.target = null;
            markDrop(null);
        }, 80);
    }

    function onDrop(ev) {
        if (!drag) return;
        const group = groupAt(ev.target);
        if (group === null) return;
        ev.preventDefault();
        const { id, from } = drag;
        endDrag();
        if (group !== from) moveTo(id, group);
    }

    function endDrag() {
        if (!drag) return;
        clearTimeout(drag.timer);
        clearTimeout(drag.leaveTimer);
        if (drag.ghost) drag.ghost.remove();
        drag = null;
        if (!body) return;
        markDrop(null);
        body.querySelectorAll('.list-folder__row--dragging').forEach(tr => tr.classList.remove('list-folder__row--dragging'));
    }

    // ── 폴더 만들기·이름·삭제 ───────────────────────────────────────────────

    /** 폴더 쓰기는 모두 폴더 전체를 돌려준다 — 그것으로 다시 그린다. */
    function adoptSaved(saved, doneKey) {
        adopt(saved);
        notify(I18n.t(doneKey), 'success');
        onChange();
    }

    async function save(path, payload, doneKey) {
        const saved = await guard(() => api.post(path, payload), I18n.t('ops.folder.saveFailed'));
        if (saved !== undefined) adoptSaved(saved, doneKey);
    }

    /** 쓴 폴더 전체로 풀린다. 취소했거나 쓸 것이 없었으면(빈 이름·같은 이름) undefined 다. */
    async function nameModal(title, name, write) {
        // 쓰기는 창 안에서 한다 — 닫고 나서 쓰면 거절된 이름(겹침·형식)은 사람 손을 떠난 뒤다.
        let saved;
        const values = await formModal({
            title,
            fields: [{ key: 'name', label: I18n.t('ops.folder.name'), type: 'text', required: true, hint: I18n.t(hintKey) }],
            values: { name: name || '' },
            submitLabel: I18n.t('ops.save'),
            save: async v => {
                const next = String(v.name || '').trim();
                if (next && next !== (name || '')) saved = await write(next);
            },
            failureLabel: I18n.t('ops.folder.saveFailed')
        });
        return values ? saved : undefined;
    }

    async function create() {
        const saved = await nameModal(I18n.t('ops.folder.new'), '', name => api.post('', { name }));
        if (saved === undefined) return;
        const before = new Set(fs.folders().map(f => f.id));
        adoptSaved(saved, 'ops.folder.saved');
        const made = fs.folders().find(f => !before.has(f.id));
        if (made) {
            pending.enter = made.id;
            pending.bump = made.id;
            onChange();
        }
    }

    async function renameFolder(f) {
        if (!f) return;
        const saved = await nameModal(I18n.t('ops.folder.renameTitle'), f.name,
            name => api.post('/' + encodeURIComponent(f.id), { name }));
        if (saved !== undefined) adoptSaved(saved, 'ops.folder.saved');
    }

    async function deleteFolder(f) {
        if (!f) return;
        if (!await confirmAction(I18n.t('ops.folder.delete.confirm', f.name), { danger: true, confirmLabel: I18n.t('ops.delete') })) return;
        pending.flip = measure();
        await save('/' + encodeURIComponent(f.id) + '/delete', {}, 'ops.folder.deleted');
    }

    /** 조건 줄의 [새 폴더] — 아이콘을 달고 누르면 폴더를 만든다. */
    function bindCreate(button) {
        if (!button) return;
        if (readOnly) {
            button.hidden = true;
            return;
        }
        createButton = button;
        button.hidden = unreadable;
        button.insertAdjacentHTML('afterbegin', ICON.folderPlus);
        button.classList.add('list-folder__new');
        button.addEventListener('click', create);
    }

    return { load, html, wire, bindCreate, arrange: fs.arrange };
}
