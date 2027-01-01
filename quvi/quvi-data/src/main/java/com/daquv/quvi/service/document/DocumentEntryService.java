package com.daquv.quvi.service.document;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.dto.document.DocumentQueryDtos;
import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.DocumentEntry;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentRepository;
import com.daquv.quvi.service.sl.DescriptionCitations;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.util.Utf8Text;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 사람이나 agent 가 version 위에서 Document 의 name·description 을 쓰고 되돌린다. Semantic Context Skill 처럼 — 쓰기는 살아
 * 있는 Branch 에만 가고, description 은 다른 Document 를 {@code [[이름]]} 으로 인용한다.
 *
 * <p>이름을 바꾸면 그 version 의 다른 쓴 description 이 옛 이름을 인용하던 자리를 새 이름으로 고친다. Document Indexer 가 쓴
 * description 에는 인용이 없으므로 고칠 것이 없다.
 */
@Service
@RequiredArgsConstructor
public class DocumentEntryService {

    private final DocumentRepository documentRepository;
    private final DocumentEntryRepository entryRepository;
    private final DocumentEntries entries;
    private final DocumentVersions versions;
    private final VersionWriteGuard versionWriteGuard;

    /** @param warnings 인용 점검 — 저장은 막지 않는다 */
    public record Written(DocumentQueryDtos.DocumentView document, List<String> warnings) {}

    /** 저장본과 같은 쓰기 — agent 가 제출과 저장본을 견줄 수 있게 지금 이름·설명을 든다. */
    @Getter
    public static final class NoChange extends BusinessException {
        private final String currentName;
        private final String currentDescription;

        NoChange(String currentName, String currentDescription) {
            super(ExceptionMessage.INVALID_INPUT, "바뀐 것이 없습니다.");
            this.currentName = currentName;
            this.currentDescription = currentDescription;
        }
    }

    /**
     * @param documentId  고칠 문서. null 이면 {@code currentName} 으로 찾는다
     * @param currentName 이 version 에서의 지금 이름 — agent 는 이름으로 짚는다
     * @param name        새 이름. null 이나 빈 값이면 지금 이름을 둔다
     * @param description 새 설명. null 이나 빈 값이면 지금 설명을 둔다 — 설명을 비우는 쓰기는 없다
     */
    @Transactional
    public Written write(Long universeId, Long versionId, Long documentId, String currentName, String name,
                         String description, String writer) {
        Long version = writableVersion(universeId, versionId);
        DocumentEntries.Effective target = resolve(universeId, version, documentId, currentName);
        Document document = target.document();
        String newName = name == null || name.isBlank() ? target.name() : normalizeName(name);
        String newDescription = description == null || description.isBlank()
                ? target.description() : normalizeDescription(description);
        if (newName.equals(target.name()) && Objects.equals(newDescription, target.description())
                && target.written() != null && !target.drifted()) {
            throw new NoChange(target.name(), target.description());
        }
        rejectTakenName(universeId, version, document, newName);

        String oldName = target.name();
        DocumentEntry entry = target.written() != null ? target.written() : DocumentEntry.builder()
                .universeId(universeId)
                .versionId(version)
                .documentId(document.getDocumentId())
                .build();
        if (!newName.equals(oldName)) {
            renameCitations(universeId, version, document.getDocumentId(), oldName, newName);
        }
        entry.setName(newName);
        entry.setDescription(newDescription);
        // 쓰는 사람이 지금 본문을 기준으로 썼다 — drift 는 여기서 풀린다.
        entry.setBaseHash(document.getRawHash());
        entry.setWrittenBy(writer);
        entryRepository.save(entry);
        DocumentEntries.Effective saved = new DocumentEntries.Effective(document, entry);
        return new Written(DocumentQueryService.documentView(saved),
                citationWarnings(universeId, version, document.getDocumentId(), newDescription));
    }

    /** 쓴 항목을 지워 Document Indexer 의 항목으로 돌아간다. 이름이 바뀌면 인용도 따라간다. */
    @Transactional
    public DocumentQueryDtos.DocumentView revert(Long universeId, Long versionId, Long documentId,
                                                 String currentName) {
        Long version = writableVersion(universeId, versionId);
        DocumentEntries.Effective target = resolve(universeId, version, documentId, currentName);
        if (target.written() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 Document 에는 이 version 에서 쓴 항목이 없습니다 — 이미 Document Indexer 의 항목입니다.");
        }
        Document document = target.document();
        rejectTakenName(universeId, version, document, document.getName());
        if (!document.getName().equals(target.name())) {
            renameCitations(universeId, version, document.getDocumentId(), target.name(), document.getName());
        }
        entryRepository.delete(target.written());
        return DocumentQueryService.documentView(new DocumentEntries.Effective(document, null));
    }

