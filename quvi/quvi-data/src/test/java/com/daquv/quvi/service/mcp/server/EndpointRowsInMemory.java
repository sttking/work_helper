package com.daquv.quvi.service.mcp.server;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.DataEndpointShareTarget;
import com.daquv.quvi.repository.DataEndpointShareTargetRepository;
import com.daquv.quvi.repository.DataEndpointToolNameRepository;
import com.daquv.quvi.repository.SavedSqlRepository;

/**
 * Data Endpoint 가 쓰는 Saved SQL 행의 조회·UPDATE 문과 도구 이름 선점·지정 공유의 받는 사람만 메모리로 흉내 낸 저장소 — 단위
 * 테스트가 Store 를 실제로 쓰게 한다.
 */
final class EndpointRowsInMemory {

    private final Map<Long, SavedSql> rows = new HashMap<>();
    private long nextId = 1000L;
    // "{userId}\n{toolName}" → 선점한 bookmarkId
    private final Map<String, Long> toolNameHolders = new HashMap<>();
    final SavedSqlRepository repository = mock(SavedSqlRepository.class);
    final DataEndpointToolNameRepository toolNames = mock(DataEndpointToolNameRepository.class);
    final DataEndpointShareTargetRepository shareTargets = mock(DataEndpointShareTargetRepository.class);
    private final List<DataEndpointShareTarget> targets = new ArrayList<>();

