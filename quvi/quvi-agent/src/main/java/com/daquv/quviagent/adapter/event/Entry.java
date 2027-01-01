package com.daquv.quviagent.adapter.event;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.daquv.quviagent.adapter.UserQuestion;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Workflow 의 기록 하나 — 말({@link Message}) 또는 단계({@link Node}). {@link Task} 는 서브에이전트({@code delegate})가,
 * {@link Confirmation} 은 릴레이가 낸다.
 */
public sealed interface Entry {

    String id();

    /** 사람이나 에이전트의 말 — 그 Workflow 의 글로 남는다. */
    sealed interface Message extends Entry {
    }

    /** Workflow 의 한 단계 — Node 로 남는다. */
    sealed interface Node extends Entry {
    }

    /** 사람이 답하거나 승인하는 카드 — 한 사람에게 함께 서 있는 카드끼리 겹치지 않는 번호를 단다. 저장소가 처음 쓸 때 정한다. */
    sealed interface Numbered extends Node {

        /** 번호. 아직 정하지 않았거나 번호를 두기 전의 카드면 null */
        String no();

        Numbered withNo(String no);
    }

    record AgentMessage(String id, String text) implements Message {
    }

    /**
     * 도구 호출 하나.
     *
     * @param state      {@code running | completed | failed}
     * @param result     끝난 뒤의 결과 글. 시작 때는 null
     * @param startedAt  도구를 부르기 직전의 시각. 시작·끝 이벤트가 같은 값을 싣고, 돌고 있는 동안의 경과는 이 시각에서 센다
     * @param endedAt    끝난 시각. 시작 때는 null
     * @param errorCode  실패한 호출의 오류 코드({@code ToolResponse} 봉투의 code). 성공이거나 시작 때는 null
     * @param stopReason 이 호출이 끝까지 가지 못하고 끊긴 까닭 — {@code person | timeout}. 끊기지 않았으면 null
     * @param parentId   서브에이전트가 부른 도구면 그 {@link Task} 의 id. 부모의 도구면 null
     * @param tables     결과가 결과 표면 그 좌표와 머리, 결과에 나온 순서대로. 없으면 빈 목록 — 행은 싣지 않는다
     * @param sql        도구가 SQL 을 받는다고 밝힌 인자({@code contentMediaType: application/sql})의 값. 없으면 null
     * @param screen     이 호출의 결과를 그리는 MCP Apps 화면({@code _meta.ui.resourceUri})의 주소. 결과는 싣지 않는다 — 화면이 보는 사람의
     *                   신원으로 같은 인자로 도구를 다시 불러 읽는다. 없으면 null
     * @param resultKept 이 호출의 결과를 Tool Screen 이 그리도록 따로 두었으면 true, 아니면 null. 결과는 싣지 않는다
     */
    record ToolCall(String id, String name, Map<String, Object> arguments, String state, String result,
                    Instant startedAt, Instant endedAt, String errorCode, String stopReason, String parentId,
                    List<ResultTable> tables, String sql, String screen, Boolean resultKept)
            implements Node {

        public ToolCall {
            tables = tables == null ? List.of() : List.copyOf(tables);
        }

        public ToolCall(String id, String name, Map<String, Object> arguments, String state, String result,
                        Instant startedAt, Instant endedAt, String errorCode, String stopReason, String parentId,
                        List<ResultTable> tables, String sql, String screen) {
            this(id, name, arguments, state, result, startedAt, endedAt, errorCode, stopReason, parentId, tables, sql,
                    screen, null);
        }

        public ToolCall(String id, String name, Map<String, Object> arguments, String state, String result,
                        Instant startedAt, Instant endedAt, String errorCode, String stopReason, String parentId,
                        List<ResultTable> tables, String sql) {
            this(id, name, arguments, state, result, startedAt, endedAt, errorCode, stopReason, parentId, tables, sql,
                    null);
        }

        public ToolCall(String id, String name, Map<String, Object> arguments, String state, String result,
                        Instant startedAt, Instant endedAt, String errorCode, String stopReason, String parentId,
                        List<ResultTable> tables) {
            this(id, name, arguments, state, result, startedAt, endedAt, errorCode, stopReason, parentId, tables, null);
        }

        public ToolCall(String id, String name, Map<String, Object> arguments, String state, String result,
                        Instant startedAt, Instant endedAt, String errorCode, String stopReason) {
            this(id, name, arguments, state, result, startedAt, endedAt, errorCode, stopReason, null);
        }

        public ToolCall(String id, String name, Map<String, Object> arguments, String state, String result,
                        Instant startedAt, Instant endedAt, String errorCode, String stopReason, String parentId) {
            this(id, name, arguments, state, result, startedAt, endedAt, errorCode, stopReason, parentId, List.of());
        }

        public ToolCall withParent(String taskId) {
            return new ToolCall(id, name, arguments, state, result, startedAt, endedAt, errorCode, stopReason,
                    taskId, tables, sql, screen, resultKept);
        }

        public ToolCall withTables(List<ResultTable> found) {
            return new ToolCall(id, name, arguments, state, result, startedAt, endedAt, errorCode, stopReason,
                    parentId, found, sql, screen, resultKept);
        }

        public ToolCall withSql(String statement) {
            return new ToolCall(id, name, arguments, state, result, startedAt, endedAt, errorCode, stopReason,
                    parentId, tables, statement, screen, resultKept);
        }

        public ToolCall withScreen(String resourceUri) {
            return new ToolCall(id, name, arguments, state, result, startedAt, endedAt, errorCode, stopReason,
                    parentId, tables, sql, resourceUri, resultKept);
        }

        public ToolCall withResultKept(boolean kept) {
            return new ToolCall(id, name, arguments, state, result, startedAt, endedAt, errorCode, stopReason,
                    parentId, tables, sql, screen, kept ? Boolean.TRUE : null);
        }
    }

