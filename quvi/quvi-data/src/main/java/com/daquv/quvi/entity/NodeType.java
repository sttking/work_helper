package com.daquv.quvi.entity;

import java.util.Set;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

// allowedModes 가 NodeType↔AgentType 매트릭스의 single source of truth — 소비처는 TUI 노출 필터와
// runtime 의 AgentType 별 분류 필터다. 위반 조합 검증은 없다(행 자체가 만들어질 수 없다).
// ⚠️ node 부재 시 fail-fast 여부는 이 enum 이 정하지 않는다 — 실행기마다 다르다. BOT/UTILITY 와
// NL2SQL 의 SQL_AGENT 는 throw, optional node 는 skip.
// ⚠️ 저장된 이름(node 행·custom context·trace)은 여기 없는 이름일 수 있다 — node 를 걷어도 배포의 행은 남는다. 저장분을
// 읽는 자리는 valueOf 가 아니라 byStoredName 으로 읽고, 모르는 이름은 건너뛴다.
@RequiredArgsConstructor
@Getter
public enum NodeType {
    SCHEMA_LINKING("schemaLinking", "schema_linking", Set.of(AgentType.NL2SQL), true, false, 0),
    // 고른 Semantic Table 범위의 Expression 가운데 질문에 필요한 것을 Decision Head 로 고른다. 생성으로 고르는 길은 없다 — 끄거나 head
    // 로 판정하지 못하면 lexical 검색이 고른다. 실행 단계가 아니라 SQL agent 가 Expression 을 받는 자리(prompt 의 스키마·GetTableSchema)
    // 에서 쓰인다. 켜고 끄는 스위치라 optional 이다.
    EXPRESSION_LINKING("expressionLinking", "expression_linking", Set.of(AgentType.NL2SQL), true, false, 0),
    SQL_AGENT("sqlAgent", "sql_agent", Set.of(AgentType.NL2SQL), false, true, 10),
    QUVI_BOT("quviBot", "quvi_bot", Set.of(AgentType.BOT), false, true, 10),
    // 콘솔 agent·Orchestrator·SQL agent 가 자기 turn 의 대화를 접을 때 함께 쓰는 node 하나다 — 어느 agent 에도 속하지 않아 UTILITY 다.
    CONTEXT_COMPACT("contextCompact", "context_compact", Set.of(AgentType.UTILITY), false, false, 0),
    LABEL("label", "metadata_label", Set.of(AgentType.NL2SQL), true, false, 0),
    // chat turn 의 맨 위에서 quvi-data 의 데이터 표면(MCP)을 client 로 불러 일하는 agent. 자기 AgentType 이다 — NL2SQL
    // Agent 의 node 가 아니고 밖의 orchestrator 와 같은 길로 데이터를 얻는다. 켜지 않은 배포와 chat 화면 밖의 turn 은
    // Orchestrator 없이 돈다.
    ORCHESTRATOR("orchestrator", "orchestrator", Set.of(AgentType.ORCHESTRATOR), true, true, 24),
    // 맥락 의존 발화를 독립 발화로 재작성한다. 저작 시점 1회 호출이고, 산출물은 gold 가 아니라
    // 사람이 승인해야 하는 제안이다.
    UTTERANCE_REWRITE("utteranceRewrite", "utterance_rewrite", Set.of(AgentType.UTILITY), false, false, 0),
    // 재작성 질문에서 대화에 근거가 없는 제약을 열거한다 — 재작성기와 방향이 반대다. 아무것도
    // 만들지 않고 세기만 하므로 판정 대상 문장을 봐도 된다.
    REWRITE_ADVERSARY("rewriteAdversary", "rewrite_adversary", Set.of(AgentType.UTILITY), false, false, 0),
    // 끝난 turn 하나를 읽고 Suggestion 을 남기는 무인 agent. 쓰는 도구는 읽기와 Suggest 뿐이고 반영하지 않는다 — 남기는 것이
    // 운영자 편집 tool 의 이름과 인자라 콘솔 agent 와 같은 BOT 이다. 켜고 끄는 것은 이 node 가 아니라 Universe 의 Prospector
    // 설정이라 optional 이 아니다 — 설정을 켰는데 node 가 없으면 아무것도 안 돈다.
    PROSPECTOR("prospector", "prospector", Set.of(AgentType.BOT), false, true, 16),
    // Document 의 name·description 을 쓴다. 문서마다 한 번(처음 보았거나 본문이 바뀌었을 때)이고 질문 경로에는 없다. 담당자의
    // LLM 설정으로 돈다.
    DOCUMENT_INDEXER("documentIndexer", "document_indexer", Set.of(AgentType.UTILITY), false, false, 0),
    // LABEL 이 그 turn 에 지은 Column Label 을 같은 column 이름의 다음 질문에도 쓸지 정한다. turn 이 답한 뒤 따로 돌고, 정하지
    // 못하면(node 꺼짐·호출 실패) 얼리지 않는다 — 대가는 cache miss 뿐이다. tool 루프도 custom context 도 없어서 UTILITY 다.
    // 자동 ACTIVE 를 끄는 스위치가 이 node 하나라 optional 이다 — 운영자가 Universe 마다 Agent 화면에서 끈다.
    LABEL_REVIEW("labelReview", "label_review", Set.of(AgentType.UTILITY), true, false, 0),
    // 끝난 사람의 질문이 어떤 분석을 묻는지(분석이 아니면 아님) 고른다. turn 이 답한 뒤 따로 돌고 답에는 영향이 없다 — 고른 것은 그
    // turn 에 남아 분석 답변을 리뷰할 turn 을 고르는 재료가 된다. 질문마다 LLM 호출이 하나 늘어 optional 이다.
    ANALYSIS_INTENT("analysisIntent", "analysis_intent", Set.of(AgentType.UTILITY), true, false, 0),
    // 끝난 사람의 chat turn 문장이 빈 화면의 첫 질문으로 얼마나 물어볼 만한지 매기고 그 turn 에 남긴다. turn 이 답한 뒤 따로 돌고
    // 답에는 영향이 없다. 수확은 같은 node 로 풀의 문장과 겹치는지도 본다. 질문마다 LLM 호출이 하나 늘어 optional 이다.
    STARTER_HARVEST("starterHarvest", "starter_harvest", Set.of(AgentType.UTILITY), true, false, 0),
    // 읽기 전용이 아닌 문장이 실행되면 생기는 일을 사람이 승인하기 전에 한두 문장으로 풀어 쓴다. 콘솔 agent 와 MCP 데이터 표면이 함께
    // 묻는 자리라 어느 agent 에도 속하지 않는다. 필수라 심기고 되채워지지만, 행이 없거나 호출이 실패하면 부르는 쪽은 던지지 않고
    // Query Breakdown 만으로 묻는다 — 이 node 때문에 묻는 일이 막히면 안 된다.
    SQL_BRIEF("sqlBrief", "sql_brief", Set.of(AgentType.UTILITY), false, false, 0);

