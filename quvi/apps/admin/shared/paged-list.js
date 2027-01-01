/**
 * 서버가 page 를 자르는 목록의 page 경계 — 끝 page 너머 보정과 이전·다음 page 바를 한 벌로 둔다.
 * 화면마다 조건을 따로 쓰면 한 곳의 경계 처리를 고칠 때 나머지가 어긋난다. DOM 없는 부분은 node 에서 돈다.
 */

/**
 * 손으로 고친 주소나 그사이 줄어든 기록이 끝 page 너머를 가리키면 빈 표 대신 열 마지막 page, 아니면 null.
 * `totalPages` 는 서버가 준 page 수 그대로다 — 0(기록 없음)이면 물릴 곳이 없어 null 이다.
 */
export function lastPageIfBeyond(page, totalPages) {
    return totalPages > 0 && page >= totalPages ? totalPages - 1 : null;
}

/**
 * `<prefix>Pager`·`<prefix>PageLabel`·`<prefix>Prev`·`<prefix>Next` 로 된 이전·다음 page 바를 묶는다.
 * page 번호는 화면이 쥔다(주소에 적는 것도 화면이다) — 여기는 `get`·`set` 으로 읽고 고칠 뿐이다.
 * 이전·다음을 누르면 `set` 뒤 `reload()` 를 부르고 `scroll`(있으면)을 맨 위로 되감는다.
 */
export function pageBar(prefix, { get, set, reload, scroll }) {
    const node = suffix => document.getElementById(prefix + suffix);
    let pages = 0;

    const go = delta => {
        const next = get() + delta;
        if (next < 0 || next >= pages) return;
        set(next);
        reload();
        if (scroll) scroll.scrollTop = 0;
    };
    node('Prev').addEventListener('click', () => go(-1));
    node('Next').addEventListener('click', () => go(1));

    return {
        /**
         * 받은 page 수로 바를 그린다. true 면 끝 page 너머라 마지막 page 로 물렸다 — 부른 쪽은 다시 읽고,
         * 이번 응답은 그리지 않는다.
         */
        settle(totalPages) {
            pages = totalPages > 0 ? totalPages : 0;
            const back = lastPageIfBeyond(get(), pages);
            if (back !== null) {
                set(back);
                return true;
            }
            const page = get();
            node('Pager').hidden = pages <= 1;
            node('PageLabel').textContent = `${page + 1} / ${Math.max(pages, 1)}`;
            node('Prev').disabled = page <= 0;
            node('Next').disabled = page + 1 >= pages;
            return false;
        }
    };
}
