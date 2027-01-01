/**
 * 어드민 앱의 왼쪽 레일 — web_quvi global-sidebar.html 의 운영 목록과 global-sidebar.js 의 그 동작(지금 자리 표시·묶음 flyout·접기).
 * 줄은 registry.js 의 MENU 에서 그 사람에게 열린 것만 그린다(web_quvi 의 `th:if="${can.…}"`).
 *
 * DOM 계약: `#gnbNav`(그릴 자리) · `#gnbToggle`(접기 단추). 접힘은 `html.gnb-collapsed` 한 곳에 산다.
 */

var CHEVRON = '<svg fill="none" stroke="currentColor" viewBox="0 0 24 24" stroke-width="3" stroke-linecap="round" stroke-linejoin="round">'
    + '<polyline points="9 18 15 12 9 6"/></svg>';

function esc(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) {
        return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
}

// badge 는 아이콘 우상단에 붙는 신호 점의 id — 채우기 전까지는 비어 있고 CSS 로 숨겨진다(채우는 것은 그 신호의 모듈). alert 면 급한
// 신호('!')이고, 아니면 볼 것이 쌓였다는 파란 점이다.
function iconHtml(paths, badge, alert) {
    return '<span class="gnb-item-icon"><svg fill="none" stroke="currentColor" viewBox="0 0 24 24" stroke-width="1.5" '
        + 'stroke-linecap="round" stroke-linejoin="round">' + paths + '</svg>'
        + (badge ? '<span class="gnb-signals"><span class="gnb-badge' + (alert ? ' gnb-badge--alert' : '') + '" id="' + esc(badge) + '"></span></span>' : '')
        + '</span>';
}

function rowHtml(row) {
    return '<a href="' + esc(row.path) + '" class="gnb-item" data-path="' + esc(row.path) + '"'
        + (row.alsoPath && row.alsoPath.length ? ' data-also-path="' + esc(row.alsoPath.join(' ')) + '"' : '') + '>'
        + iconHtml(row.icon, row.badge, row.badgeAlert) + '<span class="gnb-item-text">' + esc(row.label) + '</span></a>';
}

function groupHtml(group, rows) {
    var panel = 'gnbFlyout-' + group.group;
    return '<div class="gnb-group">'
        + '<button type="button" class="gnb-group__head" data-group="' + esc(group.group) + '" aria-expanded="false" aria-controls="' + panel + '">'
        + iconHtml(group.icon) + '<span class="gnb-item-text">' + esc(group.label) + '</span>'
        + '<span class="gnb-group__chevron" aria-hidden="true">' + CHEVRON + '</span></button>'
        + '<div class="gnb-flyout" id="' + panel + '" hidden><p class="gnb-flyout__title">' + esc(group.label) + '</p>'
        + rows.map(rowHtml).join('') + '</div></div>';
}

/**
 * 그 사람에게 열린 줄만 — 묶음은 안의 줄이 하나라도 설 때만 선다(web_quvi 의 묶음 `th:if` 가 안의 `can` 을 OR 한 것과 같다).
 * 가름선은 그 아래(다음 가름선까지)의 줄이 하나라도 설 때만 선다(web_quvi `gnb-divider` 의 `th:if`). `opens(gate, row)` 는 그 줄의
 * 화면이 열리는가 — `row` 는 그 줄이다(설정이 다시 닫는 줄, {@link menuOpens}).
 */
export function visibleMenu(menu, opens) {
    var out = [];
    var divider = null;
    menu.forEach(function (entry) {
        if (entry.divider) {
            divider = entry;
            return;
        }
        var shown = null;
        if (entry.rows) {
            var rows = entry.rows.filter(function (r) { return opens(r.gate, r); });
            if (rows.length) shown = Object.assign({}, entry, { rows: rows });
        } else if (opens(entry.gate, entry)) {
            shown = entry;
        }
        if (!shown) return;
        if (divider) out.push(divider);
        divider = null;
        out.push(shown);
    });
    return out;
}

