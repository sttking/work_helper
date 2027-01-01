/**
 * Universe 가 묶은 DB 소스 목록 — 이 화면의 소스 축. web_quvi sl-sources.js 의 사본이다(목록은 ReadUniverses view sources).
 *
 * 라벨은 서버가 조합해 내려준 것을 그대로 쓴다. 여기서 다시 조립하면 콘솔(/db·/universe)과 admin 이
 * 같은 소스를 다르게 부른다.
 *
 * 소스를 가리키는 값이 둘인 것에 주의: `universeSourceId` 는 Semantic Table 이 좌표로 저장하는 값이고,
 * `dbConnectionId` 는 요청이 소스를 지목하고 물리 접속을 여는 값이다. 섞어 쓰면 조용히 어긋난다.
 */
import { SemanticLayerAPI } from './sl-api.js';

var sources = [];
var loaded = false;

export const SourceRegistry = {

    load: function (universeId) {
        return SemanticLayerAPI.getUniverseSources(universeId).then(function (list) {
            sources = Array.isArray(list) ? list : [];
            loaded = true;
            return sources;
        }).catch(function (err) {
            // 목록을 못 받으면 소스 축이 없는 화면이 된다 — 빈 목록으로 두고 호출부가 degrade 한다.
            // loaded 를 세우지 않는다: 세우면 빈 목록이 「PROXY 가 아니다」로 읽혀 JDBC 안내가 선다.
            // 호출부는 기본값으로 물러서지만 실패 자체는 여기서만 남는다 — 암호화 입력 잠금의 원인 추적용.
            console.warn('[SourceRegistry] source list load failed:', err);
            sources = [];
            loaded = false;
            return sources;
        });
    },

    isLoaded: function () {
        return loaded;
    },

    /** Semantic Table 이 저장한 좌표(binding)로 찾는다 — 지금 화면에 열려 있는 소스가 아니다. */
    byBinding: function (universeSourceId) {
        if (universeSourceId == null) return null;
        for (var i = 0; i < sources.length; i++) {
            if (String(sources[i].universeSourceId) === String(universeSourceId)) return sources[i];
        }
        return null;
    },

    /**
     * 이 Semantic Table 이 가리키는 소스가 게이트웨이(PROXY) 연결인가. 입력 관례(placeholder·정책명)가 여기서 갈린다.
     * 목록을 못 받았거나 좌표가 없으면 false — 게이트웨이 전용 입력을 열어 두는 쪽이 더 위험하다.
     */
    isProxyBinding: function (universeSourceId) {
        var s = this.byBinding(universeSourceId);
        return String((s && s.connectionType) || '').toUpperCase() === 'PROXY';
    },

    /** 소스가 하나뿐인 배포에서는 소스 표기를 화면에 띄우지 않는다 — 가릴 것이 없다. */
    isMultiSource: function () {
        return sources.length > 1;
    },

    labelOfBinding: function (universeSourceId) {
        var s = this.byBinding(universeSourceId);
        return s ? s.label : '';
    },

    /**
     * 그 Semantic Table 에 schema override 가 없을 때 런타임이 쓰는 기본 스키마 — 소스마다 다르다.
     * 목록을 못 받았거나 좌표가 없으면 '' — 화면은 그때 해석을 주장하지 않고 저장값만 보인다.
     */
    defaultSchemaOfBinding: function (universeSourceId) {
        var s = this.byBinding(universeSourceId);
        return (s && s.defaultSchema) || '';
    },

    defaultSchemaWithheldOfBinding: function (universeSourceId) {
        var s = this.byBinding(universeSourceId);
        return (s && s.defaultSchemaWithheld) || '';
    }
};
