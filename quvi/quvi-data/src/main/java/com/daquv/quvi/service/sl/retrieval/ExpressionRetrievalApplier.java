package com.daquv.quvi.service.sl.retrieval;

import com.daquv.quvi.service.sl.expr.ExprComments;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.springframework.stereotype.Service;

import com.daquv.quvi.agent.nl2sql.prompt.SemanticSchemaBuilder;
import com.daquv.quvi.service.decision.DecisionConversation;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.SettingService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class ExpressionRetrievalApplier {

    private final ExpressionRetrieverLoader expressionRetrieverLoader;
    private final ExpressionScopeResolver expressionScopeResolver;
    private final SettingService settingService;

    public List<String> apply(Map<String, Object> schemaMap, Long versionId, String userId, String query) {
        return apply(schemaMap, versionId, userId, query, null);
    }

    /**
     * {@code sqlAnalysis} 는 expression scope 정밀 판정(analyze_sql references)용 — NL2SQL 프롬프트
     * 경로처럼 SecurityContext 가 없는 async worker thread 에서도 분석기를 부를 수 있도록 호출자가
     * config 기반으로 미리 만든 client 를 넘긴다. null 이면 인증 컨텍스트 경로(admin 등) 또는 scope
     * 미적용 best-effort.
     *
     * @return top-K 로 좁혔으면 남긴 expression 의 {@code expr} 을 순위 순으로, 좁히지 않았으면 빈 목록.
     */
    public List<String> apply(Map<String, Object> schemaMap, Long versionId, String userId, String query,
                      SqlAnalysisService sqlAnalysis) {
        return apply(schemaMap, versionId, userId, query, sqlAnalysis, null);
    }

    /** @param onOutcome 범위를 거친 Expression 이 하나라도 있으면 좁혔든 안 했든 한 번 불린다. null 이면 알리지 않는다. */
    public List<String> apply(Map<String, Object> schemaMap, Long versionId, String userId, String query,
                      SqlAnalysisService sqlAnalysis, Consumer<RetrievalOutcome> onOutcome) {
        return apply(schemaMap, versionId, userId, query, sqlAnalysis, onOutcome, null).exprs();
    }

    /**
     * @param linking 켜진 Expression Linking 과 그 turn — null 이면 lexical 검색만 고른다. 판정하면 후보 수와 상관없이 고른 것만
     *                남기고(고정 개수 K 를 쓰지 않는다), 판정하지 못하면 lexical 검색으로 돌아간다
     */
    @SuppressWarnings("unchecked")
    public Kept apply(Map<String, Object> schemaMap, Long versionId, String userId, String query,
                      SqlAnalysisService sqlAnalysis, Consumer<RetrievalOutcome> onOutcome, Linking linking) {
        if (schemaMap == null || versionId == null) {
            return Kept.NONE;
        }
        // 묶음마다 자기 expression 을 든다. flat 응답은 묶음 하나를 언랩한 것이라 자기 자신이 그 묶음이다.
        List<Map<String, Object>> groups = SemanticSchemaBuilder.groupsOf(schemaMap);

        // 1) scope 필터 — 묶음마다. top-K 와 무관하게 항상. K 이하라도 누출은 빠져야 하므로
        //    아래 early-return 보다 앞에 둔다.
        List<Map<String, Object>> unscopedGroups = new ArrayList<>();
        int scopedTotal = applyScopeFilters(groups, versionId, sqlAnalysis, unscopedGroups);
        if (scopedTotal == 0) {
            return Kept.NONE;
        }
        List<String> scope = tablesOf(groups.stream().filter(ExpressionRetrievalApplier::hasExpressions).toList());
        List<String> unscoped = tablesOf(unscopedGroups);

        // 2) Expression Linking — 켜져 있으면 범위 안 Expression 전부를 head 가 판정한다. 고르지 못하면 아래 lexical 로.
        int topK = resolveTopK(versionId);
        // 켜진 node 가 판정하지 못하고 lexical 로 돌아갔으면 그 까닭 — 아래 lexical 결과의 기록에 싣는다
        AtomicReference<Map<String, Object>> fellBack = new AtomicReference<>();
        if (linking != null && linking.question() != null && !linking.question().isBlank()) {
            List<Map<String, Object>> candidates = new ArrayList<>();
            groups.forEach(g -> candidates.addAll((List<Map<String, Object>>) g.getOrDefault("expressions", List.of())));
            Optional<ExpressionLinker.Linked> linked = linking.linker()
                    .link(linking.universeId(), linking.workflowId(), linking.question(), candidates,
                            linking.conversation(), fellBack::set);
            if (linked.isPresent()) {
                Set<String> kept = new LinkedHashSet<>();
                linked.get().exprs().forEach(e -> kept.add(ExprComments.keyOf(e)));
                List<String> chosen = keepOnly(groups, kept);
                if (onOutcome != null) {
                    onOutcome.accept(new RetrievalOutcome(topK, scopedTotal, chosen, null, scope, unscoped,
                            linked.get().decision()));
                }
                return new Kept(chosen, true);
            }
        }

        // 3) top-K narrowing — scope 정제된 set 이 K 초과일 때만, query 기반 BM25 retrieval.
        //    예산은 프롬프트 전체의 것이라 묶음별이 아니라 <b>전역</b>이다 — 묶음마다 K 를 주면
        //    소스가 늘수록 프롬프트가 그 배수로 부푼다.
        if (scopedTotal <= topK || query == null || query.isBlank()) {
            report(onOutcome, topK, scopedTotal, List.of(), scope, unscoped, fellBack.get());
            return Kept.NONE;
        }
        ExpressionRetriever retriever = expressionRetrieverLoader.loadForPrompt(versionId);
        if (retriever.corpusSize() == 0) {
            report(onOutcome, topK, scopedTotal, List.of(), scope, unscoped, fellBack.get());
            return Kept.NONE;
        }

        // retriever도 schemaMap과 같은 scope에서 top-K를 뽑아야 out-of-scope 픽으로 K가 깎이지 않음.
        Set<String> topBodies = retriever.searchTopNExprBodies(query, topK, allowedBodies(groups));
        if (topBodies.isEmpty()) {
            report(onOutcome, topK, scopedTotal, List.of(), scope, unscoped, fellBack.get());
            return Kept.NONE;
        }

        // 전역으로 뽑은 K 개를 묶음별로 되분배한다.
        int after = 0;
        for (Map<String, Object> group : groups) {
            List<Map<String, Object>> expressions = (List<Map<String, Object>>)
                    group.getOrDefault("expressions", List.of());
            if (expressions.isEmpty()) {
                continue;
            }
            List<Map<String, Object>> filtered = new ArrayList<>(expressions.size());
            for (Map<String, Object> e : expressions) {
                Object body = e.get("expr");
                if (body instanceof String s && topBodies.contains(ExprComments.keyOf(s))) {
                    filtered.add(e);
                }
            }
            group.put("expressions", filtered);
            after += filtered.size();
        }
        log.info("[ExpressionRetrieval] versionId={} userId={} groups={} before={} after={} topK={}",
                versionId, userId, groups.size(), scopedTotal, after, topK);
        List<String> ranked = new ArrayList<>(topBodies);
        report(onOutcome, topK, scopedTotal, ranked, scope, unscoped, fellBack.get());
        return new Kept(ranked, false);
    }

    /**
     * 남긴 Expression 의 {@code expr} — 좁히지 않았으면 비었다.
     *
     * @param linked Expression Linking 이 골랐다 — {@code exprs} 는 묶음 순서일 뿐 순위가 아니다. false 면 lexical 검색의 순위 순이다
     */
    public record Kept(List<String> exprs, boolean linked) {

        public static final Kept NONE = new Kept(List.of(), false);

        public Kept {
            exprs = exprs == null ? List.of() : List.copyOf(exprs);
        }
    }

    /**
     * Expression Linking 을 부를 자리 — 켜진 node 의 판정과 그 turn 의 Universe·workflow.
     *
     * @param question     head 가 판정할 질문 — Schema Linking 의 head 가 받는 것과 같은 글(질문과 이 turn 에 답한 되물음)이고, lexical
     *                     검색의 query 가 아니다. 앞 turn 들은 글로 붙이지 않고 {@code conversation} 이 교환째 앞에 둔다
     * @param conversation 이 turn 의 Expression Linking 대화. null 이면 앞 turn 없이 판정한다
     */
    public record Linking(ExpressionLinker linker, Long universeId, String workflowId, String question,
                          DecisionConversation conversation) {
    }

    /** 묶음마다 {@code kept} 에 든 Expression 만 남긴다. @return 남긴 것의 {@code expr}, 묶음 순서대로 */
    @SuppressWarnings("unchecked")
    private static List<String> keepOnly(List<Map<String, Object>> groups, Set<String> kept) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> group : groups) {
            List<Map<String, Object>> expressions = (List<Map<String, Object>>) group.getOrDefault("expressions",
                    List.of());
            if (expressions.isEmpty()) {
                continue;
            }
            List<Map<String, Object>> filtered = new ArrayList<>(expressions.size());
            for (Map<String, Object> e : expressions) {
                if (e.get("expr") instanceof String s && kept.contains(ExprComments.keyOf(s))) {
                    filtered.add(e);
                    out.add(s);
                }
            }
            group.put("expressions", filtered);
        }
        return out;
    }

    /** @param unscopedGroups 범위를 걸지 않고 통과시킨 묶음이 담긴다 */
    @SuppressWarnings("unchecked")
    private int applyScopeFilters(List<Map<String, Object>> groups, Long versionId, SqlAnalysisService sqlAnalysis,
                                  List<Map<String, Object>> unscopedGroups) {
        int scopedTotal = 0;
        for (Map<String, Object> group : groups) {
            List<Map<String, Object>> expressions = (List<Map<String, Object>>)
                    group.getOrDefault("expressions", List.of());
            if (expressions.isEmpty()) {
                continue;
            }
            Scoped scoped = applyScopeFilter(group, versionId, expressions, sqlAnalysis);
            if (!scoped.applied()) {
                unscopedGroups.add(group);
            }
            scopedTotal += scoped.expressions().size();
        }
        return scopedTotal;
    }

    /** @param applied 선택 semantic table 로 좁혔다 — 미상·해석 실패로 전체를 통과시킨 것이 아니다 */
    private record Scoped(List<Map<String, Object>> expressions, boolean applied) {}

    @SuppressWarnings("unchecked")
    private static Set<String> allowedBodies(List<Map<String, Object>> groups) {
        Set<String> allowedBodies = new LinkedHashSet<>();
        for (Map<String, Object> group : groups) {
            for (Map<String, Object> e : (List<Map<String, Object>>) group.getOrDefault("expressions", List.of())) {
                Object body = e.get("expr");
                if (body instanceof String s) {
                    allowedBodies.add(ExprComments.keyOf(s));
                }
            }
        }
        return allowedBodies;
    }

    private static void report(Consumer<RetrievalOutcome> onOutcome, int topK, int candidates,
                               List<String> ranked, List<String> scope, List<String> unscoped,
                               Map<String, Object> fellBack) {
        if (onOutcome != null) {
            onOutcome.accept(new RetrievalOutcome(topK, candidates, ranked, null, scope, unscoped, fellBack));
        }
    }

    private static boolean hasExpressions(Map<String, Object> group) {
        return group.get("expressions") instanceof List<?> l && !l.isEmpty();
    }

    // 범위 해석이 실패한 묶음의 tables 도 scope 에 남는다 — 그 묶음의 후보는 tables 의 토큰 prefilter 를 거친 것이라,
    // 빼면 다시 계산이 Version corpus 전체를 매긴다. 범위를 걸지 않았다는 것은 unscoped 가 따로 말한다.
    private static List<String> tablesOf(List<Map<String, Object>> groups) {
        Set<String> names = new LinkedHashSet<>();
        for (Map<String, Object> group : groups) {
            names.addAll(tableNames(group));
        }
        return new ArrayList<>(names);
    }

    private static List<String> tableNames(Map<String, Object> group) {
        List<String> names = new ArrayList<>();
        if (group.get("tables") instanceof List<?> tables) {
            for (Object t : tables) {
                if (t instanceof Map<?, ?> tm && tm.get("name") instanceof String name) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    /**
     * 묶음의 tables(=선택 semantic table) 기준으로 그 묶음의 expression 을 정밀 scope 한다. cross-table 누출
     * (공유 컬럼명으로 끌려온 타 semantic table expression)을 analyze_sql references 로 제거.
     * 변경이 있으면 묶음을 갱신하고, 이후 top-K 가 쓸 정제된 expression list 를 반환한다.
     */
    private Scoped applyScopeFilter(Map<String, Object> group, Long versionId,
                                    List<Map<String, Object>> expressions,
                                    SqlAnalysisService analysisOverride) {
        List<String> selectedTableNames = tableNames(group);
        if (selectedTableNames.isEmpty()) {
            return new Scoped(expressions, false); // 선택 semantic table 미상 — 전체 inline, scope 미적용.
        }

        List<Map<String, Object>> scoped;
        try {
            scoped = expressionScopeResolver.inScopeExpressions(
                    versionId, expressions, selectedTableNames, analysisOverride);
        } catch (Exception ex) {
            // semantic table 조회 실패 — 선택 semantic table 을 모르니 좁히지 않고 전체 통과. 분석기 실패는
            // resolver 가 본문 이름 판정으로 내리므로 여기 오지 않는다.
            log.warn("[ExpressionScope] versionId={} scope 해석 실패, scope 미적용: {}", versionId, ex.toString());
            return new Scoped(expressions, false);
        }
        if (scoped != expressions) {
            // 좁히기는 토큰으로 걸린 후보를 거르는 단계다. 묶음은 그 뒤 호출을 따라 넓어져야 하므로 남은 것에서
            // 다시 넓힌다 — 다른 테이블을 쓰는 callee·caller 를 여기서 지우면 agent 는 보지 못한 이름을 부르게 된다.
            scoped = SemanticSchemaBuilder.widenAlongCalls(expressions, scoped, (String) group.get("dialect"));
        }
        if (scoped != expressions) { // 변경(누출 제거) 있을 때만 묶음 갱신.
            group.put("expressions", scoped);
        }
        return new Scoped(scoped, true);
    }

    // K 는 그 version 의 값이다 — branch 에서 바꾼 K 로 그 branch 의 질의가 돈다.
    private int resolveTopK(Long versionId) {
        try {
            return settingService.resolveExpressionTopK(versionId);
        } catch (Exception e) {
            log.warn("[ExpressionRetrieval] setting 조회 실패, default {} 사용: {}",
                    SettingService.SEMANTIC_RETRIEVAL_DEFAULT_TOP_K, e.toString());
            return SettingService.SEMANTIC_RETRIEVAL_DEFAULT_TOP_K;
        }
    }
}
