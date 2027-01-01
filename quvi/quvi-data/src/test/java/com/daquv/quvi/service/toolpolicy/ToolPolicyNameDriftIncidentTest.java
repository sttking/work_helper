package com.daquv.quvi.service.toolpolicy;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.agent.common.ToolCallingAgentContext;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.dto.audit.AuditLogCondition;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agent.MainWiring;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailRule;
import com.daquv.quvi.service.mcp.McpServerJson;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-14 Tool Policy 가 이름 표기 하나로 풀렸다: DeleteNote 에 건 거절 정책이 {@code deletenote}
 * 로 부르면 빗나가 기본 허용으로 실행됐고(핸들러는 대소문자를 가리지 않는다), MCP Server 의 alias 를 바꾸면 그 서버
 * tool 에 건 정책이 옛 이름에 남아 새 이름의 tool 이 정책 없이 불렸다. 2026-12(#10100) 그 뒤에도 표면 정책
 * ({@code quvi:alias__tool})과 Guardrail 규칙의 tool 이름은 옛 alias 에 남아, 숨긴 tool 이 다시 나오고 규칙이 그 서버의
 * 호출을 보지 않았다. 2026-12(#10206) 저장된 키와 대소문자만 다르게 적힌 MCP Gateway 줄에서 정책을 고치면 대소문자만 다른 정책으로
 * 거절돼, 정책을 지우고 다시 거는 동안 tool 이 기본값을 따랐다.
 *
 * <p>잠그는 것: 정책은 tool 하나에 걸린다 — 어떤 표기로 불러도, alias 가 바뀐 뒤에도 같은 정책이 판정한다. 대소문자만 다른
 * 두 정책은 함께 설 수 없고, 다른 표기로 고쳐도 저장된 그 정책이 바뀐다. alias 가 바뀌면 그 서버 tool 의 정책(표면 정책 포함)과 모든 층의 Guardrail 규칙이 고른 그
 * tool 이름만 옮긴다 — 대소문자만 다른 alias 의 서버 정책은 남는다.
 *
 * Rule: AR-I13
 */
class ToolPolicyNameDriftIncidentTest extends BaseIntegrationTest {

    // 정책은 bean 이 잠깐 들고 있다 — 실제 tool 이름(DeleteNote)을 쓰는 쪽은 이 test 만의 인스턴스로 다른 test 와 가른다.
    @Autowired private TextStoreService textStoreService;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleService userRoleService;
    @Autowired private SettingService settingService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private CheckpointVersionService versions;
    @Autowired private NamedLock namedLock;
    @Autowired private AuditLogService auditLogService;

    // alias 쪽은 승인 경로가 bean 을 쓰므로 bean 의 정책을 고친다 — 이름은 이 test 만의 것이다.
    @Autowired private ToolPolicyService sharedPolicies;
    @Autowired private McpServerVersionService mcpServerVersionService;
    @Autowired private GuardrailPolicyService guardrailPolicies;

    private static final String OLD_ALIAS = "tpdrift-old";
    private static final String NEW_ALIAS = "tpdrift-new";
    private static final String RAW = "probe";
    private static final String SURFACE = "quvi" + ToolPolicyService.SURFACE_SEPARATOR;
    private static final Long UNIVERSE_LAYER = 990_101L;

    private ToolPolicyService policies;
    private final AtomicInteger executed = new AtomicInteger();

    @BeforeEach
    void ownPolicies() {
        policies = new ToolPolicyService(textStoreService, userRoleService, settingService,
                objectMapper, versions, namedLock);
    }

    @AfterEach
    void clear() {
        sharedPolicies.remove(OLD_ALIAS + "__" + RAW);
        sharedPolicies.remove(NEW_ALIAS + "__" + RAW);
        sharedPolicies.remove(SURFACE + OLD_ALIAS + "__" + RAW);
        sharedPolicies.remove(SURFACE + NEW_ALIAS + "__" + RAW);
        SecurityContextHolder.clearContext();
    }

    @Test
    void deniedToolStaysDeniedWhateverCaseTheAgentUses() {
        policies.put(ToolName.DELETE_CONTEXT.wire(),
                new ToolPolicyService.Policy(List.of("SYSTEM_ADMIN"), List.of(), List.of(), null));
        String customer = user("tpdrift-customer-" + UUID.randomUUID());

        for (String spelled : List.of("DeleteContext", "deletecontext", "DELETECONTEXT")) {
            String result = dispatcher().executeTool(stateOf(customer), call(spelled));
            assertThat(result).as(spelled).contains(ToolResponse.NOT_PERMITTED);
        }
        assertThat(executed).hasValue(0);
        // Audit Log 의 한 일도 표기와 무관하게 한 이름이다 — 갈래 규칙이 그 이름으로 맞는다.
        List<AuditLog> rows = auditLogService.search(
                new AuditLogCondition(customer, null, null, null, null, null, "tool."), 0, 10).rows();
        assertThat(rows).hasSize(3).extracting(AuditLog::getAction).containsOnly("tool." + ToolName.DELETE_CONTEXT.wire());
    }

    @Test
    void policiesDifferingOnlyInCaseCannotCoexist() {
        ToolPolicyService.Policy p = new ToolPolicyService.Policy(List.of(), List.of(), List.of("someone"), null);
        policies.put(ToolName.DELETE_CONTEXT.wire(), p);

        assertThatThrownBy(() -> policies.put("deletecontext", p)).isInstanceOf(BusinessException.class);
        assertThat(policies.read().tools()).containsOnlyKeys(ToolName.DELETE_CONTEXT.wire());
    }

    @Test
    void removeFindsThePolicyWhateverCaseTheRowSpellsIt() {
        ToolPolicyService.Policy p = new ToolPolicyService.Policy(List.of(), List.of(), List.of("someone"), null);
        policies.put(ToolName.DELETE_CONTEXT.wire(), p);

        policies.remove("deletecontext");

        assertThat(policies.read().tools()).isEmpty();
    }

    @Test
    void editFromARowSpelledInAnotherCaseChangesTheStoredPolicy() {
        policies.put(ToolName.DELETE_CONTEXT.wire(),
                new ToolPolicyService.Policy(List.of(), List.of(), List.of("someone"), null));
        ToolPolicyService.Policy admins =
                new ToolPolicyService.Policy(List.of("SYSTEM_ADMIN"), List.of(), List.of(), null);

        gateway().put("deletecontext", admins);

        assertThat(policies.read().tools()).containsOnlyKeys(ToolName.DELETE_CONTEXT.wire())
                .containsEntry(ToolName.DELETE_CONTEXT.wire(), admins);
    }

    @Test
    void mcpToolPolicyFollowsTheServerAliasChange() {
        UserFixtures.setAuthentication(UserFixtures.createUser("tpdrift-admin"), UserFixtures.OPERATOR_ROLES);
        Long id = mcpServerVersionService.requestRegister(request(OLD_ALIAS)).id();
        String oldName = OLD_ALIAS + "__" + RAW;
        String newName = NEW_ALIAS + "__" + RAW;
        sharedPolicies.put(oldName, new ToolPolicyService.Policy(List.of("SYSTEM_ADMIN"), List.of(), List.of(), null));

        mcpServerVersionService.requestUpdate(id, request(NEW_ALIAS));

        assertThat(sharedPolicies.read().tools()).containsKey(newName).doesNotContainKey(oldName);
        assertThat(sharedPolicies.check(user("tpdrift-mcp-customer"), newName).allowed()).isFalse();
    }

    @Test
    void surfacePolicyAndGuardrailRulesFollowTheServerAliasChange() {
        UserFixtures.setAuthentication(UserFixtures.createUser("tpdrift-admin"), UserFixtures.OPERATOR_ROLES);
        Long id = mcpServerVersionService.requestRegister(request(OLD_ALIAS)).id();
        String oldName = OLD_ALIAS + "__" + RAW;
        String newName = NEW_ALIAS + "__" + RAW;
        sharedPolicies.put(SURFACE + oldName,
                new ToolPolicyService.Policy(List.of(), List.of(), List.of(), null, true));
        guardrailPolicies.put(null, "tpdrift-deployment", sizeRule(List.of(oldName, "AskData")));
        guardrailPolicies.put(UNIVERSE_LAYER, "tpdrift-universe", sizeRule(List.of(SURFACE + OLD_ALIAS + "__*")));

        mcpServerVersionService.requestUpdate(id, request(NEW_ALIAS));

        assertThat(sharedPolicies.read().tools()).containsKey(SURFACE + newName).doesNotContainKey(SURFACE + oldName);
        assertThat(sharedPolicies.forSurface("quvi").check(user("tpdrift-surface-customer"), newName).allowed())
                .isFalse();
        assertThat(guardrailPolicies.read(null).rules().get("tpdrift-deployment").tools())
                .containsExactly(newName, "AskData");
        assertThat(guardrailPolicies.read(UNIVERSE_LAYER).rules().get("tpdrift-universe").tools())
                .containsExactly(SURFACE + NEW_ALIAS + "__*");
    }

    @Test
    void aliasChangeLeavesThePoliciesOfAnotherServerWithAMatchingPrefix() {
        ToolPolicyService.Policy p = new ToolPolicyService.Policy(List.of("SYSTEM_ADMIN"), List.of(), List.of(), null);
        policies.put("tpcase__a", p);
        policies.put("TPCASE__b", p);
        policies.put("tpcase__legacy__c", p);
        policies.put(SURFACE + "tpcase__a", p);
        policies.put(SURFACE + "TPCASE__b", p);

        // 대소문자만 다른 alias 와 '__' 를 품은 옛 alias 의 서버가 함께 있다 — 각자의 키는 제자리에 남는다.
        policies.renameMcpServerTools("tpcase", "tpcase-new", List.of("TPCASE", "tpcase__legacy"));

        assertThat(policies.read().tools()).containsOnlyKeys("tpcase-new__a", "TPCASE__b", "tpcase__legacy__c",
                SURFACE + "tpcase-new__a", SURFACE + "TPCASE__b");
    }

    private static GuardrailRule sizeRule(List<String> tools) {
        return new GuardrailRule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.SIZE, GuardrailRule.Action.FLAG,
                true, tools, List.of(), 1000, null, List.of(), null, List.of());
    }

    private McpGatewayService gateway() {
        MainWiring wiring = mock(MainWiring.class);
        when(wiring.carriedOnAnyMain()).thenReturn(name -> true);
        return new McpGatewayService(policies, mock(ToolMainRepository.class), mock(LayerVersionRepository.class),
                mock(McpToolRegistry.class), mock(RemoteMcpServerRepository.class), mock(McpUserGrantRepository.class),
                wiring);
    }

    private ToolDispatcher<AgentDomainState> dispatcher() {
        ToolHandler<AgentDomainState> handler = new ToolHandler<>() {
            @Override
            public String execute(AgentDomainState state, String toolName, Map<String, Object> arguments) {
                executed.incrementAndGet();
                return "{}";
            }

            @Override
            public boolean canHandle(String toolName) {
                return ToolName.DELETE_CONTEXT.matches(toolName);
            }
        };
        return new ToolDispatcher<>(List.of(handler), auditLogService, policies);
    }

    private static McpServerVersionService.Request request(String alias) {
        String serverJson = McpServerJson.generate("com.example/tpdrift", "1.0.0", "정책 이름 시험",
                "https://mcp.example.internal/tpdrift");
        return new McpServerVersionService.Request(serverJson, null, null, null, null, alias, null, null, null, null,
                null, null);
    }

    private String user(String id) {
        userRepository.save(new User(id, "pw", id, false));
        return id;
    }

    private static ToolCall call(String name) {
        ToolCall call = new ToolCall();
        call.setName(name);
        call.setArguments(Map.of());
        return call;
    }

    private static AgentDomainState stateOf(String actingUserId) {
        ToolCallingAgentContext ctx = new ToolCallingAgentContext();
        ctx.setActingUserId(actingUserId);
        return new AgentDomainState() {
            @Override
            public ToolCallingAgentContext agentContext() {
                return ctx;
            }

            @Override
            public Map<String, Object> toPersistedStateMap() {
                return Map.of();
            }
        };
    }
}
