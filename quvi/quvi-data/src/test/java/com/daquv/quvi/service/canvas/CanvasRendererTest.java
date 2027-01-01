package com.daquv.quvi.service.canvas;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — `CanvasRenderer.renderVfsLazy` 의 단일 build path
 *          (lazy-fetch override + 두 entity namespace).
 *          모든 응답 경로 (generate / refine / save / refresh / detail / render-preview) 가
 *          동일 build 함수를 거치므로 이 contract 가 깨지면 모든 채널이 동시에 무너진다.
 *            (1) `window.fetch` override 주입 — iframe 안 chart JS 의 `/api/datasets/dataset_N`
 *                요청을 부모가 넘긴 포트(`__qvBridge`)로 `report-fetch-dataset` 위임.
 *            (2) Entity identity 주입: `ENTITY_TYPE='draft'|'report'` + `ENTITY_KEY=<id>` —
 *                parent 가 어느 namespace 의 storage 에서 읽을지 결정 (두 식별자 분리).
 *            (3) server-injected globals: chart.umd / styles.css `data-rid` wrapping.
 *                런타임 오류 캡처는 심지 않는다 — 부모(canvas-iframe.js)가 한 벌 심으므로 여기도
 *                심으면 한 오류가 부모에 두 번 보고된다.
 *            (4) **Module ordering**: `data/` 모듈이 `ui/` 모듈보다 먼저 (ui 가 data globals
 *                에 의존). 같은 폴더 내에서는 alphabetical (alpha.js → zeta.js). 의존성 역전
 *                시 ReferenceError 폭주 — LLM-generated 산출물이 거의 항상 깨짐.
 *            (5) Fallback: index.html 없어도 minimal `<!DOCTYPE html>` base 로 빌드 (LLM 이
 *                index.html 빠뜨려도 화면 비지 않음). empty vfs 만 empty string.
 *            (6) `fromSerialized(plain HTML)` 도 wrap 가능 (source-view free-form 편집이
 *                plain HTML 만 produce 해도 통과).
 *
 *          인라인 데이터 변형은 의도적으로 *없음* — "응답 HTML 은 dataset rows 를 inline
 *          으로 박지 않는다" 를 코드 레벨에서 잠그는 셈.
 *
 * Rule: CR-C7, CR-I14
 */
public class CanvasRendererTest {

    private CanvasRenderer renderer;

    @BeforeEach
    public void setUp() {
        renderer = new CanvasRenderer();
    }

    @Test
    public void renderVfsLazy_injectsFetchOverrideAndEntityIdentity() {
        // iframe 의 fetch override 가 inject 되고, parent 로 보낼 요청에 entityType /
        // entityKey 가 박혔는지 검증. /api/datasets/dataset_N 요청을 부모가 넘긴 포트로 위임.
        CanvasVirtualFs vfs = CanvasVirtualFs.empty();
        vfs.write("index.html", "<html><head></head><body></body></html>");
        vfs.write("data/engine.js", "// noop");
        vfs.write("ui/render.js", "// noop");

        String result = renderer.renderVfsLazy(vfs, "draft", "draft-abc12345");

        assertThat(result).contains("window.fetch=function");
        assertThat(result).contains("\\/api\\/datasets\\/");
        // 요청에 entityType / entityKey 박힘
        assertThat(result).contains("ENTITY_TYPE='draft'");
        assertThat(result).contains("ENTITY_KEY='draft-abc12345'");
        assertThat(result).contains("'report-fetch-dataset'");
        // 요청은 포트로만 — window.parent.postMessage 에 대상 도메인 '*' 를 주면 iframe 이 이동한 곳이 받는다
        assertThat(result).contains("bridge.send({type:'report-fetch-dataset'");
        assertThat(result).doesNotContain("postMessage({type:'report-fetch-dataset'");
        assertThat(result).doesNotContain("'*')");
        // 응답 처리 listener
        assertThat(result).contains("'report-fetch-dataset-response'");
    }

    @Test
    public void renderVfsLazy_reportEntity_injectsReportType() {
        CanvasVirtualFs vfs = CanvasVirtualFs.empty();
        vfs.write("index.html", "<html><head></head><body></body></html>");

        String result = renderer.renderVfsLazy(vfs, "report", "12345");

        assertThat(result).contains("ENTITY_TYPE='report'");
        assertThat(result).contains("ENTITY_KEY='12345'");
    }

