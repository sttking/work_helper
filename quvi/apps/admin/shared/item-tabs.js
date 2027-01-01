/**
 * 목록 틀의 탭 줄 — 왼쪽 위 단추로 같은 틀 안에서 접고 펴는 목록(맨 위 찾기 칸), 목록에서 고른 것이 하나씩 서는 탭 줄, 그 가운데 하나를 그리는 판.
 * 무엇을 그리고 고친 것을 어떻게 맡기는지는 화면이 정한다(onShow·onLeave·dirty). 여기는 연 것의 순서와 지금 것, 목록을 편 채인가만 든다.
 *
 * 연 것의 목록은 브라우저에 남는다(storageKey). 주소에는 지금 것만 싣는다 — 그것은 화면이 onShow 에서 적는다.
 */
import { esc, confirmAction } from './ops-common.js';

// 좁은 화면은 목록을 판 위에 쌓는다(framed-list.css) — 거기서는 늘 접힌 채로 시작하고, 고르면 다시 접어 판이 첫 화면에 선다.
const narrow = () => typeof window.matchMedia === 'function' && window.matchMedia('(max-width: 900px)').matches;

function readStored(key, fallback) {
    try {
        const raw = localStorage.getItem(key);
        return raw === null ? fallback : JSON.parse(raw);
    } catch (e) {
        return fallback;
    }
}

function store(key, value) {
    try { localStorage.setItem(key, JSON.stringify(value)); } catch (e) { /* 저장 못 해도 지금 화면은 그대로 선다 */ }
}

const CLOSE_ICON = '<svg viewBox="0 0 24 24" width="12" height="12" fill="none" stroke="currentColor" stroke-width="2.5"'
    + ' stroke-linecap="round" aria-hidden="true"><line x1="6" y1="6" x2="18" y2="18"/><line x1="18" y1="6" x2="6" y2="18"/></svg>';

/**
 * @param strip     탭이 설 tablist 자리. 없으면 탭 줄 없이 목록·판만 돈다
 * @param frame     목록·판을 감싼 `.framed-list` — 접으면 `--closed` 가 붙는다. 접고 펴는 것은 이 클래스 하나뿐이다(다시 그리면 깜빡인다)
 * @param toggle    목록을 접고 펴는 단추(`aria-expanded` 를 이것이 단다)
 * @param navOpenKey 목록을 편 채인가를 남기는 열쇠 — 화면마다 따로 둔다
 * @param panel     판 — 그 안의 input·change 로 지금 탭의 점을 고친다
 * @param exists    id 가 아직 있는가(Version 을 바꾸면 사라질 수 있다)
 * @param isOff     흐리게 그릴 탭인가
 * @param dirty     id 에 고치고 저장하지 않은 것이 있는가 — 지금 탭이면 판의 값, 아니면 맡긴 것
 * @param onLeave   지금 탭을 떠나기 직전(고친 것을 맡길 때) — 닫아서 떠날 때는 부르지 않는다
 * @param onShow    id 를 지금 탭으로 그린다. id 가 null 이면 빈 판
 * @param onDiscard 닫은 탭의 맡긴 것을 버린다
 * @param labels    { close(name), closeDirty(name), name?(id) } — name 이 없으면 id 를 그대로 탭 이름으로 쓴다
 */
