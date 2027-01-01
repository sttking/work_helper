package com.daquv.quvi.service.mcpevent;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.dao.DataIntegrityViolationException;

import com.daquv.quvi.entity.McpEventSubscriptionRow;
import com.daquv.quvi.repository.McpEventSubscriptionRowRepository;

/** MCP Event 구독 행의 조회·UPDATE·INSERT·DELETE 문만 메모리로 흉내 낸 저장소 — 단위 테스트가 Store 를 실제로 쓰게 한다. */
public final class SubscriptionRowsInMemory {

    private final Map<String, McpEventSubscriptionRow> rows = new ConcurrentHashMap<>();
    public final McpEventSubscriptionRowRepository repository = mock(McpEventSubscriptionRowRepository.class);

    public SubscriptionRowsInMemory() {
        when(repository.findByUniverseIdAndSubscriptionId(anyLong(), anyString()))
                .thenAnswer(i -> Optional.ofNullable(rows.get(key(i.getArgument(0), i.getArgument(1)))));
        when(repository.findByUniverseIdOrderBySubscriptionIdAsc(anyLong())).thenAnswer(i -> rows.values().stream()
                .filter(r -> r.getUniverseId().equals(i.getArgument(0)))
                .sorted(Comparator.comparing(McpEventSubscriptionRow::getSubscriptionId)).toList());
        when(repository.findByUniverseIdAndSubscriptionIdIn(anyLong(), any())).thenAnswer(i -> {
            Collection<String> ids = i.getArgument(1);
            return rows.values().stream().filter(r -> r.getUniverseId().equals(i.getArgument(0))
                    && ids.contains(r.getSubscriptionId())).toList();
        });
        when(repository.countByUniverseId(anyLong())).thenAnswer(i -> rows.values().stream()
                .filter(r -> r.getUniverseId().equals(i.getArgument(0))).count());
        when(repository.update(anyLong(), anyString(), any(), any(), any())).thenAnswer(i -> {
            McpEventSubscriptionRow row = rows.get(key(i.getArgument(0), i.getArgument(1)));
            if (row == null) return 0;
            row.setExpiresAt(i.getArgument(2));
            row.setLastSeenAt(i.getArgument(3));
            row.setLastCheckAt(i.getArgument(4));
            return 1;
        });
        when(repository.insert(anyLong(), anyString(), any(), any(), any())).thenAnswer(i -> {
            McpEventSubscriptionRow taken = rows.putIfAbsent(key(i.getArgument(0), i.getArgument(1)),
                    new McpEventSubscriptionRow(i.getArgument(0), i.getArgument(1), i.getArgument(2), i.getArgument(3),
                            i.getArgument(4)));
            if (taken != null) throw new DataIntegrityViolationException("primary key: " + key(i.getArgument(0),
                    i.getArgument(1)));
            return 1;
        });
        when(repository.delete(anyLong(), anyString()))
                .thenAnswer(i -> rows.remove(key(i.getArgument(0), i.getArgument(1))) == null ? 0 : 1);
        when(repository.deleteByUniverseId(anyLong())).thenAnswer(i -> {
            int before = rows.size();
            rows.values().removeIf(r -> r.getUniverseId().equals(i.getArgument(0)));
            return before - rows.size();
        });
    }

    /** 구독 하나가 있다 — 기한을 모르면 null. */
    public SubscriptionRowsInMemory with(long universeId, String id, Instant expiresAt) {
        rows.put(key(universeId, id), new McpEventSubscriptionRow(universeId, id,
                expiresAt == null ? null : LocalDateTime.ofInstant(expiresAt, ZoneId.systemDefault()), null, null));
        return this;
    }

    private static String key(Long universeId, String id) {
        return universeId + ":" + id;
    }
}
