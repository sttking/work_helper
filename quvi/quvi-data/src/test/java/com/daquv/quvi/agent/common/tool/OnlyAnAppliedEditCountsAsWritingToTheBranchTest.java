package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.agent.tool.ToolState;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.service.audit.AuditLogService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — agent 가 Branch 에 썼다고 세는 것은 Semantic Layer 편집 도구가 실제로 쓴 호출뿐이다. 실패 봉투로
 *          끝난 편집, 확인 요구에서 멈춘 편집, 읽기와 CreateBranch 는 쓴 것이 아니다 — 쓰지 않고 끝난 답의 run 은 실패다.
 *
 * Rule: ISS-I11
 */
class OnlyAnAppliedEditCountsAsWritingToTheBranchTest {

    private static ToolDispatcher<AgentState> answering(String response) {
        ToolHandler<ToolState> any = new ToolHandler<>() {
            @Override public String execute(ToolState state, String toolName, Map<String, Object> arguments) {
                return response;
            }
            @Override public boolean canHandle(String toolName) { return true; }
        };
        return new ToolDispatcher<>(List.of(any), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL);
    }

    private static boolean wrote(String tool, String response) {
        AgentState state = new AgentState();
        state.setVersionId(2L);
        answering(response).executeTool(state, ToolCall.builder().name(tool).arguments(Map.of()).build());
        return state.isWroteToBranch();
    }

    @Test
    void anAppliedEditCounts() {
        assertThat(wrote("EditColumn", ToolResponse.success(Map.of("edited", "AMT")))).isTrue();
    }

    @Test
    void aRefusedOrFailedEditDoesNot() {
        assertThat(wrote("EditColumn", ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "open PR"))).isFalse();
        assertThat(wrote("AddExpression", ToolResponse.error(ToolResponse.NO_OP_EDIT, "same"))).isFalse();
    }

    @Test
    void anEditStoppedAtItsConfirmPreviewDoesNot() {
        String preview = ToolResponse.success(Map.of("applied", false, "confirmRequired", true));

        assertThat(wrote("DeleteExpression", preview)).isFalse();
    }

    @Test
    void readsAndOpeningABranchDoNot() {
        String ok = ToolResponse.success(Map.of());

        assertThat(wrote("GetTableSchema", ok)).isFalse();
        assertThat(wrote("CreateBranch", ok)).isFalse();
    }
}
