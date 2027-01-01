/**
 * 목록 폴더의 상태 — 폴더·배치를 들고, 목록을 폴더 순서로 묶고, 접힘을 남긴다. 그리지 않는다(operations/list-folders.js 가 그린다).
 * web_quvi shared-js/list-folder-core.js 의 사본. 다른 것은 접힘이 남는 곳이다: sandbox 문서는 localStorage 를 열지 못해(출처가
 * 없다) 그때는 이 문서가 사는 동안만 module 에 남는다.
 *
 * 묶음은 폴더 순서(만든 순서)대로 서고 폴더 밖의 것은 끝에 한 묶음(`NO_FOLDER`)으로 선다. 그 묶음은 비어도 선다 — 폴더에서 빼려면
 * 놓을 자리가 있어야 한다. 아무것도 import 하지 않는다(두 화면이 함께 싣는 자리다).
 */

export const NO_FOLDER = '';

/**
 * @param collapseKey 접힌 폴더를 남기는 브라우저 저장 이름 — 목록마다 다르다
 */
export function createFolderState(collapseKey) {
    let state = { folders: [], assign: {} };
    // localStorage 를 못 쓸 때의 접힘 — 없으면 접은 폴더를 다시 펴지 못한다(open 이 접힘을 읽고 편다).
    let kept = [];

    const adopt = loaded => {
        state = { folders: (loaded && loaded.folders) || [], assign: { ...((loaded && loaded.assign) || {}) } };
    };
    const folders = () => state.folders;
    const folderOf = id => state.folders.find(f => f.id === id);
    /** 없는 폴더를 가리키는 배치는 폴더 밖이다 — 다른 사람이 막 지운 폴더일 수 있다. */
    const placeOf = id => (folderOf(state.assign[id]) ? state.assign[id] : NO_FOLDER);
    const place = (id, folderId) => {
        if (folderId === NO_FOLDER || folderId == null) delete state.assign[id]; else state.assign[id] = folderId;
    };

    function collapsed() {
        try {
            return new Set(JSON.parse(localStorage.getItem(collapseKey) || '[]'));
        } catch (e) {
            return new Set(kept);
        }
    }

    function setCollapsed(folderId, value) {
        const set = collapsed();
        if (value) set.add(folderId); else set.delete(folderId);
        kept = Array.from(set);
        try { localStorage.setItem(collapseKey, JSON.stringify(kept)); } catch (e) { /* 이 문서가 사는 동안은 kept 에 남는다 */ }
    }

    /**
     * 폴더 순서대로 묶는다. {@code filtered} 면 든 것이 없는 폴더는 세우지 않는다(걸린 것이 없는 묶음). 묶음 안의 순서는 받은 순서다 —
     * 정렬은 부른 쪽이 묶기 전에 건다.
     *
     * @param counts 목록이 쪽으로 나뉠 때 쪽 밖까지 센 건수(폴더 id → 건수). 없으면 묶음에 든 것을 센다
     */
    function groups(list, idOf, filtered, noFolderName, counts) {
        return state.folders.map(f => ({ id: f.id, name: f.name, rows: list.filter(x => placeOf(idOf(x)) === f.id) }))
            .filter(g => g.rows.length > 0 || !filtered)
            .concat([{ id: NO_FOLDER, name: noFolderName, rows: list.filter(x => placeOf(idOf(x)) === NO_FOLDER) }])
            .map(g => ({ ...g, count: counts ? (counts[g.id] || 0) : g.rows.length }));
    }

    /** 폴더 순서로 늘어세운다(묶음 안은 받은 순서) — 쪽으로 나누는 목록이 쪽을 자르기 전에 부른다. 폴더가 없으면 그대로다. */
    function arrange(list, idOf) {
        if (!state.folders.length) return list;
        const rank = new Map(state.folders.map((f, i) => [f.id, i]));
        const last = state.folders.length;
        return list.map((x, i) => ({ x, i, r: rank.has(placeOf(idOf(x))) ? rank.get(placeOf(idOf(x))) : last }))
            .sort((a, b) => a.r - b.r || a.i - b.i)
            .map(e => e.x);
    }

    /** 폴더 id → 건수. 폴더 밖은 {@link NO_FOLDER} 칸이다. */
    function countAll(list, idOf) {
        const counts = {};
        list.forEach(x => { const g = placeOf(idOf(x)); counts[g] = (counts[g] || 0) + 1; });
        return counts;
    }

    return { adopt, folders, folderOf, placeOf, place, collapsed, setCollapsed, groups, arrange, countAll };
}
