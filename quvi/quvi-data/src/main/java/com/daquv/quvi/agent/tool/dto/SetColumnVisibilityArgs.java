package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 계약: {@code visibility} 은 enum 이 아니라 문자열로 받는다 — 값이 틀렸을 때 역직렬화가 터지면
 * agent 는 "무엇이 틀렸는지" 를 못 받는다. 판정은 핸들러가 하고 도구 에러로 돌려준다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SetColumnVisibilityArgs(
        String tableName,
        List<String> columnNames,
        String visibility,
        Boolean invert,
        Boolean confirm) {}