    EndpointRowsInMemory() {
        when(repository.findByBookmarkIdAndUserId(any(), anyString())).thenAnswer(i ->
                Optional.ofNullable(rows.get((Long) i.getArgument(0)))
                        .filter(row -> row.getUserId().equals(i.getArgument(1))));
        when(repository.findByEndpointId(anyString())).thenAnswer(i -> rows.values().stream()
                .filter(row -> Objects.equals(row.getEndpointId(), i.getArgument(0))).findFirst());
        when(repository.findByUserIdAndEndpointIdIsNotNullOrderByCreatedAtAscBookmarkIdAsc(anyString()))
                .thenAnswer(i -> endpointsOf(i.getArgument(0)));
        when(repository.countByUserIdAndEndpointIdIsNotNull(anyString()))
                .thenAnswer(i -> (long) endpointsOf(i.getArgument(0)).size());
        when(repository.assignEndpointId(any(), anyString())).thenAnswer(i ->
                set(rows.get((Long) i.getArgument(0)), "endpointId", i.getArgument(1)));
        when(repository.touchEndpoint(anyString(), any())).thenAnswer(i ->
                set(byEndpoint(i.getArgument(0)), "updatedAt", i.getArgument(1)));
        when(repository.setEndpointTool(anyString(), any(), any(), any())).thenAnswer(i -> {
            SavedSql row = byEndpoint(i.getArgument(0));
            set(row, "toolTitle", i.getArgument(2));
            set(row, "toolDescription", i.getArgument(3));
            return set(row, "toolName", i.getArgument(1));
        });
        when(toolNames.insert(anyString(), anyString(), any())).thenAnswer(i -> {
            if (toolNameHolders.putIfAbsent(i.getArgument(0) + "\n" + i.getArgument(1), i.getArgument(2)) != null) {
                throw new DataIntegrityViolationException("pk_quvi_data_endpoint_tool_name");
            }
            return 1;
        });
        when(toolNames.release(anyString(), anyString(), any())).thenAnswer(i ->
                toolNameHolders.remove(i.getArgument(0) + "\n" + i.getArgument(1), i.getArgument(2)) ? 1 : 0);
        when(repository.setEndpointWrite(anyString(), any(), any(), any(), any())).thenAnswer(i -> {
            SavedSql row = byEndpoint(i.getArgument(0));
            set(row, "writeStateSince", i.getArgument(2));
            set(row, "writeApprovedBy", i.getArgument(3));
            set(row, "writeApprovedAt", i.getArgument(4));
            return set(row, "writeState", i.getArgument(1));
        });
        when(repository.findById(any())).thenAnswer(i -> Optional.ofNullable(rows.get((Long) i.getArgument(0))));
        when(repository.setEndpointShare(anyString(), any(), any())).thenAnswer(i -> {
            SavedSql row = byEndpoint(i.getArgument(0));
            set(row, "endpointSharedAt", i.getArgument(2));
            return set(row, "endpointVisibility", i.getArgument(1));
        });
        when(repository.setEndpointWatermark(anyString(), any())).thenAnswer(i ->
                set(byEndpoint(i.getArgument(0)), "endpointWatermark", i.getArgument(1)));
        when(repository.findEndpointsSharedIn(any(), anyString())).thenAnswer(i -> rows.values().stream()
                .filter(row -> row.getEndpointId() != null && row.getUniverseId().equals(i.getArgument(0))
                        && i.getArgument(1).equals(row.getEndpointVisibility()))
                .sorted(Comparator.comparing(SavedSql::getEndpointSharedAt).thenComparing(SavedSql::getBookmarkId))
                .toList());
        when(shareTargets.findByBookmarkIdOrderBySharedAtAscUserIdAsc(any())).thenAnswer(i -> targets.stream()
                .filter(t -> t.getBookmarkId().equals(i.getArgument(0)))
                .sorted(Comparator.comparing(DataEndpointShareTarget::getSharedAt)
                        .thenComparing(DataEndpointShareTarget::getUserId))
                .toList());
        when(shareTargets.findByUserId(anyString())).thenAnswer(i -> targets.stream()
                .filter(t -> t.getUserId().equals(i.getArgument(0))).toList());
        when(shareTargets.findByBookmarkIdAndUserId(any(), anyString())).thenAnswer(i -> targets.stream()
                .filter(t -> t.getBookmarkId().equals(i.getArgument(0)) && t.getUserId().equals(i.getArgument(1)))
                .findFirst());
        when(shareTargets.save(any())).thenAnswer(i -> {
            targets.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(shareTargets.deleteOne(any(), anyString())).thenAnswer(i -> targets.removeIf(t ->
                t.getBookmarkId().equals(i.getArgument(0)) && t.getUserId().equals(i.getArgument(1))) ? 1 : 0);
        when(shareTargets.deleteByBookmarkId(any())).thenAnswer(i -> targets.removeIf(t ->
                t.getBookmarkId().equals(i.getArgument(0))) ? 1 : 0);
    }

    /** saveEndpointSql 이 만드는 행. @return 그 id */
    long create(String owner, Long universeSourceId, String title) {
        long id = nextId++;
        SavedSql row = SavedSql.builder().userId(owner).universeId(1L).universeSourceId(universeSourceId)
                .title(title).source(SavedSqlSource.ENDPOINT).build();
        ReflectionTestUtils.setField(row, "bookmarkId", id);
        rows.put(id, row);
        return id;
    }

    void repoint(Long id, Long universeSourceId, String title) {
        SavedSql row = rows.get(id);
        row.repointTo(universeSourceId);
        row.setTitle(title);
        ReflectionTestUtils.setField(row, "updatedAt", LocalDateTime.now());
    }

    void remove(Long id, String owner) {
        SavedSql row = rows.get(id);
        if (row != null && row.getUserId().equals(owner)) {
            rows.remove(id);
            toolNameHolders.values().removeIf(id::equals);
            targets.removeIf(t -> t.getBookmarkId().equals(id));
        }
    }

    private List<SavedSql> endpointsOf(String owner) {
        return rows.values().stream()
                .filter(row -> row.getUserId().equals(owner) && row.getEndpointId() != null)
                .sorted(Comparator.comparing(SavedSql::getCreatedAt).thenComparing(SavedSql::getBookmarkId))
                .toList();
    }

    private SavedSql byEndpoint(String endpointId) {
        return rows.values().stream().filter(row -> Objects.equals(row.getEndpointId(), endpointId)).findFirst()
                .orElse(null);
    }

    private static int set(SavedSql row, String field, Object value) {
        if (row == null) {
            return 0;
        }
        ReflectionTestUtils.setField(row, field, value);
        return 1;
    }
}
