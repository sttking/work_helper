package com.daquv.quvi.service.sl.manifest;

import com.daquv.quvi.service.sl.DescriptionCitations;
import com.daquv.quvi.service.sl.expr.ExprComments;

import java.util.List;
import java.util.Map;

/**
 * 설명 속 인용 괄호({@code [[Table.column]]})를 벗긴 manifest 를 내보내는 로더 — 질의 소비자(NL2SQL 에이전트, MCP 데이터 표면) 전용.
 * 괄호는 rename 과 검사를 위한 저작용 표지라 에이전트에게는 토큰만 늘린다.
 *
 * <p>⛔ <b>저작 표면에는 얹지 않는다</b>(operator tool 의 ListTables·GetTableSchema, operator tools 를 함께 받는 사람이 문
 * 하나에서 부르는 같은 이름의 데이터 도구, 화면, export). 거기서 벗기면
 * 읽은 설명을 고쳐 쓰는 순간 인용이 사라진다.
 *
 * <p>상위 로더가 이 인스턴스만의 파싱 결과를 캐시하므로 제자리에서 고친다 — 같은 map 을 보는 다른 로더는 없다.
 */
public class CitationStrippingLoader extends SemanticLayerLoader {

    private static final String DESCRIPTION = "description";

    private boolean stripped;

    public CitationStrippingLoader(String userId, SemanticService semanticService, Long versionId) {
        super(userId, semanticService, versionId);
    }

    @Override
    public Map<String, Object> loadSemanticLayer() {
        Map<String, Object> manifest = super.loadSemanticLayer();
        if (!stripped) {
            stripManifest(manifest);
            stripped = true;
        }
        return manifest;
    }

    @Override
    public void clearCache() {
        super.clearCache();
        stripped = false;
    }

    static void stripManifest(Map<String, Object> manifest) {
        if (manifest == null) return;
        if (manifest.get("semantic_tables") instanceof List<?> tables) {
            for (Object m : tables) {
                stripDescription(m);
                if (m instanceof Map<?, ?> table && table.get("columns") instanceof List<?> columns) {
                    columns.forEach(CitationStrippingLoader::stripDescription);
                }
            }
        }
        if (manifest.get("expressions") instanceof List<?> expressions) {
            expressions.forEach(CitationStrippingLoader::stripExprComments);
        }
        if (manifest.get("join_graph") instanceof Map<?, ?> graph && graph.get("edges") instanceof List<?> edges) {
            edges.forEach(CitationStrippingLoader::stripExprComments);
        }
    }

    /** expression·join 의 설명은 expr 안 주석에 있다 — 인용 괄호는 그 주석 안에서만 벗긴다. */
    @SuppressWarnings("unchecked")
    private static void stripExprComments(Object entry) {
        if (entry instanceof Map<?, ?> map && map.get("expr") instanceof String expr) {
            String plain = ExprComments.rewriteComments(expr, DescriptionCitations::strip);
            if (plain != null && !plain.equals(expr)) ((Map<String, Object>) map).put("expr", plain);
        }
    }

    @SuppressWarnings("unchecked")
    private static void stripDescription(Object entry) {
        if (entry instanceof Map<?, ?> map && map.get(DESCRIPTION) instanceof String text) {
            String plain = DescriptionCitations.strip(text);
            if (!plain.equals(text)) ((Map<String, Object>) map).put(DESCRIPTION, plain);
        }
    }
}
