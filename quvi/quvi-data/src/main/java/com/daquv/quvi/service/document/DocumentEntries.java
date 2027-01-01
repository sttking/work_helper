package com.daquv.quvi.service.document;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.DocumentEntry;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentRepository;
import com.daquv.quvi.util.InListChunks;

import lombok.RequiredArgsConstructor;

/**
 * 한 version 이 보는 Document 의 항목 — 그 version 에 사람이나 agent 가 쓴 항목이 있으면 그것, 없으면 Document Indexer 가
 * 쓴 항목. 검색·이름으로 읽기·인용 판정이 모두 이것을 본다.
 */
@Component
@RequiredArgsConstructor
public class DocumentEntries {

    private final DocumentRepository documentRepository;
    private final DocumentEntryRepository entryRepository;
    private final DocumentVersions versions;

    /** @param written 이 version 에서 쓴 항목. 없으면 null */
    public record Effective(Document document, DocumentEntry written) {

        public String name() {
            return written != null ? written.getName() : document.getName();
        }

        public String description() {
            return written != null ? written.getDescription() : document.getDescription();
        }

        public boolean drifted() {
            return written != null && written.driftedFrom(document);
        }
    }

    /** 이 version 에서 서 있는 문서 전부. versionId 가 null 이면 active main. */
    public List<Effective> standing(Long universeId, Long versionId) {
        return of(universeId, versionId, documentRepository.findByUniverseIdAndRetiredAtIsNull(universeId));
    }

    public List<Effective> of(Long universeId, Long versionId, List<Document> documents) {
        Long version = versions.resolve(universeId, versionId);
        Map<Long, DocumentEntry> written = version == null || documents.isEmpty() ? Map.of()
                : InListChunks.query(documents.stream().map(Document::getDocumentId).toList(),
                        chunk -> entryRepository.findByVersionIdAndDocumentIdIn(version, chunk)).stream()
                        .collect(Collectors.toMap(DocumentEntry::getDocumentId, Function.identity()));
        List<Effective> out = new ArrayList<>(documents.size());
        for (Document document : documents) {
            out.add(new Effective(document, written.get(document.getDocumentId())));
        }
        return out;
    }

    /**
     * 이 version 에서 그 이름으로 서 있는 문서. 쓴 이름이 Document Indexer 의 이름을 이긴다 — 쓴 항목이 다른 문서의 생성 이름과
     * 같아지는 일은 쓰기가 막지만, 쓴 뒤에 생성된 이름이 겹치면 사람이 고른 쪽이 주소다.
     */
    public Optional<Effective> byName(Long universeId, Long versionId, String name) {
        Effective generated = null;
        for (Effective entry : standing(universeId, versionId)) {
            if (entry.written() != null && name.equals(entry.written().getName())) {
                return Optional.of(entry);
            }
            if (entry.written() == null && name.equals(entry.document().getName())) {
                generated = entry;
            }
        }
        return Optional.ofNullable(generated);
    }
}
