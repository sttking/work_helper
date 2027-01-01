package com.daquv.quvi.service.document;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.dto.document.DocumentQueryDtos;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sl.branch.SlBranchActivity;
import com.daquv.quvi.service.sl.branch.SlBranchWriters;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Document Query 의 등록·수정·거두기는 쓰는 그 순간에도 쓸 수 있는 Branch 에만 쓴다. 시험 실행이 고객 DB 에
 * 가 있는 동안 PR 이 열리거나 Branch 가 병합·닫히면 아무것도 쓰지 않고 거절한다.
 *
 * Rule: SV-I5
 */
class DocumentQueryWriteRechecksTheBranchTest {

    private static final long UNIVERSE = 1L;
    private static final long SOURCE = 100L;
    private static final long QUERY = 9L;
    private static final long BRANCH = 200L;
    private static final String SQL = "SELECT id AS doc_key, text AS body FROM t";

    private final DocumentQueryReader reader = mock(DocumentQueryReader.class);
    private final DocumentQueryRepository queryRepository = mock(DocumentQueryRepository.class);
    private final TextStoreService textStoreService = mock(TextStoreService.class);
    private final DocumentReconcileService reconcileService = mock(DocumentReconcileService.class);
    private final LayerVersion branch = LayerVersion.builder().universeId(UNIVERSE).branchName("fix-docs")
            .status(LayerVersionStatus.ACTIVE).build();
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
                .hasUpdatedAt(false).operatorUserId("editor").build();
        when(queryRepository.findByVersionIdAndRef(BRANCH, QUERY)).thenReturn(Optional.of(existing));
        when(queryRepository.findByVersionIdAndName(anyLong(), anyString())).thenReturn(Optional.empty());
        when(textStoreService.read(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(QUERY),
                DocumentQueryReader.FIELD_SQL)).thenReturn(SQL);

        DocumentSet documentSet = mock(DocumentSet.class);
        when(documentSet.of(any(DocumentQuery.class))).thenReturn(List.of());
        when(reconcileService.documentsOf(any())).thenReturn(List.of());
        DocumentVersions versions = mock(DocumentVersions.class);
        when(versions.resolve(anyLong(), any())).thenReturn(BRANCH);
        DocumentQueryWarnings warnings = mock(DocumentQueryWarnings.class);
        when(warnings.of(any(), any(), any(), any(), any())).thenReturn(List.of());

        LayerVersionRepository layerVersionRepository = mock(LayerVersionRepository.class);
        when(layerVersionRepository.findById(BRANCH)).thenReturn(Optional.of(branch));
        VersionWriteGuard guard = new VersionWriteGuard(layerVersionRepository, mock(SlBranchWriters.class),
                mock(SlBranchActivity.class));

        service = new DocumentQueryService(queryRepository, documentSet, mock(DocumentEntries.class), versions,
                guard, sourceRepository, universeService, textStoreService,
                mock(DesignatedOperator.class), reader, warnings, mock(DocumentMaskingGuard.class), reconcileService,
                mock(PlatformTransactionManager.class), 100);

        when(reader.enumerate(any(DbSource.class), anyString(), anyString(), any(), anyBoolean(), anyInt()))
                .thenReturn(new DocumentQueryReader.Enumeration(
                        List.of(new DocumentQueryReader.Listed(List.of(1), 1, null)), false, 0));
        when(reader.document(any(DbSource.class), anyString(), anyString(), any(), any()))
                .thenReturn(new DocumentQueryReader.Rows(List.of("doc_key", "body"),
                        List.<Object[]>of(new Object[]{1, "본문"}), false));
    }

    @Test
    @DisplayName("시험 실행 중 PR 이 열린 Branch 에는 새 Document Query 를 쓰지 않는다")
    void createRefusedWhenAPullRequestOpensDuringTheTrialRun() throws Exception {
        whileTheStatementRuns(() -> branch.openPullRequest("문서 정리", null, "approver", null));

        assertThatThrownBy(() -> service.create(UNIVERSE, BRANCH, request(), "editor"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getExceptionMessage())
                        .isEqualTo(ExceptionMessage.PR_OPEN_VERSION_NOT_WRITABLE));
        verify(queryRepository, never()).save(any(DocumentQuery.class));
        verify(textStoreService, never()).write(any(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("시험 실행 중 병합된 Branch 의 Document Query 는 고쳐지지 않는다")
    void updateRefusedWhenTheBranchIsMergedDuringTheTrialRun() throws Exception {
        whileTheStatementRuns(() -> branch.markMerged("approver"));

        assertThatThrownBy(() -> service.update(UNIVERSE, BRANCH, QUERY, request(), "editor"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getExceptionMessage())
                        .isEqualTo(ExceptionMessage.CLOSED_VERSION_NOT_WRITABLE));
        verify(queryRepository, never()).save(any(DocumentQuery.class));
        verify(textStoreService, never()).write(any(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("판정 뒤 닫힌 Branch 에서는 Document Query 를 거두지 않는다")
    void deleteRefusedWhenTheBranchClosesBeforeTheWrite() {
        when(reconcileService.documentsOf(any())).thenAnswer(call -> {
            branch.close("editor");
            return List.of();
        });

        assertThatThrownBy(() -> service.delete(UNIVERSE, BRANCH, QUERY))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getExceptionMessage())
                        .isEqualTo(ExceptionMessage.CLOSED_VERSION_NOT_WRITABLE));
        verify(queryRepository, never()).delete(any(DocumentQuery.class));
        verify(textStoreService, never()).deleteByEntity(any(), anyString());
    }

    @Test
    @DisplayName("Branch 가 그대로면 시험 실행 뒤 그대로 쓴다")
    void writesWhenTheBranchStaysWritable() throws Exception {
        whileTheStatementRuns(() -> { });
        when(queryRepository.save(any(DocumentQuery.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThat(service.create(UNIVERSE, BRANCH, request(), "editor").saved()).isTrue();
    }

    private void whileTheStatementRuns(Runnable change) throws Exception {
        when(reader.sample(any(), anyString(), anyString(), anyInt())).thenAnswer(call -> {
            change.run();
            return new DocumentQueryReader.Rows(List.of("doc_key", "body"), List.of(), false);
        });
    }

    private static DocumentQueryDtos.SaveRequest request() {
        return new DocumentQueryDtos.SaveRequest("thread", "상담 스레드", "SELECT id AS doc_key, memo AS body FROM t",
                SOURCE, "", true);
    }
}
