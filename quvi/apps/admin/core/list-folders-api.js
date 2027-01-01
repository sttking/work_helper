/**
 * 목록 폴더의 길 — web_quvi list-folders.js 가 부르던 `/api/list-folders/<목록>…`(ListFolderController)를 주소·본문 그대로 받아 그 목록의
 * 설정 영역에 붙은 폴더 view·버튼으로 보내고, web_quvi 의 REST 가 주던 `{ folders, assign }` 으로 돌려준다.
 *
 * 읽기는 ReadResources 의 view folders, 쓰기는 EditResources 의 op createFolder·renameFolder·deleteFolder·placeInFolder 다 — 쓰기마다
 * 사람이 카드에서 정하고, 물리면 그 말로 reject 한다. 도구는 폴더마다 든 항목(itemIds)을 주고 REST 는 항목 → 폴더(assign)를 줬다.
 * Pipelines 는 제 한 쌍(ReadPipelines·EditPipelines)이라 area 없이 같은 view·op 를 부른다.
 */
import { write, bodyOf, decided } from './sl-api.js';

// 목록의 주소 이름(quvi-data FolderedList 의 path) → 그 폴더가 붙은 설정 영역. 앱에 선 목록만.
var LIST_AREAS = { 'db-source': 'dbSources', 'mcp-server': 'mcpServers' };
// 제 한 쌍의 도구를 가진 목록 — area 를 싣지 않는다.
var LIST_PAIRS = { 'pipeline': true };

function listFolders(body) {
    var folders = (body && Array.isArray(body.folders)) ? body.folders : [];
    var assign = {};
    folders.forEach(function (f) {
        (f.itemIds || []).forEach(function (itemId) { assign[itemId] = f.id; });
    });
    return { folders: folders.map(function (f) { return { id: f.id, name: f.name }; }), assign: assign };
}

function press(area, op, id, values) {
    var args = area ? { area: area, op: op } : { op: op };
    if (id != null) args.id = String(id);
    if (values && Object.keys(values).length) args.values = values;
    var written = area ? write('EditResources', args, { fork: false }) : write('EditPipelines', args, { fork: false });
    return written.then(decided).then(function (applied) {
        return listFolders(applied && applied.result);
    });
}

function route(area, method, rest, body) {
    var m;
    if (method === 'GET' && rest === '') {
        var read = area ? bodyOf('ReadResources', { area: area, view: 'folders' }) : bodyOf('ReadPipelines', { view: 'folders' });
        return read.then(listFolders);
    }
    if (method === 'POST') {
        if (rest === '') return press(area, 'createFolder', null, { name: body.name });
        // 폴더에서 빼기는 folderId 를 싣지 않는다 — 도구는 빈 칸을 「폴더 밖으로」로 읽는다.
        if (rest === '/assign') {
            var values = { itemIds: [String(body.itemId)] };
            if (body.folderId) values.folderId = body.folderId;
            return press(area, 'placeInFolder', null, values);
        }
        if ((m = /^\/([^/]+)\/delete$/.exec(rest))) return press(area, 'deleteFolder', decodeURIComponent(m[1]));
        if ((m = /^\/([^/]+)$/.exec(rest))) return press(area, 'renameFolder', decodeURIComponent(m[1]), { name: body.name });
    }
    return Promise.reject(new Error('No tool answers ' + method + ' ' + rest));
}

/** web_quvi ops-common `createApi(base)` 의 자리 — `base` 는 `/api/list-folders/<목록>`. */
export function createApi(base) {
    var m = /^\/api\/list-folders\/([a-z-]+)$/.exec(String(base));
    var area = m ? LIST_AREAS[m[1]] : null;
    var pair = !!(m && LIST_PAIRS[m[1]]);
    function call(method, path, body) {
        return Promise.resolve().then(function () {
            if (!area && !pair) throw new Error('No tool answers ' + base);
            return route(area, method, String(path), body || {});
        });
    }
    return {
        get: function (path) { return call('GET', path); },
        post: function (path, body) { return call('POST', path, body); }
    };
}
