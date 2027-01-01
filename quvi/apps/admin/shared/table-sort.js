/**
 * 표 머리를 눌러 정렬한다 — `admin-table` 의 `th[data-sort="<열>"]` 에 손잡이를 달고, 정렬 상태를 주소 값
 * `sort=<열>,<asc|desc>` 로 옮긴다. 목록 하나에 기본 정렬은 꼭 하나이고, 기본 정렬은 주소에 적지 않는다.
 *
 * 한 번 누르면 그 열의 첫 방향(`data-sort-default="desc"`, 없으면 asc), 같은 열을 다시 누르면 반대로.
 * 서버가 page 를 자르는 목록은 `onChange` 에서 `sort` 를 그대로 서버에 넘기고, 다 실어 온 목록은
 * `sortRows` 로 정렬한 뒤 `paginate` 로 page 를 자른다(거꾸로 하면 한 page 안에서만 섞인다).
 * DOM 없는 부분은 node 에서 돈다.
 *
 * web_quvi common/table-sort.js 가운데 Semantic Context·Version 목록이 쓰는 것만.
 */

const DIRS = ['asc', 'desc'];

/**
 * 주소 값을 `{ col, dir }` 로. 모르는 열·방향이면 `defaultSort` 다 — `columns` 를 안 주면 열은 가리지 않는다.
 */
export function parseSort(value, { columns, defaultSort } = {}) {
    const fallback = defaultSort ? { col: defaultSort.col, dir: defaultSort.dir } : null;
    if (!value) return fallback;
    const [col, dir] = String(value).split(',').map(s => s.trim());
    if (!col || (columns && !columns.includes(col))) return fallback;
    return { col, dir: DIRS.includes(dir) ? dir : 'asc' };
}

/** 주소에 실을 값. 기본 정렬이면 '' — `setQuery({ sort: '' })` 가 key 를 지운다. */
export function formatSort(sort, defaultSort) {
    if (!sort || !sort.col) return '';
    if (defaultSort && sort.col === defaultSort.col && sort.dir === defaultSort.dir) return '';
    return sort.col + ',' + (sort.dir === 'desc' ? 'desc' : 'asc');
}

function rank(v) {
    if (v === null || v === undefined || v === '' || (typeof v === 'number' && Number.isNaN(v))) return null;
    if (v instanceof Date) return Number.isNaN(v.getTime()) ? null : v.getTime();
    if (typeof v === 'boolean') return v ? 1 : 0;
    return v;
}

/**
 * 정렬한 새 배열. `accessors[col](row)` 가 값을 낸다(없으면 `row[col]`) — 수·Date·boolean 은 크기로, 나머지는
 * 화면 언어의 Collator(숫자 자리는 수로)로 비교한다. 빈 값은 방향과 상관없이 끝이고, 같은 값은 들어온 순서를 지킨다.
 * 날짜가 문자열로 오면 accessor 에서 `Date.parse` 로 바꿔 넘긴다 — 형식이 섞인 문자열은 글자순이 시간순이 아니다.
 */
export function sortRows(rows, sort, accessors = {}, { lang } = {}) {
    const list = Array.from(rows || []);
    if (!sort || !sort.col) return list;
    const get = accessors[sort.col] || (r => (r == null ? null : r[sort.col]));
    const locale = lang || (globalThis.I18n && globalThis.I18n.lang) || undefined;
    const collator = new Intl.Collator(locale, { numeric: true, sensitivity: 'base' });
    const sign = sort.dir === 'desc' ? -1 : 1;
    const keyed = list.map((row, i) => ({ row, i, v: rank(get(row)) }));
    keyed.sort((a, b) => {
        if (a.v === null || b.v === null) {
            if (a.v === b.v) return a.i - b.i;
            return a.v === null ? 1 : -1;
        }
        const c = typeof a.v === 'number' && typeof b.v === 'number'
            ? a.v - b.v
            : collator.compare(String(a.v), String(b.v));
        return c !== 0 ? sign * c : a.i - b.i;
    });
    return keyed.map(k => k.row);
}

/**
 * 다 실어 온 목록의 한 page. `page` 는 1부터이고 범위 밖이면 가까운 끝 page 로 붙는다 — 빈 목록도 1 / 1 page 다.
 * `size` 는 화면마다 달라 기본값이 없다 — 꼭 준다.
 */
export function paginate(rows, page, size) {
    const pages = Math.max(1, Math.ceil(rows.length / size));
    const p = Math.min(Math.max(1, page || 1), pages);
    return { rows: rows.slice((p - 1) * size, p * size), page: p, pages, total: rows.length };
}

/**
 * `th[data-sort]` 를 손잡이로 꾸미고 누름을 듣는다. `target` 은 table 이나 thead — 듣기는 target 에 한 번 걸리니
 * 머리를 다시 그린 뒤에는 `refresh()` 만 부르면 된다.
 *
 * 계약: `defaultSort` 는 필수(목록마다 기본 정렬 하나). `onChange({ col, dir })` 는 누를 때만 불린다 —
 * `set()` 은 머리만 고친다(주소를 읽어 되살릴 때). 돌려주는 `{ get, set, refresh }` 의 `get()` 은 늘 `{ col, dir }` 이다.
 */
export function bindSort(target, { sort, defaultSort, onChange } = {}) {
    if (!target || !defaultSort) throw new Error('bindSort: target and defaultSort are required');
    let current = sort && sort.col ? { col: sort.col, dir: sort.dir } : { col: defaultSort.col, dir: defaultSort.dir };

    const refresh = () => {
        target.querySelectorAll('th[data-sort]').forEach(th => {
            let button = th.querySelector(':scope > .admin-table__sort');
            if (!button) {
                button = document.createElement('button');
                button.type = 'button';
                button.className = 'admin-table__sort';
                while (th.firstChild) button.appendChild(th.firstChild);
                th.appendChild(button);
            }
            // 머리 하나에만 aria-sort 를 단다 — 정렬하지 않는 열에 "none" 을 달면 스크린리더가 열마다 읽는다.
            if (th.dataset.sort === current.col) {
                th.setAttribute('aria-sort', current.dir === 'desc' ? 'descending' : 'ascending');
            } else {
                th.removeAttribute('aria-sort');
            }
        });
    };

    target.addEventListener('click', ev => {
        const button = ev.target.closest('.admin-table__sort');
        const th = button && button.closest('th[data-sort]');
        if (!th || !target.contains(th)) return;
        const col = th.dataset.sort;
        const dir = col === current.col
            ? (current.dir === 'asc' ? 'desc' : 'asc')
            : (th.dataset.sortDefault === 'desc' ? 'desc' : 'asc');
        current = { col, dir };
        refresh();
        if (onChange) onChange({ col, dir });
    });

    refresh();
    return {
        get: () => ({ col: current.col, dir: current.dir }),
        set(next) {
            current = next && next.col ? { col: next.col, dir: next.dir } : { col: defaultSort.col, dir: defaultSort.dir };
            refresh();
        },
        refresh
    };
}

/** 정렬할 수 있는 열 이름들 — `parseSort` 의 `columns` 로 넘긴다. */
export function sortColumns(target) {
    return Array.from(target.querySelectorAll('th[data-sort]')).map(th => th.dataset.sort);
}
