package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.QueryGuardExecution;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService.MeasuredRun;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntFunction;

/**
 * 야간 cycle 의 pool stage 조율. 격리 실행기
 * ({@link QueryGuardExecuteService#executeMeasured})로 pool SQL 을 실측하고, 결과에 따라
 * {@link QueryGuardSqlLifecycleService} 로 pool 전이(재검증·승격·강등·차단)를 건다. <b>per-item fail-open</b> —
 * 한 항목 실패가 stage 를 멈추지 않는다(한 밤의 유한-창 안에서 최대한 진행).
 *
 * <p>비대칭 불변: <b>승격은 실측만</b>(candidate 재실측 안전 시에만 safe 진입),
 * <b>차단은 유사도만</b>(게이트). candidate/재검증 물량은 {@code nightlyPoolBatchSize} 예산 내 표본.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardPoolCycleService {

    private final QueryGuardExecuteService executeService;
    private final PhysicalSqlGateway physicalSqlGateway;
    private final QueryGuardSqlLifecycleService lifecycle;
    private final QueryGuardSettingsResolver settingsResolver;
    private final QueryGuardMeasurementOperator measurementOperator;
    private final QueryGuardSafePoolResyncService poolResync;

    /**
     * 재검증(검증 유효기간): SAFE 표본을 야간 예산 내에서 재실행한다. 정상이면 실측 관측을 남기고,
     * timeout 이면 강등한다. 실행 관문이 <b>문장을</b> 거부한 항목도 강등한다({@link #gate}) — 그쪽은
     * 느려서가 아니라 안전 풀에 있어선 안 될 문장이라는 뜻이라 전이 사유가 갈린다.
     *
     * <p>표본은 <b>야간 실측을 한 번도 못 받은 것이 먼저</b>다. 그런 항목은 직접 등록분처럼 실측 근거가
     * 없는데 이미 판정 기준으로 쓰이고 있으므로, 근거가 가장 약한 것부터 검증받아야 한다.
     * ⚠️ {@code last_verified_at ASC} 만으로 정렬하면 미검증 null 이 DBMS 기본 NULLS LAST 로 맨 뒤에
     * 밀려, pool 이 예산보다 크면 영영 검증되지 않는다.</p>
     *
     * <p>표본의 순서는 실측이 안 나온 항목도 앞으로 되돌리지 않는다 — 실측 없이 넘긴 항목은 그 시도를 남겨 순서 뒤로
     * 보낸다({@link QueryGuardSqlLifecycleService#markRevalidationAttempted}).</p>
     *
     * <p>timeout 이어도 <b>행을 지우지 않는다</b> — 상태만 BLOCKED 로 바꾸고 근거 실측을 이력에 건다.
     * 그래야 "왜 안전 풀에서 빠졌나"가 남는다 — 강등은 정해진 귀결이다.</p>
     *
     * <p>{@code stop} 은 <b>항목마다</b> 확인한다 — 예산이 100건이고 항목마다 실측 timeout(기본
     * 30s)+hard-cap 이 붙으면 한 DbSource 만으로 한 시간에 가까워, 단계 경계에서만 창을 보면 야간 창을
     * 넘겨 업무시간의 고객 DB 를 물고 있게 된다.</p>
     *
     * @param stop 창 도달 등 외부 중단 조건(null 이면 없음). 운영자 취소는 별도로 항상 본다.
     * @return 강등 건수(timeout + 관문 거부 + Guard Rule 거절)·실측 건수·실측 없이 넘긴 건수·Guard Rule 거절 건수
     *         + 남긴 채 멈췄는지.
     */
    public StageOutcome revalidateConnection(DbSource conn, BooleanSupplier stop) {
        return measureSample(conn, stop, "revalidate", true,
                budget -> lifecycle.revalidationSample(conn.getId(), budget),
                (target, observed, timedOut) -> {
                    if (!timedOut) {
                        return false;
                    }
                    lifecycle.demoteOnTimeout(target, observed, false);
                    return true;
                },
                target -> markAttempted(conn, "revalidate", target));
    }

    // 실측 없이 넘긴 항목도 이 시도로 순서 뒤로 보낸다. 그러지 않으면 실측이 안 나오는 항목이 매일 밤 앞자리를 차지해
    // 예산이 그 항목들로 차면 뒤의 항목이 차례를 받지 못한다. 기록 실패는 그 항목의 fail-open 에 더하지 않고 삼킨다.
    private void markAttempted(DbSource conn, String stage, QueryGuardSql target) {
        try {
            lifecycle.markRevalidationAttempted(target.getId());
        } catch (Exception e) {
            log.warn("{} attempt record failed connId={} sqlId={}",
                    stage, conn.getId(), target.getId(), e);
        }
    }

    /**
     * candidate 승격(실측 앵커): CANDIDATE 를 야간 재실행해 정상이면 SAFE 로, timeout 이면
     * BLOCKED 로. 라이브 1회 통과는 운이 좋았을 수 있으므로 야간 실측을 한 번 더 요구한다. 실측 없이 넘긴 후보는
     * 재검증과 같이 그 시도를 남겨 순서 뒤로 보낸다.
     *
     * @return 승격 건수·실측 건수·실측 없이 넘긴 건수·Guard Rule 거절 건수 + 남긴 채 멈췄는지({@link #revalidateConnection}
     *         과 같은 규칙). 승격 건수에는 Guard Rule 거절이 들지 않는다 — 재지 않고 REFUSED 로 간 후보라 승격이 아니다.
     */
    public StageOutcome promoteCandidatesForConnection(DbSource conn, BooleanSupplier stop) {
        return measureSample(conn, stop, "promote", false,
                budget -> lifecycle.promotionSample(conn.getId(), budget),
                (cand, observed, timedOut) -> {
                    if (timedOut) {
                        lifecycle.blockOnNightlyTimeout(cand, observed, false);
                        return false;
                    }
                    lifecycle.promoteToSafe(cand, observed, false);
                    return true;
                },
                cand -> markAttempted(conn, "promote", cand));
    }

    /**
     * 재검증·승격이 함께 쓰는 표본 실측 루프 — 담당자 판정(단계 시작과 항목마다), 중단 확인, 관문, 실측, 관측 기록과
     * {@code measured}·{@code skipped} 계수. 단계마다 다른 것은 표본, 실측이 나온 항목의 전이, 실측 없이 넘긴 항목의 처분,
     * Guard Rule 거절을 단계 건수에 넣는가({@code refusalCounts})뿐이다.
     */
    private StageOutcome measureSample(DbSource conn, BooleanSupplier stop, String stage, boolean refusalCounts,
                                       IntFunction<List<QueryGuardSql>> sampler,
                                       MeasuredTransition onMeasured,
                                       Consumer<QueryGuardSql> onSkipped) {
        String noOperator = measurementOperator.rejectionFor(conn.getId());
        if (noOperator != null) {
            return haltWithoutOperator(conn, stage, noOperator, 0, 0, 0, 0);
        }
        List<QueryGuardSql> sample = sampler.apply(settingsResolver.nightlyPoolBatchSize());
        int count = 0;
        int measured = 0;
        int skipped = 0;
        int refused = 0;
        boolean transitioned = false;
        // 전이는 항목마다 이 인스턴스의 재적재를 예약하지 않는다(resyncPool=false) — 전량 재적재가 표본 수만큼 곱해진다.
        // 세대는 전이마다 그 트랜잭션에서 오르므로 다른 인스턴스는 폴링으로 따라온다. 이 인스턴스의 재적재는
        // 중간에 멈추는 경로(창 도달·취소·거부)도 이미 건 전이를 반영해야 하므로 finally 에서 한 번 건다.
        try (QueryGuardExecuteService.ExecuteScope scope = executeService.openScope(conn.getId())) {
            for (QueryGuardSql item : sample) {
                if (shouldStop(conn, scope, stop)) {
                    return new StageOutcome(count, measured, skipped, refused, true, null);
                }
                String noOperatorNow = measurementOperator.rejectionFor(conn.getId());
                if (noOperatorNow != null) {
                    return haltWithoutOperator(conn, stage, noOperatorNow, count, measured, skipped, refused);
                }
                String operator = measurementOperator.operatorOf(conn.getId());
                try {
                    String sql = lifecycle.readSql(item.getId());
                    if (sql == null || sql.isBlank()) {
                        skipped++;
                        onSkipped.accept(item);
                        continue;
                    }
                    Gated gated = gate(conn, item, sql, operator);
                    if (gated.executable() == null) {
                        // 관문 거부의 강등은 재검증 단계(SAFE)에서, Guard Rule 거절은 두 단계 모두에서 나온다.
                        if (gated.demoted()) {
                            if (gated.ruleRefused()) {
                                refused++;
                            }
                            if (!gated.ruleRefused() || refusalCounts) {
                                count++;
                            }
                            transitioned = true;
                        } else {
                            skipped++;
                            onSkipped.accept(item);
                        }
                        continue;
                    }
                    MeasuredRun run = executeService.executeMeasured(conn, gated.executable(), operator);
                    if (run.refused()) {
                        return haltAsRefused(conn, stage, run.error(), count, measured, skipped, refused);
                    }
                    if (run.isError()) { // 일시 오류는 전이 근거 아님(fail-open)
                        skipped++;
                        onSkipped.accept(item);
                        continue;
                    }
                    QueryGuardExecution observed = lifecycle.recordExecution(item.getId(),
                            QueryGuardExecutionSource.NIGHTLY, run.executionTimeMs(), run.timedOut(), run.capped());
                    boolean counted = onMeasured.apply(item, observed, run.timedOut());
                    // timeout 은 두 단계 모두 상태를 바꾼다(재검증은 강등, 승격은 차단) — 단계 건수에 안 세는 차단도 pool 을 바꾼다.
                    transitioned |= counted || run.timedOut();
                    if (counted) {
                        count++;
                    }
                    measured++;
                } catch (Exception e) {
                    skipped++;
                    onSkipped.accept(item);
                    log.warn("{} item failed connId={} sqlId={}",
                            stage, conn.getId(), item.getId(), e);
                }
            }
        } finally {
            if (transitioned) {
                poolResync.scheduleSafePoolResync(conn.getId());
            }
        }
        return new StageOutcome(count, measured, skipped, refused, false, null);
    }

    /** 실측이 나온 항목에 단계의 전이를 건다. 단계 건수에 더할 전이면 true. */
    @FunctionalInterface
    private interface MeasuredTransition {
        boolean apply(QueryGuardSql item, QueryGuardExecution observed, boolean timedOut);
    }

    /**
     * 한 stage 의 한 DbSource 결과 — 전이 건수 + <b>표본을 남긴 채 멈췄는가</b>. 호출자는 이 값으로 step row 를
     * SUCCESS 가 아니라 PAUSED 로 닫아, 남은 표본이 다음 사이클에 다시 잡히게 한다.
     *
     * <p>{@code haltReason} 은 <b>그 DbSource 만</b> 멈춘 사유(담당자 없음·실행 주체 전환 거부)다 — null 이
     * 아니면 {@code stopped} 는 false 다. 창 도달·운영자 취소처럼 단계 전체를 멈추는 것만 {@code stopped} 다.
     * 연결 하나의 상태 때문에 단계를 PAUSED 로 두면 야간 창 내내 매분 재개돼 앞 연결만 반복 실측된다.</p>
     *
     * <p>{@code measured}·{@code skipped} 는 건수 0 의 뜻을 가른다 — 항목마다 fail-open 으로 넘기는 것(실측 오류·예외·
     * 관문 제외)이 건수에 섞이면 "다 재고 아무것도 안 바뀐 밤"과 "하나도 못 잰 밤"이 같은 0 이 된다. 표본 항목은
     * 실측({@code measured}), 실측 없이 넘김({@code skipped}), 관문에서 그 자리 전이 중 정확히 하나에 든다.</p>
     *
     * <p>{@code refused} 는 그 자리 전이 중 Guard Rule 거절이다. 재검증에서는 SAFE 를 떠나므로 강등 건수에도 들고,
     * 승격에서는 재지 않은 후보라 승격 건수에 들지 않는다.</p>
     */
    public record StageOutcome(int count, int measured, int skipped, int refused, boolean stopped, String haltReason) {
        public StageOutcome(int count, boolean stopped) {
            this(count, stopped, null);
        }

        public StageOutcome(int count, boolean stopped, String haltReason) {
            this(count, 0, 0, 0, stopped, haltReason);
        }
    }


    /**
     * 저장된 pool 문장을 실행 관문에 태운다 — <b>재실행도 실행이다</b>. 주입 시점에 이미 판정했어도
     * 다시 거는 이유는 주입을 안 거치고 들어온 문장(게이트가 CANDIDATE 로 세운 뒤 승격된 것,
     * 그리고 판정이 생기기 전에 들어온 옛 행)이 섞여 있기 때문이다.
     *
     * <p><b>막힌 이유에 따라 처분이 갈린다.</b> 문장이 거부됐으면 SAFE 에 있어선 안 될 것이 있었다는
     * 뜻이라 그 자리에서 내린다 — 건너뛰기만 하면 그 항목은 실측에서만 빠지고 게이트는 계속 안전하다고
     * 대답한다. 반면 판정 자체가 실패했으면(분석기 장애) 문장 탓이 아니라 강등하지 않는다 — 그랬다간
     * 분석기가 흔들린 밤 하나가 pool 을 통째로 깎는다.
     *
     * <p>CANDIDATE 는 관문 거부로는 내릴 것이 없다. 아직 신뢰받는 상태가 아니라 승격이 일어나지 않는
     * 것으로 족하다. 켜진 Guard Rule 이 거절하면 SAFE 든 CANDIDATE 든 REFUSED 로 옮긴다 — 승격만 막으면 BLOCKED 도 SAFE 도 아닌
     * 채로 다음 밤마다 다시 집힌다.</p>
     */
    private Gated gate(DbSource conn, QueryGuardSql row, String sql, String operator) {
        try {
            ExecutableSql executable = physicalSqlGateway.unshaped(sql, conn,
                    "야간 pool 실측 — 재는 것은 실행 시간이고 행은 어디로도 가지 않는다. "
                            + "전개를 태우면 재는 대상 자체가 바뀐다.", operator);
            // 켜진 Guard Rule 이 거절하면 안전 기준점도 승격 후보도 아니다 — 느려서가 아니니 timeout 이 아니라 규칙 위반으로 남기고
            // 재지 않는다. 규칙이 풀리면 다음 라이브 실측이 다시 가른다.
            String refusal = lifecycle.ruleRefusal(conn, sql);
            if (refusal != null) {
                log.warn("Guard Rule 거절로 pool 에서 뺌 connId={} sqlId={} state={}",
                        conn.getId(), row.getId(), row.getState());
                lifecycle.refuseOnRuleViolation(row, refusal, false);
                return new Gated(null, true, true);
            }
            return new Gated(executable, false, false);
        } catch (PhysicalSqlGateway.Rejected e) {
            if (e.blamesTheStatement() && row.getState() == QueryGuardSqlState.SAFE) {
                log.warn("안전 풀에서 강등 (실행 관문 거부) connId={} sqlId={}: {}",
                        conn.getId(), row.getId(), e.rejectReason());
                lifecycle.demoteOnGateRejection(row, e.rejectReason(), false);
                return new Gated(null, true, false);
            }
            log.warn("야간 실측 제외 (Undecidable) connId={} sqlId={}: {}",
                    conn.getId(), row.getId(), e.rejectReason());
            return new Gated(null, false, false);
        } catch (RuntimeException e) {
            log.warn("야간 실측 제외 (관문 오류) connId={} sqlId={}: {}",
                    conn.getId(), row.getId(), e.toString());
            return new Gated(null, false, false);
        }
    }

    /**
     * 담당자가 없거나 무효한 연결은 <b>실측을 돌리지 않는다</b> — 다른 신원으로 우회하지 않는다.
     *
     * <p>그 연결만 사유({@code haltReason})와 함께 접는다. 표본은 건드리지 않아 담당자가 다시 서면 다음
     * 밤이 같은 표본을 집고, 아무 일도 안 한 밤은 지표의 사유로 알아본다.
     *
     * <p>판정은 단계 시작에 한 번이 아니라 <b>항목마다</b> 다시 한다 — 표본 한 바퀴가 한 시간 가까이 돌 수 있어,
     * 그 사이 담당자가 무효가 되거나 바뀌어도 단계 시작의 판정은 그것을 모른다. 실행 주체 전환이 꺼진 연결은 연결
     * 계정으로 나가므로 실행기 쪽에서는 아무도 다시 묻지 않는다.
     */
    private StageOutcome haltWithoutOperator(DbSource conn, String stage, String reason,
                                             int count, int measured, int skipped, int refused) {
        log.warn("[Query Guard] {} 중단 — 담당자 없음 connId={}: {}", stage, conn.getId(), reason);
        return new StageOutcome(count, measured, skipped, refused, false, reason);
    }

    /**
     * 담당자로 session 을 바꾸지 못한 연결도, 단계 도중 비활성이 된 연결도 <b>실측을 돌리지 않는다</b> — 연결
     * 계정으로 우회하지 않는다. 처분은 담당자 없는 밤과 같다: 거부는 문장의 성적이 아니라 연결의 상태라 다음
     * 항목도 같은 이유로 거부되므로 그 연결의 남은 항목을 접고, 사유를 {@code haltReason} 으로 올려 지표에서 알아보게 한다.
     */
    private StageOutcome haltAsRefused(DbSource conn, String stage, String reason,
                                       int count, int measured, int skipped, int refused) {
        log.warn("[Query Guard] {} 중단 — 실행 거부 connId={}: {}", stage, conn.getId(), reason);
        return new StageOutcome(count, measured, skipped, refused, false, reason);
    }

    /** 관문 결과 — 통과한 문장(없으면 null), 그 자리에서 pool 을 옮겼는가, 그 옮김이 Guard Rule 거절인가. */
    private record Gated(ExecutableSql executable, boolean demoted, boolean ruleRefused) {}

    /** 창 도달(호출자 소관)이거나 운영자가 이 DbSource 의 실측을 취소했으면 멈춘다. */
    private boolean shouldStop(DbSource conn, QueryGuardExecuteService.ExecuteScope scope, BooleanSupplier stop) {
        if (scope.isCancelled()) {
            log.info("[Query Guard] 운영자 취소로 실측 중단 connId={}", conn.getId());
            return true;
        }
        if (stop != null && stop.getAsBoolean()) {
            log.info("[Query Guard] 야간 창 도달로 실측 중단 connId={}", conn.getId());
            return true;
        }
        return false;
    }

    /**
     * 튜닝 하네스 — <b>아직 아무것도 하지 않는다</b>. BLOCKED 적체를 로그로만 남기고 0 을 돌려준다.
     * 실제 해소는 운영자의 직접 등록이다.
     *
     * <p>종전에는 {@code tuning_attempt} trace 테이블과 등가 판정 seam 을 미리 갖춰 뒀으나
     * 걷어냈다 — 그 형상은 "SQL 을 재작성해 실행하고 등가를 이분법으로 판정한다"는
     * <b>설계 하나를 굳힌 것</b>이라, 튜닝 방식이 정해지기 전에는 맞을 확률보다 틀릴 확률이 크다.
     * 방식이 정해지면 그때 그 방식에 맞는 기록 형상을 만든다. 이 메서드가 그 진입점이다.</p>
     */
    public int tuneBlockedForConnection(DbSource conn) {
        long pending = lifecycle.countByState(conn.getId(), QueryGuardSqlState.BLOCKED);
        if (pending > 0) {
            log.info("[Query Guard] tune_blocked connId={} pending={} — 튜닝 에이전트 미구현, 운영자 직접 등록 대기",
                    conn.getId(), pending);
        }
        return 0;
    }

    /**
     * safe pool 재동기 — 그 DbSource 의 기준점 집합을 현재 SAFE 전량으로 모델에 다시 넘긴다.
     * 등록·승격·강등이 이미 커밋 후 재동기하므로 belt-and-suspenders + 재기동 후 warmup 성격.
     *
     * <p>야간 {@code resync_pool} 단계가 부르지만 <b>학습이 아니다</b> — 판정측(wlknn)은 넘겨받은
     * 실측 이력(SAFE 와 느린 실측 근거)에서 가장 가까운 쪽을 읽을 뿐이라 학습할 파라미터가 없고,
     * 하는 일은 그 집합을 다시 넘기는 것뿐이다.</p>
     */
    public void resyncSimilarityPool(DbSource conn) {
        poolResync.publishAndResyncSafePool(conn.getId());
    }
}
