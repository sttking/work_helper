package com.daquv.quviagent.coordination;

import java.io.IOException;
import java.net.InetAddress;
import java.util.UUID;

/**
 * 이 프로세스가 누구인가 — 인스턴스 이름과 기동 때마다 새로 짓는 boot id 의 쌍. 소유자는 늘 이 쌍이다: 같은 이름으로 다시 뜬
 * 프로세스가 죽은 프로세스의 턴을 자기 것으로 착각하지 않게 한다.
 *
 * @param explicit 운영자가 이름을 정했는가({@code quvi.agent.instance-id} / {@code QUVI_INSTANCE_ID}). 아니면 호스트 이름이라
 *                 컨테이너를 다시 만들 때마다 바뀌거나 한 호스트의 여러 프로세스가 나눠 가지므로 "내 이전 프로세스"를 가리지
 *                 못한다 — 같은 이름의 이전 boot 를 바로 끝난 것으로 보는 것은 {@code explicit} 일 때뿐이다
 */
public record AgentInstance(String instanceId, String bootId, boolean explicit) {

    private static final int MAX = 64;

    public AgentInstance {
        instanceId = fit(instanceId);
        bootId = fit(bootId);
    }

    public AgentInstance(String instanceId, String bootId) {
        this(instanceId, bootId, false);
    }

    /** @param configured 설정된 인스턴스 이름. 비어 있으면 호스트 이름 */
    public static AgentInstance boot(String configured) {
        boolean explicit = configured != null && !configured.isBlank();
        String id = explicit ? configured.trim() : null;
        if (id == null) {
            try {
                id = InetAddress.getLocalHost().getHostName();
            } catch (IOException e) {
                id = "unknown";
            }
        }
        return new AgentInstance(id, UUID.randomUUID().toString(), explicit);
    }

    private static String fit(String value) {
        return value != null && value.length() > MAX ? value.substring(0, MAX) : value;
    }
}
