package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.chat.controller.ChatVocReporterController;
import com.daquv.quvi.chat.entity.ChatVoc;
import com.daquv.quvi.chat.repository.ChatVocRepository;
import com.daquv.quvi.chat.service.ChatTextStoreService;
import com.daquv.quvi.chat.service.ChatUiPolicyService;
import com.daquv.quvi.chat.service.ChatVocService;
import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.controller.McpServerController;
import com.daquv.quvi.controller.McpServerControllerBuilder;
import com.daquv.quvi.dto.approval.ApprovalRequestPage;
import com.daquv.quvi.entity.ChatSurface;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.GuardrailEventRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.approval.ApprovalCapabilityService;
import com.daquv.quvi.service.approval.ApprovalRequestService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Document;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Mode;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — the person's own VOC and Approval Request tools are screen tools: listed on the data surface to
 * the model and the app alike, to every client alike, for the token's person
 * only, and only where
 * that person's screen has the row (the chat part is on and their chat floor opens it). A VOC read answers what the
 * reporter's own chat request answers, refusal included, and every call is one Audit Log line with the person as actor.
 *
 * <p>The controller, router, Guardrail, screen tool service, the five tools and {@link ChatVocService} are real; the VOC
 * rows are faked at the repository.
 *
 * Rule: MSF-SC1, MSF-SC2, MSF-SC8
 */
class McpMyRecordToolsGateTest {

    private static final String USER = "user1";
    private static final String OTHER = "user2";
    private static final Long UNIVERSE_ID = 7L;
    private static final long OWN_VOC = 70L;
    private static final long OTHERS_VOC = 80L;
    private static final List<String> EIGHT = List.of("ListMyVocs", "GetMyVoc", "ListMyReleaseRequests",
            "GetMyReleaseRequest", "ListDecidableReleaseRequests", "MarkMyVocSeen", "ReplyToMyVoc", "WithdrawMyVoc");
    // REST 가 쓰는 Spring Boot 의 mapper 와 같은 짓기 — 날짜가 글로 실린다.
    private static final ObjectMapper SPRING = Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();

    private record AuditLine(String actor, String action, boolean allowed, String reason) {
    }

    private final List<AuditLine> audit = new ArrayList<>();
    private final Map<String, Boolean> floor = new HashMap<>();
    private final ChatVocRepository vocRows = mock(ChatVocRepository.class);
    private final ApprovalRequestService approvals = mock(ApprovalRequestService.class);
    private ToolCallGate gate = ToolCallGate.ALLOW_ALL;
    private ChatVocService vocService;
    private McpServerStreamStore streams;
    private McpSessionStore sessions;
    private McpSession session;
    /** chat 의 Orchestrator(첫 호출자 token)의 연결은 데이터 표면에 선다 — 그 밖의 연결은 문 하나다. */
    private McpSession firstPartySession;
    private AuditLogService auditLog;
    private GuardrailService guardrail;
    private SettingService settings;
    private ToolPolicyService policy;

    @BeforeEach
    void setUp() {
        auditLog = mock(AuditLogService.class);
        doAnswer(i -> audit.add(new AuditLine(i.getArgument(0), i.getArgument(1), i.getArgument(3), i.getArgument(4))))
                .when(auditLog).recordAs(any(), anyString(), any(), anyBoolean(), any(), any());
        settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE_ID);
        GuardrailPolicyService guardrailPolicy = mock(GuardrailPolicyService.class);
        when(guardrailPolicy.current(any())).thenReturn(new Document(Mode.MONITOR, Map.of()));
        guardrail = new GuardrailService(guardrailPolicy, new GuardrailScope(settings, null),
                mock(GuardrailEventRepository.class), auditLog, JsonMappers.DEFAULT);
        policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn((user, tool) -> gate.check(user, tool));

