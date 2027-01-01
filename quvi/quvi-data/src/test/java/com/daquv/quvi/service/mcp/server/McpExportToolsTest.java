package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.McpServerController;
import com.daquv.quvi.controller.McpServerControllerBuilder;
import com.daquv.quvi.dto.dbbrowse.SqlExportRequest;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeOption;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposePolicy;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeTiming;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.repository.GuardrailEventRepository;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Document;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Mode;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.nl2sql.Nl2sqlRowsFileService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — the export screen tools hand a file out the MCP way: the call runs nothing and returns a
 * {@code resource_link}; the file is made only when that resource is read with {@code resources/read} on the same data
 * surface, by the same person, before it expires — as that person, through the same computation quvi-data's own downloads
 * use. Anyone else's token, a forged or expired address, a Tool Policy closed since, or a file larger than one read
 * carries gets no file. Each call and each read is one Audit Log line with the person as actor. Where the Universe counts
 * outputs as inquiries, the purpose given on an answer item's call is what the read is judged under.
 *
 * <p>The controller, router, screen tool service, the three tools, the signed addresses and the reader are real; the
 * downloads they reach (DbBrowseService, Nl2sqlRowsFileService) are faked at their entrance.
 *
 * Rule: MSF-SC9
 * Rule: IP-I4
 * Rule: IP-I9
 */
class McpExportToolsTest {

    private static final String USER = "user1";
    private static final String OTHER = "user2";
    private static final Long UNIVERSE_ID = 7L;
    private static final Long BINDING = 21L;
    private static final byte[] FILE = "﻿region,sales\nEast,1\n".getBytes(StandardCharsets.UTF_8);

    private record AuditLine(String actor, String action, boolean allowed, String reason, String summary) {
    }

    private final List<AuditLine> audit = new ArrayList<>();
    private final DbBrowseService browse = mock(DbBrowseService.class);
    private final Nl2sqlRowsFileService rowsFiles = mock(Nl2sqlRowsFileService.class);
    private ToolCallGate gate = ToolCallGate.ALLOW_ALL;
    private byte[] served = FILE;
    private InquiryPurposePolicy purposes = InquiryPurposePolicy.off();
    private RequestAttributes readUnder;
    private McpServerStreamStore streams;
    private McpSessionStore sessions;
    private McpServerController withScreenTools;

    @BeforeEach
    void setUp() {
        AuditLogService auditLog = mock(AuditLogService.class);
        doAnswer(i -> audit.add(new AuditLine(i.getArgument(0), i.getArgument(1), i.getArgument(3), i.getArgument(4),
                i.getArgument(5)))).when(auditLog).recordAs(any(), anyString(), any(), anyBoolean(), any(), any());
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE_ID);
        GuardrailPolicyService guardrailPolicy = mock(GuardrailPolicyService.class);
        when(guardrailPolicy.current(any())).thenReturn(new Document(Mode.MONITOR, Map.of()));
        GuardrailService guardrail = new GuardrailService(guardrailPolicy, new GuardrailScope(settings, null),
                mock(GuardrailEventRepository.class), auditLog, JsonMappers.DEFAULT);
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn((user, tool) -> gate.check(user, tool));

