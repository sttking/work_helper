package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** ReadResources view history 의 filters — 한 건(entryId), 한 시점의 모습(at), 그 밖이면 목록의 거르기와 쪽. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ResourcesHistoryArgs(String entryId, String at, String text, String actor, String from, String to,
                                   Integer page, Integer size) {
}
