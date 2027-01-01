package com.daquv.quvi.service.document;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.dto.document.DocumentQueryDtos;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sql.DesignatedOperator;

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
 * Purpose: invariant — 문서 문장은 출력 계약을 지켜야 서고, 문서가 서 있는 동안 키 구성은 바뀌지 않는다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>Document Key 나 본문이 없는 문장은 등록되지 않는다. {@code doc_key} 와 {@code doc_key_N} 을 섞으면 거부한다.
 *       이름은 대소문자를 가리지 않는다 — 방언이 별칭을 접는 방향이 다르다.</li>
 *   <li>문서가 서 있는 동안 키 구성을 바꾸는 수정은 받지 않는다.</li>
 *   <li>본문 수정은 받되, 새 문장이 내지 않는 기존 문서가 있으면 그 수를 먼저 돌려주고 확인 없이는 저장하지
 *       않는다. 가져오기만은 파일을 고른 것이 미리 준 확인이라 바로 저장하고 그 수를 결과에 싣는다.</li>
 *   <li>Document Key 가 여러 행에서 나오는 문장은 등록되지 않는다 — Document 는 행 하나다.</li>
 * </ul>
 *
 * Rule: DOC-C7, DOC-I10, DOC-A5
 */
class DocumentQueryOutputContractTest {

    private static final long UNIVERSE = 1L;
    private static final long SOURCE = 100L;
    private static final long QUERY = 9L;
    private static final long BRANCH = 200L;

    @Test
    @DisplayName("키·본문·갱신시각을 대소문자 무관으로 알아보고 나머지는 맥락 컬럼이다")
    void contractIsReadFromResultColumns() {
        DocumentQueryContract contract = DocumentQueryContract.of(
                List.of("DOC_KEY_2", "doc_key_1", "Body", "UPDATED_AT", "doc_seq", "author"));

        assertThat(contract.keyColumns()).containsExactly("doc_key_1", "doc_key_2");
        assertThat(contract.hasUpdatedAt()).isTrue();
        assertThat(contract.contextColumns()).as("doc_seq 는 계약 컬럼이 아니다").containsExactly("doc_seq", "author");
    }

    @Test
    @DisplayName("Document Key 나 본문이 없거나 키 표기를 섞으면 등록되지 않는다")
    void contractViolationsAreRejected() {
        assertThatThrownBy(() -> DocumentQueryContract.of(List.of("id", "body")))
                .hasMessageContaining("doc_key");
        assertThatThrownBy(() -> DocumentQueryContract.of(List.of("doc_key", "text")))
                .hasMessageContaining("body");
        assertThatThrownBy(() -> DocumentQueryContract.of(List.of("doc_key", "doc_key_1", "body")))
                .hasMessageContaining("섞을 수 없습니다");
        assertThatThrownBy(() -> DocumentQueryContract.of(List.of("doc_key_1", "doc_key_3", "body")))
                .hasMessageContaining("빠짐없이");
    }

    private final DocumentQueryReader reader = mock(DocumentQueryReader.class);
    private final DocumentQueryRepository queryRepository = mock(DocumentQueryRepository.class);
    private final List<Document> documents = new ArrayList<>();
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
                .hasUpdatedAt(false).operatorUserId("curator").build();
        when(queryRepository.findByVersionIdAndRef(BRANCH, QUERY)).thenReturn(Optional.of(existing));
        when(queryRepository.findByVersionIdAndName(anyLong(), anyString())).thenReturn(Optional.empty());

        DocumentReconcileService reconcileService = mock(DocumentReconcileService.class);
        when(reconcileService.documentsOf(any())).thenAnswer(inv -> documents);
        DocumentSet documentSet = mock(DocumentSet.class);
        when(documentSet.of(any(DocumentQuery.class))).thenAnswer(inv -> documents);
        DocumentVersions versions = mock(DocumentVersions.class);
        when(versions.resolve(anyLong(), any())).thenReturn(BRANCH);

        DocumentQueryWarnings warnings = mock(DocumentQueryWarnings.class);
        when(warnings.of(any(), any(), any(), any(), any())).thenReturn(List.of());

        service = new DocumentQueryService(queryRepository, documentSet, mock(DocumentEntries.class), versions,
                mock(VersionWriteGuard.class), sourceRepository, universeService, mock(TextStoreService.class),
                mock(DesignatedOperator.class), reader, warnings, mock(DocumentMaskingGuard.class), reconcileService,
                mock(PlatformTransactionManager.class), 100);

