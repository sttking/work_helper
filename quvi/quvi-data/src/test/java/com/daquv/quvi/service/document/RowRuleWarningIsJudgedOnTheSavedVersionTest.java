package com.daquv.quvi.service.document;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.dto.document.DocumentQueryDtos;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.universe.UniverseService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 등록이 알리는 행 Access Rule 경고는 문장이 저장될 Branch 의 Semantic Layer 로 판정한다. 그 Branch 가
 * merge 로 active main 에 오르므로, 같은 Branch 에 더한 행 Access Rule 이나 그 Branch 에만 모델링한 테이블도 경고에 든다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>Branch 에만 있는 테이블·행 Access Rule 을 읽는 문장을 그 Branch 에 등록하면 경고가 실린다.</li>
 *   <li>version 없는 시험 실행은 active main 으로 판정한다 — active main 에 행 Access Rule 이 없으면 경고도 없다.</li>
 * </ul>
 *
 * Rule: DOC-I6
 */
class RowRuleWarningIsJudgedOnTheSavedVersionTest {

    private static final long UNIVERSE = 1L;
    private static final long SOURCE = 100L;
    private static final long MAIN = 150L;
    private static final long BRANCH = 200L;
    private static final long TABLE_ID = 3L;
    private static final String SQL = "SELECT id AS doc_key, memo AS body FROM emp";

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

        // emp 는 Branch 에서만 모델링되고 행 Access Rule 도 Branch 에서만 걸렸다 — active main 에는 둘 다 없다.
        SemanticTable table = SemanticTable.builder().versionId(BRANCH).universeSourceId(SOURCE).name("emp")
                .tableName("emp").build();
        ReflectionTestUtils.setField(table, "tableId", TABLE_ID);
        SemanticTableRepository tableRepository = mock(SemanticTableRepository.class);
        when(tableRepository.findAllByVersionIdAndTableNameIgnoreCase(BRANCH, "emp")).thenReturn(List.of(table));
        SemanticAccessRuleRepository accessRuleRepository = mock(SemanticAccessRuleRepository.class);
        when(accessRuleRepository.findByVersionIdAndTableIdInOrderByAccessRuleIdAsc(BRANCH, List.of(TABLE_ID)))
                .thenReturn(List.of(SemanticAccessRule.builder().tableId(TABLE_ID).versionId(BRANCH)
                        .ruleType(AccessRuleType.WHERE).expression("emp.dept_id = :dept_id").build()));
        DocumentQueryWarnings warnings = new DocumentQueryWarnings(tableRepository,
                mock(SemanticColumnRepository.class), accessRuleRepository);

        DocumentVersions versions = mock(DocumentVersions.class);
        when(versions.resolve(UNIVERSE, BRANCH)).thenReturn(BRANCH);
        when(versions.resolve(UNIVERSE, null)).thenReturn(MAIN);

        DocumentQueryRepository queryRepository = mock(DocumentQueryRepository.class);
        when(queryRepository.findByVersionIdAndName(anyLong(), anyString())).thenReturn(Optional.empty());
        when(queryRepository.save(any(DocumentQuery.class))).thenAnswer(inv -> {
            DocumentQuery query = inv.getArgument(0);
            if (query.getId() == null) {
                ReflectionTestUtils.setField(query, "id", 9L);
            }
            return query;
        });

        when(reader.sample(any(), anyString(), anyString(), anyInt()))
                .thenReturn(new DocumentQueryReader.Rows(List.of("doc_key", "body"), List.of(), false));
        when(reader.enumerate(any(DbSource.class), anyString(), anyString(), any(), anyBoolean(), anyInt()))
                .thenReturn(new DocumentQueryReader.Enumeration(
                        List.of(new DocumentQueryReader.Listed(List.of(1), 1, null)), false, 0));
        when(reader.document(any(DbSource.class), anyString(), anyString(), any(), any()))
                .thenReturn(new DocumentQueryReader.Rows(List.of("doc_key", "body"),
                        List.<Object[]>of(new Object[]{1, "메모"}), false));

        service = new DocumentQueryService(queryRepository, mock(DocumentSet.class), mock(DocumentEntries.class),
                versions, mock(VersionWriteGuard.class), sourceRepository, universeService,
                mock(TextStoreService.class), mock(DesignatedOperator.class), reader, warnings,
                mock(DocumentMaskingGuard.class), mock(DocumentReconcileService.class),
                mock(PlatformTransactionManager.class), 100);
    }

    @Test
    @DisplayName("Branch 에만 있는 테이블·행 Access Rule 을 읽는 문장을 그 Branch 에 등록하면 경고가 실린다")
    void registrationOnABranchWarnsOfThatBranchsRowRule() {
        DocumentQueryDtos.SaveResult result = service.create(UNIVERSE, BRANCH, request(), "editor");

        assertThat(result.saved()).isTrue();
        assertThat(result.preview().warnings())
                .anySatisfy(w -> assertThat(w).contains("Access Rules apply to emp"));
    }

    @Test
    @DisplayName("version 없는 시험 실행은 active main 으로 판정한다 — active main 에 행 Access Rule 이 없으면 경고도 없다")
    void trialRunWithoutAVersionIsJudgedOnActiveMain() {
        DocumentQueryDtos.Preview preview = service.preview(UNIVERSE, null, request(), "editor");

        assertThat(preview.warnings()).noneSatisfy(w -> assertThat(w).contains("Access Rules apply to"));
    }

    private static DocumentQueryDtos.SaveRequest request() {
        return new DocumentQueryDtos.SaveRequest("emp", "직원 메모", SQL, SOURCE, null, null);
    }
}
