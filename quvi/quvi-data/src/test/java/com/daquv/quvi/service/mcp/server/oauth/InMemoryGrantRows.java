package com.daquv.quvi.service.mcp.server.oauth;

import com.daquv.quvi.entity.McpOAuthGrant;
import com.daquv.quvi.repository.McpOAuthGrantRepository;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** {@code quvi_mcp_oauth_grant} 를 map 으로 — store 를 DB 없이 세우는 테스트들이 쓴다. 같은 객체를 주면 instance 들이 함께 쓴다. */
final class InMemoryGrantRows {

    private InMemoryGrantRows() {
    }

    static McpOAuthGrantRepository create() {
        Map<String, McpOAuthGrant> rows = new ConcurrentHashMap<>();
        McpOAuthGrantRepository repository = mock(McpOAuthGrantRepository.class);
        when(repository.save(any(McpOAuthGrant.class))).thenAnswer(inv -> {
            McpOAuthGrant row = inv.getArgument(0);
            rows.put(row.getGrantId(), row);
            return row;
        });
        when(repository.insertIf(anyString(), anyString(), anyString(), any())).thenAnswer(inv -> {
            McpOAuthGrant row = new McpOAuthGrant(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2));
            if (rows.putIfAbsent(row.getGrantId(), row) != null) {
                throw new DataIntegrityViolationException("duplicate key");
            }
            if (!inv.<BooleanSupplier>getArgument(3).getAsBoolean()) {
                rows.remove(row.getGrantId(), row);
                return false;
            }
            return true;
        });
        when(repository.findRefreshJti(anyString(), anyString()))
                .thenAnswer(inv -> refreshJti(rows, inv.getArgument(0), inv.getArgument(1)));
        when(repository.findCommittedRefreshJti(anyString(), anyString()))
                .thenAnswer(inv -> refreshJti(rows, inv.getArgument(0), inv.getArgument(1)));
        when(repository.rotate(anyString(), anyString(), anyString(), anyString())).thenAnswer(inv -> {
            String userId = inv.getArgument(1);
            String presented = inv.getArgument(2);
            AtomicBoolean won = new AtomicBoolean();
            rows.computeIfPresent(inv.getArgument(0), (id, row) -> {
                if (row.getUserId().equals(userId) && row.getRefreshJti().equals(presented)) {
                    won.set(true);
                    return new McpOAuthGrant(id, userId, inv.getArgument(3));
                }
                return row;
            });
            return won.get() ? 1 : 0;
        });
        when(repository.deleteOne(anyString(), anyString())).thenAnswer(inv -> {
            McpOAuthGrant row = rows.get(inv.<String>getArgument(0));
            return row != null && row.getUserId().equals(inv.getArgument(1)) && rows.remove(row.getGrantId(), row)
                    ? 1 : 0;
        });
        when(repository.findByUserId(anyString())).thenAnswer(inv -> rows.values().stream()
                .filter(row -> row.getUserId().equals(inv.getArgument(0)))
                .toList());
        return repository;
    }

    private static Optional<String> refreshJti(Map<String, McpOAuthGrant> rows, String grantId, String userId) {
        return Optional.ofNullable(rows.get(grantId)).filter(row -> row.getUserId().equals(userId))
                .map(McpOAuthGrant::getRefreshJti);
    }
}
