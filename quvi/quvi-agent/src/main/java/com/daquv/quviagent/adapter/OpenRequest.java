package com.daquv.quviagent.adapter;

import java.util.List;
import java.util.Optional;

/**
 * 세션을 여는 요청.
 *
 * @param orchestratorSessionId 있으면 그 오케스트레이터 세션을 이어 연다 — 같은 어댑터로만 이어진다
 * @param servers               자체 루프가 도구를 만나는 MCP 서버들 — 배포가 등록한 순서다. 사람의 접근 토큰을 들고 있고, 자체
 *                              루프는 같은 프로세스라 그대로 쓴다 — 다른 오케스트레이터에는 이 항목이 가지 않고 릴레이의 턴 토큰이
 *                              간다. 비어 있으면 붙은 서버가 없다
 * @param owner                 대화 소유자. 쓰기 확인의 결정은 이 사람의 것만 받는다. null 이면 어떤 결정도 받지 않는다
 * @param universeId            대화가 선 Universe — 턴에 적용되는 Group(좁히는 것·나누는 memory·skill)을 가른다. null 이면 어느
 *                              Universe 에도 서지 않은 대화다
 * @param sessionTools          이 대화에만 내는 내장 도구
 * @param reading               이벤트를 번호로 읽는다. null 이면 번호 없이 읽는다 — 할 수 없는 어댑터는 무시한다
 * @param newRecord             오케스트레이터가 이 대화의 세션을 아직 쥐고 있어도 그것을 잇지 않고 새 기록으로 연다
 */
public record OpenRequest(String sessionId, Optional<String> orchestratorSessionId, TurnSetup setup,
                          Workspace workspace, List<McpEntry> servers, CredentialSource credentials, SandboxTier tier,
                          String owner, Long universeId, SessionTools sessionTools, NumberedReading reading,
                          boolean newRecord) {

    public OpenRequest(String sessionId, Optional<String> orchestratorSessionId, TurnSetup setup, Workspace workspace,
                       List<McpEntry> servers, CredentialSource credentials, SandboxTier tier, String owner,
                       Long universeId, SessionTools sessionTools, NumberedReading reading) {
        this(sessionId, orchestratorSessionId, setup, workspace, servers, credentials, tier, owner, universeId,
                sessionTools, reading, false);
    }

    public OpenRequest(String sessionId, Optional<String> orchestratorSessionId, TurnSetup setup, Workspace workspace,
                       List<McpEntry> servers, CredentialSource credentials, SandboxTier tier, String owner,
                       Long universeId, SessionTools sessionTools) {
        this(sessionId, orchestratorSessionId, setup, workspace, servers, credentials, tier, owner, universeId,
                sessionTools, null);
    }

    public OpenRequest(String sessionId, Optional<String> orchestratorSessionId, TurnSetup setup, Workspace workspace,
                       McpEntry relay, CredentialSource credentials, SandboxTier tier) {
        this(sessionId, orchestratorSessionId, setup, workspace, relay, credentials, tier, null, null);
    }

    public OpenRequest(String sessionId, Optional<String> orchestratorSessionId, TurnSetup setup, Workspace workspace,
                       McpEntry relay, CredentialSource credentials, SandboxTier tier, String owner) {
        this(sessionId, orchestratorSessionId, setup, workspace, relay, credentials, tier, owner, null);
    }

    public OpenRequest(String sessionId, Optional<String> orchestratorSessionId, TurnSetup setup, Workspace workspace,
                       McpEntry relay, CredentialSource credentials, SandboxTier tier, String owner, Long universeId) {
        this(sessionId, orchestratorSessionId, setup, workspace, one(relay), credentials, tier, owner, universeId);
    }

    public OpenRequest(String sessionId, Optional<String> orchestratorSessionId, TurnSetup setup, Workspace workspace,
                       List<McpEntry> servers, CredentialSource credentials, SandboxTier tier, String owner,
                       Long universeId) {
        this(sessionId, orchestratorSessionId, setup, workspace, servers, credentials, tier, owner, universeId,
                SessionTools.NONE);
    }

    public OpenRequest {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId 가 필요하다");
        }
        orchestratorSessionId = orchestratorSessionId == null ? Optional.empty() : orchestratorSessionId;
        if (servers == null) {
            throw new IllegalArgumentException("servers 가 필요하다");
        }
        servers = servers.stream().filter(e -> e.address() != null).toList();
        tier = tier == null ? SandboxTier.TIER_0 : tier;
        setup = setup == null ? TurnSetup.NONE : setup;
        sessionTools = sessionTools == null ? SessionTools.NONE : sessionTools;
    }

    public OpenRequest reading(NumberedReading reading) {
        return new OpenRequest(sessionId, orchestratorSessionId, setup, workspace, servers, credentials, tier, owner,
                universeId, sessionTools, reading, newRecord);
    }

    public OpenRequest newRecord(boolean newRecord) {
        return new OpenRequest(sessionId, orchestratorSessionId, setup, workspace, servers, credentials, tier, owner,
                universeId, sessionTools, reading, newRecord);
    }

    /** 첫 서버 — 서버 하나만 아는 오케스트레이터(릴레이의 주소 하나로 붙는 것)가 읽는다. 없으면 {@link McpEntry#none()}. */
    public McpEntry relay() {
        return servers.isEmpty() ? McpEntry.none() : servers.get(0);
    }

    private static List<McpEntry> one(McpEntry relay) {
        if (relay == null) {
            throw new IllegalArgumentException("relay 가 필요하다");
        }
        return List.of(relay);
    }
}
