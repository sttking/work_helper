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
 * Purpose: invariant — 고객 행이 그대로여도 Document Query 의 문장(본문·DB Source)이 바뀌면 변경 토큰이 바뀐다.
 *
 * <p>토큰이 같으면 쓰기는 문서를 아예 읽지 않는다 — 맥락 컬럼을 더한 수정이 main 에 올라 모든 문서의 글이 바뀌어도
 * (갱신시각 최댓값, 행 수) 는 그대로라, 문장이 토큰에 없으면 항목이 옛 글로 쓰인 채 남는다.
 *
 * Rule: DOC-I5
 */
class DocumentTokenSeesTheStatementTest {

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
        query = DocumentQuery.builder().id(9L).universeId(1L).name("thread").universeSourceId(4L)
                .ref(9L).keyColumns("doc_key").hasUpdatedAt(true).build();
        when(reader.enumerate(any(DocumentQueryReader.Located.class), anyInt())).thenReturn(
                new DocumentQueryReader.Enumeration(
                        List.of(new DocumentQueryReader.Listed(List.of(7), 3, LATEST)), false, 0));
    }

    @Test
    @DisplayName("본문이 바뀌면 고객 행이 그대로여도 토큰이 바뀐다")
    void anEditedStatementMovesTheToken() throws Exception {
        String before = tokenUnder("SELECT doc_key, body, updated_at FROM t");
        String after = tokenUnder("SELECT doc_key, title || body AS body, updated_at FROM t");

        assertThat(before).isNotNull();
        assertThat(after).as("같은 토큰이면 바뀐 글이 다시 읽히지 않는다").isNotEqualTo(before);
    }

    @Test
    @DisplayName("DB Source 가 바뀌면 같은 본문이어도 토큰이 바뀐다")
    void anotherDbSourceMovesTheToken() throws Exception {
        String before = tokenUnder("SELECT doc_key, body, updated_at FROM t");
        query.setUniverseSourceId(5L);

        assertThat(tokenUnder("SELECT doc_key, body, updated_at FROM t")).isNotEqualTo(before);
    }

    @Test
    @DisplayName("문장도 고객 행도 그대로면 토큰도 그대로다")
    void theSameStatementKeepsTheToken() throws Exception {
        assertThat(tokenUnder("SELECT doc_key, body, updated_at FROM t"))
                .isEqualTo(tokenUnder("SELECT doc_key, body, updated_at FROM t"));
    }

    private String tokenUnder(String sql) throws Exception {
        when(reader.locate(any(DocumentQuery.class))).thenReturn(new DocumentQueryReader.Located(query, sql, null));
        DocumentReconcileService.Reconciled reconciled = service.reconcile(query);
        assertThat(reconciled.failed()).isFalse();
        return reconciled.sourceVersions().get(IDENTITY);
    }
}
