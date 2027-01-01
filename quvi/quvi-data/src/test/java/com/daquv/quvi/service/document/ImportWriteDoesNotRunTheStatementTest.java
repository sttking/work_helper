package com.daquv.quvi.service.document;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.dto.document.DocumentQueryDtos;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DocumentQueryRepository;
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
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 가져오기의 쓰기 단계는 고객 DB 에 문장을 내지 않는다. 시험 실행은 그 앞에서 따로 돌고, 쓰기는 그
 * 결과로 판정·저장만 한다.
 *
 * <p>#2944: 가져오기가 Document Query 마다 sample·전체 열거·앞 문서 읽기를 가져오기 트랜잭션 안에서 돌려, 느린 고객 DB
 * 에서 quvi DB 연결과 이미 잡은 잠금이 그 지연 내내 붙들렸다.
 */
class ImportWriteDoesNotRunTheStatementTest {

    private static final long UNIVERSE = 1L;
    private static final long SOURCE = 100L;
    private static final long QUERY = 9L;
    private static final long BRANCH = 200L;
    private static final String SQL = "SELECT id AS doc_key, text AS body FROM t";

    private final DocumentQueryReader reader = mock(DocumentQueryReader.class);
    private final DocumentQueryRepository queryRepository = mock(DocumentQueryRepository.class);
    private DocumentQueryService service;

    @BeforeEach
    void setUp() throws Exception {
        UniverseSourceRepository sourceRepository = mock(UniverseSourceRepository.class);
        when(sourceRepository.findById(SOURCE)).thenReturn(Optional.of(
                UniverseSource.builder().universeId(UNIVERSE).sourceKind(UniverseSourceKind.DB).sourceId(10L).build()));
        UniverseService universeService = mock(UniverseService.class);
        when(universeService.dbConnectionForBinding(SOURCE)).thenReturn(Optional.of(DbSource.builder().build()));

        DocumentQuery existing = DocumentQuery.builder().id(QUERY).ref(QUERY).universeId(UNIVERSE).versionId(BRANCH)
                .universeSourceId(SOURCE).name("thread").description("상담 스레드").keyColumns("doc_key")
                .hasUpdatedAt(false).operatorUserId("curator").build();
        when(queryRepository.findByVersionIdAndRef(BRANCH, QUERY)).thenReturn(Optional.of(existing));
        when(queryRepository.findByVersionIdAndName(anyLong(), anyString())).thenReturn(Optional.of(existing));

        DocumentVersions versions = mock(DocumentVersions.class);
        when(versions.resolve(anyLong(), any())).thenReturn(BRANCH);
        DocumentQueryWarnings warnings = mock(DocumentQueryWarnings.class);
        when(warnings.of(any(), any(), any(), any(), any())).thenReturn(List.of());

        service = new DocumentQueryService(queryRepository, mock(DocumentSet.class), mock(DocumentEntries.class),
                versions, mock(VersionWriteGuard.class), sourceRepository, universeService,
                mock(TextStoreService.class), mock(DesignatedOperator.class), reader, warnings,
                mock(DocumentMaskingGuard.class), mock(DocumentReconcileService.class),
                mock(PlatformTransactionManager.class), 100);

        when(reader.sample(any(), anyString(), anyString(), anyInt()))
                .thenReturn(new DocumentQueryReader.Rows(List.of("doc_key", "body"), List.of(), false));
        when(reader.enumerate(any(DbSource.class), anyString(), anyString(), any(), anyBoolean(), anyInt()))
                .thenReturn(new DocumentQueryReader.Enumeration(
                        List.of(new DocumentQueryReader.Listed(List.of(1), 1, null)), false, 0));
        when(reader.document(any(DbSource.class), anyString(), anyString(), any(), any()))
                .thenReturn(new DocumentQueryReader.Rows(List.of("doc_key", "body"),
                        List.<Object[]>of(new Object[]{1, "본문"}), false));
    }

    @Test
    @DisplayName("시험 실행을 먼저 돌려 두면 쓰기는 고객 DB 가 응답하지 않아도 선다")
    void theWriteStepUsesTheProbeAndNotTheCustomerDb() throws Exception {
        DocumentQueryService.Probe probe = service.probeForImport(UNIVERSE, request(SQL), "curator");
        customerDbStopsAnswering();

        DocumentQueryDtos.SaveResult result = service.importQuery(UNIVERSE, BRANCH, request(SQL), "curator", probe);

        assertThat(result.saved()).isTrue();
        assertThat(result.preview().keyColumns()).containsExactly("doc_key");
        assertThat(result.preview().samples()).as("앞 문서는 시험 실행 때 읽은 것이다").singleElement()
                .satisfies(sample -> assertThat(sample.error()).isNull());
    }

    @Test
    @DisplayName("다른 문장으로 돈 시험 실행으로는 저장하지 않는다")
    void aProbeOfAnotherStatementIsNotUsed() throws Exception {
        DocumentQueryService.Probe probe = service.probeForImport(UNIVERSE, request(SQL), "curator");
        customerDbStopsAnswering();

        assertThatThrownBy(() -> service.importQuery(UNIVERSE, BRANCH,
                request("SELECT id AS doc_key, memo AS body FROM t"), "curator", probe))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("시험 실행");
    }

    private void customerDbStopsAnswering() throws Exception {
        IOException down = new IOException("customer DB timed out");
        when(reader.sample(any(), anyString(), anyString(), anyInt())).thenThrow(down);
        when(reader.enumerate(any(DbSource.class), anyString(), anyString(), any(), anyBoolean(), anyInt()))
                .thenThrow(down);
        when(reader.document(any(DbSource.class), anyString(), anyString(), any(), any())).thenThrow(down);
    }

    private static DocumentQueryDtos.SaveRequest request(String sql) {
        return new DocumentQueryDtos.SaveRequest("thread", "상담 스레드", sql, SOURCE, "curator", true);
    }
}
