package com.daquv.quvi.service.queryguard;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.repository.QueryGuardConnectionSettingRepository;
import com.daquv.quvi.entity.QueryGuardConnectionSetting;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Optional;

/**
 * Query Guard 설정 fallback 진입점.
 *
 * <p>각 Query Guard 설정값(시간 윈도우/timeout/gate-mode/max-per-entry 등)을 결정할 때
 * {@code quvi_yaja_connection_setting} 의 <b>DbSource 별 설정</b>을 먼저 보고, 비어있거나 파싱 실패면
 * application.yml 의 <b>공통 기본값</b>을 쓴다. consumer 는 @Value 직접 들지 않고
 * 이 resolver 하나만 주입해서 사용한다.</p>
 *
 * <p>야간 창은 공통 설정 하나뿐(DbSource 별 오버라이드 없음)이고 {@code end > start} 여야 한다 — 어기면
 * 다른 창으로 대신 돌리지 않고 창을 비운다(야간 cycle 이 서지 않는다).</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardSettingsResolver {

    /** KST 야간 창 {@code [start, end)} — 자정을 넘지 않는다. */
    public record NightlyWindow(LocalTime start, LocalTime end) {
        public long lengthMs() {
            return Duration.between(start, end).toMillis();
        }
    }

    private final NightlyWindow nightlyWindow;
    private final int globalExecuteTimeoutMs;
    private final double globalSimilarityBlockThreshold;
    private final int globalMinSafePoolSize;
    private final int globalResponseTopK;
    private final int globalSafetyTtlDays;
    private final int globalNightlyPoolBatchSize;
    private final int globalEventRetentionDays;
    private final QueryGuardGateService.FederationGateMode federationGateMode;

    private final QueryGuardConnectionSettingRepository settingRepository;

    public QueryGuardSettingsResolver(
            QueryGuardConnectionSettingRepository settingRepository,
            @Value("${quvi.query-guard.start-time:02:00}") String globalStartTimeProp,
            @Value("${quvi.query-guard.end-time:06:00}") String globalEndTimeProp,
            @Value("${quvi.query-guard.execute.timeout-ms:30000}") int globalExecuteTimeoutMs,
            @Value("${quvi.query-guard.similarity.block-threshold:0.5}") double globalSimilarityBlockThreshold,
            @Value("${quvi.query-guard.similarity.min-safe-pool-size:20}") int globalMinSafePoolSize,
            @Value("${quvi.query-guard.similarity.response-top-k:3}") int globalResponseTopK,
            @Value("${quvi.query-guard.pool.safety-ttl-days:30}") int globalSafetyTtlDays,
            @Value("${quvi.query-guard.pool.nightly-batch-size:100}") int globalNightlyPoolBatchSize,
            @Value("${quvi.query-guard.pool.event-retention-days:30}") int globalEventRetentionDays,
            @Value("${quvi.query-guard.federation-gate-mode:observe}") String federationGateModeProp) {
        this.settingRepository = settingRepository;
        this.nightlyWindow = parseNightlyWindow(globalStartTimeProp, globalEndTimeProp);
        this.globalExecuteTimeoutMs = globalExecuteTimeoutMs;
        this.globalSimilarityBlockThreshold = globalSimilarityBlockThreshold;
        this.globalMinSafePoolSize = Math.max(globalMinSafePoolSize, 0);
        this.globalResponseTopK = globalResponseTopK > 0 ? globalResponseTopK : 3;
        this.globalSafetyTtlDays = globalSafetyTtlDays > 0 ? globalSafetyTtlDays : 30;
        this.globalNightlyPoolBatchSize = globalNightlyPoolBatchSize > 0 ? globalNightlyPoolBatchSize : 100;
        this.globalEventRetentionDays = globalEventRetentionDays > 0 ? globalEventRetentionDays : 30;
        this.federationGateMode = parseFederationGateMode(federationGateModeProp);
    }

    // 잘못된 창을 02:00~06:00 같은 기본 창으로 바꿔 돌리지 않는다 — 운영자가 고른 시각이 아닌 때에 고객 DB 로
    // 실측을 보내게 된다. 창을 비워 야간 cycle 이 돌지 않게 하고, 그 사실은 기동 시 한 번 error 로 남긴다.
    private static NightlyWindow parseNightlyWindow(String startProp, String endProp) {
        LocalTime start;
        LocalTime end;
        try {
            start = LocalTime.parse(startProp == null ? "" : startProp.trim());
            end = LocalTime.parse(endProp == null ? "" : endProp.trim());
        } catch (DateTimeParseException e) {
            log.error("[Query Guard] 야간 cycle 비활성 — start-time/end-time 형식이 HH:MM 이 아니다. start={} end={}",
                    startProp, endProp);
            return null;
        }
        if (!end.isAfter(start)) {
            log.error("[Query Guard] 야간 cycle 비활성 — end-time 이 start-time 보다 늦어야 한다(자정을 넘는 창 미지원). "
                    + "start={} end={}", startProp, endProp);
            return null;
        }
        return new NightlyWindow(start, end);
    }

    /** 오타·미지값(옛 {@code off} 포함)은 관측으로 떨어뜨린다 — 설정 실수가 차단으로 번지면 안 되고, 판정 없이 나가서도 안 된다. */
    private static QueryGuardGateService.FederationGateMode parseFederationGateMode(String raw) {
        if (raw == null) return QueryGuardGateService.FederationGateMode.OBSERVE;
        try {
            return QueryGuardGateService.FederationGateMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            log.warn("[Query Guard] quvi.query-guard.federation-gate-mode='{}' 는 알 수 없는 값(observe·block 만 있다) — OBSERVE 로 진행", raw);
            return QueryGuardGateService.FederationGateMode.OBSERVE;
        }
    }


    // ── DbSource 별 설정 조회 ────────────────────────────────────────────────────────

    /**
     * 이 DbSource 의 DbSource 별 설정 행. 없으면 null(= 전 항목 공통 기본값).
     *
     * <p>호출마다 PK 조회를 한다 — 게이트는 한 판정에서 사용 여부·대안 개수·실행 임계·차단 임계(차단하려는 순간에는
     * 최소 건수까지)를 각각 물으므로 조회 4–5회다. ⛔ 한 메서드 안에서 이 행을 두 번 이상 읽지 말 것 — 지역
     * 변수로 한 번 받는다(그러지 않으면 판정 하나의 조회가 이 예산의 몇 배가 된다). 캐시를 두지 않는 이유:
     * 같은 판정이 이미 유사도 검색과 판정 행 INSERT 를 하고 있어 quvi 자기 DB 의 PK 조회 몇 회는 그 옆에서
     * 잡음이고, 반대로
     * 캐시를 두면 무효화 시점을 잘못 잡았을 때 <b>운영자가 바꾼 차단 기준이 반영되지 않는</b>
     * 조용한 오류가 생긴다. 측정되지 않은 이득과 실재하는 위험을 바꾸지 않는다.</p>
     */
    private QueryGuardConnectionSetting ov(DbSource conn) {
        return conn == null ? null : ov(conn.getId());
    }

    private QueryGuardConnectionSetting ov(Long dbConnectionId) {
        if (dbConnectionId == null) return null;
        return settingRepository.findById(dbConnectionId).orElse(null);
    }

    /** 설정이 잘못됐으면(형식 오류, {@code end ≤ start}) 비어 있다. */
    public Optional<NightlyWindow> nightlyWindow() {
        return Optional.ofNullable(nightlyWindow);
    }

    /** federation 추출 slice 의 게이트 단계 — 전역 하나(DbSource 별 오버라이드 없음). */
    public QueryGuardGateService.FederationGateMode federationGateMode() {
        return federationGateMode;
    }

    /**
     * 야간 cycle 의 pool stage(재검증·candidate 승격·튜닝)가 한 DbSource 당 처리할 표본 상한 — spec
     * "야간 예산 내 표본"(재검증/candidate 정책 [Open q]). 전량이 아니라 유한-창 예산 내 배치.
     */
    public int nightlyPoolBatchSize() {
        return globalNightlyPoolBatchSize;
    }

    /**
     * safe pool 유사도 차단 임계 — 판정 행({@code applied_threshold})에 기록되고 화면에 보이는 값이다.
     * ⛔ 게이트는 점수에 이 임계를 걸어 차단하지 않는다 — 차단은 권고 판정이 정한다. 기본값(0.5)은
     * 보수적으로 잡은 초기값이며, 점수 눈금이 바뀌면 <i>값</i>만 recalibrate 한다(로직 불변).
     *
     * <p>DbSource 별 설정({@code similarity_block_threshold})가 우선이다 — pool 이 DbSource 단위인데
     * 임계가 전역이면 근거가 맞지 않는다(점수 스케일이 그 DbSource pool 의 크기·다양성에 의존).
     * ⚠️ 그 대가로 점수 눈금이 바뀔 때 recalibrate 대상이 1개에서 N개로 늘어난다.</p>
     */
    public double similarityBlockThreshold(DbSource conn) {
        QueryGuardConnectionSetting o = ov(conn);
        return o != null && o.getSimilarityBlockThreshold() != null
                ? o.getSimilarityBlockThreshold() : globalSimilarityBlockThreshold;
    }

    /** 공통 기본값 — DbSource 맥락 없이 기본값만 필요할 때(운영 UI placeholder 등). */
    public double similarityBlockThreshold() {
        return globalSimilarityBlockThreshold;
    }

    /**
     * <b>유효값</b>을 id 만으로 조회 — 게이트와 같은 답을 준다. 설정 조회에 필요한 것은 DbSource id 뿐이라
     * {@link DbSource} 엔티티를 따로 로드하지 않는다(컨트롤러가 repository 를 직접 잡을 이유가 없다).
     * "이 DbSource 의 실효 기준"을 보여주는 자리는 무인자 오버로드가 아니라 이쪽을 써야 한다.
     */
    public double similarityBlockThresholdFor(Long dbConnectionId) {
        QueryGuardConnectionSetting o = ov(dbConnectionId);
        return o != null && o.getSimilarityBlockThreshold() != null
                ? o.getSimilarityBlockThreshold() : globalSimilarityBlockThreshold;
    }

    /**
     * 게이트 <b>차단 시작 최소 건수</b> — 그 DbSource 의 안전 SQL 이 이 수에 못 미치면 게이트는 BLOCK 하지 않고
     * 전부 PASS 한다. "무판정 ≠ fail-closed": 기준점이 빈약하면 유사도 점수가 낮게 나오는 것이 <i>위험의
     * 증거가 아니라 근거 부족의 증거</i>이므로, cold-start 에서 전면 차단으로 번지는 것을 막는다.
     *
     * <p>0 이면 최소 건수 확인 비활성(이웃이 하나라도 있으면 즉시 판정). DbSource 별 설정
     * ({@code min_safe_pool_size}) 우선.</p>
     */
    public int minSafePoolSize(DbSource conn) {
        QueryGuardConnectionSetting o = ov(conn);
        return o != null && o.getMinSafePoolSize() != null && o.getMinSafePoolSize() >= 0
                ? o.getMinSafePoolSize() : globalMinSafePoolSize;
    }

    /** 공통 기본값 — DbSource 맥락 없이 기본값만 필요할 때(운영 UI placeholder 등). */
    public int minSafePoolSize() {
        return globalMinSafePoolSize;
    }

    /** 유효값을 id 만으로 — {@link #similarityBlockThresholdFor} 와 같은 이유. */
    public int minSafePoolSizeFor(Long dbConnectionId) {
        QueryGuardConnectionSetting o = ov(dbConnectionId);
        return o != null && o.getMinSafePoolSize() != null && o.getMinSafePoolSize() >= 0
                ? o.getMinSafePoolSize() : globalMinSafePoolSize;
    }

    /**
     * BLOCK 시 tool 응답에 실을 최근접 안전 대안 개수. <b>판정이 아니라 응답 노브</b>다 —
     * 게이트는 top-1 만 보고 판정하므로 k 는 verdict 에 영향이 없고, 비용은 에이전트 컨텍스트
     * 토큰이다. DbSource 별 설정({@code response_top_k}) 우선.
     */
    public int responseTopK(DbSource conn) {
        QueryGuardConnectionSetting o = ov(conn);
        return o != null && o.getResponseTopK() != null && o.getResponseTopK() > 0
                ? o.getResponseTopK() : globalResponseTopK;
    }

    /**
     * 검증 유효기간 일수 — 이보다 오래 재검증되지 않은 safe 항목은 "재검증 필요"로 표시된다.
     * 운영 UI 의 "재검증 N일 초과" 집계 기준. 제외 자체는 야간 재검증 실측이 판단한다.
     */
    public int safetyTtlDays() {
        return globalSafetyTtlDays;
    }

    /**
     * 사건(판정·실행 관측) 보존 일수 — 야간 {@code purge} 단계의 컷오프.
     *
     * <p>지우는 이유가 용량 절감이 아니다: 안전은 (SQL, 데이터 상태)의 함수이고 데이터는 자라므로
     * <b>오래된 관측은 지금의 안전을 말해주지 않는다</b>. 이 값이 <b>컷오프일 뿐 삭제 조건 전부가
     * 아니라는 것</b>(최신 1건 보존·state_change 제외)은
     * {@code QueryGuardSqlLifecycleService.purgeExpiredEvents} 가 소유한다.
     */
    public int eventRetentionDays() {
        return globalEventRetentionDays;
    }

    /**
     * conn 의 Query Guard 사이클 포함 여부. 권위는 {@link QueryGuardConnectionSetting#getEnabled()}
     * ({@code quvi_yaja_connection_setting.enabled}) 이고, 행이 없거나 미설정(null)이면 기본 "제외"(false) —
     * DbSource 별 설정에서 명시적으로 켜야만 Query Guard 사이클에 참여한다. (yml
     * {@code quvi.query-guard.enabled} 는 scheduler 전역 가동 게이트로 별개 의미.)
     */
    public boolean enabledFor(DbSource conn) {
        QueryGuardConnectionSetting o = ov(conn);
        return o != null && Boolean.TRUE.equals(o.getEnabled());
    }

    /** 실측 실행 하드 캡(ms) — DbSource 별 오버라이드가 있으면 그 값, 없으면 공통 기본값. */
    public int executeTimeoutMsFor(DbSource conn) {
        QueryGuardConnectionSetting o = ov(conn);
        return o != null && o.getExecuteTimeoutMs() != null && o.getExecuteTimeoutMs() > 0
                ? o.getExecuteTimeoutMs() : globalExecuteTimeoutMs;
    }

    /**
     * 공통 기본값 execute timeout (ms) — DbSource 별 오버라이드가 없을 때의 비교 기준.
     * {@code orElseGet(settingsResolver::globalExecuteTimeoutMs)} 로 쓰인다.
     */
    public int globalExecuteTimeoutMs() {
        return globalExecuteTimeoutMs;
    }

    /**
     * ms → JDBC {@code setQueryTimeout(int seconds)} 호출용 ceil 변환.
     * JDBC 표준이 초 단위만 받아 cutoff 정밀도는 second 해상도. 1ms 라도 있으면 1초로 올림.
     * 0/음수 보호로 최소 1 보장 (setQueryTimeout(0) 은 "무제한" 의미).
     */
    public static int toSqlSeconds(long ms) {
        return (int) Math.max(1L, (ms + 999L) / 1000L);
    }

}
