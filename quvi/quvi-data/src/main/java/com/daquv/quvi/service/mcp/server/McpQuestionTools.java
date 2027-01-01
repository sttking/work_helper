package com.daquv.quvi.service.mcp.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.issue.IssueAnswerRequest;
import com.daquv.quvi.dto.issue.IssueCloseRequest;
import com.daquv.quvi.dto.issue.IssueCommentRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssuePageDto;
import com.daquv.quvi.dto.issue.IssueUpdateRequest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/**
 * Inbox 의 질문 답하기 화면이 부르는 도구 — 열린 Question 을 읽고, 답하고, 담당자에게 넘기고, 잘못된 질문으로 닫는다. Issue 의 REST 가
 * 부르는 {@link IssueController} 를 같은 사람으로 불러 그 거절과 DTO 를 그대로 싣는다. 모두 앱 전용이다 — 모델에게는 내지 않는다.
 *
 * <p>쓰는 도구는 물음 전에 그 REST 가 거절할 것을 같은 거절로 먼저 던진다. 화면의 건너뛰기는 쓰는 것이 없어 도구가 없다.
 */
public final class McpQuestionTools {

    public static final String LIST = "ListOpenQuestions";
    public static final String GET = "GetIssue";
    public static final String BRANCHES = "ListAnswerBranches";
    public static final String ASSIGNEES = "ListIssueAssignees";
    public static final String ANSWER = "AnswerQuestion";
    public static final String FORWARD = "ForwardQuestion";
    public static final String CLOSE = "CloseWrongQuestion";

    static final String ARG_LABELS = "labels";
    static final String ARG_TEXT = "text";
    static final String ARG_BRANCH = "branchVersionId";
    static final String ARG_ASSIGNEE = "assigneeId";
    static final String ARG_NOTE = "note";
    static final String ARG_REASON = "reason";
    static final String ARG_ISSUE_ID = "issueId";
    // 답·덧말·사유의 상한 — Issue 의 글과 같다.
    static final int TEXT_MAX = 4000;
    // 답하기 화면이 한 번에 싣는 질문의 수와 같다.
    private static final int QUEUE_SIZE_DEFAULT = 20;

    private static final ObjectMapper SCHEMA = JsonMappers.DEFAULT;
    private static final String STATE_OPEN = "OPEN";

    private McpQuestionTools() {}

    // ── 사람·역할 ───────────────────────────────────────────────────────────

    // 읽는 역할이 없는 사람에게는 이 화면이 서지 않는다 — 처리하는 역할이 더 필요한 쓰기는 그 REST 의 거절이 가른다.
    private static boolean readerOpen() {
        return AuthContext.hasAnyRole(IssueService.READERS.toArray(QuviRole[]::new));
    }

    private static boolean canAnswer() {
        return AuthContext.hasRole(QuviRole.SL_EDITOR);
    }

    private static <T> T data(ResponseEntity<SuccessResponse<T>> response) {
        SuccessResponse<T> body = response.getBody();
        return body == null ? null : body.getData();
    }

    // ── 인자 ────────────────────────────────────────────────────────────────

    private static ObjectNode textProperty(ObjectNode properties, String name, String description) {
        ObjectNode property = properties.putObject(name).put("type", "string").put("description", description);
        property.put("maxLength", TEXT_MAX);
        return property;
    }

