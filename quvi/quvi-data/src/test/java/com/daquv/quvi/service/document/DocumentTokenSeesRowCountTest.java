package com.daquv.quvi.service.document;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.DocumentRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 한 Document Key 의 행 수가 바뀌면 갱신시각 최댓값이 그대로여도 변경 토큰이 바뀐다.
 *
 * <p>토큰이 같으면 호출자는 내용을 아예 읽지 않는다 — 키가 겹쳐 읽지 못하던 문서가 고쳐져도(행 하나가 지워져 최댓값은
 * 그대로) 다시 읽히지 않아 영구히 실패로 남는다. 그리고 갱신시각이 없는 문장, 갱신시각 값이 비어 있는 문서는 토큰을
 * 내지 않아 내용 대조로 간다 — 비어 있는 갱신시각은 본문이 고쳐져도 움직이지 않는다. 토큰은 정합의 열거가 낸다.
 *
 * Rule: DOC-I5
 */
class DocumentTokenSeesRowCountTest {

    private static final Timestamp LATEST = Timestamp.valueOf("2026-09-01 10:00:00");
    private static final String IDENTITY = DocumentKey.identityKey(9L, List.of(7));

    private final DocumentQueryReader reader = mock(DocumentQueryReader.class);
    private DocumentReconcileService service;
    private DocumentQuery query;

    @BeforeEach
    void setUp() throws Exception {
        DocumentRepository documentRepository = mock(DocumentRepository.class);
        when(documentRepository.findByUniverseId(anyLong())).thenReturn(List.of());
        when(documentRepository.findByUniverseIdAndName(anyLong(), anyString())).thenReturn(Optional.empty());
        service = new DocumentReconcileService(mock(DocumentQueryRepository.class), mock(DocumentVersions.class),
                documentRepository, mock(DocumentEntryRepository.class), reader, mock(DocumentQueryStatusService.class),
                new DocumentSet(documentRepository),
                10, 3);
        query = DocumentQuery.builder().id(9L).universeId(1L).name("thread")
                .ref(9L).keyColumns("doc_key").hasUpdatedAt(true).build();
        when(reader.locate(any(DocumentQuery.class))).thenReturn(new DocumentQueryReader.Located(query, "SELECT 1", null));
    }

    @Test
    @DisplayName("행 수가 줄면 최댓값이 같아도 토큰이 바뀐다")
    void aChangedRowCountMovesTheToken() throws Exception {
        String before = tokenWhenEnumerated(3, LATEST);
        String after = tokenWhenEnumerated(2, LATEST);

        assertThat(before).isNotNull();
        assertThat(after).as("같은 토큰이면 고쳐진 문서가 다시 읽히지 않는다").isNotEqualTo(before);
    }

    @Test
    @DisplayName("아무것도 안 바뀌면 토큰도 그대로다")
    void unchangedDocumentKeepsItsToken() throws Exception {
        assertThat(tokenWhenEnumerated(3, LATEST)).isEqualTo(tokenWhenEnumerated(3, LATEST));
    }

    @Test
    @DisplayName("갱신시각을 내지 않는 문장은 토큰이 없다 — 내용을 읽어 판정한다")
    void noUpdatedAtMeansNoToken() throws Exception {
        query.setHasUpdatedAt(false);

        assertThat(tokenWhenEnumerated(3, null)).isNull();
    }

    @Test
    @DisplayName("갱신시각 값이 비어 있는 문서는 토큰이 없다 — 본문이 고쳐져도 움직이지 않는 값이라 내용을 읽어 판정한다")
    void aNullUpdatedAtValueMeansNoToken() throws Exception {
        assertThat(tokenWhenEnumerated(1, null)).isNull();
    }

    private String tokenWhenEnumerated(long rows, Object maxUpdatedAt) throws Exception {
        when(reader.enumerate(any(DocumentQueryReader.Located.class), anyInt())).thenReturn(
                new DocumentQueryReader.Enumeration(
                        List.of(new DocumentQueryReader.Listed(List.of(7), rows, maxUpdatedAt)), false, 0));
        DocumentReconcileService.Reconciled reconciled = service.reconcile(query);
        assertThat(reconciled.failed()).isFalse();
        return reconciled.sourceVersions().get(IDENTITY);
    }
}
