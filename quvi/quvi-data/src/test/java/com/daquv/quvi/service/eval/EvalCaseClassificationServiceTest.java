package com.daquv.quvi.service.eval;

import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.dto.eval.ClassifyAxis;
import com.daquv.quvi.dto.eval.EvalCaseClassifyResponse;
import com.daquv.quvi.dto.eval.EvalCaseClassifyResponse.EvalGroup;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 분류(Classification) 의 executable contract:
 *          (1) **분류 축 enumerate**: HOMOGENEOUS / HETEROGENEOUS / FEATURE_COVERAGE /
 *              MULTITURN. 새 axis 추가는 spec PR 로만. MULTITURN 은 followUpTurns 후속 턴 수 기반
 *              (분석 무관, HOMOGENEOUS 와 동일 short-circuit 성격),
 *          (2) **1차 feature source 단일성**: SQL 분석 references 만 사용.
 *              `EvalCaseSqlAnalyzer` 가 유일한 feature provider — NL 임베딩 / 외부 메타 등
 *              다른 source 끌어오면 invariant 위반. MULTITURN(케이스 meta)·HOMOGENEOUS(gold SQL 원문)는
 *              의도된 예외라 분석을 부르지 않는다,
 *          (3) **HETEROGENEOUS group key = Semantic Table set**: 두 test 의 Semantic Table set 같으면 같은 그룹.
 *              허브 테이블이 mega group 만들지 않도록 set-key (disjoint 정의 아님). gold 가 semantic name 으로
 *              썼든 물리 이름으로 썼든 같은 Semantic Table 이면 같은 key,
 *          (4) **HOMOGENEOUS cluster key = canonical SQL hash**: literal mask `?` + commutative
 *              자식 정렬한 AST hash. NL 의미도 모호 매칭 금지 — 운영자 의도적 별개
 *              test 의 silent 병합 차단,
 *          (5) **versionId 명시 요청**: null versionId → BusinessException (silent default
 *              없음. branch vs main 의 references 가 다르므로 호출자 결정 강제),
 *          (6) **best-effort + unclassified**: references 추출 실패한 test 만 unclassified
 *              그룹으로 묶이고, 다른 test 분류는 정상 진행. 단일 실패가 batch 전체 차단 X,
 *          (7) **dbConnectionId / versionId null 입력 검증** (fail-fast).
 *          본 분류는 QA 회귀 범위 결정의 source — 그룹 분류 잘못되면 회귀 grouping 자체가
 *          stale, false-skip 위험.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: TI-A3, TI-A30, TI-A4, TI-C1, TI-I11, TI-I12, TI-I15
 */
@ExtendWith(MockitoExtension.class)
public class EvalCaseClassificationServiceTest {

    private static final Long DB_ID = 7L;
    private static final Long UNIVERSE_ID = 907L;
    private static final Long VERSION_ID = 42L;
    private static final String UNCLASSIFIED = EvalCaseClassifyResponse.UNCLASSIFIED_GROUP_KEY;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private EvalCaseRepository evalCaseRepository;

    @Mock
    private TextStoreService textStoreService;

    @Mock
    private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;

    @Mock
    private SqlAnalysisService shared;
    @Mock private UniverseService universeService;
    @Mock private SemanticTableRepository semanticTableRepository;

    @InjectMocks
    private EvalCaseClassificationService service;

    private EvalCase test;
    private EvalCase test2;
    private EvalCase test3;

    @BeforeEach
    void setUp() {
        test = evalCase(1, "오늘 잔액 조회");
        test2 = evalCase(2, "내일 잔액 조회");
        test3 = evalCase(3, "최근 거래 내역");
        lenient().when(evalCaseSqlAnalyzer.createShared(VERSION_ID)).thenReturn(shared);
        // dialect 는 Universe 의 기본 DB 소스에서 나온다.
        lenient().when(universeService.defaultDbConnectionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.empty());
    }

    // ── 입력 검증 ─────────────────────────────────────

    @Test
    void classify_nullUniverseId_throwsInvalidInput() {
        assertThatThrownBy(() -> service.classify(null, VERSION_ID, ClassifyAxis.HOMOGENEOUS))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("universeId");
    }

    @Test
    void classify_nullVersionId_throwsInvalidInput() {
        assertThatThrownBy(() -> service.classify(UNIVERSE_ID, null, ClassifyAxis.HOMOGENEOUS))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("versionId");
    }

