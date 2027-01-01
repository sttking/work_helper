package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.federation.federationsql.StatementSplitter;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.dto.codemapping.CollectionResultDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeAutoValue;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.service.sl.SlAnalyzerContext;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 수집은 version 들이 함께 쓰는 수집 값만 쓴다: (1) 읽어 온 행을 이름이 수기 값과 겹쳐도
 * 전부 담고(가리는 것은 읽을 때다), (2) 수기 값(version 의 행)은 읽지도 지우지도 않으며, (3) 그 수집 한 벌의
 * 옛 값을 먼저 비운다. 수기 값을 건드리면 main 에서 누른 수집이 branch 의 정의를 바꾸는 축 교차 쓰기가 된다.
 *
 * Rule: CM-A11, CM-A12, CM-C2, CM-I12, CM-I5, PX-I7, SX-I6, SX-I9, SX-I11
 */
@ExtendWith(MockitoExtension.class)
class CodeMappingCollectionServiceTest {

    @Mock
    private CodeMappingRepository codeMappingRepository;
    @Mock
    private CodeValueRepository codeValueRepository;
    @Mock
    private CodeAutoValueRepository codeAutoValueRepository;
    @Mock
    private CodeMappingStatusService codeMappingStatusService;
    @Mock
    private SqlExecutor sqlExecutor;
    @Mock
    private PhysicalSqlGateway physicalSqlGateway;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock private StatementSourcePlanner sourcePlanner;
    @Mock private FederationSqlRunner federationSqlRunner;
    /** 담당자 판정 — 기본 스텁이 null(=유효)을 내므로 이 테스트의 관심사에서 빠진다. */
    @Mock private DesignatedOperator designatedOperator;
    @Mock private CodeCollectionLog collectionLog;
    @Mock private CodeCollectionRepository codeCollectionRepository;
    /** Masking 설정 — 기본 스텁이 빈 값(=Masking 을 쓰지 않는 배포)이라 미리보기 행이 그대로 나온다. */
    @Mock private AccessShapingService accessShapingService;
    @Mock private UniverseService universeService;
    @Spy private TransactionTemplate transaction = new TransactionTemplate(mock(PlatformTransactionManager.class));

    @InjectMocks
    private CodeMappingCollectionService service;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String OPERATOR = "curator";
    private static final Long MAPPING_ID = 1L;
    private static final Integer DB_CONNECTION_ID = 10;
    private static final Long COLLECTION_ID = 900L;

    private CodeMapping mappingWithQuery(String query) {
        DbSource dbc = DbSource.builder()
                .id((long) DB_CONNECTION_ID)
                .dbType(DbType.POSTGRESQL)
                .build();
        CodeMapping cm = CodeMapping.builder()
                .columnHint("status")
                .collectionQuery(query)
                .collectionOperatorUserId(OPERATOR)
                .universeId(dbc.getId())
                .build();
        ReflectionTestUtils.setField(cm, "id", MAPPING_ID);
        return cm;
    }

    /** 물리 문장 관문 통과 — 검증은 그 관문의 책임이고 여기 관심사는 수집 결과의 조립이다. */
    private void stubGate() {
        when(physicalSqlGateway.unshaped(anyString(), any(), anyString(), anyString()))
                .thenAnswer(inv -> ExecutableSqlFixtures.of(inv.getArgument(0)));
    }

    private SqlResult queryRows(List<String[]> rows) {
        List<Object[]> data = new ArrayList<>();
        for (String[] row : rows) {
            data.add(new Object[]{row[0], row[1]});
        }
        return new SqlResult(
                List.of(new ColumnHeader("name", ColumnType.VARCHAR),
                        new ColumnHeader("code_value", ColumnType.VARCHAR)),
                data);
    }

    private static final DbSource CONNECTION =
            DbSource.builder().id((long) DB_CONNECTION_ID).dbType(DbType.POSTGRESQL).build();

    /** 수집 쿼리가 읽는 테이블이 한 소스에 있다고 유도된 상태. */
    private void stubSingleSource() {
        when(sourcePlanner.plan(anyString(), any(), any(), any()))
                .thenReturn(new StatementSourcePlanner.Single(CONNECTION));
    }