/** 열린 줄을 web_quvi 목록의 순서대로 펼친 것 — 첫 줄이 앱을 열었을 때 서는 화면이다(web_quvi [Admin] 의 adminHome). */
export function visibleRows(menu, opens) {
    var rows = [];
    visibleMenu(menu, opens).forEach(function (entry) {
        if (!entry.divider) (entry.rows || [entry]).forEach(function (r) { rows.push(r); });
    });
    return rows;
}

/**
 * 역할에 더해 Universe·배포의 설정이 다시 닫는 줄(`shownIf`)까지 잰 `opens(gate, row)` 를 resolve 한다. 조건은 역할이 그 줄을 열 때만,
 * 이름마다 한 번 부른다(`conditions[name]()` → 세울지). 못 읽은 조건은 세운다 — web_quvi 의 사이드바가 그렇다.
 *
 * 조건이 `{ check, closesScreen }` 이면 줄과 함께 그 줄의 화면도 닫는다(web_quvi 가 꺼진 기능의 주소에 꺼짐 화면을 세운 것) — resolve 한
 * 함수의 `closed` 는 그렇게 닫힌 문 → 까닭의 문장 key 다. 화면 고르기(core/screens.js)가 그 문의 주소에서 첫 화면으로 옮기며 그 문장을 쓴다.
 */
export function menuOpens(menu, opens, conditions) {
    var asked = {};
    var gatesOf = {};
    menu.forEach(function (entry) {
        (entry.rows || [entry]).forEach(function (r) {
            var name = r.shownIf;
            if (!name || !opens(r.gate)) return;
            (gatesOf[name] = gatesOf[name] || []).push(r.gate);
            if (asked[name]) return;
            var condition = conditions && conditions[name];
            var check = typeof condition === 'function' ? condition : condition && condition.check;
            asked[name] = check
                ? Promise.resolve().then(check).then(function (on) { return on !== false; }, function () { return true; })
                : Promise.resolve(true);
        });
    });
    var names = Object.keys(asked);
    return Promise.all(names.map(function (n) { return asked[n]; })).then(function (results) {
        var on = {};
        var closed = new Map();
        names.forEach(function (n, i) {
            on[n] = results[i];
            var condition = conditions && conditions[n];
            if (!results[i] && condition && condition.closesScreen) {
                gatesOf[n].forEach(function (g) { closed.set(g, condition.closesScreen); });
            }
        });
        var shown = function (gate, row) {
            return opens(gate) && !closed.has(gate) && !(row && row.shownIf && on[row.shownIf] === false);
        };
        shown.closed = closed;
        return shown;
    });
}

// ===== 지금 자리 =====

function under(path, navPath) {
    return path === navPath || path.indexOf(navPath + '/') === 0;
}

/** 그 주소의 줄이 든 묶음의 이름 — 묶음 밖의 줄이거나 줄이 없으면 null. */
export function groupAt(menu, path) {
    var group = menu.filter(function (entry) {
        return entry.rows && entry.rows.some(function (r) {
            return [r.path].concat(r.alsoPath || []).some(function (p) { return under(path, p); });
        });
    })[0];
    return group ? group.group : null;
}

/**
 * web_quvi global-sidebar.js 의 markActive — 줄은 주소의 앞부분으로 집고(`data-also-path` 의 주소들도), 묶음 안의 줄이 켜졌으면 머리도
 * 켠다(패널은 닫힌 채라 안 그러면 레일 어디에도 지금 자리가 없다).
 */
export function markActive(path) {
    function covers(navPath) { return under(path, navPath); }
    document.querySelectorAll('#gnbNav .gnb-item[data-path]').forEach(function (item) {
        // 빈 조각은 거른다 — covers('') 는 모든 주소를 집는다.
        var active = covers(item.getAttribute('data-path'))
            || (item.getAttribute('data-also-path') || '').split(/\s+/).some(function (p) { return !!p && covers(p); });
        item.classList.toggle('is-active', active);
        if (active) item.setAttribute('aria-current', 'page');
        else item.removeAttribute('aria-current');
    });
    document.querySelectorAll('#gnbNav .gnb-group').forEach(function (group) {
        var head = group.querySelector('.gnb-group__head');
        if (head) head.classList.toggle('is-active', !!group.querySelector('.gnb-item.is-active'));
    });
}

