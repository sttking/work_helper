package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.dto.nl2sql.Nl2sqlSqlItem;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.download.DownloadLinkSigner;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.QuFeedThreadService;
import com.daquv.quvi.service.issue.QuFeedSent;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRowsService;
import com.daquv.quvi.service.notification.NotificationContent;
import com.daquv.quvi.service.notification.NotificationDownloadLinks;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.notification.NotificationOutcome;
import com.daquv.quvi.service.notification.NotificationResponseLink;
import com.daquv.quvi.service.notification.NotificationSettings;
import com.daquv.quvi.service.report.AgentReportService;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — SendNotification 은 호출자의 Universe 에 이름 붙은 받는 곳만 고를 수 있고, 호출자 자신의 비지 않은 표를
 * 근거로 싣는다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>도구의 입력 스키마는 받는 곳을 그 Universe 의 이름 {@code enum} 으로만 받는다 — 주소를 넣을 칸이 없다. 받는 곳이 없는
 *       Universe 의 사람에게는 도구가 보이지 않는다.</li>
 *   <li>이름 밖의 값(주소·없는 이름)이 하나라도 있으면 아무에게도 보내지 않고 오류로 답한다. 그 이름들만 근거 없이 문에
 *       넘겨 문이 "받는 곳이 없음" 거절을 최근 알림에 남기게 한다 — 받는 곳이 하나도 없는 Universe 도 같다.</li>
 *   <li>이름은 대소문자를 가리지 않고 받는 곳을 고르고, 문에는 저장된 표기로 넘긴다.</li>
 *   <li>행이 없는 표, 호출자 자신의 답이 아닌 표로는 아무에게도 보내지 않는다. 행이 없는 표는 받는 곳마다 빈 근거로 문에
 *       넘겨 문이 거절을 남기게 한다.</li>
 *   <li>제목과 글은 호출자가 쓴 대로 문에 넘어간다 — 근거 답이 가린 값만 그 가린 값으로 바뀐다. 받는 곳마다 따로 판정되고,
 *       보류는 오류가 아니다.</li>
 *   <li>근거 답이 무엇을 가렸는지 모르면 아무에게도 보내지 않는다 — 원본이 든 글이 나가지 않게. 가린 값이 너무 많아 치환할 수
 *       없는 답도 같다 — 제목·글이 쓴 것 대신 표지로 바뀌어 나가지 않게.</li>
 *   <li>문에 넘기는 알림의 행위자(통로의 발송 줄에 남는 것)는 이 호출의 행위자다 — Conversation Trigger 의 turn 이 부른 것이면
 *       Trigger 이고, Operator 의 신원으로 문을 불러도 Operator 가 아니다.</li>
 *   <li>응답 링크가 Conversation Trigger 를 싣는 것은 호출자가 그 Orchestrator Trigger 의 Operator 이고 그 Trigger 가 받는 곳을
 *       정해 두었을 때뿐이다 — 아니면 기록을 남길 수 없는 링크로 보낸다.</li>
 *   <li>보낸 Trigger 는 행위자가 Trigger 인 호출(그 Trigger 의 turn)에서만 받는다 — 사람이 부른 호출이 Trigger 를 실어도 링크는
 *       기록을 받지 않고 보낸 Trigger 를 밝히지 않으며, QuFeed Issue 도 Trigger 의 것으로 남지 않는다.</li>
 *   <li>chat 을 끈 배포는 응답 링크를 싣지 않는다 — 링크가 여는 화면이 없다.</li>
 *   <li>보냄으로 끝난 받는 곳마다 그 배달의 QuFeed Issue 를 부른 사람 이름으로 연다 — key 는 그 받는 곳의 응답 링크가 싣는 것과
 *       같아 응답이 같은 Issue 를 찾는다. 제목·글·근거 행이 보낸 그대로 따라가고, 보류된 받는 곳에는 열지 않는다. 근거 행은
 *       문이 실었다고 답한 행까지다 — 통로의 상한이 근거 표 최대 행보다 작아 덜 나갔으면 덜 남긴다.</li>
 *   <li>응답 링크는 알림에 실린 근거 표의 행 수를 싣는다 — 근거 표 최대 행에서 끊겼으면 그 상한, 아니면 표의 행 수다.</li>
 *   <li>소스가 앞 행만 주고 더 있다고 한 표는 받은 행이 상한 안이어도 근거가 일부라고 넘긴다.</li>
 *   <li>근거 답의 행 전부를 받는 링크는 모든 받는 곳에 실린다. agent 가 만든 파일의 링크는 파일을 받도록 켠 받는 곳에만 실리고,
 *       나머지는 파일 없이 나가며 결과에 {@code fileOmitted} 가 선다. 이름이나 내용이 없거나 상한을 넘는 파일이면 아무에게도
 *       보내지 않는다.</li>
 *   <li>agent 가 저장한 보고서의 링크는 모든 받는 곳의 메일에 실리고 알림은 보고서를 누구에게도 열지 않는다. 고를 수 없는
 *       보고서면 아무에게도 보내지 않는다.</li>
 * </ul>
 * <p>보내다 실패하면 거절(4xx·인자 오류)은 그 문장을, 그 밖은 원문 대신 일반 문장과 오류 ID 를 낸다. 실패라고 답한 호출은
 * 아무에게도 보내지 않았다 — 받는 곳마다의 내용은 첫 발송 전에 다 만든다.
 *
 * Rule: MSF-IN1, MSF-IN2, SS-I9, AU-I5, CR-I30
 */
