package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.service.sl.spec.FieldSpec;
import com.daquv.quvi.util.InListChunks;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Code Mapping 이 version 축에서 하는 일 — fork 복사, version 삭제, diff 투영, diff 반영.
 *
 * <p>축에 오르는 것은 사람이 쓴 것뿐이다: mapping 정의(설명·수집 쿼리·담당자·일정)와 수기 값. 수집 값·수집 상태는
 * 여기 없다 — version 들이 함께 쓰므로 fork·merge·revert 가 옮길 것이 없다.
 *
 * <p>계약: merge 는 mapping 하나씩 diff 로 반영한다. Code Mapping 을 건드리지 않은 branch 의 merge 는
 * main 의 Code Mapping 을 바꾸지 않는다 — 새 main 은 현재 main 의 사본에서 시작하고 diff 에 그 항목이 없다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CodeMappingVersionService {

    public static final String FIELD_DESCRIPTION = "description";
    public static final String FIELD_COLLECTION_QUERY = "collectionQuery";
    public static final String FIELD_COMBINED_COLUMNS = "combinedColumns";
    public static final String FIELD_OPERATOR = "operator";
    public static final String FIELD_SCHEDULE = "schedule";
    public static final String FIELD_MANUAL_VALUES = "manualValues";

    /** diff 가 보는 mapping 하나 — 수기 값은 정렬된 {@code 이름 → 코드값} 줄들이라 줄 단위 diff 가 그대로 선다. */
    public record Snapshot(String description, String collectionQuery, String combinedColumns,
                           String operator, String schedule, String manualValues) {}

    public static final List<FieldSpec<Snapshot>> DIFF_FIELDS = List.of(
            FieldSpec.readOnly(FIELD_DESCRIPTION, Snapshot::description),
            FieldSpec.readOnly(FIELD_COLLECTION_QUERY, Snapshot::collectionQuery),
            FieldSpec.readOnly(FIELD_COMBINED_COLUMNS, Snapshot::combinedColumns),
            FieldSpec.readOnly(FIELD_OPERATOR, Snapshot::operator),
            FieldSpec.readOnly(FIELD_SCHEDULE, Snapshot::schedule),
            FieldSpec.readOnly(FIELD_MANUAL_VALUES, Snapshot::manualValues));

    private static final String ARROW = " → ";

    private final CodeMappingRepository codeMappingRepository;
    private final CodeValueRepository codeValueRepository;
    private final ApplicationEventPublisher eventPublisher;

    /** columnHint → 그 version 의 mapping 투영. */
    @Transactional(readOnly = true)
    public Map<String, Snapshot> snapshotForDiff(Long versionId) {
        List<CodeMapping> mappings = codeMappingRepository.findByVersionIdOrderByColumnHint(versionId);
        Map<Long, List<CodeValue>> values = valuesOf(mappings);
        Map<String, Snapshot> out = new LinkedHashMap<>();
        for (CodeMapping m : mappings) {
            out.put(m.getColumnHint(), new Snapshot(
                    m.getDescription(), m.getCollectionQuery(), m.getCombinedColumns(),
                    m.getCollectionOperatorUserId(),
                    m.getSchedule(), manualValuesText(values.getOrDefault(m.getId(), List.of()))));
        }
        return out;
    }

    /** 원본 version 의 mapping 과 수기 값을 대상 version 으로 옮겨 심는다 — 행은 새 id 를 받는다. */
    @Transactional
    public void forkToScope(Long fromVersionId, Long toVersionId) {
        List<CodeMapping> sources = codeMappingRepository.findByVersionIdOrderByColumnHint(fromVersionId);
        if (sources.isEmpty()) return;
        Map<Long, List<CodeValue>> values = valuesOf(sources);
        for (CodeMapping source : sources) {
            CodeMapping copy = codeMappingRepository.save(copyOf(source, toVersionId));
            copyValues(values.getOrDefault(source.getId(), List.of()), copy.getId());
        }
        log.info("Code Mapping copied: {} -> {} ({} mappings)", fromVersionId, toVersionId, sources.size());
    }

    @Transactional
    public void deleteByScope(Long versionId) {
        for (CodeMapping mapping : codeMappingRepository.findByVersionIdOrderByColumnHint(versionId)) {
            deleteMapping(mapping);
        }
    }

    /**
     * diff 항목 하나를 대상 version 에 반영한다. 값은 diff 의 문자열이 아니라 {@code sourceVersionId} 의 같은
     * columnHint 행에서 읽는다 — diff 의 값은 표시용으로 다듬어져 있고(JSON 정돈), 수기 값은 줄로 접혀 있다.
     * 그래도 <b>무엇을 옮길지는 항목의 변경 목록이 정한다</b> — rebase 에서 사람이 ours 를 고른 칸은 목록에서
     * 빠져 오고, 그 칸은 대상의 값이 남는다.
     */
    @Transactional
    public void applyDiff(DiffEntry entry, Long targetVersionId, Long sourceVersionId) {
        String columnHint = entry.getName();
        Optional<CodeMapping> target = codeMappingRepository.findByVersionIdAndColumnHint(targetVersionId, columnHint);
        switch (entry.getStatus()) {
            case DELETED -> target.ifPresent(this::deleteMapping);
            case ADDED -> {
                Optional<CodeMapping> source = sourceOf(sourceVersionId, columnHint);
                if (source.isEmpty()) {
                    log.warn("[CodeMapping] diff 원본이 없다 — 건너뛴다: columnHint={}, sourceVersionId={}",
                            columnHint, sourceVersionId);
                    return;
                }
                // 이미 서 있으면 지우고 다시 세우지 않고 덮는다 — Hibernate 는 INSERT 를 DELETE 보다 먼저 내보내
                // 같은 (version, columnHint) 가 잠시 둘이 되어 unique 에 걸린다.
                if (target.isPresent()) {
                    applyAllFields(source.get(), target.get());
                } else {
                    CodeMapping created = codeMappingRepository.save(copyOf(source.get(), targetVersionId));
                    copyValues(codeValueRepository.findByCodeMappingIdOrderByName(source.get().getId()),
                            created.getId());
                }
            }
            case MODIFIED -> {
                Optional<CodeMapping> source = sourceOf(sourceVersionId, columnHint);
                if (target.isEmpty() || source.isEmpty()) {
                    log.warn("[CodeMapping] diff 적용 대상이 없다 — 건너뛴다: columnHint={}, target={}, source={}",
                            columnHint, targetVersionId, sourceVersionId);
                    return;
                }
                applyChangedFields(entry, source.get(), target.get());
            }
        }
        eventPublisher.publishEvent(new SemanticCacheEvents.VersionChanged(targetVersionId));
    }

    private void applyAllFields(CodeMapping source, CodeMapping target) {
        apply(Set.copyOf(DIFF_FIELDS.stream().map(FieldSpec::name).toList()), source, target);
    }

    private void applyChangedFields(DiffEntry entry, CodeMapping source, CodeMapping target) {
        apply(entry.getChanges() == null ? Set.of()
                : entry.getChanges().stream().map(FieldChange::getField).collect(Collectors.toSet()),
                source, target);
    }

    private void apply(Set<String> changed, CodeMapping source, CodeMapping target) {
        // 수집 쿼리는 그것을 쓴 Operator 와 함께 옮긴다 — 두 칸을 따로 옮기면 한 사람의 쿼리가 다른 사람의 권한으로 돈다.
        // Operator 만의 변경은 두 쪽의 쿼리가 같을 때만 옮긴다: 다른 쿼리를 맡은 것이라 대상의 쿼리에는 맞지 않는다.
        boolean sameQuery = Objects.equals(source.getCollectionQuery(), target.getCollectionQuery());
        boolean takesOperator = changed.contains(sameQuery ? FIELD_OPERATOR : FIELD_COLLECTION_QUERY);
        target.replaceDefinition(
                (changed.contains(FIELD_DESCRIPTION) ? source : target).getDescription(),
                (changed.contains(FIELD_COLLECTION_QUERY) ? source : target).getCollectionQuery(),
                (changed.contains(FIELD_COMBINED_COLUMNS) ? source : target).getCombinedColumns(),
                (changed.contains(FIELD_SCHEDULE) ? source : target).getSchedule());
        if (takesOperator) target.assignOperator(source.getCollectionOperatorUserId());
        codeMappingRepository.save(target);
        if (changed.contains(FIELD_MANUAL_VALUES)) {
            ManualValueSync.sync(codeValueRepository, target.getId(),
                    codeValueRepository.findByCodeMappingIdOrderByName(source.getId()));
        }
    }

    private Optional<CodeMapping> sourceOf(Long sourceVersionId, String columnHint) {
        return sourceVersionId == null ? Optional.empty()
                : codeMappingRepository.findByVersionIdAndColumnHint(sourceVersionId, columnHint);
    }

    private void deleteMapping(CodeMapping mapping) {
        codeValueRepository.deleteByCodeMappingId(mapping.getId());
        codeMappingRepository.delete(mapping);
    }

    private Map<Long, List<CodeValue>> valuesOf(List<CodeMapping> mappings) {
        if (mappings.isEmpty()) return Map.of();
        return InListChunks.query(mappings.stream().map(CodeMapping::getId).toList(),
                        codeValueRepository::findByCodeMappingIdIn).stream()
                .collect(Collectors.groupingBy(CodeValue::getCodeMappingId));
    }

    private void copyValues(List<CodeValue> sources, Long targetMappingId) {
        if (sources.isEmpty()) return;
        List<CodeValue> copies = new ArrayList<>(sources.size());
        for (CodeValue v : sources) {
            copies.add(CodeValue.builder()
                    .codeMappingId(targetMappingId)
                    .name(v.getName())
                    .codeValue(v.getCodeValue())
                    .source(CodeAutoValueStore.MANUAL)
                    .build());
        }
        codeValueRepository.saveAll(copies);
    }

    private static CodeMapping copyOf(CodeMapping source, Long versionId) {
        return CodeMapping.builder()
                .universeId(source.getUniverseId())
                .versionId(versionId)
                .columnHint(source.getColumnHint())
                .description(source.getDescription())
                .collectionQuery(source.getCollectionQuery())
                .combinedColumns(source.getCombinedColumns())
                .collectionOperatorUserId(source.getCollectionOperatorUserId())
                .schedule(source.getSchedule())
                .build();
    }

    /** 수기 값의 정렬된 줄 표현 — 값이 없으면 null(빈 문자열과 갈리면 "없음 ↔ 빈" 이 변경으로 보인다). */
    static String manualValuesText(List<CodeValue> values) {
        if (values.isEmpty()) return null;
        return values.stream()
                .sorted(Comparator.comparing(CodeValue::getName).thenComparing(CodeValue::getCodeValue))
                .map(v -> v.getName() + ARROW + v.getCodeValue())
                .collect(Collectors.joining("\n"));
    }
}
