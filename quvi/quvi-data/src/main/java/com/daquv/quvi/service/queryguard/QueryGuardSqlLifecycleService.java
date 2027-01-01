package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.repository.QueryGuardStateChangeRepository;
import com.daquv.quvi.repository.QueryGuardVerdictRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolEntry;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolSource;
import com.daquv.quvi.sqlast.Token;
import com.daquv.quvi.sqlast.TokenType;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.entity.QueryGuardAddedVia;
import com.daquv.quvi.entity.QueryGuardExecution;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.entity.QueryGuardStateChange;
import com.daquv.quvi.entity.QueryGuardStateChangeReason;
import com.daquv.quvi.entity.QueryGuardVerdict;
import com.daquv.quvi.util.Hashes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Query Guard SQL 생명주기 façade — 게이트와 야간 cycle 이 공유한다.
 *
 * <p><b>전이는 행 이동이 아니라 상태 변경이다.</b> {@link QueryGuardSql} 행은 그대로 두고 {@code state} 만
 * 바꾸며, 무슨 일이 있었는지는 {@link QueryGuardStateChange}·{@link QueryGuardExecution}·{@link QueryGuardVerdict} 에
 * append 된다. ⛔ 상태별 테이블로 쪼개 DELETE+INSERT 로 옮기지 말 것 — 같은 SQL 의 정체성이 끊겨
 * 이력이 사라진다.</p>
 *
 * <p><b>파생값은 컬럼으로 들지 않는다</b>(사실/파생 원칙):
 * "최근 검증 시각"은 야간 실행 관측의 max, "차단 횟수"는 BLOCK 판정의 count, "라이브 소요"는
 * 최신 LIVE 관측이다. ⛔ 컬럼에 박아 덮어쓰지 말 것 — candidate 의 관측 횟수가 사라지고 강등 시
 * 검증 이력이 함께 지워진다.</p>
 *
 * <p><b>비대칭 불변</b>: 차단은 유사도만으로 하되, SAFE 진입은 실측만으로 한다 —
 * {@link #promoteToSafe} 는 야간 실측 관측을 인자로 요구하고, 유사도 점수로는 어떤 SQL 도 SAFE 가
 * 되지 않는다. 유일한 예외가 <b>운영자의 직접 선언</b>이고 그것은 양방향으로 열려 있다: 실측 없이
 * "빠르다"({@link #injectSafe})와 실측 없이 "느리다"({@link #demoteSafe}). 어느 쪽이든 지어낸 관측을
 * 남기지 않고 {@code added_via}·전이 사유에 사실로 남으며, 판정측에 실을 값은 거기서 파생한다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardSqlLifecycleService implements SafePoolSource {

    /** text_store field name — 물리 SQL 본문. 상태와 무관하게 한 곳에 한 번만. */
    public static final String FIELD_SQL = "sql_text";
    /**
     * text_store field name — 최근접 안전 SQL 로 다른 요청자에게 보일 본문(셰이핑 전). 게이트가 행을 처음 만들 때 남긴다. 없는 행은
     * 운영자가 직접 등록한 것만 {@link #FIELD_SQL} 을 보인다 — 그 밖은 그 글자가 셰이핑본인지 알 수 없다.
     */
    public static final String FIELD_SHOWN_SQL = "shown_sql";

    /** 판정 문자열 — {@link QueryGuardVerdict#getVerdict()}. */
    public static final String VERDICT_PASS = "PASS";
    public static final String VERDICT_BLOCK = "BLOCK";
    public static final String VERDICT_PASS_IMMATURE = "PASS_IMMATURE";
    public static final String VERDICT_PASS_NO_BASELINE = "PASS_NO_BASELINE";
    /** 켜진 Guard Rule 이 거절했다 — 유사도로 막은 {@link #VERDICT_BLOCK} 과 갈라 센다. 점수·임계·모델은 비어 있다. */
    public static final String VERDICT_RULE_BLOCK = "RULE_BLOCK";

    private final QueryGuardSqlRepository sqlRepository;
    private final QueryGuardVerdictRepository verdictRepository;
    private final QueryGuardExecutionRepository executionRepository;
    private final QueryGuardStateChangeRepository stateChangeRepository;
    private final TextStoreService textStoreService;
    private final QueryGuardSafePoolResyncService poolResync;
    private final QueryGuardSettingsResolver settingsResolver;
    private final DbSourceRepository dbConnectionRepository;
    private final QueryGuardSafePoolSyncTracker safePoolSyncTracker;
    private final QueryGuardPoolGenerationService poolGeneration;
    private final QueryGuardSqlRowCreator rowCreator;
    private final PhysicalSqlGateway physicalSqlGateway;
    private final QueryGuardMeasurementOperator measurementOperator;
    private final PlatformTransactionManager transactionManager;
    // null 이면 Guard Rule 을 보지 않는다 — 규칙 저장소 없이 만든 시험 인스턴스의 자리다.
    private QueryGuardRuleService guardRules;

    @Autowired(required = false)
    void setGuardRules(QueryGuardRuleService guardRules) {
        this.guardRules = guardRules;
    }


    /**
     * 물리 SQL 의 정확-일치 해시(sha256 hex 64). <b>리터럴·대소문자 보존</b> — 리터럴·인용 식별자 밖의
     * 공백만 정규화해 표기 차이의 과분할은 막되, 리터럴이 다르면 다른 SQL 로 본다(스캔량이 자릿수로 갈림).
     *
     * <p>{@code dialect} 는 그 pool 의 DbSource 의 {@link DbSource#resolveDialect()} 다 — 리터럴 경계가
     * 방언마다 갈리므로(백틱·백슬래시 이스케이프), 한 DbSource 의 모든 호출자가 같은 값을 넘겨야 같은 SQL 이
     * 같은 행에 모인다. null 이거나 읽을 수 없는 SQL 이면 앞뒤 공백만 걷는다.</p>
     */
    public static String sqlHash(String physicalSql, String dialect) {
        return Hashes.sha256Hex(identityText(physicalSql, dialect));
    }

    private static String identityText(String physicalSql, String dialect) {
        if (physicalSql == null) return "";
        if (dialect == null || !Dialect.supports(dialect)) return physicalSql.trim();
        List<Token> tokens;
        try {
            tokens = Dialect.of(dialect).tokenizer(physicalSql).tokenize();
        } catch (RuntimeException e) {
            // 리터럴 경계를 모르면 공백을 접지 않는다 — 과분할은 행이 하나 늘 뿐이지만, 병합은 실행되지 않은
            // SQL 에 관측을 붙이고 야간 실측이 다른 SQL 을 돌린다.
            return physicalSql.trim();
        }
        StringBuilder out = new StringBuilder(physicalSql.length());
        int at = 0;
        for (Token token : tokens) {
            if (token.type() != TokenType.STRING && token.type() != TokenType.QUOTED_IDENTIFIER) continue;
            out.append(collapseWhitespace(physicalSql.substring(at, token.start())))
                    .append(physicalSql, token.start(), token.end());
            at = token.end();
        }
        return out.append(collapseWhitespace(physicalSql.substring(at))).toString().trim();
    }

    private static String collapseWhitespace(String outsideLiterals) {
        return outsideLiterals.replaceAll("\\s+", " ");
    }

    // ── 조회 ──────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public long countByState(long dbConnectionId, QueryGuardSqlState state) {
        return sqlRepository.countByDbConnectionIdAndState(dbConnectionId, state);
    }

    // 게이트가 실측을 이을 행을 읽는다 — 부르는 쪽 transaction 의 영속 문맥에 넣지 않는다: 넣으면 transition 이 그 행을 바꿔
    // 바깥 transaction 이 commit 때 같은 행을 다시 쓴다.
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public QueryGuardSql findById(long sqlId) {
        return sqlRepository.findById(sqlId).orElse(null);
    }

    /** 그 SQL 들이 속한 DbSource 들 — 없는 id 는 건너뛴다. */
    @Transactional(readOnly = true)
    public Set<Long> dbConnectionIdsOf(List<Long> sqlIds) {
        Set<Long> connIds = new LinkedHashSet<>();
        for (List<Long> batch : chunked(sqlIds)) {
            for (QueryGuardSql row : sqlRepository.findAllById(batch)) connIds.add(row.getDbConnectionId());
        }
        return connIds;
    }

    /**
     * 이 DB Source 가 아닌 다른 DB Source 의 풀 행인 id. 없는 id 는 담지 않는다 — 지워진 행은 호출자가
     * 이미 "본문 없음"으로 건너뛴다.
     */
    @Transactional(readOnly = true)
    public List<Long> idsOfOtherConnections(long dbConnectionId, List<Long> sqlIds) {
        if (sqlIds == null || sqlIds.isEmpty()) return List.of();
        List<Long> other = new ArrayList<>();
        for (List<Long> batch : chunked(sqlIds)) {
            for (QueryGuardSql row : sqlRepository.findAllById(batch)) {
                if (!Long.valueOf(dbConnectionId).equals(row.getDbConnectionId())) other.add(row.getId());
            }
        }
        return other;
    }

    @Transactional(readOnly = true)
    public String readSql(long sqlId) {
        return textStoreService.read(TextStoreEntityType.YAJA_SQL, String.valueOf(sqlId), FIELD_SQL);
    }

    /** 자기 transaction 에서 돈다 — 이유는 {@link #transition} 과 같다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordShownSql(long sqlId, String shownSql) {
        textStoreService.write(TextStoreEntityType.YAJA_SQL, String.valueOf(sqlId), FIELD_SHOWN_SQL, shownSql);
    }

    /**
     * 이웃의 본문을 {@link #FIELD_SHOWN_SQL} 로 바꾼 목록. 보일 본문이 없는 이웃은 빠진다. 순서는 그대로다. 자기 transaction 에서
     * 돈다 — 이유는 {@link #transition} 과 같다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public List<Neighbor> shownNeighbors(List<Neighbor> neighbors) {
        if (neighbors == null || neighbors.isEmpty()) return List.of();
        Map<String, String> shown = textStoreService.readBatch(TextStoreEntityType.YAJA_SQL,
                neighbors.stream().map(n -> String.valueOf(n.sqlId())).toList(), FIELD_SHOWN_SQL);
        List<Long> unmarked = neighbors.stream().map(Neighbor::sqlId)
                .filter(id -> shown.get(String.valueOf(id)) == null).toList();
        Set<Long> injected = new LinkedHashSet<>();
        if (!unmarked.isEmpty()) {
            for (QueryGuardSql row : sqlRepository.findAllById(unmarked)) {
                if (row.getAddedVia() == QueryGuardAddedVia.HUMAN_INJECTION) injected.add(row.getId());
            }
        }
        List<Neighbor> out = new ArrayList<>(neighbors.size());
        for (Neighbor n : neighbors) {
            String text = shown.get(String.valueOf(n.sqlId()));
            if (text != null && !text.isBlank()) {
                out.add(new Neighbor(n.sqlId(), text, n.score()));
            } else if (injected.contains(n.sqlId())) {
                out.add(n);
            }
        }
        return out;
    }

    /**
     * 재동기 입력 — 그 DbSource 의 판정 <b>이력</b>: SAFE 전량 + 느린 증거인 BLOCKED 행. 이름의 "safe" 는
     * seam({@code replaceSafePool}) 과 맞춘 것이고 실리는 것은 빠른 기준점과 느린 증거 둘 다다 —
     * 판정측(wlknn)은 상태를 모르고 {@code last_measured} 만 본다.
     *
     * <p><b>BLOCKED 가 느린 증거가 되는 길은 둘</b>이다: timeout 실측이 붙었거나, <b>운영자가 직접
     * 강등했거나</b>. 후자는 실측 없이 실린다 — 운영자가 직접 등록({@link #injectSafe})으로 실측 없이
     * "빠르다"고 선언할 수 있는 것과 같은 권한의 반대 방향이다. timeout 을 확신하고 내린 SQL 을 다시
     * 재라고 요구하면 그 확신을 확인하려고 고객 DB 에 그 무거운 쿼리를 한 번 더 던지게 된다.</p>
     *
     * <p>선언에는 실측이 없으므로 소요를 <b>적재 시점에 캡으로 파생</b>해 싣는다(저장하지 않는다).
     * ⛔ 이것을 {@code quvi_yaja_execution} 행으로 만들지 말 것 — 그 테이블은 "실제로 실행한 관측"이고,
     * 지어낸 행은 상세 화면에 실행한 적 없는 실측으로 뜨며 purge 의 "출처별 최신 1건 보존"에 걸려
     * 영구히 남는다. 사실은 전이 이력에 있고 여기서 파생한다.</p>
     *
     * <p>둘이 겹치면: <b>timeout 실측이 있으면 그 값</b>을 싣는다(선언보다 구체적이다). 빠른 실측이
     * 있는데도 내렸다면 <b>선언이 실린다</b> — 그 강등이 더 나중의 판단이고, 그렇지 않으면 한 번 빠르게
     * 측정된 적 있는 SQL 은 영영 내릴 수 없다.</p>
     *
     * <p>보조 신호를 실으려면 게이트가 질의에도 같은 신호를 싣는지 먼저 맞춰야 한다: 한쪽에만
     * 실리면 겹치지 않는 성분이 항목 쪽 노름만 키워 top score 가 일제히 내려가고, 임계는 그대로라
     * 차단률만 오른다(조용히 일어난다).</p>
     */
    @Override
    @Transactional(readOnly = true)
    public List<SafePoolEntry> loadSafeEntries(long dbConnectionId) {
        List<QueryGuardSql> rows = new ArrayList<>(
                sqlRepository.findByDbConnectionIdAndState(dbConnectionId, QueryGuardSqlState.SAFE));
        List<QueryGuardSql> blocked = sqlRepository.findByDbConnectionIdAndState(dbConnectionId, QueryGuardSqlState.BLOCKED);
        rows.addAll(blocked);
        if (rows.isEmpty()) return List.of();

        // 행별 최신 실측 — 출처(LIVE/NIGHTLY/TRIAL) 무관 가장 최근 1건. Bench 적재(QueryGuardSimilarityBenchService)와
        // 같은 규칙이라 Bench 가 본 판정이 라이브 판정이다.
        Map<Long, QueryGuardExecution> latest = new LinkedHashMap<>();
        for (List<Long> batch : chunked(rows.stream().map(QueryGuardSql::getId).toList())) {
            for (QueryGuardExecution e : executionRepository.findLatestBySqlIdIn(batch)) {
                latest.putIfAbsent(e.getSqlId(), e);
            }
        }
        // 운영자 강등 여부는 BLOCKED 행에만 물으면 된다 — SAFE 는 실측 유무와 무관하게 전량 실린다.
        Set<Long> operatorDemoted = operatorDemotedIds(blocked);
        // 각 관측의 safe/timeout 은 지금 임계로 파생한다(isTimeout) — 운영자가 임계를 바꾸면 다음 판정이
        // 새 임계로 다시 적재한다(SafePoolStore#ensure). 측정 당시 저장된 라벨을 그대로 실으면 화면과 판정이 같은 관측을 다르게 읽는다.
        long capMs = executeCapMs(dbConnectionId);

        List<String> ids = rows.stream().map(r -> String.valueOf(r.getId())).toList();
        Map<String, String> sqlById = textStoreService.readBatch(TextStoreEntityType.YAJA_SQL, ids, FIELD_SQL);
        List<SafePoolEntry> entries = new ArrayList<>(rows.size());
        for (QueryGuardSql r : rows) {
            QueryGuardExecution ex = latest.get(r.getId());
            boolean timedOut = isTimeout(ex, capMs);
            boolean declaredSlow = operatorDemoted.contains(r.getId());
            // 느린 증거가 아닌 BLOCKED(유사도로만 막혔고 실측도 선언도 없음)는 싣지 않는다 —
            // 실측 없음 = FAST 로 읽혀 빠른 pool 만 희석한다.
            if (r.getState() == QueryGuardSqlState.BLOCKED && !timedOut && !declaredSlow) continue;
            String sql = sqlById.get(String.valueOf(r.getId()));
            if (sql == null || sql.isBlank()) continue;
            if (r.getState() == QueryGuardSqlState.BLOCKED && !timedOut) {
                entries.add(new SafePoolEntry(r.getId(), sql, capMs, true));
            } else if (ex == null) {
                entries.add(new SafePoolEntry(r.getId(), sql));
            } else {
                entries.add(new SafePoolEntry(r.getId(), sql, ex.getExecutionTimeMs(), timedOut));
            }
        }
        return entries;
    }

    /**
     * 이 BLOCKED 행들 중 <b>운영자가 직접 내린</b> 것 — 최신 전이 사유가 {@link QueryGuardStateChangeReason#HUMAN_DECLARE_SLOW}
     * 인 행이다. 사유 하나로 판정한다 — 상태가 BLOCKED 라는 사실은 여기 아무 역할도 없다.
     */
    private Set<Long> operatorDemotedIds(List<QueryGuardSql> blocked) {
        if (blocked.isEmpty()) return Set.of();
        Set<Long> seen = new LinkedHashSet<>();
        Set<Long> demoted = new LinkedHashSet<>();
        for (List<Long> batch : chunked(blocked.stream().map(QueryGuardSql::getId).toList())) {
            for (QueryGuardStateChange c : stateChangeRepository.findBySqlIdInOrderByChangedAtDesc(batch)) {
                if (!seen.add(c.getSqlId())) continue; // 행별 첫 등장 = 최신 전이
                if (c.getReason() == QueryGuardStateChangeReason.HUMAN_DECLARE_SLOW) demoted.add(c.getSqlId());
            }
        }
        return demoted;
    }

    /**
     * 실측이 없어도 <b>느린 증거</b>인 행들과 그때 실을 소요(ms) — {@code {cap, timed_out:true}} 의 cap 이다.
     * 지금은 운영자가 직접 내린 BLOCKED 행이 그 전부다.
     *
     * <p>Bench 하니스가 같은 값을 싣도록 규칙을 여기 한 곳에 둔다 — 갈라지면 하니스가 라이브와 다른 pool 을
     * 재면서 그 사실이 화면 어디에도 안 나온다.</p>
     */
    @Transactional(readOnly = true)
    public Map<Long, Long> declaredSlowMeasurement(long dbConnectionId, List<Long> sqlIds) {
        if (sqlIds == null || sqlIds.isEmpty()) return Map.of();
        List<QueryGuardSql> blocked = new ArrayList<>();
        for (List<Long> batch : chunked(sqlIds)) {
            for (QueryGuardSql row : sqlRepository.findAllById(batch)) {
                if (row.getState() == QueryGuardSqlState.BLOCKED) blocked.add(row);
            }
        }
        Set<Long> demoted = operatorDemotedIds(blocked);
        if (demoted.isEmpty()) return Map.of();
        long capMs = executeCapMs(dbConnectionId);
        Map<Long, Long> out = new LinkedHashMap<>();
        demoted.forEach(id -> out.put(id, capMs));
        return out;
    }

    /** 그 DbSource 의 실행 캡(ms) — conn-first, 없으면 전역. */
    @Override
    @Transactional(readOnly = true)
    public long executeCapMs(long dbConnectionId) {
        return dbConnectionRepository.findById(dbConnectionId)
                .map(settingsResolver::executeTimeoutMsFor)
                .orElseGet(settingsResolver::globalExecuteTimeoutMs);
    }

    // ── 전이 ──────────────────────────────────────────────────────────────

    /**
     * 이 SQL 을 알고 있는 행을 찾거나 만든다(get-or-create). 게이트가 판정할 때마다 호출되므로
     * 동시 삽입 경쟁이 실재한다 — 유니크 위반을 잡아 winner 를 재조회한다.
     *
     * <p>{@code created} 를 함께 돌려주는 이유: pool 의 단위가 <b>물리 SQL 정확-일치</b>라 같은 SQL 을
     * 다시 등록하면 아무 일도 일어나지 않는데, 그 사실을 호출자가 알 수 없으면 화면이 "N건 등록"이라고
     * 거짓 보고를 한다(운영자는 파일을 다시 올려도 건수가 안 늘어 "등록이 안 된다"고 읽는다).</p>
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Resolved findOrCreate(long dbConnectionId, String physicalSql, String hash,
                                 QueryGuardSqlState initialState, QueryGuardStateChangeReason reason) {
        Optional<QueryGuardSql> existing = sqlRepository.findByDbConnectionIdAndSqlHash(dbConnectionId, hash);
        if (existing.isPresent()) return new Resolved(existing.get(), false);
        try {
            return new Resolved(
                    rowCreator.create(dbConnectionId, physicalSql, hash, initialState, reason), true);
        } catch (DataIntegrityViolationException race) {
            // 경쟁에서 졌으면 만든 것이 아니다 — 이긴 쪽이 만들었다. 삽입은 별도 tx({@link QueryGuardSqlRowCreator})
            // 라 통째로 롤백됐고 이 tx 는 멀쩡하므로 재조회가 성립한다. ⛔ 삽입을 이 tx 안으로 되돌리지
            // 말 것 — 그러면 이 재조회가 rollback-only tx 위에서 돌아 커밋이 터진다.
            return new Resolved(sqlRepository.findByDbConnectionIdAndSqlHash(dbConnectionId, hash).orElseThrow(),
                    false);
        }
    }

    /** get-or-create 결과. {@code created=false} 면 이 SQL 을 이미 알고 있었다는 뜻. */
    public record Resolved(QueryGuardSql row, boolean created) {}

    /**
     * 상태를 바꾸고 그 사실을 이력에 남긴다. 같은 상태로의 전이는 이력을 남기지 않는다 —
     * 같은 SQL 이 반복 차단될 때마다 전이 행을 쌓으면 이력이 판정 로그의 중복이 된다
     * (반복 차단의 횟수는 판정 count 로 파생한다).
     *
     * <p>게이트만 부른다. 자기 transaction 에서 돈다 — 게이트는 고객 DB 로 나가는 실행 앞뒤에서 돌고 그 실행은 부르는 쪽의
     * transaction 안(읽기 전용 포함)에서도 돈다. 거기 합류하면 읽기 전용에서는 쓰기가 버려지고, 실패 한 번이 바깥 transaction
     * 을 rollback-only 로 만들어 판정과 무관한 그 요청을 commit 에서 실패시킨다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void transition(QueryGuardSql sql, QueryGuardSqlState to, QueryGuardStateChangeReason reason,
                           Long executionId, String note) {
        transition(sql, to, reason, executionId, note, true);
    }

    /**
     * @param resyncPool {@code false} 이면 pool 재동기를 예약하지 않는다 — 한 트랜잭션에서 여러 행을 올리는 호출자(일괄 등록)가
     *                   끝에서 {@link QueryGuardSafePoolResyncService#scheduleSafePoolResync} 를 한 번만 부른다는 약속일 때만 쓴다. 건별로 부르면 세대 올림(DB UPDATE)과
     *                   커밋 후 전량 재적재가 행 수만큼 곱해진다
     */
    private boolean transition(QueryGuardSql sql, QueryGuardSqlState to, QueryGuardStateChangeReason reason,
                               Long executionId, String note, boolean resyncPool) {
        QueryGuardSqlState from = sql.getState();
        if (from == to) return false;
        // 이 전이를 기록하기 전에 물어야 한다 — 기록하고 나면 최신 전이가 더는 강등 선언이 아니다.
        boolean leavesDeclaredSlow = resyncPool && from == QueryGuardSqlState.BLOCKED
                && !operatorDemotedIds(List.of(sql)).isEmpty();
        sql.setState(to);
        sql.setStateChangedAt(LocalDateTime.now());
        // 실측 없는 시도는 그 상태의 단계(재검증·승격) 순서에만 쓴다. 넘겨 두면 후보 때 넘긴 시도가 등록된 SAFE 를
        // 미검증 맨 앞에서 밀어낸다.
        sql.setRevalidationAttemptedAt(null);
        if (to == QueryGuardSqlState.SAFE) {
            sql.setAddedVia(reason == QueryGuardStateChangeReason.HUMAN_INJECTION
                    ? QueryGuardAddedVia.HUMAN_INJECTION : QueryGuardAddedVia.NIGHT_PROMOTION);
        }
        sqlRepository.save(sql);
        recordStateChange(sql.getId(), from, to, reason, executionId, note);
        if (resyncPool && (from == QueryGuardSqlState.SAFE || to == QueryGuardSqlState.SAFE
                || leavesDeclaredSlow
                || ((from == QueryGuardSqlState.BLOCKED || to == QueryGuardSqlState.BLOCKED)
                    && (carriesSlowEvidence(sql.getDbConnectionId(), sql.getId())
                        || reason == QueryGuardStateChangeReason.HUMAN_DECLARE_SLOW
                        || reason == QueryGuardStateChangeReason.HUMAN_REQUEUE)))) {
            // 판정측이 싣는 집합이 바뀌었으므로 모델 쪽 pool 을 다시 맞춘다.
            // BLOCKED 를 양끝으로 두는 전이도 여기 들어온다: 느린 증거인 행은 BLOCKED 로 들어올 때 실리고
            // 나갈 때 사라진다(loadSafeEntries). 운영자 사유 둘을 따로 보는 것은 <b>운영자 강등 선언</b>
            // 때문이다 — 그 행은 실측이 없어도 실리므로 실측만 보면 강등(HUMAN_DECLARE_SLOW)도, 그 행을
            // 도로 빼는 재실측 요청(HUMAN_REQUEUE)도 안 잡힌다. 강등된 행이 다른 사유(라이브 통과 등)로 BLOCKED 를
            // 나가는 것도 같은 이유로 따로 본다 — 앞선 실측의 세대 올림은 별도 tx 로 이미 커밋됐을 수 있어, 그 사이
            // 폴링이 이 행을 아직 강등된 채로 다시 실으면 세대를 올릴 다른 사건이 없다.
            // 실측도 선언도 없는 BLOCKED 는 어느 쪽으로도 실리지 않으므로 전량 push 를 걸 이유가 없다.
            if (reason == QueryGuardStateChangeReason.LIVE_TIMEOUT || reason == QueryGuardStateChangeReason.LIVE_PASS) {
                poolResync.deferSafePoolResync(sql.getDbConnectionId());
            } else {
                poolResync.scheduleSafePoolResync(sql.getDbConnectionId());
            }
        }
        return true;
    }

    /** 이 행이 판정측 pool 에 <b>느린 증거</b>로 실리는가 — 최신 실측이 timeout 인가와 같은 말이다. */
    private boolean carriesSlowEvidence(long dbConnectionId, long sqlId) {
        return executionRepository.findLatestBySqlIdIn(List.of(sqlId)).stream()
                .findFirst()
                .map(e -> isTimeout(e, executeCapMs(dbConnectionId)))
                .orElse(false);
    }

    private void recordStateChange(Long sqlId, QueryGuardSqlState from, QueryGuardSqlState to,
                                   QueryGuardStateChangeReason reason, Long executionId, String note) {
        stateChangeRepository.save(QueryGuardStateChange.builder()
                .sqlId(sqlId).changedAt(LocalDateTime.now())
                .fromState(from).toState(to).reason(reason)
                .executionId(executionId)
                .note(note != null && note.length() > 1000 ? note.substring(0, 1000) : note)
                .build());
    }

    // ── 사건 기록 ─────────────────────────────────────────────────────────

    /** 판정 사건 1건. PASS 도 남긴다 — 없으면 "0건"이 "안 돎"과 구분되지 않는다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public QueryGuardVerdict recordVerdict(long sqlId, String verdict, Double topScore, Double appliedThreshold,
                                     String modelVersion, String userId, String workflowId,
                                     String rationaleJson) {
        return verdictRepository.save(QueryGuardVerdict.builder()
                .sqlId(sqlId).judgedAt(LocalDateTime.now()).verdict(verdict)
                .topScore(topScore).appliedThreshold(appliedThreshold).modelVersion(modelVersion)
                .userId(userId).workflowId(workflowId).rationaleJson(rationaleJson)
                .build());
    }

    /**
     * 실행 관측 1건. 안전 라벨은 저장하지 않는다 — 조회 시 현재 임계로 파생한다.
     *
     * <p>BLOCKED 행에 붙는 실측은 <b>SAFE 전이와 같은 무게의 사건</b>이라 pool 재동기까지 건다: 그 행이
     * 판정측에 실리는지는 오직 최신 실측이 timeout 인가로 갈리므로({@link #loadSafeEntries}), 실측이
     * 없던 행이 여기서 느린 증거가 되고 통과한 행은 빠진다. 걸지 않으면 방금 잰 값이 다음 야간
     * {@code resync_pool} 까지 판정에 닿지 않는다 — 운영자에겐 "쟀는데 아무 일도 안 일어난다"로 보인다.</p>
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public QueryGuardExecution recordExecution(long sqlId, QueryGuardExecutionSource source,
                                         Long executionTimeMs, boolean timedOut, boolean capped) {
        QueryGuardExecution saved = executionRepository.save(QueryGuardExecution.builder()
                .sqlId(sqlId).observedAt(LocalDateTime.now()).source(source)
                .executionTimeMs(executionTimeMs).timedOut(timedOut).capped(capped)
                .build());
        // 상태를 모르면 재동기 여부를 판단할 수 없어 조회가 붙는다(라이브 실측마다 PK 조회 1회).
        // 전량 push 는 BLOCKED 일 때, 그리고 SAFE 에 timeout 이 붙었을 때다. CANDIDATE 는 어차피 안 실린다.
        // SAFE 의 빠른 값 갱신은 게이트가 모든 SQL 실행 직전에 지나는 경로라 실측마다 전량 push 를 걸 수
        // 없어 야간 resync_pool 소관이다. 그러나 timeout 은 드물고, 기다리면 판정측이 그 SQL 을 여전히 빠른
        // 기준점으로 들고 있어 정확히 같은 SQL 이 자기 항목에 붙어 통과하고 또 timeout 난다. 행은 SAFE 로
        // 둔다 — 강등은 야간 재검증 소유다. 실리는 값(느린 증거)만 앞당긴다.
        sqlRepository.findById(sqlId)
                .filter(r -> r.getState() == QueryGuardSqlState.BLOCKED
                        || (r.getState() == QueryGuardSqlState.SAFE
                            && isTimeout(saved, executeCapMs(r.getDbConnectionId()))))
                .ifPresent(r -> {
                    if (source == QueryGuardExecutionSource.LIVE) {
                        poolResync.deferSafePoolResync(r.getDbConnectionId());
                    } else {
                        poolResync.scheduleSafePoolResync(r.getDbConnectionId());
                    }
                });
        return saved;
    }

    // ── 운영자 경로 ───────────────────────────────────────────────────────

    /**
     * 운영자가 SQL 을 직접 SAFE 로 등록 — 튜닝 결과를 기다리지 않는 escape hatch 겸 빈 pool
     * cold-start seed. 멱등(이미 SAFE 면 그대로).
     *
     * <p>실측 없이 SAFE 가 되는 유일한 경로다. 그래서 <b>야간 재검증이 이 항목을 우선</b>으로
     * 집는다 — 근거가 가장 약한 항목이 가장 먼저 검증받도록(재검증 표본 쿼리의 NULLS FIRST).</p>
     */
    @Transactional
    public InjectResult injectSafe(long dbConnectionId, String physicalSql, String operatorUserId) {
        boolean wasMature = measurementOperator.mature(dbConnectionId);
        if (physicalSql == null || physicalSql.isBlank()) {
            throw new IllegalArgumentException("physicalSql is blank");
        }
        String rejection = injectionRejection(dbConnectionId, physicalSql);
        if (rejection != null) {
            throw new IllegalArgumentException(rejection);
        }
        String hash = sqlHash(physicalSql, dialectOf(dbConnectionId));
        Resolved resolved = findOrCreate(dbConnectionId, physicalSql, hash,
                QueryGuardSqlState.SAFE, QueryGuardStateChangeReason.HUMAN_INJECTION);
        QueryGuardSql sql = resolved.row();
        String outcome = resolved.created() ? OUTCOME_CREATED : OUTCOME_ALREADY_SAFE;
        if (sql.getState() != QueryGuardSqlState.SAFE) {
            transition(sql, QueryGuardSqlState.SAFE, QueryGuardStateChangeReason.HUMAN_INJECTION, null,
                    "운영자 직접 등록");
            outcome = OUTCOME_PROMOTED;
        } else if (sql.getAddedVia() == null) {
            sql.setAddedVia(QueryGuardAddedVia.HUMAN_INJECTION);
            sqlRepository.save(sql);
        }
        // 이 주입이 pool 을 차단 시작 최소 건수 위로 넘겼으면 넘긴 사람이 이 연결의 실측 담당자다.
        measurementOperator.observeCrossing(dbConnectionId, wasMature, operatorUserId);
        poolResync.scheduleSafePoolResync(dbConnectionId);
        return new InjectResult(sql, outcome);
    }


    /**
     * 주입되는 문장이 나중에 실행될 수 있는 문장인가 — 읽기 전용·단일 문장 판정. 통과면 null.
     *
     * <p>여기서 거르는 것은 실행 시점 판정의 <b>대신</b>이 아니라 그 앞당김이다. safe pool 항목은
     * 야간마다 고객 DB 에서 다시 돈다 — 붙여 넣은 그 자리에서 실패하지 않으면 운영자는 자기가 무엇을
     * 넣었는지 모르는 채로 그것이 밤마다 도는 것을 보게 된다.</p>
     *
     * <p>연결을 못 찾으면 판정할 방언이 없다 — 거른다. 실행도 못 할 항목이다.</p>
     */
    private String injectionRejection(long dbConnectionId, String physicalSql) {
        Optional<DbSource> conn = dbConnectionRepository.findById(dbConnectionId);
        if (conn.isEmpty()) {
            return "DbSource not found: " + dbConnectionId;
        }
        // 통과한 판정의 사유는 null 이다 — Optional.map 으로 접으면 null 이 "연결 없음" 으로 바뀌어 읽기 전용 문장도 거절된다.
        String reason = physicalSqlGateway.verdictFor(physicalSql, conn.get()).reason();
        // 규칙이 거절하는 문장은 안전 기준점이 될 수 없다 — 넣어도 야간 재검증이 곧바로 내린다.
        return reason != null ? reason : ruleRefusal(conn.get(), physicalSql);
    }

    private String dialectOf(long dbConnectionId) {
        return dbConnectionRepository.findById(dbConnectionId).map(DbSource::resolveDialect).orElse(null);
    }

    /** 새 행이 생겼다. */
    public static final String OUTCOME_CREATED = "CREATED";
    /** 알던 SQL 이 다른 상태(CANDIDATE/BLOCKED)에 있어 SAFE 로 올렸다. */
    public static final String OUTCOME_PROMOTED = "PROMOTED";
    /** 이미 SAFE 였다 — 아무것도 바뀌지 않았다(pool 단위가 물리 SQL 정확-일치라 중복이 안 생긴다). */
    public static final String OUTCOME_ALREADY_SAFE = "ALREADY_SAFE";

    /** 한 건 등록 결과. {@code outcome} 이 없으면 화면이 "등록됨"과 "이미 있었음"을 구분할 수 없다. */
    public record InjectResult(QueryGuardSql row, String outcome) {}

    /**
     * 직접 등록 일괄 — cold-start seed 의 실제 사용 형태다. 게이트는 안전 SQL 이 최소 건수
     * (기본 20건)에 닿기 전까지 아무것도 차단하지 않으므로, 한 건씩만 넣게 하면 신규 DbSource 에서
     * 기능이 켜지지 않는다.
     *
     * <p><b>데이터 품질 실패는 건별로 걸러내고, 저장은 한 트랜잭션에서 한다.</b> 빈 줄 하나 때문에
     * 나머지 수십 건을 되돌리면 운영자는 파일을 고쳐 처음부터 다시 올려야 하므로, 그런 줄은 저장 전에
     * 실패 목록으로 빼고 나머지를 넣는다. 반면 저장 도중의 DB 오류는 데이터 품질 문제가 아니라 진짜
     * 장애이므로 전체를 되돌린다 — 절반만 들어간 pool 은 운영자가 무엇이 들어갔는지 알 수 없다.
     * 새 행은 {@link #findOrCreate} 의 별도 tx 로 이미 커밋돼 있으므로 롤백으로는 사라지지 않는다 — 롤백되면
     * 이 일괄이 만든 행을 따로 지운다({@link #discardCreatedOnRollback}).</p>
     *
     * <p>pool 재동기는 건별이 아니라 <b>커밋 후 한 번</b>이다({@link QueryGuardSafePoolResyncService#scheduleSafePoolResync}).
     * {@link #injectSafe} 를 N번 부르면 같은 DbSource 의 pool 전량을 N번 다시 넘긴다.</p>
     *
     * <p>결과를 {@code created}/{@code promoted}/{@code alreadySafe} 로 갈라 담는다 — 재업로드가
     * 행을 늘리지 않는 이유와 뭉뚱그리면 안 되는 이유는 {@link #findOrCreate} 에 있다.</p>
     *
     * @return 다뤄진 SQL id 목록 + 결과 내역 + 걸러진 항목(파일의 데이터 행 번호와 사유)
     */
    @Transactional
    public BulkInjectResult injectSafeBulk(long dbConnectionId, List<String> physicalSqls,
                                           String operatorUserId) {
        return injectSafeBulk(dbConnectionId, physicalSqls, null, operatorUserId);
    }

    /**
     * @param lines {@code physicalSqls} 와 같은 길이의 파일 행 번호 — 걸러진 항목의 {@code line} 으로 그대로 돌려준다. null 이면
     *              목록 자리(1부터). 파일을 읽는 쪽이 빈 행을 빼고 보내므로 목록 자리는 파일의 행과 어긋난다
     */
    @Transactional
    public BulkInjectResult injectSafeBulk(long dbConnectionId, List<String> physicalSqls, List<Integer> lines,
                                           String operatorUserId) {
        boolean wasMature = measurementOperator.mature(dbConnectionId);
        List<Long> injected = new ArrayList<>();
        List<Long> createdIds = new ArrayList<>();
        discardCreatedOnRollback(dbConnectionId, createdIds);
        List<BulkInjectFailure> skipped = new ArrayList<>();
        int created = 0, promoted = 0, alreadySafe = 0;
        // 파일 안의 중복도 세어 준다 — 같은 SQL 이 두 줄이면 두 번째는 "이미 있음"으로 잡히는데,
        // 그것이 pool 에 이미 있던 것과 같은 칸에 묶이면 파일을 고칠 단서가 사라진다.
        Set<String> seenInFile = new LinkedHashSet<>();
        int dupInFile = 0;
        String dialect = dialectOf(dbConnectionId);
        for (int i = 0; i < physicalSqls.size(); i++) {
            String sql = physicalSqls.get(i);
            int line = lines == null ? i + 1 : lines.get(i);
            if (sql == null || sql.isBlank()) {
                skipped.add(new BulkInjectFailure(line, "빈 SQL"));
                continue;
            }
            String rejection = injectionRejection(dbConnectionId, sql);
            if (rejection != null) {
                skipped.add(new BulkInjectFailure(line, rejection));
                continue;
            }
            String hash = sqlHash(sql, dialect);
            if (!seenInFile.add(hash)) {
                dupInFile++;
                continue;
            }
            Resolved resolved = findOrCreate(dbConnectionId, sql, hash,
                    QueryGuardSqlState.SAFE, QueryGuardStateChangeReason.HUMAN_INJECTION);
            QueryGuardSql row = resolved.row();
            if (row.getState() != QueryGuardSqlState.SAFE) {
                // 재동기는 아래에서 한 번만 예약한다 — 승격 행마다 걸면 행 수만큼 세대를 올리고 커밋 뒤 전량 재적재가 몰린다.
                transition(row, QueryGuardSqlState.SAFE, QueryGuardStateChangeReason.HUMAN_INJECTION, null,
                        "운영자 일괄 등록", false);
                promoted++;
            } else if (resolved.created()) {
                createdIds.add(row.getId());
                created++;
            } else {
                alreadySafe++;
                if (row.getAddedVia() == null) {
                    row.setAddedVia(QueryGuardAddedVia.HUMAN_INJECTION);
                    sqlRepository.save(row);
                }
            }
            injected.add(row.getId());
        }
        // 일괄은 올린 사람 하나로 전부 같다 — 그 일괄이 pool 을 넘겼으면 그 사람이 담당자다.
        measurementOperator.observeCrossing(dbConnectionId, wasMature, operatorUserId);
        // 아무것도 바뀌지 않았으면 pool 을 다시 밀 이유가 없다(전량 재전송이라 값이 싸지 않다).
        if (created > 0 || promoted > 0) {
            poolResync.scheduleSafePoolResync(dbConnectionId);
        }
        return new BulkInjectResult(injected, skipped, created, promoted, alreadySafe, dupInFile);
    }

    /**
     * 이 tx 가 롤백되면 {@code createdIds} 의 행을 지운다 — 등록 tx 가 끝날 때까지 호출자가 채워 넣는다.
     *
     * <p>tx 동기화가 없으면(프록시를 거치지 않은 호출) 아무것도 걸지 않는다 — 그때는 되돌릴 바깥 tx 도 없다.</p>
     */
    private void discardCreatedOnRollback(long dbConnectionId, List<Long> createdIds) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                // STATUS_UNKNOWN 은 커밋됐을 수도 있다 — 등록된 행을 지우느니 남기는 쪽이 안전하다.
                if (status == STATUS_ROLLED_BACK && !createdIds.isEmpty()) {
                    discardCreated(dbConnectionId, List.copyOf(createdIds));
                }
            }
        });
    }

    private void discardCreated(long dbConnectionId, List<Long> createdIds) {
        // afterCompletion 에서는 끝난 tx 의 자원이 아직 묶여 있다 — 새 tx 를 열지 않으면 이 쓰기가 끝난 tx 에 붙어 사라진다.
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            tx.executeWithoutResult(s -> {
                deleteSqlsWithoutResync(createdIds);
                // 행이 SAFE 로 커밋돼 있던 사이 다른 경로의 재동기가 그것을 실었을 수 있다 — 세대를 올려 폴링이 다시 맞추게 한다.
                poolGeneration.bump(dbConnectionId);
            });
            log.warn("[Query Guard pool] 일괄 직접 등록이 롤백돼 새로 만든 {}건을 지웠다 connId={}",
                    createdIds.size(), dbConnectionId);
        } catch (RuntimeException e) {
            // 못 지웠으면 DB 에는 SAFE 로 남는다 — 판정측도 그것을 싣도록 재동기 실패로 남겨 재시도에 맡긴다.
            String errorId = safePoolSyncTracker.markFailed(dbConnectionId,
                    "rows created by a rolled-back bulk registration could not be removed — the server log has the details");
            log.error("[Query Guard pool] 일괄 직접 등록 롤백 후 새 행 {}건을 지우지 못했다 connId={} ids={} errorId={}",
                    createdIds.size(), dbConnectionId, createdIds, errorId, e);
        }
    }

    /** 일괄 등록 결과. {@code injectedIds} 는 <b>다뤄진</b> 행 전체(새로 만든 것만이 아니다). */
    public record BulkInjectResult(List<Long> injectedIds, List<BulkInjectFailure> skipped,
                                   int created, int promoted, int alreadySafe, int duplicateInFile) {}

    /** 걸러진 1건 — {@code line} 은 부른 쪽이 보낸 파일 행 번호, 보내지 않았으면 목록 자리(1부터). */
    public record BulkInjectFailure(int line, String reason) {}

    /**
     * SAFE 에서 내린다(운영자 수동 강등). 행은 남고 상태만 바뀐다 — 이력이 보존된다.
     *
     * <p><b>이 조작은 "느리다"는 선언이다</b>({@link QueryGuardStateChangeReason#HUMAN_DECLARE_SLOW}) — 내려간 행은
     * 실측 없이도 판정측에 느린 증거로 실린다({@link #loadSafeEntries}). 실측을 요구하지 않는 이유: 운영자가
     * timeout 을 확신하고 내린 SQL 을 다시 재라고 하면, 그 확신을 확인하려고 고객 DB 에 그 무거운 쿼리를
     * 한 번 더 던지게 된다.
     * 실측 없이 "빠르다"고 선언하는 {@link #injectSafe} 의 반대 방향이고 권한도 같다.</p>
     *
     * <p>확신이 없어 "다시 재 보라"고 하려는 것이면 이 조작이 아니라 {@link #requeueBlocked} 다.</p>
     */
    @Transactional
    public void demoteSafe(Long sqlId, String note) {
        sqlRepository.findById(sqlId).ifPresent(s ->
                transition(s, QueryGuardSqlState.BLOCKED, QueryGuardStateChangeReason.HUMAN_DECLARE_SLOW, null, note));
    }

    /**
     * BLOCKED → CANDIDATE. 운영자가 차단된 SQL 을 <b>다시 실측 대상으로</b> 되돌린다.
     *
     * <p>⛔ "처리 완료" 표시만 남기는 조작으로 만들지 말 것 — 그러면 차단은 그대로인데 해소된 것처럼
     * 보인다. 상태를 CANDIDATE 로 옮긴다: 야간 승격 단계가 이 항목을 실측하고, <b>실측이 통과해야만</b> SAFE 가
     * 된다(승격은 실측으로만). 즉 운영자는 "안전하다"고 선언하는 게 아니라 "다시 재보라"고
     * 요청하는 것({@link QueryGuardStateChangeReason#HUMAN_REQUEUE})이고, 판단은 실측이 한다.</p>
     *
     * <p>운영자가 확신을 갖고 바로 SAFE 로 올리고 싶다면 그건 직접 등록({@link #injectSafe})이며,
     * 그 경로는 {@code added_via=HUMAN_INJECTION} 으로 표시돼 야간 재검증이 우선 집는다.</p>
     */
    @Transactional
    public void requeueBlocked(Long sqlId, String note) {
        sqlRepository.findById(sqlId).ifPresent(s -> {
            if (s.getState() != QueryGuardSqlState.BLOCKED) {
                throw new IllegalStateException(
                        "BLOCKED 상태만 재실측 대상으로 되돌릴 수 있다 (현재: " + s.getState() + ")");
            }
            transition(s, QueryGuardSqlState.CANDIDATE, QueryGuardStateChangeReason.HUMAN_REQUEUE, null, note);
        });
    }

    // ── 완전 삭제(purge) ──────────────────────────────────────────────────

    /**
     * 한 SQL 을 이력까지 <b>완전히</b> 지운다 — 상태 전이가 아니라 "이 행은 애초에 없어야 한다"는 조작이다.
     *
     * <p><b>demote 와 갈라 쓴다</b>: 상태가 틀렸으면 {@link #demoteSafe}(행 유지·이력 보존)이고, 여기는
     * 잘못 등록한 SQL 처럼 <b>고칠 상태가 없는</b> 행일 때다.</p>
     *
     * @return 실제로 지운 행 수(없는 id 는 0)
     */
    @Transactional
    public int deleteSql(long sqlId) {
        return deleteSqlsAndResync(List.of(sqlId));
    }

    /**
     * 여러 건을 <b>한 트랜잭션</b>으로 지운다 — 운영 화면이 목록에서 고른 것을 한 번에 넘긴다.
     * 건별 호출로 나누지 않는 이유: 절반만 지워진 상태가 남지 않아야 하고, 재동기도 한 번이면 된다.
     */
    @Transactional
    public int deleteSqlsAndResync(List<Long> sqlIds) {
        if (sqlIds == null || sqlIds.isEmpty()) return 0;
        // 없는 id 는 지운 것으로 세지 않는다 — 화면이 "N건 삭제"라고 말할 근거가 실제 행이어야 한다.
        List<Long> existing = new ArrayList<>();
        Set<Long> poolConnIds = new LinkedHashSet<>();
        List<QueryGuardSql> blocked = new ArrayList<>();
        for (List<Long> batch : chunked(sqlIds)) {
            for (QueryGuardSql row : sqlRepository.findAllById(batch)) {
                existing.add(row.getId());
                if (row.getState() == QueryGuardSqlState.SAFE) poolConnIds.add(row.getDbConnectionId());
                else if (row.getState() == QueryGuardSqlState.BLOCKED) blocked.add(row);
            }
        }
        // 느린 증거인 BLOCKED 도 판정측이 싣는다(loadSafeEntries) — 지우면 SAFE 를 지운 것처럼 다시 맞춘다.
        // ⛔ 삭제 뒤로 옮기지 말 것: 증거(실측·전이 이력)가 행과 함께 지워져 판정할 근거가 사라진다.
        Set<Long> demoted = operatorDemotedIds(blocked);
        for (QueryGuardSql b : blocked) {
            if (poolConnIds.contains(b.getDbConnectionId())) continue;
            if (demoted.contains(b.getId()) || carriesSlowEvidence(b.getDbConnectionId(), b.getId())) {
                poolConnIds.add(b.getDbConnectionId());
            }
        }
        int deleted = deleteSqlsWithoutResync(existing);
        // 판정측이 싣는 집합이 줄었으므로 다시 맞춘다 — transition() 과 같은 이유. DbSource 당 한 번.
        poolConnIds.forEach(poolResync::scheduleSafePoolResync);
        return deleted;
    }

    /**
     * 사건(손자) → 본문 → 본체 순의 명시 ANSI delete. DB {@code ON DELETE CASCADE}·JPA 그래프 cascade 에
     * 기대지 않는다 — FK 를 끄고 배포하는 환경에서도 orphan 을 남기지 않아야 하므로(참조무결성은 app 소유).
     *
     * <p>pool 재동기는 하지 않는다 — 재동기 판단은 호출자 몫이다. 운영 화면의 삭제는 {@link #deleteSqlsAndResync}.</p>
     */
    @Transactional
    public int deleteSqlsWithoutResync(List<Long> sqlIds) {
        if (sqlIds == null || sqlIds.isEmpty()) return 0;
        for (List<Long> batch : chunked(sqlIds)) {
            // verdict/execution/state_change 는 본문이 없다 — 자기 text_store 를 갖는 자식이 없다.
            deleteChunked(verdictRepository, verdictRepository.findIdsBySqlIdIn(batch));
            deleteChunked(executionRepository, executionRepository.findIdsBySqlIdIn(batch));
            deleteChunked(stateChangeRepository, stateChangeRepository.findIdsBySqlIdIn(batch));
            textStoreService.deleteByEntityIds(TextStoreEntityType.YAJA_SQL,
                    batch.stream().map(String::valueOf).toList());
            sqlRepository.deleteAllByIdInBatch(batch);
        }
        return sqlIds.size();
    }

    /**
     * IN-list 한 statement 당 상한 — Oracle 은 1000 element 를 넘기면 실패하고, PG 는 bind parameter
     * 65535 한계가 있다. {@code TextStoreService} 는 자체 분할하지만 JPA batch delete 는 하지 않으므로
     * 여기서 자른다(pool 정리는 수백~수천 건이 한 번에 오는 경로다).
     */
    private static final int ID_CHUNK = 200;

    private static List<List<Long>> chunked(List<Long> ids) {
        List<List<Long>> out = new ArrayList<>();
        for (int i = 0; i < ids.size(); i += ID_CHUNK) {
            out.add(ids.subList(i, Math.min(ids.size(), i + ID_CHUNK)));
        }
        return out;
    }

    // 정리 한 조각의 행 수와 한 단계가 지우는 조각 수의 상한.
    private static final int PURGE_SLICE = 500;
    private static final int PURGE_MAX_SLICES = 1000;

    private void deleteChunked(JpaRepository<?, Long> repo, List<Long> ids) {
        for (List<Long> batch : chunked(ids)) {
            repo.deleteAllByIdInBatch(batch);
        }
    }

    // ── 야간 전이 ─────────────────────────────────────────────────────────

    // 야간 전이는 한 단계가 한 DbSource 의 표본을 도는 동안 줄줄이 일어난다. 건별로 재동기를 예약하면 전량 재적재가
    // 표본 수만큼 곱해지므로, 부르는 쪽(QueryGuardPoolCycleService)이 resyncPool=false 로 부르고 단계 끝에
    // scheduleSafePoolResync 를 한 번 건다. 그래도 세대는 전이마다 그 트랜잭션에서 올린다(bumpUnlessResynced) —
    // 단계 끝에만 올리면 표본을 도는 동안 다른 인스턴스가 바뀐 pool 을 모르고, 도중에 프로세스가 죽으면 이미 커밋된
    // 전이가 신호를 남기지 못한다. 세대 올림은 UPDATE 한 번이고 폴링이 연이은 올림을 한 번의 적재로 합친다.

    /**
     * candidate → SAFE 승격. <b>야간 실측 관측을 인자로 요구한다</b> — 유사도로는 승격이 불가능하다는
     * 비대칭 불변을 시그니처로 강제하려는 것.
     *
     * @param resyncPool {@code false} 면 세대만 이 트랜잭션에서 올리고 이 인스턴스의 재적재는 예약하지 않는다 — 부르는 쪽이
     *                   이후 {@link QueryGuardSafePoolResyncService#scheduleSafePoolResync} 를 건다는 약속일 때만.
     */
    @Transactional
    public void promoteToSafe(QueryGuardSql sql, QueryGuardExecution nightlyRun, boolean resyncPool) {
        bumpUnlessResynced(sql, resyncPool, transition(sql, QueryGuardSqlState.SAFE,
                QueryGuardStateChangeReason.NIGHT_PROMOTION,
                nightlyRun != null ? nightlyRun.getId() : null, null, resyncPool));
    }

    /** 야간 재검증이 timeout → SAFE 강등. 근거 실측을 이력에 함께 건다. {@code resyncPool} 은 {@link #promoteToSafe} 와 같다. */
    @Transactional
    public void demoteOnTimeout(QueryGuardSql sql, QueryGuardExecution nightlyRun, boolean resyncPool) {
        bumpUnlessResynced(sql, resyncPool, transition(sql, QueryGuardSqlState.BLOCKED,
                QueryGuardStateChangeReason.NIGHT_DEMOTION,
                nightlyRun != null ? nightlyRun.getId() : null, "야간 재검증 timeout", resyncPool));
    }

    /**
     * 야간 실측 직전 실행 관문이 문장을 거부 → SAFE 에서 강등. 실측이 없으므로 관측도 없다 —
     * 지어낸 관측을 남기지 않고 전이 사유와 note 에만 사실을 적는다. {@code resyncPool} 은 {@link #promoteToSafe} 와 같다.
     */
    @Transactional
    public void demoteOnGateRejection(QueryGuardSql sql, String rejectReason, boolean resyncPool) {
        bumpUnlessResynced(sql, resyncPool, transition(sql, QueryGuardSqlState.BLOCKED,
                QueryGuardStateChangeReason.NIGHT_GATE_REJECT, null,
                "야간 실행 관문 거부: " + rejectReason, resyncPool));
    }

    /**
     * 야간 실측 직전 켜진 Guard Rule 이 거절 → REFUSED. 실측이 없으므로 관측도 없다. {@code resyncPool} 은 {@link #promoteToSafe} 와
     * 같다.
     */
    @Transactional
    public void refuseOnRuleViolation(QueryGuardSql sql, String violation, boolean resyncPool) {
        bumpUnlessResynced(sql, resyncPool, transition(sql, QueryGuardSqlState.REFUSED,
                QueryGuardStateChangeReason.NIGHT_RULE_REJECT, null, violation, resyncPool));
    }

    /** Guard Rule 이 이 SQL 을 거절하면 그 사유, 아니면 null. 규칙이 없거나 켜진 것이 없으면 null. */
    public String ruleRefusal(DbSource conn, String physicalSql) {
        if (guardRules == null) return null;
        QueryGuardRuleService.Check check = guardRules.check(conn, physicalSql);
        return check != null && check.blocks() ? check.message() : null;
    }

    /** candidate 가 야간 재실측에서 timeout → BLOCKED. {@code resyncPool} 은 {@link #promoteToSafe} 와 같다. */
    @Transactional
    public void blockOnNightlyTimeout(QueryGuardSql sql, QueryGuardExecution nightlyRun, boolean resyncPool) {
        bumpUnlessResynced(sql, resyncPool, transition(sql, QueryGuardSqlState.BLOCKED,
                QueryGuardStateChangeReason.NIGHT_TIMEOUT,
                nightlyRun != null ? nightlyRun.getId() : null, null, resyncPool));
    }

    private void bumpUnlessResynced(QueryGuardSql sql, boolean resyncPool, boolean changed) {
        // resyncPool=true 면 transition 이 이미 세대를 올렸다(실리는 집합이 바뀐 경우).
        // false 쪽은 실리는지 따지지 않고 올린다 — 재적재 한 번이 더 붙을 뿐 놓치는 쪽보다 싸다.
        if (changed && !resyncPool) {
            poolGeneration.bump(sql.getDbConnectionId());
        }
    }

    /**
     * 관측 1건의 안전 라벨 — 실행시간을 {@code thresholdMs}(그 DB Source 의 <b>지금</b> 임계,
     * {@link #executeCapMs})와 비교한다. 판정측 적재·Bench·화면이 모두 이것으로 라벨을 낸다 — 갈리면 화면이
     * 말하는 라벨과 판정이 쓰는 라벨이 같은 관측에 대해 달라진다.
     *
     * <p>캡에 막힌 관측({@code capped})은 임계와 무관하게 timeout 이다: 그 소요는 끝난 시간이 아니라 그때의 캡
     * 값이라, 임계를 그 위로 올려도 "그 안에 끝난다"는 근거가 되지 못한다. {@code capped} 가 없는 옛 관측은
     * 끊겼는지 모르므로 저장된 {@code timed_out} 을 지킨다. ⛔ 저장된 {@code timed_out} 을 그대로 믿지 말 것 —
     * 임계를 낮추면 빠르다고 적힌 관측이, 올리면 완주했지만 느리다고 적힌 관측이 지금은 다르다.</p>
     */
    public static boolean isTimeout(QueryGuardExecution execution, long thresholdMs) {
        if (execution == null) return false;
        Boolean capped = execution.getCapped();
        if (Boolean.TRUE.equals(capped)) return true;
        if (capped == null && Boolean.TRUE.equals(execution.getTimedOut())) return true;
        Long ms = execution.getExecutionTimeMs();
        return ms != null && ms >= thresholdMs;
    }

    /** 안전 라벨 파생 — 저장된 실행시간을 <b>지금</b> 임계와 비교한다. */
    @Transactional(readOnly = true)
    public boolean isTimeoutByCurrentThreshold(long dbConnectionId, Long executionTimeMs) {
        return executionTimeMs != null && executionTimeMs >= executeCapMs(dbConnectionId);
    }

    /** 재검증 표본 — 미검증 우선, 그다음 오래된 순. */
    @Transactional(readOnly = true)
    public List<QueryGuardSql> revalidationSample(long dbConnectionId, int budget) {
        return sqlRepository.findRevalidationSample(dbConnectionId, executeCapMs(dbConnectionId),
                PageRequest.of(0, budget));
    }

    /**
     * 실측 없이 끝난 야간 시도(재검증·승격)를 남겨 그 항목을 그 단계의 순서 뒤로 보낸다. 항목 하나의 기록 실패가 단계를
     * 멈추지 않도록 호출자는 예외를 삼킨다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markRevalidationAttempted(long sqlId) {
        sqlRepository.markRevalidationAttempted(sqlId, LocalDateTime.now());
    }

    /** 승격 후보 표본 — 상태 진입과 실측 없는 시도 중 늦은 쪽이 오래된 순. */
    @Transactional(readOnly = true)
    public List<QueryGuardSql> promotionSample(long dbConnectionId, int budget) {
        return sqlRepository.findPromotionSample(dbConnectionId, PageRequest.of(0, budget));
    }

    // ── 사건 보존 ─────────────────────────────────────────────────────────

    /**
     * 보존 기간이 지난 사건(판정·실행 관측)을 지운다. 야간 cycle 의 {@code purge} 단계가 호출한다.
     *
     * <p>세 사건 테이블을 같게 다루지 않는다:</p>
     * <ul>
     *   <li>{@code verdict} — 게이트가 <b>판정할 때마다</b> 한 행. 유일하게 트래픽에 비례해 자라므로
     *       정책이 없으면 무한히 쌓인다. 보존 기간 그대로 적용.</li>
     *   <li>{@code execution} — 실측 관측. 두 겹으로 지킨다. (1) 컷오프를 안전 시효
     *       ({@link QueryGuardSettingsResolver#safetyTtlDays})보다 짧게 잡지 않는다 — 시효 안의 관측을 지우면
     *       아직 유효한 SAFE 항목이 "한 번도 검증된 적 없음"으로 보여 재검증 순서(미검증 우선)가
     *       뒤틀리고 개요의 "시효 초과" 집계도 부풀려진다. 그래서 둘 중 <b>긴 쪽</b>을 쓴다.
     *       (2) 그래도 <b>각 (SQL, 출처)의 최신 1건은 컷오프와 무관하게 남긴다</b> — 야간 예산이 pool
     *       보다 작으면 재검증 차례가 컷오프보다 늦게 오는 게 정상 상태라, 컷오프만으로는 "다음 검증
     *       전에 직전 검증이 사라지는" 구간을 막지 못한다. 지우는 조건은 나이가 아니라
     *       <b>더 새로운 관측의 존재</b>다.</li>
     *   <li>{@code state_change} — <b>지우지 않는다</b>. "왜 이 SQL 이 지금 이 상태인가"의 유일한
     *       설명이고 상태와 같은 수명을 가져야 한다. 상태당 몇 행이라 양도 문제되지 않는다.</li>
     * </ul>
     *
     * @return {@code {"verdicts": n, "executions": n, "cutoffDays": ...}} — 단계 metrics 용
     */
    public Map<String, Object> purgeExpiredEvents() {
        int verdictDays = settingsResolver.eventRetentionDays();
        int executionDays = Math.max(verdictDays, settingsResolver.safetyTtlDays());
        LocalDateTime now = LocalDateTime.now();

        LocalDateTime verdictCutoff = now.minusDays(verdictDays);
        LocalDateTime executionCutoff = now.minusDays(executionDays);
        int verdicts = purgeInSlices(
                slice -> verdictRepository.findIdsJudgedBefore(verdictCutoff, slice), verdictRepository);
        int executions = purgeInSlices(
                slice -> executionRepository.findIdsOlderThanKeepingLatest(executionCutoff, slice), executionRepository);

        log.info("[Query Guard purge] verdict {}건({}일 경과), execution {}건({}일 경과) 삭제",
                verdicts, verdictDays, executions, executionDays);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("verdictsDeleted", verdicts);
        m.put("verdictRetentionDays", verdictDays);
        m.put("executionsDeleted", executions);
        m.put("executionRetentionDays", executionDays);
        return m;
    }

    // 조각마다 자기 트랜잭션으로 커밋한다 — 오래 밀린 뒤의 첫 정리가 게이트가 매 SQL 마다 쓰는 표를 긴 트랜잭션으로 붙들지
    // 않게. 한 단계가 지우는 조각 수에 상한을 두고 남은 것은 다음 밤이 잇는다.
    private int purgeInSlices(Function<Pageable, List<Long>> idsOf, JpaRepository<?, Long> repo) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int deleted = 0;
        for (int slice = 0; slice < PURGE_MAX_SLICES; slice++) {
            Integer reaped = tx.execute(status -> {
                List<Long> ids = idsOf.apply(PageRequest.of(0, PURGE_SLICE));
                deleteChunked(repo, ids);
                return ids.size();
            });
            if (reaped == null || reaped == 0) {
                break;
            }
            deleted += reaped;
        }
        return deleted;
    }
}
