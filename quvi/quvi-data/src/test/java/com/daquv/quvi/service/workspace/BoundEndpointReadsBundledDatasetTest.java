package com.daquv.quvi.service.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.Scriptable;

/**
 * Purpose: incident — 2026-10-30 Data Endpoint 에 묶인 보고서를 HTML 로 내려받으면 화면이 받은 dataset 이 파일에 박혀 있는데도
 *          endpoint 로 그린 view 가 빈 행으로 떴다. endpoint(id) 가 부모 다리가 있을 때만 dataset 을 읽어서였다.
 */
class BoundEndpointReadsBundledDatasetTest {

    private static final Pattern SCRIPT = Pattern.compile("<script>(window\\.quvi=.*?)</script>", Pattern.DOTALL);

    // 내려받은 파일의 덮개처럼 다리 없이 박아 둔 값으로 답한다 — 다른 주소는 막는다.
    private static final String BUNDLED_FETCH = "var window=this;"
            + "window.fetch=function(url){var m=url.match(/^\\/api\\/datasets\\/dataset_(\\d+)$/);"
            + "if(!m||!DATA[m[1]])return Promise.reject(new TypeError('blocked '+url));"
            + "var b=DATA[m[1]];return Promise.resolve({ok:true,status:200,json:function(){return Promise.resolve(b);}});};";

    @Test
    void withoutTheBridge_aBoundEndpointReadsTheDatasetTheFileCarries() throws Exception {
        String bound = bound();

        assertThat(rowCount(bound, "var DATA={'0':{data:[{m:7},{m:8}]}};", "endpoint-a")).isEqualTo("2");
    }

    @Test
    void whenNothingAnswersTheDatasetPath_theStrippedEndpointIsGiven() throws Exception {
        String bound = bound();

        assertThat(rowCount(bound, "var DATA={};", "endpoint-a")).isEqualTo("0");
    }

    /** 끼운 스크립트가 둘이어도 저장 문서에는 하나만 남고, 쓴 사람의 행(가린 값)이 어느 사본에도 남지 않는다. */
    @Test
    void aSecondEmbeddedCopyDoesNotCarryTheAuthorsRowsIntoTheSavedDocument() throws Exception {
        String once = WorkspaceHtmlData.embed("<html><head></head></html>",
                Map.of("endpoint-a", Map.of("endpointId", "endpoint-a", "rows", List.of(Map.of("m", "AUTHOR-ROW")))));
        String script = once.substring(once.indexOf("<script>window.quvi="), once.indexOf("</script>") + "</script>".length());
        String twice = once.replace("</body>", "") + script;

        String bound = WorkspaceHtmlData.bindToDatasets(twice, Map.of("endpoint-a", 0));

        assertThat(bound).doesNotContain("AUTHOR-ROW");
        assertThat(bound.split("<script>window\\.quvi=", -1)).hasSize(2);
    }

    private static String bound() throws Exception {
        String html = WorkspaceHtmlData.embed("<html><head></head></html>",
                Map.of("endpoint-a", Map.of("endpointId", "endpoint-a", "rows", List.of(Map.of("m", 1)))));
        return WorkspaceHtmlData.bindToDatasets(html, Map.of("endpoint-a", 0));
    }

    private static String rowCount(String html, String data, String endpointId) {
        Matcher m = SCRIPT.matcher(html);
        assertThat(m.find()).isTrue();
        try (Context cx = Context.enter()) {
            cx.setLanguageVersion(Context.VERSION_ES6);
            Scriptable scope = cx.initStandardObjects();
            cx.evaluateString(scope, data + BUNDLED_FETCH + m.group(1)
                    + ";var out='pending';window.quvi.endpoint('" + endpointId + "')"
                    + ".then(function(v){out=String(v.rows.length);},function(e){out='rejected';});", "doc", 1, null);
            cx.processMicrotasks();
            return Context.toString(scope.get("out", scope));
        }
    }
}
