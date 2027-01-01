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
import com.daquv.quvi.entity.TextStoreEntityType;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Document Query 의 Operator 는 그 문장을 쓰는 사람이다. 등록이 남의 DB 권한을 빌리는 길이 되지 않는다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>등록에서 남의 계정을 Operator 로 적으면 거부하고, 비우면 등록하는 사람이 맡는다.</li>
 *   <li>시험 실행은 요청이 적은 Operator 가 아니라 누른 사람의 권한으로 돈다 — 앞 문서가 그 사람에게 보인다.</li>
 *   <li>다른 사람이 문장을 고치면 이전 Operator 가 아니라 고친 사람의 권한으로 돈다.</li>
 *   <li>문장을 그대로 두는 수정은 Operator 를 남기고, 지금 Operator 도 자신도 아닌 계정을 적으면 아무것도 쓰지 않는다.</li>
 * </ul>
 *
 * Rule: DOC-I11
 */
class DocumentQueryOperatorTest {

    private static final long UNIVERSE = 1L;
    private static final long SOURCE = 100L;
    private static final long QUERY = 9L;
    private static final long BRANCH = 200L;
    private static final String SQL = "SELECT id AS doc_key, text AS body FROM t";

    private final DocumentQueryReader reader = mock(DocumentQueryReader.class);
    private final DocumentQueryRepository queryRepository = mock(DocumentQueryRepository.class);
    private final TextStoreService textStoreService = mock(TextStoreService.class);
    private DocumentQueryService service;
    private DocumentQuery existing;

    @BeforeEach
    void setUp() throws Exception {
        UniverseSourceRepository sourceRepository = mock(UniverseSourceRepository.class);
        when(sourceRepository.findById(SOURCE)).thenReturn(Optional.of(
                UniverseSource.builder().universeId(UNIVERSE).sourceKind(UniverseSourceKind.DB).sourceId(10L).build()));
        UniverseService universeService = mock(UniverseService.class);
        when(universeService.dbConnectionForBinding(SOURCE)).thenReturn(Optional.of(DbSource.builder().build()));

        existing = DocumentQuery.builder().id(QUERY).ref(QUERY).universeId(UNIVERSE).versionId(BRANCH)
                .universeSourceId(SOURCE).name("thread").description("상담 스레드").keyColumns("doc_key")
                .hasUpdatedAt(false).operatorUserId("author").build();
        when(queryRepository.findByVersionIdAndRef(BRANCH, QUERY)).thenReturn(Optional.of(existing));
        when(queryRepository.findByVersionIdAndName(anyLong(), anyString())).thenReturn(Optional.empty());
        when(queryRepository.save(any(DocumentQuery.class))).thenAnswer(inv -> inv.getArgument(0));
        when(textStoreService.read(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(QUERY),
                DocumentQueryReader.FIELD_SQL)).thenReturn(SQL);

        DocumentSet documentSet = mock(DocumentSet.class);
        when(documentSet.of(any(DocumentQuery.class))).thenReturn(List.of());
        DocumentReconcileService reconcileService = mock(DocumentReconcileService.class);
        when(reconcileService.documentsOf(any())).thenReturn(List.of());
        DocumentVersions versions = mock(DocumentVersions.class);
        when(versions.resolve(anyLong(), any())).thenReturn(BRANCH);
        DocumentQueryWarnings warnings = mock(DocumentQueryWarnings.class);
        when(warnings.of(any(), any(), any(), any(), any())).thenReturn(List.of());

        service = new DocumentQueryService(queryRepository, documentSet, mock(DocumentEntries.class), versions,
                mock(VersionWriteGuard.class), sourceRepository, universeService, textStoreService,
                mock(DesignatedOperator.class), reader, warnings, mock(DocumentMaskingGuard.class), reconcileService,
                mock(PlatformTransactionManager.class), 100);

        // 고객 DB 는 "editor" 의 권한으로만 열린다 — 다른 신원으로 돌면 시험 실행이 실패한다.
        doThrow(new IOException("permission denied")).when(reader).sample(any(), anyString(), anyString(), anyInt());
        opensAs("editor");
        when(reader.enumerate(any(DbSource.class), anyString(), anyString(), any(), anyBoolean(), anyInt()))
                .thenReturn(new DocumentQueryReader.Enumeration(
                        List.of(new DocumentQueryReader.Listed(List.of(1), 1, null)), false, 0));
        when(reader.document(any(DbSource.class), anyString(), anyString(), any(), any()))
                .thenReturn(new DocumentQueryReader.Rows(List.of("doc_key", "body"),
                        List.<Object[]>of(new Object[]{1, "본문"}), false));
    }

