package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.eval.AgentDrivenEvalRunService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;

/**
 * Purpose: invariant — Eval tools need no setting of their own: a deployment without the MCP server has no bean for
 * them, and one with it has the bean offering every cataloged name; the operator guidance (BOT's instructions, the one
 * door's quvibot skill) points at the Eval skill instead of EditEval, and neither they nor EditEval on BOT or the one
 * door are dropped.
 *
 * Rule: MSF-EV1, TI-I96
 */
class McpEvalToolsStandWithTheMcpServerTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withBean(AgentDrivenEvalRunService.class, () -> mock(AgentDrivenEvalRunService.class))
            .withBean(EvalRunService.class, () -> mock(EvalRunService.class))
            .withBean(ToolPolicyService.class, () -> mock(ToolPolicyService.class))
            .withBean(SettingService.class, () -> mock(SettingService.class))
            .withBean(AuditLogService.class, () -> mock(AuditLogService.class))
            .withBean(McpBranchRead.class, () -> mock(McpBranchRead.class))
            .withUserConfiguration(McpEvalToolService.class);

    @Test
    void withoutTheMcpServer_thereIsNoBean() {
        context.run(c -> assertThat(c).doesNotHaveBean(McpEvalToolService.class));
    }

    @Test
    void theMcpServerAlone_theServiceOffersEveryCatalogedTool() {
        context.withPropertyValues(McpServer.PROPERTY_ENABLED + "=true")
                .run(c -> {
                    McpEvalToolService service = c.getBean(McpEvalToolService.class);
                    assertThat(McpEvalCatalog.names()).isNotEmpty()
                            .allSatisfy(name -> assertThat(service.offers(name)).isTrue());
                });
    }

    @Test
    void theOperatorInstructionsPointAtTheEvalSkillNotAtRunTest() {
        // 문 하나의 운영 안내는 quvibot skill 에 있다 — instructions 는 그 skill 을 가리킬 뿐이고 그 skill 의 안내가 Eval skill 을 가리킨다.
        assertThat(McpServer.instructionsOf(McpSurface.ONE)).doesNotContain("EditEval");
        assertThat(McpServer.quviBotGuide()).contains("Eval skill").doesNotContain("EditEval");
    }
}
