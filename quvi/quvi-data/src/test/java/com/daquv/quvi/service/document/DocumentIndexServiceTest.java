package com.daquv.quvi.service.document;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.DocumentEntry;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentRepository;
import com.daquv.quvi.service.document.DocumentContentSource.Content;
import com.daquv.quvi.service.document.DocumentIndexService.DocumentReadRefusal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 정합은 문서를 세우고 거둘 뿐 quvi-data 는 항목을 쓰지 않고 LLM 도 부르지 않는다. 한 번도 쓰이지 않은 문서는
 * 실패가 아니라 PENDING 으로 남는다. 열거를 끝까지 못 하면 아무것도 판정하지 않는다. 검색은 파생 표 없이 질문 때마다 RDB 의 문서
 * 행에서 바로 하고 version 의 쓴 항목이 생성 항목을 이긴다. 본문을 읽지 못하면 agent 에 실패의 갈래(사람이 고쳐야 하는지, 다시
 * 읽으면 되는지)를 돌려주되 Document Key·Document Query 이름·Operator 는 싣지 않는다.
 *
 * Rule: DOC-I11, DOC-I16, DOC-I18, DOC-I20, DOC-C3
 */
class DocumentIndexServiceTest {

    private static final long UNIVERSE = 1L;
    private static final long QUERY = 9L;
    private static final long MAIN = 100L;

    private final DocumentRepository documentRepository = mock(DocumentRepository.class);
    private final DocumentEntryRepository entryRepository = mock(DocumentEntryRepository.class);
    private final DocumentVersions versions = mock(DocumentVersions.class);
    private final DocumentReconcileService reconcile = mock(DocumentReconcileService.class);
    private final DocumentContentSource content = mock(DocumentContentSource.class);
    private final DocumentSqlRunner sqlRunner = mock(DocumentSqlRunner.class);
    private DocumentIndexService service;
    private DocumentQuery query;

    @BeforeEach
    void setUp() {
        when(versions.resolve(anyLong(), any())).thenReturn(MAIN);
        DocumentEntries entries = new DocumentEntries(documentRepository, entryRepository, versions);
        service = new DocumentIndexService(documentRepository, entries, reconcile, content, sqlRunner);
        query = DocumentQuery.builder().id(QUERY).ref(QUERY).universeId(UNIVERSE).versionId(MAIN).name("thread")
                .description("상담").keyColumns("doc_key").hasUpdatedAt(false).operatorUserId("curator").build();
        when(reconcile.reconcile(query)).thenReturn(reconciled(3, 2, 1));
    }

    @Test
    @DisplayName("정합은 문서를 세우고 거둘 뿐 항목을 쓰지 않고 LLM 도 부르지 않는다 — 한 번도 쓰이지 않은 문서는 PENDING 으로 남는다")
    void aRefreshStandsAndRetiresButWritesNoEntry() throws Exception {
        Document neverWritten = document(1L, "thread#1.md");

        DocumentIndexService.Refreshed result = service.refresh(query, false);
        DocumentIndexService.Refreshed forced = service.refresh(query, true);

        assertThat(result).isEqualTo(new DocumentIndexService.Refreshed(3, 2, 1, 0, 0, false));
        assertThat(forced).as("즉시 실행도 항목을 쓰지 않는다").isEqualTo(result);
        assertThat(neverWritten.getIndexState()).isEqualTo(Document.INDEX_PENDING);
        assertThat(neverWritten.getName()).isEqualTo("thread#1.md");
        assertThat(neverWritten.getDescription()).isNull();
        assertThat(neverWritten.getIndexFailureKind()).as("쓰지 않은 것은 실패가 아니다").isNull();
        verify(reconcile, times(2)).reconcile(query);
        verifyNoInteractions(content, sqlRunner, entryRepository);
        verify(documentRepository, never()).save(any());
        assertThat(collaboratorTypes()).as("LLM 을 부르는 협력자를 들고 있지 않다")
                .noneMatch(type -> type.getName().startsWith("com.daquv.quvi.llm")
                        || type.getName().startsWith("com.daquv.quvi.agent"));
    }

    @Test
    @DisplayName("열거를 끝까지 못 하면 그 사실만 돌려주고 아무 문서도 판정하지 않는다")
    void anIncompleteEnumerationJudgesNothing() throws Exception {
        when(reconcile.reconcile(query)).thenReturn(new DocumentReconcileService.Reconciled(0, 0, 0, true, Map.of()));

        DocumentIndexService.Refreshed result = service.refresh(query, false);

        assertThat(result).isEqualTo(new DocumentIndexService.Refreshed(0, 0, 0, 0, 0, true));
        verifyNoInteractions(content);
        verify(documentRepository, never()).save(any());
    }