    private void stubExec(List<String[]> rows) {
        stubSingleSource();
        stubGate();
        when(sqlExecutor.execute(any(), any(DbSource.class), any(), any(), any()))
                .thenReturn(queryRows(rows));
    }

    /**
     * 담당자가 유효하지 않으면 수집은 실패로 끝나고 그 사실이 수집 상태에 남는다 — 다른 신원으로
     * 우회해 실행하지 않는다. 조용히 0건으로 끝내면 "사전이 비었다" 와 "돌지 않았다" 가 같은 모양이
     * 되어, 운영자는 수집 문장을 고치며 없는 버그를 찾는다.
     */
    @Test
    @DisplayName("collect: 담당자가 무효면 실행하지 않고 그 사유를 수집 상태에 남긴다")
    void collect_withoutAValidOperator_failsAndSaysWhy() {
        CodeMapping cm = mappingWithQuery("SELECT name, code_value FROM dict");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        stubSingleSource();
        when(designatedOperator.rejectionFor(OPERATOR))
                .thenReturn("담당자 '" + OPERATOR + "' 가 더 이상 유효하지 않아 실행하지 않았습니다.");

        assertThatThrownBy(() -> service.collect(MAPPING_ID))
                .isInstanceOf(BusinessException.class);

        verify(sqlExecutor, never()).execute(any(), any(DbSource.class), any(), any(), any());
        verify(codeMappingStatusService).updateCollectionStatus(eq(COLLECTION_ID), eq("failed"),
                contains("유효하지 않아"));
    }