class McpNotificationToolServiceTest {

    private static final String USER = "u1";
    private static final Long UNIVERSE = 7L;
    private static final String WF = "wf-1";
    private static final String SQL = "SELECT m, amt FROM t";

    private final List<String> sentTo = new ArrayList<>();
    private final List<String> askedGate = new ArrayList<>();
    private final List<NotificationContent> contents = new ArrayList<>();
    private final List<NotificationSettings.Recipient> recipients = new ArrayList<>();
    private McpDataEndpointSqlSource sqlSource;
    private Nl2sqlResultRowsService rowsService;
    private McpNotificationToolService service;
    private SettingService settings;
    private NotificationGate gate;
    private NotificationDownloadLinks downloadLinks;
    private final WorkflowTraceReader traceReader = mock(WorkflowTraceReader.class);
    private final NotificationResponseLink link =
            new NotificationResponseLink(new byte[32], Clock.systemUTC(), new PublicBaseUrl("https://quvi.example"));
    private final ToolPolicyService allowAll = mock(ToolPolicyService.class);
    private final QuFeedThreadService threads = mock(QuFeedThreadService.class);

    @BeforeEach
    void setUp() {
        when(allowAll.forSurface(McpSurface.DATA.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        sqlSource = mock(McpDataEndpointSqlSource.class);
        when(sqlSource.resolve(eq(USER), any())).thenReturn(new McpDataEndpointSqlSource.Resolved(SQL, WF, 0, null, false));
        rowsService = mock(Nl2sqlResultRowsService.class);
        rows(new Object[]{"2026-09", 1200L});
        settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);

        gate = mock(NotificationGate.class);
        when(gate.recipients(UNIVERSE)).thenReturn(recipients);
        when(gate.maxEvidenceRows(UNIVERSE)).thenReturn(50);
        when(gate.send(eq(UNIVERSE), eq(USER), anyString(), any())).thenAnswer(inv -> {
            String name = inv.getArgument(2);
            askedGate.add(name);
            contents.add(inv.getArgument(3));
            if (name.equals("영업팀")) {
                return new NotificationOutcome(NotificationOutcome.Status.HELD, NotificationOutcome.Reason.DUPLICATE, null,
                        name, 0, false, null, Map.of(NotificationOutcome.Reason.DUPLICATE, 2));
            }
            sentTo.add(name);
            return new NotificationOutcome(NotificationOutcome.Status.SENT, null, null, name, 1, false, null, Map.of());
        });
        downloadLinks = mock(NotificationDownloadLinks.class);
        when(downloadLinks.rows(WF, 0)).thenReturn(
                new NotificationContent.Downloads("https://q/rows.xlsx", "https://q/rows.csv", null, null));
        service = new McpNotificationToolService(sqlSource, rowsService, gate, settings, mock(AuditLogService.class),
                JsonMappers.DEFAULT, allowAll, link, downloadLinks, traceReader, threads, true);
    }

    private void recipient(String name) {
        NotificationSettings.Recipient r = new NotificationSettings.Recipient();
        r.setId("id-" + name);
        r.setName(name);
        recipients.add(r);
    }

    private void rows(Object[]... rows) {
        rows(false, rows);
    }

    private void rows(boolean hasMore, Object[]... rows) {
        Nl2sqlResultPageDto page = Nl2sqlResultPageDto.builder().workflowId(WF).index(0).rowCount(rows.length)
                .hasMore(hasMore)
                .columns(List.of(new Nl2sqlSqlItem.Column("m", "월", "VARCHAR", "VARCHAR"),
                        new Nl2sqlSqlItem.Column("amt", "금액", "NUMBER", "NUMBER")))
                .rows(List.of(rows)).build();
        when(rowsService.page(eq(WF), eq(0), eq(0), anyInt())).thenReturn(page);
    }

    private JsonNode call(Map<String, Object> extra) {
        Map<String, Object> args = new HashMap<>(Map.of("workflowId", WF, "index", 0, "subject", "9월 이상"));
        args.putAll(extra);
        return service.callTool(USER, "SendNotification", args, USER);
    }

    private static JsonNode body(JsonNode result) throws Exception {
        return JsonMappers.DEFAULT.readTree(result.path("content").path(0).path("text").asText());
    }

    @Test
    void theSchemaOffersOnlyTheNamesOfTheCallersUniverse() {
        assertThat(service.listTools(USER).path("tools")).isEmpty();

        recipient("재무팀");
        recipient("영업팀");
        JsonNode schema = service.listTools(USER).path("tools").get(0).path("inputSchema");

        JsonNode names = schema.path("properties").path("recipients").path("items").path("enum");
        assertThat(names).extracting(JsonNode::asText).containsExactly("재무팀", "영업팀");
        assertThat(schema.path("additionalProperties").asBoolean(true)).isFalse();
        List<String> fields = new ArrayList<>();
        schema.path("properties").fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("recipients", "workflowId", "index", "subject", "message");
    }

    @Test
    void theSendIsActedByWhatCalledTheToolNotByTheIdentityTheGateRunsAs() {
        recipient("재무팀");
        Map<String, Object> args = new HashMap<>(Map.of("workflowId", WF, "index", 0, "recipients", List.of("재무팀")));

        service.callTool(USER, "SendNotification", args, "other-actor");
        service.callTool(USER, "SendNotification", args, USER);

        assertThat(contents).extracting(NotificationContent::actor)
                .containsExactly("other-actor", USER);
    }

    /** Incident: 2026-11-16 a 4,833-character mail was cut at 4,000 without a word and lost its last block and link. */
    @Test
    void aLongTextIsCarriedWholeNotCut() {
        recipient("재무팀");

        JsonNode schema = service.listTools(USER).path("tools").get(0).path("inputSchema");
        assertThat(schema.path("properties").path("message").has("maxLength")).isFalse();
        assertThat(schema.path("properties").path("subject").has("maxLength")).isFalse();

        JsonNode sent = call(Map.of("recipients", List.of("재무팀"), "message", "가".repeat(20_000)));
        assertThat(sent.path("isError").asBoolean()).isFalse();
        assertThat(contents).singleElement().satisfies(c -> assertThat(c.text()).hasSize(20_000));
    }

    @Test
    void anAddressOrAnUnknownNameSendsNothingToAnyone() {
        recipient("재무팀");

        JsonNode byAddress = call(Map.of("recipients", List.of("재무팀", "x@evil.example")));
        JsonNode unknown = call(Map.of("recipients", List.of("영업팀")));
        JsonNode missing = call(Map.of());

        assertThat(byAddress.path("isError").asBoolean()).isTrue();
        assertThat(byAddress.path("content").path(0).path("text").asText()).contains("재무팀");
        assertThat(unknown.path("isError").asBoolean()).isTrue();
        assertThat(missing.path("isError").asBoolean()).isTrue();
        // 알려진 받는 곳은 문에 가지 않고, 모르는 이름만 근거 없이 문에 가서 "받는 곳이 없음" 거절로 남는다
        assertThat(askedGate).containsExactly("x@evil.example", "영업팀");
        assertThat(contents).allSatisfy(c -> assertThat(c.evidence()).isNull());
    }

    @Test
    void aNameDifferingOnlyInCasePicksTheRecipientAndGoesToTheGateAsStored() throws Exception {
        recipient("Ops");
        recipients.get(0).setFiles(true);
        when(downloadLinks.keepFile(eq(UNIVERSE), eq(USER), eq("report.xlsx"), any()))
                .thenReturn(new NotificationDownloadLinks.File("report.xlsx", "https://q/files/notified/t", "s-1"));

        JsonNode result = call(Map.of("recipients", List.of("ops", "OPS"), "file", file("report.xlsx", "x")));

        assertThat(result.path("isError").asBoolean()).isFalse();
        assertThat(askedGate).containsExactly("Ops");
        assertThat(contents.get(0).downloads().fileUrl()).isEqualTo("https://q/files/notified/t");
    }

    @Test
    void aUniverseWithoutRecipientsLeavesARefusalForEachName() {
        JsonNode result = call(Map.of("recipients", List.of("재무팀")));

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(askedGate).containsExactly("재무팀");
        assertThat(contents).allSatisfy(c -> assertThat(c.evidence()).isNull());
    }

    @Test
    void noRowsOrSomeoneElsesAnswerSendsNothing() {
        recipient("재무팀");
        recipient("영업팀");

        rows();
        assertThat(call(Map.of("recipients", List.of("재무팀", "영업팀"))).path("isError").asBoolean()).isTrue();
        assertThat(contents).hasSize(2).allSatisfy(c -> assertThat(c.evidence().rows()).isEmpty());

        contents.clear();
        rows(new Object[]{"2026-09", 1200L});
        when(sqlSource.resolve(eq(USER), any()))
                .thenReturn(McpDataEndpointSqlSource.Resolved.failed("'workflowId' is not an AskData answer of yours"));
        assertThat(call(Map.of("recipients", List.of("재무팀"))).path("isError").asBoolean()).isTrue();

        assertThat(contents).isEmpty();
    }

    @Test
    void eachRecipientIsJudgedOnItsOwnAndTheTextGoesAsWritten() throws Exception {
        recipient("재무팀");
        recipient("영업팀");

        JsonNode result = call(Map.of("recipients", List.of("재무팀", "영업팀"), "message", "A사 매출이 15% 떨어졌습니다."));

        assertThat(result.path("isError").asBoolean()).isFalse();
        JsonNode results = body(result).path("results");
        assertThat(results.get(0).path("status").asText()).isEqualTo("sent");
        assertThat(results.get(1).path("status").asText()).isEqualTo("held");
        assertThat(results.get(1).path("reason").asText()).isEqualTo("duplicate");
        assertThat(results.get(1).path("heldSinceLastSent").path("duplicate").asInt()).isEqualTo(2);
        assertThat(sentTo).containsExactly("재무팀");
        assertThat(contents).allSatisfy(c -> {
            assertThat(c.subject()).isEqualTo("9월 이상");
            assertThat(c.text()).isEqualTo("A사 매출이 15% 떨어졌습니다.");
            assertThat(c.evidence().sql()).isEqualTo(SQL);
            assertThat(c.evidence().columns()).containsExactly("월", "금액");
        });
    }

    @Test
    void aSentNotificationNamesNoSendingTrigger() {
        recipient("재무팀");
        call(Map.of("recipients", List.of("재무팀")));

        assertThat(contents).hasSize(1).allSatisfy(c -> {
            assertThat(claimsOf(c.response().url()).triggerId()).isNull();
            assertThat(claimsOf(c.response().url()).sentByTriggerId()).isNull();
        });
        ArgumentCaptor<QuFeedThreadService.QuFeedDelivery> deliveries = ArgumentCaptor.forClass(QuFeedThreadService.QuFeedDelivery.class);
        verify(threads).recordSentNotification(eq(UNIVERSE), eq(USER), deliveries.capture(), any(), any(), any());
        assertThat(deliveries.getValue().triggerId()).isNull();
    }

    @Test
    void theResponseLinkCarriesTheRowsTheNotificationHeld() {
        recipient("재무팀");
        rows(new Object[]{"2026-07", 1L}, new Object[]{"2026-08", 2L}, new Object[]{"2026-09", 3L});
        call(Map.of("recipients", List.of("재무팀")));
        when(gate.maxEvidenceRows(UNIVERSE)).thenReturn(2);
        call(Map.of("recipients", List.of("재무팀")));

        assertThat(contents).extracting(c -> claimsOf(c.response().url()).rows()).containsExactly(3, 2);
    }

    @Test
    void aTableItsSourceCutShortIsPartialEvenWhenItsRowsFit() {
        recipient("재무팀");
        rows(true, new Object[]{"2026-08", 1L}, new Object[]{"2026-09", 2L});

        call(Map.of("recipients", List.of("재무팀")));

        NotificationContent.Evidence evidence = contents.get(0).evidence();
        assertThat(evidence.rows()).hasSize(2);
        assertThat(evidence.rowCount()).isGreaterThan(evidence.rows().size());
    }

    @Test
    void aDeploymentWithChatOffSendsNoResponseLink() {
        recipient("재무팀");
        McpNotificationToolService chatOff = new McpNotificationToolService(sqlSource, rowsService, gate, settings,
                mock(AuditLogService.class), JsonMappers.DEFAULT, allowAll, link, downloadLinks,
                traceReader, threads, false);

        chatOff.callTool(USER, "SendNotification",
                new HashMap<>(Map.of("workflowId", WF, "index", 0, "subject", "9월 이상", "recipients", List.of("재무팀"))), USER);

        assertThat(contents).singleElement().satisfies(c -> assertThat(c.response()).isNull());
    }

    private NotificationResponseLink.Claims claimsOf(String url) {
        return link.verify(url.substring(url.indexOf("?t=") + 3)).orElseThrow();
    }

    @Test
    void theFileGoesOnlyToRecipientsThatTakeFiles_andTheRowsLinkToEveryone() throws Exception {
        recipient("재무팀");
        recipient("감사팀");
        recipients.get(0).setFiles(true);
        when(downloadLinks.keepFile(eq(UNIVERSE), eq(USER), eq("report.xlsx"), any()))
                .thenReturn(new NotificationDownloadLinks.File("report.xlsx", "https://q/files/notified/t", "s-1"));

        JsonNode result = body(call(Map.of("recipients", List.of("재무팀", "감사팀"), "file", file("report.xlsx", "x"))));

        assertThat(contents).hasSize(2);
        assertThat(contents.get(0).downloads().fileUrl()).isEqualTo("https://q/files/notified/t");
        assertThat(contents.get(1).downloads().fileUrl()).isNull();
        assertThat(contents).allSatisfy(c -> assertThat(c.downloads().rowsXlsx()).isEqualTo("https://q/rows.xlsx"));
        assertThat(result.path("results").get(0).has("fileOmitted")).isFalse();
        assertThat(result.path("results").get(1).path("fileOmitted").asBoolean()).isTrue();
    }

    private AgentReportService reports(AgentReportService.Shareable shareable) {
        AgentReportService reports = mock(AgentReportService.class);
        when(reports.requireShareable(eq(USER), eq(UNIVERSE), eq(55L))).thenReturn(shareable);
        service.setAgentReportService(reports);
        return reports;
    }

    private static AgentReportService.Shareable report() {
        return new AgentReportService.Shareable(55L, "주간 보고", "https://q/report/55");
    }

    @Test
    void theReportLinkGoesInTheMailToEveryRecipientAndSharesNothing() throws Exception {
        recipient("재무팀");
        recipient("감사팀");
        reports(report());

        JsonNode result = body(call(Map.of("recipients", List.of("재무팀", "감사팀"), "reportId", 55)));

        assertThat(contents).hasSize(2);
        assertThat(contents).allSatisfy(c -> assertThat(c.downloads().reportUrl()).isEqualTo("https://q/report/55"));
        assertThat(contents.get(0).downloads().reportTitle()).isEqualTo("주간 보고");
        // 누가 여는지는 보고서의 공유가 정한다 — 알림은 아무것도 열지 않는다.
        assertThat(result.path("results").get(0).has("reportShared")).isFalse();
    }

    @Test
    void aReportThatCannotBeChosenSendsNothing() {
        recipient("재무팀");
        AgentReportService reports = mock(AgentReportService.class);
        when(reports.requireShareable(eq(USER), eq(UNIVERSE), eq(55L)))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "not yours"));
        service.setAgentReportService(reports);