    @Test
    @DisplayName("등록에서 남의 계정을 Operator 로 적으면 거부하고, 비우면 등록하는 사람이 맡는다")
    void createTakesTheWriterAsOperator_andRefusesAnotherAccount() {
        assertThatThrownBy(() -> service.create(UNIVERSE, BRANCH, request(SQL, "sysadmin"), "editor"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("자신만 맡을 수 있습니다");

        assertThat(service.create(UNIVERSE, BRANCH, request(SQL, ""), "editor").query().operatorUserId())
                .isEqualTo("editor");
    }

    @Test
    @DisplayName("시험 실행은 요청이 적은 Operator 가 아니라 누른 사람의 권한으로 돈다")
    void previewRunsAsTheCaller_notAsTheNamedOperator() {
        DocumentQueryDtos.Preview preview = service.preview(UNIVERSE, BRANCH, request(SQL, "sysadmin"), "editor");

        assertThat(preview.documents()).isEqualTo(1);
        assertThat(preview.samples()).singleElement().satisfies(s -> assertThat(s.body()).contains("본문"));
    }

    @Test
    @DisplayName("다른 사람이 문장을 고치면 이전 Operator 가 아니라 고친 사람의 권한으로 돈다")
    void rewritingTheStatementMakesTheWriterTheOperator() {
        DocumentQueryDtos.SaveResult result = service.update(UNIVERSE, BRANCH, QUERY,
                request("SELECT id AS doc_key, secret AS body FROM t", "author"), "editor");

        assertThat(result.saved()).isTrue();
        assertThat(existing.getOperatorUserId()).isEqualTo("editor");
    }

    @Test
    @DisplayName("수정에서 지금 Operator 도 자신도 아닌 계정을 적으면 아무것도 쓰지 않는다")
    void updateRefusesAThirdAccount() {
        assertThatThrownBy(() -> service.update(UNIVERSE, BRANCH, QUERY, request(SQL, "sysadmin"), "editor"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("자신만 맡을 수 있습니다");
        assertThat(existing.getOperatorUserId()).isEqualTo("author");
    }

    @Test
    @DisplayName("문장을 그대로 두는 수정은 Operator 를 남기고, 비우면 고친 사람이 맡는다")
    void unchangedStatementKeepsTheOperator_unlessTheWriterTakesIt() throws Exception {
        opensAs("author");

        service.update(UNIVERSE, BRANCH, QUERY, request(SQL, "author"), "editor");
        assertThat(existing.getOperatorUserId()).isEqualTo("author");

        service.update(UNIVERSE, BRANCH, QUERY, request(SQL, ""), "editor");
        assertThat(existing.getOperatorUserId()).isEqualTo("editor");
    }

    private void opensAs(String operator) throws IOException {
        doReturn(new DocumentQueryReader.Rows(List.of("doc_key", "body"), List.of(), false))
                .when(reader).sample(any(), anyString(), eq(operator), anyInt());
    }

    private static DocumentQueryDtos.SaveRequest request(String sql, String operator) {
        return new DocumentQueryDtos.SaveRequest("thread", "상담 스레드", sql, SOURCE, operator, true);
    }
}
