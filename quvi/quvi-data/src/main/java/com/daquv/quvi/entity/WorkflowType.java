package com.daquv.quvi.entity;

import java.util.List;
import java.util.Locale;

/**
 * {@link Workflow#workflowType} 컬럼 어휘. 진입 시점에 한 번 박히는 분류 (per-workflow row).
 *
 * <p>실행 분기 키 ({@code Nl2sqlInternalOptions.workflowType}, per-LLM-call — report 소비) 와
 * 별개 채널 — 이름이 같지만 의미·라이프스코프가 다르다(이건 DB 영속 컬럼).
 */
public final class WorkflowType {
    private WorkflowType() {}

    /** 외부 {@code /nl2sql} API direct caller. */
    public static final String NL2SQL = "NL2SQL";

    /**
     * 밖의 MCP client 가 데이터 표면 {@code AskData} 로 연 사람의 질의. quvi-data 자신의 Orchestrator 가 같은 문으로 맡긴 질문은 부모
     * turn 밑의 {@link #NL2SQL} 이다. 이 값이 생기기 전에 연 turn 은 {@link #NL2SQL} 로 남아 있다(배포된 행은 고치지 않는다).
     */
    public static final String MCP = "MCP";

    /** 사람이 던진 질의의 진입 유형. 이 칸이 생기기 전의 행(null)도 사람의 질의다 — {@link #isUserQuestion}. */
    public static final List<String> USER_QUESTION = List.of(NL2SQL, MCP);

    public static boolean isUserQuestion(String type) {
        return type == null || USER_QUESTION.contains(type);
    }

    /** 콘솔 agent 의 admin orchestrator — TUI 전용. */
    public static final String QUVI_BOT = "QUVI_BOT";

    /** agent 가 Eval Case 를 돌리던 때 단건 SQL 평가용으로 만든 NL2SQL Workflow — 옛 기록이 남아 있어 읽는다. */
    public static final String BOT_TEST = "BOT_TEST";

    /** Admin UI eval 가 트리거한 단건 SQL 평가용 NL2SQL Workflow. */
    public static final String EVAL = "EVAL";

    /** Agent Test 시절의 {@link #EVAL} 값 — 저장된 행은 기동 보정이 옮겼고, 이 이름으로 걸러 달라는 옛 요청(북마크한 Trace 주소·도구 인자)만 받는다. */
    public static final String FORMER_EVAL = "AGENT_TEST";

    /** 옛 진입 유형 이름이면 지금 이름, 아니면 받은 그대로. */
    public static String current(String type) {
        return type != null && FORMER_EVAL.equals(type.trim().toUpperCase(Locale.ROOT)) ? EVAL : type;
    }

    /** Report (analytics) Workflow. */
    public static final String REPORT = "REPORT";

    /** 걷힌 무인 drift 정비 실행이 남긴 행의 값 — 이제 이 값으로 Workflow 를 여는 곳은 없다. 이미 남은 행과 같은 값이어야 해서 둔다. */
    public static final String ASSAYER = "ASSAYER";

    /**
     * Prospector 가 turn 하나를 읽은 실행. id 는 {@code prospector-{원 turn 의 workflowId}} 라 한 turn 에 하나뿐이다 —
     * 그 행이 있다는 것이 "이미 읽었다" 이고, Suggestion 하나가 왜 생겼는지 되짚는 자리다.
     */
    public static final String PROSPECTOR = "PROSPECTOR";

    /**
     * 질문에 받은 답으로 agent 가 답한 사람으로 Semantic Layer 를 고친 실행. 질문 하나에 하나다. 이름이 옛것인 것은 이미 남은
     * 행과 같은 값이어야 해서다.
     */
    public static final String SURVEY_ANSWER = "SURVEY_ANSWER";

    /**
     * Conversation Trigger 가 사람 없이 연 Orchestrator turn. chat 의 turn 과 같은 길로 돌지만 사람이 던진 질의가 아니다 — 그 대화에
     * 사람이 이어 말한 turn 은 {@link #NL2SQL} 이다. 이 값이 생기기 전에 연 turn 은 {@link #NL2SQL} 로 남아 있다(배포된 행은 고치지 않는다).
     */
    public static final String TRIGGER = "TRIGGER";

    /** Conversation Trigger 가 사람 없이 연 콘솔 agent turn. 이 값이 생기기 전에 연 turn 은 {@link #QUVI_BOT} 로 남아 있다. */
    public static final String BOT_TRIGGER = "BOT_TRIGGER";

    /**
     * turn 밖에서 LLM 을 한 번 부른 기록 — Node 하나·Generation 하나가 든 Workflow 다. 라벨 검토·발화 재작성처럼 turn 에 속하지
     * 않는 호출이 trace 에 남는 자리이고, 어느 turn 을 따랐는지·대상으로 했는지는 {@code SupportCallRecorder} 가 따로 적는다.
     * 질문 한 건이 아니라서 Trace 목록의 턴 줄·건수·사람의 질의로 세지 않는다.
     */
    public static final String SUPPORT_CALL = "SUPPORT_CALL";
}