        documents.add(document(1));
        documents.add(document(2));
    }

    @Test
    @DisplayName("문서가 서 있는 동안 키 구성을 바꾸는 수정은 받지 않는다")
    void keyCompositionIsFixedWhileDocumentsStand() throws Exception {
        returns(List.of("doc_key_1", "doc_key_2", "body"), List.of(List.of(1, "a")));

        assertThatThrownBy(() -> service.update(UNIVERSE, BRANCH, QUERY, request(false), "curator"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Document Key 구성을 바꿀 수 없습니다");
    }

    @Test
    @DisplayName("본문 수정이 기존 문서를 내지 않으면 그 수를 먼저 돌려주고 확인 없이는 저장하지 않는다")
    void bodyEditShowsRetirementBeforeSaving() throws Exception {
        returns(List.of("doc_key", "body"), List.of(List.of(1)));

        DocumentQueryDtos.SaveResult result = service.update(UNIVERSE, BRANCH, QUERY, request(false), "curator");

        assertThat(result.saved()).as("사람이 은퇴 규모를 보기 전에 저장되면 안 된다").isFalse();
        assertThat(result.preview().retiring()).isEqualTo(1);
    }

    @Test
    @DisplayName("가져오기는 은퇴가 따르는 덮어쓰기도 바로 저장하고 그 수를 결과에 싣는다")
    void importSavesAtOnceAndReturnsRetirementCount() throws Exception {
        returns(List.of("doc_key", "body"), List.of(List.of(1)));
        when(queryRepository.findByVersionIdAndName(BRANCH, "thread")).thenReturn(Optional.of(existing));

        DocumentQueryDtos.SaveResult result = service.importQuery(UNIVERSE, BRANCH, request(false), "curator",
                service.probeForImport(UNIVERSE, request(false), "curator"));

        assertThat(result.saved()).as("파일을 고르는 것이 미리 준 확인이다").isTrue();
        assertThat(result.preview().retiring()).as("은퇴 규모는 결과로 돌아간다").isEqualTo(1);
    }

    @Test
    @DisplayName("Document Key 가 여러 행에서 나오는 문장은 등록되지 않는다")
    void duplicateKeysAreRejected() throws Exception {
        returns(List.of("doc_key", "body"), List.of(List.of(1), List.of(2)));
        when(reader.enumerate(any(DbSource.class), anyString(), anyString(), any(), anyBoolean(), anyInt()))
                .thenReturn(new DocumentQueryReader.Enumeration(List.of(
                        new DocumentQueryReader.Listed(List.of(1), 2, null),
                        new DocumentQueryReader.Listed(List.of(2), 1, null)), false, 0));

        assertThatThrownBy(() -> service.create(UNIVERSE, BRANCH, request(false), "curator"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("유일해야");
    }

    private void returns(List<String> columns, List<List<Object>> keys) throws Exception {
        when(reader.sample(any(), anyString(), anyString(), anyInt()))
                .thenReturn(new DocumentQueryReader.Rows(columns, List.of(), false));
        List<DocumentQueryReader.Listed> listed = new ArrayList<>();
        for (List<Object> key : keys) {
            listed.add(new DocumentQueryReader.Listed(key, 1, null));
        }
        when(reader.enumerate(any(DbSource.class), anyString(), anyString(), any(), anyBoolean(), anyInt()))
                .thenReturn(new DocumentQueryReader.Enumeration(listed, false, 0));
        when(reader.document(any(DbSource.class), anyString(), anyString(), any(), any()))
                .thenReturn(new DocumentQueryReader.Rows(columns, List.<Object[]>of(new Object[]{1, "본문"}), false));
    }

    private static DocumentQueryDtos.SaveRequest request(boolean confirmRetire) {
        return new DocumentQueryDtos.SaveRequest("thread", "상담 스레드", "SELECT id AS doc_key, text AS body FROM t",
                SOURCE, "curator", confirmRetire);
    }

    private static Document document(int key) {
        Document document = Document.builder().universeId(UNIVERSE).name("thread#" + key + ".md")
                .sourceRef(new DocumentKey(UNIVERSE, QUERY, List.of(key)).toJson()).build();
        ReflectionTestUtils.setField(document, "documentId", (long) key);
        return document;
    }
}
