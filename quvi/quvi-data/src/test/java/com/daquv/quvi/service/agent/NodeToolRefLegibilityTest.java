package com.daquv.quvi.service.agent;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-08 조사에서 한 node 의 저장된 도구 24개 중 21개가 해석 실패하고 있었는데
 * 화면은 개수만 찍어 정상으로 보였다. 이제 해석 안 되는 이름에 사유 꼬리표가 붙는다.
 *
 * <p>이 경로는 <b>정상 운영에서는 거의 안 밟힌다</b> — 은퇴가 참조를 함께 떼므로 표시할
 * 대상이 남지 않는 게 정상이다. 그래서 죽은 이름을 일부러 넣어, 예외 상황에서 표기 코드가 실제로
 * 도는지를 따로 잠근다. 안 그러면 "화면에 아무것도 안 뜬다" 가 <i>정상</i> 인지 <i>표기 코드가
 * 죽었다</i> 인지 구별되지 않는다 — 이 브리프가 애초에 지적한 그 혼동이다.
 *
 * <p>잠그는 것은 판정과 꼬리표 자체다 — 그것이 코어에 있으므로 어느 표면이 그리든 같은 상태가
 * 같은 말로 불린다.</p>
 *
 * Rule: CTX-C6
 */
public class NodeToolRefLegibilityTest extends BaseIntegrationTest {

    /** 도구 행이 사는 version. 이 테스트의 관심사는 표기라 version 값 자체는 아무 값이면 된다. */
    private static final Long VERSION = 5150L;

    private static final String GHOST = "RetiredGhostTool";
    private static final String MCP_NAME = "sheetsrv__readRange";

    @Autowired private NodeToolRefLegibility toolRefLegibility;
    @Autowired private ToolMainRepository toolMainRepository;
    @Autowired private RemoteMcpServerRepository mcpServerRepository;

    @Test
    public void tagOf_retiredNameAmongLiveOnes_marksOnlyTheRetiredOne() {
        toolMainRepository.save(activeTool("ListTables"));
        Set<String> activeNative = toolRefLegibility.activeNativeToolNames(VERSION);

        assertThat(toolRefLegibility.tagOf(NodeType.QUVI_BOT, "ListTables", activeNative)).isEmpty();
        assertThat(toolRefLegibility.tagOf(NodeType.QUVI_BOT, GHOST, activeNative)).isEqualTo("[MISSING]");
    }

    /**
     * 2026-10-02(#1631): agent 의 node 에 다른 node 의 도구가 링크돼도 목록은 정상으로 보였다 — 정의는 실리지만
     * 핸들러가 없어 부를 때마다 실패한다. 해석 실패와 다른 꼬리표여야 운영자가 "은퇴" 로 읽지 않는다.
     */
    @Test
    public void tagOf_liveToolWithoutAHandlerInThatNode_isMarkedNotRunHere() {
        toolMainRepository.save(activeTool("DeleteClip"));
        Set<String> activeNative = toolRefLegibility.activeNativeToolNames(VERSION);

        assertThat(toolRefLegibility.tagOf(NodeType.QUVI_BOT, "DeleteClip", activeNative))
                .isEqualTo(toolRefLegibility.unhandledTag());
    }

    /** 서버가 잠깐 죽은 MCP 도구를 은퇴로 오인해 운영자가 지우는 것을 막는 표기. */
    @Test
    public void tagOf_unresolvedMcpName_isNotLabeledMissing() {
        Set<String> activeNative = toolRefLegibility.activeNativeToolNames(VERSION);

        assertThat(toolRefLegibility.tagOf(NodeType.QUVI_BOT, MCP_NAME, activeNative))
                .doesNotContain("[MISSING]")
                .contains("mcp");
    }

    /** MCP 항목을 끄면 서버가 돌아와도 자동 복귀하지 않는다는 사실을 화면이 알려야 한다. */
    @Test
    public void missingHint_unresolvedMcpName_warnsThatTurningItOffIsNotUndone() {
        mcpServerRepository.save(server("sheetsrv"));

        assertThat(toolRefLegibility.missingTag(MCP_NAME)).isEqualTo("[mcp · server not connected]");
        assertThat(toolRefLegibility.missingHint(MCP_NAME)).contains("even when the server returns");
    }

    /**
     * 2026-12(#10100): MCP Server 의 alias 를 바꾸자 node 에 남은 옛 이름이 "서버 연결 안 됨" 으로 찍혔다 — 서버는 새 alias 로
     * 붙어 있어 운영자는 오지 않을 서버를 기다린다. 그 alias 의 서버가 없으면 그렇다고 말한다.
     */
    @Test
    public void missingHint_mcpNameWhoseAliasNoServerHolds_saysTheAliasIsGone() {
        mcpServerRepository.save(server("sheetsrv-renamed"));

        assertThat(toolRefLegibility.missingTag(MCP_NAME)).isEqualTo("[mcp · no server with this alias]");
        assertThat(toolRefLegibility.missingHint(MCP_NAME))
                .contains("No MCP server has this alias")
                .doesNotContain("not connected");
    }

    private static RemoteMcpServer server(String alias) {
        return RemoteMcpServer.builder().alias(alias).transport(McpTransport.HTTP)
                .endpoint("http://localhost/" + alias).enabled(true).build();
    }

    private ToolMain activeTool(String name) {
        return ToolMain.builder()
                .versionId(VERSION)
                .toolName(name)
                .description(name)
                .parameters("{\"type\":\"object\",\"properties\":{}}")
                .status(PromptStatus.ACTIVE)
                .build();
    }
}
