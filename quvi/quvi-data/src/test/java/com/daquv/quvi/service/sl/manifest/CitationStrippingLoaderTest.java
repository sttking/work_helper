package com.daquv.quvi.service.sl.manifest;

import com.daquv.quvi.agent.tool.QueryReadContext;
import com.daquv.quvi.agent.tool.EditingSemanticReadContext;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.service.sql.SqlServiceFactory;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 질의 소비자(NL2SQL 에이전트, MCP 데이터 표면)가 읽는 manifest 의 설명(테이블·컬럼·
 *          expression·join)에는 인용 괄호가 없고 이름만 남는다. 같은 version 을 저작 표면이 읽는 로더는 괄호를 그대로
 *          돌려준다 — 거기서 벗기면 읽은 설명을 고쳐 쓰는 순간 인용이 사라진다.
 *
 * Rule: SL-I34
 */
class CitationStrippingLoaderTest {

    private static final Long VERSION_ID = 9L;

    private static final String MANIFEST_JSON = """
            {"semantic_tables":[
              {"name":"TB_A","description":"[[TB_A]] 계약 원장",
               "columns":[{"name":"ICN","column":"ICN","description":"[[TB_B.ICN]] 과 같은 값"}]}
            ],
            "expressions":[{"name":"계약_있음","expr":"/* [[TB_A.ICN]] 이 있는 계약 */ TB_A.ICN IS NOT NULL"}],
            "join_graph":{"edges":[{"name":"계약_고객","expr":"/* [[TB_A]]↔[[TB_B]] */ INNER JOIN TB_B ON TB_B.ICN = TB_A.ICN"}]}}
            """;

    private static SemanticService semanticService() {
        SemanticService semanticService = mock(SemanticService.class);
        when(semanticService.findSemanticLayerJsonByVersionId(VERSION_ID)).thenReturn(MANIFEST_JSON);
        return semanticService;
    }

    @SuppressWarnings("unchecked")
    private static List<String> descriptions(Map<String, Object> manifest) {
        Map<String, Object> model = ((List<Map<String, Object>>) manifest.get("semantic_tables")).get(0);
        Map<String, Object> element = ((List<Map<String, Object>>) model.get("columns")).get(0);
        Map<String, Object> expression = ((List<Map<String, Object>>) manifest.get("expressions")).get(0);
        Map<String, Object> edge = ((List<Map<String, Object>>)
                ((Map<String, Object>) manifest.get("join_graph")).get("edges")).get(0);
        // expression·join 의 설명은 expr 안 주석이다.
        return List.of((String) model.get("description"), (String) element.get("description"),
                ExprComments.extract((String) expression.get("expr")), ExprComments.extract((String) edge.get("expr")));
    }

    @Test
    @DisplayName("에이전트용 로더의 설명에는 괄호 없이 이름만 남는다")
    void agentLoaderStripsCitations() {
        Map<String, Object> manifest =
                new CitationStrippingLoader("u1", semanticService(), VERSION_ID).loadSemanticLayer();

        assertThat(descriptions(manifest)).containsExactly(
                "TB_A 계약 원장", "TB_B.ICN 과 같은 값", "TB_A.ICN 이 있는 계약", "TB_A↔TB_B");
    }

    @Test
    @DisplayName("캐시를 비운 뒤 다시 읽은 manifest 도 괄호가 벗겨져 있다")
    void strippedAgainAfterClearCache() {
        CitationStrippingLoader loader = new CitationStrippingLoader("u1", semanticService(), VERSION_ID);
        loader.loadSemanticLayer();
        loader.clearCache();

        assertThat(descriptions(loader.loadSemanticLayer())).containsExactly(
                "TB_A 계약 원장", "TB_B.ICN 과 같은 값", "TB_A.ICN 이 있는 계약", "TB_A↔TB_B");
    }

    @Test
    @DisplayName("저작 표면이 쓰는 로더는 인용을 그대로 돌려준다")
    void authoringLoaderKeepsCitations() {
        Map<String, Object> manifest =
                new SemanticLayerLoader("u1", semanticService(), VERSION_ID).loadSemanticLayer();

        assertThat(descriptions(manifest)).containsExactly(
                "[[TB_A]] 계약 원장", "[[TB_B.ICN]] 과 같은 값", "[[TB_A.ICN]] 이 있는 계약", "[[TB_A]]↔[[TB_B]]");
    }

    @Test
    @DisplayName("MCP 데이터 표면의 질의 소비자는 괄호를 벗긴 설명을, operator tools 의 편집 소비자는 원문을 읽는다")
    void readContextsFollowTheirConsumer() {
        QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder().userId("u1").build();
        SqlServiceFactory sqlServiceFactory = mock(SqlServiceFactory.class);

        Map<String, Object> query = new QueryReadContext(semanticService(), sqlServiceFactory, config)
                .loader(VERSION_ID).loadSemanticLayer();
        Map<String, Object> edit = new EditingSemanticReadContext(semanticService(), sqlServiceFactory, config)
                .loader(VERSION_ID).loadSemanticLayer();

        assertThat(descriptions(query)).containsExactly(
                "TB_A 계약 원장", "TB_B.ICN 과 같은 값", "TB_A.ICN 이 있는 계약", "TB_A↔TB_B");
        assertThat(descriptions(edit)).containsExactly(
                "[[TB_A]] 계약 원장", "[[TB_B.ICN]] 과 같은 값", "[[TB_A.ICN]] 이 있는 계약", "[[TB_A]]↔[[TB_B]]");
    }
}
