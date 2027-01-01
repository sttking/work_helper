package com.daquv.quvi.service.document;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.DocumentEntry;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.DocumentRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 읽기 실패는 소멸이 아니다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>담당자 무효·권한 거부·문장 오류로 읽지 못하면 문서를 은퇴시키지 않고, 실패는 문장 상태로 남는다. 읽기 밖의
 *       예기치 않은 실패도 같다.</li>
 *   <li>열거가 상한에서 끊기면 문서 집합을 판정하지 않는다 — 못 센 문서는 없는 문서와 구별되지 않는다.</li>
 *   <li>끝까지 센 열거에서 사라진 키만 은퇴하고, 처음 보는 키는 문서로 선다.</li>
 *   <li>새 키가 유도한 이름을 다른 문서(은퇴한 것 포함)가 쥐고 있어도 그 키는 지문 이름으로 선다.</li>
 *   <li>어느 version 에서 쓴 이름도 쥔 이름이다 — 새 키는 그 이름으로 서지 않고 지문 이름으로 선다.</li>
 *   <li>DB 가 같은 이름으로 보는 이름(대소문자만 다른 것)을 어느 version 에서 썼으면 새 키는 지문 이름으로 선다.</li>
 *   <li>DB 가 같은 이름으로 보는 이름(대소문자만 다른 것)을 다른 문서가 쥐고 있어도 새 키는 지문 이름으로 서고, 함께
 *       세우던 다른 새 키도 선다.</li>
 * </ul>
 *
 * <p>소멸 임계를 1 로 둔다 — 한 번의 잘못된 관측이 곧 은퇴라, 실패를 소멸로 세는 순간 드러난다. DB 는 대소문자를 같게 보는
 * collation 으로 흉내 낸다 — 정합은 쥔 이름을 문자 그대로 비교하므로 그 차이가 드러나야 한다.
 *
 * Rule: DOC-I5, DOC-I7, DOC-I15
 */
class ReadFailureIsNotSourceGoneTest {

    private static final long UNIVERSE = 1L;
    private static final long QUERY = 9L;
    private static final long MAIN = 100L;

    private final DocumentQueryReader reader = mock(DocumentQueryReader.class);
    private final Map<Long, Document> documents = new ConcurrentHashMap<>();
    private final List<String> statuses = new ArrayList<>();
    private final List<DocumentEntry> written = new ArrayList<>();
    private DocumentReconcileService service;
    private DocumentQueryRepository queryRepository;
    private DocumentQuery query;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        DocumentRepository documentRepository = mock(DocumentRepository.class);
        AtomicLong ids = new AtomicLong(100);
        when(documentRepository.findByUniverseId(anyLong()))
                .thenAnswer(inv -> new ArrayList<>(documents.values()));
        when(documentRepository.findByUniverseIdAndSourceRefLike(anyLong(), anyString()))
                .thenAnswer(inv -> new ArrayList<>(documents.values()));
        when(documentRepository.findById(anyLong()))
                .thenAnswer(inv -> Optional.ofNullable(documents.get((Long) inv.getArgument(0))));
        when(documentRepository.findByUniverseIdAndName(anyLong(), anyString()))
                .thenAnswer(inv -> documents.values().stream()
                        .filter(o -> o.getName().equalsIgnoreCase(inv.getArgument(1))).findFirst());
        when(documentRepository.findNamesByUniverseId(anyLong()))
                .thenAnswer(inv -> documents.values().stream().map(Document::getName).toList());
        when(documentRepository.save(any(Document.class))).thenAnswer(inv -> {
            Document o = inv.getArgument(0);
            rejectTakenName(o);
            persist(o, ids);
            return o;
        });
        when(documentRepository.saveAll(anyIterable())).thenAnswer(inv -> {
            List<Document> batch = new ArrayList<>();
            ((Iterable<Document>) inv.getArgument(0)).forEach(batch::add);
            for (Document o : batch) {
                rejectTakenName(o);
            }
            batch.forEach(o -> persist(o, ids));
            return batch;
        });