    /** 이 version 의 쓴 description 이 가리키는 인용 중 서 있는 문서에 닿지 않는 것 — 문서 이름 → 문제 목록. */
    public Map<String, List<String>> citationIssues(Long universeId, Long versionId) {
        Long version = versions.resolve(universeId, versionId);
        Map<String, List<String>> out = new LinkedHashMap<>();
        if (version == null) {
            return out;
        }
        for (DocumentEntries.Effective e : entries.of(universeId, version, documentRepository.findByUniverseId(universeId))) {
            if (e.written() == null || e.document().isRetired()) {
                continue;
            }
            List<String> issues = citationWarnings(universeId, version, e.document().getDocumentId(), e.description());
            if (!issues.isEmpty()) {
                out.put(e.name(), issues);
            }
        }
        return out;
    }

    List<String> citationWarnings(Long universeId, Long version, Long selfId, String description) {
        List<String> warnings = new ArrayList<>();
        if (description == null || !DescriptionCitations.hasCitation(description)) {
            return warnings;
        }
        List<DocumentEntries.Effective> all =
                entries.of(universeId, version, documentRepository.findByUniverseId(universeId));
        for (DescriptionCitations.Citation citation : DescriptionCitations.parse(description)) {
            String cited = citation.target().trim();
            DocumentEntries.Effective hit = all.stream()
                    .filter(e -> cited.equals(e.name()))
                    .findFirst().orElse(null);
            if (hit == null) {
                warnings.add("[[" + cited + "]] — 이 이름의 Document 가 없습니다.");
            } else if (Objects.equals(hit.document().getDocumentId(), selfId)) {
                warnings.add("[[" + cited + "]] — 자기 자신을 인용합니다.");
            } else if (hit.document().isRetired()) {
                warnings.add("[[" + cited + "]] — 은퇴한 Document 라 agent 가 읽지 못합니다.");
            }
        }
        return warnings;
    }

    private void renameCitations(Long universeId, Long version, Long renamedId, String oldName, String newName) {
        for (DocumentEntry other : entryRepository.findByVersionId(version)) {
            if (Objects.equals(other.getDocumentId(), renamedId) || other.getDescription() == null
                    || !DescriptionCitations.citesName(other.getDescription(), oldName)) {
                continue;
            }
            String rewritten = DescriptionCitations.renameName(other.getDescription(), oldName, newName);
            if (Utf8Text.exceedsBytes(rewritten, Document.MAX_DESCRIPTION)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이름을 '" + newName + "'(으)로 바꾸면 이 이름을 "
                        + "인용하는 Document '" + other.getName() + "' 의 설명이 UTF-8 " + Document.MAX_DESCRIPTION
                        + "바이트를 넘습니다. 그 설명을 먼저 줄이세요.");
            }
            other.setDescription(rewritten);
            entryRepository.save(other);
        }
    }

    /** 이 version 에서 다른 문서가 이미 그 이름으로 짚히면 거절한다 — 이름이 agent 가 문서를 짚는 주소다. */
    private void rejectTakenName(Long universeId, Long version, Document self, String name) {
        boolean taken = entries.of(universeId, version, documentRepository.findByUniverseId(universeId)).stream()
                .anyMatch(e -> !Objects.equals(e.document().getDocumentId(), self.getDocumentId())
                        && (name.equals(e.name()) || name.equals(e.document().getName())));
        if (taken) {
            throw new BusinessException(ExceptionMessage.DUPLICATE_RESOURCE,
                    "이 이름은 다른 Document 가 쓰고 있습니다: " + name);
        }
    }

    private DocumentEntries.Effective resolve(Long universeId, Long version, Long documentId, String currentName) {
        if (documentId != null) {
            Document document = documentRepository.findById(documentId)
                    .filter(d -> Objects.equals(d.getUniverseId(), universeId))
                    .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                            "Document 가 없습니다: id=" + documentId));
            return entries.of(universeId, version, List.of(document)).get(0);
        }
        if (currentName == null || currentName.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "고칠 Document 의 이름이 필요합니다.");
        }
        return entries.of(universeId, version, documentRepository.findByUniverseId(universeId)).stream()
                .filter(e -> currentName.equals(e.name()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "이 이름의 Document 가 없습니다: " + currentName));
    }

    private Long writableVersion(Long universeId, Long versionId) {
        Long version = versions.resolve(universeId, versionId);
        if (version == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "이 Universe 에는 Semantic Layer version 이 없습니다.");
        }
        versionWriteGuard.rejectIfNotWritable(version);
        return version;
    }

    private static String normalizeName(String raw) {
        String name = DocumentNames.citable(raw);
        if (name.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이름이 비어 있습니다.");
        }
        if (Utf8Text.exceedsBytes(name, Document.MAX_NAME)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이름은 UTF-8 " + Document.MAX_NAME
                    + "바이트(한글 약 " + Document.MAX_NAME / 3 + "자)까지입니다.");
        }
        return name;
    }

    private static String normalizeDescription(String raw) {
        String description = raw.strip();
        if (Utf8Text.exceedsBytes(description, Document.MAX_DESCRIPTION)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "설명은 UTF-8 " + Document.MAX_DESCRIPTION
                    + "바이트(한글 약 " + Document.MAX_DESCRIPTION / 3 + "자)까지입니다.");
        }
        return description;
    }
}
