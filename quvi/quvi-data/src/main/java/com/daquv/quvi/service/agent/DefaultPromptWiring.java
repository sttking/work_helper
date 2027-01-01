package com.daquv.quvi.service.agent;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;

import java.util.Collection;

/**
 * node 행이 태어날 때 프롬프트 description 을 고르는 규칙. 제품 소유 이름 관례 하나로 고른다 — system 은
 * {@code seed - system}, user 는 {@code seed - user} 없으면 {@code seed}. node 가 따로 이름을 대면
 * ({@link NodeType#defaultUserPromptDescription}) 그것만 본다.
 *
 * <p>카탈로그에 없는 이름은 고르지 않는다 — 없는 이름을 적어 두면 실행이 예외 대신 로그 한 줄로
 * 조용히 탈락한다.
 */
public final class DefaultPromptWiring {

    public static final String SYSTEM = SeedOwnership.SYSTEM;
    public static final String USER = SeedOwnership.USER;
    public static final String DEFAULT = SeedOwnership.SINGLE;

    private DefaultPromptWiring() {}

    public record Choice(String system, String user) {
        public boolean isEmpty() {
            return system == null && user == null;
        }
    }

    public static Choice choose(NodeType nodeType, Collection<String> descriptions) {
        if (descriptions == null || descriptions.isEmpty()) return new Choice(null, null);
        String system = descriptions.contains(SYSTEM) ? SYSTEM : null;
        String override = nodeType.defaultUserPromptDescription();
        String user;
        if (override != null) {
            user = descriptions.contains(override) ? override : null;
        } else if (descriptions.contains(USER)) {
            user = USER;
        } else {
            user = descriptions.contains(DEFAULT) ? DEFAULT : null;
        }
        return new Choice(system, user);
    }

    /** 둘 다 비어 있는 행만 채운다 — 한쪽이라도 정해져 있으면 운영자의 값이다. */
    public static boolean isUnwired(NodeConfig nc) {
        return nc.getSystemPromptDescription() == null && nc.getUserPromptDescription() == null;
    }

    /** @return 무엇이든 적었으면 true */
    public static boolean apply(NodeConfig nc, Choice choice) {
        if (choice.isEmpty()) return false;
        nc.setSystemPromptDescription(choice.system());
        nc.setUserPromptDescription(choice.user());
        return true;
    }
}