    /**
     * incident 2026-10-03 — 직접 입력 매핑(수집 쿼리 없음)에 Collect 를 누르면 수집 상태가 failed 로
     * 덮여, 값이 멀쩡한 매핑이 목록에서 망가진 것으로 보였다.
     */
    @Test
    @DisplayName("collect: 수집 쿼리가 없는 매핑은 실패로 답하되 수집 상태를 건드리지 않는다")
    void collect_withoutAQuery_leavesTheStatusAlone() {
        CodeMapping cm = mappingWithQuery(null);
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));

        CollectionResultDto result = service.collect(MAPPING_ID);

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getMessage()).isNotBlank();
        verifyNoInteractions(codeMappingStatusService);
        verifyNoInteractions(codeAutoValueRepository);
    }

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("collect: 수기 값과 이름이 겹치는 행도 수집 값으로 담는다 — 수기 값은 건드리지 않는다")
    void collect_keepsEveryRow_andNeverTouchesManualValues() {
        CodeMapping cm = mappingWithQuery("SELECT name, code_value FROM dict");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        stubExec(List.of(new String[]{"서울", "11"}, new String[]{"부산", "21"}, new String[]{"대구", "22"}));
        when(codeValueRepository.countByCodeMappingId(MAPPING_ID)).thenReturn(1L);

        CollectionResultDto result = service.collect(MAPPING_ID);

        ArgumentCaptor<List<CodeAutoValue>> captor = ArgumentCaptor.forClass(List.class);
        verify(codeAutoValueRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).extracting(CodeAutoValue::getName)
                .containsExactlyInAnyOrder("서울", "부산", "대구");
        assertThat(captor.getValue()).extracting(CodeAutoValue::getCollectionId).containsOnly(COLLECTION_ID);
        verify(codeValueRepository, never()).saveAll(any());
        verify(codeValueRepository, never()).deleteByCodeMappingId(any());
        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getCollectedCount()).isEqualTo(3);
        assertThat(result.getPreservedManualCount()).isEqualTo(1);
    }

    /**
     * incident 2026-09 — Oracle 이 코드 10 을 {@code 1E+1}(scale&lt;0 BigDecimal)로 주면 글자로 바꿔 "1E+1" 로 담겼다. 역라벨은 셀을
     * "10" 으로 읽으므로 사전에 못 닿았다. 숫자 코드는 평문 표기로 담기고, 이름 칸은 건드리지 않는다.
     */
    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("collect: 0 으로 끝나는 숫자 코드(1E+1)는 평문 \"10\" 으로 담는다")
    void collect_storesANumericCodeInPlainNotation() {
        CodeMapping cm = mappingWithQuery("SELECT name, code_value FROM dict");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        stubSingleSource();
        stubGate();
        when(sqlExecutor.execute(any(), any(DbSource.class), any(), any(), any())).thenReturn(new SqlResult(
                List.of(new ColumnHeader("name", ColumnType.VARCHAR), new ColumnHeader("code_value", ColumnType.DECIMAL)),
                List.<Object[]>of(new Object[]{"접수", new BigDecimal("1E+1")}, new Object[]{"검토", new BigDecimal("11")},
                        new Object[]{"승인", new BigDecimal("2E+1")})));

        service.collect(MAPPING_ID);

        ArgumentCaptor<List<CodeAutoValue>> captor = ArgumentCaptor.forClass(List.class);
        verify(codeAutoValueRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).extracting(CodeAutoValue::getName, CodeAutoValue::getCodeValue)
                .containsExactlyInAnyOrder(tuple("접수", "10"), tuple("검토", "11"), tuple("승인", "20"));
    }

    /**
     * incident 2026-12-31 (#11589) — 이름이 빈 행이 담겨 그 코드의 셀이 빈칸으로 바뀌고, zero-width 가 섞인 이름은 화면에서 같아
     * 보이는데 물으면 찾지 못했다. 코드는 다듬지 않는다: 사전의 코드는 DB 셀과 글자가 같아야 조건에도 라벨에도 닿는다.
     */
    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("collect: 이름은 수기 등록과 같이 다듬고 빈 이름은 건너뛴다 — 코드는 DB 가 준 글자 그대로 담는다")
    void collect_cleansNames_andKeepsCodesAsTheDatabaseHoldsThem() {
        CodeMapping cm = mappingWithQuery("SELECT name, code_value FROM dict");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        stubExec(List.of(new String[]{"서\u200B울", "11"}, new String[]{"\u00A0부산\uFEFF", "21"},
                new String[]{"", "31"}, new String[]{" \u200B", "41"},
                new String[]{"대구", "2\u200B2"}, new String[]{"미지정", ""}, new String[]{"광\t주", "24"}));

        CollectionResultDto result = service.collect(MAPPING_ID);

        ArgumentCaptor<List<CodeAutoValue>> captor = ArgumentCaptor.forClass(List.class);
        verify(codeAutoValueRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).extracting(CodeAutoValue::getName, CodeAutoValue::getCodeValue)
                .containsExactly(tuple("서울", "11"), tuple("부산", "21"), tuple("대구", "2\u200B2"),
                        tuple("미지정", ""), tuple("광\t주", "24"));
        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getCollectedCount()).isEqualTo(5);
    }

    /**
     * 교체가 커밋된 뒤 상태·기록 쓰기가 실패해도 담긴 값은 이미 새 것이다 — Universe 변경을 알리지 않으면 이 인스턴스는 옛 코드를
     * 항목 수명이 다할 때까지 내보낸다.
     */
    @Test
    @DisplayName("collect: 수집 값 교체가 커밋된 뒤 상태 쓰기가 실패해도 Universe 변경을 알린다")
    void collect_publishesTheUniverseChange_evenWhenTheStatusWriteFailsAfterTheReplacement() {
        CodeMapping cm = mappingWithQuery("SELECT name, code_value FROM dict");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        stubExec(List.<String[]>of(new String[]{"서울", "11"}));
        doThrow(new IllegalStateException("status write failed")).when(codeMappingStatusService)
                .updateCollectionStatus(eq(COLLECTION_ID), eq("success"), anyString());

        assertThatThrownBy(() -> service.collect(MAPPING_ID)).isInstanceOf(BusinessException.class);

        verify(codeAutoValueRepository).saveAll(anyList());
        verify(eventPublisher).publishEvent(new SemanticCacheEvents.UniverseChanged(cm.getUniverseId()));
    }

    /**
     * 열 이름이 틀린 쿼리(별칭 없이 원래 컬럼 이름으로 고른 것)가 "0건 수집 성공" 으로 끝나면, 성공으로 보이는 채
     * 수집 값을 비운다 — 자동 수집이 켜져 있으면 매 회차 그렇다.
     */
    @Test
    @DisplayName("collect: name·code_value 열이 없으면 실패로 남기고 옛 수집 값을 비우지 않는다")
    void collect_withoutTheTwoColumns_failsAndKeepsOldValues() {
        CodeMapping cm = mappingWithQuery("SELECT prdt_nm, prdt_cd FROM dict");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        stubSingleSource();
        stubGate();
        when(sqlExecutor.execute(any(), any(DbSource.class), any(), any(), any())).thenReturn(new SqlResult(
                List.of(new ColumnHeader("prdt_nm", ColumnType.VARCHAR), new ColumnHeader("prdt_cd", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"정기예금", "D1"})));

        assertThatThrownBy(() -> service.collect(MAPPING_ID)).isInstanceOf(BusinessException.class);

        verify(codeAutoValueRepository, never()).deleteByCollectionId(any());
        verify(codeMappingStatusService).updateCollectionStatus(eq(COLLECTION_ID), eq("failed"), contains("code_value"));
    }

    @Test
    @DisplayName("collect: 운영자가 고칠 거절은 4xx 와 그 문장 그대로 응답으로 나가고, 예기치 않은 실패만 5xx 가 된다")
    void collect_aRefusalTheOperatorCanFixReachesTheResponseAsIs() {
        CodeMapping cm = mappingWithQuery("SELECT prdt_nm, prdt_cd FROM dict");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        stubSingleSource();
        stubGate();
        when(sqlExecutor.execute(any(), any(DbSource.class), any(), any(), any())).thenReturn(new SqlResult(
                List.of(new ColumnHeader("prdt_nm", ColumnType.VARCHAR), new ColumnHeader("prdt_cd", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"정기예금", "D1"})));

        assertThatThrownBy(() -> service.collect(MAPPING_ID))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getHttpStatus().is4xxClientError()).isTrue();
                    assertThat(e.getMessage()).contains("code_value");
                });
    }

    /**
     * 읽기 전용 SELECT 가 아닌 수집 쿼리는 누른 사람이 고칠 문장이다 — 예기치 않은 실패(5xx·오류 ID)로 감싸면 이유가 안 보이고,
     * 같은 수집 한 벌을 쓰는 매핑들이 함께 보는 수집 상태에 실패가 남는다.
     */
    @Test
    @DisplayName("collect: 사람이 누른 수집 쿼리가 읽기 전용이 아니면 그 사유로 거절하고 수집 상태·기록에 쓰지 않는다")
    void collect_pressedOnANonSelectQuery_refusesAndWritesNothing() {
        CodeMapping cm = mappingWithQuery("DELETE FROM dict");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        stubSingleSource();
        ReflectionTestUtils.setField(service, "physicalSqlGateway",
                PhysicalSqlGateways.rejecting("Only read-only queries are allowed. Found: DELETE", true));

        assertThatThrownBy(() -> service.collect(MAPPING_ID, OPERATOR))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getHttpStatus().is4xxClientError()).isTrue();
                    assertThat(e.getMessage()).contains("Found: DELETE");
                });

        verify(codeMappingStatusService, never()).updateCollectionStatus(any(), any(), any());
        verifyNoInteractions(collectionLog, sqlExecutor, codeAutoValueRepository);
    }

    @Test
    @DisplayName("collect: 자동 수집의 수집 쿼리가 읽기 전용이 아니면 오류 ID 가 아니라 그 사유로 실패를 남긴다")
    void collect_scheduledOnANonSelectQuery_recordsTheReason() {
        CodeMapping cm = mappingWithQuery("DELETE FROM dict");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        stubSingleSource();
        ReflectionTestUtils.setField(service, "physicalSqlGateway",
                PhysicalSqlGateways.rejecting("Only read-only queries are allowed. Found: DELETE", true));

        assertThatThrownBy(() -> service.collect(MAPPING_ID, null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getHttpStatus().is4xxClientError()).isTrue());

        verify(codeMappingStatusService).updateCollectionStatus(eq(COLLECTION_ID), eq("failed"),
                contains("Found: DELETE"));
        verifyNoInteractions(sqlExecutor, codeAutoValueRepository);
    }

    /**
     * 성공 상태와 기록은 따로 바로 커밋된다 — 수집 값 INSERT 가 그 뒤 커밋에서 실패하면 값은 롤백되는데 화면은
     * 성공이라 하고, 자동 수집은 매 회차 사유 없이 성공으로 남았다. 쓰기가 실패하면 성공은 남지 않고 실패가 남는다.
     */
    @Test
    @DisplayName("collect: 수집 값 쓰기가 실패하면 성공을 남기지 않고 실패와 오류 ID 를 남긴다")
    void collect_whenTheValuesFailToWrite_recordsFailureNotSuccess() {
        CodeMapping cm = mappingWithQuery("SELECT name, code_value FROM dict");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        stubExec(List.<String[]>of(new String[]{"서울", "11"}));
        when(codeAutoValueRepository.saveAll(anyList()))
                .thenThrow(new DataIntegrityViolationException("value too long for column NAME"));

        assertThatThrownBy(() -> service.collect(MAPPING_ID)).isInstanceOf(BusinessException.class);

        verify(codeMappingStatusService, never()).updateCollectionStatus(any(), eq("success"), any());
        // 저장 실패의 원문(드라이버 문구)은 화면 상태에 오르지 않는다 — 정해진 문구와 오류 ID 만 남는다.
        verify(codeMappingStatusService).updateCollectionStatus(eq(COLLECTION_ID), eq("failed"),
                contains("오류 ID"));
        ArgumentCaptor<CodeCollectionLog.Entry> entry = ArgumentCaptor.forClass(CodeCollectionLog.Entry.class);
        verify(collectionLog).append(any(), eq(COLLECTION_ID), entry.capture());
        assertThat(entry.getValue().status()).isEqualTo("failed");
    }

    @Test
    @DisplayName("collect: 컬럼 폭을 넘는 값이 있으면 옛 수집 값을 비우지 않고 그 사유로 실패한다")
    void collect_withAValueWiderThanTheColumn_failsAndKeepsOldValues() {
        CodeMapping cm = mappingWithQuery("SELECT name, code_value FROM dict");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        stubExec(List.of(new String[]{"서울", "11"}, new String[]{"가".repeat(501), "12"}));

        assertThatThrownBy(() -> service.collect(MAPPING_ID)).isInstanceOf(BusinessException.class);

        verify(codeAutoValueRepository, never()).deleteByCollectionId(any());
        verify(codeAutoValueRepository, never()).saveAll(anyList());
        verify(codeMappingStatusService).updateCollectionStatus(eq(COLLECTION_ID), eq("failed"), contains("500바이트"));
    }

    @Test
    @DisplayName("collect: 그 수집 한 벌의 옛 값을 먼저 비우고 넣는다")
    void collect_deletesExistingAutoFirst() {
        CodeMapping cm = mappingWithQuery("SELECT name, code_value FROM dict");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        stubExec(List.<String[]>of(new String[]{"A", "1"}));

        service.collect(MAPPING_ID);

        verify(codeAutoValueRepository).deleteByCollectionId(COLLECTION_ID);
        verify(codeAutoValueRepository).saveAll(anyList());
        verify(codeMappingStatusService).updateCollectionStatus(eq(COLLECTION_ID), eq("success"), anyString());
    }

    /**
     * incident 2026-11-02 — DB 소스를 여럿 든 Universe 에서 수집을 누르면 "소스를 정할 수 없습니다" 로 막혔다.
     * Gold 는 읽는 테이블로 소스를 유도해 돌던 때다. 수집도 같은 유도를 지나, 유도가 서면 그 소스에서 돈다.
     */
    @Test
    @DisplayName("collect: 소스가 여럿인 Universe 에서도 수집 쿼리가 읽는 테이블의 소스에서 돈다")
    void collect_runsOnTheSourceTheQueryReads() {
        CodeMapping cm = mappingWithQuery("SELECT name, code_value FROM dict");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        stubExec(List.<String[]>of(new String[]{"서울", "1"}));

        CollectionResultDto result = service.collect(MAPPING_ID);

        assertThat(result.isSuccess()).isTrue();
        verify(sourcePlanner).plan(eq("SELECT name, code_value FROM dict"), eq(OPERATOR), eq(cm.getUniverseId()), any());
        verify(sqlExecutor).execute(any(), eq(CONNECTION), any(), eq(OPERATOR), any());
    }

    @Test
    @DisplayName("collect: 사람이 누른 수집의 소스를 유도하지 못하면 사유와 함께 거절하고 수집 상태·기록에 쓰지 않는다")
    void collect_whenNoSourceCanBeDerived_rejectsWithoutWritingForAPerson() {
        CodeMapping cm = mappingWithQuery("SELECT name, code_value FROM unknown_table");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(sourcePlanner.plan(anyString(), any(), any(), any()))
                .thenThrow(new IllegalArgumentException("읽는 테이블이 이 Universe 의 Semantic Layer 에 하나도 없어"));

        assertThatThrownBy(() -> service.collect(MAPPING_ID, OPERATOR))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getHttpStatus().is4xxClientError()).isTrue();
                    assertThat(e.getMessage()).contains("소스를 정할 수 없습니다").contains("Semantic Layer 에 하나도 없어");
                });

        verifyNoInteractions(codeMappingStatusService, collectionLog, sqlExecutor, federationSqlRunner);
        verify(codeAutoValueRepository, never()).deleteByCollectionId(any());
    }

    @Test
    @DisplayName("collect: 자동 수집의 소스를 유도하지 못하면 알릴 사람이 없어 그 사유를 수집 상태와 기록에 남긴다")
    void collect_whenNoSourceCanBeDerived_scheduledRecordsTheFailure() {
        CodeMapping cm = mappingWithQuery("SELECT name, code_value FROM unknown_table");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        when(sourcePlanner.plan(anyString(), any(), any(), any()))
                .thenThrow(new IllegalArgumentException("읽는 테이블이 이 Universe 의 Semantic Layer 에 하나도 없어"));

        CollectionResultDto result = service.collect(MAPPING_ID, null);

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getMessage()).contains("소스를 정할 수 없습니다").contains("Semantic Layer 에 하나도 없어");
        verify(codeMappingStatusService).updateCollectionStatus(eq(COLLECTION_ID), eq("failed"), contains("소스를 정할 수 없습니다"));
        verifyNoInteractions(sqlExecutor, federationSqlRunner);
        verify(codeAutoValueRepository, never()).deleteByCollectionId(any());
    }

    /**
     * 소스가 서브쿼리 단위로 갈린 수집 쿼리는 Gold 와 같은 분할 실행기가 돌린다. 조각은 수집과 같은 물리 문장 관문을
     * 담당자의 권한으로 지나고, 합친 결과에는 코드값 라벨링을 걸지 않는다 — 긁어 오는 것이 코드값 자체이기 때문이다.
     */
    @Test
    @DisplayName("collect: 소스가 갈린 수집 쿼리는 조각마다 담당자 권한의 물리 문장 관문을 지나 분할 실행기가 돌린다")
    void collect_spanningSources_runsEachFragmentThroughThePhysicalGateAsTheOperator() {
        CodeMapping cm = mappingWithQuery("WITH a AS (SELECT 1), b AS (SELECT 2) SELECT name, code_value FROM a, b");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        FederationSqlRunner.Prepared prepared = new FederationSqlRunner.Prepared(
                new StatementSplitter.Plan(List.of(), "SELECT name, code_value FROM a"), java.util.Map.of());
        when(sourcePlanner.plan(anyString(), any(), any(), any()))
                .thenReturn(new StatementSourcePlanner.FederationSql(prepared));
        when(federationSqlRunner.run(eq(prepared), any(), eq(OPERATOR), anyString(), eq("수집 쿼리"), any(), eq(false)))
                .thenReturn(new FederationSqlRunner.Run(queryRows(List.<String[]>of(new String[]{"영천", "4"})),
                        java.util.Set.of(), List.of(), false, "SELECT 1"));
        stubGate();

        CollectionResultDto result = service.collect(MAPPING_ID);

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getCollectedCount()).isEqualTo(1);
        verify(sqlExecutor, never()).execute(any(), any(DbSource.class), any(), any(), any());

        ArgumentCaptor<FederationSqlRunner.FragmentGate> gate =
                ArgumentCaptor.forClass(FederationSqlRunner.FragmentGate.class);
        verify(federationSqlRunner).run(eq(prepared), any(), eq(OPERATOR), anyString(), eq("수집 쿼리"), gate.capture(),
                eq(false));
        DbSource other = DbSource.builder().id(77L).dbType(DbType.ORACLE).build();
        FederationSqlRunner.Gated gated = gate.getValue().gate("SELECT cd FROM t", other);
        assertThat(gated.runOn()).isSameAs(other);
        verify(physicalSqlGateway).unshaped(eq("SELECT cd FROM t"), eq(other), anyString(), eq(OPERATOR));
    }

    @Test
    @DisplayName("preview: 소스가 여럿이어도 읽는 테이블의 소스에서 돌고, 유도하지 못하면 사유와 함께 거부한다")
    void preview_followsTheStatementSource_andRefusesWithAReason() {
        stubSingleSource();
        stubGate();
        when(sqlExecutor.execute(any(), any(DbSource.class), any(), any(), any()))
                .thenReturn(queryRows(List.<String[]>of(new String[]{"서울", "1"})));

        assertThat(service.preview(5L, null, "SELECT name, code_value FROM dict", OPERATOR).getRowCount()).isEqualTo(1);

        when(sourcePlanner.plan(anyString(), any(), any(), any()))
                .thenThrow(new IllegalArgumentException("읽는 테이블이 이 Universe 의 Semantic Layer 에 하나도 없어"));
        assertThatThrownBy(() -> service.preview(5L, null, "SELECT name, code_value FROM nope", OPERATOR))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("소스를 정할 수 없습니다");
    }

    /**
     * Branch 에서 Semantic Layer 테이블을 더하거나 다른 소스로 옮긴 뒤의 수집 쿼리는 그 Branch 에서만 소스가 선다. 수집이
     * 매핑의 version 으로 소스를 유도하므로 미리보기도 같은 version 으로 유도한다 — active main 으로 유도하면 미리보기는
     * 거부하는데 수집은 되거나, 다른 소스에서 돈다.
     */
    @Test
    @DisplayName("preview: 매핑이 편집되는 version 으로 소스를 유도한다 — active main 의 Semantic Layer 가 아니다")
    void preview_derivesTheSourceFromTheVersionTheMappingIsEditedIn() {
        Long branch = 42L;
        String query = "SELECT name, code_value FROM branch_only_dict";
        when(sourcePlanner.plan(eq(query), any(), eq(5L), eq(branch)))
                .thenReturn(new StatementSourcePlanner.Single(CONNECTION));
        when(sourcePlanner.plan(eq(query), any(), eq(5L), isNull()))
                .thenThrow(new IllegalArgumentException("읽는 테이블이 이 Universe 의 Semantic Layer 에 하나도 없어"));
        stubGate();
        when(sqlExecutor.execute(any(), eq(CONNECTION), any(), any(), any()))
                .thenReturn(queryRows(List.<String[]>of(new String[]{"서울", "1"})));

        assertThat(service.preview(5L, branch, query, OPERATOR).getRowCount()).isEqualTo(1);
        assertThatThrownBy(() -> service.preview(5L, null, query, OPERATOR))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("소스를 정할 수 없습니다");
    }

    /**
     * 셰이핑 밖에 서는 근거는 그 자리에서 참이어야 한다. 미리보기의 행은 누른 사람에게 가므로 "사람에게 돌려주지 않는다" 는
     * 수집의 근거를 함께 쓰면 그 자리에서 거짓이 되고, 거짓이 됐다는 것도 드러나지 않는다.
     */
    @Test
    @DisplayName("preview: 행이 사람에게 가는 미리보기는 수집과 다른, 제 근거로 셰이핑 밖에 선다")
    void preview_recordsAReasonOfItsOwn_notCollections() {
        CodeMapping cm = mappingWithQuery("SELECT name, code_value FROM dict");
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        stubExec(List.<String[]>of(new String[]{"서울", "1"}));

        service.collect(MAPPING_ID);
        service.preview(5L, null, "SELECT name, code_value FROM dict", OPERATOR);

        ArgumentCaptor<String> reasons = ArgumentCaptor.forClass(String.class);
        verify(physicalSqlGateway, times(2))
                .unshaped(anyString(), any(), reasons.capture(), anyString());
        assertThat(reasons.getAllValues().get(1)).isNotBlank().isNotEqualTo(reasons.getAllValues().get(0));
    }
}
