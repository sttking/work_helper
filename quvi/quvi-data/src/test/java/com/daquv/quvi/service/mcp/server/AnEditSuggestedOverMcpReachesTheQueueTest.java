package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.agent.tool.SuggestEditHandler;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.Suggestion.Kind;
import com.daquv.quvi.dto.suggestion.Suggestion.Source;
import com.daquv.quvi.dto.suggestion.Suggestion.Status;
import com.daquv.quvi.dto.suggestion.SuggestionItemDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;
import com.daquv.quvi.service.suggestion.SuggestionReviewService;
import com.daquv.quvi.service.suggestion.SuggestionReviewService.Filter;
import com.daquv.quvi.service.suggestion.SuggestionReviewService.Grouping;
import com.daquv.quvi.service.suggestion.SuggestionReviewService.Sort;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;

/**
 * Purpose: invariant — MCP 의 편집 도구 호출이 제안이면(suggestOnly, 또는 쓸 수 없는 역할) Semantic Layer·Context Suggestion 이
 * 원 turn 없이도 그 MCP session 아래 큐에 남는다.
 *
 * Rule: SG-I13, SG-I24
 */
class AnEditSuggestedOverMcpReachesTheQueueTest extends BaseIntegrationTest {

    private static final String PERSON = "user1";

    @Autowired private AgentSuggestionService suggestionService;
    @Autowired private SuggestionReviewService reviewService;
    @Autowired private UniverseRepository universeRepository;

    // @Mock 은 Spring Boot 의 test listener 가 채운다 — MockitoExtension 을 더하면 toolService 가 쥔 것과 다른 mock 이 필드에 선다.
    @Mock private QuviRuntimeConfigurationProvider configProvider;
    @Mock private ComponentFactory componentFactory;
    @Mock private BranchContextService branchContextService;
    @Mock private SlVersionService slVersionService;
    @Mock private ToolPolicyService toolPolicyService;
    @Mock private SettingService settingService;
    @Mock private DbSourceService dbConnectionService;
    @Mock private AuditLogService auditLogService;

    @InjectMocks
    private McpServerToolService toolService;

    private Long universeId;
    private McpSession session;

    @BeforeEach
    void setUp() {
        universeId = universeRepository.save(Universe.builder().name("MCP 제안용").build()).getUniverseId();
        when(toolPolicyService.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        when(settingService.universeIdOf(anyString())).thenReturn(universeId);
        QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder().build();
        when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any())).thenReturn(config);
        SuggestEditHandler handler = new SuggestEditHandler(suggestionService, settingService,
                List.of("SuggestEditColumn", "SuggestEditContext"));
        when(componentFactory.buildOneDoorToolSurface(eq(config), any())).thenReturn(new ToolSurface<>(List.of(),
                new ToolDispatcher<>(List.of(handler), auditLogService, ToolCallGate.ALLOW_ALL)));
        session = new McpSession("s-edit", McpSurface.ONE, PERSON, universeId, System.currentTimeMillis());
        session.pinBranch(500L, "mcp-user1-20261230-v0001", false);
        when(slVersionService.findVersionById(500L)).thenReturn(Optional.of(LayerVersionFixtures.withId(500L,
                LayerVersion.builder().branchName("mcp-user1-20261230-v0001").status(LayerVersionStatus.ACTIVE)
                        .universeId(universeId).build())));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void suggestOnlyFromAnEditorLeavesBothKindsUnderTheSession() {
        actAs(QuviRole.SL_EDITOR);

        call("EditColumn", Map.of("columnName", "ACCT.STAT_CD", "description", "02 는 해지", "suggestOnly", true,
                "reason", "사용자가 정했다"));
        call("EditContext", Map.of("type", "memory", "name", "recent", "content", "최근은 3개월", "suggestOnly", true,
                "reason", "사용자가 정했다"));

        List<SuggestionItemDto> queue = queue();
        assertThat(queue).extracting(SuggestionItemDto::kind)
                .containsExactlyInAnyOrder(Kind.SEMANTIC_LAYER, Kind.CONTEXT);
        assertThat(queue).allSatisfy(i -> {
            Suggestion s = reviewService.require(universeId, i.id());
            assertThat(s.source()).isEqualTo(Source.MCP);
            assertThat(s.workflowId()).isEqualTo("mcp-s-edit");
            assertThat(s.userId()).isEqualTo(PERSON);
            assertThat(i.batchId()).isEqualTo("mcp-s-edit");
        });
    }

    @Test
    void aRoleThatCannotWriteLeavesOneWithoutAskingForIt() {
        actAs(QuviRole.AUDITOR);

        call("EditColumn", Map.of("columnName", "ACCT.STAT_CD", "description", "02 는 해지", "reason", "사용자가 정했다"));

        assertThat(queue()).singleElement().extracting(SuggestionItemDto::kind).isEqualTo(Kind.SEMANTIC_LAYER);
    }

    private void call(String tool, Map<String, Object> arguments) {
        var result = toolService.callTool(session, tool, arguments);
        assertThat(result.path("isError").asBoolean()).as("%s", result).isFalse();
    }

    private List<SuggestionItemDto> queue() {
        return reviewService.list(universeId, new Filter(Status.PENDING, null, null, null, null),
                new Grouping(null, false), Sort.RECENT, 0, 50).getContent();
    }

    private static void actAs(QuviRole role) {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createUser(PERSON), Set.of(role));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