    @Test
    @DisplayName("검색은 질문 때마다 RDB 의 은퇴하지 않은 문서에서 바로 한다 — 방금 바뀐 이름도 곧바로 찾힌다")
    void searchReadsTheDocumentRowsEveryTime() {
        Document first = document(1L, "환불 규정");
        when(documentRepository.findByUniverseIdAndRetiredAtIsNull(UNIVERSE)).thenReturn(List.of(first));
        assertThat(service.find(UNIVERSE, null, "환불", null)).extracting(DocumentSearch.Hit::name).containsExactly("환불 규정");

        first.indexed("개인정보 처리방침", "수집 항목", "h");

        assertThat(service.find(UNIVERSE, null, "환불", null)).isEmpty();
        assertThat(service.find(UNIVERSE, null, "개인정보", null)).extracting(DocumentSearch.Hit::name)
                .containsExactly("개인정보 처리방침");
    }

    @Test
    @DisplayName("DOCUMENT_READ 는 본문을 글자 구간으로 자르고 끝이 아니면 다음 시작 위치를 준다")
    void readReturnsASliceWithTheNextOffset() throws Exception {
        Document document = document(1L, "환불 규정 v3");
        when(documentRepository.findByUniverseIdAndRetiredAtIsNull(UNIVERSE)).thenReturn(List.of(document));
        when(content.fetch(document)).thenReturn(new Content("0123456789", "h"));

        DocumentIndexService.Slice first = service.read(UNIVERSE, null, "환불 규정 v3", 0, 4, 100);
        DocumentIndexService.Slice last = service.read(UNIVERSE, null, "환불 규정 v3", 8, null, 100);

        assertThat(first.text()).isEqualTo("0123");
        assertThat(first.nextOffset()).isEqualTo(4);
        assertThat(first.totalChars()).isEqualTo(10);
        assertThat(last.text()).isEqualTo("89");
        assertThat(last.nextOffset()).isNull();
    }

    @Test
    @DisplayName("글자 수는 읽기 예산을 넘지 못한다")
    void sliceLengthIsCappedByTheBudget() throws Exception {
        Document document = document(1L, "긴 문서");
        when(documentRepository.findByUniverseIdAndRetiredAtIsNull(UNIVERSE)).thenReturn(List.of(document));
        when(content.fetch(document)).thenReturn(new Content("x".repeat(500), "h"));

        DocumentIndexService.Slice slice = service.read(UNIVERSE, null, "긴 문서", 0, 400, 50);

        assertThat(slice.length()).isEqualTo(50);
        assertThat(slice.nextOffset()).isEqualTo(50);
    }

    @Test
    @DisplayName("없는 이름과 은퇴한 문서는 읽지 못하고 이유를 돌려준다")
    void unknownOrRetiredNamesAreRefused() {
        Document retired = document(2L, "은퇴한 문서");
        retired.retire(Document.RETIRED_SOURCE_GONE);
        when(documentRepository.findByUniverseIdAndRetiredAtIsNull(UNIVERSE)).thenReturn(List.of());

        assertThatThrownBy(() -> service.read(UNIVERSE, null, "없는 문서", 0, null, 100))
                .isInstanceOf(DocumentReadRefusal.class).hasMessageContaining("DOCUMENT_SEARCH");
        assertThatThrownBy(() -> service.read(UNIVERSE, null, "은퇴한 문서", 0, null, 100))
                .isInstanceOf(DocumentReadRefusal.class);
    }

    @Test
    @DisplayName("읽기에 실패해도 agent 에 돌아가는 이유에는 Document Key 와 Document Query 이름이 실리지 않는다")
    void aReadFailureNamesTheDocumentOnly() throws Exception {
        Document document = document(1L, "환불 규정");
        when(documentRepository.findByUniverseIdAndRetiredAtIsNull(UNIVERSE)).thenReturn(List.of(document));
        when(content.fetch(document)).thenThrow(new DocumentReadFailure(DocumentReadFailure.Kind.NO_ROW,
                "Document Query 'thread' 이 이 키의 행을 내지 않았습니다: KEY-4711 — 사라졌는지는 다음 열거가 판정합니다."));

        assertThatThrownBy(() -> service.read(UNIVERSE, null, "환불 규정", 0, null, 100))
                .isInstanceOf(DocumentReadRefusal.class)
                .hasMessageContaining("환불 규정")
                .hasMessageNotContaining("KEY-4711")
                .hasMessageNotContaining("thread");
    }

