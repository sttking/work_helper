package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.dto.nl2sql.Nl2sqlSqlItem;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.QuFeedThreadService;
import com.daquv.quvi.service.issue.QuFeedIssueText;
import com.daquv.quvi.service.issue.QuFeedSent;
import com.daquv.quvi.service.mcp.server.McpToolSupport.IntArg;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRowsService;
import com.daquv.quvi.service.notification.NotificationContent;
import com.daquv.quvi.service.notification.NotificationDownloadLinks;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.notification.NotificationOutcome;
import com.daquv.quvi.service.notification.NotificationResponseLink;
import com.daquv.quvi.service.notification.NotificationSettings;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.service.report.AgentReportService;
import com.daquv.quvi.util.ProductZone;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.daquv.quvi.service.mcp.server.McpNotificationCatalog.ARG_FILE;
import static com.daquv.quvi.service.mcp.server.McpNotificationCatalog.ARG_FILE_CONTENT;
import static com.daquv.quvi.service.mcp.server.McpNotificationCatalog.ARG_FILE_NAME;
import static com.daquv.quvi.service.mcp.server.McpNotificationCatalog.ARG_REPORT_ID;
import static com.daquv.quvi.service.mcp.server.McpNotificationCatalog.ARG_INDEX;
import static com.daquv.quvi.service.mcp.server.McpNotificationCatalog.ARG_MESSAGE;
import static com.daquv.quvi.service.mcp.server.McpNotificationCatalog.ARG_RECIPIENTS;
import static com.daquv.quvi.service.mcp.server.McpNotificationCatalog.ARG_SUBJECT;
import static com.daquv.quvi.service.mcp.server.McpNotificationCatalog.ARG_WORKFLOW_ID;
import static com.daquv.quvi.service.mcp.server.McpNotificationCatalog.TOOL_SEND_NOTIFICATION;
import static com.daquv.quvi.service.mcp.server.McpToolSupport.intArg;
import static com.daquv.quvi.service.mcp.server.McpToolSupport.stringArg;

