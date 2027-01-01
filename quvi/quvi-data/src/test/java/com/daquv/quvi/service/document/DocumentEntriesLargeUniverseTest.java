package com.daquv.quvi.service.document;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.DocumentEntry;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentRepository;
import com.daquv.quvi.util.InListChunks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — Document 가 1000개를 넘는 Universe 에서도 쓴 항목을 묻는 IN 인자는 {@link InListChunks#SIZE} 를
 * 넘지 않고, 청크로 나눠 물어도 모든 Document 가 자기 쓴 항목과 짝지어진다. 한 문장이 Document 수천 개를 내는 것이 정상
 * 규모이고, Oracle 은 1000개를 넘는 IN 에서 실패한다.
 */
class DocumentEntriesLargeUniverseTest {

    private static final Long UNIVERSE_ID = 3L;
    private static final Long VERSION_ID = 9L;
    private static final int DOCUMENTS = 1_200;

    @Test
    void Document_가_1000개를_넘어도_IN_한도_안에서_묻고_쓴_항목은_자기_Document_에_붙는다() {
        List<Document> documents = new ArrayList<>();
        LongStream.rangeClosed(1, DOCUMENTS).forEach(id -> {
            Document d = mock(Document.class);
            when(d.getDocumentId()).thenReturn(id);
            documents.add(d);
        });
        DocumentRepository documentRepository = mock(DocumentRepository.class);
        when(documentRepository.findByUniverseIdAndRetiredAtIsNull(UNIVERSE_ID)).thenReturn(documents);

        List<Integer> askedSizes = new ArrayList<>();
        DocumentEntryRepository entryRepository = mock(DocumentEntryRepository.class);
        when(entryRepository.findByVersionIdAndDocumentIdIn(eq(VERSION_ID), any())).thenAnswer(call -> {
            Collection<Long> ids = call.getArgument(1);
            askedSizes.add(ids.size());
            // 짝수 id 의 Document 만 이 version 에서 쓴 항목이 있다.
            return ids.stream().filter(id -> id % 2 == 0)
                    .map(id -> DocumentEntry.builder().versionId(VERSION_ID).documentId(id).name("n" + id).build())
                    .toList();
        });
        DocumentVersions versions = mock(DocumentVersions.class);
        when(versions.resolve(UNIVERSE_ID, VERSION_ID)).thenReturn(VERSION_ID);

        List<DocumentEntries.Effective> standing = new DocumentEntries(documentRepository, entryRepository, versions)
                .standing(UNIVERSE_ID, VERSION_ID);

        assertThat(askedSizes).isNotEmpty().allSatisfy(size -> assertThat(size).isLessThanOrEqualTo(InListChunks.SIZE));
        assertThat(standing).hasSize(DOCUMENTS);
        assertThat(standing).allSatisfy(e -> {
            Long id = e.document().getDocumentId();
            if (id % 2 == 0) {
                assertThat(e.written()).isNotNull();
                assertThat(e.written().getDocumentId()).isEqualTo(id);
            } else {
                assertThat(e.written()).isNull();
            }
        });
    }
}
