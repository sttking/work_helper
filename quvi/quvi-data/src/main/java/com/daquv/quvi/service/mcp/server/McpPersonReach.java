package com.daquv.quvi.service.mcp.server;

import java.util.Map;

import com.daquv.quvi.service.sql.write.WriteTrail;

/**
 * MCP 표면의 이 호출에서 사람에게 물을 길 — 쓰기를 물을지, 물을 사람이 없어 거절할지를 도구가 실행 전에 안다. 묻는 길이 없는데
 * 물었다고 남기면 Audit Log 가 거짓이 된다. 운영자 표면은 이것으로 Version 의 값을 실은 카드를 세울 때 fork 할지 정한다.
 *
 * <p>계약: 요청 스레드에 {@link #open} 으로 세우고 그 호출이 끝나면 닫는다. 세우지 않은 스레드는 {@link #NONE} 이다 — 새 길이 이것을
 * 잊으면 쓰기가 거절될 뿐이다.
 */
public enum McpPersonReach {
    /** 물을 사람이 없다 — elicitation 을 밝히지 않은 client, session revision, 사람 없이 연 chat turn. */
    NONE(null),
    /** client 의 form elicitation(MCP 2026-07-28 {@code input_required}). */
    FORM(WriteTrail.VIA_FORM),
    /** quvi 채팅의 확인 카드 — Orchestrator 가 사람이 연 turn 에서 부른 호출. */
    CHAT_CARD(WriteTrail.VIA_CHAT_CARD);

    private static final ThreadLocal<McpPersonReach> CURRENT = new ThreadLocal<>();

    private final String via;

    McpPersonReach(String via) {
        this.via = via;
    }

    public boolean canAsk() {
        return this != NONE;
    }

    /** Audit Log 의 물은 길 — 물을 길이 없으면 null. */
    public String via() {
        return via;
    }

    public static McpPersonReach current() {
        McpPersonReach reach = CURRENT.get();
        return reach == null ? NONE : reach;
    }

    public static Scope open(McpPersonReach reach) {
        McpPersonReach before = CURRENT.get();
        CURRENT.set(reach);
        return () -> {
            if (before == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(before);
            }
        };
    }

    /**
     * quvi-data 자신의 Orchestrator 가 부른 호출의 길 — 사람 없이 연 turn(Starter Question 확인 실행)에는 카드를 볼
     * 사람이 없다. 그 표시는 Orchestrator 가 모델의 값을 지우고 싣는다.
     */
    public static McpPersonReach ofChat(Map<String, Object> arguments) {
        if (arguments == null) {
            return CHAT_CARD;
        }
        boolean starterCheck = Boolean.TRUE.equals(arguments.get(McpDataPlaneService.ARG_STARTER_CHECK));
        return starterCheck ? NONE : CHAT_CARD;
    }

    /** 닫으면 앞의 길로 돌아간다. */
    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }
}
