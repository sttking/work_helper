package com.daquv.quviagent.group;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Group 이 자기 구성원에게 끌 수 있는 기능. 이름은 저장되는 값이라 바꾸지 않는다 — 이 종류를 모르는 옛 버전은 값과 같은 이름의 도구와 MCP
 * Server 를 모두에게 닫으므로, 새 값도 그런 이름과 겹치지 않는 대문자로 짓는다.
 */
public enum GroupFeature {
    /** 사람 찾기와 사람들의 방 — 공지방도 방이다. */
    MESSAGES(Set.of("SendRoomMessage", "EditRoom")),
    MARKET(Set.of("ReadMarket", "EditMarket")),
    /** 전체 공지와 그것을 모은 업데이트 내역. */
    ANNOUNCEMENTS(Set.of()),
    /** 조직의 memory 와 skill — Group 의 것과 자기 것은 그대로라, 그것을 다루는 도구는 닫지 않는다. */
    ORGANIZATION_CONTEXT(Set.of()),
    /** 자기 대화에만 붙일 MCP Server 를 스스로 등록하는 것 — 끄면 이미 등록한 것도 붙지 않는다. */
    PERSONAL_MCP_SERVERS(Set.of()),

    /** 그 사람이 만나지 않는 MCP Server 를 앱이 부르는 것 — 끄지 않은 사람의 앱은 그런 서버도 부른다. */
    CLOSED_SERVERS_IN_APPS(Set.of());

    private final Set<String> tools;

    GroupFeature(Set<String> tools) {
        this.tools = tools;
    }

    /** 이 기능만 하는 도구 — 끄면 턴에 내놓지도 부르지도 않는다. */
    public Set<String> tools() {
        return tools;
    }

    static Optional<GroupFeature> of(String value) {
        String asked = value == null ? "" : value.strip().toUpperCase(Locale.ROOT);
        for (GroupFeature f : values()) {
            if (f.name().equals(asked)) {
                return Optional.of(f);
            }
        }
        return Optional.empty();
    }
}
