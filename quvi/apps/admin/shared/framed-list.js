/**
 * 목록 틀 — 왼쪽 위 단추로 접고 펴는 목록(맨 위 찾기 칸, 거르기 대신 묶음), 고른 것이 하나씩 서는 탭 줄, 그 가운데 하나를 그리는 판.
 * 틀의 탭은 itemTabs 가 든다. Agent 의 목록 탭들이 이 틀이다.
 *
 * 무엇을 목록에 싣고 판에 어떻게 그리는지는 화면이 정한다(groups·renderItem). 판의 고친 것을 맡기는 것도 화면이다(dirty·onLeave).
 */
import { esc, el } from './ops-common.js';
import { itemTabs } from './item-tabs.js';

const CHEVRON = '<svg class="framed-nav__chevron" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5"'
    + ' stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="9 18 15 12 9 6"/></svg>';
const MENU = '<svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"'
    + ' aria-hidden="true"><line x1="4" y1="6" x2="20" y2="6"/><line x1="4" y1="12" x2="20" y2="12"/><line x1="4" y1="18" x2="20" y2="18"/></svg>';
const SEARCH = '<svg class="framed-search__icon" viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2"'
    + ' stroke-linecap="round" aria-hidden="true"><circle cx="11" cy="11" r="7"/><line x1="16.5" y1="16.5" x2="21" y2="21"/></svg>';
export const LOCK = '<svg viewBox="0 0 24 24" width="12" height="12" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"'
    + ' stroke-linejoin="round" aria-hidden="true"><rect x="4" y="11" width="16" height="10" rx="2"/><path d="M8 11V7a4 4 0 0 1 8 0v4"/></svg>';

/**
 * @param host        탭의 판(`[data-panel]`) — 처음 render 때 틀을 그려 넣는다
 * @param key         요소 id 에 쓰는 짧은 이름(Prompts …) — idPrefix 뒤에 붙는다
 * @param storageKey  연 탭을 브라우저에 남기는 열쇠 — 화면마다, 필요하면 Universe 마다 따로 둔다
 * @param navOpenKey  목록을 편 채인가를 남기는 열쇠
 * @param groups      () → [{ label, id?, actions?, keep?, emptyText?, items: [{ id, label, sub?, off?, head?, lock?, mark?, tags? }] }]
 *                    — 한 항목이 여러 묶음에 서도 된다.
 *                    head 가 같은 이웃 항목은 묶음 안 소제목 아래 모여 label 을 자르지 않고 다 보인다 — 소제목 순서로 늘어세워 넘긴다.
 *                    lock 은 자물쇠 아이콘의 이름표(고칠 수 없는 항목). mark `{ tone, label }` 은 이름 앞 점(판정 — 켬·대기 …), tags
 *                    `[{ label, tone? }]` 는 이름 뒤 작은 꼬리표다. 묶음의 actions 는 머리 오른쪽 markup(⋯ 메뉴), keep 이면 비어도 선다
 *                    (emptyText 가 그 자리에 선다 — 끌어 넣을 자리)
 * @param exists      id 가 아직 있는가
 * @param renderItem  (id, pane) → 판에 그린다. id 가 null 이면 빈 판
 * @param dirty       id 에 저장하지 않은 것이 있는가(지금 탭이면 판의 값, 아니면 맡긴 것)
 * @param onLeave     지금 탭을 떠나기 직전 — 고친 것을 맡긴다
 * @param onDiscard   닫은 탭의 맡긴 것을 버린다
 * @param legend      목록 맨 위 한 줄 markup(아이콘이 무엇을 뜻하나)
 * @param listFooter  목록 아래에 덧붙이는 markup(사람별 Custom context 열기 등) — 그 손잡이는 bindFooter 가 건다
 * @param searchAside 찾기 칸 오른쪽 markup(만들기 단추 등), listHead 는 찾기 줄 아래 markup(거르기) — 둘의 손잡이는 bindHead(목록) 가 건다
 * @param collapse    묶음의 접힘을 화면이 들 때 `{ isOpen(group), toggle(group) }` — 없으면 묶음 이름으로 이 틀이 들고 새로 열면 잊는다
 */
