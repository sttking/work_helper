/**
 * 목록 틀(framed-list)의 폴더 — 왼쪽 목록을 폴더별 묶음으로 세우고, 줄을 끌어 폴더에 넣고 뺀다. 폴더의 저장·판정은 표의 폴더
 * (`list-folders.js`)와 같은 API·같은 규칙이다 — 그리는 자리가 표가 아니라 목록일 뿐이다.
 *
 * 쓰는 화면은 framedList 의 groups 에 `groups()` 를, collapse 에 `collapse` 를, 목록을 그린 뒤 `wire(nav)` 를 건넨다.
 * 줄은 끌어서, 또는 줄의 손잡이가 여는 폴더 목록에서 골라 옮긴다(키보드). 옮긴 것은 바로 그려 보이고 저장이 거절되면 되돌린다.
 *
 * web_quvi operations/nav-folders.js 의 사본. 다른 것은 길 하나다: 폴더 API(`/api/list-folders/<목록>`)를 REST 대신 그 목록의 설정
 * 도구의 view folders·폴더 op 로 보낸다(core/list-folders-api.js).
 */
import { guard, notify, esc, formModal, confirmAction } from '../shared/ops-common.js';
import { createApi } from '../core/list-folders-api.js';
import { NO_FOLDER, createFolderState } from '../shared/list-folder-core.js';

/** 접힌 폴더 위에 끌고 머무르면 펼친다 — 접힌 폴더 안에 놓을 수 있어야 한다. */
const SPRING_OPEN_MS = 600;
const MORE = '<svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true" width="16" height="16"><circle cx="5" cy="12" r="1.8"/>'
    + '<circle cx="12" cy="12" r="1.8"/><circle cx="19" cy="12" r="1.8"/></svg>';
const GRIP = '<svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><circle cx="9" cy="6" r="1.6"/><circle cx="15" cy="6" r="1.6"/>'
    + '<circle cx="9" cy="12" r="1.6"/><circle cx="15" cy="12" r="1.6"/><circle cx="9" cy="18" r="1.6"/><circle cx="15" cy="18" r="1.6"/></svg>';

/**
 * @param base        폴더 API 의 주소
 * @param collapseKey 접힌 폴더를 남기는 브라우저 저장 이름 — 목록마다 다르다
 * @param nameOf      항목 id → 끄는 동안 보이는 이름
 * @param onChange    폴더가 바뀌었을 때 목록을 다시 그린다(판은 그대로)
 * @param hintKey     폴더 이름 칸의 i 설명 — 폴더가 누구의 것인지가 목록마다 다르다(Universe·배포)
 * @param allLabel    폴더가 하나도 없을 때 한 묶음의 이름
 */
