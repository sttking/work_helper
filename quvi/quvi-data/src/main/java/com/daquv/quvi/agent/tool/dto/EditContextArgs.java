package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * skill 의 적용 조건은 {@code description} 으로, memory·skill 의 이름은 {@code newName} 으로 고친다.
 * <b>켜짐 여부에는 슬롯이 없다</b> — 켜고 끄기는 사람이 콘솔에서 정한다.
 *
 * <p>{@code agentTypes}(옛 이름 {@code pipelineTypes} 도 받는다 — 남은 카드·Suggestion 이 그 이름으로 들고 있다)는 이 도구가 고치는 값이 아니다 — 어느 node 가 그 도구를 쓰는가는
 * 사람이 Agent 화면의 배선 편집에서 정한다. 슬롯을 남겨 둔 이유는 이 record 의 unknown-ignore 때문이다:
 * 배포된 도구 행의 옛 스키마가 이 인자를 계속 광고하므로, 슬롯이 없으면 모델이 보낸 값이 조용히
 * 버려지고 "고쳤다는데 그대로" 가 된다. 핸들러는 값이 오면 어디서 고치는지를 답하며 거절한다.
 *
 * <p>{@code nodes} 도 같은 이유로 슬롯만 있다 — memory·skill 이 실릴 자리는 Universe 의 값이라 고치는 즉시 main 에
 * 걸린다. branch 에서만 쓰는 이 도구가 고치면 merge 없이 운영이 바뀌므로 사람이 Agent 화면에서 고친다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EditContextArgs(String type, String name, String description, String content,
                              @JsonAlias("pipelineTypes") List<String> agentTypes, String newName, List<String> nodes) {}
