package com.daquv.quvi.service.sl.expr;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;

import com.daquv.quvi.service.sl.ExprDialect;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.util.Async;

import lombok.extern.slf4j.Slf4j;

/**
 * 여러 SL 조각의 references 를 한 client 로 chunk 병렬 분석한다.
 *
 * <p>expression 과 join 이 같은 cold-build 모양을 쓴다 — 다른 것은 래핑 관형뿐이라 그 차이만
 * {@code wrapper} 로 받는다. 한쪽만 고치면 두 인덱스의 실패 처리가 갈리므로 본문을 한 곳에 둔다.
 */
@Slf4j
public final class SlExprReferenceBatch {

    // 분석 동시 호출 상한 — cold-build 시 N 조각을 chunk 단위로 병렬 분석.
    public static final int ANALYZE_CHUNK_SIZE = 32;

    private SlExprReferenceBatch() {
    }

    /**
     * 계약: per-expr 실패는 던지지 않고 {@link ExprReferences#empty()} 로 채운다 — 호출자가
     * "근거 없음" 으로 graceful degradation 한다.
     *
     * @return body → refs. blank·중복 body 는 제거되고 입력 순서는 보존된다(로그 가독성용).
     */
    static Map<String, ExprReferences> analyze(SqlAnalysisService client,
                                               Collection<String> exprBodies,
                                               UnaryOperator<String> wrapper,
                                               String logTag) {
        return analyze(client, exprBodies, wrapper, null, logTag);
    }

    /** @param dialects 본문마다 그 소스의 방언으로 읽게 한다. null 이면 모든 본문을 {@code client} 의 방언으로 읽는다 */
    static Map<String, ExprReferences> analyze(SqlAnalysisService client,
                                               Collection<String> exprBodies,
                                               UnaryOperator<String> wrapper,
                                               ExprDialect dialects,
                                               String logTag) {
        Map<String, ExprReferences> out = new LinkedHashMap<>();
        if (client == null || exprBodies == null || exprBodies.isEmpty()) {
            return out;
        }

        List<String> bodies = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String b : exprBodies) {
            if (b == null || b.isBlank()) continue;
            if (seen.add(b)) bodies.add(b);
        }
        if (bodies.isEmpty()) {
            return out;
        }

        Map<String, ExprReferences> collected = new ConcurrentHashMap<>(bodies.size());
        // trap: 공용 풀 워커에서 같은 풀에 분석을 내고 join 하면, 풀이 그런 대기로 다 찼을 때 분석이 돌 스레드가 없어 영원히 멈춘다
        if (Async.onSharedPoolThread()) {
            for (String body : bodies) {
                out.put(body, analyzeOne(client, wrapper, dialects, body, logTag));
            }
            return out;
        }
        for (int i = 0; i < bodies.size(); i += ANALYZE_CHUNK_SIZE) {
            List<String> chunk = bodies.subList(i, Math.min(i + ANALYZE_CHUNK_SIZE, bodies.size()));
            List<CompletableFuture<Void>> futures = new ArrayList<>(chunk.size());
            for (String body : chunk) {
                CompletableFuture<Void> f = Async
                        .supplyAsync(() -> analyzeOne(client, wrapper, dialects, body, logTag))
                        .thenAccept(refs -> collected.put(body, refs));
                futures.add(f);
            }
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
        }

        for (String body : bodies) {
            out.put(body, collected.getOrDefault(body, ExprReferences.empty()));
        }
        return out;
    }

    private static ExprReferences analyzeOne(SqlAnalysisService client, UnaryOperator<String> wrapper,
                                             ExprDialect dialects, String body, String logTag) {
        try {
            String wrapped = wrapper.apply(body);
            if (dialects == null) {
                return ExprReferences.from(client.analyze(wrapped, false));
            }
            return ExprReferences.from(dialects.read(
                    d -> (d == null ? client : client.inDialect(d)).analyze(wrapped, false)).result());
        } catch (RuntimeException e) {
            log.warn("[{}] reference analyze failed — expr={}, msg={}", logTag, body, e.getMessage());
            return ExprReferences.empty();
        }
    }
}
