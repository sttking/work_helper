package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 한 instance 가 연 MCP session 은 같은 배포의 다른 instance 에서도 이어진다. 배포가 instance 를 바꿔 끼우거나 하나가
 * 죽어도 client 는 다시 {@code initialize} 하지 않는다. 이어받는 것은 그 사람·표면·Universe·Branch 의 연결뿐이고, 앞 instance 가 내준 결과
 * 번호는 다른 문장을 가리키지 않고 없는 번호가 된다.
 *
 * Rule: MSF-I16
 */
class AnotherInstanceTakesASessionOverTest {

    private static final Instant OPENED = Instant.parse("2026-12-28T00:00:00Z");
    private static final McpBranchRead.Pin MAIN = null;

    private final McpSessionStore first = instance((byte) 1, OPENED);
    private final McpSessionStore second = instance((byte) 1, OPENED.plusSeconds(90));

    private static McpSessionStore instance(byte key, Instant now) {
        byte[] atRest = new byte[32];
        atRest[0] = key;
        McpSessionTicket tickets = new McpSessionTicket(
                new McpOAuthSigningKey(Base64.getEncoder().encodeToString(atRest), null));
        return new McpSessionStore(mock(McpServerStreamStore.class), tickets, 3600L, Clock.fixed(now, ZoneOffset.UTC));
    }

    private String openedByFirst(McpBranchRead.Pin branch) {
        McpSession session = first.create(McpSurface.DATA, "user1", 7L, true);
        session.readBranch(branch);
        session.setNegotiatedProtocolVersion("2025-06-18");
        return first.nameFor(session);
    }

    private static Optional<McpSession> adopt(McpSessionStore by, String name, McpSurface surface, String userId, Long universeId,
                                              McpBranchRead.Pin branch) {
        return by.adopt(name, surface, userId, universeId, branch, branch == null ? null : branch.name(), s -> true);
    }

    @Test
    void theConnectionGoesOnAndKeepsItsName() {
        String name = openedByFirst(MAIN);
        assertThat(second.get(name, McpSurface.DATA)).isEmpty();

        McpSession taken = adopt(second, name, McpSurface.DATA, "user1", 7L, MAIN).orElseThrow();

        assertThat(taken.getNegotiatedProtocolVersion()).isEqualTo("2025-06-18");
        assertThat(taken.isTokenBound()).isTrue();
        assertThat(second.nameFor(taken)).isNotBlank();
        assertThat(second.get(name, McpSurface.DATA)).contains(taken);
        assertThat(first.get(name, McpSurface.DATA)).isPresent();
        assertThat(adopt(second, name, McpSurface.DATA, "user1", 7L, MAIN)).contains(taken);
    }

    @Test
    void aResultNumberOfTheOtherInstanceNeverPointsAtAnotherStatement() {
        String name = openedByFirst(MAIN);
        int given = first.get(name, McpSurface.DATA).orElseThrow().dataState().recordExecutedSql("SELECT 1");
        McpDataAgentState state = adopt(second, name, McpSurface.DATA, "user1", 7L, MAIN).orElseThrow().dataState();

        int next = state.recordExecutedSql("SELECT 2");

        assertThat(next).isNotEqualTo(given);
        assertThat(state.executedSqlAt(given)).isNull();
        assertThat(state.executedSqlAt(next)).isEqualTo("SELECT 2");
        assertThat(state.executedSqlAt(next + 1)).isNull();
    }

    @Test
    void anotherPersonSurfaceUniverseOrBranchIsNotTheSameConnection() {
        String name = openedByFirst(MAIN);
        String onBranch = openedByFirst(new McpBranchRead.Pin(3L, "draft"));

        assertThat(adopt(second, name, McpSurface.DATA, "user2", 7L, MAIN)).isEmpty();
        assertThat(adopt(second, name, McpSurface.ONE, "user1", 7L, MAIN)).isEmpty();
        assertThat(adopt(second, name, McpSurface.DATA, "user1", 8L, MAIN)).isEmpty();
        assertThat(adopt(second, name, McpSurface.DATA, "user1", 7L, new McpBranchRead.Pin(3L, "draft"))).isEmpty();
        assertThat(adopt(second, onBranch, McpSurface.DATA, "user1", 7L, MAIN)).isEmpty();
        assertThat(adopt(second, onBranch, McpSurface.DATA, "user1", 7L, new McpBranchRead.Pin(3L, "draft"))).isPresent();
    }

    @Test
    void aNameNobodyHereSignedOrADayOldIsUnknown() {
        String name = openedByFirst(MAIN);

        assertThat(adopt(instance((byte) 2, OPENED), name, McpSurface.DATA, "user1", 7L, MAIN)).isEmpty();
        assertThat(adopt(second, name.substring(0, name.length() - 2) + "xx", McpSurface.DATA, "user1", 7L, MAIN)).isEmpty();
        assertThat(adopt(second, "0f8fad5b-d9cb-469f-a165-70867728950e", McpSurface.DATA, "user1", 7L, MAIN)).isEmpty();
        assertThat(adopt(instance((byte) 1, OPENED.plusSeconds(86_401)), name, McpSurface.DATA, "user1", 7L, MAIN)).isEmpty();
        assertThat(name).doesNotContain("user1");
    }
}