// ===== 묶음 flyout =====

var closeAllFlyouts = function () {};

/**
 * 공개(disclosure) 패턴 — `role="menu"` 는 안의 `<a>` 에서 링크 의미를 걷어낸다. 포커스를 가두지 않고, 묶음 밖으로 나가면 닫는다.
 * hover 로 열지 않는다.
 */
function initFlyouts() {
    var heads = Array.prototype.slice.call(document.querySelectorAll('#gnbNav .gnb-group__head'));
    if (heads.length === 0) return;

    function panelOf(head) {
        return document.getElementById(head.getAttribute('aria-controls'));
    }
    function itemsOf(panel) {
        return Array.prototype.slice.call(panel.querySelectorAll('.gnb-item'));
    }
    // 패널은 frame 좌표로 뜬다 — 머리의 위치에서 좌표를 계산해 심고, 아래로 넘치면 위로 끌어올린다.
    function place(head, panel) {
        var rect = head.getBoundingClientRect();
        panel.style.left = '0px';
        panel.style.left = Math.max(8, Math.min(rect.right + 6, window.innerWidth - panel.offsetWidth - 8)) + 'px';
        panel.style.top = '0px';
        panel.style.top = Math.min(rect.top, Math.max(8, window.innerHeight - panel.offsetHeight - 8)) + 'px';
    }
    function close(head, focusHead) {
        var panel = panelOf(head);
        if (!panel || panel.hidden) return;
        panel.hidden = true;
        head.setAttribute('aria-expanded', 'false');
        if (focusHead) head.focus();
    }
    function closeAll(except) {
        heads.forEach(function (h) { if (h !== except) close(h, false); });
    }
    function open(head, focusFirst) {
        var panel = panelOf(head);
        if (!panel) return;
        closeAll(head);
        panel.hidden = false;
        head.setAttribute('aria-expanded', 'true');
        place(head, panel);
        if (focusFirst) {
            var list = itemsOf(panel);
            if (list.length) list[0].focus();
        }
    }
    function isOpen(head) {
        return head.getAttribute('aria-expanded') === 'true';
    }

    heads.forEach(function (head) {
        var group = head.closest('.gnb-group');
        var panel = panelOf(head);
        if (!group || !panel) return;
        // Enter·Space 는 <button> 이 이미 click 으로 준다 — 여기서 또 받으면 열고 바로 닫는다.
        head.addEventListener('click', function () {
            if (isOpen(head)) close(head, false); else open(head, false);
        });
        head.addEventListener('keydown', function (ev) {
            if (ev.key === 'ArrowRight' || ev.key === 'ArrowDown') {
                ev.preventDefault();
                open(head, true);
            } else if (ev.key === 'Escape') {
                close(head, false);
            }
        });
        panel.addEventListener('keydown', function (ev) {
            if (ev.key === 'Escape' || ev.key === 'ArrowLeft') {
                ev.preventDefault();
                return close(head, true);
            }
            var step = ev.key === 'ArrowDown' ? 1 : (ev.key === 'ArrowUp' ? -1 : 0);
            var list = itemsOf(panel);
            if (step !== 0) {
                ev.preventDefault();
                var at = list.indexOf(document.activeElement);
                list[(at + step + list.length) % list.length].focus();
            } else if (ev.key === 'Home' || ev.key === 'End') {
                ev.preventDefault();
                list[ev.key === 'Home' ? 0 : list.length - 1].focus();
            }
        });
        // Tab 으로 패널을 벗어나면 닫는다. relatedTarget 이 null 이면 창 자체를 떠난 것이다.
        group.addEventListener('focusout', function (ev) {
            if (ev.relatedTarget && !group.contains(ev.relatedTarget)) close(head, false);
        });
    });

    // 패널 안의 줄을 누르면 그 화면으로 가고 패널은 닫는다 — web_quvi 는 페이지가 바뀌며 닫혔다.
    document.addEventListener('click', function (ev) {
        var inGroup = ev.target.closest && ev.target.closest('.gnb-group');
        var onRow = ev.target.closest && ev.target.closest('.gnb-flyout .gnb-item');
        if (!inGroup || onRow) closeAll(null);
    });
    window.addEventListener('resize', function () { closeAll(null); });
    var nav = document.getElementById('gnbNav');
    if (nav) {
        nav.addEventListener('scroll', function () {
            heads.forEach(function (h) { if (isOpen(h)) place(h, panelOf(h)); });
        });
    }
    closeAllFlyouts = function () { closeAll(null); };
}

