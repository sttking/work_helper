package com.daquv.quvi.agent.common;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.agent.NodeOverride;
import com.daquv.quvi.service.agent.NodeOverrideChoices;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 헛도는 loop 를 다루는 선택지는 상한에서의 마지막 답만 기본 켬이고 나머지는 기본 꺼져 있으며, 켜면 이렇게만
 * 움직인다: 경고는 tool 결과에 글을 이을 뿐 호출을 막지도 마지막 답을 강제하지도 않고, 인자를 바꿔도 같은 꼴의 결과가 잇달으면 세며,
 * 다른 tool 이 끼거나 결과의 꼴이 바뀌면 처음부터 센다. 마지막 답 강제는 한 loop 진입에 한 번만 걸리고, 이미 걸었으면 상한이 그대로
 * 끝낸다. 같은 호출 반복 경고는 상한에서 답을 받는 loop 에서 답 없이 끝난다고 말하지 않는다. 호출을 글로 쓴 응답은 활성 tool 의
 * 이름이 든 꼴일 때만 그렇게 본다.
 * (CLAUDE.md `Testing > Test purpose` — invariant)
 *

 */
class LoopGuardTest {

    private static final int CAP = 3;
    private static final String NOT_FOUND = ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Table 'A' not found");
    private static final String OK = ToolResponse.success("rows");

    private final AgentState state = new AgentState();
    private int round;

    private static LoopGuard guard(int noProgress, int sameTool, boolean finalOnLimit, boolean afterDataResponse) {
        return new LoopGuard(noProgress, sameTool, finalOnLimit, afterDataResponse, false, false, false, false);
    }

    /** 한 회차 — assistant 의 호출 하나와 그 tool 결과를 대화에 싣고 이력에 쌓은 뒤 센다. */
    /** 데이터 표면 도구의 오류 — 표면이 돌려준 오류 봉투가 통째 message 에 실린다. */
    private static String surfaceError(String code, String message) {
        return ToolResponse.error(ToolResponse.DATA_SURFACE_ERROR, ToolResponse.error(code, message));
    }

    private static String oracleInvalidIdentifier(String column) {
        return "Query Execution Failed: ORA-00904: \"" + column + "\": invalid identifier\n\n"
                + "https://docs.oracle.com/error-help/db/ora-00904/";
    }

    @Test
    void theDataResponseChoice_isOfferedOnlyWhereMakeDataResponseIsCalled() {
        assertThat(NodeOverrideChoices.switchDefaults(NodeType.ORCHESTRATOR)).containsKey("finalAfterDataResponse");
        for (NodeType node : List.of(NodeType.SQL_AGENT, NodeType.QUVI_BOT,
                NodeType.PROSPECTOR)) {
            assertThat(NodeOverrideChoices.switchDefaults(node)).doesNotContainKey("finalAfterDataResponse")
                    .containsKey("finalOnLimit");
        }
    }

    @Test
    void guardReadFromAnOverride_treatsBlankAndBelowTwoAsOff_exceptFinalOnLimitWhichIsOnWhenBlank() {
        NodeOverride override = new NodeOverride();
        override.setNoProgressWarnAfter(1);
        override.setSameToolWarnAfter(5);

        LoopGuard guard = LoopGuard.of(override);

        assertThat(guard.noProgressWarnAfter()).isZero();
        assertThat(guard.sameToolWarnAfter()).isEqualTo(5);
        assertThat(guard.finalOnLimit()).isTrue();
        assertThat(guard.textToolCallGuard()).isFalse();
        assertThat(LoopGuard.of((NodeOverride) null)).isEqualTo(new LoopGuard(0, 0, true, false, false, false, false, false));

        override.setFinalOnLimit(false);
        assertThat(LoopGuard.of(override).finalOnLimit()).isFalse();
    }
}
