package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/** {@code description} 은 type 마다 뜻이 다르다 — prompt 면 새 행의 description, skill 이면 적용 조건. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AddContextArgs(String type, String name, String description, String content,
                             // 옛 인자 이름 pipelineTypes 도 받는다 — 이름을 바꾸기 전에 쌓인 Suggestion·카드가 그 이름으로 들고 있다.
                             @JsonAlias("pipelineTypes") List<String> agentTypes, List<String> nodes) {}