        DocumentEntryRepository entryRepository = mock(DocumentEntryRepository.class);
        when(entryRepository.findByUniverseIdAndName(anyLong(), anyString()))
                .thenAnswer(inv -> written.stream().filter(e -> e.getName().equalsIgnoreCase(inv.getArgument(1))).toList());
        when(entryRepository.findNamesByUniverseId(anyLong()))
                .thenAnswer(inv -> written.stream().map(DocumentEntry::getName).distinct().toList());

        DocumentQueryStatusService statusService = mock(DocumentQueryStatusService.class);
        doAnswer(inv -> statuses.add(inv.getArgument(1) + ":" + inv.getArgument(2)))
                .when(statusService).record(anyLong(), anyString(), anyString());

        query = DocumentQuery.builder().id(QUERY).ref(QUERY).universeId(UNIVERSE).versionId(MAIN).name("thread")
                .keyColumns("doc_key").hasUpdatedAt(false).operatorUserId("curator").build();
        queryRepository = mock(DocumentQueryRepository.class);
        when(queryRepository.findByVersionIdOrderByNameAsc(MAIN)).thenReturn(List.of(query));
        DocumentVersions versions = mock(DocumentVersions.class);
        when(versions.activeMain(UNIVERSE)).thenReturn(Optional.of(MAIN));

        DocumentSet documentSet = new DocumentSet(documentRepository);
        service = new DocumentReconcileService(queryRepository, versions, documentRepository, entryRepository, reader,
                statusService, documentSet, 10, 1);