        ChatVoc own = voc(OWN_VOC, USER);
        when(vocRows.findById(OWN_VOC)).thenReturn(Optional.of(own));
        when(vocRows.findById(OTHERS_VOC)).thenReturn(Optional.of(voc(OTHERS_VOC, OTHER)));
        when(vocRows.findByUserIdOrderByRegisteredAtDesc(eq(USER), any(Pageable.class)))
                .thenAnswer(i -> new PageImpl<>(List.of(own), i.getArgument(1), 1));
        when(vocRows.countAnswerUnread(USER, Boolean.TRUE)).thenReturn(1L);
        ChatTextStoreService texts = mock(ChatTextStoreService.class);
        when(texts.readBatch(any(), any(), eq("content"))).thenReturn(Map.of(String.valueOf(OWN_VOC), "The total is off"));
        when(texts.read(any(), eq(String.valueOf(OWN_VOC)), eq("content"))).thenReturn("The total is off");
        UniverseService universes = mock(UniverseService.class);
        when(universes.namesOf(any())).thenReturn(Map.of(UNIVERSE_ID, "sales"));
        when(universes.nameOf(UNIVERSE_ID)).thenReturn("sales");
        vocService = new ChatVocService(vocRows, mock(WorkflowRepository.class), mock(TurnAccess.class), texts, settings,
                universes, mock(IssueService.class), mock(ApplicationEventPublisher.class));

        when(approvals.mine(anyString(), anyInt(), anyInt()))
                .thenAnswer(i -> new ApprovalRequestPage(List.of(), 0, i.getArgument(1), i.getArgument(2)));
        when(approvals.decidable(anyString(), anyInt(), anyInt()))
                .thenAnswer(i -> new ApprovalRequestPage(List.of(), 0, i.getArgument(1), i.getArgument(2)));

        for (ChatSurface row : List.of(ChatSurface.MY_VOC_LIST, ChatSurface.MY_RELEASE_REQUEST,
                ChatSurface.RELEASE_DECISION)) {
            floor.put(row.key(), true);
        }