    private static String text(Map<String, Object> arguments, String name) {
        String value = Strings.blankToNull(McpToolSupport.stringArg(arguments, name));
        if (value != null && value.length() > TEXT_MAX) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "'" + name + "' must be at most " + TEXT_MAX + " characters");
        }
        return value;
    }

    private static String required(Map<String, Object> arguments, String name) {
        String value = text(arguments, name);
        if (value == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + name + "' is required");
        }
        return value.strip();
    }

    private static List<String> labels(Map<String, Object> arguments) {
        Object value = arguments.get(ARG_LABELS);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list) || list.stream().anyMatch(item -> !(item instanceof String))) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_LABELS + "' must be a list of strings");
        }
        List<String> labels = new ArrayList<>();
        list.forEach(item -> labels.add((String) item));
        return labels;
    }

    private static IssueAnswerRequest answerRequest(Map<String, Object> arguments) {
        return new IssueAnswerRequest(labels(arguments), text(arguments, ARG_TEXT),
                McpMyRecordTools.positive(arguments, ARG_BRANCH));
    }

    private static IssueDto openQuestion(IssueController issues, long id) {
        IssueDto issue = data(issues.get(id));
        if (issue == null || issue.question() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Issue #" + id + " is not a Question");
        }
        if (!STATE_OPEN.equals(issue.state()) || issue.question().answer() != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Question #" + id + " is already closed");
        }
        return issue;
    }

    // ── 읽기 ────────────────────────────────────────────────────────────────

    /** 열린 Question — {@code GET /issues?state=OPEN&form=question&sort=created,asc}. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ListTool implements McpScreenTool {

        private final IssueController issues;
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return LIST;
        }

        @Override
        public String description() {
            return "Reads, without changing anything, the open Questions of the person's Universe (Issues the agent opened "
                    + "to ask a person a choice), oldest first, one page at a time. Returns {content, totalElements, "
                    + "canAnswer}: each Question Issue has its id, title, createdBy, createdAt and `question` (header, "
                    + "target, question, options, multiSelect, evidence, answer); canAnswer says whether the person may "
                    + "answer them.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = McpMyRecordTools.pagedSchema();
            ((ObjectNode) schema.get("properties").get(McpMyRecordTools.ARG_SIZE)).put("default", QUEUE_SIZE_DEFAULT);
            return schema;
        }

        @Override
        public boolean openTo(String userId) {
            return readerOpen();
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            McpMyRecordTools.Paging paging = McpMyRecordTools.paging(arguments);
            McpMyRecordTools.requireTheCallsPerson(userId);
            IssuePageDto page = data(issues.list(STATE_OPEN, null, null, null, null, null, "created,asc", "question",
                    false, null, paging.page(), paging.size()));
            ObjectNode out = objectMapper.createObjectNode();
            out.set("content", objectMapper.valueToTree(page == null ? List.of() : page.content()));
            out.put("totalElements", page == null ? 0 : page.total());
            out.put("canAnswer", canAnswer());
            return out;
        }
    }

    /** Issue 하나 — {@code GET /issues/{id}}. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class GetTool implements McpScreenTool {

        private final IssueController issues;
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return GET;
        }

        @Override
        public String description() {
            return "Reads, without changing anything, one Issue of the person's Universe with its body, links and timeline "
                    + "(a Question also has `question` with its evidence and, once answered, the answer received and the "
                    + "the agent run and Branch that came of it). Returns {issue, canAnswer}. An Issue of another Universe or "
                    + "one the person's role does not read is refused as the Issue request refuses it.";
        }

        @Override
        public ObjectNode inputSchema() {
            return McpMyRecordTools.idSchema("The Issue to read — an `id` from " + LIST + ".");
        }

        @Override
        public boolean openTo(String userId) {
            return readerOpen();
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            long id = McpMyRecordTools.id(arguments, LIST);
            McpMyRecordTools.requireTheCallsPerson(userId);
            ObjectNode out = objectMapper.createObjectNode();
            out.set("issue", objectMapper.valueToTree(data(issues.get(id))));
            out.put("canAnswer", canAnswer());
            return out;
        }
    }

    /** 답을 받은 에이전트가 고칠 수 있는 Branch — {@code GET /issues/answer-branches}. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class BranchesTool implements McpScreenTool {

        private final IssueController issues;
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return BRANCHES;
        }

        @Override
        public String description() {
            return "Reads, without changing anything, the open Branches a Question's answer may be recorded with. Returns "
                    + "{branches}: each has versionId, name, createdBy, createdByName and `mine` (the Branch kept "
                    + "for this person's answers).";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = SCHEMA.createObjectNode().put("type", "object");
            schema.putObject("properties");
            schema.put("additionalProperties", false);
            return schema;
        }

        @Override
        public boolean openTo(String userId) {
            return readerOpen();
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            McpMyRecordTools.requireTheCallsPerson(userId);
            return objectMapper.createObjectNode().set("branches", objectMapper.valueToTree(data(issues.answerBranches())));
        }
    }

    /** 담당자 후보 — {@code GET /issues/assignees}. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class AssigneesTool implements McpScreenTool {

        private final IssueController issues;
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return ASSIGNEES;
        }

        @Override
        public String description() {
            return "Reads, without changing anything, the people an Issue may be passed to: those of the Issue's Universe "
                    + "who handle Issues. Returns {assignees}: each has userId and name. Without `issueId` it lists the "
                    + "person's own Universe.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = SCHEMA.createObjectNode().put("type", "object");
            schema.putObject("properties").putObject(ARG_ISSUE_ID).put("type", "integer").put("minimum", 1)
                    .put("description", "The Issue to pass on — an `id` from " + LIST + ".");
            schema.put("additionalProperties", false);
            return schema;
        }

        @Override
        public boolean openTo(String userId) {
            return readerOpen();
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            Long issueId = McpMyRecordTools.positive(arguments, ARG_ISSUE_ID);
            McpMyRecordTools.requireTheCallsPerson(userId);
            return objectMapper.createObjectNode().set("assignees", objectMapper.valueToTree(data(issues.assignees(issueId))));
        }
    }

    // ── 쓰기 ────────────────────────────────────────────────────────────────

    /** 질문에 답한다 — {@code POST /issues/{id}/answer}. 답을 기록하고 닫을 뿐, Semantic Layer 는 고치지 않는다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class AnswerTool implements McpScreenTool {

        private final IssueController issues;
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return ANSWER;
        }

        @Override
        public String description() {
            return "Answers one open Question with picked options and/or a free answer, after the person approves it. The "
                    + "Question closes as Completed and the answer cannot be changed or withdrawn. It is only "
                    + "recorded as the person's, with the given Branch: nothing in the Semantic Layer changes, and an edit "
                    + "from it is a separate act on a Branch. Needs a role that can edit the Semantic Layer. "
                    + "Refused before anyone is asked: a closed or answered Question, a label that "
                    + "is not an option, two labels on a single-pick Question, nothing picked and no free answer, a "
                    + "Question of another Universe, a Branch that is not an open one. Returns {answered, issueId, state}.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = McpMyRecordTools.idSchema("The Question to answer — an `id` from " + LIST + ".");
            ObjectNode properties = (ObjectNode) schema.get("properties");
            properties.putObject(ARG_LABELS).put("type", "array").put("description",
                    "The labels of the options picked, exactly as the Question lists them.")
                    .putObject("items").put("type", "string");
            textProperty(properties, ARG_TEXT, "The free answer. Give this and/or `" + ARG_LABELS + "`.");
            properties.putObject(ARG_BRANCH).put("type", "integer").put("minimum", 1).put("description",
                    "The open Branch recorded with the answer, for an edit made from it later — a `versionId` of "
                    + BRANCHES + ". Without it no Branch is recorded.");
            return schema;
        }

        @Override
        public boolean openTo(String userId) {
            return readerOpen();
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            long id = McpMyRecordTools.id(arguments, LIST);
            IssueAnswerRequest request = answerRequest(arguments);
            McpMyRecordTools.requireTheCallsPerson(userId);
            IssueService.AnswerDraft draft = issues.answerDraft(id, request);
            return McpCard.of(w, w.of("질문 #" + draft.id() + " \"" + draft.title() + "\" 에 아래처럼 답하고 닫습니다.",
                            "Answers Question #" + draft.id() + " \"" + draft.title() + "\" as below and closes it."))
                    .say(w.of("답은 답한 분의 이름으로 기록되고, 질문이 Completed 로 닫힙니다.",
                            "It is recorded as your answer and closes the Question as Completed."))
                    .say(draft.branchVersionId() == null ? null
                            : w.of("고른 Branch 도 답과 함께 기록됩니다.", "The chosen Branch is recorded with it."))
                    .say(w.of("답해도 Semantic Layer 는 바뀌지 않습니다. 이 답으로 고치는 일은 Branch 에서 따로 합니다.",
                            "Nothing in the Semantic Layer changes; an edit from the answer is a separate act on a "
                                    + "Branch."))
                    .warn(w.of("답은 바꾸거나 거둘 수 없습니다.", "The answer cannot be changed or withdrawn."))
                    .line(w.of("선택", "Picked"), String.join(" · ", draft.labels()))
                    .text(w.of("자유 답", "Free answer"), draft.text())
                    .line("Branch", draft.branchVersionId() == null ? null : String.valueOf(draft.branchVersionId()));
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            long id = McpMyRecordTools.id(arguments, LIST);
            IssueAnswerRequest request = answerRequest(arguments);
            McpMyRecordTools.requireTheCallsPerson(userId);
            IssueDto answered = data(issues.answer(id, request));
            ObjectNode out = objectMapper.createObjectNode().put("answered", true);
            out.put("issueId", answered == null ? id : answered.id());
            out.put("state", answered == null ? null : answered.state());
            return out;
        }
    }

    /** 질문을 아는 사람에게 넘긴다 — 담당자를 바꾸고, 덧말이 있으면 댓글로 남긴다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ForwardTool implements McpScreenTool {

        private final IssueController issues;
        private final IssueService issueService;
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return FORWARD;
        }

        @Override
        public String description() {
            return "Passes one open Question to a person who knows the answer, after the person approves it: sets them as "
                    + "the assignee and, when `note` is given, leaves it as a comment. Refused before anyone is asked: an "
                    + "Issue that is not an open Question, an assignee who does not handle Issues in its Universe or who "
                    + "already holds it. If only the note fails, the Question is still passed on. Returns {forwarded, "
                    + "noteFailed?}.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = McpMyRecordTools.idSchema("The Question to pass on — an `id` from " + LIST + ".");
            ObjectNode properties = (ObjectNode) schema.get("properties");
            properties.putObject(ARG_ASSIGNEE).put("type", "string").put("minLength", 1).put("description",
                    "The person to pass it to — a `userId` of " + ASSIGNEES + ".");
            textProperty(properties, ARG_NOTE, "A word for them, left as a comment on the Question.");
            ((ArrayNode) schema.get("required")).add(ARG_ASSIGNEE);
            return schema;
        }

        @Override
        public boolean openTo(String userId) {
            return readerOpen();
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            long id = McpMyRecordTools.id(arguments, LIST);
            String assignee = required(arguments, ARG_ASSIGNEE);
            String note = text(arguments, ARG_NOTE);
            McpMyRecordTools.requireTheCallsPerson(userId);
            IssueDto issue = openQuestion(issues, id);
            issueService.editDraft(issues.requireHandler(), id,
                    new IssueUpdateRequest(null, null, assignee, null, null, null), List.of());
            return McpCard.of(w, w.of("질문 #" + id + " \"" + issue.title() + "\" 을 " + assignee + " 님에게 넘깁니다.",
                            "Passes Question #" + id + " \"" + issue.title() + "\" to " + assignee + "."))
                    .say(w.of("그분이 담당자가 됩니다.", "They become its assignee."))
                    .change("assigneeId", issue.assigneeId(), assignee)
                    .text(w.of("댓글로 남길 덧말", "Note, left as a comment"), note);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            long id = McpMyRecordTools.id(arguments, LIST);
            String assignee = required(arguments, ARG_ASSIGNEE);
            String note = text(arguments, ARG_NOTE);
            McpMyRecordTools.requireTheCallsPerson(userId);
            issues.update(id, new IssueUpdateRequest(null, null, assignee, null, null, null));
            ObjectNode out = objectMapper.createObjectNode().put("forwarded", true);
            if (note != null) {
                // 넘긴 것이 결과다 — 덧말만 실패하면 질문은 이미 그 사람의 것이라 되돌리지 않고 까닭을 싣는다.
                try {
                    issues.comment(id, new IssueCommentRequest(note));
                } catch (RuntimeException e) {
                    out.put("noteFailed", McpToolSupport.errorText(e));
                }
            }
            return out;
        }
    }

    /** 잘못된 질문을 Not planned 로 닫는다 — 사유는 댓글로 남는다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class CloseTool implements McpScreenTool {

        private final IssueController issues;
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return CLOSE;
        }

        @Override
        public String description() {
            return "Closes one open Question that is wrong as Not planned, after the person approves it; the reason is left "
                    + "as a comment. The agent does not edit anything from it. Refused before anyone is asked: an Issue that "
                    + "is not an open Question, an empty reason, a role that does not handle Issues. Returns {closed}.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = McpMyRecordTools.idSchema("The Question to close — an `id` from " + LIST + ".");
            textProperty((ObjectNode) schema.get("properties"), ARG_REASON, "Why the Question is wrong.")
                    .put("minLength", 1);
            ((ArrayNode) schema.get("required")).add(ARG_REASON);
            return schema;
        }

        @Override
        public boolean openTo(String userId) {
            return readerOpen();
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            long id = McpMyRecordTools.id(arguments, LIST);
            String reason = required(arguments, ARG_REASON);
            McpMyRecordTools.requireTheCallsPerson(userId);
            IssueDto issue = openQuestion(issues, id);
            issues.requireHandler();
            return McpCard.of(w, w.of("질문 #" + id + " \"" + issue.title() + "\" 을 잘못된 질문으로 닫습니다.",
                            "Closes Question #" + id + " \"" + issue.title() + "\" as wrong."))
                    .say(w.of("Not planned 로 닫히고 에이전트는 아무것도 고치지 않습니다.",
                            "It closes as Not planned and the agent edits nothing."))
                    .change("state", CardValue.code("state", STATE_OPEN), CardValue.code("state", "CLOSED"))
                    .text(w.of("댓글로 남길 사유", "Reason, left as a comment"), reason);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            long id = McpMyRecordTools.id(arguments, LIST);
            String reason = required(arguments, ARG_REASON);
            McpMyRecordTools.requireTheCallsPerson(userId);
            issues.close(id, new IssueCloseRequest("NOT_PLANNED", reason, null));
            return objectMapper.createObjectNode().put("closed", true);
        }
    }
}
