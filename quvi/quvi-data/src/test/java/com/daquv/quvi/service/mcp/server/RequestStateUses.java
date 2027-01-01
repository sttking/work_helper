package com.daquv.quvi.service.mcp.server;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.daquv.quvi.service.mcp.server.oauth.McpOAuthGrantStore;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 답한 requestState 의 기록을 DB 대신 메모리에 두는 {@link McpOAuthGrantStore} — 한 번만 선점되는 것은 같다. */
final class RequestStateUses {

    private RequestStateUses() {
    }

    static McpOAuthGrantStore inMemory() {
        Set<String> claimed = ConcurrentHashMap.newKeySet();
        McpOAuthGrantStore uses = mock(McpOAuthGrantStore.class);
        when(uses.claimRequestState(anyString(), anyLong(), anyLong()))
                .thenAnswer(call -> claimed.add(call.getArgument(0)));
        doAnswer(call -> claimed.remove(call.<String>getArgument(0)))
                .when(uses).releaseRequestState(anyString(), any());
        when(uses.requestStateClaimed(anyString())).thenAnswer(call -> claimed.contains(call.<String>getArgument(0)));
        Set<String> marked = ConcurrentHashMap.newKeySet();
        doAnswer(call -> marked.add(call.<String>getArgument(1) + call.getArgument(0)))
                .when(uses).markRequestState(anyString(), anyString(), anyLong(), anyLong());
        when(uses.requestStateMarked(anyString(), anyString()))
                .thenAnswer(call -> marked.contains(call.<String>getArgument(1) + call.getArgument(0)));
        return uses;
    }
}