export function framedList({ host, key, idPrefix, storageKey, navOpenKey, title, groups, exists, renderItem, dirty = () => false, onLeave = () => {},
    onDiscard = () => {}, searchLabel, emptyText, noMatchText, legend = '', listFooter = () => '', bindFooter = () => {}, labels,
    searchAside = '', listHead = '', bindHead = () => {}, collapse = null }) {
    const id = suffix => idPrefix + key + suffix;
    const shut = new Set();
    const groupKey = g => (g.id !== undefined ? String(g.id) : g.label);
    const folding = collapse || {
        isOpen: g => !shut.has(groupKey(g)),
        toggle: g => { if (shut.has(groupKey(g))) shut.delete(groupKey(g)); else shut.add(groupKey(g)); }
    };
    let shown = [];
    let tabs = null;

    function frame() {
        host.classList.add('framed-list');
        host.innerHTML = `
            <button type="button" class="button button--ghost button--sm button--square framed-list__menu" id="${id('Toggle')}"
                    aria-controls="${id('List')}" aria-expanded="true" aria-label="${esc(title)}" data-tooltip="${esc(title)}">${MENU}</button>
            <aside class="framed-list__list" id="${id('List')}">
                <div class="framed-list__search"><label class="framed-search">${SEARCH}
                    <input type="search" class="framed-search__input" id="${id('Filter')}" placeholder="${esc(searchLabel)}"
                           aria-label="${esc(searchLabel)}" autocomplete="off"></label>${searchAside}</div>${listHead}
                <nav class="framed-nav" id="${id('Nav')}" aria-label="${esc(title)}"></nav>
            </aside>
            <div class="framed-list__main">
                <div class="item-tabs" role="tablist" translate="no" id="${id('Tabs')}" aria-label="${esc(title)}"></div>
                <div class="framed-list__panel" id="${id('Panel')}" role="tabpanel"><div id="${id('Pane')}"></div></div>
            </div>`;
        tabs = itemTabs({
            strip: el(id('Tabs')),
            frame: host,
            toggle: el(id('Toggle')),
            panel: el(id('Panel')),
            storageKey,
            navOpenKey,
            exists,
            dirty,
            onLeave,
            onShow: async itemId => { renderList(); await show(itemId); },
            onDiscard,
            labels
        });
        el(id('Filter')).addEventListener('input', ev => filter(ev.target.value));
        bindHead(el(id('List')));
    }

    async function show(itemId) {
        const pane = el(id('Pane'));
        if (!itemId) {
            pane.innerHTML = `<div class="empty-state">${esc(emptyText)}</div>`;
            return;
        }
        await renderItem(itemId, pane);
        tabs.mark();
    }

    function itemHtml(it, active) {
        const on = String(it.id) === String(active);
        const under = it.head !== undefined;
        const lock = it.lock ? `<span class="framed-nav__lock" role="img" aria-label="${esc(it.lock)}" data-tooltip="${esc(it.lock)}">${LOCK}</span>` : '';
        const mark = it.mark ? `<span class="${'framed-nav__mark framed-nav__mark--' + esc(it.mark.tone)}" role="img" aria-label="${esc(it.mark.label)}"`
            + ` data-tooltip="${esc(it.mark.label)}"></span>` : '';
        const tags = (it.tags || []).map(t => `<span class="framed-nav__tag${t.tone ? ' framed-nav__tag--' + esc(t.tone) : ''}">${esc(t.label)}</span>`).join('');
        return `
                    <a href="#" class="framed-nav__item${under ? ' framed-nav__item--under' : ''}${it.off ? ' framed-nav__item--off' : ''}${on ? ' framed-nav__item--active' : ''}"
                       data-item="${esc(it.id)}" data-filter-text="${esc(String(it.filterText || it.label).toLowerCase())}"${on ? ' aria-current="true"' : ''}>
                        ${mark}<span class="framed-nav__name" title="${esc(it.label)}">${esc(it.label)}</span>
                        ${it.sub ? `<span class="framed-nav__sub">${esc(it.sub)}</span>` : ''}${tags}${lock}
                    </a>`;
    }

    /** head 가 같은 이웃끼리 소제목 하나 아래 모은다. head 가 없는 항목은 그대로 선다. */
    function itemsHtml(items, active) {
        let out = '';
        for (let i = 0; i < items.length;) {
            const head = items[i].head;
            if (head === undefined) { out += itemHtml(items[i++], active); continue; }
            let j = i;
            while (j < items.length && items[j].head === head) j++;
            out += `<div data-cluster>
                    <div class="framed-nav__subhead"><span class="framed-nav__subhead-name">${esc(head)}</span><span class="framed-nav__subhead-count">${j - i}</span></div>${
                        items.slice(i, j).map(it => itemHtml(it, active)).join('')}
                </div>`;
            i = j;
        }
        return out;
    }

    function renderList() {
        const nav = el(id('Nav'));
        const active = tabs.active();
        const list = groups();
        shown = list;
        nav.innerHTML = (legend && list.length ? `<p class="framed-nav__legend">${legend}</p>` : '') + list.map((g, i) => {
            const open = folding.isOpen(g);
            const listId = id('Group' + i);
            const toggle = `<button type="button" class="framed-nav__group" data-group="${esc(g.label)}" data-group-at="${i}" aria-expanded="${open}" aria-controls="${listId}">
                    ${CHEVRON}<span class="framed-nav__group-name">${esc(g.label)}</span>
                    <span class="pill pill--neutral pill--rounded">${g.items.length}</span>
                </button>`;
            const empty = !g.items.length && g.emptyText ? `<p class="framed-nav__placeholder">${esc(g.emptyText)}</p>` : '';
            return `<section class="framed-nav__section"${g.id !== undefined ? ` data-group-id="${esc(g.id)}"` : ''}${g.keep ? ' data-keep' : ''}>
                ${g.actions ? `<div class="framed-nav__group-row">${toggle}${g.actions}</div>` : toggle}
                <div class="framed-nav__nodes" id="${listId}"${open ? '' : ' hidden'}>${itemsHtml(g.items, active)}${empty}
                </div>
            </section>`;
        }).join('') + `<p class="settings-hint framed-nav__empty" data-nav-nomatch hidden>${esc(noMatchText)}</p>` + listFooter();
        nav.querySelectorAll('[data-group]').forEach(btn => btn.addEventListener('click', () => {
            folding.toggle(shown[Number(btn.getAttribute('data-group-at'))]);
            renderList();
        }));
        nav.querySelectorAll('[data-item]').forEach(a => a.addEventListener('click', ev => {
            ev.preventDefault();
            tabs.pick(a.getAttribute('data-item'));
        }));
        bindFooter(nav);
        filter(el(id('Filter')).value);
    }

    /** 이름·설명으로 거른다. 맞는 줄이 없는 묶음·소제목은 머리째 숨기고, 거르는 동안은 접어 둔 묶음도 편다. */
    function filter(text) {
        const nav = el(id('Nav'));
        const q = text.trim().toLowerCase();
        let any = false;
        nav.querySelectorAll('.framed-nav__section').forEach(section => {
            let hit = false;
            section.querySelectorAll('[data-item]').forEach(a => {
                const on = !q || a.getAttribute('data-filter-text').includes(q);
                a.hidden = !on;
                hit = hit || on;
            });
            section.querySelectorAll('[data-cluster]').forEach(cluster => {
                cluster.hidden = Array.from(cluster.querySelectorAll('[data-item]')).every(a => a.hidden);
            });
            // 비어도 서는 묶음(끌어 넣을 자리)은 거르지 않을 때만 선다
            section.hidden = !hit && (!!q || !section.hasAttribute('data-keep'));
            any = any || !section.hidden;
            const list = section.querySelector('.framed-nav__nodes');
            if (list) list.hidden = !q && !folding.isOpen(shown[Number(section.querySelector('[data-group]').getAttribute('data-group-at'))]);
        });
        const none = nav.querySelector('[data-nav-nomatch]');
        if (none) none.hidden = any || !nav.querySelector('.framed-nav__section');
    }

    return {
        /** 탭을 열 때마다 — 처음이면 틀을 세우고 남겨 둔 탭을 되살린다. 그다음은 목록과 지금 판을 다시 그린다(저장 뒤 포함). */
        async render(fallback, fromAddress = null) {
            if (!tabs) {
                frame();
                tabs.restore(fromAddress, fallback);
            } else {
                // 연 탭이 없으면 처음처럼 fallback 을 연다 — 빈 목록에 첫 항목을 만든 뒤 판이 '없습니다' 로 남지 않게
                tabs.prune(fallback);
            }
            renderList();
            tabs.render();
            await show(tabs.active());
        },
        /** 목록만 다시 그린다 — 거르기·폴더 옮기기처럼 판은 그대로인 때. 판까지 다시 읽게 하려면 render 다. */
        list: () => { if (tabs) { renderList(); tabs.render(); } },
        open: itemId => tabs.open(itemId),
        mark: () => tabs?.mark(),
        active: () => tabs?.active() ?? null,
        ids: () => tabs?.ids() ?? [],
        name: itemId => (labels?.name ? labels.name(itemId) : itemId)
    };
}