/**
 * 데이터 표면의 SendNotification — 호출자 자신의 AskData 답 표 하나를 근거로, 호출자의 Universe 에 이름 붙은 받는 곳에 알림을
 * 보낸다. 보내도 되는가는 {@link NotificationGate} 가 받는 곳마다 판정한다. 나간 배달마다 그 받는 곳의 QuFeed Issue 에 한 줄 남긴다.
 *
 * <p>받는 곳은 이름으로만 고른다 — 데이터 속 문구에 속은 모델이 주소를 지어내 보내지 못하게. 제목과 글은 모델이 쓴 것을 근거 표와
 * 같은 판정(호출자의 것)으로 가려 내보낸다.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpNotificationToolService {

    static final String SOURCE = TOOL_SEND_NOTIFICATION;
    private static final ZoneId KST = ProductZone.ZONE;

    private final McpDataEndpointSqlSource sqlSource;
    private final Nl2sqlResultRowsService resultRowsService;
    private final NotificationGate gate;
    private final SettingService settingService;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final ToolCallGate surfaceGate;
    private final NotificationResponseLink responseLink;
    private final NotificationDownloadLinks downloadLinks;
    private final WorkflowTraceReader traceReader;
    private final QuFeedThreadService quFeedThreads;
    // 응답 화면·API 가 chat part 에 산다 — chat 을 끈 배포에 링크를 실으면 열리지 않는 링크가 나간다.
    private final boolean chatEnabled;
    // 보고서 링크를 싣는 길 — 생성자 밖에서 받는다. 없으면(Spring 밖 조립) reportId 칸을 받지 않는다.
    private AgentReportService agentReports;

    @Autowired(required = false)
    void setAgentReportService(AgentReportService agentReports) {
        this.agentReports = agentReports;
    }

    public McpNotificationToolService(McpDataEndpointSqlSource sqlSource, Nl2sqlResultRowsService resultRowsService,
                                      NotificationGate gate, SettingService settingService,
                                      AuditLogService auditLogService, ObjectMapper objectMapper,
                                      ToolPolicyService toolPolicyService, NotificationResponseLink responseLink,
                                      NotificationDownloadLinks downloadLinks,
                                      WorkflowTraceReader traceReader, QuFeedThreadService quFeedThreads,
                                      @Value("${quvi.chat.enabled:true}") boolean chatEnabled) {
        this.quFeedThreads = quFeedThreads;
        this.chatEnabled = chatEnabled;
        this.traceReader = traceReader;
        this.downloadLinks = downloadLinks;
        this.responseLink = responseLink;
        this.sqlSource = sqlSource;
        this.resultRowsService = resultRowsService;
        this.gate = gate;
        this.settingService = settingService;
        this.auditLogService = auditLogService;
        this.objectMapper = objectMapper;
        this.surfaceGate = toolPolicyService.forSurface(McpSurface.DATA.getServerName());
    }

    /** 이 사람이 부를 수 없거나 그 Universe 에 받는 곳이 없으면 목록에서 뺀다. */
    public JsonNode listTools(String userId) {
        List<NotificationSettings.Recipient> recipients = gate.recipients(universeOf(userId));
        JsonNode all = McpNotificationCatalog.listTools(recipients);
        ObjectNode result = objectMapper.createObjectNode();
        var kept = result.putArray("tools");
        for (JsonNode tool : all.path("tools")) {
            if (surfaceGate.check(userId, tool.path("name").asText()).allowed()) {
                kept.add(tool);
            }
        }
        return result;
    }

    /**
     * @param userId     이번 호출의 헤더가 세운 신원 — 요청 스레드에서 부른다(행 경로와 조건 SQL 의 권한 검사가 그 스레드의 신원을 읽는다)
     * @param auditActor 이 호출이 남기는 줄의 행위자 — 사람이 부른 것이면 {@code userId}
     */
    public JsonNode callTool(String userId, String toolName, Map<String, Object> arguments, String auditActor) {
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        if (!TOOL_SEND_NOTIFICATION.equals(toolName)) {
            return error("tool '" + toolName + "' is not available on the " + McpSurface.DATA.getServerName() + " surface");
        }
        ToolCallGate.Decision decision = surfaceGate.check(userId, toolName);
        if (!decision.allowed()) {
            return audited(auditActor, args, error(decision.message()), decision.message());
        }
        try {
            return send(userId, auditActor, args);
        } catch (RuntimeException e) {
            // 거절(4xx·인자 오류)은 그 문장 그대로, 그 밖(메일·webhook 전송·저장소)의 원문은 일반 문장과 오류 ID 만 내고
            // 원문은 그 ID 를 단 ERROR 줄에만 남긴다.
            if (McpToolSupport.isRefusal(e)) {
                log.info("SendNotification 거절 (userId={}, workflowId={}, index={}): {}", userId,
                        args.get(ARG_WORKFLOW_ID), args.get(ARG_INDEX), e.getMessage());
            } else {
                log.error("SendNotification 실패 [오류 ID: {}] (userId={}, workflowId={}, index={})",
                        AgentExceptions.currentReferenceId(), userId, args.get(ARG_WORKFLOW_ID), args.get(ARG_INDEX), e);
            }
            return audited(auditActor, args, error("The notification was not sent: " + McpToolSupport.errorText(e)), "failed");
        }
    }

    // 모르는 이름은 문이 "받는 곳이 없음" 으로 거절하며 최근 알림에 남긴다 — 여기서 그냥 돌려보내면 근거 없음 거절과 달리
    // 운영자는 알림이 불렸는지조차 모른다. 근거는 싣지 않는다: 문은 받는 곳을 근거보다 먼저 재고, 거절에는 표가 필요 없다.
    private void refuseUnknown(Long universeId, String userId, List<String> unknown, Map<String, Object> args) {
        NotificationContent content = new NotificationContent(SOURCE, stringArg(args, ARG_SUBJECT), null, null, null);
        for (String name : unknown) {
            gate.send(universeId, userId, name, content);
        }
    }

    private JsonNode send(String userId, String auditActor, Map<String, Object> args) {
        Long universeId = universeOf(userId);
        List<NotificationSettings.Recipient> defined = gate.recipients(universeId);
        List<String> names = storedNames(recipientNames(args.get(ARG_RECIPIENTS)), defined);
        if (defined.isEmpty()) {
            refuseUnknown(universeId, userId, names, args);
            return audited(auditActor, args, error("No notification recipients are defined for your Universe. Nothing was sent."),
                    "no recipients");
        }
        Set<String> known = defined.stream().map(NotificationSettings.Recipient::getName)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (names.isEmpty()) {
            return audited(auditActor, args, error("'recipients' is required — pick one or more of: " + known), "missing argument");
        }
        // 하나라도 모르는 이름이면 아무에게도 보내지 않는다 — 일부만 나간 호출은 다시 부를 때 앞의 것을 또 보낸다.
        List<String> unknown = names.stream().filter(n -> !known.contains(n)).toList();
        if (!unknown.isEmpty()) {
            refuseUnknown(universeId, userId, unknown, args);
            return audited(auditActor, args, error("Not a recipient of your Universe: " + unknown + ". Pick from: " + known
                    + ". Nothing was sent."), "unknown recipient");
        }
        String workflowId = stringArg(args, ARG_WORKFLOW_ID);
        IntArg indexArg = intArg(args, ARG_INDEX);
        if (indexArg.error() != null) {
            return audited(auditActor, args, error(indexArg.error()), "invalid argument");
        }
        Integer index = indexArg.value();
        if (workflowId == null || workflowId.isBlank() || index == null) {
            return audited(auditActor, args, error("'workflowId' and 'index' are required — copy them from your AskData answer."),
                    "missing argument");
        }
        // 남의 turn 의 표를 보내면 그 사람의 권한으로 본 것을 밖으로 내보내게 된다 — Data Endpoint 와 같은 판정을 쓴다.
        McpDataEndpointSqlSource.Resolved source = sqlSource.resolve(userId, Map.of(ARG_WORKFLOW_ID, workflowId, ARG_INDEX, index));
        if (source.error() != null) {
            return audited(auditActor, args, error(source.error()), source.error());
        }
        // 한 행 더 읽어 끊겼는지를 문이 안다. 값은 GetResultPage 가 이 사람에게 주는 값 그대로다.
        int maxRows = gate.maxEvidenceRows(universeId);
        Nl2sqlResultPageDto page = resultRowsService.page(workflowId, index, 0, maxRows + 1);
        List<Object[]> rows = page.getRows() == null ? List.of() : page.getRows();
        // agent 는 원본을 보고 글을 쓴다 — 제목·글·SQL 을 근거 표와 같은 판정으로, 그 답이 가린 값 집합으로 치환한다. 다른 답에서
        // 옮겨 쓴 값이나 모양을 바꾼 값은 놓친다(Masking 은 접근 통제가 아니다). 알림은 Trace 가 아니라 운영자에게도 화면의
        // 판정이다 — Trace 의 값 집합으로 치환하면 Hide on screens 값이 받는 사람에게 원본으로 나간다.
        MaskingView view = MaskingViewer.currentView();
        Map<String, String> maskValues = view == MaskingView.ORIGINAL ? Map.of()
                : traceReader.maskValuesForScreen(workflowId, view.operatorVerdict());
        if (maskValues == null) {
            return audited(auditActor, args, error("Could not tell which values of that answer to mask, so nothing was sent. "
                    + "Ask the question again and notify from the new answer."), "mask values unknown");
        }
        // 넘친 값 집합으로는 치환하지 못한다 — redact 가 제목·글을 통째로 trace 저장용 표지로 바꿔, 받는 사람은 그 표지만 받고
        // agent 는 쓴 것이 나갔다고 안다. 모르는 것과 같이 보내지 않는다.
        if (maskValues.size() > SensitiveMasker.MAX_REDACT_VALUES) {
            return audited(auditActor, args, error("That answer masked too many values to substitute them in your subject and "
                    + "text, so nothing was sent. Notify from a narrower answer."), "too many mask values");
        }
        String message = redact(stringArg(args, ARG_MESSAGE), maskValues);
        // 파일이 틀리면 아무에게도 보내지 않는다 — 파일을 말하는 글이 파일 없이 나가지 않게.
        SentFile sentFile = null;
        if (args.get(ARG_FILE) != null) {
            sentFile = sentFile(args.get(ARG_FILE));
            if (sentFile == null) {
                return audited(auditActor, args, error("'file' needs a 'name' and its 'content' as base64. Nothing was sent."),
                        "invalid argument");
            }
        }
        // 보고서도 고르지 못하면 아무에게도 보내지 않는다 — 보고서를 말하는 글이 링크 없이 나가지 않게. 이 칸은 quvi-data 의 Orchestrator 만 보지만
        // 밖의 client 도 보낼 수 있는 인자라, 소유와 Universe 는 여기서 다시 판정한다.
        AgentReportService.Shareable report = null;
        if (args.get(ARG_REPORT_ID) != null) {
            if (agentReports == null || !chatEnabled) {
                return audited(auditActor, args, error("'reportId' is not available in this deployment — reports open in the chat part. "
                        + "Nothing was sent."), "invalid argument");
            }
            Long reportId = reportIdOf(args.get(ARG_REPORT_ID));
            if (reportId == null) {
                return audited(auditActor, args, error("'reportId' must be the whole number OpenInCanvas save returned. Nothing was sent."),
                        "invalid argument");
            }
            report = agentReports.requireShareable(userId, universeId, reportId);
        }
        final AgentReportService.Shareable sharedReport = report;
        NotificationContent content = new NotificationContent(SOURCE, redact(stringArg(args, ARG_SUBJECT), maskValues), message,
                evidence(redact(source.sql(), maskValues), page, rows, "answer " + workflowId + " #" + index)).withActor(auditActor);
        if (rows.isEmpty()) {
            // 문이 "근거 없음" 으로 거절하며 최근 알림에 남긴다 — 여기서 돌려보내면 운영자는 알림이 불렸는지조차 모른다.
            for (String name : names) {
                gate.send(universeId, userId, name, content);
            }
            return audited(auditActor, args, error("That table has no rows, so there is nothing to notify about. Nothing was sent."),
                    "no rows");
        }

        NotificationDownloadLinks.File file = null;
        if (sentFile != null && defined.stream().anyMatch(r -> r.isFiles() && names.contains(r.getName()))) {
            try {
                file = downloadLinks.keepFile(universeId, userId, sentFile.name(), sentFile.bytes());
            } catch (IllegalArgumentException e) {
                return audited(auditActor, args, error("'file' cannot be sent: " + e.getMessage() + ". Nothing was sent."),
                        "invalid argument");
            }
        }
        NotificationContent.Downloads rowsLinks = downloadLinks.rows(workflowId, index);
        NotificationContent.Downloads downloads = file == null ? rowsLinks
                : new NotificationContent.Downloads(rowsLinks.rowsXlsx(), rowsLinks.rowsCsv(), file.name(), file.url());
        if (sharedReport != null) {
            downloads = downloads.withReport(sharedReport.title(), sharedReport.url());
        }

        boolean respondable = chatEnabled;
        // 받는 곳마다의 내용(응답 링크 서명 포함)을 첫 발송 전에 다 만든다 — 그 사이 던지면 아무에게도 나가지 않아 실패 문장의
        // "보내지 않았다" 가 참이다. 루프에 남는 gate.send 는 던지지 않는다(판정 실패도 결과로 돌려준다).
        // 배달마다의 대상은 링크를 싣지 않는 배포에서도 만든다 — QuFeed Issue 에 남기는 줄의 key 가 그 보낸 시각을 든다.
        record Outgoing(String name, boolean takesFiles, NotificationContent content,
                        NotificationResponseLink.Claims claims) {}
        List<Outgoing> outgoing = new ArrayList<>();
        for (String name : names) {
            boolean takesFiles = defined.stream().anyMatch(r -> r.getName().equals(name) && r.isFiles());
            NotificationContent.Downloads forThem = takesFiles ? downloads : downloads.withoutFile();
            NotificationContent toThem = content.withDownloads(forThem);
            NotificationResponseLink.Claims claims = responseLink.claims(universeId, workflowId, index,
                    Math.min(rows.size(), maxRows), name, userId, null, null);
            outgoing.add(new Outgoing(name, takesFiles,
                    respondable ? toThem.withResponse(new NotificationContent.Response(
                            responseLink.url(claims)))
                            : toThem, claims));
        }
        ArrayNode results = objectMapper.createArrayNode();
        List<String> summary = new ArrayList<>();
        boolean anySent = false;
        boolean fileSent = false;
        for (Outgoing o : outgoing) {
            NotificationOutcome outcome = gate.send(universeId, userId, o.name(), o.content());
            anySent |= outcome.status() == NotificationOutcome.Status.SENT;
            fileSent |= o.takesFiles() && outcome.status() == NotificationOutcome.Status.SENT;
            ObjectNode result = resultOf(outcome);
            if (sentFile != null && !o.takesFiles() && outcome.status() == NotificationOutcome.Status.SENT) {
                result.put("fileOmitted", true);
            }
            results.add(result);
            summary.add(o.name() + "=" + outcome.status().name().toLowerCase(Locale.ROOT)
                    + (outcome.reason() == null ? "" : ":" + outcome.reason().code()));
            if (outcome.status() == NotificationOutcome.Status.SENT) {
                // 문이 실은 행 수로 끊는다 — 근거 표 최대 행보다 통로의 상한(Webhook)이 작으면 그만큼만 나갔다.
                keepSent(o.claims(), null, content, page,
                        rows.subList(0, Math.min(rows.size(), outcome.rows())));
            }
        }
        if (file != null && !fileSent) {
            downloadLinks.discardFile(userId, file);
        }
        ObjectNode body = objectMapper.createObjectNode();
        body.set("results", results);
        return audited(auditActor, args, ok(body), anySent ? null : String.join(", ", summary));
    }

    private record SentFile(String name, byte[] bytes) {
    }

    /** 이름과 내용을 갖춘 파일, 아니면 null. */
    private static SentFile sentFile(Object raw) {
        if (!(raw instanceof Map<?, ?> file) || !(file.get(ARG_FILE_NAME) instanceof String name) || name.isBlank()
                || !(file.get(ARG_FILE_CONTENT) instanceof String content)) {
            return null;
        }
        try {
            return new SentFile(name, Base64.getDecoder().decode(content.replaceAll("\\s", "")));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Long reportIdOf(Object raw) {
        if (raw instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue())) {
            return n.longValue();
        }
        if (raw instanceof String text) {
            try {
                return Long.parseLong(text.strip());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    // 그 받는 곳(과 보낸 Trigger)의 QuFeed Issue 에 이 배달을 댓글 한 줄로 남긴다. 남기지 못해도 알림은 이미 나갔다 — 보낸 결과를
    // 실패로 바꾸지 않는다. 제목·글은 인자가 아니라 나간 내용에서 읽는다 — 인자는 가리기 전의 원본이다.
    // 글은 서식 태그를 걷어 남긴다 — Issue 와 ReadIssues 에서는 태그가 글자로 보여 읽기 어렵고 응답만 길어진다.
    private void keepSent(NotificationResponseLink.Claims claims, String triggerName, NotificationContent content,
                          Nl2sqlResultPageDto page, List<Object[]> sentRows) {
        String subject = content.subject();
        String message = content.plainText();
        NotificationContent.Evidence evidence = content.evidence();
        List<String> columnNames = page.getColumns() == null ? List.of()
                : page.getColumns().stream().map(Nl2sqlSqlItem.Column::name).toList();
        try {
            quFeedThreads.recordSentNotification(claims.universeId(), claims.caller(),
                    new QuFeedThreadService.QuFeedDelivery(claims.notificationKey(), claims.recipient(), claims.sentByTriggerId()),
                    triggerName,
                    QuFeedIssueText.body(claims.recipient(), claims.sentAt(), claims.caller(), subject, message,
                            evidence.columns(), sentRows, evidence.sql()),
                    new QuFeedSent(subject, message, evidence.columns(), columnNames, QuFeedSent.cells(sentRows),
                            evidence.rowCount(), claims.recipient(),
                            LocalDateTime.ofInstant(Instant.ofEpochSecond(claims.sentAt()), KST),
                            claims.workflowId(), claims.caller()));
        } catch (RuntimeException e) {
            log.warn("보낸 알림을 QuFeed Issue 에 남기지 못했다 (userId={}, workflowId={}, index={}, recipient={}): {}",
                    claims.caller(), claims.workflowId(), claims.index(), claims.recipient(), e.toString());
        }
    }

    private ObjectNode resultOf(NotificationOutcome o) {
        ObjectNode r = objectMapper.createObjectNode();
        r.put("recipient", o.recipient());
        r.put("status", o.status().name().toLowerCase(Locale.ROOT));
        if (o.status() == NotificationOutcome.Status.SENT) {
            r.put("rows", o.rows());
            if (o.truncated()) r.put("truncated", true);
            if (!o.heldReported().isEmpty()) r.set("reportedHeld", counts(o.heldReported()));
            return r;
        }
        r.put("reason", o.reason().code());
        if (o.detail() != null) r.put("detail", o.detail());
        if (o.lastSentAt() != null) r.put("lastSentAt", o.lastSentAt().atZone(KST).toOffsetDateTime().toString());
        if (o.status() == NotificationOutcome.Status.HELD) r.set("heldSinceLastSent", counts(o.heldReported()));
        return r;
    }

    private ObjectNode counts(Map<NotificationOutcome.Reason, Integer> counts) {
        ObjectNode node = objectMapper.createObjectNode();
        counts.forEach((reason, n) -> node.put(reason.code(), n));
        return node;
    }

    private static List<String> recipientNames(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (o != null && !o.toString().isBlank() && !out.contains(o.toString().strip())) out.add(o.toString().strip());
            }
        } else if (raw instanceof String s && !s.isBlank()) {
            out.add(s.strip());
        }
        return out;
    }

    // 이름은 대소문자를 가리지 않고 받는 곳을 고른다 — 저장된 표기로 바꿔 넘겨 결과·응답 링크·최근 알림에 같은 이름이 남게 한다.
    private static List<String> storedNames(List<String> names, List<NotificationSettings.Recipient> defined) {
        return names.stream()
                .map(n -> defined.stream().map(NotificationSettings.Recipient::getName)
                        .filter(d -> NotificationSettings.sameName(d, n)).findFirst().orElse(n))
                .distinct().toList();
    }

    private static String redact(String text, Map<String, String> maskValues) {
        return text == null || maskValues.isEmpty() ? text : SensitiveMasker.redact(text, maskValues);
    }

    private static NotificationContent.Evidence evidence(String sql, Nl2sqlResultPageDto page, List<Object[]> rows,
                                                         String reference) {
        List<String> names = new ArrayList<>();
        List<Boolean> numeric = new ArrayList<>();
        List<Nl2sqlSqlItem.Column> cols = page.getColumns() == null ? List.of() : page.getColumns();
        for (int i = 0; i < cols.size(); i++) {
            Nl2sqlSqlItem.Column c = cols.get(i);
            names.add(c.label() == null || c.label().isBlank() ? c.name() : c.label());
            numeric.add(numericColumn(rows, i));
        }
        // 소스가 앞 행만 준 항목의 첫 page 는 받은 행 끝에서 짧게 끊긴다 — 뒤에 더 있으면 끊겼다고 적히게 하나 더 센다.
        long rowCount = Math.max(page.getRowCount(), rows.size() + (page.isHasMore() ? 1L : 0L));
        return new NotificationContent.Evidence(sql, names, numeric, rows, rowCount, reference);
    }

    // 컬럼 type 표기는 원천마다 달라 값으로 본다 — 빈 칸을 뺀 값이 모두 숫자면 숫자 열이다.
    private static boolean numericColumn(List<Object[]> rows, int column) {
        boolean any = false;
        for (Object[] row : rows) {
            Object v = column < row.length ? row[column] : null;
            if (v == null) continue;
            if (!(v instanceof Number)) return false;
            any = true;
        }
        return any;
    }

    private Long universeOf(String userId) {
        return userId == null ? null : settingService.universeIdOf(userId);
    }

    private JsonNode ok(ObjectNode body) {
        return McpToolSupport.toolResult(objectMapper, McpToolSupport.serialize(objectMapper, body), false);
    }

    private JsonNode error(String message) {
        return McpToolSupport.toolResult(objectMapper, message, true);
    }

    /** @param reason 아무에게도 보내지 않은 사유 — 한 곳에라도 보냈으면 null */
    private JsonNode audited(String auditActor, Map<String, Object> args, JsonNode result, String reason) {
        auditLogService.recordAs(auditActor, "tool." + TOOL_SEND_NOTIFICATION,
                "answer " + args.get(ARG_WORKFLOW_ID) + " #" + args.get(ARG_INDEX), reason == null, reason, null);
        return result;
    }
}
