package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** ReadResources area resourcesVersions, view history 의 filters — 한 시점의 모습(at, group), 그 밖이면 목록의 거르기·정렬·쪽. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ResourcesVersionsArgs(String group, String at, String text, String actor, String from, String to,
                                    String sort, Integer page, Integer size) {
}