// ===== 접기 =====

function phone() {
    return typeof window.matchMedia === 'function' ? window.matchMedia('(max-width: 767px)') : null;
}

/**
 * 레일 여닫기. 라벨은 "지금 상태" 가 아니라 "누르면 할 일" 을 말한다. web_quvi 는 고른 것을 localStorage 에 남겼다 — 앱 문서는
 * 출처가 없어(sandbox) 저장소가 없으므로 이 화면에서만 산다.
 */
function initCollapse() {
    var btn = document.getElementById('gnbToggle');
    if (!btn) return;
    var root = document.documentElement;
    var PHONE = phone();

    function syncLabel(collapsed) {
        var label = I18n.t(collapsed ? 'sidebar.expand' : 'sidebar.collapse');
        btn.setAttribute('data-tooltip', label);
        btn.setAttribute('aria-label', label);
        btn.setAttribute('aria-expanded', collapsed ? 'false' : 'true');
    }
    function setCollapsed(collapsed) {
        root.classList.toggle('gnb-collapsed', collapsed);
        // 접히면 목록이 display:none 이라 패널도 사라진다 — 상태만 열린 채 남지 않게 닫는다.
        closeAllFlyouts();
        syncLabel(collapsed);
    }

    // 폰 폭에서는 접힌 채로 시작한다 — 펴면 화면을 덮는 패널이다.
    var chosen = false;
    setCollapsed(!!(PHONE && PHONE.matches));
    btn.addEventListener('click', function () {
        var collapsed = !root.classList.contains('gnb-collapsed');
        if (!(PHONE && PHONE.matches)) chosen = collapsed;
        setCollapsed(collapsed);
    });

    // 폰에서 펴 둔 패널은 바깥을 누르면 접힌다. 그 누름은 밑의 화면에 닿지 않게 여기서 멈춘다 — 막 너머의 단추가 눌리면 사람은
    // 막을 걷으려 했을 뿐인데 무언가가 실행된다. 막 위에 뜬 창(확인창·편집 창)은 바깥이 아니다.
    document.addEventListener('click', function (ev) {
        if (!(PHONE && PHONE.matches) || root.classList.contains('gnb-collapsed')) return;
        if (ev.target.closest && ev.target.closest('.gnb, .gnb-flyout, .modal, .confirm-dialog')) return;
        ev.preventDefault();
        ev.stopPropagation();
        setCollapsed(true);
    }, true);

    // 폰에서 줄을 고르면 패널을 접는다 — 같은 frame 안에서 화면만 바뀌므로 패널이 그 위를 덮은 채 남는다.
    document.addEventListener('click', function (ev) {
        if (!(PHONE && PHONE.matches) || root.classList.contains('gnb-collapsed')) return;
        if (ev.target.closest && ev.target.closest('.gnb-item')) setCollapsed(true);
    });

    // 폭이 폰으로 줄면 접고, 넓어지면 넓은 화면에서 고른 것으로 돌아간다.
    if (PHONE && typeof PHONE.addEventListener === 'function') {
        PHONE.addEventListener('change', function (ev) { setCollapsed(ev.matches || chosen); });
    }
}

export const AdminMenu = {
    /** 한 번만 부른다 — 열린 줄을 그리고 묶음·접기를 잇는다. */
    mount: function (menu, opens) {
        var nav = document.getElementById('gnbNav');
        if (nav) nav.innerHTML = visibleMenu(menu, opens).map(function (entry) {
            if (entry.divider) return '<div class="gnb-divider"></div>';
            return entry.rows ? groupHtml(entry, entry.rows) : rowHtml(entry);
        }).join('');
        initFlyouts();
        initCollapse();
    },
    markActive: markActive
};
