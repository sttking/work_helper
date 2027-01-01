package com.daquv.quvi.service.document;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.DocumentRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 새 문서를 세우는 RDB 왕복 수는 새 키 수에 비례하지 않는다. 상한 가까운 문장의 첫 정합이 키마다
 * 이름을 묻고 한 건씩 저장하면 수천 번 왕복한다.
 */
class DocumentStandUpRoundTripsTest {

    @Test
    @DisplayName("새 키가 10건이든 450건이든 RDB 왕복 수가 같다")
    void roundTripsDoNotGrowWithNewKeys() throws Exception {
        Run few = reconcile(10);
        Run many = reconcile(450);

        assertThat(few.stood()).isEqualTo(10);
        assertThat(many.stood()).isEqualTo(450);
        assertThat(many.roundTrips()).isEqualTo(few.roundTrips());
    }

    private record Run(int stood, int roundTrips) {
    }

    @SuppressWarnings("unchecked")
    private static Run reconcile(int newKeys) throws Exception {
        DocumentRepository documentRepository = mock(DocumentRepository.class);
        DocumentEntryRepository entryRepository = mock(DocumentEntryRepository.class);
        when(documentRepository.saveAll(anyIterable())).thenAnswer(inv -> {
            List<Document> saved = new ArrayList<>();
            ((Iterable<Document>) inv.getArgument(0)).forEach(saved::add);
            return saved;
        });
        DocumentQueryReader reader = mock(DocumentQueryReader.class);
        DocumentQuery query = DocumentQuery.builder().id(9L).ref(9L).universeId(1L).name("thread")
                .keyColumns("doc_key").hasUpdatedAt(false).build();
        when(reader.locate(any(DocumentQuery.class))).thenReturn(new DocumentQueryReader.Located(query, "SELECT 1", null));
        List<DocumentQueryReader.Listed> listed = new ArrayList<>();
        for (int i = 0; i < newKeys; i++) {
            listed.add(new DocumentQueryReader.Listed(List.of(i), 1, null));
        }
        when(reader.enumerate(any(DocumentQueryReader.Located.class), anyInt()))
                .thenReturn(new DocumentQueryReader.Enumeration(listed, false, 0));
        DocumentReconcileService service = new DocumentReconcileService(mock(DocumentQueryRepository.class),
                mock(DocumentVersions.class), documentRepository, entryRepository, reader,
                mock(DocumentQueryStatusService.class), new DocumentSet(documentRepository), 5000, 3);

        DocumentReconcileService.Reconciled result = service.reconcile(query);

        int roundTrips = mockingDetails(documentRepository).getInvocations().size()
                + mockingDetails(entryRepository).getInvocations().size();
        return new Run(result.stood(), roundTrips);
    }
}