export function navFolders({ base, collapseKey, nameOf, onChange, hintKey = 'ops.folder.hint', allLabel }) {
    const fs = createFolderState(collapseKey);
    const api = createApi(base);
    let nav = null;
    let drag = null;
    // 못 읽은 폴더 칸에는 쓰기도 거절된다 — 그동안은 [폴더] 를 내밀지 않고 끌 수 있는 것도 없다.
    let unreadable = false;

    async function load() {
        try {
            fs.adopt(await api.get(''));
            unreadable = false;
        } catch (e) {
            fs.adopt(null);
            unreadable = true;
            notify(I18n.t('ops.folder.loadFailed'), 'warning');
        }
    }

    const writable = () => !unreadable;

    function actionsHtml(g) {
        if (g.id === NO_FOLDER || !writable()) return '';
        const label = I18n.t('ops.folder.actions', g.name);
        return `<div class="menu">
                <button type="button" class="button button--xs button--ghost button--square menu__trigger menu__trigger--icon" aria-haspopup="true"
                        aria-expanded="false" aria-label="${esc(label)}" data-tooltip="${esc(label)}" data-nf-menu>${MORE}</button>
                <div class="menu__list" role="menu" hidden>
                    <button type="button" class="menu__item" role="menuitem" data-nf-rename="${esc(g.id)}">${esc(I18n.t('ops.folder.rename'))}</button>
                    <button type="button" class="menu__item menu__item--danger" role="menuitem" data-nf-delete="${esc(g.id)}">${esc(I18n.t('ops.delete'))}</button>
                </div>
            </div>`;
    }

    /**
     * framedList 의 묶음. 폴더가 없으면 한 묶음이다. 거르는 중이면 걸린 것이 없는 폴더는 세우지 않고, 거르지 않을 때는 빈 폴더도
     * 선다 — 그 머리가 이름을 바꾸고 지우는 자리이고, 끌어 넣을 자리다.
     *
     * @param toItem 항목 → framedList 의 줄
     */
    function groups(list, idOf, filtered, toItem) {
        if (!fs.folders().length) return list.length ? [{ id: NO_FOLDER, label: allLabel, items: list.map(toItem) }] : [];
        return fs.groups(list, idOf, filtered, I18n.t('ops.folder.none'))
            .filter(g => g.rows.length > 0 || !filtered)
            .map(g => ({
                id: g.id,
                label: g.name,
                items: g.rows.map(toItem),
                actions: actionsHtml(g),
                keep: writable(),
                emptyText: I18n.t(g.id === NO_FOLDER ? 'ops.folder.dropOut' : 'ops.folder.dropHere')
            }));
    }

    const collapse = {
        isOpen: g => !fs.collapsed().has(g.id),
        toggle: g => fs.setCollapsed(g.id, !fs.collapsed().has(g.id))
    };

    /** 바로 옮겨 그리고 저장한다. 저장이 거절되면 원래 자리로 되돌려 그린다. */
    async function moveTo(id, folderId) {
        const before = fs.placeOf(id);
        if (before === folderId) return;
        const apply = to => {
            fs.place(id, to);
            if (fs.collapsed().has(to)) fs.setCollapsed(to, false);
            onChange();
        };
        apply(folderId);
        try {
            const saved = await api.post('/assign', { itemId: id, folderId: folderId || null });
            if (saved && saved.folders) fs.adopt(saved);
        } catch (e) {
            notify(I18n.t('ops.folder.saveFailed') + ': ' + (e && e.message ? e.message : e), 'error');
            apply(before);
        }
    }

    // ── 메뉴 ────────────────────────────────────────────────────────────────

    function closeMenus(refocus) {
        if (!nav) return;
        nav.querySelectorAll('[data-nf-menu]').forEach(trigger => {
            const list = trigger.parentNode.querySelector('.menu__list');
            if (list.hidden) return;
            list.hidden = true;
            trigger.setAttribute('aria-expanded', 'false');
            if (refocus) trigger.focus();
        });
    }

    /** 줄의 손잡이 — 끌 수 없는 사람(키보드)도 폴더 목록에서 골라 옮긴다. */
    function gripHtml(id) {
        const current = fs.placeOf(id);
        const item = (folderId, name) => `<button type="button" class="menu__item" role="menuitemradio" aria-checked="${current === folderId}"
                data-nf-move="${esc(id)}" data-nf-to="${esc(folderId)}">${esc(name)}</button>`;
        return `<div class="menu framed-nav__move">
            <button type="button" class="framed-nav__grip menu__trigger" aria-haspopup="true" aria-expanded="false" data-nf-menu data-nf-grip
                    aria-label="${esc(I18n.t('ops.folder.moveTitle', nameOf(id) || ''))}" title="${esc(I18n.t('ops.folder.gripHint'))}">${GRIP}</button>
            <div class="menu__list" role="menu" hidden>
                <div class="list-folder__menu-title">${esc(I18n.t('ops.folder.moveTo'))}</div>
                ${fs.folders().map(f => item(f.id, f.name)).join('')}
                ${item(NO_FOLDER, I18n.t('ops.folder.none'))}
            </div>
        </div>`;
    }

    // 목록은 넘치는 것을 자르고 스크롤한다 — 메뉴를 목록 안에 두면 잘린다. 화면 위에 띄워 단추 아래에 붙인다(표 폴더와 같은 부품).
    function openMenu(trigger) {
        const list = trigger.parentNode.querySelector('.menu__list');
        const opening = list.hidden;
        closeMenus();
        if (!opening) return;
        list.hidden = false;
        trigger.setAttribute('aria-expanded', 'true');
        list.classList.add('list-folder__floating');
        const at = trigger.getBoundingClientRect();
        list.style.top = (at.bottom + 4) + 'px';
        // 손잡이는 줄 왼쪽 끝에 있어 목록을 오른쪽으로 편다. 폴더 머리의 ⋯ 는 오른쪽 끝이라 왼쪽으로 편다.
        list.style.left = (trigger.hasAttribute('data-nf-grip')
            ? Math.min(at.left, window.innerWidth - list.offsetWidth - 8)
            : Math.max(8, at.right - list.offsetWidth)) + 'px';
        const first = list.querySelector('.menu__item[aria-checked="true"]') || list.querySelector('.menu__item');
        if (first) first.focus({ preventScroll: true });
    }

    function onClick(ev) {
        const trigger = ev.target.closest('[data-nf-menu]');
        if (trigger) {
            ev.stopPropagation();
            openMenu(trigger);
            return;
        }
        const move = ev.target.closest('[data-nf-move]');
        if (move) {
            const id = move.getAttribute('data-nf-move');
            closeMenus();
            moveTo(id, move.getAttribute('data-nf-to'));
            // 옮기면 목록이 다시 서서 초점이 날아간다 — 옮긴 줄의 손잡이로 돌려준다(키보드로 이어 고를 수 있게).
            const row = Array.from(nav.querySelectorAll('[data-nf-row]')).find(r => r.getAttribute('data-nf-row') === id);
            const grip = row && row.querySelector('[data-nf-grip]');
            if (grip) grip.focus({ preventScroll: true });
            return;
        }
        const rename = ev.target.closest('[data-nf-rename]');
        if (rename) {
            closeMenus();
            renameFolder(fs.folderOf(rename.getAttribute('data-nf-rename')));
            return;
        }
        const del = ev.target.closest('[data-nf-delete]');
        if (del) {
            closeMenus();
            deleteFolder(fs.folderOf(del.getAttribute('data-nf-delete')));
        }
    }

    // ── 끌기 ────────────────────────────────────────────────────────────────

    const groupAt = target => {
        const section = target.closest && target.closest('[data-group-id]');
        return section && nav.contains(section) ? section.getAttribute('data-group-id') : null;
    };

    function markDrop(group) {
        nav.querySelectorAll('.framed-nav__section--drop').forEach(s => s.classList.remove('framed-nav__section--drop'));
        if (group === null || !drag || group === drag.from) return;
        nav.querySelectorAll('[data-group-id]').forEach(s => {
            if (s.getAttribute('data-group-id') === group) s.classList.add('framed-nav__section--drop');
        });
    }

    /** 접힌 폴더를 그 자리에서 편다 — 끄는 동안 목록을 다시 그리면 끄던 줄이 문서에서 빠져 놓기가 끊긴다. */
    function springOpen(group) {
        fs.setCollapsed(group, false);
        nav.querySelectorAll('[data-group-id]').forEach(s => {
            if (s.getAttribute('data-group-id') !== group) return;
            const head = s.querySelector('[data-group]');
            if (head) head.setAttribute('aria-expanded', 'true');
            const nodes = s.querySelector('.framed-nav__nodes');
            if (nodes) nodes.hidden = false;
        });
    }

    function onDragStart(ev) {
        // 손잡이에서 시작한 끌기도 그 줄을 끈다
        const row = ev.target.closest && ev.target.closest('[data-nf-row]');
        const a = row && row.querySelector('[data-item]');
        if (!a || !row.draggable) return;
        closeMenus();
        const id = a.getAttribute('data-item');
        drag = { id, from: fs.placeOf(id), target: null, timer: null, timerFor: null };
        ev.dataTransfer.effectAllowed = 'move';
        // 링크에서 시작한 끌기는 브라우저가 링크 주소를 실어 둔다 — 비우지 않으면 줄이 아니라 주소가 놓인다.
        if (ev.dataTransfer.clearData) ev.dataTransfer.clearData();
        ev.dataTransfer.setData('text/plain', nameOf(id) || id);
        // 줄을 바로 흐리게 하면 브라우저가 흐린 모습을 끄는 그림으로 잡는다 — 한 박자 뒤에 건다.
        requestAnimationFrame(() => { if (drag && drag.id === id) a.classList.add('framed-nav__item--dragging'); });
    }

    function onDragOver(ev) {
        if (!drag) return;
        const group = groupAt(ev.target);
        if (group === null) return;
        ev.preventDefault();
        ev.dataTransfer.dropEffect = group === drag.from ? 'none' : 'move';
        if (drag.target !== group) {
            drag.target = group;
            markDrop(group);
        }
        const onHead = ev.target.closest('.framed-nav__group, .framed-nav__group-row');
        if (onHead && fs.collapsed().has(group)) {
            if (drag.timerFor !== group) {
                clearTimeout(drag.timer);
                drag.timerFor = group;
                drag.timer = setTimeout(() => { if (drag && drag.target === group) springOpen(group); }, SPRING_OPEN_MS);
            }
        } else if (drag.timerFor !== null) {
            clearTimeout(drag.timer);
            drag.timerFor = null;
        }
    }

    function onDragLeave(ev) {
        if (!drag || (ev.relatedTarget && nav.contains(ev.relatedTarget))) return;
        drag.target = null;
        markDrop(null);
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
        drag = null;
        if (!nav) return;
        markDrop(null);
        nav.querySelectorAll('.framed-nav__item--dragging').forEach(a => a.classList.remove('framed-nav__item--dragging'));
    }

    /** 그린 목록에 끌기를 단다. 목록 칸(nav)은 다시 그려져도 같은 요소라 리스너는 한 번만 단다. */
    function wire(target) {
        if (nav !== target) {
            nav = target;
            nav.addEventListener('click', onClick);
            nav.addEventListener('dragstart', onDragStart);
            nav.addEventListener('dragover', onDragOver);
            nav.addEventListener('dragleave', onDragLeave);
            nav.addEventListener('drop', onDrop);
            nav.addEventListener('dragend', endDrag);
            document.addEventListener('click', ev => { if (!ev.target.closest || !ev.target.closest('[data-nf-menu]')) closeMenus(); });
            document.addEventListener('keydown', ev => { if (ev.key === 'Escape') closeMenus(true); });
            // 띄운 메뉴는 목록과 함께 스크롤되지 않는다 — 목록을 스크롤하면 닫는다.
            nav.addEventListener('scroll', () => closeMenus());
        }
        const movable = writable() && fs.folders().length > 0;
        if (!movable) {
            nav.querySelectorAll('[data-item]').forEach(a => { a.draggable = false; });
            return;
        }
        // 줄(a) 안에는 단추를 둘 수 없다 — 줄을 감싸고 손잡이를 그 곁에 둔다. 목록은 그릴 때마다 새로 서므로 그때마다 단다.
        nav.querySelectorAll('[data-item]').forEach(a => {
            if (a.parentNode.hasAttribute('data-nf-row')) return;
            const id = a.getAttribute('data-item');
            const row = document.createElement('div');
            row.className = 'framed-nav__row';
            row.setAttribute('data-nf-row', id);
            row.draggable = true;
            a.draggable = true;
            a.parentNode.insertBefore(row, a);
            row.appendChild(a);
            row.insertAdjacentHTML('afterbegin', gripHtml(id));
        });
    }

    // ── 폴더 만들기·이름·삭제 ───────────────────────────────────────────────

    function adoptSaved(saved, doneKey) {
        fs.adopt(saved);
        notify(I18n.t(doneKey), 'success');
        onChange();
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
        if (saved !== undefined) adoptSaved(saved, 'ops.folder.saved');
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
        const saved = await guard(() => api.post('/' + encodeURIComponent(f.id) + '/delete', {}), I18n.t('ops.folder.saveFailed'));
        if (saved !== undefined) adoptSaved(saved, 'ops.folder.deleted');
    }

    return { load, groups, collapse, wire, create, writable, arrange: fs.arrange };
}
