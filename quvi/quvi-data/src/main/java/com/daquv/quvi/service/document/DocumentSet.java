package com.daquv.quvi.service.document;

import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.repository.DocumentRepository;

import lombok.RequiredArgsConstructor;

/** Document Query 하나가 낸 문서들 — 은퇴한 것을 포함한다. */
@Component
@RequiredArgsConstructor
public class DocumentSet {

    private final DocumentRepository documentRepository;

    /** 이 문장이 낸 문서 전부 — 은퇴 포함. 문서는 version 이 함께 쓰므로 어느 version 의 행으로 물어도 같다. */
    public List<Document> of(DocumentQuery query) {
        return of(query.getUniverseId(), query.getRef());
    }

    public List<Document> of(Long universeId, Long queryRef) {
        // Universe 의 문서 전부(은퇴 포함)를 문장마다 다시 읽지 않도록 DB 가 먼저 거른다. 패턴은 넉넉히 걸리므로 좌표로 확인한다.
        List<Document> candidates = queryRef == null
                ? documentRepository.findByUniverseId(universeId)
                : documentRepository.findByUniverseIdAndSourceRefLike(universeId, DocumentKey.queryRefPattern(queryRef));
        return candidates.stream()
                .filter(document -> Objects.equals(queryRef, queryRefOf(document)))
                .toList();
    }

    /** 이 문서를 낸 Document Query 의 ref. 좌표를 읽지 못하면 null. */
    public static Long queryRefOf(Document document) {
        if (!Document.SOURCE_DOCUMENT_QUERY.equals(document.getSourceType())) {
            return null;
        }
        try {
            return DocumentKey.parse(document.getSourceRef()).queryRef();
        } catch (IllegalArgumentException notADocumentCoordinate) {
            return null;
        }
    }
}
