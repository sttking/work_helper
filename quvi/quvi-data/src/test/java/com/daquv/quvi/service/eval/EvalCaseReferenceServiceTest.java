package com.daquv.quvi.service.eval;

import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlReferences;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.dto.eval.EvalCaseSlReferencesResponse;
import com.daquv.quvi.dto.eval.EvalCaseSlReferencesResponse.EvalRefs;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — references 추출 (eval Gold SQL
 *          inline 표시의 feature source). references ≡ (tables, columns) ("references: gold
 *          SQL에서 추출한 (tables, columns) 메타"):
 *          (1) **references on-demand 계산**: 영속 cache 없음, 호출 단위 in-memory cache 만 —
 *              표시가 항상 호출 시점의 SL 상태에 정합,
 *          (2) **versionId 명시 요청**: null versionId → BusinessException (branch / main
 *              references 가 다르므로 호출자가 어느 baseline 결정),
 *          (3) **통합 모듈** — SQL 분석 references 만 사용. `EvalCaseSqlAnalyzer`
 *              가 semantic layer 와 동일 모듈 (cascade·validation 과 통합),
 *          (4) **null/empty evalCaseIds → empty result** (NPE 아님, repository 호출 안 함 —
 *              불필요한 DB hit 차단),
 *          (5) **best-effort**: 단일 test 분석 실패가 다른 test 결과를 차단 안 함. 비용은
 *              analyze 용 shared client 1개 (manifest 1회 로드).
 *          (6) **멀티턴 확장**: turn-0 뿐 아니라 followUpTurns 의 각 후속 턴
 *              gold 도 동일 shared client 로 analyze 해 `EvalRefs.turns[]` 에 인덱스 정렬로 담는다 —
 *              후속 턴 Monaco 에디터 inline 색의 source. 후속 턴 per-턴 실패도 그 턴 error 로
 *              격리(best-effort). followUpTurns 없으면 turns=null(단일 턴, 하위호환).
 *          (7) **pred refs**: 요청이 pred SQL 을 실으면 그 SQL 자체를
 *              analyze 해 `predRefs` 로 담는다(gold refs 재사용 아님 — 재사용하면 색의 의미가
 *              "gold 가 쓰는 것" 으로 바뀐다). 안 실으면 null 로 남고 gold 색은 영향받지 않는다.
 *          (8) **gold 없음 ≠ 분석 실패**: gold 를 요구하지 않는 기대 종류(되묻기·거절·DirectAnswer)로
 *              저작된 케이스는 gold 가 애초에 없다 — error 없이 빈 refs 를 돌려주고, pred 가 있으면
 *              pred 는 그대로 분석한다,
 *          (9) **파싱 실패 ≠ 참조 없음**: 분석기는 읽지 못한 SQL 에 예외가 아니라 valid=false 를
 *              돌려준다 — 그 자리를 error 로 채워야 화면이 "이 SQL 은 아무것도 참조하지 않는다" 와
 *              구분한다(2026-08-26: sl-references 가 실패한 케이스에 error=null 을 실어 보내
 *              같은 실패를 classify 화면만 세고 있었다).
 *          (10) **저장 전 Gold SQL 도 같은 분석**: 편집 화면이 싣는 저장 전 Gold SQL 은 저장된 gold 와
 *              같은 분석기로 읽혀, 읽지 못하면 상세와 같은 사유가 입력 순서 그대로 돌아온다 — 상세에서야
 *              「SQL 을 읽지 못함」을 보던 것을 저장 전에 보인다. 빈 SQL 은 사유 없이 빈 refs 다.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: TI-I33
 */
@ExtendWith(MockitoExtension.class)
public class EvalCaseReferenceServiceTest {

    private static final Long VERSION_ID = 42L;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private TextStoreService textStoreService;

    @Mock
    private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;

    @Mock
    private SqlAnalysisService sqlAnalysis;

    @InjectMocks
    private EvalCaseReferenceService service;

    // ── 입력 검증 ─────────────────────────────────────

    @Test
    void extractReferences_nullVersionId_throwsInvalidInput() {
        assertThatThrownBy(() -> service.extractReferences(null, List.of(1)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("versionId");
    }

    @Test
    void extractReferences_nullEvalCaseIds_returnsEmptyMap() {
        EvalCaseSlReferencesResponse response = service.extractReferences(VERSION_ID, null);

        assertThat(response.getVersionId()).isEqualTo(VERSION_ID);
        assertThat(response.getReferences()).isEmpty();
        verify(textStoreService, never()).readBatchMultiField(any(TextStoreEntityType.class), any(), any());
        verify(evalCaseSqlAnalyzer, never()).createShared(anyLong());
    }

    @Test
    void extractReferences_emptyEvalCaseIds_returnsEmptyMap() {
        EvalCaseSlReferencesResponse response = service.extractReferences(VERSION_ID, List.of());

        assertThat(response.getReferences()).isEmpty();
        verify(textStoreService, never()).readBatchMultiField(any(TextStoreEntityType.class), any(), any());
    }

    // ── happy path ────────────────────────────────────

    @Test
    void extractReferences_singleTest_returnsTablesAndColumns() {
        // Given
        Integer evalCaseId = 11;
        String goldSql = "SELECT u.id, u.name FROM users u";
        mockGoldSql(Map.of("11", goldSql));
        mockSharedClient();
        stubAnalyze(goldSql, fakeAnalysis(
                List.of("users"),
                List.of(column("u", "id"), column("u", "name"))));

        // When
        EvalCaseSlReferencesResponse response =
                service.extractReferences(VERSION_ID, List.of(evalCaseId));

        // Then
        EvalRefs refs = response.getReferences().get(evalCaseId);
        assertThat(refs).isNotNull();
        assertThat(refs.getError()).isNull();
        assertThat(refs.getTables()).containsExactly("users");
        assertThat(refs.getColumns())
                .extracting("table", "column")
                .containsExactly(tuple("u", "id"), tuple("u", "name"));
    }

    @Test
    void extractReferences_predSqlGiven_returnsPredRefsFromThatSql() {
        // Given: gold 와 pred 가 서로 다른 테이블을 참조한다 — 각자의 SQL 이 분석 대상임을 구분 가능하게.
        Integer evalCaseId = 11;
        String goldSql = "SELECT amt FROM sales";
        String predSql = "SELECT amt FROM sales_base";
        mockGoldSql(Map.of("11", goldSql));
        mockSharedClient();
        stubAnalyze(goldSql, fakeAnalysis(List.of("sales"), List.of(column("sales", "amt"))));
        stubAnalyze(predSql, fakeAnalysis(List.of("sales_base"), List.of(column("sales_base", "amt"))));

        // When
        EvalCaseSlReferencesResponse response = service.extractReferences(
                VERSION_ID, List.of(evalCaseId), Map.of(evalCaseId, List.of(predSql)));

        // Then: pred refs 는 pred SQL 에서 나온다 — gold refs 를 재사용하지 않는다(그러면 색이
        // "gold 가 쓰는 것" 을 뜻하게 되어 의미가 달라진다).
        EvalRefs refs = response.getReferences().get(evalCaseId);
        assertThat(refs.getTables()).containsExactly("sales");
        assertThat(refs.getPredRefs()).isNotNull();
        assertThat(refs.getPredRefs().getTables()).containsExactly("sales_base");
    }

    @Test
    void extractReferences_noPredSql_leavesPredRefsNull() {
        Integer evalCaseId = 11;
        String goldSql = "SELECT amt FROM sales";
        mockGoldSql(Map.of("11", goldSql));
        mockSharedClient();
        stubAnalyze(goldSql, fakeAnalysis(List.of("sales"), List.of(column("sales", "amt"))));

        EvalCaseSlReferencesResponse response = service.extractReferences(VERSION_ID, List.of(evalCaseId));

        // 실행 전(결과 없음) 경로 — gold 색은 그대로 나오고 pred 만 빠진다.
        assertThat(response.getReferences().get(evalCaseId).getPredRefs()).isNull();
    }

    // ── 멀티턴 후속 턴별 references ────────────

    @Test
    void extractReferences_multiTurnCase_returnsPerTurnRefs() {
        // Given — evalCaseId 21: turn-0 gold + 후속 턴 2개(각기 다른 테이블/컬럼). 후속 턴 2는 analyze 실패.
        Integer evalCaseId = 21;
        String turn0 = "SELECT o.id FROM orders o";
        String turn1 = "SELECT p.name FROM products p";
        String turn2 = "SELECT c.email FROM customers c";
        Map<String, String> fields = new HashMap<>();
        fields.put("goldSql", turn0);
        fields.put("followUpTurns",
                "[{\"question\":\"q1\",\"goldSql\":\"" + turn1 + "\"},"
                + "{\"question\":\"q2\",\"goldSql\":\"" + turn2 + "\"}]");
        Map<String, Map<String, String>> textMap = new HashMap<>();
        textMap.put("21", fields);
        when(textStoreService.readBatchMultiField(any(TextStoreEntityType.class), any(), any()))
                .thenReturn(textMap);
        mockSharedClient();
        stubAnalyze(turn0, fakeAnalysis(List.of("orders"), List.of(column("o", "id"))));
        stubAnalyze(turn1, fakeAnalysis(List.of("products"), List.of(column("p", "name"))));
        when(sqlAnalysis.analyze(eq(turn2), eq(false)))
                .thenThrow(new RuntimeException("analysis timeout"));

        // When
        EvalCaseSlReferencesResponse response =
                service.extractReferences(VERSION_ID, List.of(evalCaseId));

        // Then — turn-0 은 tables/columns 필드, 후속 턴은 turns[] 에 인덱스 정렬. per-턴 실패는 그 턴
        // error 로 격리(다른 턴/케이스 차단 안 함).
        EvalRefs refs = response.getReferences().get(evalCaseId);
        assertThat(refs.getTables()).containsExactly("orders");
        assertThat(refs.getColumns()).extracting("column").containsExactly("id");
        assertThat(refs.getTurns()).hasSize(2);
        assertThat(refs.getTurns().get(0).getTables()).containsExactly("products");
        assertThat(refs.getTurns().get(0).getColumns()).extracting("column").containsExactly("name");
        assertThat(refs.getTurns().get(0).getError()).isNull();
        assertThat(refs.getTurns().get(1).getError()).isNotBlank();
        assertThat(refs.getTurns().get(1).getTables()).isEmpty();
    }

    @Test
    void extractReferences_singleTurnCase_turnsIsNull() {
        // Given — followUpTurns 필드 없음(단일 턴). turns 는 null 로 유지되어야 한다(하위호환).
        Integer evalCaseId = 11;
        String goldSql = "SELECT u.id FROM users u";
        mockGoldSql(Map.of("11", goldSql));
        mockSharedClient();
        stubAnalyze(goldSql, fakeAnalysis(List.of("users"), List.of(column("u", "id"))));

        EvalCaseSlReferencesResponse response =
                service.extractReferences(VERSION_ID, List.of(evalCaseId));

        assertThat(response.getReferences().get(evalCaseId).getTurns()).isNull();
    }

    // ── per-evalCaseId error 격리 (best-effort) ────────────

    @Test
    void extractReferences_oneTestFails_othersStillReturnResults() {
        // Given — evalCaseId 2가 분석 도중 실패. 1과 3은 정상.
        mockGoldSql(Map.of(
                "1", "SELECT id FROM a",
                "2", "SELECT id FROM b",
                "3", "SELECT id FROM c"));
        mockSharedClient();
        stubAnalyze("SELECT id FROM a", fakeAnalysis(List.of("a"), List.of()));
        when(sqlAnalysis.analyze(eq("SELECT id FROM b"), eq(false)))
                .thenThrow(new RuntimeException("analysis timeout"));
        stubAnalyze("SELECT id FROM c", fakeAnalysis(List.of("c"), List.of()));

        // When
        EvalCaseSlReferencesResponse response =
                service.extractReferences(VERSION_ID, List.of(1, 2, 3));

        // Then — 한 test 실패가 다른 test 를 차단하지 않고, 실패한 evalCaseId 만 error 필드를 가진다.
        assertThat(response.getReferences()).containsKeys(1, 2, 3);
        EvalRefs ok1 = response.getReferences().get(1);
        EvalRefs failed = response.getReferences().get(2);
        EvalRefs ok3 = response.getReferences().get(3);

        assertThat(ok1.getError()).isNull();
        assertThat(ok1.getTables()).containsExactly("a");

        assertThat(failed.getError()).isNotBlank();
        assertThat(failed.getTables()).isEmpty();
        assertThat(failed.getColumns()).isEmpty();

        assertThat(ok3.getError()).isNull();
        assertThat(ok3.getTables()).containsExactly("c");
    }

    @Test
    void extractReferences_turn0GoldThrows_keepsPredAndFollowUpColors() {
        // Given — turn-0 gold 분석에서 분석기가 던진다(파싱 실패가 아니라 예외). turn-0 pred 와
        // 후속 턴 gold·pred 는 정상.
        Integer evalCaseId = 31;
        String gold0 = "SELECT id FROM a";
        String gold1 = "SELECT id FROM b";
        String pred0 = "SELECT id FROM a_pred";
        String pred1 = "SELECT id FROM b_pred";
        Map<String, String> fields = new HashMap<>();
        fields.put("goldSql", gold0);
        fields.put("followUpTurns", "[{\"question\":\"q1\",\"goldSql\":\"" + gold1 + "\"}]");
        when(textStoreService.readBatchMultiField(any(TextStoreEntityType.class), any(), any()))
                .thenReturn(Map.of("31", fields));
        mockSharedClient();
        when(sqlAnalysis.analyze(eq(gold0), eq(false)))
                .thenThrow(new RuntimeException("analysis timeout"));
        stubAnalyze(gold1, fakeAnalysis(List.of("b"), List.of()));
        stubAnalyze(pred0, fakeAnalysis(List.of("a_pred"), List.of()));
        stubAnalyze(pred1, fakeAnalysis(List.of("b_pred"), List.of()));

        // When
        EvalCaseSlReferencesResponse response = service.extractReferences(
                VERSION_ID, List.of(evalCaseId), Map.of(evalCaseId, List.of(pred0, pred1)));

        // Then — 실패는 turn-0 gold 자리에만 붙고, 같은 케이스의 다른 SQL 색은 그대로 나온다.
        EvalRefs refs = response.getReferences().get(evalCaseId);
        assertThat(refs.getError()).isNotBlank();
        assertThat(refs.getTables()).isEmpty();
        assertThat(refs.getPredRefs().getError()).isNull();
        assertThat(refs.getPredRefs().getTables()).containsExactly("a_pred");
        assertThat(refs.getTurns()).hasSize(1);
        assertThat(refs.getTurns().get(0).getError()).isNull();
        assertThat(refs.getTurns().get(0).getTables()).containsExactly("b");
        assertThat(refs.getTurns().get(0).getPredRefs().getTables()).containsExactly("b_pred");
    }

    @Test
    void extractReferences_analyzerCreationFails_marksWholeCaseFailed() {
        // Given — 분석기를 만들지 못하면 그 케이스의 어떤 SQL 도 분석할 수 없다.
        Integer evalCaseId = 11;
        mockGoldSql(Map.of("11", "SELECT id FROM a"));
        when(evalCaseSqlAnalyzer.createShared(VERSION_ID))
                .thenThrow(new RuntimeException("manifest load failed"));

        // When
        EvalCaseSlReferencesResponse response = service.extractReferences(
                VERSION_ID, List.of(evalCaseId), Map.of(evalCaseId, List.of("SELECT id FROM a_pred")));

        // Then — 케이스 하나가 error 로 나가고 요청 자체는 실패하지 않는다.
        EvalRefs refs = response.getReferences().get(evalCaseId);
        assertThat(refs.getError()).isNotBlank();
        assertThat(refs.getTables()).isEmpty();
        assertThat(refs.getPredRefs()).isNull();
    }

    @Test
    void extractReferences_goldSqlMissing_returnsEmptyRefsWithoutError() {
        // Given — TextStoreService 에 evalCaseId 5 의 goldSql 이 없다.
        mockGoldSql(Map.of());

        // When
        EvalCaseSlReferencesResponse response =
                service.extractReferences(VERSION_ID, List.of(5));

        // Then — gold 없음은 실패가 아니다. gold 를 요구하지 않는 기대 종류(되묻기·거절·DirectAnswer)로
        // 저작된 케이스가 정확히 이 상태라, error 를 달면 정상 케이스마다 "분석 실패" 칩이 뜬다.
        EvalRefs refs = response.getReferences().get(5);
        assertThat(refs.getError()).isNull();
        assertThat(refs.getTables()).isEmpty();
        // 분석할 SQL 이 하나도 없으면 분석기 자체를 만들지 않는다 (불필요한 manifest 로드 차단).
        verify(evalCaseSqlAnalyzer, never()).createShared(anyLong());
        verify(sqlAnalysis, never()).analyze(anyString(), anyBoolean());
    }

    @Test
    void extractReferences_goldSqlBlank_returnsEmptyRefsWithoutError() {
        mockGoldSql(Map.of("5", "   "));

        EvalCaseSlReferencesResponse response =
                service.extractReferences(VERSION_ID, List.of(5));

        EvalRefs refs = response.getReferences().get(5);
        assertThat(refs.getError()).isNull();
        verify(evalCaseSqlAnalyzer, never()).createShared(anyLong());
        verify(sqlAnalysis, never()).analyze(anyString(), anyBoolean());
    }

    @Test
    void extractReferences_noGoldButPredGiven_stillAnalyzesPred() {
        // Given — gold 없이 저작된 케이스(되묻기 기대 등)인데 실행 결과로 pred SQL 이 나왔다.
        Integer evalCaseId = 5;
        String predSql = "SELECT amt FROM sales";
        mockGoldSql(Map.of());
        mockSharedClient();
        stubAnalyze(predSql, fakeAnalysis(List.of("sales"), List.of(column("sales", "amt"))));

        // When
        EvalCaseSlReferencesResponse response = service.extractReferences(
                VERSION_ID, List.of(evalCaseId), Map.of(evalCaseId, List.of(predSql)));

        // Then — gold 가 없다고 pred 색까지 잃지 않는다. "SQL 을 낼 자리가 아닌데 냈다" 가 정확히
        // 들여다볼 가치가 있는 경우라, 그 SQL 이 무엇을 참조하는지는 계속 보여야 한다.
        EvalRefs refs = response.getReferences().get(evalCaseId);
        assertThat(refs.getError()).isNull();
        assertThat(refs.getTables()).isEmpty();
        assertThat(refs.getPredRefs()).isNotNull();
        assertThat(refs.getPredRefs().getTables()).containsExactly("sales");
    }

    @Test
    void extractReferences_goldSqlUnparseable_fillsErrorInsteadOfEmptyRefs() {
        // Given — 읽히지 않는 gold SQL. 분석기는 예외를 던지지 않고 valid=false 를 돌려준다.
        Integer evalCaseId = 11;
        String goldSql = "SELECT WHERE use_dt >= '20240101'";
        mockGoldSql(Map.of("11", goldSql));
        mockSharedClient();
        stubAnalyze(goldSql, AnalysisFixtures.unreadable("Expected table name at line 1"));

        // When
        EvalCaseSlReferencesResponse response = service.extractReferences(VERSION_ID, List.of(evalCaseId));

        // Then — 빈 refs + error. error 가 비면 gold 없음(정상)과 파싱 실패가 화면에서 같아진다.
        EvalRefs refs = response.getReferences().get(evalCaseId);
        assertThat(refs.getError()).contains("Expected table name");
        assertThat(refs.getTables()).isEmpty();
        assertThat(refs.getColumns()).isEmpty();
    }

    @Test
    void extractReferences_predSqlUnparseable_fillsPredError() {
        // Given — gold 는 읽히고 pred 만 읽히지 않는다.
        Integer evalCaseId = 11;
        String goldSql = "SELECT amt FROM sales";
        String predSql = "SELEC amt FROM sales";
        mockGoldSql(Map.of("11", goldSql));
        mockSharedClient();
        stubAnalyze(goldSql, fakeAnalysis(List.of("sales"), List.of(column("sales", "amt"))));
        stubAnalyze(predSql, AnalysisFixtures.unreadable("Unexpected token SELEC"));

        // When
        EvalCaseSlReferencesResponse response = service.extractReferences(
                VERSION_ID, List.of(evalCaseId), Map.of(evalCaseId, List.of(predSql)));

        // Then — gold 색은 그대로 나오고 실패는 pred 자리에만 붙는다.
        EvalRefs refs = response.getReferences().get(evalCaseId);
        assertThat(refs.getError()).isNull();
        assertThat(refs.getTables()).containsExactly("sales");
        assertThat(refs.getPredRefs().getError()).contains("Unexpected token SELEC");
        assertThat(refs.getPredRefs().getTables()).isEmpty();
    }

    // ── 저장 전 Gold SQL ───────────────────────────────

    @Test
    void analyzeDrafts_unreadableDraft_returnsErrorInRequestOrder() {
        // Given — 저장소에 없는, 편집 중인 Gold SQL 들. 가운데는 비었고 마지막은 읽히지 않는다.
        String readable = "SELECT amt FROM sales";
        String unreadable = "SELEC amt FROM sales";
        mockSharedClient();
        stubAnalyze(readable, fakeAnalysis(List.of("sales"), List.of(column("sales", "amt"))));
        stubAnalyze(unreadable, AnalysisFixtures.unreadable("Unexpected token SELEC"));

        // When
        List<EvalRefs> drafts = service.analyzeDrafts(VERSION_ID, List.of(readable, " ", unreadable));

        // Then
        assertThat(drafts).hasSize(3);
        assertThat(drafts.get(0).getError()).isNull();
        assertThat(drafts.get(0).getTables()).containsExactly("sales");
        assertThat(drafts.get(1).getError()).isNull();
        assertThat(drafts.get(2).getError()).contains("Unexpected token SELEC");
        verify(textStoreService, never()).readBatchMultiField(any(TextStoreEntityType.class), any(), any());
    }

    @Test
    void analyzeDrafts_nullVersionId_throwsInvalidInput() {
        assertThatThrownBy(() -> service.analyzeDrafts(null, List.of("SELECT 1")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("versionId");
    }

    // ── 입력 정규화 ────────────────────────────────────

    @Test
    void extractReferences_nullEvalCaseIdEntry_isSkipped() {
        // Given — null evalCaseId 가 list 에 섞여있어도 NPE 없이 통과
        mockGoldSql(Map.of("1", "SELECT 1"));
        mockSharedClient();
        when(sqlAnalysis.analyze(anyString(), eq(false)))
                .thenReturn(fakeAnalysis(List.of(), List.of()));

        ArrayList<Integer> ids = new ArrayList<>();
        ids.add(1);
        ids.add(null);

        EvalCaseSlReferencesResponse response = service.extractReferences(VERSION_ID, ids);

        assertThat(response.getReferences()).containsOnlyKeys(1);
    }

    // ── helpers ───────────────────────────────────────

    private void mockGoldSql(Map<String, String> goldSqlMap) {
        Map<String, Map<String, String>> textMap = new HashMap<>();
        goldSqlMap.forEach((id, gold) -> {
            Map<String, String> fields = new HashMap<>();
            fields.put("goldSql", gold);
            textMap.put(id, fields);
        });
        when(textStoreService.readBatchMultiField(any(TextStoreEntityType.class), any(), any()))
                .thenReturn(textMap);
    }

    private void mockSharedClient() {
        when(evalCaseSqlAnalyzer.createShared(VERSION_ID)).thenReturn(sqlAnalysis);
    }

    private void stubAnalyze(String sql, AnalyzeSqlResult result) {
        when(sqlAnalysis.analyze(eq(sql), eq(false))).thenReturn(result);
    }

    private AnalyzeSqlResult fakeAnalysis(List<String> tables, List<SqlReferences.ColumnRef> columns) {
        return AnalysisFixtures.analyzed()
                .tables(tables.toArray(new String[0]))
                .columns(columns.toArray(new SqlReferences.ColumnRef[0]))
                .build();
    }

    private SqlReferences.ColumnRef column(String table, String column) {
        return AnalysisFixtures.col(table, column);
    }
}
