package com.daquv.quvi.service.columnprofile;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.util.InListChunks;

import lombok.RequiredArgsConstructor;

/**
 * 한 version 의 활성 semantic column 과 그것이 싣는 Physical Column — Decoding Rule 의 target 을 resolve 하는 표.
 *
 * <p>활성은 Code Mapping 의 후보와 같다: 질의 표면에 오르는(INCLUDED) semantic column 이고, 물리 table·column 이 비지 않았다.
 * 대조는 위치 다섯이 철자 그대로 같을 때다(빈 database·schema 는 null) — Column Hint 처럼 대소문자를 접지 않는다.
 */
@Component
@RequiredArgsConstructor
public class MappedSemanticColumns {

    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final ColumnDescriptionHelper columnDescriptionHelper;

    /** @param semanticName {@code table.column} — semantic 이름 */
    public record Mapped(Location location, String semanticName, String description, String label, String type,
            String tableDescription) {}

    /** 활성 semantic column 하나마다 한 줄, semanticName 순. 설명 둘(column·table)은 {@code withDescriptions} 일 때만 채운다. */
    @Transactional(readOnly = true)
    public List<Mapped> list(Long versionId, boolean withDescriptions) {
        List<SemanticTable> tables = tableRepository.findByVersionIdOrderByNameAsc(versionId);
        if (tables.isEmpty()) return List.of();
        Map<Long, SemanticTable> byId = tables.stream()
                .collect(Collectors.toMap(SemanticTable::getTableId, t -> t, (a, b) -> a));
        List<SemanticColumn> columns = InListChunks.query(List.copyOf(byId.keySet()),
                ids -> columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(versionId, ids)).stream()
                .filter(c -> c.getVisibility() == null || !c.getVisibility().isInactive())
                .filter(c -> !isBlank(c.getColumn()))
                .filter(c -> byId.containsKey(c.getTableId()) && !isBlank(byId.get(c.getTableId()).getTableName()))
                .toList();
        if (withDescriptions) columnDescriptionHelper.populate(columns);
        List<Mapped> out = new ArrayList<>(columns.size());
        for (SemanticColumn column : columns) {
            SemanticTable table = byId.get(column.getTableId());
            out.add(new Mapped(Location.of(table.getUniverseSourceId(), table.getDbName(), table.getSchemaName(),
                    table.getTableName(), column.getColumn()),
                    table.getName() + "." + column.getName(), withDescriptions ? column.getDescription() : null,
                    column.getLabel(), column.getType(), withDescriptions ? table.getDescription() : null));
        }
        out.sort(Comparator.comparing(Mapped::semanticName, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    /**
     * Physical Column → 그것을 싣는 semantic column 의 {@code table.column}. 없으면 키가 없다 — 그 column 의 규칙은 이 version 에서
     * 하는 일이 없다. 여럿이 실으면 semanticName 순 첫째다: 어느 것이든 같은 column 을 가리키고, 순서를 고정해야 표시가 요청마다
     * 흔들리지 않는다.
     */
    @Transactional(readOnly = true)
    public Map<Location, String> semanticNames(Long versionId) {
        Map<Location, String> out = new HashMap<>();
        for (Mapped m : list(versionId, false)) {
            out.putIfAbsent(m.location(), m.semanticName());
        }
        return out;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