        streams = new McpServerStreamStore(false, 60_000L, 3_600_000L, 0L);
        sessions = new McpSessionStore(streams, 3600L);
        session = sessions.create(McpSurface.ONE, USER, UNIVERSE_ID, true);
        firstPartySession = sessions.create(McpSurface.DATA, USER, UNIVERSE_ID, true);
        UserFixtures.setAuthentication(UserFixtures.createUser(USER));
    }

    @AfterEach
    void tearDown() {
        streams.shutdown();
        SecurityContextHolder.clearContext();
    }

    private static ChatVoc voc(long id, String reporter) {
        ChatVoc voc = ChatVoc.builder().userId(reporter).universeId(UNIVERSE_ID).workflowId("wf-" + id)
                .sessionId("sess-" + id).registeredAt(LocalDateTime.of(2026, 12, 1, 9, 30)).build();
        ReflectionTestUtils.setField(voc, "vocId", id);
        return voc;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    /** {@code chatPart} false is a deployment with the chat part off: no VOC service and no chat floor. */
    private List<McpScreenTool> tools(boolean chatPart) {
        ObjectProvider<ChatVocService> vocs = provider(chatPart ? vocService : null);
        ChatUiPolicyService uiPolicy = mock(ChatUiPolicyService.class);
        when(uiPolicy.policyFor(eq(USER), any())).thenAnswer(i -> Map.copyOf(floor));
        ObjectProvider<ChatUiPolicyService> floors = provider(chatPart ? uiPolicy : null);
        return List.of(new McpMyRecordTools.ListVocsTool(vocs, floors, SPRING),
                new McpMyRecordTools.GetVocTool(vocs, floors, SPRING),
                new McpMyRecordTools.ListReleaseRequestsTool(approvals, mock(ApprovalCapabilityService.class), floors,
                        SPRING),
                new McpMyRecordTools.GetReleaseRequestTool(approvals, floors, SPRING),
                new McpMyRecordTools.ListDecidableTool(approvals, floors, SPRING),
                new McpMyRecordTools.MarkVocSeenTool(vocs, floors),
                new McpMyRecordTools.ReplyVocTool(vocs, floors),
                new McpMyRecordTools.WithdrawVocTool(vocs, floors));
    }

    private McpServerController controller(List<McpScreenTool> screenTools) {
        McpDataPlaneService plane = mock(McpDataPlaneService.class);
        ObjectNode listed = JsonMappers.DEFAULT.createObjectNode();
        listed.putArray("tools").addObject().put("name", "ExecuteSql");
        when(plane.listTools(any(), anyString())).thenReturn(listed);
        when(plane.knows(anyString())).thenAnswer(i -> "ExecuteSql".equals(i.getArgument(0)));
        JsonNode none = JsonMappers.DEFAULT.createObjectNode().set("tools", JsonMappers.DEFAULT.createArrayNode());
        McpDataEndpointToolService endpoints = mock(McpDataEndpointToolService.class);
        when(endpoints.listTools(anyString())).thenReturn(none);
        McpNotificationToolService notifications = mock(McpNotificationToolService.class);
        when(notifications.listTools(anyString())).thenReturn(none);
        McpVocToolService vocs = mock(McpVocToolService.class);
        when(vocs.listTools(anyString())).thenReturn(none);
        McpDataToolRouter router = new McpDataToolRouter(plane, endpoints, notifications, vocs, guardrail, auditLog,
                settings);
        router.setScreenTools(screenTools == null ? null : new McpScreenToolService(screenTools, policy, auditLog));
        return McpServerControllerBuilder.controller().sessionStore(sessions).streamStore(streams).dataTools(router)
                .build();
    }

    private McpServerController withTools() {
        return controller(tools(true));
    }

    private JsonNode rpc(McpServerController controller, boolean firstParty, String method, String tool,
                         Map<String, Object> arguments) {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", method);
        ObjectNode params = body.putObject("params");
        if (tool != null) {
            params.put("name", tool).set("arguments", JsonMappers.DEFAULT.valueToTree(arguments));
        }
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
        request.addHeader(McpServer.SESSION_HEADER, (firstParty ? firstPartySession : session).getSessionId());
        if (firstParty) {
            request.setAttribute(McpOAuthAuthenticationStrategy.ATTR_FIRST_PARTY, Boolean.TRUE);
        }
        return (JsonNode) controller.door(body, request).getBody();
    }

    private List<String> listedNames(McpServerController controller) {
        List<String> names = new ArrayList<>();
        rpc(controller, false, "tools/list", null, Map.of()).path("result").path("tools")
                .forEach(tool -> names.add(tool.path("name").asText()));
        return names;
    }

    private JsonNode call(McpServerController controller, String tool, Map<String, Object> arguments) {
        return rpc(controller, false, "tools/call", tool, arguments).path("result");
    }

    private static JsonNode data(JsonNode result) {
        assertThat(result.path("isError").asBoolean()).as(result.toString()).isFalse();
        try {
            JsonNode envelope = JsonMappers.DEFAULT.readTree(result.path("content").path(0).path("text").asText());
            assertThat(envelope.path("success").asBoolean()).isTrue();
            return envelope.path("data");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String refusal(JsonNode result) {
        assertThat(result.path("isError").asBoolean()).as(result.toString()).isTrue();
        return result.path("content").path(0).path("text").asText();
    }

    @Test
    void theyStandAfterTheOthers_forTheModelAndTheApp_withNoArgumentNamingAPerson() {
        JsonNode tools = rpc(withTools(), false, "tools/list", null, Map.of()).path("result").path("tools");

        List<String> names = new ArrayList<>();
        tools.forEach(tool -> names.add(tool.path("name").asText()));
        assertThat(names.subList(0, 1)).containsExactly("ExecuteSql");
        assertThat(names.subList(1, names.size())).containsExactlyElementsOf(EIGHT);
        for (JsonNode tool : tools) {
            if (EIGHT.contains(tool.path("name").asText())) {
                assertThat(tool.path("_meta").path("ui").path("visibility").toString()).as(tool.path("name").asText())
                        .isEqualTo("[\"model\",\"app\"]");
                assertThat(tool.path("inputSchema").path("additionalProperties").asBoolean(true)).isFalse();
            }
        }
        JsonNode listVocs = tools.get(1).path("inputSchema");
        assertThat(listVocs.path("properties").fieldNames()).toIterable().containsExactly("page", "size");
        assertThat(listVocs.path("properties").path("size").path("maximum").asInt()).isEqualTo(50);
        assertThat(listVocs.path("properties").path("size").path("default").asInt()).isEqualTo(20);
        JsonNode getVoc = tools.get(2).path("inputSchema");
        assertThat(getVoc.path("properties").fieldNames()).toIterable().containsExactly("id");
        assertThat(getVoc.path("required").toString()).isEqualTo("[\"id\"]");
    }

    @Test
    void theSurfaceAnswersEveryClientAlike() {
        McpServerController on = withTools();
        assertThat(rpc(on, true, "tools/list", null, Map.of()).toString())
                .isEqualTo(rpc(on, false, "tools/list", null, Map.of()).toString());
    }

    @Test
    void listMyVocsIsTheReportersOwnPageAndAwaitingCount_asTheChatRequestGivesThem() {
        JsonNode data = data(call(withTools(), "ListMyVocs", Map.of("page", 0, "size", 20)));

        ChatVocReporterController rest = new ChatVocReporterController(vocService);
        var page = rest.myVocs(0, 20).getBody().getData();
        Object awaiting = rest.countAwaiting().getBody().getData().get("count");
        // 글로 견준다 — 글에서 다시 읽은 수는 int 마디라 record 의 long 마디와 같은 값이어도 다르다.
        assertThat(data.path("content").toString()).isEqualTo(SPRING.valueToTree(page.content()).toString());
        assertThat(data.path("totalElements").asLong()).isEqualTo(page.total());
        assertThat(data.path("awaitingCount").asLong()).isEqualTo(((Number) awaiting).longValue()).isEqualTo(1L);
        assertThat(data.path("content").path(0).path("id").asLong()).isEqualTo(OWN_VOC);
        assertThat(data.path("content").path(0).path("registeredAt").asText()).isEqualTo("2026-12-01T09:30:00");
        assertThat(audit).containsExactly(new AuditLine(USER, "tool.ListMyVocs", true, null));
    }

    @Test
    void getMyVocIsTheChatRequestsDetail_andAnotherPersonsVocIsRefusedAsThatRequestRefusesIt() {
        McpServerController on = withTools();

        JsonNode own = data(call(on, "GetMyVoc", Map.of("id", OWN_VOC)));
        assertThat(own.toString()).isEqualTo(SPRING.valueToTree(
                new ChatVocReporterController(vocService).myVoc(OWN_VOC).getBody().getData()).toString());
        assertThat(own.path("content").asText()).isEqualTo("The total is off");

        String refused = refusal(call(on, "GetMyVoc", Map.of("id", OTHERS_VOC)));
        assertThatThrownBy(() -> new ChatVocReporterController(vocService).myVoc(OTHERS_VOC))
                .isInstanceOf(BusinessException.class).hasMessage(refused);
        assertThat(refused).isEqualTo(ExceptionMessage.NOT_AUTHORIZED.getMessage());
        assertThat(audit).containsExactly(new AuditLine(USER, "tool.GetMyVoc", true, null),
                new AuditLine(USER, "tool.GetMyVoc", false, refused));
    }

    @Test
    void theReleaseReadsAreForTheTokensPerson() {
        McpServerController on = withTools();

        data(call(on, "ListMyReleaseRequests", Map.of()));
        data(call(on, "ListDecidableReleaseRequests", Map.of("page", 1, "size", 5)));

        verify(approvals).mine(USER, 0, 20);
        verify(approvals).decidable(USER, 1, 5);
    }

    @Test
    void noArgumentCanNameAnotherPerson_andAnUndeclaredOneIsRefusedBeforeAnythingIsRead() {
        McpServerController on = withTools();

        for (String argument : List.of("userId", "user", "requester", "decider")) {
            assertThat(refusal(call(on, "ListMyVocs", Map.of(argument, OTHER)))).contains("'" + argument + "' is not an argument");
            assertThat(refusal(call(on, "GetMyReleaseRequest", Map.of("id", 1, argument, OTHER))))
                    .contains("'" + argument + "' is not an argument");
        }
        assertThat(mockingDetails(vocRows).getInvocations()).isEmpty();
        assertThat(mockingDetails(approvals).getInvocations()).isEmpty();
    }

    @Test
    void aPageOrSizeOutOfRange_orAnIdThatIsNotAPositiveInteger_isRefused() {
        McpServerController on = withTools();

        assertThat(refusal(call(on, "ListMyVocs", Map.of("size", 51)))).contains("'size' must be from 1 to 50");
        assertThat(refusal(call(on, "ListMyReleaseRequests", Map.of("size", 0)))).contains("'size' must be from 1 to 50");
        assertThat(refusal(call(on, "ListDecidableReleaseRequests", Map.of("page", -1)))).contains("'page' must be 0 or more");
        assertThat(refusal(call(on, "GetMyVoc", Map.of("id", 0)))).contains("'id' is required");
        assertThat(refusal(call(on, "GetMyReleaseRequest", Map.of()))).contains("'id' is required");
        assertThat(audit).extracting(AuditLine::allowed).containsOnly(false).hasSize(5);
    }

    @Test
    void aToolPolicyThatHidesOrBlocksOne_leavesItOutOfTheListAndRefusesTheCall() {
        gate = (user, tool) -> "ListMyVocs".equals(tool)
                ? ToolCallGate.Decision.deny("not for you", "Tool Policy: role") : ToolCallGate.Decision.ALLOW;
        McpServerController on = withTools();

        assertThat(listedNames(on)).doesNotContain("ListMyVocs").contains("GetMyVoc");
        assertThat(refusal(call(on, "ListMyVocs", Map.of()))).isEqualTo("not for you");
        assertThat(audit).containsExactly(new AuditLine(USER, "tool.ListMyVocs", false, "Tool Policy: role"));
    }

    @Test
    void aChatFloorThatClosesARow_hidesThatRowsToolsAndRefusesThem_andLeavesTheOthers() {
        floor.put(ChatSurface.MY_VOC_LIST.key(), false);
        floor.put(ChatSurface.RELEASE_DECISION.key(), false);
        McpServerController on = withTools();

        assertThat(listedNames(on)).containsExactly("ExecuteSql", "ListMyReleaseRequests", "GetMyReleaseRequest");
        assertThat(refusal(call(on, "ListMyVocs", Map.of()))).contains("not available to this person");
        assertThat(refusal(call(on, "ListDecidableReleaseRequests", Map.of()))).contains("not available to this person");
        assertThat(mockingDetails(vocRows).getInvocations()).isEmpty();
        assertThat(audit).containsExactly(
                new AuditLine(USER, "tool.ListMyVocs", false, "not open to this person"),
                new AuditLine(USER, "tool.ListDecidableReleaseRequests", false, "not open to this person"));
    }

    @Test
    void withTheChatPartOff_noneOfThemIsListed_andACallIsRefused() {
        McpServerController on = controller(tools(false));

        assertThat(listedNames(on)).containsExactly("ExecuteSql");
        for (String name : EIGHT) {
            assertThat(refusal(call(on, name, Map.of()))).as(name).contains("not available to this person");
        }
        assertThat(mockingDetails(approvals).getInvocations()).isEmpty();
    }

    @Test
    void aCallWhoseSignedInPersonIsNotTheCallsPerson_readsNothing() {
        McpScreenTool listVocs = tools(true).get(0);
        UserFixtures.setAuthentication(UserFixtures.createUser(OTHER));

        assertThatThrownBy(() -> listVocs.call(USER, Map.of())).isInstanceOf(BusinessException.class)
                .hasMessageContaining("nothing was read");
        assertThat(mockingDetails(vocRows).getInvocations()).isEmpty();
    }
}
