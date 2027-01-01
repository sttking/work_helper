package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * listWorkflows 인자.
 *
 * <p>계약: 하한은 {@code startFrom} → {@code minutes} → {@code hours} 순으로 먼저 온 하나만 쓴다 — 여러 축이 같은
 * 하한을 두고 다투면 어느 쪽이 이겼는지 응답만 보고 알 수 없다. 응답은 실제로 쓴 창을 그대로 되싣는다.
 *
 * <p><b>범위(Universe)를 고르는 인자는 없다</b> — 그건 호출자의 역할이 정한다. 화면이 같은 축을
 * "좁히기만" 허용하는 것과 달리 여기엔 자리 자체를 두지 않는다.
 *
 * <p>view statistics 는 startFrom·startTo(날짜만)·userId(계정 id 전체)·channel·type·excludeStarter·offset 만 받는다 —
 * 나머지는 Workflow 목록의 칸이다.
 *
 * <p>{@code item} 이 오면 창의 기본값이 없다(하한 없음) — "이 Expression 이 쓰인 적이 있나" 는 기간을 정하지 않은 물음이다.
 *
 * <p>view sessions·session·messages·summary 는 Trace 화면의 Session 목록·상세·대화 기록·건수라 각자 받는 칸이 따로 있다 —
 * 받지 않는 칸은 거절한다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ListWorkflowsArgs(
    String view,
    String userId,
    String question,
    String sessionId,
    String analysisIntent,
    Integer hours,
    Integer minutes,
    String startFrom,
    String startTo,
    String status,
    String workflowType,
    Boolean hasSignal,
    Integer limit,
    Integer page,
    String channel,
    String type,
    Boolean excludeStarter,
    Integer offset,
    Item item,
    String sort,
    Boolean exactUser,
    String group,
    Integer questionChars,
    String since
) {

    /** 분석 근거 기록의 Semantic Layer 항목 하나. {@code kind} 는 table·expression·join, {@code stage} 는 used·candidate. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(String kind, String key, String stage) {}
}