        stand(1L, 1);
        stand(2L, 2);
    }

    @Test
    @DisplayName("문장을 읽지 못하면 아무 문서도 은퇴하지 않고 실패가 문장 상태로 남는다")
    void aFailedReadRetiresNothing() throws Exception {
        when(reader.locate(any(DocumentQuery.class))).thenThrow(
                new IOException("permission denied for table memo"));

        DocumentReconcileService.Reconciled result = service.reconcile(query);

        assertThat(result.failed()).isTrue();
        assertThat(documents.values()).as("권한 한 줄에 그 문장의 지식이 전부 답에서 사라지면 안 된다")
                .noneMatch(Document::isRetired);
        assertThat(statuses).singleElement().asString()
                .startsWith(DocumentQuery.STATUS_FAILED).contains("permission denied");
    }

    @Test
    @DisplayName("읽기 밖의 예기치 않은 실패도 아무 문서도 은퇴시키지 않고 실패가 문장 상태로 남는다")
    void anUnexpectedFailureRetiresNothing() throws Exception {
        when(reader.locate(any(DocumentQuery.class))).thenThrow(new NullPointerException());

        DocumentReconcileService.Reconciled result = service.reconcile(query);

        assertThat(result.failed()).isTrue();
        assertThat(documents.values()).noneMatch(Document::isRetired);
        assertThat(statuses).singleElement().asString().startsWith(DocumentQuery.STATUS_FAILED);
    }

    @Test
    @DisplayName("상한에서 끊긴 열거로는 문서 집합을 판정하지 않는다")
    void aTruncatedEnumerationJudgesNothing() throws Exception {
        locate();
        when(reader.enumerate(any(DocumentQueryReader.Located.class), anyInt())).thenReturn(
                new DocumentQueryReader.Enumeration(List.of(listed(1)), true, 0));

        service.reconcile(query);

        assertThat(documents.values()).noneMatch(Document::isRetired);
        assertThat(documents).as("끊긴 목록에 없는 키로 문서를 세우지도 않는다").hasSize(2);
        assertThat(statuses).singleElement().asString().startsWith(DocumentQuery.STATUS_FAILED);
    }

    @Test
    @DisplayName("끝까지 센 열거에서 사라진 키만 은퇴하고 새 키는 문서로 선다")
    void aCompleteEnumerationRetiresOnlyMissingKeys() throws Exception {
        locate();
        when(reader.enumerate(any(DocumentQueryReader.Located.class), anyInt())).thenReturn(
                new DocumentQueryReader.Enumeration(List.of(listed(1), listed(3)), false, 0));

        DocumentReconcileService.Reconciled result = service.reconcile(query);

        assertThat(result.retired()).isEqualTo(1);
        assertThat(result.stood()).isEqualTo(1);
        assertThat(documents.get(1L).isRetired()).isFalse();
        assertThat(documents.get(2L).isRetired()).isTrue();
        assertThat(documents.get(2L).getRetiredReason()).isEqualTo(Document.RETIRED_SOURCE_GONE);
        assertThat(documents.values()).extracting(Document::getName).contains("thread#3");
        assertThat(statuses).singleElement().asString().startsWith(DocumentQuery.STATUS_SUCCESS);
    }

    @Test
    @DisplayName("새 키의 이름을 다른 문서가 쥐고 있어도 지문 이름으로 서고 성공으로 남는다")
    void aTakenNameDoesNotKeepANewKeyFromStanding() throws Exception {
        Document holder = Document.builder().universeId(UNIVERSE).name("thread#3")
                .sourceRef(new DocumentKey(UNIVERSE, 77L, List.of(3)).toJson()).build();
        ReflectionTestUtils.setField(holder, "documentId", 50L);
        holder.retire(Document.RETIRED_UNDESIGNATED);
        documents.put(50L, holder);
        locate();
        when(reader.enumerate(any(DocumentQueryReader.Located.class), anyInt())).thenReturn(
                new DocumentQueryReader.Enumeration(List.of(listed(1), listed(2), listed(3)), false, 0));

        DocumentReconcileService.Reconciled result = service.reconcile(query);

        assertThat(result.stood()).isEqualTo(1);
        assertThat(documents.values()).extracting(Document::getName).doesNotHaveDuplicates()
                .anyMatch(name -> name.startsWith("thread#~"));
        assertThat(statuses).singleElement().asString().startsWith(DocumentQuery.STATUS_SUCCESS);
    }

    @Test
    @DisplayName("새 키의 이름을 어느 version 의 쓴 이름이 쥐고 있으면 그 이름으로 서지 않고 지문 이름으로 선다")
    void aWrittenNameDoesNotGoToANewKey() throws Exception {
        written.add(DocumentEntry.builder().universeId(UNIVERSE).versionId(200L).documentId(1L).name("thread#3").build());
        locate();
        when(reader.enumerate(any(DocumentQueryReader.Located.class), anyInt())).thenReturn(
                new DocumentQueryReader.Enumeration(List.of(listed(1), listed(2), listed(3)), false, 0));

        DocumentReconcileService.Reconciled result = service.reconcile(query);

        assertThat(result.stood()).isEqualTo(1);
        assertThat(documents.values()).extracting(Document::getName)
                .as("그 version 에서 두 문서가 한 이름으로 짚히면 안 된다").doesNotContain("thread#3")
                .anyMatch(name -> name.startsWith("thread#~"));
        assertThat(statuses).singleElement().asString().startsWith(DocumentQuery.STATUS_SUCCESS);
    }

    @Test
    @DisplayName("대소문자만 다른 이름을 어느 version 에서 썼어도 새 키는 그 이름으로 서지 않고 지문 이름으로 선다")
    void aWrittenNameTheDatabaseCallsEqualDoesNotGoToANewKey() throws Exception {
        written.add(DocumentEntry.builder().universeId(UNIVERSE).versionId(200L).documentId(1L).name("THREAD#3").build());
        locate();
        when(reader.enumerate(any(DocumentQueryReader.Located.class), anyInt())).thenReturn(
                new DocumentQueryReader.Enumeration(List.of(listed(1), listed(2), listed(3)), false, 0));

        DocumentReconcileService.Reconciled result = service.reconcile(query);

        assertThat(result.stood()).isEqualTo(1);
        assertThat(documents.values()).extracting(Document::getName)
                .as("쓴 이름은 Document 의 이름 유일 제약 밖이라 DB 가 거절하지 않는다").doesNotContain("thread#3")
                .anyMatch(name -> name.startsWith("thread#~"));
        assertThat(statuses).singleElement().asString().startsWith(DocumentQuery.STATUS_SUCCESS);
    }

    @Test
    @DisplayName("대소문자만 다른 이름을 다른 문서가 쥐고 있어도 새 키는 지문 이름으로 서고 함께 세우던 키도 선다")
    void aNameTheDatabaseCallsEqualDoesNotKeepNewKeysFromStanding() throws Exception {
        Document holder = Document.builder().universeId(UNIVERSE).name("THREAD#3")
                .sourceRef(new DocumentKey(UNIVERSE, 77L, List.of(3)).toJson()).build();
        ReflectionTestUtils.setField(holder, "documentId", 50L);
        documents.put(50L, holder);
        locate();
        when(reader.enumerate(any(DocumentQueryReader.Located.class), anyInt())).thenReturn(
                new DocumentQueryReader.Enumeration(List.of(listed(1), listed(2), listed(3), listed(4)), false, 0));

        DocumentReconcileService.Reconciled result = service.reconcile(query);

        assertThat(result.stood()).isEqualTo(2);
        assertThat(documents.values()).extracting(Document::getName)
                .contains("thread#4").doesNotContain("thread#3")
                .anyMatch(name -> name.startsWith("thread#~"));
        assertThat(statuses).singleElement().asString().startsWith(DocumentQuery.STATUS_SUCCESS);
    }

    @Test
    @DisplayName("active main 에서 문장이 사라지면 그 문서가 은퇴하고, 돌아오면 다시 선다")
    void withdrawalFollowsActiveMain() {
        when(queryRepository.findByVersionIdOrderByNameAsc(MAIN)).thenReturn(List.of());

        assertThat(service.reconcileWithdrawals(UNIVERSE)).isEqualTo(2);
        assertThat(documents.values()).allMatch(d -> Document.RETIRED_UNDESIGNATED.equals(d.getRetiredReason()));

        when(queryRepository.findByVersionIdOrderByNameAsc(MAIN)).thenReturn(List.of(query));
        service.reconcileWithdrawals(UNIVERSE);

        assertThat(documents.values()).as("문장이 revert 로 돌아오면 거둔 결정도 되돌려진다").noneMatch(Document::isRetired);
    }

    private void locate() throws IOException {
        when(reader.locate(any(DocumentQuery.class)))
                .thenReturn(new DocumentQueryReader.Located(query, "SELECT 1", null));
    }

    private static DocumentQueryReader.Listed listed(int key) {
        return new DocumentQueryReader.Listed(List.of(key), 1, null);
    }

    // 이름 유일 제약 — 대소문자를 같게 보는 collation 처럼 비교한다.
    private void rejectTakenName(Document candidate) {
        boolean taken = documents.values().stream()
                .anyMatch(o -> o != candidate && o.getName().equalsIgnoreCase(candidate.getName()));
        if (taken) {
            throw new DataIntegrityViolationException("uq_quvi_document_universe_id_name");
        }
    }

    private void persist(Document document, AtomicLong ids) {
        if (document.getDocumentId() == null) {
            ReflectionTestUtils.setField(document, "documentId", ids.incrementAndGet());
        }
        documents.put(document.getDocumentId(), document);
    }

    private void stand(Long documentId, int key) {
        Document document = Document.builder().universeId(UNIVERSE).name("thread#" + key)
                .sourceRef(new DocumentKey(UNIVERSE, QUERY, List.of(key)).toJson()).build();
        ReflectionTestUtils.setField(document, "documentId", documentId);
        documents.put(documentId, document);
    }
}
