package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * ListTables args.
 *
 * @param query 이름·설명에 이 말이 든 table 만 — 비우면 전부. 대소문자를 가리지 않는다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ListTableArgs(String query) {}
