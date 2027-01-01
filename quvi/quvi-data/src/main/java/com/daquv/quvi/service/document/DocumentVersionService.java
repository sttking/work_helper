package com.daquv.quvi.service.document;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.DocumentEntry;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.DocumentRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.spec.FieldSpec;
import com.daquv.quvi.util.InListChunks;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Document 가 version 축에서 하는 일 — fork 복사, version 삭제, diff 투영, diff 반영.
 *
 * <p>축에 오르는 것은 사람이 쓴 것뿐이다: Document Query(문장·담당자·설명)와 사람이나 agent 가 쓴 항목. 어떤 Document 가
 * 서 있는지, 본문 checksum, Document Indexer 가 쓴 항목은 여기 없다 — version 들이 함께 쓰므로 fork·merge·revert 가 옮길 것이
 * 없다.
 *
 * <p>문장은 이름으로 짝짓고 ref 를 따라 옮긴다 — merge 가 행에 새 id 를 주어도 ref 가 같아 그 문서가 끊기지 않는다. 쓴 항목은
 * 문서의 생성 이름으로 짝짓는다 — 생성 이름은 한 번 쓰이면 옮기지 않으므로 diff 의 양쪽에서 같은 문서를 가리킨다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentVersionService {

    public static final String FIELD_REF = "ref";
    public static final String FIELD_SOURCE = "universeSourceId";
    public static final String FIELD_DESCRIPTION = "description";
    public static final String FIELD_OPERATOR = "operator";
    public static final String FIELD_KEY_COLUMNS = "keyColumns";
    public static final String FIELD_UPDATED_AT = "hasUpdatedAt";
    public static final String FIELD_SQL = "sql";

    public static final String FIELD_NAME = "name";
    public static final String FIELD_BASE = "contentBasis";

    /** diff 가 보는 문장 하나. */
    public record QuerySnapshot(String ref, String universeSourceId, String description, String operator,
                                String keyColumns, String hasUpdatedAt, String sql) {}

    public static final List<FieldSpec<QuerySnapshot>> QUERY_FIELDS = List.of(
            FieldSpec.readOnly(FIELD_REF, QuerySnapshot::ref),
            FieldSpec.readOnly(FIELD_SOURCE, QuerySnapshot::universeSourceId),
            FieldSpec.readOnly(FIELD_DESCRIPTION, QuerySnapshot::description),
            FieldSpec.readOnly(FIELD_OPERATOR, QuerySnapshot::operator),
            FieldSpec.readOnly(FIELD_KEY_COLUMNS, QuerySnapshot::keyColumns),
            FieldSpec.readOnly(FIELD_UPDATED_AT, QuerySnapshot::hasUpdatedAt),
            FieldSpec.readOnly(FIELD_SQL, QuerySnapshot::sql));

    /** diff 가 보는 쓴 항목 하나. {@code contentBasis} 가 바뀌면 그 항목을 지금 본문에 맞춰 다시 본 것이다. */
    public record EntrySnapshot(String name, String description, String contentBasis) {}

    public static final List<FieldSpec<EntrySnapshot>> ENTRY_FIELDS = List.of(
            FieldSpec.readOnly(FIELD_NAME, EntrySnapshot::name),
            FieldSpec.readOnly(FIELD_DESCRIPTION, EntrySnapshot::description),
            FieldSpec.readOnly(FIELD_BASE, EntrySnapshot::contentBasis));

    /** main 의 문장이 바뀌었을 수 있다 — 커밋 뒤에 그 Universe 를 정합한다. */
    public record DefinitionsChanged(Long universeId) {}

    private final DocumentQueryRepository queryRepository;
    private final DocumentEntryRepository entryRepository;
    private final DocumentRepository documentRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final TextStoreService textStoreService;
    private final ApplicationEventPublisher eventPublisher;
    private final DocumentRefreshRunner refreshRunner;
    private final DocumentEntries entries;

    // ─── diff 투영 ─────────────────────────────────────────────────

    /** 문장 이름 → 그 version 의 문장 투영. */
    @Transactional(readOnly = true)
    public Map<String, QuerySnapshot> querySnapshot(Long versionId) {
        Map<String, QuerySnapshot> out = new LinkedHashMap<>();
        for (DocumentQuery q : queryRepository.findByVersionIdOrderByNameAsc(versionId)) {
            out.put(q.getName(), new QuerySnapshot(String.valueOf(q.getRef()), String.valueOf(q.getUniverseSourceId()),
                    q.getDescription(), q.getOperatorUserId(), q.getKeyColumns(), String.valueOf(q.updatedAtPresent()),
                    sqlOf(q)));
        }
        return out;
    }

    /** 문서의 생성 이름 → 그 version 의 쓴 항목 투영. */
    @Transactional(readOnly = true)
    public Map<String, EntrySnapshot> entrySnapshot(Long versionId) {
        List<DocumentEntry> written = entryRepository.findByVersionId(versionId);
        Map<Long, Document> documents = documentsOf(written.stream().map(DocumentEntry::getDocumentId).toList());
        Map<String, EntrySnapshot> out = new LinkedHashMap<>();
        for (DocumentEntry e : written) {
            Document document = documents.get(e.getDocumentId());
            if (document != null) {
                out.put(document.getName(), new EntrySnapshot(e.getName(), e.getDescription(), e.getBaseHash()));
            }
        }
        return out;
    }

    // ─── fork · 삭제 ───────────────────────────────────────────────

    /** 원본 version 의 문장과 쓴 항목을 대상 version 으로 옮겨 심는다 — 행은 새 id 를 받고 ref 는 그대로다. */
    @Transactional
    public void forkToScope(Long fromVersionId, Long toVersionId) {
        for (DocumentQuery source : queryRepository.findByVersionIdOrderByNameAsc(fromVersionId)) {
            copyQuery(source, toVersionId);
        }
        for (DocumentEntry source : entryRepository.findByVersionId(fromVersionId)) {
            entryRepository.save(copyEntry(source, toVersionId));
        }
    }

    @Transactional
    public void deleteByScope(Long versionId) {
        for (DocumentQuery query : queryRepository.findByVersionIdOrderByNameAsc(versionId)) {
            textStoreService.deleteByEntity(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(query.getId()));
            queryRepository.delete(query);
        }
        entryRepository.deleteAll(entryRepository.findByVersionId(versionId));
    }

    // ─── diff 반영 ─────────────────────────────────────────────────

    /**
     * 문장 diff 항목 하나를 대상 version 에 반영한다. 값은 {@code sourceVersionId} 의 같은 이름 행에서 읽고, 무엇을 옮길지는 항목의
     * 변경 목록이 정한다 — rebase 에서 사람이 ours 를 고른 칸은 목록에서 빠져 오고, 그 칸은 대상의 값이 남는다.
     *
     * <p>계약 — ADDED 는 다른 항목 뒤에 부르고, 다 반영한 뒤 {@link #settleMovedQueries} 를 부른다. 그 전에는 한 ref 를 두
     * 행이 들 수 있다.
     */
    @Transactional
    public void applyQueryDiff(DiffEntry entry, Long targetVersionId, Long sourceVersionId) {
        String name = entry.getName();
        Optional<DocumentQuery> target = queryRepository.findByVersionIdAndName(targetVersionId, name);
        Optional<DocumentQuery> source = sourceVersionId == null ? Optional.empty()
                : queryRepository.findByVersionIdAndName(sourceVersionId, name);
        switch (entry.getStatus()) {
            case DELETED -> target.ifPresent(q -> {
                // 이름이 바뀐 문장은 옛 이름의 DELETED 와 새 이름의 ADDED 로 온다(새 이름을 다른 문장이 쓰고 있었으면 MODIFIED).
                // 같은 ref 가 원본에 남아 있으면 지우지 않는다 — ADDED 가 이 행의 이름을 바꾸거나 settleMovedQueries 가 걷는다.
                boolean renamed = sourceVersionId != null
                        && queryRepository.findByVersionIdAndRef(sourceVersionId, q.getRef()).isPresent();
                if (!renamed) {
                    textStoreService.deleteByEntity(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(q.getId()));
                    queryRepository.delete(q);
                }
            });
            case ADDED -> {
                if (source.isEmpty()) {
                    log.warn("[Document] diff 원본이 없다 — 건너뛴다: name={}, sourceVersionId={}", name, sourceVersionId);
                    return;
                }
                DocumentQuery sameRef = target.orElseGet(() ->
                        queryRepository.findByVersionIdAndRef(targetVersionId, source.get().getRef()).orElse(null));
                if (sameRef != null) {
                    sameRef.setName(name);
                    applyFields(allQueryFields(), source.get(), sameRef);
                } else {
                    copyQuery(source.get(), targetVersionId);
                }
            }
            case MODIFIED -> {
                if (target.isEmpty() || source.isEmpty()) {
                    log.warn("[Document] diff 적용 대상이 없다 — 건너뛴다: name={}, target={}, source={}",
                            name, targetVersionId, sourceVersionId);
                    return;
                }
                Set<String> changed = changedFields(entry);
                if (changed.contains(FIELD_REF)) {
                    // 이 이름을 다른 문장이 이어받는다 — 앞 문장의 실행 기록을 물려주지 않는다.
                    target.get().setLastRunStatus(source.get().getLastRunStatus());
                    target.get().setLastRunMessage(source.get().getLastRunMessage());
                    target.get().setLastRunAt(source.get().getLastRunAt());
                }
                applyFields(changed, source.get(), target.get());
            }
        }
        publishIfMain(targetVersionId);
    }

    /**
     * 이름이 다른 문장으로 넘어간 항목을 ref 로 매듭짓는다 — 옮겨 간 문장의 옛 이름 행을 걷어 한 version 에 ref 하나가 행 하나로
     * 남게 한다. diff 를 다 반영한 뒤에 불러야 한다: 두 문장이 이름을 맞바꾸는 diff 는 반영 도중에만 ref 가 겹친다.
     *
     * @throws BusinessException 고른 항목만으로는 원본에 살아 있는 문장이 대상에서 사라질 때
     */
    @Transactional
    public void settleMovedQueries(SlDiffResult diff, Long targetVersionId, Long sourceVersionId) {
        List<DiffEntry> moved = diff.getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.DOCUMENT_QUERY)
                .filter(e -> e.getStatus() == DiffStatus.ADDED
                        || (e.getStatus() == DiffStatus.MODIFIED && e.changesField(FIELD_REF)))
                .toList();
        if (moved.isEmpty() || sourceVersionId == null) {
            return;
        }
        List<DocumentQuery> rows = queryRepository.findByVersionIdOrderByNameAsc(targetVersionId);
        Map<String, Long> refByName = rows.stream()
                .collect(Collectors.toMap(DocumentQuery::getName, DocumentQuery::getRef));
        Map<Long, String> nameByMovedRef = new HashMap<>();
        for (DiffEntry e : moved) {
            Long ref = refByName.get(e.getName());
            if (ref != null) {
                nameByMovedRef.put(ref, e.getName());
            }
        }
        for (DocumentQuery row : rows) {
            String name = nameByMovedRef.get(row.getRef());
            if (name != null && !name.equals(row.getName())) {
                textStoreService.deleteByEntity(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(row.getId()));
                queryRepository.delete(row);
            }
        }
        rejectLostQueries(moved, Set.copyOf(refByName.values()), sourceVersionId);
    }

    // 이름만 넘겨주고 자기 새 이름은 고르지 않은 문장 — 두면 그 문장이 말없이 사라지고 문서가 은퇴한다.
    private void rejectLostQueries(List<DiffEntry> moved, Set<Long> standingRefs, Long sourceVersionId) {
        for (DocumentQuery source : queryRepository.findByVersionIdOrderByNameAsc(sourceVersionId)) {
            if (standingRefs.contains(source.getRef())) {
                continue;
            }
            String ref = String.valueOf(source.getRef());
            for (DiffEntry e : moved) {
                boolean gaveUpName = e.getStatus() == DiffStatus.MODIFIED && e.getChanges().stream()
                        .anyMatch(c -> FIELD_REF.equals(c.getField()) && ref.equals(c.getOldValue()));
                if (gaveUpName) {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                            "Document Query '" + e.getName() + "' 의 이름이 '" + source.getName()
                                    + "' (으)로 바뀌고 그 이름을 다른 문장이 씁니다 — 두 항목을 함께 골라주세요.");
                }
            }
        }
    }

    /** 쓴 항목 diff 항목 하나 — 키는 문서의 생성 이름이다. */
    @Transactional
    public void applyEntryDiff(DiffEntry entry, Long targetVersionId, Long sourceVersionId) {
        LayerVersion target = layerVersionRepository.findById(targetVersionId).orElse(null);
        if (target == null) {
            return;
        }
        Document document = documentRepository.findByUniverseIdAndName(target.getUniverseId(), entry.getName())
                .orElse(null);
        if (document == null) {
            log.warn("[Document] diff 의 문서가 없다 — 건너뛴다: name={}", entry.getName());
            return;
        }
        Optional<DocumentEntry> existing =
                entryRepository.findByVersionIdAndDocumentId(targetVersionId, document.getDocumentId());
        Optional<DocumentEntry> source = sourceVersionId == null ? Optional.empty()
                : entryRepository.findByVersionIdAndDocumentId(sourceVersionId, document.getDocumentId());
        switch (entry.getStatus()) {
            case DELETED -> existing.ifPresent(entryRepository::delete);
            case ADDED, MODIFIED -> {
                if (source.isEmpty()) {
                    log.warn("[Document] diff 원본 항목이 없다 — 건너뛴다: name={}", entry.getName());
                    return;
                }
                DocumentEntry row = existing.orElseGet(() -> copyEntry(source.get(), targetVersionId));
                Set<String> changed = entry.getStatus() == DiffStatus.ADDED
                        ? Set.of(FIELD_NAME, FIELD_DESCRIPTION, FIELD_BASE) : changedFields(entry);
                if (changed.contains(FIELD_NAME)) row.setName(source.get().getName());
                if (changed.contains(FIELD_DESCRIPTION)) row.setDescription(source.get().getDescription());
                if (changed.contains(FIELD_BASE)) row.setBaseHash(source.get().getBaseHash());
                row.setWrittenBy(source.get().getWrittenBy());
                entryRepository.save(row);
            }
        }
    }

    /**
     * diff 가 쓴 항목을 옮긴 문서 중 하나라도 대상 version 에서 다른 문서가 이미 짚히는 이름으로 서면 거절한다 — 쓰기의 이름 점검을
     * merge·rebase·되돌리기에도 건다. diff 를 다 반영한 뒤에 불러야 한다.
     */
    @Transactional
    public void rejectTakenNames(SlDiffResult diff, Long targetVersionId) {
        // 항목마다 보지 않고 다 옮긴 뒤에 본다 — 두 문서가 이름을 맞바꾸는 diff 는 반영 도중에만 겹친다.
        Set<String> touched = diff.getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.DOCUMENT_ENTRY)
                .map(DiffEntry::getName)
                .collect(Collectors.toSet());
        if (touched.isEmpty()) {
            return;
        }
        LayerVersion target = layerVersionRepository.findById(targetVersionId).orElse(null);
        if (target == null) {
            return;
        }
        List<DocumentEntries.Effective> all = entries.of(target.getUniverseId(), targetVersionId,
                documentRepository.findByUniverseId(target.getUniverseId()));
        Map<String, Set<Long>> holders = new HashMap<>();
        for (DocumentEntries.Effective e : all) {
            Long id = e.document().getDocumentId();
            holders.computeIfAbsent(e.name(), k -> new HashSet<>()).add(id);
            holders.computeIfAbsent(e.document().getName(), k -> new HashSet<>()).add(id);
        }
        for (DocumentEntries.Effective e : all) {
            if (!touched.contains(e.document().getName())) {
                continue;
            }
            Set<Long> others = new HashSet<>(holders.get(e.name()));
            others.remove(e.document().getDocumentId());
            if (!others.isEmpty()) {
                throw new BusinessException(ExceptionMessage.DUPLICATE_RESOURCE,
                        "이 이름은 다른 Document 가 쓰고 있습니다: " + e.name()
                                + " — Branch 에서 한쪽 이름을 바꾼 뒤 다시 시도해주세요.");
            }
        }
    }

    /** merge 가 새 main 을 다 쌓고 커밋한 뒤 — 그때 active main 이 바뀌어 있다. */
    @TransactionalEventListener
    public void onDefinitionsChanged(DefinitionsChanged event) {
        refreshRunner.requestRefresh(event.universeId());
    }

    private void publishIfMain(Long targetVersionId) {
        layerVersionRepository.findById(targetVersionId)
                .filter(v -> LayerVersion.MAIN_BRANCH_NAME.equals(v.getBranchName()))
                .ifPresent(v -> eventPublisher.publishEvent(new DefinitionsChanged(v.getUniverseId())));
    }

    private static Set<String> allQueryFields() {
        return QUERY_FIELDS.stream().map(FieldSpec::name).collect(Collectors.toSet());
    }

    private static Set<String> changedFields(DiffEntry entry) {
        return entry.getChanges() == null ? Set.of()
                : entry.getChanges().stream().map(FieldChange::getField).collect(Collectors.toSet());
    }

    private void applyFields(Set<String> changed, DocumentQuery source, DocumentQuery target) {
        if (changed.contains(FIELD_SOURCE)) target.setUniverseSourceId(source.getUniverseSourceId());
        if (changed.contains(FIELD_DESCRIPTION)) target.setDescription(source.getDescription());
        if (changed.contains(FIELD_OPERATOR)) target.setOperatorUserId(source.getOperatorUserId());
        if (changed.contains(FIELD_KEY_COLUMNS)) target.setKeyColumns(source.getKeyColumns());
        if (changed.contains(FIELD_UPDATED_AT)) target.setHasUpdatedAt(source.getHasUpdatedAt());
        if (changed.contains(FIELD_REF)) target.setRef(source.getRef());
        queryRepository.save(target);
        if (changed.contains(FIELD_SQL)) {
            textStoreService.write(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(target.getId()),
                    DocumentQueryReader.FIELD_SQL, sqlOf(source));
        }
    }

    private DocumentQuery copyQuery(DocumentQuery source, Long versionId) {
        DocumentQuery copy = queryRepository.save(DocumentQuery.builder()
                .universeId(source.getUniverseId())
                .versionId(versionId)
                .ref(source.getRef())
                .universeSourceId(source.getUniverseSourceId())
                .name(source.getName())
                .description(source.getDescription())
                .operatorUserId(source.getOperatorUserId())
                .keyColumns(source.getKeyColumns())
                .hasUpdatedAt(source.getHasUpdatedAt())
                .lastRunStatus(source.getLastRunStatus())
                .lastRunMessage(source.getLastRunMessage())
                .lastRunAt(source.getLastRunAt())
                .build());
        textStoreService.write(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(copy.getId()),
                DocumentQueryReader.FIELD_SQL, sqlOf(source));
        return copy;
    }

    private static DocumentEntry copyEntry(DocumentEntry source, Long versionId) {
        return DocumentEntry.builder()
                .universeId(source.getUniverseId())
                .versionId(versionId)
                .documentId(source.getDocumentId())
                .name(source.getName())
                .description(source.getDescription())
                .baseHash(source.getBaseHash())
                .writtenBy(source.getWrittenBy())
                .build();
    }

    private String sqlOf(DocumentQuery query) {
        return textStoreService.read(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(query.getId()),
                DocumentQueryReader.FIELD_SQL);
    }

    private Map<Long, Document> documentsOf(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return InListChunks.query(ids, documentRepository::findAllById).stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toMap(Document::getDocumentId, d -> d));
    }
}