    @Test
    @DisplayName("읽기 실패는 그 갈래를 agent 에 돌려준다 — 사람이 고쳐야 하는 실패와 다시 읽으면 되는 실패가 갈린다")
    void aReadFailureTellsItsKind() throws Exception {
        Document document = document(1L, "환불 규정");
        when(documentRepository.findByUniverseIdAndRetiredAtIsNull(UNIVERSE)).thenReturn(List.of(document));

        when(content.fetch(document)).thenThrow(new DocumentReadFailure(DocumentReadFailure.Kind.OPERATOR,
                "Operator 'curator' 가 더 이상 유효하지 않아 실행하지 않았습니다 — 다른 신원으로 대신하지 않습니다."));
        assertThatThrownBy(() -> service.read(UNIVERSE, null, "환불 규정", 0, null, 100))
                .isInstanceOf(DocumentReadRefusal.class)
                .hasMessageContaining("Operator")
                .hasMessageContaining("사람이")
                .as("Operator 의 id 는 agent 에 가지 않는다").hasMessageNotContaining("curator");

        String withdrawn = refusal(document, new DocumentReadFailure(DocumentReadFailure.Kind.WITHDRAWN,
                "이 문서를 낸 Document Query 가 active main 에 없습니다."));
        String unreachable = refusal(document, new DocumentReadFailure(DocumentReadFailure.Kind.CUSTOMER_DB,
                "Connection refused: db-host:1521"));
        assertThat(withdrawn).contains("거둬졌습니다").doesNotContain("다시 읽으면");
        assertThat(unreachable).contains("다시 읽으면").doesNotContain("db-host");
        assertThat(refusal(document, new IOException("알 수 없는 실패")))
                .as("갈래가 없는 실패는 가를 수 없는 고객 DB 실패로 말한다").isEqualTo(unreachable);
    }

    @Test
    @DisplayName("읽기 거절은 모든 갈래에서 그 Document 를 Document 로 부른다 — agent 가 받는 글에 제품 어휘의 번역어가 섞이지 않는다")
    void aReadRefusalCallsItADocument() throws Exception {
        Document document = document(1L, "환불 규정");
        when(documentRepository.findByUniverseIdAndRetiredAtIsNull(UNIVERSE)).thenReturn(List.of(document));

        for (DocumentReadFailure.Kind kind : DocumentReadFailure.Kind.values()) {
            assertThat(refusal(document, new DocumentReadFailure(kind, "실패")))
                    .as(kind.name()).contains("Document").doesNotContain("문서");
        }
    }

    private String refusal(Document document, IOException failure) throws IOException {
        doThrow(failure).when(content).fetch(document);
        try {
            service.read(UNIVERSE, null, document.getName(), 0, null, 100);
        } catch (DocumentReadRefusal e) {
            return e.getMessage();
        }
        throw new AssertionError("거절되지 않았다");
    }

    @Test
    @DisplayName("version 에 쓴 항목이 있으면 검색과 읽기가 그 이름·설명을 본다")
    void aWrittenEntryWinsOnItsVersion() throws Exception {
        Document document = document(1L, "환불 규정");
        when(documentRepository.findByUniverseIdAndRetiredAtIsNull(UNIVERSE)).thenReturn(List.of(document));
        when(entryRepository.findByVersionIdAndDocumentIdIn(any(), any())).thenReturn(List.of(DocumentEntry.builder()
                .universeId(UNIVERSE).versionId(MAIN).documentId(1L).name("반품 정책")
                .description("반품 기간. 이어지는 문서 [[교환 정책]]").build()));
        when(content.fetch(document)).thenReturn(new Content("본문", "h"));

        assertThat(service.find(UNIVERSE, null, "반품", null)).extracting(DocumentSearch.Hit::name)
                .containsExactly("반품 정책");
        assertThat(service.find(UNIVERSE, null, "환불", null)).isEmpty();
        assertThat(service.find(UNIVERSE, null, "교환", null).get(0).description()).contains("[[교환 정책]]");
        assertThat(service.read(UNIVERSE, null, "반품 정책", 0, null, 100).text()).isEqualTo("본문");
        assertThatThrownBy(() -> service.read(UNIVERSE, null, "환불 규정", 0, null, 100))
                .as("쓴 이름이 있으면 생성 이름으로는 짚히지 않는다").isInstanceOf(DocumentReadRefusal.class);
    }

    private static List<Class<?>> collaboratorTypes() {
        Constructor<?> constructor = DocumentIndexService.class.getDeclaredConstructors()[0];
        List<Class<?>> types = new ArrayList<>(List.of(constructor.getParameterTypes()));
        for (Field field : DocumentIndexService.class.getDeclaredFields()) {
            types.add(field.getType());
        }
        return types;
    }

    private static DocumentReconcileService.Reconciled reconciled(int documents, int stood, int retired) {
        return new DocumentReconcileService.Reconciled(documents, stood, retired, false, Map.of());
    }

    private static Document document(long id, String name) {
        Document document = Document.builder().universeId(UNIVERSE).name(name)
                .sourceRef(new DocumentKey(UNIVERSE, QUERY, List.<Object>of((int) id)).toJson()).build();
        ReflectionTestUtils.setField(document, "documentId", id);
        return document;
    }
}
