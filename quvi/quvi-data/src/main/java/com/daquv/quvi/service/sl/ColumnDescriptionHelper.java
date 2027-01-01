package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.service.TextStoreService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class ColumnDescriptionHelper {

    private static final String FIELD = "description";

    private final SemanticColumnRepository columnRepository;
    private final TextStoreService textStoreService;

    public void populate(List<SemanticColumn> columns) {
        if (columns.isEmpty()) return;
        List<String> ids = columns.stream().map(ColumnDescriptionHelper::key).toList();
        Map<String, String> descMap = textStoreService.readBatch(TextStoreEntityType.GRAPH_COLUMN, ids, FIELD);
        for (SemanticColumn e : columns) {
            String desc = descMap.get(key(e));
            if (desc != null) e.setDescription(desc);
        }
    }

    public String read(Long versionId, Long columnId) {
        return textStoreService.read(TextStoreEntityType.GRAPH_COLUMN, SlTextStoreKey.of(versionId, columnId), FIELD);
    }

    public void deleteByTable(Long versionId, Long tableId) {
        List<String> keys = columnRepository
                .findByVersionIdAndTableIdOrderByNameAsc(versionId, tableId).stream()
                .map(ColumnDescriptionHelper::key).toList();
        if (!keys.isEmpty()) {
            textStoreService.deleteByEntityIds(TextStoreEntityType.GRAPH_COLUMN, keys);
        }
    }

    public void delete(Long versionId, Long columnId) {
        textStoreService.deleteByEntityIds(TextStoreEntityType.GRAPH_COLUMN,
                List.of(SlTextStoreKey.of(versionId, columnId)));
    }

    public void write(Long versionId, Long columnId, String description) {
        if (description != null && !description.isEmpty()) {
            textStoreService.write(TextStoreEntityType.GRAPH_COLUMN,
                    SlTextStoreKey.of(versionId, columnId), FIELD, description);
        }
    }

    public void writeBatch(List<SemanticColumn> columns) {
        if (columns == null || columns.isEmpty()) return;
        Map<String, String> map = new LinkedHashMap<>();
        for (SemanticColumn e : columns) {
            String desc = e.getDescription();
            if (desc == null || desc.isEmpty()) continue;
            map.put(key(e), desc);
        }
        if (!map.isEmpty()) {
            textStoreService.writeBatch(TextStoreEntityType.GRAPH_COLUMN, FIELD, map);
        }
    }

    private static String key(SemanticColumn e) {
        return SlTextStoreKey.of(e.getVersionId(), e.getColumnId());
    }
}
