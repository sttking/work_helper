package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** view slowEvents 는 source 를 고르지 않는다 — 모든 소스의 신호를 한 목록으로 읽고 {@code limit}·{@code kind}·{@code offset} 만 받는다. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GetLogArgs(
    String sourceName,
    String command,
    String view,
    Integer limit,
    String kind,
    Integer offset
) {}
