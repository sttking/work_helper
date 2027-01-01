package com.daquv.quvi.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;


import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;

import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.service.mcp.server.McpBotToolResults;
import com.daquv.quvi.service.mcp.server.McpCustomContext;
import com.daquv.quvi.service.mcp.server.McpDataToolRouter;
import com.daquv.quvi.service.mcp.server.McpDecodingRules;
import com.daquv.quvi.service.mcp.server.McpEvalToolService;
import com.daquv.quvi.service.mcp.server.McpEventMethods;
import com.daquv.quvi.service.mcp.server.McpComponentResources;
import com.daquv.quvi.service.mcp.server.McpExportFiles;
import com.daquv.quvi.service.mcp.server.McpPersonDecision;
import com.daquv.quvi.service.mcp.server.McpServerPromptService;
import com.daquv.quvi.service.mcp.server.McpServerStreamStore;
import com.daquv.quvi.service.mcp.server.McpServerToolService;
import com.daquv.quvi.service.mcp.server.McpSessionStore;
import com.daquv.quvi.service.mcp.server.McpStatelessHandles;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.branchcontext.BranchContextService;

/**
 * 단위 테스트가 {@link McpServerController} 를 짓는 단 한 곳 — 테스트는 자기 경로가 보는 협력자만 넣고, 나머지는 빈 답을 내는
 * mock 이다. 협력자가 늘거나 줄면 여기 한 곳만 고친다. 위치 인자 null 로 지으면 빈 칸에 닿은 경로가 assertion 이 아니라 NPE 로
 * 떨어져 어느 계약이 깨졌는지 읽히지 않는다.
 */
public final class McpServerControllerBuilder {

    private McpOAuthServer oauthServer = mock(McpOAuthServer.class);
    private McpCustomContext customContext = mock(McpCustomContext.class);
    private McpDataToolRouter dataTools = mock(McpDataToolRouter.class);
    private McpSessionStore sessionStore = mock(McpSessionStore.class);
    private McpStatelessHandles handles = mock(McpStatelessHandles.class);
    private McpEventMethods eventMethods = mock(McpEventMethods.class);
    private McpServerStreamStore streamStore = mock(McpServerStreamStore.class);
    private SettingService settingService = mock(SettingService.class);
    private McpServerToolService toolService = mock(McpServerToolService.class);
    private McpServerPromptService promptService = mock(McpServerPromptService.class);
    // 사람에게 묻지 않는 결과는 그대로 지나간다 — 묻는 길은 McpPersonDecisionTest 가 본다
    private McpPersonDecision personDecision = passThrough();
    private BranchContextService branchContextService = mock(BranchContextService.class);
    private AuditLogService auditLogService = mock(AuditLogService.class);
    private GuardrailService guardrailService = mock(GuardrailService.class);
    private ObjectProvider<BuildProperties> buildProperties = BeanProviders.absent();
    // 주지 않으면 그 도구가 목록에도 호출에도 없다
    private McpEvalToolService evalTools;
    private McpBotToolResults botToolResults;
    private McpExportFiles exportFiles;
    private McpComponentResources componentResources;
    private McpDecodingRules decodingRules;

    public static McpServerControllerBuilder controller() {
        return new McpServerControllerBuilder();
    }

    private McpServerControllerBuilder() {
    }

    public McpServerControllerBuilder oauthServer(McpOAuthServer oauthServer) {
        this.oauthServer = oauthServer;
        return this;
    }

    public McpServerControllerBuilder customContext(McpCustomContext customContext) {
        this.customContext = customContext;
        return this;
    }

    public McpServerControllerBuilder dataTools(McpDataToolRouter dataTools) {
        this.dataTools = dataTools;
        return this;
    }

    public McpServerControllerBuilder sessionStore(McpSessionStore sessionStore) {
        this.sessionStore = sessionStore;
        return this;
    }

    public McpServerControllerBuilder streamStore(McpServerStreamStore streamStore) {
        this.streamStore = streamStore;
        return this;
    }

    public McpServerControllerBuilder settingService(SettingService settingService) {
        this.settingService = settingService;
        return this;
    }

    public McpServerControllerBuilder branchContextService(BranchContextService branchContextService) {
        this.branchContextService = branchContextService;
        return this;
    }

    public McpServerControllerBuilder toolService(McpServerToolService toolService) {
        this.toolService = toolService;
        return this;
    }

    public McpServerControllerBuilder guardrailService(GuardrailService guardrailService) {
        this.guardrailService = guardrailService;
        return this;
    }

    public McpServerControllerBuilder evalTools(McpEvalToolService evalTools) {
        this.evalTools = evalTools;
        return this;
    }

    public McpServerControllerBuilder auditLogService(AuditLogService auditLogService) {
        this.auditLogService = auditLogService;
        return this;
    }

    public McpServerControllerBuilder handles(McpStatelessHandles handles) {
        this.handles = handles;
        return this;
    }

    /** 주지 않으면 operator tools 의 응답에 구조가 실리지 않는다. */
    public McpServerControllerBuilder botToolResults(McpBotToolResults botToolResults) {
        this.botToolResults = botToolResults;
        return this;
    }

    /** 화면 도구의 파일 자원 — 주지 않으면 resources/read 는 skill 만 읽는다. */
    public McpServerControllerBuilder exportFiles(McpExportFiles exportFiles) {
        this.exportFiles = exportFiles;
        return this;
    }

    /** 주지 않으면 구성요소 주소를 켜지 않은 배포다. */
    public McpServerControllerBuilder componentResources(McpComponentResources componentResources) {
        this.componentResources = componentResources;
        return this;
    }

    public McpServerControllerBuilder decodingRules(McpDecodingRules decodingRules) {
        this.decodingRules = decodingRules;
        return this;
    }

    public McpServerController build() {
        McpServerController controller = new McpServerController(oauthServer, customContext, dataTools, sessionStore,
                handles, eventMethods, streamStore, settingService, toolService, personDecision, promptService, branchContextService,
                auditLogService, guardrailService, buildProperties);
        if (evalTools != null) {
            controller.setEvalTools(evalTools);
        }
        if (botToolResults != null) {
            controller.setBotToolResults(botToolResults);
        }
        if (componentResources != null) {
            controller.setComponentResources(componentResources);
        }
        if (decodingRules != null) {
            controller.setDecodingRules(decodingRules);
        }
        if (exportFiles != null) {
            controller.setExportFiles(exportFiles);
        }
        return controller;
    }

    private static McpPersonDecision passThrough() {
        McpPersonDecision decision = mock(McpPersonDecision.class);
        when(decision.afterCall(any(), anyBoolean(), any(), any(), any(), any(), any()))
                .thenAnswer(call -> call.getArgument(6));
        return decision;
    }
}