        assertThat(call(Map.of("recipients", List.of("재무팀"), "reportId", 55)).path("isError").asBoolean()).isTrue();
        assertThat(contents).isEmpty();
    }

    private static Map<String, Object> file(String name, String text) {
        return Map.of("name", name, "content", Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
    }

    // 파일을 자기 작업 공간에 둔 host 는 base64 로 밝힌 칸에만 바이트를 넣는다 — 표시가 빠지면 파일이 다시 실리지 않는다.
    @Test
    void theFileFieldIsOfferedAsBase64OnlyWhereARecipientTakesFiles() {
        recipient("재무팀");
        assertThat(service.listTools(USER).path("tools").get(0).path("inputSchema").path("properties").has("file")).isFalse();

        recipients.get(0).setFiles(true);
        JsonNode file = service.listTools(USER).path("tools").get(0).path("inputSchema").path("properties").path("file");

        assertThat(file.path("properties").path("content").path("contentEncoding").asText()).isEqualTo("base64");
        assertThat(file.path("required")).extracting(JsonNode::asText).containsExactly("name", "content");
    }

    @Test
    void theLinkOpensTheBytesSent_andACopyNobodyGotIsNotKept(@TempDir Path root) throws Exception {
        SessionWorkspaceService workspace = SessionWorkspaceService.at(root, 1024, 7);
        DownloadLinkSigner signer = new DownloadLinkSigner(new byte[32], Clock.systemUTC());
        McpNotificationToolService keeping = new McpNotificationToolService(sqlSource, rowsService, gate, settings,
                mock(AuditLogService.class), JsonMappers.DEFAULT, allowAll, link,
                new NotificationDownloadLinks(signer, rowsService, workspace, new PublicBaseUrl("https://q")),
                traceReader, threads, true);
        recipient("재무팀");
        recipient("영업팀");
        recipients.forEach(r -> r.setFiles(true));
        Map<String, Object> args = new HashMap<>(Map.of("workflowId", WF, "index", 0, "recipients", List.of("재무팀"),
                "file", file("report.csv", "a,b")));

        keeping.callTool(USER, "SendNotification", args, USER);

        String url = contents.get(0).downloads().fileUrl();
        DownloadLinkSigner.Claims claims = signer.verify(url.substring(url.lastIndexOf('/') + 1)).orElseThrow();
        assertThat(claims.universeId()).isEqualTo(UNIVERSE);
        assertThat(workspace.resolveExact(claims.userId(), claims.sessionId(), claims.file(), claims.sizeBytes(),
                claims.modifiedAtMs())).hasValueSatisfying(p -> assertThat(p).hasContent("a,b"));

        // 영업팀은 보류된다 — 링크가 나가지 않은 사본은 남지 않는다.
        args.put("recipients", List.of("영업팀"));
        keeping.callTool(USER, "SendNotification", args, USER);
        try (Stream<Path> kept = Files.list(root.resolve(USER))) {
            assertThat(kept).hasSize(1);
        }

        contents.clear();
        args.put("file", file("big.csv", "x".repeat(1025)));
        assertThat(keeping.callTool(USER, "SendNotification", args, USER).path("isError").asBoolean()).isTrue();
        assertThat(contents).isEmpty();
    }

    @Test
    void aFileWithoutANameOrReadableContentSendsNothing() {
        recipient("재무팀");
        recipients.get(0).setFiles(true);

        for (Object bad : List.of("report.xlsx", Map.of("name", "report.xlsx"), Map.of("content", "eA=="),
                Map.of("name", "report.xlsx", "content", "workspace:outputs/report.xlsx"))) {
            assertThat(call(Map.of("recipients", List.of("재무팀"), "file", bad)).path("isError").asBoolean()).isTrue();
        }
        assertThat(contents).isEmpty();
    }

    @Test
    void aRecordOfTheCallKeepsTheFilesNameNotItsBytes() {
        Map<String, Object> kept = McpNotificationCatalog.withoutFileContent(
                Map.of("workflowId", WF, "file", file("report.xlsx", "secret")));

        assertThat(kept).containsEntry("file", "report.xlsx").containsEntry("workflowId", WF);
    }

    @Test
    void aServerFailureCarriesTheErrorIdNotItsRawText_whileARefusalKeepsItsSentence() {
        recipient("영업팀");
        doThrow(new IllegalStateException("smtp 10.0.0.9:25 connection refused")).when(gate).recipients(UNIVERSE);
        MDC.put("requestId", "req-42");
        try {
            String text = call(Map.of("recipients", List.of("영업팀"))).path("content").path(0).path("text").asText();
            assertThat(text).contains("req-42").doesNotContain("10.0.0.9", "connection refused");
        } finally {
            MDC.remove("requestId");
        }

        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "bad recipient")).when(gate).recipients(UNIVERSE);
        assertThat(call(Map.of("recipients", List.of("영업팀"))).path("content").path(0).path("text").asText())
                .contains("bad recipient");
    }

    @Test
    void eachRecipientSentLeavesItsDeliveryOnTheQuFeedIssueUnderTheKeyItsResponseLinkCarries() {
        recipient("재무팀");
        recipient("영업팀");
        recipient("구매팀");

        call(Map.of("recipients", List.of("재무팀", "영업팀", "구매팀"), "message", "<p><strong>두 건</strong> 늘었습니다</p>"));

        ArgumentCaptor<QuFeedThreadService.QuFeedDelivery> deliveries = ArgumentCaptor.forClass(QuFeedThreadService.QuFeedDelivery.class);
        ArgumentCaptor<QuFeedSent> sent = ArgumentCaptor.forClass(QuFeedSent.class);
        ArgumentCaptor<String> bodies = ArgumentCaptor.forClass(String.class);
        verify(threads, times(2)).recordSentNotification(eq(UNIVERSE), eq(USER), deliveries.capture(),
                any(), bodies.capture(), sent.capture());
        List<String> linkKeys = contents.stream().map(c -> claimsOf(c.response().url()))
                .filter(c -> !"영업팀".equals(c.recipient()))
                .map(NotificationResponseLink.Claims::notificationKey).toList();
        assertThat(deliveries.getAllValues()).extracting(QuFeedThreadService.QuFeedDelivery::key).containsExactlyElementsOf(linkKeys);
        assertThat(deliveries.getAllValues()).extracting(QuFeedThreadService.QuFeedDelivery::recipient)
                .containsExactly("재무팀", "구매팀");
        assertThat(sent.getAllValues()).extracting(QuFeedSent::recipient).containsExactly("재무팀", "구매팀");
        assertThat(sent.getValue()).satisfies(s -> {
            assertThat(s.subject()).isEqualTo("9월 이상");
            assertThat(s.message()).isEqualTo("두 건 늘었습니다");
            assertThat(bodies.getValue()).contains("[글]\n두 건 늘었습니다").doesNotContain("<p>", "<strong>");
            assertThat(s.columns()).containsExactly("월", "금액");
            assertThat(s.columnNames()).containsExactly("m", "amt");
            assertThat(s.rows()).containsExactly(List.of("2026-09", "1200"));
            assertThat(s.caller()).isEqualTo(USER);
        });
    }

    @Test
    void theQuFeedIssueKeepsOnlyTheRowsTheGateCarried_whenTheChannelCapsBelowTheMaxEvidenceRows() {
        recipient("재무팀");
        rows(new Object[]{"2026-07", 1L}, new Object[]{"2026-08", 2L}, new Object[]{"2026-09", 3L});
        when(gate.maxEvidenceRows(UNIVERSE)).thenReturn(3);

        // 문이 근거 행 셋 가운데 둘만 실었다고 답한다 — 근거 표 최대 행보다 상한이 작은 통로(Webhook)가 그렇다.
        when(gate.send(eq(UNIVERSE), eq(USER), eq("재무팀"), any())).thenReturn(
                new NotificationOutcome(NotificationOutcome.Status.SENT, null, null, "재무팀", 2, true, null, Map.of()));
        call(Map.of("recipients", List.of("재무팀")));

        ArgumentCaptor<QuFeedSent> sent = ArgumentCaptor.forClass(QuFeedSent.class);
        ArgumentCaptor<String> bodies = ArgumentCaptor.forClass(String.class);
        verify(threads).recordSentNotification(eq(UNIVERSE), eq(USER), any(), any(), bodies.capture(), sent.capture());
        assertThat(sent.getValue().rows()).containsExactly(List.of("2026-07", "1"), List.of("2026-08", "2"));
        assertThat(bodies.getValue()).doesNotContain("2026-09");
    }

    @Test
    void aDeliveryHeldLeavesNothingOnAQuFeedIssue() {
        recipient("영업팀");

        call(Map.of("recipients", List.of("영업팀")));

        verify(threads, never()).recordSentNotification(any(), any(), any(), any(), any(), any());
    }

    @Test
    void aFailurePreparingALaterRecipientSendsToNoOne() {
        recipient("재무팀");
        recipient("구매팀");
        NotificationResponseLink failsForThe2nd = spy(link);
        doThrow(new IllegalStateException("signing key unreadable")).when(failsForThe2nd)
                .url(argThat((NotificationResponseLink.Claims c) -> c != null && "구매팀".equals(c.recipient())));
        service = new McpNotificationToolService(sqlSource, rowsService, gate, settings, mock(AuditLogService.class),
                JsonMappers.DEFAULT, allowAll, failsForThe2nd, downloadLinks, traceReader, threads, true);

        JsonNode result = call(Map.of("recipients", List.of("재무팀", "구매팀")));

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").path(0).path("text").asText()).startsWith("The notification was not sent: ");
        assertThat(contents).isEmpty();
    }

    @Test
    void theSubjectTextAndSqlCarryTheValuesTheAnswerMasked() {
        recipient("재무팀");
        when(traceReader.maskValuesForScreen(eq(WF), anyBoolean())).thenReturn(Map.of("A사", "***"));
        when(sqlSource.resolve(eq(USER), any()))
                .thenReturn(new McpDataEndpointSqlSource.Resolved("SELECT m, amt FROM t WHERE c = 'A사'", WF, 0, null, false));

        JsonNode result = call(Map.of("recipients", List.of("재무팀"), "subject", "A사 9월 이상",
                "message", "A사 매출이 15% 떨어졌습니다."));

        assertThat(result.path("isError").asBoolean()).isFalse();
        assertThat(contents).singleElement().satisfies(c -> {
            assertThat(c.subject()).isEqualTo("*** 9월 이상");
            assertThat(c.text()).isEqualTo("*** 매출이 15% 떨어졌습니다.");
            assertThat(c.evidence().sql()).doesNotContain("A사");
        });
    }

    @Test
    void anAnswerWhoseMaskedValuesAreUnknownSendsToNoOne() {
        recipient("재무팀");
        when(traceReader.maskValuesForScreen(eq(WF), anyBoolean())).thenReturn(null);

        JsonNode result = call(Map.of("recipients", List.of("재무팀"), "message", "A사 매출이 15% 떨어졌습니다."));

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").path(0).path("text").asText()).contains("nothing was sent");
        assertThat(contents).isEmpty();
    }

    @Test
    void anAnswerThatMaskedTooManyValuesToSubstituteSendsToNoOne() {
        recipient("재무팀");
        Map<String, String> tooMany = new HashMap<>();
        for (int i = 0; i <= SensitiveMasker.MAX_REDACT_VALUES; i++) {
            tooMany.put("name-" + i, "***");
        }
        when(traceReader.maskValuesForScreen(eq(WF), anyBoolean())).thenReturn(tooMany);

        JsonNode result = call(Map.of("recipients", List.of("재무팀"), "subject", "9월 이상",
                "message", "매출이 15% 떨어졌습니다."));

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").path(0).path("text").asText()).contains("nothing was sent");
        assertThat(contents).isEmpty();
    }
}
