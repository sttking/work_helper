package com.daquv.quvi.service.queryguard.gate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityQuery;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityResult;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityUnavailableException;
import com.daquv.quvi.entity.QueryGuardExecution;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.entity.QueryGuardStateChangeReason;
import com.daquv.quvi.entity.QueryGuardVerdict;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import com.daquv.quvi.service.queryguard.QueryGuardRuleService;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecutionClearance;
import com.daquv.quvi.service.sql.ProxyService;
import com.daquv.quvi.service.sql.SalesforceService;
import com.daquv.quvi.service.sql.StatementCancelBinding;
import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.SqlNotFingerprintableException;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.net.SocketTimeoutException;
import java.sql.SQLException;
import java.sql.SQLInvalidAuthorizationSpecException;
import java.sql.SQLSyntaxErrorException;
import java.sql.SQLTimeoutException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;
import java.util.Set;

/**
 * Query Guard 게이트 — 문장이 고객 DB 로 나가기 직전의 판정 단일 진입점. pool 편입은 실측이 나온 뒤
 * {@link #recordActualOutcome} 에서 일어난다.
 *
 * <p>판정 대상 DbSource 는 <b>호출자가 넘긴다</b>. ⛔ userId 로 되짚지 말 것 — 사용자의 매핑 DbSource 로
 * 판정하면 소스가 여럿인 Universe 에서 다른 DB 의 pool 로 판정하게 된다.</p>
 *
 * <p>⛔ <b>점수에 임계를 걸어 차단하지 말 것</b> — 판정측의 권고 판정을 따른다. 차단 임계는 판정 행에 기록만 된다.</p>
 *
 * <p>fail-closed BLOCK 은 <b>판정 그 자체</b>(유사도 판정·판정 기록)의 실패에만 건다 — 판정 입력이 아닌
 * 보조 신호의 수집 실패까지 차단으로 번지면 쓰지도 않는 신호 때문에 서비스가 선다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardGateService {

    /** 판정측 이력이 비어 판정 자체가 없을 때의 사유 — 근거 없음이지 안전하다는 뜻이 아니다. */
    static final String NO_BASELINE_RATIONALE = "no safe-pool baseline yet (pass)";

    // 막힌 SQL 하나에 권할 안전 SQL 을 찾으며 살펴보는 상한 — 후보마다 판정이 한 번씩 더 돌아 pool 전량을 걸으면 막는 응답이 늦어진다.
    static final int MAX_OFFER_CANDIDATES = 50;

    private final SimilarityService similarityService;
    private final QueryGuardSqlLifecycleService lifecycle;
    private final QueryGuardSettingsResolver settingsResolver;
    private final ObjectMapper objectMapper = JsonMappers.DEFAULT;
    // null 이면 Guard Rule 을 판정하지 않는다 — 규칙 저장소 없이 만든 시험 인스턴스의 자리다.
    private QueryGuardRuleService guardRules;

    @Autowired(required = false)
    void setGuardRules(QueryGuardRuleService guardRules) {
        this.guardRules = guardRules;
    }

    /**
     * @param conn 이 문장이 <b>실제로 실행될</b> DbSource. 호출자가 그 자리에서 쓰는 것을 그대로 넘긴다.
     */
    public QueryGuardGateDecision evaluate(String sql, DbSource conn, String userId, String workflowId) {
        // ⛔ userId 를 skip 조건에 넣지 말 것 — 판정 입력이 아니라 판정 행에 남길 값일 뿐이라(null 이면 빈 채로
        // 기록) 여기서 끊으면 게이트를 켠 DbSource 에서도 사용자 정체성 없는 SQL 이 판정 없이 고객 DB 로 간다.
        if (sql == null || sql.isBlank()) {
            return QueryGuardGateDecision.skipped("empty input");
        }
        if (conn == null || conn.getId() == null) {
            return QueryGuardGateDecision.skipped("no target DbSource");
        }

        // Guard Rule 은 유사도보다 먼저, 이 DbSource 의 유사도 판정이 꺼져 있어도 본다 — 결정적이라 pool·모델이 필요 없고, 뒤에 두면
        // pool 이 작아 지나가는 길(최소 건수 미만)이 규칙을 건너뛴다. 막힌 SQL 은 느리다는 증거가 아니라 어느 pool 에도 넣지 않는다.
        if (guardRules != null) {
            QueryGuardRuleService.Check ruled;
            try {
                ruled = guardRules.check(conn, sql);
            } catch (Exception e) {
                // 규칙을 읽지 못하면 이 SQL 이 규칙을 지키는지 모른다 — 판정 입력을 못 만든 것과 같아 막는다(YJ-A2).
                log.error("[Query Guard gate] Guard Rule 을 읽지 못함 — fail-closed BLOCK connId={} workflowId={}: {}",
                        conn.getId(), workflowId, e.getMessage(), e);
                return QueryGuardGateDecision.blocked(QueryGuardGateDecision.BLOCK_RULES_UNAVAILABLE, conn.getId());
            }
            if (ruled != null && ruled.blocks()) {
                return refuseByRule(sql, conn, userId, workflowId, ruled);
            }
        }

        // 이 DbSource 가 Query Guard 를 쓰지 않으면 판정 자체를 하지 않는다 — DbSource 단위 스위치 하나가 야간
        // 사이클(QueryGuardScheduleService)과 게이트를 함께 지배한다. 여기서 끊어야 하는 이유는 아래
        // fail-closed 경로들(유사도 호출 실패·판정 기록 실패)보다 앞이기 때문이다: Query Guard 를
        // 끈 DbSource 가 인프라 사유만으로 차단당하면 "껐는데 막힌다"가 된다. 핸들러 쪽 가드로는
        // evaluate() 를 직접 부르는 다른 호출자가 생길 때 같은 구멍이 재발한다.
        // ⛔ 유저 단위 on/off 토글을 다시 만들지 말 것 — 판정 노브(차단 임계·차단 시작 최소 건수·대안 개수)가
        // 전부 DbSource 단위라, on/off 만 유저 단위면 게이트는 꺼졌는데 야간 사이클은 도는 조합이 성립한다.
        if (!settingsResolver.enabledFor(conn)) {
            return QueryGuardGateDecision.skipped("Query Guard disabled for connection");
        }

        // 2. 유사도 판정 — SimilarityService.searchTopK. 판정을 못 얻은 것은 인프라 신호라
        //    fail-closed BLOCK.
        //
        //    판정 입력은 물리 SQL 하나뿐이다. 신호를 다시 들이게 되면 야간 pool 적재도 같은 신호를
        //    싣도록 함께 고쳐야 한다 — 한쪽만 실으면 겹치지 않는 성분이 점수를 일제히 끌어내린다.
        SimilarityResult sim;
        int topK = Math.max(1, settingsResolver.responseTopK(conn));
        try {
            // 응답 개수로 자르지 않고 받는다 — 막힐 때 가까운 것부터 걸러 그 개수를 채운다(offered).
            sim = similarityService.searchTopK(new SimilarityQuery(conn.getId(), conn.resolveDialect(), sql),
                    Math.max(topK, MAX_OFFER_CANDIDATES));
        } catch (Exception e) {
            // 게이트가 돌지 못한 경우는 어느 테이블에도 행을 남기지 않는다(로그로만).
            // quvi_yaja_verdict 는 유사도 점수로 판정한 사건의 기록이라(top_score·applied_threshold·
            // model_version) 판정에 도달하지 못한 여기서는 셋 다 null 이고, quvi_yaja_sql 은 판정이나
            // 실측이 있는 SQL 의 집합이라 어느 쪽에도 넣을 것이 없다.
            if (e instanceof SimilarityUnavailableException
                    && e.getCause() instanceof SqlNotFingerprintableException) {
                // 이 SQL 하나가 읽히지 않은 것이지 판정 인프라 장애가 아니다. 게이트는 고객 DB 로 가는 SQL 마다
                // 돌아서, 여기에 ERROR·스택을 남기면 진짜 장애가 묻히고 ERROR 알림이 평범한 agent 출력에 울린다.
                log.warn("[Query Guard gate] 판정 입력을 만들지 못함 — fail-closed BLOCK (기록 없음) "
                        + "connId={} workflowId={}: {}",
                        conn.getId(), workflowId, e.getMessage());
            } else {
                log.error("[Query Guard gate] 유사도 모델 호출 실패 — fail-closed BLOCK (기록 없음) "
                        + "connId={} userId={} workflowId={}: {}",
                        conn.getId(), userId, workflowId, e.getMessage(), e);   // 다른 기록이 없는 경로라 스택까지 남긴다
            }
            return QueryGuardGateDecision.blocked(
                    QueryGuardGateDecision.BLOCK_SIMILARITY_UNAVAILABLE, conn.getId());
        }

        // 3. 판정. 판정측이 실어 온 권고 판정을 따른다 — 점수는 이력 순위일 뿐 그 자체로 차단 기준이
        //    아니다. 판정이 없다 = 판정측 이력이 비어 이웃도 없다는 뜻이라 PASS(무판정 ≠ fail-closed).
        //    BLOCK 직전에 최소 건수 확인을 한 번 더 통과해야 한다(아래).
        //    threshold 는 판정에 쓰이지 않지만 읽어서 기록한다 — 판정 행의 applied_threshold 는 "그 시점
        //    설정값"이라 눈금이 바뀐 전후 비교가 같은 컬럼으로 이어진다.
        double threshold = settingsResolver.similarityBlockThreshold(conn);
        Neighbor top = sim.top();
        Double topScore = top != null ? top.score() : null;
        List<Neighbor> neighbors = sim.neighbors();
        boolean advisory = sim.hasVerdict();

        // 3b. 최소 건수 확인 — 안전 SQL 이 최소 건수에 못 미치면 낮은 점수는 "위험의 증거"가 아니라 "근거 부족의
        //     증거"다. 그래서 BLOCK 하지 않고 PASS 한다. 조회는 차단하려는 순간에만 — PASS 경로에
        //     COUNT 를 얹지 않으려는 것(게이트는 모든 SQL 실행 직전 경로).
        //     권고 판정에서는 REVIEW 가 접힌 BLOCK(verdict3=REVIEW: 익숙한 이웃이 없다 = 근거 없음)에만 건다.
        //     증거 있는 BLOCK(verdict3=BLOCK: 느린 실측이 더 가깝다)은 pool 이 작다고 그 증거가 덜 실재하는
        //     것이 아니므로 그대로 막는다.
        // 판정에 실제로 쓰인 최소 건수 — rationale 이 이 값을 그대로 찍어야 표시가 판정과 일치한다.
        // 조회는 위 3b 와 같은 이유로 차단하려는 순간에만(PASS 경로에 설정 read 를 얹지 않는다).
        int minSize = -1;
        boolean mature = true;
        if (sim.isFoldedReview()) {
            minSize = settingsResolver.minSafePoolSize(conn);
            mature = minSize <= 0 || lifecycle.countByState(conn.getId(), QueryGuardSqlState.SAFE) >= minSize;
        }
        String verdictLabel = finalVerdict(sim, mature);
        boolean similarityBlock = QueryGuardSqlLifecycleService.VERDICT_BLOCK.equals(verdictLabel);
        boolean immature = QueryGuardSqlLifecycleService.VERDICT_PASS_IMMATURE.equals(verdictLabel);
        List<String> rationale = advisory
                ? buildAdvisoryRationale(sim, minSize, similarityBlock, immature)
                : List.of(NO_BASELINE_RATIONALE);

        // 4. SQL 정체성 확보 + 판정 기록. 본문은 yaja_sql 한 곳만 갖고 판정은 그것을 가리킨다 —
        //    ⛔ 판정 쪽에 본문을 따로 저장하면 같은 SQL 이 두 번 들어간다. 기록 실패는 인프라 신호라
        //    fail-closed BLOCK(판정이 남지 않으면 "차단 0건"과 "게이트 안 돎"이 구분되지 않는다).
        String rationaleJson = serializeJsonOrNull(rationale);
        QueryGuardSql sqlRow;
        boolean sqlCreated;
        Long verdictId;
        try {
            String hash = QueryGuardSqlLifecycleService.sqlHash(sql, conn.resolveDialect());
            // 최초 등장이면 판정 결과에 맞는 상태로 만든다. PASS 는 아직 실행 전이라 CANDIDATE 로
            // 두지 않고 PENDING 이다 — candidate 는 "라이브로 실행됐다"는 뜻이고, 그 사실은 실행이
            // 끝난 뒤(recordActualOutcome)에야 성립한다. 실측 없이 candidate 가 되면 실행된 적 없는
            // SQL 이 야간 승격 대상이 된다.
            QueryGuardSqlLifecycleService.Resolved resolved = lifecycle.findOrCreate(conn.getId(), sql, hash,
                    similarityBlock ? QueryGuardSqlState.BLOCKED : QueryGuardSqlState.PENDING,
                    similarityBlock ? QueryGuardStateChangeReason.GATE_BLOCK
                                    : QueryGuardStateChangeReason.GATE_PASS);
            sqlRow = resolved.row();
            sqlCreated = resolved.created();
            QueryGuardVerdict v = lifecycle.recordVerdict(sqlRow.getId(), verdictLabel, topScore, threshold,
                    sim.modelVersion(), userId, workflowId, rationaleJson);
            verdictId = v.getId();
        } catch (Exception e) {
            log.error("[Query Guard gate] 판정 기록 실패 — fail-closed BLOCK "
                    + "connId={} userId={} workflowId={}: {}",
                    conn.getId(), userId, workflowId, e.getMessage(), e);
            return QueryGuardGateDecision.builder()
                    .skipped(false)
                    .similarityBlock(similarityBlock)
                    .probability(topScore != null ? topScore : 0.0)
                    .rationale(rationale)
                    .neighbors(offered(neighbors, conn, topK))
                    .dbConnectionId(conn.getId())
                    .logId(null)
                    .failClosedReason(QueryGuardGateDecision.BLOCK_LOG_FAILED)
                    .build();
        }

        // 5. BLOCK 이면 상태를 BLOCKED 로. 이미 SAFE 인 SQL 이 막히는 일은 정상적으로 없지만
        //    (정확 일치는 점수 1.0), 임계·모델이 바뀌면 가능하므로 전이를 명시한다.
        if (similarityBlock && sqlRow.getState() != QueryGuardSqlState.BLOCKED) {
            try {
                lifecycle.transition(sqlRow, QueryGuardSqlState.BLOCKED,
                        QueryGuardStateChangeReason.GATE_BLOCK, null, null);
            } catch (Exception e) {
                log.warn("state transition to BLOCKED failed (best-effort): {}", e.toString());
            }
        }

        return QueryGuardGateDecision.builder()
                .skipped(false)
                .similarityBlock(similarityBlock)
                .probability(topScore != null ? topScore : 0.0)
                .rationale(rationale)
                .neighbors(similarityBlock ? offered(neighbors, conn, topK) : List.of())
                .dbConnectionId(conn.getId())
                .sqlId(sqlRow.getId())
                .sqlCreated(sqlCreated)
                .logId(verdictId)
                .build();
    }

    /**
     * Guard Rule 이 거절한 SQL — 판정 행({@code RULE_BLOCK})과 REFUSED 행을 남기고 막는다. 처음 보는 SQL 이거나 아직 실측되지 않은
     * 행(PENDING·CANDIDATE)만 REFUSED 로 둔다: SAFE·BLOCKED 는 야간 재검증이 가른다(게이트 경로에서 기준점 재적재를 걸지 않고, 이미 잰
     * 느린 증거를 규칙이 지우지 않는다). 읽지 못한 SQL 은 같은 글이 같은 행인지 가를 수 없어 기록 없이 막는다. 기록 실패는 막는 판정을
     * 바꾸지 않는다 — 규칙은 결정적이라 기록이 없어도 다시 같은 답을 낸다.
     */
    private QueryGuardGateDecision refuseByRule(String sql, DbSource conn, String userId, String workflowId,
                                                QueryGuardRuleService.Check ruled) {
        List<String> fired = ruled.violations().stream().map(v -> v.rule().name()).toList();
        log.info("[Query Guard gate] Guard Rule BLOCK connId={} workflowId={} readable={} rules={}",
                conn.getId(), workflowId, ruled.readable(), fired);
        QueryGuardGateDecision.QueryGuardGateDecisionBuilder out = QueryGuardGateDecision.builder()
                .skipped(false)
                .similarityBlock(false)
                .probability(0.0)
                .rationale(List.of(ruled.message()))
                .neighbors(List.of())
                .dbConnectionId(conn.getId())
                .ruleViolation(ruled.message());
        if (!ruled.readable()) {
            return out.build();
        }
        try {
            String hash = QueryGuardSqlLifecycleService.sqlHash(sql, conn.resolveDialect());
            QueryGuardSqlLifecycleService.Resolved resolved = lifecycle.findOrCreate(conn.getId(), sql, hash,
                    QueryGuardSqlState.REFUSED, QueryGuardStateChangeReason.GATE_RULE_REFUSE);
            QueryGuardSql row = resolved.row();
            if (row.getState() == QueryGuardSqlState.PENDING || row.getState() == QueryGuardSqlState.CANDIDATE) {
                lifecycle.transition(row, QueryGuardSqlState.REFUSED, QueryGuardStateChangeReason.GATE_RULE_REFUSE,
                        null, null);
            }
            List<String> rationale = ruled.violations().stream()
                    .map(v -> "Guard Rule " + v.rule().name() + ": " + v.found()).toList();
            QueryGuardVerdict v = lifecycle.recordVerdict(row.getId(), QueryGuardSqlLifecycleService.VERDICT_RULE_BLOCK,
                    null, null, null, userId, workflowId, serializeJsonOrNull(rationale));
            return out.sqlId(row.getId()).sqlCreated(resolved.created()).logId(v.getId()).build();
        } catch (Exception e) {
            log.warn("[Query Guard gate] Guard Rule 거절 기록 실패 — 막는 판정은 그대로 connId={} workflowId={}: {}",
                    conn.getId(), workflowId, e.toString());
            return out.build();
        }
    }

    // 가까운 순으로 걸으며 권할 수 있는 것을 topK 개까지 모은다 — 먼저 자르고 거르면 리터럴만 다른 쌍둥이가 앞자리를 다 차지할 때 그 뒤의
    // 통과하는 안전 SQL 을 놓친다. 규칙이나 보일 본문을 못 읽으면 거기서 멈춘다: 차단을 풀 일이 아니고, 확인하지 못한 것을 권하면 안 된다.
    private List<Neighbor> offered(List<Neighbor> neighbors, DbSource conn, int topK) {
        List<Neighbor> out = new ArrayList<>();
        if (neighbors == null) return out;
        try {
            for (int from = 0; from < neighbors.size() && out.size() < topK; from += topK) {
                List<Neighbor> next = neighbors.subList(from, Math.min(from + topK, neighbors.size()));
                out.addAll(shownNeighbors(passingHere(withinRules(next, conn), conn)));
            }
        } catch (Exception e) {
            log.warn("[Query Guard gate] 최근접 안전 SQL 의 Guard Rule 이나 보일 본문을 읽지 못함 — 찾은 {}건만 응답 connId={}: {}",
                    Math.min(out.size(), topK), conn.getId(), e.toString());
        }
        return out.size() > topK ? List.copyOf(out.subList(0, topK)) : out;
    }

    // 막힌 SQL 에 권하는 최근접 안전 SQL 은 이 DB Source 에서 지금 통과하는 것이어야 한다 — 이웃은 점수 순위일 뿐이라, 리터럴만 다른
    // 느린 실측과 지문이 같은 안전 SQL 은 그대로 다시 보내면 같은 판정으로 막힌다. 판정하지 못한 것도 뺀다: 통과를 확인하지 못한 것이다.
    // 접힌 REVIEW 도 뺀다 — 후보는 자기 자신을 이력에 두어 익숙한 이웃이 늘 있으므로 실제로는 생기지 않는다.
    private List<Neighbor> passingHere(List<Neighbor> neighbors, DbSource conn) {
        return neighbors.stream().filter(n -> passesHere(n, conn)).toList();
    }

    private boolean passesHere(Neighbor neighbor, DbSource conn) {
        try {
            SimilarityResult own = similarityService.searchTopK(
                    new SimilarityQuery(conn.getId(), conn.resolveDialect(), neighbor.safeSql()), 1);
            return own != null && !SimilarityResult.VERDICT_BLOCK.equals(own.verdict());
        } catch (Exception e) {
            log.warn("[Query Guard gate] 최근접 안전 SQL 을 판정하지 못함 — 이 이웃은 빼고 응답 connId={} sqlId={}: {}",
                    conn.getId(), neighbor.sqlId(), e.toString());
            return false;
        }
    }

    // 막힌 SQL 에 권하는 최근접 안전 SQL 도 규칙을 지켜야 한다 — 어기는 것을 권하면 부르는 쪽이 두 번째로 막힌다. 읽지 못하는 것도 뺀다.
    private List<Neighbor> withinRules(List<Neighbor> neighbors, DbSource conn) {
        if (guardRules == null) return neighbors;
        return neighbors.stream().filter(n -> {
            QueryGuardRuleService.Check c = guardRules.check(conn, n.safeSql());
            return c == null || !c.blocks();
        }).toList();
    }

    // pool 의 본문은 판정받은 셰이핑본이라 다른 요청자의 규칙과 권한 값을 담을 수 있다 — 보일 수 있는 본문으로 바꾸고, 그것이 없는
    // 이웃은 뺀다.
    private List<Neighbor> shownNeighbors(List<Neighbor> neighbors) {
        return neighbors.isEmpty() ? List.of() : lifecycle.shownNeighbors(neighbors);
    }

    /** 게이트가 처음 본 문장의 보일 본문을 남긴다. best-effort — 못 남긴 항목은 이웃으로 보이지 않을 뿐이다. */
    void recordShownSql(Long sqlId, String disclosableSql) {
        if (sqlId == null || disclosableSql == null || disclosableSql.isBlank()) return;
        try {
            lifecycle.recordShownSql(sqlId, disclosableSql);
        } catch (Exception e) {
            log.warn("[Query Guard gate] 보일 본문 기록 실패 sqlId={} (best-effort): {}", sqlId, e.toString());
        }
    }

    /**
     * 권고 판정과 최소 건수 가드로 최종 판정({@code QueryGuardSqlLifecycleService.VERDICT_*})을 낸다.
     * 게이트와 유사도 검색 프로브가 함께 부른다 — 둘이 갈라지면 화면이 게이트와 다른 판정을 보인다.
     *
     * @param poolMature 안전 SQL 이 최소 건수를 채웠나. 접힌 REVIEW({@link SimilarityResult#isFoldedReview()})
     *                   에만 쓰이므로 다른 경우엔 아무 값이나 넘겨도 된다
     */
    public static String finalVerdict(SimilarityResult sim, boolean poolMature) {
        if (!sim.hasVerdict()) {
            return QueryGuardSqlLifecycleService.VERDICT_PASS_NO_BASELINE;
        }
        if (!SimilarityResult.VERDICT_BLOCK.equals(sim.verdict())) {
            return QueryGuardSqlLifecycleService.VERDICT_PASS;
        }
        if (sim.isFoldedReview() && !poolMature) {
            return QueryGuardSqlLifecycleService.VERDICT_PASS_IMMATURE;
        }
        return QueryGuardSqlLifecycleService.VERDICT_BLOCK;
    }

    /**
     * 권고 판정의 사유 — 판정측 evidence 를 사람이 읽는 한 줄로. 최근접 느림/빠름 이웃의 유사도와
     * id, 판정을 옮긴 규칙이 있으면 그것까지. evidence 가 없는 권고(정상 응답에서는 없음)는 판정만 적는다.
     */
    private List<String> buildAdvisoryRationale(SimilarityResult sim, int minSize,
                                                boolean block, boolean immature) {
        SimilarityResult.Evidence ev = sim.evidence();
        boolean review = SimilarityResult.VERDICT_REVIEW.equals(sim.verdict3());
        if (ev == null) {
            return List.of("wlknn " + sim.verdict() + " (advisory verdict, no evidence)");
        }
        String fast = String.format("%.4f", ev.bestFastSim()) + idSuffix(ev.bestFastId());
        String slow = String.format("%.4f", ev.bestSlowSim()) + idSuffix(ev.bestSlowId());
        String rule = ev.rule() != null ? "; rule=" + ev.rule() : "";
        if (review) {
            String best = String.format("%.4f", Math.max(ev.bestFastSim(), ev.bestSlowSim()));
            if (immature) {
                return List.of("wlknn REVIEW: nothing familiar (best " + best + ") but safe pool immature (< "
                        + minSize + ") - pass-through");
            }
            return List.of("wlknn REVIEW->" + (block ? "BLOCK" : "PASS") + ": nothing familiar (best "
                    + best + ")" + rule);
        }
        if (block) {
            return List.of("wlknn BLOCK: nearest slow " + slow + " >= nearest fast " + fast + rule);
        }
        return List.of("wlknn PASS: nearest fast " + fast + " > nearest slow " + slow + rule);
    }

    private static String idSuffix(Long sqlId) {
        return sqlId == null ? "" : " (sql " + sqlId + ")";
    }

    /**
     * SQL 실행 후 호출 (agent tool handler). 실행 관측을 사실로 기록하고, 라이브 통과면 CANDIDATE 로
     * 표시한다 — 야간 재실측 승격 대상(실측 앵커).
     *
     * <p><b>안전 라벨을 저장하지 않는다</b> — 소요시간만 저장하고 timeout 여부는 <b>그 DbSource 의 현재
     * 임계</b>로 파생한다. ⛔ 호출부가 넘긴 boolean 을 그대로 박지 말 것: 실행 캡이 DbSource 임계와 무관해
     * 임계를 한참 넘긴 쿼리도 "안전"으로 적재된다.</p>
     *
     * <p>best-effort — 기록 실패가 호출자 흐름을 막지 않는다(실행은 이미 끝났다).</p>
     */
    public void recordActualOutcome(Long sqlId, boolean threwTimeout, Long actualElapsedMs) {
        recordOutcome(sqlId, threwTimeout, actualElapsedMs, true);
    }

    /**
     * 판정이 막으라고 했는데 관측 단계라 실행된 SQL 의 실측 — 기록만 하고 자리는 옮기지 않는다. 판정이 BLOCK 인 SQL 은
     * BLOCKED 에 둔다: 빨리 끝났다고 CANDIDATE 로 옮기면 승격 대상이 되고, 운영자가 보는 차단 목록에서 빠진다.
     */
    public void recordJudgedBlockOutcome(Long sqlId, boolean threwTimeout, Long actualElapsedMs) {
        recordOutcome(sqlId, threwTimeout, actualElapsedMs, false);
    }

    private void recordOutcome(Long sqlId, boolean threwTimeout, Long actualElapsedMs, boolean place) {
        if (sqlId == null) return;
        try {
            QueryGuardSql sqlRow = lifecycle.findById(sqlId);
            if (sqlRow == null) {
                // 게이트가 판정한 SQL 의 행이 없다 = 판정과 실측이 끊겼다는 뜻이다. 조용히 넘기면
                // "실측 0건"이 "게이트 안 돎"과 구분되지 않는다.
                log.warn("[Query Guard gate] 실측을 이을 SQL 행이 없다 sqlId={} — 실측이 유실된다", sqlId);
                return;
            }
            // 캡에 걸려 예외가 났거나, 완주했지만 그 DbSource 임계를 넘겼거나 — 둘 다 timeout 이다.
            boolean timedOut = threwTimeout
                    || lifecycle.isTimeoutByCurrentThreshold(sqlRow.getDbConnectionId(), actualElapsedMs);
            // transport(드라이버·gateway)가 캡보다 먼저 끊으면 wall-clock 은 캡 미만이다. 그대로 적으면 지금 임계로
            // 다시 계산한 라벨이 자기 timed_out 기록과 어긋나 화면엔 정상, 판정엔 느린 증거로 갈린다 — 운영자 1회
            // 실측·야간 실측처럼 "캡 안에 못 끝난다"를 캡 이상으로 적는다.
            Long recordedMs = threwTimeout
                    ? Math.max(actualElapsedMs != null ? actualElapsedMs : 0L,
                            lifecycle.executeCapMs(sqlRow.getDbConnectionId()))
                    : actualElapsedMs;
            QueryGuardExecution obs =
                    lifecycle.recordExecution(sqlId, QueryGuardExecutionSource.LIVE, recordedMs, timedOut, threwTimeout);
            if (!place) return;

            // 여기가 pool 편입 지점이다 — 실측이 나온 지금에야 어느 pool 인지 말할 수 있다.
            QueryGuardSqlState from = sqlRow.getState();
            if (timedOut) {
                // 게이트는 통과시켰는데 실측이 반증했다. SAFE 는 건드리지 않는다 — 라이브는 부하·락
                // 경합으로 흔들리므로 기준점 강등은 통제된 야간 재검증이 소유한다.
                if (from == QueryGuardSqlState.PENDING || from == QueryGuardSqlState.CANDIDATE
                        || from == QueryGuardSqlState.REFUSED) {
                    lifecycle.transition(sqlRow, QueryGuardSqlState.BLOCKED,
                            QueryGuardStateChangeReason.LIVE_TIMEOUT, obs.getId(), null);
                }
                return;
            }
            if (from == QueryGuardSqlState.CANDIDATE || from == QueryGuardSqlState.SAFE) return;
            lifecycle.transition(sqlRow, QueryGuardSqlState.CANDIDATE,
                    QueryGuardStateChangeReason.LIVE_PASS, obs.getId(), null);
        } catch (Exception e) {
            log.warn("Query Guard gate execution observation failed (best-effort): {}", e.toString());
        }
    }

    /**
     * 실행 예외가 "느려서 끊겼다"인지. 판정 규칙이 호출부마다 갈리면 같은 사건이 경로에 따라 다른
     * pool 로 들어가므로 여기 한 곳에 둔다 — 라이브 실행(agent tool)과 운영자 1회 실측(trial-run)이
     * 같은 답을 내야 한다.
     *
     * <p><b>타입·코드를 먼저 보고 메시지는 마지막에 본다.</b> 메시지 매칭만으로는 드라이버가 표준
     * 타입으로 준 timeout 을 놓친다(PG 는 {@code cancel} 문구, socket read timeout 은 cause 안쪽).
     * 반대로 타입만 보면 문구로만 알려 주는 게이트웨이/PROXY 응답을 놓치므로 둘 다 필요하다.
     * 단 문법·권한 오류, 연결·로그인 timeout, 락 대기 timeout 은 문장이 느렸다는 뜻이 아니므로 false 다 —
     * 객체 이름에 "timeout" 이 든 문법 오류도 메시지 매칭보다 먼저 걸러진다.</p>
     *
     * <p>⚠️ SQLSTATE 57014 는 "우리가 끊었다"({@code Statement.cancel})도 같은 코드로 온다 — 운영자
     * 취소를 timeout 으로 적지 않으려면 호출부가 <b>취소 여부를 먼저</b> 가른 뒤 이걸 물어야 한다.</p>
     *
     * @param dbType 문장을 실행한 DbSource 의 dialect — vendor code 는 dialect 마다 뜻이 달라 이것 없이는 읽지 않는다
     *               (null 이면 dialect 별 code 를 보지 않는다)
     */
    public static boolean looksLikeTimeout(Throwable e, DbType dbType) {
        boolean cut = false;
        for (Throwable c = e; c != null; c = c.getCause()) {
            // 문장이 거절됐거나(문법·권한) 시작되기 전(연결·로그인)이거나 락을 기다리던 중이면 캡이 끊은 것이
            // 아니다 — cause 어디에 있든 timeout 문구가 함께 있어도 느린 증거가 아니다.
            if (neverRanOrWaitedOnLock(c, dbType)) return false;
            if (c instanceof SQLTimeoutException || c instanceof SocketTimeoutException) cut = true;
            // vendor code 1013 이 취소(ORA-01013)인 것은 Oracle 뿐이다 — SQL Server 에서는 FROM 의 같은 노출 이름 오류다.
            if (c instanceof SQLException se && ("57014".equals(se.getSQLState())
                    || (dbType == DbType.ORACLE && se.getErrorCode() == 1013))) cut = true;
            if (BigQueryService.stoppedAtJobLimit(c)) cut = true;
            if (ProxyService.cutForTime(c)) cut = true;
            if (SalesforceService.cutForTime(c)) cut = true;
            String msg = c.getMessage();
            if (msg != null
                    && (msg.contains("timeout") || msg.contains("Timeout") || msg.contains("ORA-01013"))) {
                cut = true;
            }
            if (c.getCause() == c) break; // self-referential cause 방어
        }
        return cut;
    }

    // 문법·권한 오류인데 SQLSTATE 가 42/28 class 가 아닌 드라이버(SQL Server 는 S0001·S0002 등)를 vendor code 로 잡는다.
    // Oracle: 900·904·933·942 문법/객체, 1031 권한, 1017 로그인 거절. MySQL: 1064·1054·1146 문법/객체,
    // 1142·1143·1044 권한, 1045 로그인 거절. SQL Server: 102·156·207·208 문법/객체, 229·230·262 권한, 18456 로그인 실패.
    // SQL Server 1013(FROM 의 같은 노출 이름)은 Oracle 에서 취소 code 라 여기 두지 않고 dialect 를 보고 가른다.
    private static final Set<Integer> REFUSED_VENDOR_CODES = Set.of(
            900, 904, 933, 942, 1031, 1017,
            1064, 1054, 1146, 1142, 1143, 1044, 1045,
            102, 156, 207, 208, 229, 230, 262, 18456);

    // 문구는 드라이버마다 달라 한 곳에 모은다. 문법·권한 오류와 락 대기는 타입·SQLSTATE/vendor code 를 먼저 본다.
    private static boolean neverRanOrWaitedOnLock(Throwable c, DbType dbType) {
        if (c instanceof SQLSyntaxErrorException || c instanceof SQLInvalidAuthorizationSpecException) return true;
        if (c instanceof SQLException se) {
            String state = se.getSQLState();
            if (state != null && (state.startsWith("42") || state.startsWith("28"))) return true;
            if (REFUSED_VENDOR_CODES.contains(se.getErrorCode())) return true;
            if (dbType == DbType.MSSQL && se.getErrorCode() == 1013) return true;
            if ("55P03".equals(state) || se.getErrorCode() == 1205 || se.getErrorCode() == 1222) return true;
        }
        // DB Proxy 는 문법·권한 오류도 문구로만 알린다 — 객체 이름에 든 "timeout" 이 끊김으로 읽히지 않게 먼저 거른다.
        if (ProxyService.refusedStatement(c)) return true;
        String msg = c.getMessage();
        if (msg == null) return false;
        String lower = msg.toLowerCase(Locale.ROOT);
        if (c instanceof SocketTimeoutException && lower.contains("connect")) return true;
        return lower.contains("lock wait timeout") || lower.contains("lock request time out")
                || lower.contains("due to lock timeout") || lower.contains("connection timed out")
                || lower.contains("connection is not available") || lower.contains("connection timeout") || lower.contains("connect timeout")
                || lower.contains("connect timed out") || lower.contains("login timeout")
                || lower.contains("login timed out") || lower.contains("ora-00054") || lower.contains("ora-30006");
    }

    private String serializeJsonOrNull(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException e) {
            log.warn("Query Guard gate log JSON 직렬화 실패: {}", e.toString());
            return null;
        }
    }

    /**
     * 판정 하나를 받아 실행 한 번에 잇는다. 막을 판정이면 실행하지 않는다. 판정하는 문장은 실행문의 글자 그대로다 — 끝의
     * {@code ;} 를 떼는 것은 transport 의 일이고, pool 은 뗀 문장이 아니라 이 글자로 같은 SQL 을 알아본다.
     *
     * @param gate null 이면 Query Guard 가 없는 배포다 — 판정하지 않은 증표를 돌려준다
     * @param conn 이 문장이 <b>실제로 실행될</b> DbSource
     */
    public static Admission admit(QueryGuardGateService gate, ExecutableSql sql, DbSource conn, String userId,
                                  String workflowId, Stage stage) {
        // OFF 는 판정 행도 남기지 않는다 — 판정을 부르면 BLOCKED·PENDING 행이 생겨 그 단계의 뜻(아무것도 안 함)과 어긋난다.
        Long connId = conn == null ? null : conn.getId();
        if (gate == null || stage == Stage.OFF) {
            return new Admission(null, null, false, sql.sql(), connId, null);
        }
        QueryGuardGateDecision decision = gate.evaluate(sql.sql(), conn, userId, workflowId);
        if (decision != null && decision.isSqlCreated()) {
            gate.recordShownSql(decision.getSqlId(), sql.disclosableSql());
        }
        return new Admission(gate, decision, stage == Stage.BLOCK, sql.sql(), connId,
                conn == null ? null : conn.getDbType());
    }

    /** 판정을 어디까지 적용하나. 고객 DB 로 한 문장을 내보내는 주 경로는 {@link #BLOCK} 이다. */
    public enum Stage {
        /** 판정하지 않는다. */
        OFF,
        /** 판정하고 실측하지만 막지 않는다. */
        OBSERVE,
        BLOCK
    }

    /**
     * 게이트를 지난 실행 한 번 — 판정과, 그 판정에 이을 실측. 실측 규칙(시간 초과가 아닌 실패와 turn 의 중지가 끊은 실행은
     * 남기지 않는다)은 여기 한 곳이다: 실행 경로마다 두면 그중 하나가 문법 오류로 빨리 끝난 문장을 빠른 SQL 로 남겨 승격 후보로
     * 만든다.
     *
     * <p>{@link #admit} 만 만든다 — 판정 없이 만들 길을 열면 실행 증표가 판정을 건너뛰는 손잡이가 된다.
     */
    public static final class Admission implements ExecutionClearance {

        private final QueryGuardGateService gate;
        private final QueryGuardGateDecision decision;
        private final boolean blocks;
        // 판정을 받은 글자와 DbSource — 증표를 다른 문장·다른 연결에 쓰지 못하게 실행기가 대조한다.
        private final String judgedSql;
        private final Long connectionId;
        private final DbType dbType;
        private long elapsedMs = -1L;

        private Admission(QueryGuardGateService gate, QueryGuardGateDecision decision, boolean blocks,
                          String judgedSql, Long connectionId, DbType dbType) {
            this.gate = gate;
            this.decision = decision;
            this.blocks = blocks;
            this.judgedSql = judgedSql;
            this.connectionId = connectionId;
            this.dbType = dbType;
        }

        @Override
        public boolean covers(ExecutableSql executable, DbSource connection) {
            return executable.isOrWraps(judgedSql)
                    && Objects.equals(connectionId, connection == null ? null : connection.getId());
        }

        // 문장은 값을 담을 수 있어 글자 대신 hash 를 싣는다.
        @Override
        public String grounds() {
            return "Admission[connectionId=" + connectionId + ", judged=sql#"
                    + Integer.toHexString(judgedSql.hashCode()) + ", decided=" + (decision != null) + "]";
        }

        /** 판정이 막으라고 했는가 — 관측 단계에서도 참일 수 있다. */
        public boolean judgedBlock() {
            return decision != null && !decision.isSkipped() && decision.isBlocked();
        }

        /** 실행하지 않는다. Guard Rule 위반은 관측 단계에서도 막는다 — 단계는 유사도 판정을 재어 보는 것이고, 규칙은 결정적인 최종 권한이다. */
        public boolean blocked() {
            return judgedBlock() && (blocks || decision.getRuleViolation() != null
                    // 규칙을 읽지 못한 것도 규칙 쪽 차단이다 — 관측 단계라고 흘려보내면 DB 장애 하나에 규칙이 통째로 꺼진다.
                    || QueryGuardGateDecision.BLOCK_RULES_UNAVAILABLE.equals(decision.getFailClosedReason()));
        }

        /** null 이면 판정하지 않았다. */
        public QueryGuardGateDecision decision() {
            return decision;
        }

        /**
         * 이 판정으로 한 번 실행한다 — {@code body} 가 도는 시간을 재어 판정에 잇는다. 차단은 부르는 자리가 {@link #blocked()} 로
         * 먼저 가르고 제 표면의 말로 알린다. 막힌 판정으로 부르면 실행하지 않고 던진다.
         *
         * <p>{@code body} 는 부른 스레드에서 돈다 — 실패의 실측이 turn 의 중지를 그 스레드에 묶인 것으로 가린다. 시간에 드는 것은
         * {@code body} 하나다: 실행 뒤 결과를 다듬는 일까지 넣으면 그 시간이 문장의 비용으로 남는다.
         */
        public <T> T run(Function<ExecutionClearance, T> body) {
            return run(Clock.systemUTC(), true, body);
        }

        /**
         * @param measured false 면 판정만 잇고 시간은 남기지 않는다 — 걸린 시간이 그 문장의 비용이 아닌 실행(창을 씌워 다시 도는
         *                 이어 읽기)
         */
        public <T> T run(Clock clock, boolean measured, Function<ExecutionClearance, T> body) {
            if (blocked()) {
                throw new IllegalStateException("Query Guard 가 막은 문장은 실행할 수 없습니다.");
            }
            long startMs = clock.millis();
            try {
                T out = body.apply(this);
                elapsedMs = clock.millis() - startMs;
                if (measured) {
                    finished(elapsedMs);
                }
                return out;
            } catch (RuntimeException e) {
                elapsedMs = clock.millis() - startMs;
                if (measured) {
                    failed(e, elapsedMs);
                }
                throw e;
            }
        }

        /** 마지막 {@link #run} 의 {@code body} 가 걸린 시간 — 실패로 끝났어도. 부르는 쪽의 실행 기록이 같은 값을 쓴다. */
        public long elapsedMs() {
            return elapsedMs;
        }

        private void finished(long elapsedMs) {
            if (gate != null && decision != null) {
                record(false, elapsedMs);
            }
        }

        // 관측 단계는 막을 판정도 실행한다 — 그 실측이 판정이 정한 자리를 덮지 않는다.
        private void record(boolean threwTimeout, long elapsedMs) {
            if (judgedBlock()) {
                gate.recordJudgedBlockOutcome(decision.getSqlId(), threwTimeout, elapsedMs);
            } else {
                gate.recordActualOutcome(decision.getSqlId(), threwTimeout, elapsedMs);
            }
        }

        private void failed(Throwable e, long elapsedMs) {
            // turn 의 중지가 끊은 문장은 드라이버가 상한이 끊은 것과 같은 취소 코드로 답한다 — 취소를 먼저 읽어 실측 없음으로 둔다.
            // 중지는 이 스레드에 묶인 것을 읽으므로 문장을 실행한 스레드에서 불러야 한다.
            if (gate != null && decision != null && !StatementCancelBinding.cancelled()
                    && looksLikeTimeout(e, dbType)) {
                record(true, elapsedMs);
            }
        }
    }

    /**
     * federation 추출 slice 에 게이트를 어디까지 적용하나.
     *
     * <p>단계가 있다는 것은 고정이고, 어느 단계를 쓰는지는 배포별 운영 설정이다. {@code OBSERVE} 에서 그
     * 배포의 점수 분포와 실측을 먼저 재고, {@code BLOCK} 으로 올릴지는 배포마다 그 측정을 보고 정한다.
     * 판정하지 않는 단계는 없다 — 고객 DB 로 나가는 추출은 적어도 판정하고 실측한다.
     */
    public enum FederationGateMode {
        OBSERVE, BLOCK;

        public Stage stage() {
            return switch (this) {
                case OBSERVE -> Stage.OBSERVE;
                case BLOCK -> Stage.BLOCK;
            };
        }
    }

    public FederationGateMode federationGateMode() {
        return settingsResolver.federationGateMode();
    }

    @Getter
    @Builder
    public static class QueryGuardGateDecision {
        /** Fail-closed BLOCK 사유 분류 — 인프라 실패 2종 + 공통 errorMessage 접두어. */
        public static final String BLOCK_SIMILARITY_UNAVAILABLE = "similarity unavailable";
        public static final String BLOCK_LOG_FAILED = "log insert failed";
        public static final String BLOCK_RULES_UNAVAILABLE = "guard rules unavailable";
        public static final String ERROR_MESSAGE_PREFIX = "Query Guard: ";

        private final boolean skipped;
        /** 유사도 판정 BLOCK (판정측 권고 BLOCK). fail-closed 인프라 BLOCK 과 별개. */
        private final boolean similarityBlock;
        /** 최근접 이웃 top-1 유사도 점수(0 = 이웃 없음/미판정). */
        private final double probability;
        private final List<String> rationale;
        /**
         * BLOCK 응답에 실을 최근접 안전 SQL 대안 — 본문은 셰이핑 전이고, 보일 본문이 없는 이웃은 빠져 있다. BLOCK 이 아니면
         * 빈 리스트.
         */
        private final List<Neighbor> neighbors;
        private final Long dbConnectionId;
        /** 판정 대상 SQL 의 생명주기 행 id. 실행 후 관측을 이 id 로 잇는다. */
        private final Long sqlId;
        /** 이 판정이 {@link #sqlId} 의 행을 처음 만들었다 — 보일 본문은 그때 한 번 남긴다. */
        private final boolean sqlCreated;
        private final Long logId;
        /**
         * 인프라 실패로 인한 fail-closed BLOCK 사유. null이면 인프라 실패 없음.
         * 값: "similarity unavailable" / "log insert failed" / "guard rules unavailable".
         */
        private final String failClosedReason;
        /** Guard Rule 이 막았다 — 에이전트가 받을 사유 그대로(어긴 규칙·찾은 것·고치는 법). null 이면 규칙이 막지 않았다. */
        private final String ruleViolation;

        public static QueryGuardGateDecision skipped(String reason) {
            return QueryGuardGateDecision.builder()
                    .skipped(true)
                    .similarityBlock(false)
                    .probability(0.0)
                    .rationale(List.of("skipped: " + reason))
                    .neighbors(List.of())
                    .build();
        }

        public static QueryGuardGateDecision blocked(String reason, Long dbConnectionId) {
            return QueryGuardGateDecision.builder()
                    .skipped(false)
                    .similarityBlock(false)
                    .probability(0.0)
                    .rationale(List.of(reason))
                    .neighbors(List.of())
                    .dbConnectionId(dbConnectionId)
                    .failClosedReason(reason)
                    .build();
        }

        /** 게이트가 BLOCK 결정을 내렸는지 (Guard Rule 위반, fail-closed 인프라 실패 또는 유사도 미달). */
        public boolean isBlocked() {
            if (skipped) return false;
            return ruleViolation != null || failClosedReason != null || similarityBlock;
        }

        /**
         * QueryResult.errorMessage에 그대로 들어갈 사유 문자열.
         * 형식: "Query Guard: <reason>" — 접두어로 "게이트가 막았다"를 실행 오류와 구분한다.
         */
        public String getErrorMessageText() {
            if (ruleViolation != null) {
                return ERROR_MESSAGE_PREFIX + ruleViolation;
            }
            if (failClosedReason != null) {
                return ERROR_MESSAGE_PREFIX + failClosedReason;
            }
            String rationaleText = (rationale != null && !rationale.isEmpty())
                    ? String.join("; ", rationale)
                    : "similarity verdict BLOCK";
            return ERROR_MESSAGE_PREFIX + "block: " + rationaleText;
        }
    }
}