    @Test
    void classify_nullAxis_throwsInvalidInput() {
        assertThatThrownBy(() -> service.classify(UNIVERSE_ID, VERSION_ID, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("axis");
    }

    @Test
    void classify_emptyTestPool_returnsEmptyResponse() {
        // Given
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID)).thenReturn(List.of());

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HOMOGENEOUS);

        // Then
        assertThat(response.getAxis()).isEqualTo(ClassifyAxis.HOMOGENEOUS);
        assertThat(response.getVersionId()).isEqualTo(VERSION_ID);
        assertThat(response.getGroups()).isEmpty();
        assertThat(response.getEvalCaseIdToGroupKey()).isEmpty();
        verify(textStoreService, never()).readBatch(any(TextStoreEntityType.class), any(), anyString());
        verify(evalCaseSqlAnalyzer, never()).createShared(anyLong());
    }

    // ── HOMOGENEOUS: canonical SQL hash, 분석 호출 없음 ─────

    @Test
    void classify_homogeneous_literalDifferOnly_sameCluster() {
        // Given — 같은 쿼리, where 절 literal만 다름
        mockTests(List.of(test, test2));
        mockGoldSql(Map.of(
                "1", "SELECT balance FROM accounts WHERE day = '2026-05-13'",
                "2", "SELECT balance FROM accounts WHERE day = '2026-05-14'"
        ));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HOMOGENEOUS);

        // Then — 두 test가 같은 클러스터
        assertThat(response.getGroups()).hasSize(1);
        assertThat(response.getGroups().get(0).getEvalCaseIds()).containsExactlyInAnyOrder(1, 2);
        assertThat(response.getEvalCaseIdToGroupKey().get(1))
                .isEqualTo(response.getEvalCaseIdToGroupKey().get(2));
        // 분석 호출 없음 (HOMOGENEOUS는 Java-side)
        verify(evalCaseSqlAnalyzer, never()).createShared(anyLong());
    }

    @Test
    void classify_homogeneous_numericLiteralDiffers_sameCluster() {
        // Given
        mockTests(List.of(test, test2));
        mockGoldSql(Map.of(
                "1", "SELECT * FROM orders WHERE amount > 1000",
                "2", "SELECT * FROM orders WHERE amount > 99999"
        ));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HOMOGENEOUS);

        // Then
        assertThat(response.getGroups()).hasSize(1);
    }

    @Test
    void classify_homogeneous_differentStructure_differentCluster() {
        // Given
        mockTests(List.of(test, test3));
        mockGoldSql(Map.of(
                "1", "SELECT a FROM t1 WHERE x = 1",
                "3", "SELECT b FROM t2 WHERE y = 1"
        ));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HOMOGENEOUS);

        // Then — 다른 테이블/컬럼이므로 다른 클러스터
        assertThat(response.getGroups()).hasSize(2);
        assertThat(response.getEvalCaseIdToGroupKey().get(1))
                .isNotEqualTo(response.getEvalCaseIdToGroupKey().get(3));
    }

    @Test
    void classify_homogeneous_caseAndWhitespaceInsensitive() {
        // Given — 대소문자 + 공백 길이 차이 (operator 주변 공백 패턴은 동일하게 유지).
        // first cut canonicalize 가 보장하는 범위: lowercase + multi-space collapse + literal mask.
        // operator-space normalization (예: "x=1" vs "x = 1") 은 본 contract 밖 (first cut).
        mockTests(List.of(test, test2));
        mockGoldSql(Map.of(
                "1", "SELECT  a  FROM  t WHERE x = 1",
                "2", "select a from t where x = 1"
        ));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HOMOGENEOUS);

        // Then
        assertThat(response.getGroups()).hasSize(1);
    }

    @Test
    void classify_homogeneous_blankGoldSql_unclassified() {
        // Given
        mockTests(List.of(test));
        mockGoldSql(Map.of("1", ""));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HOMOGENEOUS);

        // Then
        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo(UNCLASSIFIED);
    }

    @Test
    void classify_homogeneous_nullGoldSql_unclassified() {
        // Given
        mockTests(List.of(test));
        mockGoldSql(new HashMap<>());  // readBatch returns empty → goldSql is null

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HOMOGENEOUS);

        // Then
        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo(UNCLASSIFIED);
    }

    // ── HETEROGENEOUS: Semantic Table set 기준 group key ──────────

    @Test
    void classify_heterogeneous_sameTableSet_sameGroup() {
        // Given
        mockTests(List.of(test, test2));
        mockGoldSql(Map.of("1", "sql-a", "2", "sql-b"));
        mockSemanticTables("orders", "users");
        when(shared.analyze("sql-a", false))
                .thenReturn(fakeResult(Set.of("orders", "users"), false, false, false, false));
        when(shared.analyze("sql-b", false))
                .thenReturn(fakeResult(Set.of("users", "orders"), false, false, false, false));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HETEROGENEOUS);

        // Then — 정렬된 set이라 같은 키
        assertThat(response.getGroups()).hasSize(1);
        assertThat(response.getGroups().get(0).getGroupKey()).isEqualTo("orders,users");
        assertThat(response.getGroups().get(0).getEvalCaseIds()).containsExactlyInAnyOrder(1, 2);
    }

    @Test
    void classify_heterogeneous_disjointTables_differentGroups() {
        // Given
        mockTests(List.of(test, test3));
        mockGoldSql(Map.of("1", "s1", "3", "s3"));
        mockSemanticTables("orders", "invoices");
        when(shared.analyze("s1", false))
                .thenReturn(fakeResult(Set.of("orders"), false, false, false, false));
        when(shared.analyze("s3", false))
                .thenReturn(fakeResult(Set.of("invoices"), false, false, false, false));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HETEROGENEOUS);

        // Then — 다른 model set → 다른 그룹. SL의 orders 만 수정해도 invoices 그룹은 안 흔들림이 보장.
        assertThat(response.getGroups()).hasSize(2);
        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo("orders");
        assertThat(response.getEvalCaseIdToGroupKey().get(3)).isEqualTo("invoices");
    }

    @Test
    void classify_heterogeneous_overlappingButDifferentSets_differentGroups() {
        // Given — {hub, A} vs {hub, B} 허브 공유여도 set이 다르면 다른 그룹
        mockTests(List.of(test, test2));
        mockGoldSql(Map.of("1", "s1", "2", "s2"));
        mockSemanticTables("hub", "a", "b");
        when(shared.analyze("s1", false))
                .thenReturn(fakeResult(Set.of("hub", "a"), false, false, false, false));
        when(shared.analyze("s2", false))
                .thenReturn(fakeResult(Set.of("hub", "b"), false, false, false, false));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HETEROGENEOUS);

        // Then
        assertThat(response.getGroups()).hasSize(2);
    }

    @Test
    void classify_heterogeneous_caseVariantsOfOneSemanticTable_sameGroup() {
        // Given — 같은 Semantic Table 을 대소문자만 다르게 쓴 두 gold SQL.
        mockTests(List.of(test, test2));
        mockGoldSql(Map.of("1", "s1", "2", "s2"));
        mockSemanticTables("orders", "users");
        when(shared.analyze("s1", false))
                .thenReturn(fakeResult(Set.of("ORDERS", "Users"), false, false, false, false));
        when(shared.analyze("s2", false))
                .thenReturn(fakeResult(Set.of("orders", "users"), false, false, false, false));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HETEROGENEOUS);

        // Then — 한 그룹, 키는 Semantic Table 의 semantic name
        assertThat(response.getGroups()).hasSize(1);
        assertThat(response.getGroups().get(0).getGroupKey()).isEqualTo("orders,users");
    }

    @Test
    void classify_heterogeneous_semanticNameAndPhysicalName_sameGroupKeyedBySemanticName() {
        // Given — 한 Semantic Table 을 한 케이스는 semantic name 으로, 다른 케이스는 물리 이름으로 쓴다.
        mockTests(List.of(test, test2));
        mockGoldSql(Map.of("1", "s1", "2", "s2"));
        when(semanticTableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(
                SemanticTable.builder().versionId(VERSION_ID).name("orders").tableName("tb_ord").build(),
                SemanticTable.builder().versionId(VERSION_ID).name("users").tableName("users").build()));
        when(shared.analyze("s1", false))
                .thenReturn(fakeResult(Set.of("orders", "users"), false, false, false, false));
        when(shared.analyze("s2", false))
                .thenReturn(fakeResult(Set.of("TB_ORD", "users"), false, false, false, false));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HETEROGENEOUS);

        // Then — orders 를 편집하면 두 케이스가 모두 그 Semantic Table 을 key 에 든 그룹에 있다
        assertThat(response.getGroups()).hasSize(1);
        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo("orders,users");
        assertThat(response.getEvalCaseIdToGroupKey().get(2)).isEqualTo("orders,users");
    }

    @Test
    void classify_heterogeneous_nameOfNoSemanticTable_leftOutOfTheKey() {
        // Given — 2번 케이스는 Semantic Layer 에 없는 테이블을 더 읽는다. 그 편집은 없으므로 key 에 들지 않는다.
        mockTests(List.of(test, test2, test3));
        mockGoldSql(Map.of("1", "s1", "2", "s2", "3", "s3"));
        mockSemanticTables("orders");
        when(shared.analyze("s1", false))
                .thenReturn(fakeResult(Set.of("orders"), false, false, false, false));
        when(shared.analyze("s2", false))
                .thenReturn(fakeResult(Set.of("orders", "scratch"), false, false, false, false));
        when(shared.analyze("s3", false))
                .thenReturn(fakeResult(Set.of("scratch"), false, false, false, false));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HETEROGENEOUS);

        // Then — Semantic Table 을 하나도 읽지 않는 케이스는 분석이 성공했으므로 unclassified 가 아닌 제 그룹에 든다
        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo("orders");
        assertThat(response.getEvalCaseIdToGroupKey().get(2)).isEqualTo("orders");
        assertThat(response.getEvalCaseIdToGroupKey().get(3))
                .isEqualTo(EvalCaseClassificationService.NO_SEMANTIC_TABLE_GROUP_KEY);
    }

    @Test
    void classify_heterogeneous_physicalNameOfSeveralSemanticTables_unclassified() {
        // Given — 두 소스가 같은 물리 이름을 들어, 그 이름만으로는 어느 Semantic Table 편집이 닿는지 정할 수 없다.
        mockTests(List.of(test, test2));
        mockGoldSql(Map.of("1", "s1", "2", "s2"));
        when(semanticTableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(
                SemanticTable.builder().versionId(VERSION_ID).universeSourceId(1L)
                        .name("orders_a").tableName("orders").build(),
                SemanticTable.builder().versionId(VERSION_ID).universeSourceId(2L)
                        .name("orders_b").tableName("orders").build()));
        when(shared.analyze("s1", false))
                .thenReturn(fakeResult(Set.of("orders"), false, false, false, false));
        when(shared.analyze("s2", false))
                .thenReturn(fakeResult(Set.of("orders_a"), false, false, false, false));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HETEROGENEOUS);

        // Then — key 에서 빼면 orders_a·orders_b 어느 쪽 편집에도 "영향 없음" 으로 보인다
        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo(UNCLASSIFIED);
        assertThat(response.getEvalCaseIdToGroupKey().get(2)).isEqualTo("orders_a");
    }

    @Test
    void classify_heterogeneous_followUpAndAltGoldTables_joinTheKey() {
        // Given — 후속 턴 gold 와 대체 gold 가 turn-0 에 없는 Model 을 읽는다.
        mockTests(List.of(test, test2));
        mockGoldSql(Map.of("1", "s1", "2", "s2"));
        mockReadBatch("followUpTurns", Map.of("1",
                "[{\"question\":\"q\",\"goldSql\":\"s1-follow\"}]"));
        mockReadBatch("altGoldSqls", Map.of("2", "[{\"sql\":\"s2-alt\",\"reason\":\"r\"}]"));
        mockSemanticTables("a", "b", "x");
        when(shared.analyze("s1", false))
                .thenReturn(fakeResult(Set.of("a"), false, false, false, false));
        when(shared.analyze("s1-follow", false))
                .thenReturn(fakeResult(Set.of("x"), false, false, false, false));
        when(shared.analyze("s2", false))
                .thenReturn(fakeResult(Set.of("a"), false, false, false, false));
        when(shared.analyze("s2-alt", false))
                .thenReturn(fakeResult(Set.of("b"), false, false, false, false));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HETEROGENEOUS);

        // Then — X 를 편집하면 1번 케이스가, b 를 편집하면 2번 케이스가 회귀 대상 그룹에 든다
        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo("a,x");
        assertThat(response.getEvalCaseIdToGroupKey().get(2)).isEqualTo("a,b");
    }

    @Test
    void classify_heterogeneous_clarificationTurn0_classifiedByFollowUpGolds() {
        // Given — turn-0 가 되묻기 기대라 gold 없음, 후속 턴만 Model 을 읽는다.
        mockTests(List.of(test));
        mockGoldSql(Map.of());
        mockReadBatch("followUpTurns", Map.of("1",
                "[{\"question\":\"q\",\"goldSql\":\"s-follow\"}]"));
        mockSemanticTables("orders");
        when(shared.analyze("s-follow", false))
                .thenReturn(fakeResult(Set.of("orders"), false, false, false, false));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HETEROGENEOUS);

        // Then
        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo("orders");
    }

    @Test
    void classify_heterogeneous_followUpGoldFailsAnalysis_unclassified() {
        // Given — 후속 gold 의 Model 을 알 수 없으면 "영향 없음" 보장을 줄 수 없다.
        mockTests(List.of(test));
        mockGoldSql(Map.of("1", "s1"));
        mockReadBatch("followUpTurns", Map.of("1",
                "[{\"question\":\"q\",\"goldSql\":\"bad\"}]"));
        when(shared.analyze("s1", false))
                .thenReturn(fakeResult(Set.of("a"), false, false, false, false));
        when(shared.analyze("bad", false)).thenReturn(failureResult());

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HETEROGENEOUS);

        // Then
        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo(UNCLASSIFIED);
    }

    @Test
    void classify_featureCoverage_caseInsensitiveDbms_caseVariantsCountAsOneTable() {
        // Given — 같은 테이블을 대소문자 다르게 두 번 언급한 SQL.
        // case-insensitive DBMS에서는 단일 테이블로 봐서 'single-table' 태그가 붙어야 한다.
        mockTests(List.of(test));
        mockGoldSql(Map.of("1", "s"));
        mockDbType(DbType.ORACLE);
        when(shared.analyze("s", false))
                .thenReturn(fakeResult(Set.of("Orders", "ORDERS"), false, false, false, false));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.FEATURE_COVERAGE);

        // Then — folding 후 size=1 → single-table
        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo("single-table");
    }

    @Test
    void classify_heterogeneous_emptyTables_ownGroupNotUnclassified() {
        // Given — 1번은 table 을 읽지 않고, 2번은 분석에 실패한다.
        mockTests(List.of(test, test2));
        mockGoldSql(Map.of("1", "SELECT 1", "2", "bad"));
        when(shared.analyze("SELECT 1", false))
                .thenReturn(fakeResult(Set.of(), false, false, false, false));
        when(shared.analyze("bad", false)).thenReturn(failureResult());

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HETEROGENEOUS);

        // Then — unclassified 에는 분석 실패만 남는다
        assertThat(response.getEvalCaseIdToGroupKey().get(1))
                .isEqualTo(EvalCaseClassificationService.NO_SEMANTIC_TABLE_GROUP_KEY);
        assertThat(response.getEvalCaseIdToGroupKey().get(2)).isEqualTo(UNCLASSIFIED);
        assertThat(response.getGroups())
                .filteredOn(g -> UNCLASSIFIED.equals(g.getGroupKey()))
                .singleElement()
                .satisfies(g -> assertThat(g.getEvalCaseIds()).containsExactly(2));
    }

    // ── FEATURE_COVERAGE: 사용 feature tag set ──────────

    @Test
    void classify_featureCoverage_singleTable_tagsSingleTable() {
        mockTests(List.of(test));
        mockGoldSql(Map.of("1", "s"));
        when(shared.analyze("s", false))
                .thenReturn(fakeResult(Set.of("t"), false, false, false, false));

        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.FEATURE_COVERAGE);

        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo("single-table");
    }

    @Test
    void classify_featureCoverage_multiFeatures_sortedTagSet() {
        mockTests(List.of(test));
        mockGoldSql(Map.of("1", "s"));
        when(shared.analyze("s", false))
                .thenReturn(fakeResult(Set.of("a", "b"), true, true, false, false));

        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.FEATURE_COVERAGE);

        // join,subquery,window 알파벳 정렬
        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo("join,subquery,window");
    }

    // ── MULTITURN: followUpTurns 후속 턴 수 기준, 분석 호출 없음 ──

    @Test
    void classify_multiturn_groupsBySingleAndFollowUpCount() {
        // Given — test1: 후속 없음(단일), test2: 후속 1개(2턴), test3: 후속 2개(3턴)
        mockTests(List.of(test, test2, test3));
        mockGoldSql(Map.of("1", "s1", "2", "s2", "3", "s3"));
        mockFollowUps(Map.of(
                "1", "",
                "2", "[{\"question\":\"q2\",\"goldSql\":\"g2\"}]",
                "3", "[{\"question\":\"q3a\",\"goldSql\":\"g3a\"},{\"question\":\"q3b\",\"goldSql\":\"g3b\"}]"
        ));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.MULTITURN);

        // Then — 후속 턴 수별 별개 그룹, 분석 호출 없음
        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo("single-turn");
        assertThat(response.getEvalCaseIdToGroupKey().get(2)).isEqualTo("multiturn-1");
        assertThat(response.getEvalCaseIdToGroupKey().get(3)).isEqualTo("multiturn-2");
        assertThat(response.getGroups()).hasSize(3);
        verify(evalCaseSqlAnalyzer, never()).createShared(anyLong());
    }

    /** gold 가 빈 SQL 기대 후속 턴도 한 턴이다 — 세션을 모는 쪽이 그 턴을 몰고 gold 없음으로 실패시키므로, 세지 않으면 단일턴 그룹에 가려진다. */
    @Test
    void classify_multiturn_countsAFollowUpTurnWithoutGoldLikeTheSessionDoes() {
        mockTests(List.of(test, test2));
        mockGoldSql(Map.of("1", "s1", "2", "s2"));
        mockFollowUps(Map.of(
                "1", "[{\"question\":\"q2\"}]",
                "2", "[{\"question\":\"q2\",\"goldSql\":\"g2\"},{\"question\":\"q3\",\"outcomeType\":\"PRODUCES_SQL\"},{\"question\":\"\"}]"));

        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.MULTITURN);

        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo("multiturn-1");
        assertThat(response.getEvalCaseIdToGroupKey().get(2)).isEqualTo("multiturn-2");
    }

    @Test
    void classify_multiturn_blankOrInvalidJson_treatedAsSingleTurn() {
        // Given — blank, 빈 배열, 깨진 JSON 모두 단일 턴
        mockTests(List.of(test, test2, test3));
        mockGoldSql(Map.of("1", "s1", "2", "s2", "3", "s3"));
        mockFollowUps(Map.of(
                "1", "",
                "2", "[]",
                "3", "not-json"
        ));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.MULTITURN);

        // Then
        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo("single-turn");
        assertThat(response.getEvalCaseIdToGroupKey().get(2)).isEqualTo("single-turn");
        assertThat(response.getEvalCaseIdToGroupKey().get(3)).isEqualTo("single-turn");
        assertThat(response.getGroups()).hasSize(1);
    }

    // ── 분석 실패 → unclassified ─────────────────

    @Test
    void classify_analyzerThrows_unclassified() {
        // Given
        mockTests(List.of(test, test2));
        mockGoldSql(Map.of("1", "bad-sql", "2", "good-sql"));
        mockSemanticTables("t");
        when(shared.analyze("bad-sql", false))
                .thenThrow(new RuntimeException("parse failed"));
        when(shared.analyze("good-sql", false))
                .thenReturn(fakeResult(Set.of("t"), false, false, false, false));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HETEROGENEOUS);

        // Then — 한 건 unclassified, 다른 건 정상 분류
        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo(UNCLASSIFIED);
        assertThat(response.getEvalCaseIdToGroupKey().get(2)).isEqualTo("t");
    }

    @Test
    void classify_analyzerReturnsFailure_unclassified() {
        // Given — success=false
        mockTests(List.of(test));
        mockGoldSql(Map.of("1", "s"));
        when(shared.analyze("s", false))
                .thenReturn(failureResult());

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HETEROGENEOUS);

        // Then
        assertThat(response.getEvalCaseIdToGroupKey().get(1)).isEqualTo(UNCLASSIFIED);
    }

    // ── 정렬: count desc, unclassified 마지막 ─────────

    @Test
    void classify_groupsSortedByCountDesc_unclassifiedLast() {
        // Given — 그룹 A: 3건, 그룹 B: 1건, unclassified: 1건
        EvalCase t1 = evalCase(1, "q1");
        EvalCase t2 = evalCase(2, "q2");
        EvalCase t3 = evalCase(3, "q3");
        EvalCase t4 = evalCase(4, "q4");
        EvalCase t5 = evalCase(5, "q5");
        mockTests(List.of(t1, t2, t3, t4, t5));
        mockGoldSql(Map.of(
                "1", "common-1",
                "2", "common-2",
                "3", "common-3",
                "4", "lone-4",
                "5", ""
        ));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HOMOGENEOUS);

        // Then
        List<EvalGroup> groups = response.getGroups();
        assertThat(groups).hasSize(3);
        // 큰 그룹 먼저 (3건 → 1건), unclassified는 마지막
        assertThat(groups.get(0).getTestCount()).isEqualTo(3);
        assertThat(groups.get(1).getTestCount()).isEqualTo(1);
        assertThat(groups.get(2).getGroupKey()).isEqualTo(UNCLASSIFIED);
    }

    // ── 백프레셔: in-flight 한계 초과 규모에서도 submit 누락 없이 전부 분류 ─────────

    @Test
    void classify_manyTests_allClassifiedWithoutSubmitDrop() {
        // Given — in-flight 한계(MAX_INFLIGHT_ANALYZE=32)를 크게 넘는 테스트 수.
        // 과거에는 executor 포화로 초과분 submit 이 거부돼 대량 unclassified("분류 실패")가 발생했다.
        // 백프레셔 적용 후에는 전부 분석되어 unclassified 가 하나도 없어야 한다.
        int n = 100;
        List<EvalCase> tests = new ArrayList<>(n);
        Map<String, String> goldSqls = new HashMap<>(n);
        for (int i = 1; i <= n; i++) {
            tests.add(evalCase(i, "q" + i));
            goldSqls.put(String.valueOf(i), "sql" + i);
        }
        mockTests(tests);
        mockGoldSql(goldSqls);
        mockSemanticTables("t");
        when(shared.analyze(anyString(), eq(false)))
                .thenReturn(fakeResult(Set.of("t"), false, false, false, false));

        // When
        EvalCaseClassifyResponse response =
                service.classify(UNIVERSE_ID, VERSION_ID, ClassifyAxis.HETEROGENEOUS);

        // Then — 모든 테스트가 분류되고 submit 누락으로 인한 unclassified 가 없다
        assertThat(response.getEvalCaseIdToGroupKey()).hasSize(n);
        assertThat(response.getEvalCaseIdToGroupKey().values())
                .doesNotContain(UNCLASSIFIED)
                .allMatch(k -> k.equals("t"));
    }

    // ── helpers ──────────────────────────────────────

    private void mockTests(List<EvalCase> tests) {
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID)).thenReturn(tests);
    }

    private void mockGoldSql(Map<String, String> goldSqlMap) {
        when(textStoreService.readBatch(any(TextStoreEntityType.class), any(), anyString())).thenReturn(goldSqlMap);
    }

    // followUpTurns 필드 전용 override — mockGoldSql(broad) 뒤에 선언해 "followUpTurns" arg 는 이게 이긴다.
    private void mockFollowUps(Map<String, String> followUpsMap) {
        when(textStoreService.readBatch(any(TextStoreEntityType.class), any(), eq("followUpTurns")))
                .thenReturn(followUpsMap);
    }

    private void mockReadBatch(String field, Map<String, String> values) {
        when(textStoreService.readBatch(any(TextStoreEntityType.class), any(), eq(field))).thenReturn(values);
    }

    private void mockSemanticTables(String... names) {
        when(semanticTableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(Arrays.stream(names)
                .map(n -> SemanticTable.builder().versionId(VERSION_ID).name(n).tableName(n).build())
                .toList());
    }

    private void mockDbType(DbType dbType) {
        DbSource conn = DbSource.builder().dbType(dbType).build();
        when(universeService.defaultDbConnectionForUniverse(UNIVERSE_ID)).thenReturn(Optional.of(conn));
    }

    private EvalCase evalCase(Integer id, String question) {
        // inputQuestion 은 text_store(EVAL_CASE) — 엔티티 컬럼 아님. 분류 로직은 readBatch 로 읽으며
        // mockGoldSql 이 any-field readBatch 를 스텁한다 (v1.10.6).
        EvalCase t = EvalCase.builder()
                .build();
        t.setId(id);
        return t;
    }

    private AnalyzeSqlResult fakeResult(Set<String> tables, boolean subq, boolean window,
                                        boolean cte, boolean union) {
        return AnalysisFixtures.analyzed()
                .tables(tables.toArray(new String[0]))
                .feature("has_subquery", subq)
                .feature("has_window_function", window)
                .feature("has_cte", cte)
                .feature("has_union", union)
                .build();
    }

    private AnalyzeSqlResult failureResult() {
        return AnalysisFixtures.unreadable("parse failed");
    }
}
