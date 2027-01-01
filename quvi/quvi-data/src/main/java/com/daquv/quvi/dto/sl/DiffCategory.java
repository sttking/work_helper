package com.daquv.quvi.dto.sl;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

// 함정: 값은 entryKey 의 접두이고 그 지문이 열린 PR 의 선택 행에 저장된다 — 값을 바꾸면 저장된 선택을 옮기는 기동 보정이 함께 가야
// 한다(DiffCategoryValueMigration). 상수 이름은 wire 에 나가지 않는다.
public enum DiffCategory {
    TABLE("table"),
    COLUMN("column"),
    EXPRESSION("expression"),
    JOIN("join"),
    /**
     * semantic table 별 Access Rule 묶음 — 규칙 행에 자연키가 없어 semantic table(tableName) 단위 snapshot 으로 diff 한다.
     *
     * <p>wire 값은 domain 의 옛 이름 {@code rls} 로 남는다 — Access Rule 은 이미 나갔거나 저장된 표현에 옛 이름을 지키기로 했다.
     */
    ACCESS_RULE("rls"),
    PROMPT("prompt"),
    TOOL("tool"),
    RESPONSE_FORMAT("response_format"),
    /**
     * 등록된 custom context — 본문·활성 상태·적용 조건이 Branch 오버레이를 갖는다. version 축에 앉는
     * universe 소유만 들어온다.
     */
    CUSTOM_CONTEXT("custom_context"),
    /**
     * 배선 — node 하나의 배선(어느 prompt·tool·override)과, 이름 하나의 agentTypes·실릴 node. 항목의 종류는
     * {@code description} 에 실린다.
     */
    AGENT("agent"),
    /** Code Mapping 하나 — columnHint 로 식별한다. 사람이 쓴 것(정의·수기 값)만 실린다. */
    CODE_MAPPING("code_mapping"),
    /**
     * Eval Case — 신원은 case_key 라 entryKey 에 싣고, 이름은 질문 문장이다(표시 전용). display_no 는 version 마다
     * 따로 부여돼 비교하지 않는다.
     */
    EVAL_CASE("eval_case"),
    /** Document Query 하나 — 이름으로 짝짓고 ref 를 따라 옮긴다. 사람이 쓴 것(문장·담당자·설명)만 실린다. */
    DOCUMENT_QUERY("document_query"),
    /** 사람이나 agent 가 쓴 Document 항목 하나 — Document Indexer 가 쓴 생성 이름으로 짝짓는다. */
    DOCUMENT_ENTRY("document_entry"),
    /** Decoding Rule 하나 — 자연키 {@code nodeType|kind|site|target} 로 짝짓는다. 설정은 key 순 줄로 실린다. */
    DECODING_RULE("decoding_rule"),
    /** Training Example 하나 — identity({@code nodeType|…})로 짝짓는다. 본문은 옮기지 않고 쓰는 예제의 id 를 옮긴다. */
    DECISION_EXAMPLE("decision_example"),
    /** version 설정 항목 하나 — LLM·agent·채점 기본값. 이름은 설정 키({@code llmModelName} 등)다. */
    SETTING("setting"),
    /**
     * Branch 의 Tool Tuning 항목 하나 — tool 설명({@code description:<tool>}) 또는 응답 규칙({@code response:<id>}).
     * diff 에는 보이지만 main 으로는 오르지 않는다(merge 가 이 카테고리를 받지 않는다).
     */
    TOOL_TUNING("tool_tuning");

    private final String value;

    DiffCategory(String value) {
        this.value = value;
    }

    @JsonValue
    public String getValue() {
        return value;
    }

    @JsonCreator
    public static DiffCategory fromValue(String v) {
        for (DiffCategory c : values()) {
            if (c.value.equals(v)) return c;
        }
        // Agent Test 시절 값 — 옛 클라이언트·저장된 diff 가 보낸다.
        if ("test_case".equals(v)) return EVAL_CASE;
        throw new IllegalArgumentException("Unknown DiffCategory: " + v);
    }
}
