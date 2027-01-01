/**
 * Semantic Layer 화면 — web_quvi semantic-layer.js 의 조립: 탐색기(Semantic Layer·Semantic Context 탭)를 version 줄이 고른 version
 * 으로 연다. 읽기와 쓰기는 호스트를 거쳐 operator tool 로 간다(core/sl-api.js). web_quvi 의 Import Tables from DB 단추는 없다 — 여러
 * 테이블을 원본 DB 에서 읽어 들이는 일이라 사람이 채팅에서 시키고 에이전트가 ImportTables 로 한다.
 */
import { SlExplorer, go } from './sl-explorer.js';
import { VersionBar, openVersion } from '../version/version-bar.js';
import { frameLocation } from '../core/frame-history.js';
import { Screens } from '../core/screens.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import { SourceRegistry } from '../core/sl-sources.js';

// 도구는 연결이 선 Version 을 읽고 쓴다 — 탐색기가 version 으로 쥐는 열쇠는 이 값 하나다. 그 Version 이 어느 Branch 인지는
// version 줄이 안다(version/version-bar.js).
var PINNED_VERSION = 'pinned';

var shownBefore = false;

function open(v) {
    return openVersion(v, function (editable, info) { return SlExplorer.load(PINNED_VERSION, editable, info); });
}

// 소스 목록이 이 화면의 소스 축이다 — version 을 그리기 전에 채워야 Semantic Table 이 소스·물려받은 스키마를 표기하고 Column 편집 창이
// PROXY 를 가른다. 한 번만 읽는다(web_quvi 도 페이지를 열 때 한 번).
var sourcesLoading = null;
function loadSources() {
    if (!sourcesLoading) {
        sourcesLoading = SemanticLayerAPI.getUniverseId().catch(function () { return null; }).then(function (universeId) {
            return SourceRegistry.load(universeId);
        }).then(function () {
            // 실패하면 Column 편집 창이 암호화 입력을 「PROXY 아님」으로 잠근다 — 원인이 목록 실패임을 한 번 알린다.
            if (!SourceRegistry.isLoaded()) SemanticUtils.showAlert(I18n.t('semantic_layer.main.sourcesLoadFailed'), 'error');
        });
    }
    return sourcesLoading;
}

export const SlScreen = {
    mount: function () {
        // 줄이 다시 읽은 Branch(쓰기가 판 Branch, Version 화면의 merge·새 Branch)로 탐색기를 다시 연다.
        VersionBar.onChange(function (v) {
            if (v && Screens.current() && Screens.current().root === 'sl-content') return open(v);
        });
        SlExplorer.mount();
    },

    /** 화면이 설 때마다 — 탐색기는 처음 선 주소를 들고 있어, 다시 설 때는 지금 주소의 것을 연다. */
    open: function () {
        if (shownBefore) go(frameLocation.search || '?', true);
        shownBefore = true;
        return Promise.all([VersionBar.load(), loadSources()]).then(function (r) { return open(r[0]); });
    },

    /** 같은 화면 안의 뒤로·앞으로 가기 — 자료는 다시 받지 않고 그 주소의 것을 그린다. */
    pop: function () {
        return SlExplorer.pop();
    }
};