        StatementSourcePlanner planner = mock(StatementSourcePlanner.class);
        when(planner.deriveBinding(anyString(), anyString(), any())).thenReturn(BINDING);
        when(browse.exportQuery(anyString(), any())).thenAnswer(i -> export("sql_result_first100000.csv"));
        when(browse.export(anyString(), any())).thenAnswer(i -> export("orders.xlsx"));
        when(rowsFiles.openableAsViewer(eq("wf-1"), anyInt())).thenReturn(true);
        when(rowsFiles.fileAsViewer(anyString(), anyInt(), anyString())).thenAnswer(i -> {
            readUnder = RequestAttributeContext.current();
            return new Nl2sqlRowsFileService.RowsFile(new MediaType("text", "csv", StandardCharsets.UTF_8),
                    "wf-1-0.csv", out -> out.write(served));
        });
        InquiryPurposeGate purposeGate = mock(InquiryPurposeGate.class);
        when(purposeGate.policyForUser(anyString())).thenAnswer(i -> purposes);
        McpScreenTables screenTables = new ScreenTablesFixture().person(USER, UNIVERSE_ID).person(OTHER, UNIVERSE_ID)
                .table(UNIVERSE_ID, new ScreenTablesFixture.Table("Orders", BINDING, "public", "t_orders",
                        Map.of("Region", "region_cd")))
                .build();
        McpStatelessHandles handles = new McpStatelessHandles(
                new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null));
        List<McpExportTools.FileTool> tools = List.of(new McpExportTools.QueryTool(browse, planner, settings, handles),
                new McpExportTools.AnswerItemTool(rowsFiles, handles, purposeGate));
        McpScreenToolService screenTools = new McpScreenToolService(List.copyOf(tools), policy, auditLog);
        McpExportFiles files = new McpExportFiles(List.copyOf(tools), handles, policy, auditLog);

        streams = new McpServerStreamStore(false, 60_000L, 3_600_000L, 0L);
        sessions = new McpSessionStore(streams, 3600L);
        McpCustomContext customContext = mock(McpCustomContext.class);
        when(customContext.resolve(any(), any(), any())).thenReturn(new McpCustomContext.Resolved("", List.of()));
        withScreenTools = controller(guardrail, auditLog, settings, screenTools, files, customContext);
        signIn(USER);
    }

    @AfterEach
    void tearDown() {
        streams.shutdown();
        SecurityContextHolder.clearContext();
    }

    private DbBrowseService.Export export(String name) {
        return new DbBrowseService.Export(name, name.endsWith(".xlsx") ? McpExportTools.XLSX_MIME : "text/csv; charset=UTF-8",
                out -> out.write(served));
    }

    private static void signIn(String userId) {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createUser(userId), Set.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private McpServerController controller(GuardrailService guardrail, AuditLogService auditLog, SettingService settings,
                                           McpScreenToolService screenTools, McpExportFiles files,
                                           McpCustomContext customContext) {
        McpDataPlaneService plane = mock(McpDataPlaneService.class);
        ObjectNode listed = JsonMappers.DEFAULT.createObjectNode();
        listed.putArray("tools");
        when(plane.listTools(any(), anyString())).thenReturn(listed);
        JsonNode none = JsonMappers.DEFAULT.createObjectNode().set("tools", JsonMappers.DEFAULT.createArrayNode());
        McpDataEndpointToolService endpoints = mock(McpDataEndpointToolService.class);
        when(endpoints.listTools(anyString())).thenReturn(none);
        McpNotificationToolService notifications = mock(McpNotificationToolService.class);
        when(notifications.listTools(anyString())).thenReturn(none);
        McpVocToolService vocs = mock(McpVocToolService.class);
        when(vocs.listTools(anyString())).thenReturn(none);
        McpDataToolRouter router = new McpDataToolRouter(plane, endpoints, notifications, vocs, guardrail, auditLog,
                settings);
        router.setScreenTools(screenTools);
        return McpServerControllerBuilder.controller().sessionStore(sessions).streamStore(streams).dataTools(router)
                .customContext(customContext).auditLogService(auditLog).exportFiles(files).build();
    }

    private JsonNode rpc(McpServerController controller, String method, ObjectNode params) {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", method);
        body.set("params", params);
        String userId = AuthContext.getCurrentUserIdOrNull();
        McpSession session = sessions.create(McpSurface.ONE, userId, UNIVERSE_ID, true);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
        request.addHeader(McpServer.SESSION_HEADER, session.getSessionId());
        return (JsonNode) controller.door(body, request).getBody();
    }

    private JsonNode call(McpServerController controller, String tool, Map<String, Object> arguments) {
        ObjectNode params = JsonMappers.DEFAULT.createObjectNode().put("name", tool);
        params.set("arguments", JsonMappers.DEFAULT.valueToTree(arguments));
        return rpc(controller, "tools/call", params);
    }

    private JsonNode read(McpServerController controller, String uri) {
        return rpc(controller, "resources/read", JsonMappers.DEFAULT.createObjectNode().put("uri", uri));
    }

    private String linkOf(JsonNode answer) {
        JsonNode content = answer.path("result").path("content").path(0);
        assertThat(content.path("type").asText()).isEqualTo("resource_link");
        return content.path("uri").asText();
    }

    @Test
    void theCallHandsOutAResourceLinkAndRunsNothing_theReadRunsTheExportAsThePerson() {
        JsonNode tools = rpc(withScreenTools, "tools/list", JsonMappers.DEFAULT.createObjectNode()).path("result")
                .path("tools");
        assertThat(tools.findValuesAsText("name")).containsExactly("ExportQuery", "ExportAnswerItem");
        tools.forEach(t -> assertThat(t.path("_meta").path("ui").path("visibility").toString()).isEqualTo("[\"app\"]"));

        JsonNode answer = call(withScreenTools, "ExportQuery", Map.of("sql", "SELECT region FROM Orders"));

        String uri = linkOf(answer);
        assertThat(uri).startsWith("quvi-file://export/");
        assertThat(answer.path("result").path("content").path(0).path("name").asText()).isEqualTo("sql_result.csv");
        assertThat(answer.path("result").path("content").path(0).path("mimeType").asText()).isEqualTo("text/csv");
        assertThat(answer.path("result").path("structuredContent").path("data").path("uri").asText()).isEqualTo(uri);
        verify(browse, never()).exportQuery(anyString(), any());

        JsonNode file = read(withScreenTools, uri).path("result").path("contents").path(0);

        assertThat(Base64.getDecoder().decode(file.path("blob").asText())).isEqualTo(FILE);
        assertThat(file.path("uri").asText()).isEqualTo(uri);
        assertThat(file.path("mimeType").asText()).startsWith("text/csv");
        assertThat(file.path("_meta").path(McpExportFiles.META_FILE_NAME).asText())
                .as("the row cap's mark stays in the name").isEqualTo("sql_result_first100000.csv");
        ArgumentCaptor<SqlExportRequest> asked = ArgumentCaptor.forClass(SqlExportRequest.class);
        verify(browse).exportQuery(eq(USER), asked.capture());
        assertThat(asked.getValue()).isEqualTo(new SqlExportRequest(BINDING, "SELECT region FROM Orders", "csv"));
        assertThat(audit).extracting(AuditLine::actor, AuditLine::action, AuditLine::allowed).containsExactly(
                tuple(USER, "tool.ExportQuery", true),
                tuple(USER, "tool.ExportQuery", true));
        assertThat(audit.get(1).summary()).startsWith("stage=read format=csv");
    }

    @Test
    void aResourceMadeForOnePersonIsNotReadWithAnothersToken() {
        String uri = linkOf(call(withScreenTools, "ExportQuery", Map.of("sql", "SELECT 1")));
        audit.clear();

        signIn(OTHER);
        JsonNode answer = read(withScreenTools, uri);

        assertThat(answer.path("error").path("code").asInt()).isEqualTo(McpServer.ERR_RESOURCE_NOT_FOUND);
        verify(browse, never()).exportQuery(anyString(), any());
        assertThat(audit).extracting(AuditLine::actor, AuditLine::allowed)
                .containsExactly(tuple(OTHER, false));
    }

    @Test
    void aForgedAddressIsNoResource() {
        String uri = linkOf(call(withScreenTools, "ExportQuery", Map.of("sql", "SELECT 1")));
        String forged = uri.substring(0, uri.length() - 2) + (uri.endsWith("AA") ? "BB" : "AA");

        assertThat(read(withScreenTools, forged).path("error").path("code").asInt())
                .isEqualTo(McpServer.ERR_RESOURCE_NOT_FOUND);
        verify(browse, never()).exportQuery(anyString(), any());
    }

    @Test
    void aToolPolicyClosedAfterTheCallGivesNoFile() {
        String uri = linkOf(call(withScreenTools, "ExportQuery", Map.of("sql", "SELECT 1")));
        gate = (user, tool) -> ToolCallGate.Decision.deny("not for you", "Tool Policy: role");

        JsonNode answer = read(withScreenTools, uri);

        assertThat(answer.path("error").path("message").asText()).isEqualTo("not for you");
        verify(browse, never()).exportQuery(anyString(), any());
        assertThat(audit.get(audit.size() - 1)).isEqualTo(new AuditLine(USER, "tool.ExportQuery", false,
                "Tool Policy: role", "stage=read format=csv"));
    }

    @Test
    void aRefusalOfTheDownloadIsTheSentenceItGives_andIsAudited() {
        String uri = linkOf(call(withScreenTools, "ExportAnswerItem", Map.of("workflowId", "wf-1", "index", 0)));
        when(rowsFiles.fileAsViewer(anyString(), anyInt(), anyString())).thenThrow(new BusinessException(
                ExceptionMessage.INQUIRY_PURPOSE_REQUIRED, "이 Universe 는 조회 목적을 고른 뒤에 질문할 수 있습니다."));

        JsonNode answer = read(withScreenTools, uri);

        assertThat(answer.path("error").path("message").asText()).contains("조회 목적");
        assertThat(audit.get(audit.size() - 1).allowed()).isFalse();
    }

    @Test
    void aFileLargerThanOneReadCarriesIsRefused_notCut() {
        served = new byte[McpExportFiles.MAX_FILE_BYTES + 1];
        String uri = linkOf(call(withScreenTools, "ExportQuery", Map.of("sql", "SELECT 1")));

        JsonNode answer = read(withScreenTools, uri);

        assertThat(answer.path("result").isMissingNode()).isTrue();
        assertThat(answer.path("error").path("message").asText()).contains("larger than 20 MB");
    }

    @Test
    void anAnswerItemIsTheItemsDownloadLinksFile_andOneThePersonCannotOpenGetsNoAddress() {
        JsonNode closed = call(withScreenTools, "ExportAnswerItem", Map.of("workflowId", "wf-other", "index", 0));
        assertThat(closed.path("result").path("isError").asBoolean()).isTrue();

        String uri = linkOf(call(withScreenTools, "ExportAnswerItem",
                Map.of("workflowId", "wf-1", "index", 0, "format", "xlsx")));
        read(withScreenTools, uri);

        verify(rowsFiles).fileAsViewer("wf-1", 0, Nl2sqlRowsFileService.XLSX);
    }

    private static InquiryPurposePolicy takingPurposes(boolean countOutputs) {
        return new InquiryPurposePolicy(true, true, "why",
                List.of(new InquiryPurposeOption("MARKETING", "Marketing", InquiryPurposeOption.Reason.REQUIRED)),
                InquiryPurposeTiming.AT_EACH_INQUIRY, countOutputs);
    }

    private JsonNode purposeArgumentOf(String tool) {
        for (JsonNode t : rpc(withScreenTools, "tools/list", JsonMappers.DEFAULT.createObjectNode()).path("result")
                .path("tools")) {
            if (tool.equals(t.path("name").asText())) {
                return t.path("inputSchema").path("properties").path("inquiryPurpose");
            }
        }
        throw new AssertionError(tool + " is not listed");
    }

    @Test
    void whereOutputsAreInquiries_thePurposeGivenOnTheCallIsWhatTheReadIsJudgedUnder() {
        purposes = takingPurposes(true);
        assertThat(purposeArgumentOf("ExportAnswerItem").path("properties").path("code").path("enum"))
                .extracting(JsonNode::asText).containsExactly("MARKETING");
        assertThat(purposeArgumentOf("ExportQuery").isMissingNode()).as("the editor's file is not counted").isTrue();

        read(withScreenTools, linkOf(call(withScreenTools, "ExportAnswerItem", Map.of("workflowId", "wf-1", "index", 0,
                "inquiryPurpose", Map.of("code", "MARKETING", "reason", "campaign")))));

        assertThat(readUnder.values("why")).containsExactly("MARKETING");
        assertThat(readUnder.values("whyReason")).containsExactly("campaign");
        assertThat(RequestAttributeContext.current().has("why")).as("for that read only").isFalse();

        read(withScreenTools, linkOf(call(withScreenTools, "ExportAnswerItem", Map.of("workflowId", "wf-1", "index", 0))));
        assertThat(readUnder.has("why")).isFalse();
    }

    @Test
    void whereOutputsAreNotInquiries_theArgumentIsNotDeclaredAndOneSentIsIgnored() {
        purposes = takingPurposes(false);
        assertThat(purposeArgumentOf("ExportAnswerItem").isMissingNode()).isTrue();

        read(withScreenTools, linkOf(call(withScreenTools, "ExportAnswerItem", Map.of("workflowId", "wf-1", "index", 0,
                "inquiryPurpose", Map.of("code", "MARKETING")))));

        assertThat(readUnder.has("why")).isFalse();
    }

    @Test
    void aFormatThatIsNeitherCsvNorXlsxIsRefused() {
        JsonNode badFormat = call(withScreenTools, "ExportQuery", Map.of("sql", "SELECT 1", "format", "pdf"));
        assertThat(badFormat.path("result").path("isError").asBoolean()).isTrue();
    }
}