export function itemTabs({ strip, frame, toggle, panel, storageKey, navOpenKey, exists, isOff = () => false, dirty = () => false,
    onLeave = () => {}, onShow, onDiscard = () => {}, labels }) {
    let ids = [];
    let active = null;

    const save = () => store(storageKey, ids);

    function setNavOpen(open, remember = true) {
        frame?.classList.toggle('framed-list--closed', !open);
        toggle?.setAttribute('aria-expanded', String(open));
        if (remember && !narrow()) store(navOpenKey, open);
    }
    const navOpen = () => !frame?.classList.contains('framed-list--closed');

    function render() {
        if (!strip) return;
        strip.innerHTML = ids.map(id => {
            const on = id === active;
            const name = labels.name ? labels.name(id) : id;
            const close = labels.close(name);
            return `<div class="item-tab${on ? ' item-tab--active' : ''}${dirty(id) ? ' item-tab--dirty' : ''}" data-ntab="${esc(id)}">
                <button type="button" class="item-tab__name" role="tab" aria-selected="${on}" aria-controls="${esc(panel?.id || '')}"
                        tabindex="${on ? '0' : '-1'}" title="${esc(name)}" data-ntab-open="${esc(id)}"${isOff(id) ? ' data-off' : ''}>${esc(name)}</button>
                <button type="button" class="item-tab__close" data-ntab-close="${esc(id)}" aria-label="${esc(close)}" data-tooltip="${esc(close)}">
                    <span class="item-tab__dot" aria-hidden="true"></span>${CLOSE_ICON}</button>
            </div>`;
        }).join('');
        strip.querySelector('.item-tab--active')?.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
    }

    /** 고치는 동안 지금 탭의 점만 바꾼다 — 탭 줄을 다시 그리면 그 줄의 초점이 날아간다. */
    function mark() {
        strip?.querySelector('.item-tab--active')?.classList.toggle('item-tab--dirty', !!active && dirty(active));
    }

    /** id 를 탭으로 연다 — 이미 열려 있으면 그 탭으로 간다. */
    async function open(id, { force = false } = {}) {
        id = String(id);
        if (!exists(id)) return;
        if (!ids.includes(id)) {
            ids.push(id);
            save();
        }
        if (id === active && !force) {
            render();
            return;
        }
        if (active) onLeave(active);
        active = id;
        render();
        await onShow(id);
    }

    async function close(id) {
        if (dirty(id) && !await confirmAction(labels.closeDirty(labels.name ? labels.name(id) : id))) return;
        const at = ids.indexOf(id);
        if (at < 0) return;
        ids.splice(at, 1);
        save();
        onDiscard(id);
        if (id !== active) {
            render();
            return;
        }
        active = ids[Math.min(at, ids.length - 1)] || null;
        if (!active) setNavOpen(true, false);
        render();
        await onShow(active);
    }

    /** 목록에서 골랐다 — 좁은 화면이면 목록을 접어 판을 첫 화면에 세운다. */
    async function pick(id) {
        if (narrow()) setNavOpen(false, false);
        await open(id);
    }

    /**
     * 처음 열 때 — 남겨 둔 탭 가운데 아직 있는 것만 되살리고, 주소가 가리키는 것을 더한다. 연 것이 없으면 fallback 을 연다.
     * 그리지는 않는다: 지금 것을 돌려줄 뿐이고, 그리는 것은 화면이 고른 때에 한다.
     */
    function restore(fromAddress, fallback) {
        const stored = readStored(storageKey, []);
        ids = (Array.isArray(stored) ? stored : []).filter((id, i, all) => exists(id) && all.indexOf(id) === i);
        if (fromAddress && exists(fromAddress) && !ids.includes(fromAddress)) ids.push(fromAddress);
        if (!ids.length && fallback && exists(fallback)) ids.push(fallback);
        save();
        active = fromAddress && exists(fromAddress) ? fromAddress : (ids[0] || null);
        setNavOpen(!narrow() && readStored(navOpenKey, true) !== false, false);
        render();
        return active;
    }

    toggle?.addEventListener('click', () => setNavOpen(!navOpen()));
    // 고친 것은 칸의 change·input 으로 온다(Monaco 칸도 change 를 낸다)
    ['input', 'change'].forEach(type => panel?.addEventListener(type, () => mark()));
    strip?.addEventListener('click', ev => {
        const x = ev.target.closest('[data-ntab-close]');
        if (x) { close(x.getAttribute('data-ntab-close')); return; }
        const tab = ev.target.closest('[data-ntab-open]');
        if (tab) open(tab.getAttribute('data-ntab-open'));
    });
    // 넘친 탭 줄은 스크롤바 없이(판과 이어지게) 휠로 옆으로 넘긴다 — 세로 휠을 가로로 옮긴다
    strip?.addEventListener('wheel', ev => {
        if (strip.scrollWidth <= strip.clientWidth || Math.abs(ev.deltaX) > Math.abs(ev.deltaY)) return;
        ev.preventDefault();
        strip.scrollLeft += ev.deltaY;
    }, { passive: false });
    // 가운데 단추로 누르면 닫는다 — 브라우저 탭과 같다
    strip?.addEventListener('auxclick', ev => {
        const tab = ev.button === 1 && ev.target.closest('[data-ntab]');
        if (tab) { ev.preventDefault(); close(tab.getAttribute('data-ntab')); }
    });
    strip?.addEventListener('keydown', ev => {
        const tabs = Array.from(strip.querySelectorAll('[data-ntab-open]'));
        const at = tabs.indexOf(document.activeElement);
        if (at < 0) return;
        if (ev.key === 'Delete') { ev.preventDefault(); close(tabs[at].getAttribute('data-ntab-open')); return; }
        const to = ev.key === 'ArrowRight' ? (at + 1) % tabs.length : ev.key === 'ArrowLeft' ? (at - 1 + tabs.length) % tabs.length
            : ev.key === 'Home' ? 0 : ev.key === 'End' ? tabs.length - 1 : -1;
        if (to < 0) return;
        ev.preventDefault();
        tabs[to].focus();
    });

    /**
     * 지운 행처럼 더는 없는 것의 탭을 걷는다 — 지금 것이 사라졌으면 남은 첫 탭이, 남은 탭도 없으면 fallback 이 지금 것이 된다.
     * 그리지는 않는다(restore 와 같다). 지금 것을 돌려준다.
     */
    function prune(fallback = null) {
        const kept = ids.filter(id => exists(id));
        if (kept.length !== ids.length) {
            ids.filter(id => !kept.includes(id)).forEach(id => onDiscard(id));
            ids = kept;
            save();
        }
        if (active && !ids.includes(active)) active = ids[0] || null;
        if (!active && fallback && exists(fallback)) {
            ids = [String(fallback)];
            save();
            active = ids[0];
        }
        return active;
    }

    return {
        open, close, pick, restore, render, mark, prune,
        active: () => active,
        ids: () => ids.slice()
    };
}
