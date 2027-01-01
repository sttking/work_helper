package com.daquv.quvi.service.document;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.dto.document.DocumentQueryDtos;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.universe.UniverseService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 등록이 Masking·키 이름 때문에 거절할 문장은 시험 실행도 고객 DB 에 내지 않는다. 문서 텍스트는
 * 가리지 않으므로, 돌리면 앞 문서에 그 값이 그대로 보인다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>Masking 이 걸린 컬럼을 읽는 문장의 시험 실행은 거절되고 고객 DB 를 읽지 않는다.</li>
 *   <li>키 이름이 걸린 컬럼을 조건에만 써도 시험 실행은 거절되고 고객 DB 를 읽지 않는다.</li>
 *   <li>둘 다 걸리지 않은 컬럼만 읽는 문장은 시험 실행이 앞 문서를 보인다.</li>
 * </ul>
 *
 * Rule: DOC-C7
 */
class TrialRunRefusesWhatRegistrationRefusesTest {

    private static final long UNIVERSE = 1L;
    private static final long SOURCE = 100L;
    private static final long BRANCH = 200L;
    private static final long TABLE_ID = 3L;

    private final DocumentQueryReader reader = mock(DocumentQueryReader.class);
    private DocumentQueryService service;

    @BeforeEach
    void setUp() throws Exception {
        UniverseSourceRepository sourceRepository = mock(UniverseSourceRepository.class);
        when(sourceRepository.findById(SOURCE)).thenReturn(Optional.of(
                UniverseSource.builder().universeId(UNIVERSE).sourceKind(UniverseSourceKind.DB).sourceId(10L).build()));
        UniverseService universeService = mock(UniverseService.class);
        when(universeService.dbConnectionForBinding(SOURCE)).thenReturn(Optional.of(
                DbSource.builder().dbType(DbType.POSTGRESQL).build()));

        SemanticTable table = SemanticTable.builder().versionId(BRANCH).universeSourceId(SOURCE).name("emp")
                .tableName("emp").build();
        ReflectionTestUtils.setField(table, "tableId", TABLE_ID);
        SemanticTableRepository tableRepository = mock(SemanticTableRepository.class);
        when(tableRepository.findAllByVersionIdAndTableNameIgnoreCase(BRANCH, "emp")).thenReturn(List.of(table));
        SemanticColumnRepository columnRepository = mock(SemanticColumnRepository.class);
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(BRANCH, TABLE_ID)).thenReturn(List.of(
                column("memo").build(),
                column("ssn").maskLevel(MaskLevel.HIDE_FROM_USERS).build(),
                column("acct_no").encKey("acct.acct_no").build()));
        DocumentQueryRepository queryRepository = mock(DocumentQueryRepository.class);
        TextStoreService textStoreService = mock(TextStoreService.class);
        DocumentMaskingGuard maskingGuard = new DocumentMaskingGuard(tableRepository, columnRepository,
                queryRepository, universeService, textStoreService);

        DocumentVersions versions = mock(DocumentVersions.class);
        when(versions.resolve(anyLong(), any())).thenReturn(BRANCH);
        DocumentQueryWarnings warnings = mock(DocumentQueryWarnings.class);
        when(warnings.of(any(), any(), any(), any(), any())).thenReturn(List.of());

        service = new DocumentQueryService(queryRepository, mock(DocumentSet.class), mock(DocumentEntries.class),
                versions, mock(VersionWriteGuard.class), sourceRepository, universeService, textStoreService,
                mock(DesignatedOperator.class), reader, warnings, maskingGuard, mock(DocumentReconcileService.class),
                mock(PlatformTransactionManager.class), 100);
    }

    @Test
    @DisplayName("Masking 이 걸린 컬럼을 읽는 문장의 시험 실행은 거절되고 고객 DB 를 읽지 않는다")
    void aStatementReadingAMaskedColumnIsNotTrialRun() {
        assertThatThrownBy(() -> trialRun("SELECT id AS doc_key, ssn AS body FROM emp"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("emp.ssn");
        verifyNoInteractions(reader);
    }

    @Test
    @DisplayName("키 이름이 걸린 컬럼을 조건에만 써도 시험 실행은 거절되고 고객 DB 를 읽지 않는다")
    void aStatementReadingAKeyedColumnIsNotTrialRun() {
        assertThatThrownBy(() -> trialRun("SELECT id AS doc_key, memo AS body FROM emp WHERE acct_no = 'x'"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("emp.acct_no");
        verifyNoInteractions(reader);
    }

    @Test
    @DisplayName("둘 다 걸리지 않은 컬럼만 읽는 문장은 시험 실행이 앞 문서를 보인다")
    void aStatementReadingNeitherIsTrialRun() throws Exception {
        when(reader.sample(any(), anyString(), anyString(), anyInt()))
                .thenReturn(new DocumentQueryReader.Rows(List.of("doc_key", "body"), List.of(), false));
        when(reader.enumerate(any(DbSource.class), anyString(), anyString(), any(), anyBoolean(), anyInt()))
                .thenReturn(new DocumentQueryReader.Enumeration(
                        List.of(new DocumentQueryReader.Listed(List.of(1), 1, null)), false, 0));
        when(reader.document(any(DbSource.class), anyString(), anyString(), any(), any()))
                .thenReturn(new DocumentQueryReader.Rows(List.of("doc_key", "body"),
                        List.<Object[]>of(new Object[]{1, "메모"}), false));

        DocumentQueryDtos.Preview preview = trialRun("SELECT id AS doc_key, memo AS body FROM emp");

        assertThat(preview.samples()).singleElement().satisfies(s -> assertThat(s.body()).contains("메모"));
    }

    private DocumentQueryDtos.Preview trialRun(String sql) {
        return service.preview(UNIVERSE, BRANCH,
                new DocumentQueryDtos.SaveRequest("emp", "직원 메모", sql, SOURCE, null, null), "editor");
    }

    private static SemanticColumn.SemanticColumnBuilder column(String name) {
        return SemanticColumn.builder().versionId(BRANCH).tableId(TABLE_ID).name(name).column(name)
                .visibility(ColumnVisibility.INCLUDED);
    }
}