    @Test
    public void renderVfsLazy_buildsFromIndexHtml_withInjectedScriptsAndModules() {
        // 베이스 + data/ + ui/ + styles 가 정상 조립되는지.
        CanvasVirtualFs vfs = CanvasVirtualFs.empty();
        vfs.write("index.html",
                "<!DOCTYPE html><html><head><title>t</title></head><body><div id=\"app\"></div></body></html>");
        vfs.write("data/engine.js", "window.AppData = {};");
        vfs.write("ui/render.js", "document.getElementById('app').textContent = 'ok';");
        vfs.write("styles.css", ".x { color: blue; }");

        String result = renderer.renderVfsLazy(vfs, "draft", "draft-xyz");

        // server-injected
        assertThat(result).contains("<script src=\"/shared-js/vendor/chart.umd.min.js\"></script>");
        // 오류 캡처는 부모가 한 벌만 심는다
        assertThat(result).doesNotContain("report-error");
        // styles.css wrapped with rid
        assertThat(result).contains("<style data-rid=\"styles.css\">");
        assertThat(result).contains("color: blue");
        // data + ui modules wrapped with rid
        assertThat(result).contains("<script data-rid=\"data/engine.js\">");
        assertThat(result).contains("window.AppData");
        assertThat(result).contains("<script data-rid=\"ui/render.js\">");
        // data must come before ui (ui depends on data globals)
        assertThat(result.indexOf("data-rid=\"data/engine.js\""))
                .isLessThan(result.indexOf("data-rid=\"ui/render.js\""));
        // index.html base preserved — 요소 표식만 더해진다
        assertThat(result).contains("<div id=\"app\" data-qid=\"q1\">");
    }

    @Test
    public void renderVfsLazy_emptyVfs_returnsEmpty() {
        assertThat(renderer.renderVfsLazy(CanvasVirtualFs.empty(), "draft", "draft-x")).isEmpty();
    }

    @Test
    public void renderVfsLazy_plainHtmlWrap_returnsBuildableHtml() {
        // 단일 HTML 을 fromSerialized 로 wrap → renderVfsLazy 통과
        // (source-view 의 free-form 편집이 plain HTML 을 produce 할 수 있음)
        String plain = "<html><head></head><body><div>content</div></body></html>";
        CanvasVirtualFs vfs = CanvasVirtualFs.fromSerialized(plain);

        String result = renderer.renderVfsLazy(vfs, "draft", "draft-x");

        assertThat(result).contains("content");
        assertThat(result).contains("ENTITY_TYPE='draft'");
    }

    @Test
    public void renderVfsLazy_noIndexHtml_fallsBackToMinimalBase() {
        // index.html 없어도 fallback 으로 빌드 가능 (LLM 실수 방지)
        CanvasVirtualFs vfs = CanvasVirtualFs.empty();
        vfs.write("ui/render.js", "console.log('hi');");

        String result = renderer.renderVfsLazy(vfs, "draft", "draft-x");

        assertThat(result).contains("<!DOCTYPE html>");
        assertThat(result).contains("<script data-rid=\"ui/render.js\">");
    }

    @Test
    public void renderVfsLazy_dataModulesBeforeUiModules_alphabeticalWithinFolder() {
        CanvasVirtualFs vfs = CanvasVirtualFs.empty();
        vfs.write("index.html", "<html><head></head><body></body></html>");
        vfs.write("data/zeta.js", "// zeta");
        vfs.write("data/alpha.js", "// alpha");
        vfs.write("ui/render.js", "// render");

        String result = renderer.renderVfsLazy(vfs, "draft", "draft-x");

        int alphaIdx = result.indexOf("data-rid=\"data/alpha.js\"");
        int zetaIdx = result.indexOf("data-rid=\"data/zeta.js\"");
        int renderIdx = result.indexOf("data-rid=\"ui/render.js\"");
        assertThat(alphaIdx).isPositive();
        assertThat(zetaIdx).isPositive();
        assertThat(renderIdx).isPositive();
        assertThat(alphaIdx).isLessThan(zetaIdx);
        assertThat(zetaIdx).isLessThan(renderIdx);
    }
}
