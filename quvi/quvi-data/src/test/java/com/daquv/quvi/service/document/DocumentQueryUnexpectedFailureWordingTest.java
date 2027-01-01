package com.daquv.quvi.service.document;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.DocumentRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Document Query 의 문장 상태에 남는 실패는, 고객 DB 가 그 문장을 거부한 것이면 그 사유 그대로이고,
 * 그 밖의 예기치 않은 실패(서버 쪽 결함)이면 정해진 문구와 오류 ID 뿐이다 — 예외 원문은 상태에 오르지 않는다.
 *
 * Rule: SS-I9
 */
class DocumentQueryUnexpectedFailureWordingTest {

    private final DocumentQueryReader reader = mock(DocumentQueryReader.class);
    private final List<String> statuses = new ArrayList<>();
    private DocumentReconcileService service;
    private DocumentQuery query;

    @BeforeEach
    void setUp() {
        DocumentQueryStatusService statusService = mock(DocumentQueryStatusService.class);
        doAnswer(inv -> statuses.add(inv.getArgument(2)))
                .when(statusService).record(anyLong(), anyString(), anyString());
        DocumentRepository documentRepository = mock(DocumentRepository.class);
        service = new DocumentReconcileService(mock(DocumentQueryRepository.class), mock(DocumentVersions.class),
                documentRepository, mock(DocumentEntryRepository.class), reader, statusService,
                new DocumentSet(documentRepository), 10, 1);
        query = DocumentQuery.builder().id(9L).ref(9L).universeId(1L).versionId(100L).name("thread")
                .keyColumns("doc_key").hasUpdatedAt(false).operatorUserId("curator").build();
    }

    @AfterEach
    void clearMdc() {
        MDC.remove("requestId");
    }

    @Test
    void theCustomerDbsRefusalOfTheStatementStaysAsWritten() throws Exception {
        String raw = "ERROR: relation \"memo\" does not exist";
        when(reader.locate(any(DocumentQuery.class)))
                .thenThrow(new DocumentReadFailure(DocumentReadFailure.Kind.CUSTOMER_DB, raw));

        service.reconcile(query);

        assertThat(statuses).containsExactly(raw);
    }

    @Test
    void anUnexpectedFailureShowsTheFixedWordingAndTheErrorIdOnly() throws Exception {
        MDC.put("requestId", "req-1");
        when(reader.locate(any(DocumentQuery.class)))
                .thenThrow(new IllegalStateException("text_store lookup failed at jdbc:h2:tcp://10.0.0.5/quvi"));

        service.reconcile(query);

        assertThat(statuses).singleElement().asString().contains("req-1").doesNotContain("10.0.0.5");
    }

    @Test
    void outsideARequestTheUnexpectedFailureStillCarriesAnErrorId() throws Exception {
        when(reader.locate(any(DocumentQuery.class))).thenThrow(new NullPointerException());

        service.reconcile(query);

        assertThat(statuses).singleElement().asString().containsPattern("오류 ID: \\S+\\)")
                .doesNotContain("NullPointerException");
    }
}
