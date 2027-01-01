package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** 계약: {@code status}·{@code view} 는 문자열로 받는다 — 값이 틀렸을 때 역직렬화가 터지면 agent 가 무엇이 틀렸는지 못 받는다. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ListColumnLabelsArgs(
        List<String> columns,
        String status,
        Integer limit,
        String view,
        String query,
        Integer page) {}
