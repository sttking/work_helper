package com.daquv.quvi.service.universe.teardown;

import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.DocumentRepository;
import com.daquv.quvi.service.TextStoreService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** Document Query 와 그것이 낸 Document 행. 문서 본문은 고객 DB 에 있고 quvi-data 가 두지 않으므로 지울 본문이 없다. */
@Component
@RequiredArgsConstructor
public class DocumentTeardown implements UniverseTeardownStep {

    private final DocumentRepository documentRepository;
    private final DocumentQueryRepository documentQueryRepository;
    private final DocumentEntryRepository documentEntryRepository;
    private final TextStoreService textStoreService;

    @Override
    public void count(Long universeId, UniverseDeletionSummary.UniverseDeletionSummaryBuilder summary) {
        summary.documents(documentRepository.findByUniverseId(universeId).size())
                .documentQueries(documentQueryRepository.countByUniverseId(universeId));
    }

    @Override
    public List<Runnable> deletions(Long universeId) {
        return List.of(() -> {
            // 문장 본문은 text_store 에 산다 — 행만 지우면 id 가 다시 쓰일 때 옛 문장이 새 행에 붙는다.
            List<DocumentQuery> queries = documentQueryRepository.findByUniverseIdOrderByNameAsc(universeId);
            textStoreService.deleteByEntityIds(TextStoreEntityType.DOCUMENT_QUERY,
                    queries.stream().map(q -> String.valueOf(q.getId())).toList());
            documentQueryRepository.deleteAll(queries);
            // 쓴 항목이 문서를 가리킨다 — 자식부터.
            documentEntryRepository.deleteAll(documentEntryRepository.findByUniverseId(universeId));
            documentRepository.deleteAll(documentRepository.findByUniverseId(universeId));
        });
    }
}
