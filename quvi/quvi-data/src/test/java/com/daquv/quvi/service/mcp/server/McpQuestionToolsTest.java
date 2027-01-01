package com.daquv.quvi.service.mcp.server;

import java.util.stream.Collectors;
import com.daquv.quvi.repository.UserRoleRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.dto.agent.UserQuestion;
import com.daquv.quvi.dto.issue.IssueAnswerRequest;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueQuestion;
import com.daquv.quvi.dto.issue.IssueUpdateRequest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.service.issue.AnswerBranchService;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * Purpose: invariant — the Question screen tools are the Inbox's answer screens' own requests: the reads return what the
 * Issue screen's requests return (open Questions oldest first with whether the person may answer), and a write names
 * what it writes in the person's language, asks first and writes only on the person's approving retry. What the Issue
 * screen's own request would refuse — a closed or answered Question, a pick that is not an option, two picks on a
 * single-pick Question, nothing given, another Universe's Question, a Branch that is not an open Branch, an answerer who
 * cannot edit the Semantic Layer, an assignee who handles no Issues, a close of an Issue that is no open Question — is
 * refused before anyone is asked and writes nothing. When handing a Question on, the assignment is the result: a note
 * that cannot be left afterwards is reported, not thrown. A free answer passes the Guardrail before it is shown or kept.
 *
 * <p>The Issue service and its controller are real over the test database; only the Guardrail is faked.
 *
 * Rule: MSF-SC21, MSF-SC6
 */
class McpQuestionToolsTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 940_001L;
    private static final Long ELSEWHERE = 940_002L;
    private static final String EDITOR = "qt-editor";
    private static final String COLLEAGUE = "qt-colleague";
    private static final String AUDITOR = "qt-auditor";
    private static final String CUSTOMER = "qt-customer";
    // REST 가 쓰는 Spring Boot 의 mapper 와 같은 짓기 — 날짜가 글로 실린다.
    private static final ObjectMapper SPRING = Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();

    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private IssueService issueService;
    @Autowired private SettingService settingService;
    @Autowired private AnswerBranchService answerBranchService;
    @Autowired private UniverseScopeGuard scopeGuard;
    @Autowired private UserRepository userRepository;
    @Autowired private LayerVersionRepository versionRepository;

    private final IssueService.Actor bot = new IssueService.Actor("operator", UNIVERSE, true);
    private final List<String> audit = new ArrayList<>();
    private final GuardrailService guardrail = mock(GuardrailService.class);
    private User editor;
    private User auditor;
    private User customer;
    private IssueController issues;
    private McpScreenToolService screenTools;
    private Long branch;

    @BeforeEach
    void setUp() {
        editor = person(EDITOR, UNIVERSE, List.of("SL_EDITOR"));
        person(COLLEAGUE, UNIVERSE, List.of("SL_EDITOR"));
        auditor = person(AUDITOR, UNIVERSE, List.of("AUDITOR"));
        customer = person(CUSTOMER, UNIVERSE, List.of());
        person("qt-far", ELSEWHERE, List.of("SL_EDITOR"));
        branch = versionRepository.save(LayerVersion.builder().universeId(UNIVERSE).version(2)
                .branchName("answer-branch").status(LayerVersionStatus.ACTIVE).build()).getVersionId();
        when(guardrail.inspectInput(anyString(), anyString(), any())).thenAnswer(i -> {
            String text = i.getArgument(2);
            if (text != null && text.contains("BLOCKME")) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "blocked by rule pii");
            }
            return text == null ? null : text.replace("SECRET", "[masked]");
        });
        issues = new IssueController(issueService, settingService, answerBranchService, scopeGuard, guardrail);
        screenTools = toolsOver(issues);
        signIn(editor, QuviRole.SL_EDITOR);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private McpScreenToolService toolsOver(IssueController controller) {
        AuditLogService auditLog = mock(AuditLogService.class);
        doAnswer(i -> audit.add(i.getArgument(1) + " " + i.getArgument(3) + " " + i.getArgument(5)))
                .when(auditLog).recordAs(any(), anyString(), any(), anyBoolean(), any(), any());
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        return new McpScreenToolService(List.of(new McpQuestionTools.ListTool(controller, SPRING),
                new McpQuestionTools.GetTool(controller, SPRING), new McpQuestionTools.BranchesTool(controller, SPRING),
                new McpQuestionTools.AssigneesTool(controller, SPRING), new McpQuestionTools.AnswerTool(controller, SPRING),
                new McpQuestionTools.ForwardTool(controller, issueService, SPRING),
                new McpQuestionTools.CloseTool(controller, SPRING)), policy, auditLog);
    }

    private User person(String userId, Long universeId, List<String> roles) {
        User user = new User(userId, "pw", userId, false);
        user.assignUniverse(universeId);
        userRepository.save(user);
        if (!roles.isEmpty()) {
            UserFixtures.grant(userRoleRepository, userId, roles.stream().map(QuviRole::valueOf).collect(Collectors.toSet()));
        }
        return user;
    }

    private static void signIn(User user, QuviRole role) {
        UserFixtures.setAuthentication(user, Set.of(role));
    }

    private JsonNode firstCall(String tool, Map<String, Object> args) {
        try (McpPersonReach.Scope ignored = McpPersonReach.open(McpPersonReach.FORM)) {
            return screenTools.callTool(currentUser(), tool, args, currentUser());
        }
    }

    private static String currentUser() {
        return AuthContext.getCurrentUserIdOrNull();
    }

    private static JsonNode envelope(JsonNode result) {
        assertThat(result.path("isError").asBoolean()).as(result.toString()).isFalse();
        try {
            return JsonMappers.DEFAULT.readTree(result.path("content").path(0).path("text").asText());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private IssueDto question(boolean multi) {
        return issueService.openQuestion(bot, new IssueQuestion("QUVI_BOT", "wf-1", "ACCOUNT.CLOSE_YN",
                "Conflict", "Which column picks closed accounts?",
                List.of(new UserQuestion.Option("STATUS_CD", "daily"), new UserQuestion.Option("CLOSE_YN", "monthly")),
                multi, new IssueQuestion.Evidence("SELECT secret_col FROM t", List.of("n"), List.of(List.of("1")), null,
                        null), null), null);
    }

    private IssueDto questionElsewhere() {
        return issueService.openQuestion(new IssueService.Actor("operator", ELSEWHERE, true), new IssueQuestion(
                "QUVI_BOT", "wf-2", "T.C", "Conflict", "Which?",
                List.of(new UserQuestion.Option("A", "a"), new UserQuestion.Option("B", "b")), false, null, null), null);
    }

    private IssueDto work() {
        return issueService.create(new IssueService.Actor(EDITOR, UNIVERSE, false), new IssueCreateRequest("Work", null,
                "GOLD_SQL", null, null, null, false, "draft-qt"));
    }

    // 한 Issue 가 쓰인 흔적 — 상태·담당자·타임라인 길이.
    private String trace(Long id) {
        IssueDto now = issueService.get(UNIVERSE, id);
        return now.state() + "|" + now.assigneeId() + "|" + now.events().size() + "|"
                + (now.question() == null ? null : now.question().answer());
    }

    // ── 읽기 ────────────────────────────────────────────────────────────────

    @Test
    void theReadsReturnWhatTheIssueScreensRequestsReturn_andSayWhetherThePersonMayAnswer() {
        Long first = question(false).id();
        Long second = question(true).id();
        Long answered = question(false).id();
        issueService.answer(new IssueService.Actor(EDITOR, UNIVERSE, false), answered,
                new IssueAnswerRequest(List.of("STATUS_CD"), null, null));
        work();

        JsonNode listed = envelope(firstCall(McpQuestionTools.LIST, Map.of())).path("data");
        List<Long> rest = issues.list("OPEN", null, null, null, null, null, "created,asc", "question", false, null, 0, 20)
                .getBody().getData().content().stream().map(IssueDto::id).toList();

        List<Long> ids = new ArrayList<>();
        listed.path("content").forEach(row -> ids.add(row.path("id").asLong()));
        assertThat(ids).isEqualTo(rest).contains(first, second).doesNotContain(answered);
        assertThat(listed.path("totalElements").asLong()).isEqualTo(rest.size());
        assertThat(listed.path("canAnswer").asBoolean()).isTrue();
        assertThat(listed.path("content").path(0).path("createdAt").isTextual()).as("dates as REST sends them").isTrue();

        JsonNode one = envelope(firstCall(McpQuestionTools.GET, Map.of("id", first))).path("data");
        assertThat(one.path("issue").path("id").asLong()).isEqualTo(first);
        assertThat(one.path("issue").path("question").path("options")).hasSize(2);
        assertThat(one.path("issue").path("events").isArray()).isTrue();
        assertThat(one.path("canAnswer").asBoolean()).isTrue();

        assertThat(envelope(firstCall(McpQuestionTools.BRANCHES, Map.of())).path("data").path("branches").toString())
                .contains("answer-branch");
        JsonNode people = envelope(firstCall(McpQuestionTools.ASSIGNEES, Map.of("issueId", first)))
                .path("data").path("assignees");
        assertThat(people.toString()).contains(EDITOR, COLLEAGUE).doesNotContain(AUDITOR, CUSTOMER);
        assertThat(envelope(firstCall(McpQuestionTools.ASSIGNEES, Map.of())).path("data").path("assignees").toString())
                .contains(COLLEAGUE);
    }

    @Test
    void anAuditorReadsTheQuestionsButIsToldItCannotAnswer_andAnotherUniversesIssueIsRefused() {
        Long id = question(false).id();
        Long far = questionElsewhere().id();
        signIn(auditor, QuviRole.AUDITOR);

        JsonNode listed = envelope(firstCall(McpQuestionTools.LIST, Map.of())).path("data");
        assertThat(listed.path("canAnswer").asBoolean()).isFalse();
        assertThat(listed.path("content").toString()).contains("\"id\":" + id).doesNotContain("\"id\":" + far);
        assertThat(firstCall(McpQuestionTools.GET, Map.of("id", far)).path("isError").asBoolean()).isTrue();
    }

    // ── 쓰기: 먼저 묻고, 승인한 재시도만 쓴다 ───────────────────────────────

    @Test
    void anAnswerAsksWithWhatItRecords_andRecordsOnlyOnTheApprovingRetry() {
        Long id = question(false).id();
        Map<String, Object> args = Map.of("id", id, "labels", List.of("STATUS_CD"), "text", "month-end batch",
                "branchVersionId", branch);
        String before = trace(id);

        JsonNode asked = envelope(firstCall(McpQuestionTools.ANSWER, args)).path("data");

        String words = asked.path("question").toString();
        assertThat(asked.path("confirmRequired").asBoolean()).isTrue();
        assertThat(words).contains("#" + id, "STATUS_CD", "month-end batch", "Completed",
                "cannot be changed or withdrawn", "Nothing in the Semantic Layer changes").doesNotContain("The agent", "secret_col", "SELECT");
        assertThat(trace(id)).as("asking writes nothing").isEqualTo(before);

        JsonNode done = envelope(screenTools.runApproved(EDITOR, McpQuestionTools.ANSWER, args)).path("data");
        assertThat(done.path("answered").asBoolean()).isTrue();
        assertThat(done.path("issueId").asLong()).isEqualTo(id);
        assertThat(done.path("state").asText()).isEqualTo("CLOSED");
        IssueDto now = issueService.get(UNIVERSE, id);
        assertThat(now.closeReason()).isEqualTo("COMPLETED");
        assertThat(now.question().answer().labels()).containsExactly("STATUS_CD");
        assertThat(now.question().answer().branchVersionId()).isEqualTo(branch);
        assertThat(now.question().answer().answeredBy()).isEqualTo(EDITOR);
        assertThat(audit).hasSize(2);
        assertThat(audit.get(0)).startsWith("tool.AnswerQuestion true stage=asked");
        assertThat(audit.get(1)).startsWith("tool.AnswerQuestion true stage=approved");
    }

    @Test
    void theQuestionIsPutInThePersonsLanguage() {
        Long id = question(false).id();
        McpQuestionTools.AnswerTool tool = new McpQuestionTools.AnswerTool(issues, SPRING);

        String ko = tool.question(EDITOR, Map.of("id", id, "labels", List.of("CLOSE_YN")),
                new McpPersonDecision.Words(UiLanguage.KO)).message();

        assertThat(ko).contains("CLOSE_YN", "Completed 로 닫힙니다", "거둘 수 없습니다", "Semantic Layer 는 바뀌지 않습니다")
                .doesNotContain("에이전트가", "secret_col");
    }

    @Test
    void aFreeAnswerPassesTheGuardrailBeforeItIsShownOrKept_andABlockedOneIsRefusedBeforeAnyoneIsAsked() {
        Long id = question(false).id();
        Map<String, Object> masked = Map.of("id", id, "text", "the SECRET rule");

        String words = envelope(firstCall(McpQuestionTools.ANSWER, masked)).path("data").path("question").toString();
        assertThat(words).contains("the [masked] rule").doesNotContain("SECRET");
        screenTools.runApproved(EDITOR, McpQuestionTools.ANSWER, masked);
        assertThat(issueService.get(UNIVERSE, id).events().toString()).contains("the [masked] rule")
                .doesNotContain("SECRET");

        Long other = question(false).id();
        String before = trace(other);
        JsonNode blocked = firstCall(McpQuestionTools.ANSWER, Map.of("id", other, "text", "BLOCKME"));
        assertThat(blocked.path("isError").asBoolean()).isTrue();
        assertThat(blocked.toString()).contains("blocked by rule pii");
        assertThat(trace(other)).isEqualTo(before);
    }

    @Test
    void whatTheIssueScreenWouldRefuseOnAnAnswerIsRefusedBeforeAnyoneIsAsked_andWritesNothing() {
        Long open = question(false).id();
        Long multi = question(true).id();
        Long answered = question(false).id();
        issueService.answer(new IssueService.Actor(EDITOR, UNIVERSE, false), answered,
                new IssueAnswerRequest(List.of("STATUS_CD"), null, null));
        Long closed = question(false).id();
        issueService.close(new IssueService.Actor(EDITOR, UNIVERSE, false), closed, "NOT_PLANNED", null);
        Long far = questionElsewhere().id();
        Long main = versionRepository.save(LayerVersion.builder().universeId(UNIVERSE).version(1)
                .branchName(LayerVersion.MAIN_BRANCH_NAME).status(LayerVersionStatus.ACTIVE).build()).getVersionId();
        List<String> pick = List.of("STATUS_CD");

        List<Map<String, Object>> refused = List.of(
                Map.of("id", answered, "labels", pick),
                Map.of("id", closed, "labels", pick),
                Map.of("id", open, "labels", List.of("NOT_AN_OPTION")),
                Map.of("id", open, "labels", List.of("STATUS_CD", "CLOSE_YN")),
                Map.of("id", open),
                Map.of("id", open, "labels", List.of()),
                Map.of("id", open, "labels", pick, "branchVersionId", main),
                Map.of("id", open, "labels", pick, "branchVersionId", 999_999_999L),
                Map.of("id", far, "labels", List.of("A")));
        String untouched = trace(open) + trace(answered) + trace(closed);
        for (Map<String, Object> args : refused) {
            JsonNode result = firstCall(McpQuestionTools.ANSWER, args);
            assertThat(result.path("isError").asBoolean()).as(args.toString()).isTrue();
        }
        assertThat(audit).hasSize(refused.size()).allMatch(line -> line.startsWith("tool.AnswerQuestion false "));
        assertThat(trace(open) + trace(answered) + trace(closed)).isEqualTo(untouched);

        // 여럿 고르는 질문은 둘을 고를 수 있다 — 같은 거절이 하나만 고르는 질문의 것임을 보인다.
        assertThat(envelope(firstCall(McpQuestionTools.ANSWER, Map.of("id", multi, "labels",
                List.of("STATUS_CD", "CLOSE_YN")))).path("data").path("confirmRequired").asBoolean()).isTrue();
    }

    @Test
    void aPersonWhoCannotEditTheSemanticLayerIsRefusedBeforeAnyoneIsAsked_andAnAuditorsWritesAreRefusedToo() {
        Long id = question(false).id();
        String before = trace(id);
        signIn(auditor, QuviRole.AUDITOR);

        Map<String, Map<String, Object>> calls = Map.of(
                McpQuestionTools.ANSWER, Map.of("id", id, "labels", List.of("STATUS_CD")),
                McpQuestionTools.FORWARD, Map.of("id", id, "assigneeId", EDITOR),
                McpQuestionTools.CLOSE, Map.of("id", id, "reason", "wrong"));
        calls.forEach((tool, args) -> {
            JsonNode result = firstCall(tool, args);
            assertThat(result.path("isError").asBoolean()).as(tool + ": " + result).isTrue();
        });
        assertThat(trace(id)).isEqualTo(before);
        assertThat(audit).hasSize(calls.size()).allMatch(line -> line.contains(" false "));
    }

    // ── 넘기기 ──────────────────────────────────────────────────────────────

    @Test
    void handingAQuestionOnAsksFirst_thenAssignsAndLeavesTheNote_andTheQuestionStaysOpen() {
        Long id = question(false).id();
        Map<String, Object> args = Map.of("id", id, "assigneeId", COLLEAGUE, "note", "you know the batch");
        String before = trace(id);

        JsonNode asked = envelope(firstCall(McpQuestionTools.FORWARD, args)).path("data");
        assertThat(asked.path("confirmRequired").asBoolean()).isTrue();
        assertThat(asked.path("question").toString()).contains("#" + id, COLLEAGUE, "you know the batch", "They become its assignee");
        assertThat(trace(id)).isEqualTo(before);

        JsonNode done = envelope(screenTools.runApproved(EDITOR, McpQuestionTools.FORWARD, args)).path("data");
        assertThat(done.path("forwarded").asBoolean()).isTrue();
        assertThat(done.has("noteFailed")).isFalse();
        IssueDto now = issueService.get(UNIVERSE, id);
        assertThat(now.assigneeId()).isEqualTo(COLLEAGUE);
        assertThat(now.state()).isEqualTo("OPEN");
        assertThat(now.events()).anySatisfy(e -> assertThat(e.body()).isEqualTo("you know the batch"));
    }

    @Test
    void ifOnlyTheNoteFailsAfterTheAssignment_theResultSaysForwardedAndWhyTheNoteFailed() {
        Long id = question(false).id();
        IssueController failing = spy(issues);
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "the comment was refused")).when(failing)
                .comment(any(), any());
        screenTools = toolsOver(failing);

        JsonNode done = envelope(screenTools.runApproved(EDITOR, McpQuestionTools.FORWARD,
                Map.of("id", id, "assigneeId", COLLEAGUE, "note", "see this"))).path("data");

        assertThat(done.path("forwarded").asBoolean()).isTrue();
        assertThat(done.path("noteFailed").asText()).contains("the comment was refused");
        assertThat(issueService.get(UNIVERSE, id).assigneeId()).isEqualTo(COLLEAGUE);
    }

    @Test
    void whatTheIssueScreenWouldRefuseOnAHandOverIsRefusedBeforeAnyoneIsAsked() {
        Long open = question(false).id();
        Long handed = question(false).id();
        issues.update(handed, new IssueUpdateRequest(null, null, COLLEAGUE, null, null, null));
        Long closed = question(false).id();
        issueService.close(new IssueService.Actor(EDITOR, UNIVERSE, false), closed, "NOT_PLANNED", null);
        Long work = work().id();
        Long far = questionElsewhere().id();
        String untouched = trace(open) + trace(handed) + trace(closed) + trace(work);

        List<Map<String, Object>> refused = List.of(
                Map.of("id", open, "assigneeId", CUSTOMER),
                Map.of("id", open, "assigneeId", AUDITOR),
                Map.of("id", open, "assigneeId", "qt-far"),
                Map.of("id", open, "assigneeId", "qt-nobody"),
                Map.of("id", handed, "assigneeId", COLLEAGUE),
                Map.of("id", closed, "assigneeId", COLLEAGUE),
                Map.of("id", work, "assigneeId", COLLEAGUE),
                Map.of("id", far, "assigneeId", COLLEAGUE),
                Map.of("id", open));
        for (Map<String, Object> args : refused) {
            assertThat(firstCall(McpQuestionTools.FORWARD, args).path("isError").asBoolean()).as(args.toString()).isTrue();
        }
        assertThat(audit).hasSize(refused.size()).allMatch(line -> line.startsWith("tool.ForwardQuestion false "));
        assertThat(trace(open) + trace(handed) + trace(closed) + trace(work)).isEqualTo(untouched);
    }

    // ── 잘못된 질문 닫기 ────────────────────────────────────────────────────

    @Test
    void closingAWrongQuestionAsksFirstWithTheReason_andClosesItAsNotPlannedWithTheReasonAsAComment() {
        Long id = question(false).id();
        Map<String, Object> args = Map.of("id", id, "reason", "the column was renamed");
        String before = trace(id);

        JsonNode asked = envelope(firstCall(McpQuestionTools.CLOSE, args)).path("data");
        assertThat(asked.path("question").toString()).contains("#" + id, "Not planned", "the column was renamed");
        assertThat(trace(id)).isEqualTo(before);

        assertThat(envelope(screenTools.runApproved(EDITOR, McpQuestionTools.CLOSE, args)).path("data")
                .path("closed").asBoolean()).isTrue();
        IssueDto now = issueService.get(UNIVERSE, id);
        assertThat(now.state()).isEqualTo("CLOSED");
        assertThat(now.closeReason()).isEqualTo("NOT_PLANNED");
        assertThat(now.events()).anySatisfy(e -> assertThat(e.body()).isEqualTo("the column was renamed"));
    }

    @Test
    void whatTheIssueScreenWouldRefuseOnAClose_isRefusedBeforeAnyoneIsAsked() {
        Long open = question(false).id();
        Long closed = question(false).id();
        issueService.close(new IssueService.Actor(EDITOR, UNIVERSE, false), closed, "NOT_PLANNED", null);
        Long work = work().id();
        Long far = questionElsewhere().id();
        String untouched = trace(open) + trace(closed) + trace(work);

        List<Map<String, Object>> refused = List.of(
                Map.of("id", open),
                Map.of("id", open, "reason", "  "),
                Map.of("id", closed, "reason", "again"),
                Map.of("id", work, "reason", "not a question"),
                Map.of("id", far, "reason", "elsewhere"));
        for (Map<String, Object> args : refused) {
            assertThat(firstCall(McpQuestionTools.CLOSE, args).path("isError").asBoolean()).as(args.toString()).isTrue();
        }
        assertThat(audit).hasSize(refused.size()).allMatch(line -> line.startsWith("tool.CloseWrongQuestion false "));
        assertThat(trace(open) + trace(closed) + trace(work)).isEqualTo(untouched);
    }

    // ── 문 ──────────────────────────────────────────────────────────────────

    @Test
    void theToolsStandForAnIssueReaderAsAppOnlyTools_notForTheModel_andNotForAPersonWhoReadsNoIssue() {
        List<String> names = List.of(McpQuestionTools.LIST, McpQuestionTools.GET, McpQuestionTools.BRANCHES,
                McpQuestionTools.ASSIGNEES, McpQuestionTools.ANSWER, McpQuestionTools.FORWARD, McpQuestionTools.CLOSE);

        for (JsonNode tool : screenTools.listTools(EDITOR).path("tools")) {
            assertThat(tool.path("_meta").path("ui").path("visibility").toString()).as(tool.path("name").asText())
                    .isEqualTo("[\"app\"]");
        }
        assertThat(screenTools.listTools(EDITOR).path("tools")).extracting(t -> t.path("name").asText())
                .containsExactlyInAnyOrderElementsOf(names);
        assertThat(McpScreenToolCatalog.forModel()).doesNotContainAnyElementsOf(names);
        assertThat(McpScreenToolCatalog.writes()).contains(McpQuestionTools.ANSWER, McpQuestionTools.FORWARD,
                McpQuestionTools.CLOSE).doesNotContain(McpQuestionTools.LIST, McpQuestionTools.GET);
        assertThat(McpScreenToolCatalog.reads()).contains(McpQuestionTools.LIST, McpQuestionTools.GET,
                McpQuestionTools.BRANCHES, McpQuestionTools.ASSIGNEES);

        signIn(customer, QuviRole.ACCESS_ADMIN);
        assertThat(screenTools.listTools(CUSTOMER).path("tools")).isEmpty();
        assertThat(firstCall(McpQuestionTools.LIST, Map.of()).path("isError").asBoolean()).isTrue();
    }

    @Test
    void noArgumentNamesAPersonForTheCall_andAPageOutOfRangeIsRefusedNotFolded() {
        Long id = question(false).id();

        for (String tool : List.of(McpQuestionTools.LIST, McpQuestionTools.GET, McpQuestionTools.ANSWER)) {
            Map<String, Object> args = McpQuestionTools.LIST.equals(tool) ? Map.of("userId", "someone-else") : Map.of("id", id, "userId", "someone-else");
            JsonNode refused = firstCall(tool, args);
            assertThat(refused.path("isError").asBoolean()).as(tool).isTrue();
            assertThat(refused.toString()).contains("'userId' is not an argument");
        }
        assertThat(firstCall(McpQuestionTools.LIST, Map.of("size", 51)).path("isError").asBoolean()).isTrue();
        assertThat(firstCall(McpQuestionTools.LIST, Map.of("page", -1)).path("isError").asBoolean()).isTrue();
        assertThat(firstCall(McpQuestionTools.GET, Map.of("id", 0)).path("isError").asBoolean()).isTrue();
    }
}