    /**
     * quvi-data 의 결과 표 하나를 가리키는 좌표와 표의 머리 — 화면이 펼칠 때 보는 사람의 신원으로 그 좌표를 다시 읽는다.
     *
     * <p>계약: 행을 담지 않는다. 행은 펼칠 때마다 quvi-data 가 그 사람의 Access Rule·Masking 으로 다시 낸다.
     *
     * @param workflowId quvi-data 의 Workflow id — 이 agent 의 Workflow 가 아니다
     * @param index      그 Workflow 의 몇 번째 결과
     * @param rowCount   만든 사람이 받은 때의 행 수. 모르면 null
     * @param more       만든 사람이 받은 때 소스가 행을 더 가졌다
     * @param labels     {@code columns} 와 같은 자리의 표시 이름 — 없는 자리는 null
     * @param types      {@code columns} 와 같은 자리의 형 — 없는 자리는 null
     * @param sql        데이터 에이전트가 쓴 문장(Access Rule 을 넣기 전) — 넣은 뒤의 문장은 규칙을 드러내므로 오지 않는다
     * @param error      실패한 항목의 한 줄. 실패한 항목은 펼칠 표가 없고 열도 없다 — 답이 시도한 SQL 을 실패까지 다 보이려고 남긴다
     * @param accessRules 만든 사람의 요청에 들어간 Access Rule 의 사용자용 사본(Semantic Table·종류·설명) — 그 사람의 것이다
     * @param downloads  quvi-data 가 쓴 그대로의 파일 링크(형식 → URL). 없으면 null
     */
    record ResultTable(String workflowId, int index, List<String> columns, Integer rowCount, boolean more,
                       List<String> labels, List<String> types, boolean largeResult, String name, String sql,
                       String notRerunnable, String error, Map<String, Object> queryBreakdown,
                       List<Map<String, Object>> accessRules, Map<String, Object> downloads) {

        public ResultTable {
            columns = columns == null ? List.of() : List.copyOf(columns);
            // 라벨·형은 자리마다 없을 수 있다 — List.copyOf 는 null 을 받지 않는다.
            labels = labels == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(labels));
            types = types == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(types));
            accessRules = accessRules == null ? List.of() : List.copyOf(accessRules);
        }

        public ResultTable(String workflowId, int index, List<String> columns, Integer rowCount, boolean more) {
            this(workflowId, index, columns, rowCount, more, null, null, false, null, null, null, null, null, null,
                    null);
        }

        public boolean failed() {
            return error != null;
        }
    }

    /**
     * 사람에게 묻는 질문. 답이 {@code answer} 로 올 때까지 같은 턴이 멈춘다.
     *
     * @param prompt    질문을 글로 푼 것 — 구조를 그리지 못하는 쪽이 이 글만으로 묻는다
     * @param questions 질문 카드가 그리는 질문들. 어댑터가 구조를 주지 못했으면(MCP 서버의 elicitation) 빈 목록
     * @param answer    질문 카드로 받은 답의 글. 답 전이거나 사람이 입력창에 친 말로 답했으면 null(그 말은 따로 남는다)
     * @param async     턴이 답을 기다리지 않는다 — 처음부터 끝난 항목으로 오고, 턴이 끝난 뒤에도 답할 수 있으며 답은 사람의 다음 말로
     *                  간다. 이때 {@code answer} 는 그 말이고, null 이면 아직 답하지 않았다. 턴이 기다리던 질문도 사람이 답하지 않고 다른
     *                  말을 하면 이렇게 된다
     * @param no        이 카드를 말로 짚는 번호({@link Numbered})
     */
    record Question(String id, String prompt, List<String> options, boolean allowFreeText,
                    List<UserQuestion> questions, String answer, boolean async, String no) implements Numbered {

        public Question {
            options = options == null ? List.of() : options;
            questions = questions == null ? List.of() : questions;
        }

        public Question(String id, String prompt, List<String> options, boolean allowFreeText,
                        List<UserQuestion> questions, String answer, boolean async) {
            this(id, prompt, options, allowFreeText, questions, answer, async, null);
        }

        public Question(String id, String prompt, List<String> options, boolean allowFreeText,
                        List<UserQuestion> questions, String answer) {
            this(id, prompt, options, allowFreeText, questions, answer, false);
        }

        public Question(String id, String prompt, List<String> options, boolean allowFreeText) {
            this(id, prompt, options, allowFreeText, List.of(), null);
        }

        public Question answered(String text) {
            return new Question(id, prompt, options, allowFreeText, questions, text, async, no);
        }

        /** 같은 질문을 턴이 기다린 모양으로 — 답을 카드에 실어 보일 때 쓴다. */
        public Question waitedOn() {
            return new Question(id, prompt, options, allowFreeText, questions, answer, false, no);
        }

        /** 답을 받지 못했고 턴은 더 기다리지 않는다 — 카드는 열린 채 남는다. */
        public Question leftOpen() {
            return new Question(id, prompt, options, allowFreeText, questions, null, true, no);
        }

        @Override
        public Question withNo(String newNo) {
            return new Question(id, prompt, options, allowFreeText, questions, answer, async, newNo);
        }
    }

    /**
     * @param joined      도는 턴에 보탠 말이면 true
     * @param authorId    말한 사람의 키. 모르면 null — 저장소가 턴을 일으킨 사람으로 채운다
     * @param attachments 이 말과 함께 보낸 작업 공간의 파일 — 말풍선 아래의 칩이다
     * @param spoken      보이스로 한 부탁이면 에이전트에게만 함께 간 것(표시·말한 그대로·화면의 자료). 사람에게 보이는 자리에는
     *                    {@code text} 만 쓴다. 친 말이면 null
     */
    record UserMessage(String id, String text, boolean joined, String authorId, List<Attached> attachments, String spoken)
            implements Message {

        public UserMessage(String id, String text, boolean joined) {
            this(id, text, joined, null);
        }

        public UserMessage(String id, String text, boolean joined, String authorId) {
            this(id, text, joined, authorId, List.of());
        }

        public UserMessage(String id, String text, boolean joined, String authorId, List<Attached> attachments) {
            this(id, text, joined, authorId, attachments, null);
        }

        public UserMessage {
            attachments = attachments == null ? List.of() : List.copyOf(attachments);
        }

        public UserMessage withAuthor(String author) {
            return new UserMessage(id, text, joined, author, attachments, spoken);
        }

        public UserMessage withSpoken(String shown, String with) {
            return new UserMessage(id, shown, joined, authorId, attachments, with);
        }

        /** 에이전트가 받은 글 — 에이전트에게 다시 건넬 때는 {@code text} 가 아니라 이것이다. */
        public String whole() {
            return spoken == null ? text : text + "\n\n" + spoken;
        }
    }

    /** 말과 함께 보낸 파일 하나. {@code sizeBytes} 는 모르면 null. */
    record Attached(String name, Long sizeBytes) {
    }

    /**
     * 시스템의 말 — 사람도 에이전트도 하지 않은 한 줄이다. 턴에 속하지 않고, 화면이 읽는 사람의 언어로 짓는다.
     *
     * @param code      {@code trigger.failed | trigger.off | agent.said | ask.asked | account.full}
     * @param source    무엇의 일인가 — 트리거의 이름, {@code agent.said} 면 그 말을 한 대화의 제목(자기 대화에 한 말이면 null),
     *                  {@code ask.asked} 면 누구의 에이전트가 물었는지. {@code account.full} 이면 null
     * @param detail    까닭 한 줄, {@code agent.said} 면 그 말, {@code account.full} 이면 받는 사람의 언어로 지은 글. 없으면 null
     * @param sessionId {@code agent.said} 를 한 대화 — {@code source} 와 함께만 있다. 그 대화는 지워졌을 수 있다
     */
    record SystemMessage(String id, String code, String source, String detail, String sessionId) implements Message {

        public SystemMessage(String id, String code, String source, String detail) {
            this(id, code, source, detail, null);
        }

        /** 에이전트가 {@code CallHuman} 으로 사람에게 한 말. */
        public static final String AGENT_SAID = "agent.said";

        /** 다른 사람의 에이전트가 이 사람에게 물었다 — 그 카드가 이 대화에 선다. */
        public static final String ASKED = "ask.asked";

        public static final String TRIGGER_FAILED = "trigger.failed";
        public static final String TRIGGER_OFF = "trigger.off";

        /** Claude 계정이 가득 차 대화를 옮겼거나 옮길 곳이 없다 — System Admin 에게 하는 말. */
        public static final String ACCOUNT_FULL = "account.full";
    }

    /**
     * 사람이 보이스와 나눈 말, 또는 보이스가 받아적은 회의의 한 토막 — 턴에 속하지 않고, 말이 이어지는 동안 같은 id 로 길어진다.
     * {@code authorId} 는 보이스를 켠 사람이다.
     */
    record VoiceTalk(String id, List<Line> lines, String authorId) implements Message {

        public static final String BY_PERSON = "person";
        public static final String BY_VOICE = "voice";
        /** 회의를 기록하는 동안 마이크에 들린 말 — 누가 했는지는 모른다. */
        public static final String BY_ROOM = "room";
        /** 그동안 이 PC 의 다른 프로그램이 낸 말 — 화상회의의 상대방이다. */
        public static final String BY_FAR = "far";
        /** 말이 아니라, 그때 회의 화면에 새로 뜬 것의 그림 — 글은 대화의 작업 공간에 있는 파일의 이름이다. */
        public static final String BY_PICTURE = "picture";
        /** 말이 아니라, 받아적지 못한 동안이 있었다는 표시. */
        public static final String BY_GAP = "gap";

        public VoiceTalk {
            lines = List.copyOf(lines);
        }

        /**
         * @param by {@link #BY_PERSON} | {@link #BY_VOICE} | {@link #BY_ROOM} | {@link #BY_FAR} |
         * {@link #BY_PICTURE} | {@link #BY_GAP}
         * @param at 그 말이 시작된 때(epoch ms, 화면의 시계)
         */
        public record Line(String by, String text, long at) {
        }
    }

    record Compaction(String id, int beforeMessages, int afterMessages, String summary) implements Node {
    }

    /**
     * 데이터 서버가 값을 채운 문장 하나(결과를 카드로 그리는 도구) — 답 글의 {@code [[data_response:id]]} 자리에 카드로 선다.
     *
     * @param parts  문장의 조각과 각 값을 낸 식. 없으면 null
     * @param tables 값을 낸 표. 없으면 null
     */
    record DataResponse(String id, String text, JsonNode parts, JsonNode tables) implements Node {
    }

    /**
     * 턴 안의 실패 한 줄 — 어느 쪽({@code side})의 무엇({@code source})이 왜({@code reason}) 실패했는지. 키·토큰·응답 본문은 싣지
     * 않는다.
     *
     * @param side      {@code llm | mcp | turn | orchestrator}
     * @param source    {@code llm} 이면 provider({@code vllm}·{@code gpt} …), {@code mcp} 면 MCP Server 의 host,
     *                  {@code turn} 이면 오류 ID(그 턴의 Workflow id), {@code orchestrator} 면 지금 설 수 없는 것의 계약 이름
     * @param reason    {@code auth | rate_limit | timeout | context_overflow | connection | provider | other}, {@code orchestrator}
     *                  면 {@code moved | out_of_memory | silence | provider | other}, {@code sandbox} 면
     *                  {@code background_ended | background_ended_by_reopening | file_too_large | file_not_kept | file_unreadable |
     *                  file_changed_by_person | files_unavailable | started_over}
     * @param status    상대가 준 HTTP status. 없으면 null
     * @param continued 턴이 이 실패를 넘어 계속했다 — false 면 이 실패로 턴이 끝났다
     * @param detail    LLM 이 4xx 로 거절하며 적은 사유 한 줄, {@code orchestrator} 면 이어 받은 것의 계약 이름({@code moved})이나 턴을 끝낸 말 한 줄 — 없거나 읽을 수 없으면 null
     */
    record Failure(String id, String side, String source, String reason, Integer status, boolean continued,
                   String detail) implements Node {

        public Failure(String id, String side, String source, String reason, Integer status, boolean continued) {
            this(id, side, source, reason, status, continued, null);
        }

        public static final String SIDE_LLM = "llm";
        public static final String SIDE_MCP = "mcp";
        public static final String SIDE_TURN = "turn";
        public static final String SIDE_ORCHESTRATOR = "orchestrator";
        public static final String SIDE_SANDBOX = "sandbox";
    }

    /** 이 턴이 만들거나 바꾼 결과 파일 — 이름은 작업 공간 기준({@code outputs/…}). */
    record File(String id, String name, long sizeBytes) implements Node {
    }

    /**
     * 이 Workflow 의 작업 계획 — {@code UpdatePlan} 이 부를 때마다 같은 id 로 목록 전체를 다시 낸다(화면은 id 로 바꿔 끼운다).
     *
     * @param id {@code plan-<workflowId>} — Workflow 하나에 하나
     */
    record Plan(String id, List<Todo> todos) implements Node {

        public Plan {
            todos = todos == null ? List.of() : List.copyOf(todos);
        }
    }

    /** @param status {@code pending | in_progress | completed} */
    record Todo(String content, String status) {
    }

    /**
     * 화면의 Canvas 에 탭 하나를 열어 달라는 요청 — 열었는지는 모른다.
     *
     * @param name   작업 공간의 파일({@code outputs/…}). {@code answer} 면 탭의 제목이다
     * @param answer 답을 보일 탭이면 true, 아니면 null — 글은 싣지 않는다, 화면이 대화의 답을 그대로 그린다
     * @param of     그 답의 턴. 이 턴의 답이면 null
     */
    record Canvas(String id, String name, Boolean answer, String of) implements Node {

        public static Canvas file(String id, String name) {
            return new Canvas(id, name, null, null);
        }

        public static Canvas answer(String id, String title, String of) {
            return new Canvas(id, title, true, of);
        }
    }

    /**
     * 사람의 브라우저가 Canvas 를 재거나({@code look}) 조종하거나({@code control}) 선 탭을 알리거나({@code tabs}) 띄워 둔 앱의 동작을 불러({@code app}) 같은 턴에
     * 답하기를 기다리는 요청. 답이
     * {@code answer} 로 오면 끝난다.
     *
     * @param name    {@code look} 이 볼 작업 공간의 페이지, {@code control} 이 앞에 있어야 한다고 보는 탭. 없으면 앞에 있는 탭
     * @param actions 검사를 지난 입력 — 화면이 그대로 실행한다
     * @param waitMs  답을 기다리는 시간(ms) — 화면은 이 안에서만 일한다. 이 값이 없던 때 저장된 요청은 null
     */
    record CanvasLook(String id, String mode, String name, List<Map<String, Object>> actions, Long waitMs) implements Node {

        public static final String LOOK = "look";
        public static final String CONTROL = "control";
        public static final String TABS = "tabs";
        /** 이 말을 보낸 화면이 띄운 저장된 앱에게 한다 — 대화 화면의 Canvas 는 답하지 않는다. */
        public static final String APP = "app";
        /** 사람의 화면에 지금 무엇이 있는지 — Canvas 가 없는 화면도 답한다. {@code actions} 가 있으면 이 턴의 말을 한 페이지만, 그것을 하고 답한다. */
        public static final String SCREEN = "screen";
        /** {@code screen} 의 {@code name} — 데스크톱 앱의 창에 뜬 PC 의 이름까지 답해도 된다. 없으면 빼고 답한다. */
        public static final String WITH_PC_NAMES = "pc-names";

        public CanvasLook {
            actions = actions == null ? List.of() : List.copyOf(actions);
        }
    }

    /** 끝난 턴 뒤에 사람이 이어 물을 만한 질문 — 0~3 개. */
    record FollowUps(String id, List<String> questions) implements Node {

        public FollowUps {
            questions = questions == null ? List.of() : List.copyOf(questions);
        }
    }

    /**
     * 서브에이전트 하나, 또는 도구 호출이 백그라운드에 남긴 일 하나({@code kind}).
     *
     * @param state    {@code run | ok | fail | stopped} (계약 v0 의 task state)
     * @param parentId 이 서브에이전트를 낳은 부모의 {@code delegate} 도구 호출 Node 의 id
     * @param lastTool 서브에이전트가 마지막으로 부른 도구 이름. 아직 부른 적이 없으면 null
     * @param kind     {@link #BACKGROUND} 면 {@code parentId} 의 호출이 돌아온 뒤에도 도는 그 호출의 일(셸 명령 등). 서브에이전트면 null
     */
    record Task(String id, String title, String state, String parentId, String lastTool, String kind) implements Node {

        public static final String BACKGROUND = "background";

        public Task(String id, String title, String state, String parentId, String lastTool) {
            this(id, title, state, parentId, lastTool, null);
        }

        public Task(String id, String title, String state, String parentId) {
            this(id, title, state, parentId, null, null);
        }

        public Task withState(String newState) {
            return new Task(id, title, newState, parentId, lastTool, kind);
        }
    }

    /**
     * 쓰기 확인 — 사람이 승인하기 전까지 도구 호출이 멈춘다. 상태가 바뀔 때마다 같은 id 로 다시 낸다.
     *
     * <p>계약: {@code summary} 는 quvi-data 가 선언한 글이다(내장 쓰기면 이 agent 가 선언한 글 — 쓸 것과 지금 값·새 값, {@code origin} 은
     * 늘 {@code declared}) — 모델의 설명이 들어가지 않는다. 모델이 쓴 설명은 {@code modelNote} 에 따로 있고 승인의 근거가 아니다.
     *
     * @param rowCap    선언된 행 상한. 선언이 없으면 null
     * @param expiresAt 만료 시각(epoch millis)
     * @param state     {@code waiting | approved | rejected | expired | cancelled | done}
     * @param modelNote 모델이 쓴 설명(origin {@code model}). 없으면 빈 목록
     * @param changes   바뀌는 항목의 지금 값과 새 값. 비밀 항목은 값 대신 표지다. 없으면 빈 목록
     * @param warning   누르기 전에 읽어야 할 한 줄. 없으면 null
     * @param secretFields 사람이 카드 안에서 쳐 넣을 비밀 칸의 이름 — 값은 이 항목에 없다
     * @param form      사람이 카드에서 채울 칸의 틀({@code properties}·{@code required}) — 서버가 낸 form 을 옮긴 것이고 채운 값은 이
     *                  항목에 없다. 없으면 null
     * @param page      사람이 비밀을 치고 정하는 quring 의 페이지(경로와 query). 없으면 null
     * @param preview   카드에 함께 설 화면을 받을 자리. 없으면 null
     * @param arguments 부를 도구의 인자, 하나에 한 줄 — quring 이 스스로 묻는 카드에만 있다. 줄이지 않은 전부다
     * @param no        이 카드를 말로 짚는 번호({@link Numbered})
     * @param sections  바뀌는 칸은 아니지만 알고 눌러야 하는 것. 없으면 빈 목록
     * @param source    묻는 서버의 등록된 이름과 host. 이 agent 의 쓰기면 null
     * @param secretNames 비밀 칸 이름 → 사람이 읽는 이름. 없으면 빈 맵
     */
    record Confirmation(String id, String tool, List<String> summary, Integer rowCap, long expiresAt, String state,
                        List<String> modelNote, List<Change> changes, String warning, List<String> secretFields,
                        Map<String, Object> form, Message message, String page, Preview preview,
                        List<String> arguments, String no, List<Section> sections, String source,
                        Map<String, String> secretNames)
            implements Numbered {

        /**
         * 아직 붙지 않은 Tool Screen 을 카드에 그리려고 화면이 댈 자리 — 호출 하나의 화면을 받을 때와 같은 세 값이다. 턴을 연 사람만 받는다.
         *
         * @param summary 화면이 그려져 있는 동안 카드의 {@code summary} 대신 보일 줄. 없으면 null
         */
        public record Preview(String sessionId, String workflowId, String callId, List<String> summary) {

            public Preview(String sessionId, String workflowId, String callId) {
                this(sessionId, workflowId, callId, null);
            }
        }

        public static final String ORIGIN_DECLARED = "declared";
        public static final String ORIGIN_MODEL = "model";

        /**
         * 한 항목의 지금 값과 새 값 — 저장된 그대로다.
         *
         * @param shown 사람이 읽는 이름과 값. 이 칸이 없던 때에 남은 기록이면 null
         * @param kept  바뀌지 않는 항목
         */
        public record Change(String target, String from, String to, Picture picture, Map<String, Object> edit, Shown shown,
                             boolean kept) {
        }

        /**
         * @param rawFrom 옮긴 말이 가리는 저장된 값. 가리는 것이 없으면 null
         * @param rawTo   {@code rawFrom} 과 같다 — 새 값
         */
        public record Shown(String name, String from, String to, String rawFrom, String rawTo) {
        }

        /** @param text 줄바꿈까지 그대로 보일 글. {@code items} 가 있으면 null */
        public record Section(String name, List<String> items, String text) {

            public Section {
                items = items == null ? List.of() : List.copyOf(items);
            }
        }

        /**
         * 그림을 바꾸는 항목 — 카드가 지금 그림과 새 그림을 나란히 그린다.
         *
         * @param field 이 그림의 칸 이름 — 그림을 받거나 올릴 때 댄다
         * @param now   지금 걸린 그림의 저장된 이름. 제품의 첫 그림이면 null
         * @param then  새 그림이 이미 저장된 것이면 그 이름. 아니면 null
         * @param pick  새 그림이 이 카드의 것이면 {@code given}(대화의 파일), 사람이 골라야 하면 {@code wanted}. 제품의 첫 그림이나 저장된
         *              것으로 돌아가면 null
         */
        public record Picture(String field, String now, String then, String pick) {

            public static final String GIVEN = "given";
            public static final String WANTED = "wanted";
        }

        /**
         * 방에 보낼 메시지 — 카드가 받는 쪽·본문·첨부를 그대로 보인다.
         *
         * @param to       받는 사람의 이름이나 방의 이름
         * @param kind     {@code direct | group | notice}
         * @param personId 1:1 의 상대. 그 밖은 null
         * @param result   누른 뒤의 끝 — {@code sent | failed}. 그 전에는 null
         * @param replyTo  답장이면 카드를 띄울 때의 원본. 아니면 null
         */
        public record Message(String to, String kind, String personId, String text, List<Attachment> files,
                              String result, Original replyTo) {

            public static final String SENT = "sent";
            public static final String FAILED = "failed";

            public Message {
                files = files == null ? List.of() : List.copyOf(files);
            }

            public Message withText(String newText) {
                return new Message(to, kind, personId, newText, files, result, replyTo);
            }

            public Message ended(boolean sent) {
                return new Message(to, kind, personId, text, files, sent ? SENT : FAILED, replyTo);
            }
        }

        /**
         * 답장할 원본의 첫 줄.
         *
         * @param text  파일만 보낸 말이면 null
         * @param files 원본에 실린 파일 수. 없으면 null
         */
        public record Original(String author, String text, Integer files) {
        }

        /** @param name 작업 공간의 파일 이름 */
        public record Attachment(String name, long size) {
        }

        public Confirmation {
            summary = summary == null ? List.of() : List.copyOf(summary);
            modelNote = modelNote == null ? List.of() : List.copyOf(modelNote);
            changes = changes == null ? List.of() : List.copyOf(changes);
            secretFields = secretFields == null ? List.of() : List.copyOf(secretFields);
            form = form == null || form.isEmpty() ? null : form;
            arguments = arguments == null ? List.of() : List.copyOf(arguments);
            sections = sections == null ? List.of() : List.copyOf(sections);
            secretNames = secretNames == null ? Map.of() : secretNames;
        }

        public Confirmation(String id, String tool, List<String> summary, Integer rowCap, long expiresAt, String state,
                            List<String> modelNote, List<Change> changes, String warning, List<String> secretFields,
                            Map<String, Object> form, Message message, String page, Preview preview) {
            this(id, tool, summary, rowCap, expiresAt, state, modelNote, changes, warning, secretFields, form, message, page,
                    preview, null);
        }

        public Confirmation(String id, String tool, List<String> summary, Integer rowCap, long expiresAt, String state,
                            List<String> modelNote, List<Change> changes, String warning, List<String> secretFields,
                            Map<String, Object> form, Message message, String page, Preview preview,
                            List<String> arguments) {
            this(id, tool, summary, rowCap, expiresAt, state, modelNote, changes, warning, secretFields, form, message, page,
                    preview, arguments, null, null, null, null);
        }

        public Confirmation(String id, String tool, List<String> summary, Integer rowCap, long expiresAt, String state,
                            List<String> modelNote, List<Change> changes, String warning, List<String> secretFields) {
            this(id, tool, summary, rowCap, expiresAt, state, modelNote, changes, warning, secretFields, null, null, null,
                    null);
        }

        public Confirmation(String id, String tool, List<String> summary, Integer rowCap, long expiresAt, String state,
                            List<String> modelNote, List<Change> changes, String warning, List<String> secretFields,
                            Map<String, Object> form) {
            this(id, tool, summary, rowCap, expiresAt, state, modelNote, changes, warning, secretFields, form, null, null,
                    null);
        }

        public Confirmation(String id, String tool, List<String> summary, Integer rowCap, long expiresAt, String state,
                            List<String> modelNote) {
            this(id, tool, summary, rowCap, expiresAt, state, modelNote, null, null, null);
        }

        /** 카드의 글 전부 — 묻는 말과 부를 인자. */
        public String asked() {
            return String.join("\n", Stream.concat(summary.stream(), arguments.stream()).toList());
        }

        /** {@code summary} 의 출처 — 늘 선언이다. */
        public String origin() {
            return ORIGIN_DECLARED;
        }

        @Override
        public Confirmation withNo(String newNo) {
            return new Confirmation(id, tool, summary, rowCap, expiresAt, state, modelNote, changes, warning,
                    secretFields, form, message, page, preview, arguments, newNo, sections, source, secretNames);
        }

        public Confirmation withState(String newState) {
            return new Confirmation(id, tool, summary, rowCap, expiresAt, newState, modelNote, changes, warning,
                    secretFields, form, message, page, preview, arguments, no, sections, source, secretNames);
        }

        public Confirmation withChanges(List<Change> newChanges) {
            return new Confirmation(id, tool, summary, rowCap, expiresAt, state, modelNote, newChanges, warning,
                    secretFields, form, message, page, preview, arguments, no, sections, source, secretNames);
        }

        public Confirmation withMessage(Message newMessage) {
            return new Confirmation(id, tool, summary, rowCap, expiresAt, state, modelNote, changes, warning,
                    secretFields, form, newMessage, page, preview, arguments, no, sections, source, secretNames);
        }
    }
}
