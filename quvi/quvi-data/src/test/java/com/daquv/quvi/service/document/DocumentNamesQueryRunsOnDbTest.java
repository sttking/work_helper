package com.daquv.quvi.service.document;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.DocumentEntry;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentRepository;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 정합이 쥔 이름을 한 번에 읽는 두 JPQL 은 DB 가 받는 질의이고, 그 Universe 의 Document 이름과 어느
 * version 에서든 쓴 이름만 낸다.
 */
class DocumentNamesQueryRunsOnDbTest extends BaseIntegrationTest {

    // 다른 시험이 만들지 않는 범위 — 행은 시험 transaction 과 함께 걷힌다.
    private static final long UNIVERSE = 987_654_322L;
    private static final long OTHER = 987_654_323L;

    @Autowired private DocumentRepository documentRepository;
    @Autowired private DocumentEntryRepository entryRepository;

    @Test
    void 쥔_이름은_그_Universe_의_Document_이름과_쓴_이름이다() {
        Document mine = documentRepository.save(document(UNIVERSE, "thread#1"));
        documentRepository.save(document(OTHER, "thread#2"));
        entryRepository.save(entry(UNIVERSE, 1L, mine.getDocumentId(), "written"));
        entryRepository.save(entry(UNIVERSE, 2L, mine.getDocumentId(), "written"));
        entryRepository.save(entry(OTHER, 3L, mine.getDocumentId(), "elsewhere"));

        List<String> documentNames = documentRepository.findNamesByUniverseId(UNIVERSE);
        List<String> writtenNames = entryRepository.findNamesByUniverseId(UNIVERSE);

        assertThat(documentNames).containsExactly("thread#1");
        assertThat(writtenNames).containsExactly("written");
    }

    private static Document document(long universeId, String name) {
        return Document.builder().universeId(universeId).name(name)
                .sourceRef(new DocumentKey(universeId, 9L, List.of(name)).toJson()).build();
    }

    private static DocumentEntry entry(long universeId, long versionId, long documentId, String name) {
        return DocumentEntry.builder().universeId(universeId).versionId(versionId).documentId(documentId).name(name)
                .build();
    }
}
