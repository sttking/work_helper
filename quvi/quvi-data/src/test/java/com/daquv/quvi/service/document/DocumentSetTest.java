package com.daquv.quvi.service.document;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.Document;
import com.daquv.quvi.repository.DocumentRepository;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 한 문장이 낸 문서는 은퇴한 것까지 전부, 그 문장의 것만 돌아온다. 문장마다 Universe 의 문서
 * 전부를 읽지 않도록 DB 가 좌표 JSON 으로 먼저 거르므로, 좌표의 직렬화 모양과 그 필터가 어긋나면 여기서 깨진다.
 */
@DisplayName("DocumentSet 은 한 문장이 낸 문서만 돌려준다")
class DocumentSetTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final Integer OTHER_DB_CONN_ID = 2;

    @Autowired private DocumentRepository documentRepository;
    @Autowired private DocumentSet documentSet;

    @Test
    @DisplayName("은퇴한 문서까지 그 문장의 문서만 — ref 가 앞자리로 겹치는 문장과 다른 Universe 의 같은 ref 는 빠진다")
    void returnsOnlyTheDocumentsOfThatQuery() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long otherUniverseId = universeIdFor(OTHER_DB_CONN_ID);
        Document standing = save(universeId, 5L, List.of(1), "standing");
        Document retired = save(universeId, 5L, List.of("a"), "retired");
        retired.retire(Document.RETIRED_SOURCE_GONE);
        documentRepository.saveAndFlush(retired);
        save(universeId, 55L, List.of(1), "longer-ref");
        save(universeId, 6L, List.of(5), "key-looks-like-ref");
        save(otherUniverseId, 5L, List.of(1), "other-universe");

        assertThat(documentSet.of(universeId, 5L))
                .extracting(Document::getDocumentId)
                .containsExactlyInAnyOrder(standing.getDocumentId(), retired.getDocumentId());
    }

    private Document save(Long universeId, Long queryRef, List<Object> key, String name) {
        return documentRepository.saveAndFlush(Document.builder()
                .universeId(universeId)
                .name(name)
                .sourceRef(new DocumentKey(universeId, queryRef, key).toJson())
                .build());
    }

    @Override
    protected List<Integer> connectionIdsUnderTest() {
        return List.of(DB_CONN_ID, OTHER_DB_CONN_ID);
    }
}
