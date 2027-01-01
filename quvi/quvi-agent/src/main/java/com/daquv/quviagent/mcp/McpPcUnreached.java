package com.daquv.quviagent.mcp;

import java.util.List;
import java.util.stream.Collectors;

import com.daquv.quviagent.words.Words;

/** PC 를 거쳐야 닿는 서버 하나가 지금 빠진 것. */
public record McpPcUnreached(String server, PcRouteUnavailable why) {

    /**
     * 사람에게도 알릴 것인가 — 스위치가 꺼진 것은 고른 상태라 턴마다 알리지 않는다(모델은 {@link #forModel} 로 안다). 켰는데 안 되는 것은
     * 사람이 풀 일이다.
     */
    public boolean tellsPerson() {
        return why.reason() != PcRouteUnavailable.Reason.SWITCH_OFF;
    }

    public String notice() {
        return Words.say("pcRoute.unreached", "server", server, "why", why.getMessage());
    }

    /** 시스템 프롬프트에 붙는 글. 빠진 서버가 없으면 빈 글이다. */
    public static String forModel(List<McpPcUnreached> unreached) {
        if (unreached.isEmpty()) {
            return "";
        }
        return "\n\nThese MCP servers are reached only through a person's PC and cannot be reached now, so none of their tools "
                + "are available this turn. If the question needs one, say so with the reason; do not answer as if it had "
                + "nothing to say:\n"
                + unreached.stream().map(u -> "- " + u.server() + ": " + u.why().forModel()).collect(Collectors.joining("\n"));
    }
}
