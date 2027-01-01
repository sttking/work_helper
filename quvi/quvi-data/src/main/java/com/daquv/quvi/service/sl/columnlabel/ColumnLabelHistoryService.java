package com.daquv.quvi.service.sl.columnlabel;

import com.daquv.quvi.dto.columnlabel.ColumnLabelHistoryDto;
import com.daquv.quvi.entity.ColumnLabel;
import com.daquv.quvi.entity.ColumnLabelHistory;
import com.daquv.quvi.entity.ColumnLabelHistoryAction;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.repository.ColumnLabelHistoryRepository;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/** Column Label 행이 바뀐 기록을 쓰고 읽는다. 라벨 행을 바꾸는 모든 경로가 여기를 지난다. */
@Service
@RequiredArgsConstructor
public class ColumnLabelHistoryService {

    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 200;

    private final ColumnLabelHistoryRepository historyRepository;

    /** 바뀌기 전 값. 행을 고치기 <b>전에</b> 떠 둔다 — 엔티티는 제자리에서 바뀐다. */
    public record Snapshot(String label, String displayType, PromptStatus status) {
        public static final Snapshot NONE = new Snapshot(null, null, null);

        public static Snapshot of(ColumnLabel row) {
            return new Snapshot(row.getLabel(), row.getDisplayType(), row.getStatus());
        }
    }

    /**
     * 계약: {@code after} 는 저장을 마쳐 id 가 있는 행이다. 호출자의 쓰기와 같은 트랜잭션에서만 부른다 —
     * 따로 커밋되면 바뀐 행 없이 기록만 남거나 기록 없이 행만 바뀐다. 상태·문구·표시 타입이 하나도 안
     * 바뀌었으면 쓰지 않는다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(ColumnLabelHistoryAction action, Snapshot before, ColumnLabel after, String actorId) {
        if (Snapshot.of(after).equals(before)) {
            return;
        }
        historyRepository.save(ColumnLabelHistory.builder()
                .universeId(after.getUniverseId())
                .columnLabelId(after.getId())
                .columnName(after.getColumnName())
                .action(action)
                .labelBefore(before.label())
                .labelAfter(after.getLabel())
                .displayTypeBefore(before.displayType())
                .displayTypeAfter(after.getDisplayType())
                .statusBefore(before.status())
                .statusAfter(after.getStatus())
                .actorId(Objects.requireNonNull(actorId, "actorId"))
                .build());
    }

    /** 최근 것부터. {@code columnName} 은 대소문자를 가리지 않는다. null·공백이면 그 Universe 전체. */
    @Transactional(readOnly = true)
    public List<ColumnLabelHistoryDto> recent(Long universeId, String columnName, int limit) {
        PageRequest page = PageRequest.of(0, Math.max(1, Math.min(limit, MAX_LIMIT)));
        List<ColumnLabelHistory> rows = columnName == null || columnName.isBlank()
                ? historyRepository.findByUniverseIdOrderByChangedAtDescColumnLabelHistoryIdDesc(universeId, page)
                : historyRepository.findByUniverseIdAndLowerColumnName(
                        universeId, SemanticService.normalizeColumnKey(columnName), page);
        return rows.stream().map(ColumnLabelHistoryService::toDto).toList();
    }

    private static ColumnLabelHistoryDto toDto(ColumnLabelHistory h) {
        return ColumnLabelHistoryDto.builder()
                .id(h.getColumnLabelHistoryId())
                .columnLabelId(h.getColumnLabelId())
                .columnName(h.getColumnName())
                .action(h.getAction().name())
                .labelBefore(h.getLabelBefore())
                .labelAfter(h.getLabelAfter())
                .displayTypeBefore(h.getDisplayTypeBefore())
                .displayTypeAfter(h.getDisplayTypeAfter())
                .statusBefore(h.getStatusBefore() != null ? h.getStatusBefore().name() : null)
                .statusAfter(h.getStatusAfter() != null ? h.getStatusAfter().name() : null)
                .actor(h.getActorId())
                .changedAt(h.getChangedAt())
                .build();
    }
}
