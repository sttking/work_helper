package com.daquv.quviagent.adapter;

import java.util.List;
import java.util.Set;

/**
 * 한 턴의 일회용 릴레이 토큰.
 *
 * @param instructions 그 턴의 사람에게 주는 일하는 규칙과 custom context(AGH-I37) — 오케스트레이터의 지시 자리(시스템 프롬프트·developer 지시)로
 *                     보낸다. 없으면 null
 * @param ownToolsOff  그 턴에 오케스트레이터 자신의 도구로도 하지 못하는 일 — quring 의 도구 이름이다. 자기 도구 이름으로는 어댑터가 옮기고, 자기
 *                     도구에 없는 이름은 무시한다. {@link #VIEW} 는 그림을 모델에 보이는 일이다
 * @param held         이 세션에 앞서 건넸고 릴레이가 아직 답하는 토큰들 — 백그라운드 작업이 도는 세션은 {@code value} 대신 이 가운데 자기가 선
 *                     것을 그대로 쓸 수 있다({@link OrchestratorSession#keptEarlierToken})
 */
public record WorkflowToken(String value, String instructions, Set<String> ownToolsOff, List<String> held) {

    /** 그림을 모델에 보이는 일 — 자체 루프에서는 셸의 {@code view} 명령이다. */
    public static final String VIEW = "view";

    public WorkflowToken {
        ownToolsOff = ownToolsOff == null ? Set.of() : Set.copyOf(ownToolsOff);
        held = held == null ? List.of() : List.copyOf(held);
    }

    public WorkflowToken(String value, String instructions, Set<String> ownToolsOff) {
        this(value, instructions, ownToolsOff, List.of());
    }

    public WorkflowToken(String value, String instructions) {
        this(value, instructions, Set.of());
    }

    public WorkflowToken(String value) {
        this(value, null, Set.of());
    }
}
