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
 * Purpose: invariant — 문서에 끼운 Data Endpoint 데이터는 window.quvi 에 더해질 뿐 그것을 갈아 끼우지 않는다: 부모가 먼저 실은 차트
 *          키트(window.quvi.chart)는 저장 전에도 보고서로 묶인 뒤에도 남는다. 대입으로 끼운 옛 문서도 끼운 데이터로 읽혀,
 *          다시 끼우면 스크립트는 하나다.
 * Rule: CR-I31
 */
class EmbeddedDataKeepsReportKitTest {

    private static final Pattern SCRIPT = Pattern.compile("<script>(window\\.quvi=.*?)</script>", Pattern.DOTALL);
    private static final Map<String, Object> ENDPOINTS =
            Map.of("endpoint-a", Map.of("endpointId", "endpoint-a", "rows", List.of(Map.of("m", 1))));

    @Test
    void theEmbeddedDataLeavesTheKitInPlace() throws Exception {
        String html = WorkspaceHtmlData.embed("<html><head></head></html>", ENDPOINTS);

        assertThat(run(html)).isEqualTo("kit:1");
    }

    @Test
    void aDocumentBoundToDatasetsLeavesTheKitInPlace() throws Exception {
        String html = WorkspaceHtmlData.bindToDatasets(WorkspaceHtmlData.embed("<html><head></head></html>", ENDPOINTS),
                Map.of("endpoint-a", 0));

        assertThat(run(html)).startsWith("kit:");
    }

    @Test
    void aDocumentEmbeddedByAssignmentIsStillReadAndRewrittenOnce() throws Exception {
        String old = "<html><head><script>window.quvi={endpoints:{\"endpoint-a\":{\"rowCount\":1}},"
                + "endpoint:function(id){return null;}};window.quvi.queries=window.quvi.endpoints;</script></head></html>";

        String merged = WorkspaceHtmlData.merge(old, Map.of("endpoint-b", Map.of("rowCount", 2)));

        assertThat(WorkspaceHtmlData.endpointIdsOf(old)).containsExactly("endpoint-a");
        assertThat(WorkspaceHtmlData.endpointIdsOf(merged)).containsExactly("endpoint-a", "endpoint-b");
        assertThat(merged.split("<script>window\\.quvi=", -1)).hasSize(2);
        assertThat(run(merged)).startsWith("kit:");
    }

    // 키트가 먼저 선 창에서 끼운 스크립트를 돌린 뒤, 키트가 남았는지와 endpoint(id) 가 답하는지를 본다.
    private static String run(String html) {
        Matcher m = SCRIPT.matcher(html);
        assertThat(m.find()).isTrue();
        try (Context cx = Context.enter()) {
            cx.setLanguageVersion(Context.VERSION_ES6);
            Scriptable scope = cx.initStandardObjects();
            cx.evaluateString(scope, "var window=this;window.fetch=function(){return Promise.reject(new Error('x'));};"
                    + "window.quvi={chart:{bar:function(){}}};" + m.group(1)
                    + ";var out=(window.quvi.chart&&window.quvi.chart.bar)?'kit:':'gone:';"
                    + "window.quvi.endpoint('endpoint-a').then(function(v){out+=String(v.rows?v.rows.length:'');},"
                    + "function(){out+='rejected';});", "doc", 1, null);
            cx.processMicrotasks();
            return Context.toString(scope.get("out", scope));
        }
    }
}