    /** {@link #SCHEMA_LINKING} 의 옛 이름 — 저장분은 기동 이행이 옮기고, 지난 버전이 내보낸 file 에만 남는다. */
    public static final String FORMER_SCHEMA_LINKING = "TABLE_SELECTOR";

    private final String nodeName;
    private final String defaultContextName;
    private final Set<AgentType> allowedModes;
    private final boolean optional;
    // 상수마다 선언하는 생성자 인자다 — this == 나열로 되돌리면 새 node 가 조용히 tool 을 못 부르는 node 가 된다.
    private final boolean toolCalling;

    /**
     * 이 node 가 도는 agent 루프의 기본 상한. {@code 0} = 루프가 없는 node(아무도 안 읽는다).
     * 루프마다 성격이 달라 값도 따로 산다 — 한 값을 여럿이 나눠 쓰면 한쪽에 맞춘 조정이 다른 쪽을
     * 굶기거나 태운다. 이 값은 시드다 — Universe 의 node 행이 태어날 때 override 의 {@code maxIterations}
     * 로 심겨 설정에서 보이고 고쳐진다. 시드 이전 행의 빈 칸만 여기로 되돌아온다.
     */
    private final int defaultMaxIterations;

    /**
     * 기본 배선이 고르는 user 프롬프트 description 이 관례({@code user} → {@code default})를 따르지
     * 않는 node 만 여기서 이름을 댄다. {@code null} = 관례대로. 카탈로그에 그 이름이 없으면 배선은 비운다.
     */
    public String defaultUserPromptDescription() {
        // sql_agent 의 user 프롬프트는 두 변형(user.gettable / user.tableselector)이라 관례로는 못 고른다.
        // SCHEMA_LINKING 가 기본 off 이므로 테이블을 스스로 고르는 쪽이 기본이다.
        return this == SQL_AGENT ? "seed - user.gettable" : null;
    }

    public boolean allowedIn(AgentType agentType) {
        return allowedModes.contains(agentType);
    }

    /** 저장된 enum 이름을 읽는다. 코드가 정의하지 않는 이름·빈 값은 {@code null} — 던지지 않는다. */
    public static NodeType byStoredName(String name) {
        if (name == null) {
            return null;
        }
        for (NodeType type : values()) {
            if (type.name().equals(name)) {
                return type;
            }
        }
        return null;
    }

    /**
     * {@link #byStoredName} 과 같되 옛 이름도 그 node 로 읽는다 — 이 배포의 저장분이 아니라 밖에서 들어온 값(지난 버전이 내보낸
     * file)만 이것으로 읽는다. 저장분의 옛 이름은 기동 이행이 옮겼다.
     */
    public static NodeType byExportedName(String name) {
        return FORMER_SCHEMA_LINKING.equals(name) ? SCHEMA_LINKING : byStoredName(name);
    }
}
